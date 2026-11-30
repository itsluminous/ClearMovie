package com.itsluminous.clearmovie.data.media

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.itsluminous.clearmovie.domain.waveform.Peaks
import com.itsluminous.clearmovie.domain.waveform.PeaksCodec
import com.itsluminous.clearmovie.domain.waveform.SourceId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Sound files' levels for the timeline's waveforms (cm-audio-waveform).
 * [cached] answers from memory only, at once; [peaks] reads the phone's
 * cache or works the levels out (once per file), and is null for a file that
 * can't be read.
 */
interface Waveforms {
    fun cached(uri: Uri): Peaks?

    suspend fun peaks(uri: Uri): Peaks?

    companion object {
        val NONE: Waveforms =
            object : Waveforms {
                override fun cached(uri: Uri): Peaks? = null

                override suspend fun peaks(uri: Uri): Peaks? = null
            }
    }
}

/**
 * [Waveforms] on the phone. A file is known by its [SourceId] (its link or
 * path, size and last change), so a file changed in place is read again. The
 * levels are kept in memory (up to [MEMORY_BYTES]) and in [root], a folder in
 * the app's cache that Android may empty when space runs short, one file per
 * sound named by a hash ([PeaksCodec]). At most [DECODES] files are decoded at once, on
 * [io], in [scope], so a screen that goes away does not waste a decode half
 * done, and two items playing one file read it once.
 *
 * Once per run, a little after the first waveform is asked for, [sweep]
 * removes the cache files whose sound is gone or changed (a deleted video's
 * voices, a song removed from the phone), and the oldest ones past
 * [DISK_BYTES].
 */
class AndroidWaveforms(
    private val context: Context,
    private val root: File,
    private val scope: CoroutineScope,
    private val decoder: WaveformDecoder = AndroidWaveformDecoder(context),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val sweepDelayMs: Long = SWEEP_DELAY_MS,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) : Waveforms {
    private class Entry(
        val id: SourceId,
        val peaks: Peaks,
        /** When [id] was last checked against the file (ms, elapsed). */
        var checkedAt: Long,
    )

    /** Most recently used last; guarded by itself. */
    private val memory = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private var memoryBytes = 0L

    /** Files that could not be read, this run: not tried again until they change. */
    private val unreadable = HashSet<SourceId>()

    private val running = HashMap<SourceId, Deferred<Peaks?>>()

    /** At most [DECODES] files decoded at once: one long song never holds every other item's waveform back. */
    private val decoding = Semaphore(DECODES)
    private var swept = false

    override fun cached(uri: Uri): Peaks? = synchronized(memory) { memory[uri.toString()]?.peaks }

    override suspend fun peaks(uri: Uri): Peaks? {
        scheduleSweep()
        val key = uri.toString()
        val job: Deferred<Peaks?> =
            withContext(io) {
                // Checked against the file at most every [RECHECK_MS]: items scrolling back into view ask again and again.
                val now = clock()
                synchronized(memory) { memory[key]?.takeIf { now - it.checkedAt < RECHECK_MS }?.let { return@withContext known(it.peaks) } }
                val id = identify(uri) ?: return@withContext null
                synchronized(memory) {
                    memory[key]?.takeIf { it.id == id }?.let {
                        it.checkedAt = now
                        return@withContext known(it.peaks)
                    }
                    if (id in unreadable) return@withContext known(null)
                    running[id]?.let { return@withContext it }
                    val job =
                        scope.async(io) {
                            try {
                                readOrDecode(uri, id).also { remember(key, id, it, now) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // A failure that may pass (a busy codec, a stall during an export, a file not yet
                                // readable): no waveform now, never a crash, and tried again when next asked.
                                Log.w(TAG, "Waveform not read: ${e.javaClass.simpleName}")
                                null
                            }
                        }
                    running[id] = job
                    // On completion however it ends, a job cancelled before it started included (the lock is
                    // held here, so one that is already done runs this on this thread, after the put).
                    job.invokeOnCompletion { synchronized(memory) { if (running[id] === job) running.remove(id) } }
                    job
                }
            } ?: return null
        return job.await()
    }

    /**
     * An answer already known, as a finished job. (Never `CompletableDeferred<Peaks?>(null)`: that is the
     * constructor taking a parent job, and its job never finishes.)
     */
    private fun known(peaks: Peaks?): Deferred<Peaks?> = CompletableDeferred<Peaks?>().apply { complete(peaks) }

    /** Keeps [peaks]; a null (the file has no sound the decoder can read) is remembered as such until the file changes. */
    private fun remember(
        key: String,
        id: SourceId,
        peaks: Peaks?,
        now: Long,
    ) = synchronized(memory) {
        if (peaks == null) {
            unreadable += id
            return@synchronized
        }
        memory.put(key, Entry(id, peaks, now))?.let { memoryBytes -= bytesOf(it.peaks) }
        memoryBytes += bytesOf(peaks)
        val it = memory.entries.iterator()
        while (memoryBytes > MEMORY_BYTES && memory.size > 1 && it.hasNext()) {
            val oldest = it.next()
            memoryBytes -= bytesOf(oldest.value.peaks)
            it.remove()
        }
    }

    private suspend fun readOrDecode(
        uri: Uri,
        id: SourceId,
    ): Peaks? {
        val file = File(root, id.cacheName())
        readCache(file, id)?.let { return it }
        val peaks = decoding.withPermit { decoder.decode(uri) } ?: return null
        // Built here, off the main thread, so the first frame that draws it does not.
        peaks.maxDb(0, peaks.durationUs)
        writeCache(file, id, peaks)
        return peaks
    }

    private fun readCache(
        file: File,
        id: SourceId,
    ): Peaks? {
        if (!file.isFile) return null
        val read = runCatching { file.inputStream().buffered().use { PeaksCodec.read(it) } }.getOrNull()
        if (read == null || read.first != id) {
            file.delete()
            return null
        }
        // Used now: the size cap removes the least recently used first.
        file.setLastModified(System.currentTimeMillis())
        return read.second.also { it.maxDb(0, it.durationUs) }
    }

    private fun writeCache(
        file: File,
        id: SourceId,
        peaks: Peaks,
    ) {
        // A link longer than the file can hold could never be matched again: not kept, read again next run.
        if (id.location.length > PeaksCodec.MAX_ID_CHARS) return
        try {
            root.mkdirs()
            val part = File(root, file.name + PART)
            part.outputStream().buffered().use { PeaksCodec.write(it, id, peaks) }
            if (!part.renameTo(file)) part.delete()
        } catch (e: IOException) {
            // The kind only: the message carries the cache's path.
            Log.w(TAG, "Waveform not kept: ${e.javaClass.simpleName}")
        }
    }

    private fun scheduleSweep() {
        synchronized(memory) {
            if (swept) return
            swept = true
        }
        scope.launch(io) {
            delay(sweepDelayMs)
            sweep()
        }
    }

    /**
     * Removes the cache files that are not whole cache files, whose sound is
     * gone or has changed, and then the least recently used ones past
     * [DISK_BYTES].
     */
    suspend fun sweep() =
        withContext(io) {
            val files = root.listFiles()?.filter { it.isFile }.orEmpty()
            val kept = ArrayList<File>()
            for (f in files) {
                if (!NAME.matches(f.name)) {
                    // A write a killed app left half done, or anything else that is not ours; a write still under way
                    // (a recent .part) is left alone.
                    if (!(f.name.endsWith(PART) && System.currentTimeMillis() - f.lastModified() < PART_AGE_MS)) f.delete()
                    continue
                }
                val id = runCatching { f.inputStream().buffered().use { PeaksCodec.readSource(it) } }.getOrNull()
                val now = id?.let { runCatching { identify(Uri.parse(it.location)) }.getOrNull() }
                if (id == null || now != id || id.cacheName() != f.name) f.delete() else kept += f
            }
            var total = kept.sumOf { it.length() }
            for (f in kept.sortedBy { it.lastModified() }) {
                if (total <= DISK_BYTES) break
                total -= f.length()
                f.delete()
            }
        }

    /** Which file [uri] is now, or null when it is not there (or can't be asked). */
    internal fun identify(uri: Uri): SourceId? =
        when (uri.scheme) {
            "file" -> {
                val f = uri.path?.let(::File)
                if (f == null || !f.isFile) null else SourceId(uri.toString(), f.length(), f.lastModified())
            }

            "content" -> {
                try {
                    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        if (!c.moveToFirst()) null else SourceId(uri.toString(), c.long(OpenableColumns.SIZE) ?: -1, modifiedOf(c) ?: -1)
                    }
                } catch (e: Exception) {
                    // Not there any more, or no longer ours to read.
                    null
                }
            }

            else -> {
                null
            }
        }

    private fun modifiedOf(c: Cursor): Long? = c.long(LAST_MODIFIED) ?: c.long(DATE_MODIFIED)?.let { it * 1000 }

    private fun Cursor.long(column: String): Long? {
        val i = getColumnIndex(column)
        return if (i < 0 || isNull(i)) null else runCatching { getLong(i) }.getOrNull()
    }

    companion object {
        private const val TAG = "Waveforms"

        /** About 20 hours of sound's levels in memory. */
        const val MEMORY_BYTES = 16L * 1024 * 1024

        /** The cache on the phone, before the least recently used are removed. */
        const val DISK_BYTES = 32L * 1024 * 1024

        /** The clean-up waits this long after the first waveform, so the editor opens first. */
        const val SWEEP_DELAY_MS = 15_000L

        private const val PART = ".part"

        /** Two decodes at once at most. */
        const val DECODES = 2

        /** How long a file's identity is trusted before it is checked again. */
        const val RECHECK_MS = 30_000L

        /** A .part file older than this is a write a killed app left behind. */
        private const val PART_AGE_MS = 10 * 60_000L
        private val NAME = Regex("[0-9a-f]{64}\\.wave")

        /** A document's last change (ms), and a media item's (s). */
        private const val LAST_MODIFIED = "last_modified"
        private const val DATE_MODIFIED = "date_modified"

        /** The levels and their lookup table, about twice the levels. */
        private fun bytesOf(p: Peaks): Long = 2L * p.size + 64
    }
}
