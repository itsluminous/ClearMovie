package com.itsluminous.clearmovie.data.media

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.waveform.Peaks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** The waveform store reads each file once, keeps it on the phone, and cleans up after its files (cm-audio-waveform). */
@RunWith(RobolectricTestRunner::class)
class WaveformsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    private class CountingDecoder(
        private val result: (Uri) -> Peaks? = { Peaks(Peaks.BUCKET_US, ByteArray(100) { 200.toByte() }) },
    ) : WaveformDecoder {
        val calls = AtomicInteger()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun decode(uri: Uri): Peaks? {
            calls.incrementAndGet()
            gate?.await()
            return result(uri)
        }
    }

    private fun sound(name: String): File = tmp.newFile(name).apply { writeBytes(ByteArray(1000)) }

    /** A clock that moves past the recheck time at every look, so each ask checks the file again. */
    private var now = 0L

    private fun store(
        root: File,
        decoder: WaveformDecoder,
        clock: () -> Long = {
            now += AndroidWaveforms.RECHECK_MS
            now
        },
    ) = AndroidWaveforms(context, root, scope, decoder, sweepDelayMs = Long.MAX_VALUE / 2, clock = clock)

    @Test
    fun `a file is read once and then answered from memory and from the phone`() =
        runBlocking {
            val root = tmp.newFolder("waves")
            val decoder = CountingDecoder()
            val file = sound("music.m4a")
            val uri = Uri.fromFile(file)
            val waves = store(root, decoder)
            assertThat(waves.cached(uri)).isNull()
            val first = checkNotNull(waves.peaks(uri))
            assertThat(waves.peaks(uri)).isSameInstanceAs(first)
            assertThat(waves.cached(uri)).isSameInstanceAs(first)
            assertThat(decoder.calls.get()).isEqualTo(1)
            assertThat(root.listFiles()!!.map { it.name }).hasSize(1)
            // A new run (a new store) reads the phone's cache, not the file.
            val again = CountingDecoder()
            val read = checkNotNull(store(root, again).peaks(uri))
            assertThat(read.bytes()).isEqualTo(first.bytes())
            assertThat(again.calls.get()).isEqualTo(0)
        }

    @Test
    fun `two items asking for one file at once share one read`() =
        runBlocking {
            val decoder = CountingDecoder().apply { gate = CompletableDeferred() }
            val uri = Uri.fromFile(sound("voice.m4a"))
            val waves = store(tmp.newFolder("waves"), decoder)
            val a = async(Dispatchers.IO) { waves.peaks(uri) }
            val b = async(Dispatchers.IO) { waves.peaks(uri) }
            while (decoder.calls.get() == 0) Thread.sleep(5)
            Thread.sleep(50)
            decoder.gate!!.complete(Unit)
            assertThat(a.await()).isSameInstanceAs(b.await())
            assertThat(decoder.calls.get()).isEqualTo(1)
        }

    @Test
    fun `a file changed in place is read again`() =
        runBlocking {
            val decoder = CountingDecoder()
            val file = sound("voice.m4a")
            val uri = Uri.fromFile(file)
            val waves = store(tmp.newFolder("waves"), decoder)
            waves.peaks(uri)
            file.writeBytes(ByteArray(2000))
            waves.peaks(uri)
            assertThat(decoder.calls.get()).isEqualTo(2)
        }

    @Test
    fun `a file that can't be read gives no waveform and is not tried again until it changes`() =
        runBlocking {
            val decoder = CountingDecoder { null }
            val uri = Uri.fromFile(sound("broken.m4a"))
            val waves = store(tmp.newFolder("waves"), decoder)
            assertThat(waves.peaks(uri)).isNull()
            assertThat(waves.peaks(uri)).isNull()
            assertThat(decoder.calls.get()).isEqualTo(1)
            // A missing file is not read at all.
            assertThat(waves.peaks(Uri.fromFile(File(tmp.root, "gone.m4a")))).isNull()
            assertThat(decoder.calls.get()).isEqualTo(1)
        }

    @Test
    fun `a file asked for again soon is not looked up again, and is after a while`() =
        runBlocking {
            val decoder = CountingDecoder()
            val file = sound("voice.m4a")
            val uri = Uri.fromFile(file)
            var t = 0L
            val waves = store(tmp.newFolder("waves"), decoder) { t }
            waves.peaks(uri)
            file.writeBytes(ByteArray(2000))
            // Within the recheck time: the levels in memory, the file not asked about.
            t += AndroidWaveforms.RECHECK_MS - 1
            waves.peaks(uri)
            assertThat(decoder.calls.get()).isEqualTo(1)
            t += 2
            waves.peaks(uri)
            assertThat(decoder.calls.get()).isEqualTo(2)
        }

    @Test
    fun `a failure that may pass is tried again next time`() =
        runBlocking {
            var fail = true
            val decoder = CountingDecoder { if (fail) throw WaveformRetryLater("busy") else Peaks(Peaks.BUCKET_US, ByteArray(10)) }
            val uri = Uri.fromFile(sound("music.m4a"))
            val waves = store(tmp.newFolder("waves"), decoder)
            assertThat(waves.peaks(uri)).isNull()
            fail = false
            assertThat(waves.peaks(uri)).isNotNull()
            assertThat(decoder.calls.get()).isEqualTo(2)
        }

    @Test
    fun `a long song does not hold a short voice back`() =
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            val decoder =
                object : WaveformDecoder {
                    override suspend fun decode(uri: Uri): Peaks? {
                        if (uri.lastPathSegment == "song.m4a") gate.await()
                        return Peaks(Peaks.BUCKET_US, ByteArray(10))
                    }
                }
            val waves = store(tmp.newFolder("waves"), decoder)
            val song = async(Dispatchers.IO) { waves.peaks(Uri.fromFile(sound("song.m4a"))) }
            Thread.sleep(50)
            assertThat(waves.peaks(Uri.fromFile(sound("voice.m4a")))).isNotNull()
            gate.complete(Unit)
            assertThat(song.await()).isNotNull()
        }

    @Test
    fun `the clean-up leaves a write still under way`() =
        runBlocking {
            val root = tmp.newFolder("waves")
            val fresh = File(root, "a".repeat(64) + ".wave.part").apply { writeText("being written") }
            val old = File(root, "b".repeat(64) + ".wave.part").apply { writeText("left behind") }
            old.setLastModified(System.currentTimeMillis() - 60 * 60_000L)
            store(root, CountingDecoder()).sweep()
            assertThat(fresh.exists()).isTrue()
            assertThat(old.exists()).isFalse()
        }

    @Test
    fun `a decoder that throws gives no waveform, never a crash`() =
        runBlocking {
            val decoder = CountingDecoder { throw SecurityException("no longer ours") }
            assertThat(store(tmp.newFolder("waves"), decoder).peaks(Uri.fromFile(sound("a.m4a")))).isNull()
        }

    @Test
    fun `the clean-up removes the levels of files that are gone or changed, and stray files`() =
        runBlocking {
            val root = tmp.newFolder("waves")
            val keep = sound("keep.m4a")
            val gone = sound("gone.m4a")
            val changed = sound("changed.m4a")
            val waves = store(root, CountingDecoder())
            for (f in listOf(keep, gone, changed)) waves.peaks(Uri.fromFile(f))
            File(root, "abc.wave.part").apply {
                writeText("half")
                setLastModified(System.currentTimeMillis() - 60 * 60_000L)
            }
            assertThat(root.listFiles()!!).hasLength(4)
            gone.delete()
            changed.writeBytes(ByteArray(5))
            waves.sweep()
            val left = root.listFiles()!!.map { it.name }
            assertThat(left).hasSize(1)
            val id = checkNotNull(waves.identify(Uri.fromFile(keep)))
            assertThat(left.single()).isEqualTo(id.cacheName())
        }

    @Test
    fun `the clean-up keeps the cache under its size, least recently used first`() =
        runBlocking {
            val root = tmp.newFolder("waves")
            // Each file's levels are a little over a fifth of the cap.
            val big = (AndroidWaveforms.DISK_BYTES / 5).toInt()
            val waves = store(root, CountingDecoder { Peaks(Peaks.BUCKET_US, ByteArray(big)) })
            val files = (1..6).map { sound("s$it.m4a") }
            files.forEachIndexed { i, f ->
                waves.peaks(Uri.fromFile(f))
                File(root, waves.identify(Uri.fromFile(f))!!.cacheName()).setLastModified(1_000_000L * (i + 1))
            }
            waves.sweep()
            val left = root.listFiles()!!.map { it.name }.toSet()
            assertThat(left).hasSize(4)
            assertThat(left).doesNotContain(waves.identify(Uri.fromFile(files[0]))!!.cacheName())
            assertThat(left).contains(waves.identify(Uri.fromFile(files[5]))!!.cacheName())
        }

    @Test
    fun `a damaged cache file is read again from the sound`() =
        runBlocking {
            val root = tmp.newFolder("waves")
            val file = sound("voice.m4a")
            val uri = Uri.fromFile(file)
            store(root, CountingDecoder()).peaks(uri)
            root.listFiles()!!.single().writeBytes(byteArrayOf(1, 2, 3))
            val decoder = CountingDecoder()
            assertThat(store(root, decoder).peaks(uri)).isNotNull()
            assertThat(decoder.calls.get()).isEqualTo(1)
        }
}
