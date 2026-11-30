package com.itsluminous.clearmovie.data.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import android.util.Log
import com.itsluminous.clearmovie.domain.waveform.Peaks
import com.itsluminous.clearmovie.domain.waveform.PeaksBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * Reads a sound file's levels for its waveform (cm-audio-waveform): null when
 * the file has no sound it can read (no audio track, a format it does not
 * take), which stays so until the file changes; [WaveformRetryLater] for a
 * failure that may pass (a busy or stalled codec, the file not readable just
 * now), so it is tried again.
 */
fun interface WaveformDecoder {
    suspend fun decode(uri: Uri): Peaks?
}

/** A waveform could not be read just now, for a reason that may pass. */
class WaveformRetryLater(
    reason: String,
) : Exception(reason)

/**
 * [WaveformDecoder] on the platform: the file's first audio track decoded
 * with `MediaExtractor` and `MediaCodec`, as the loudness is measured
 * ([com.itsluminous.clearmovie.data.preset.AndroidMediaProbe]), each buffer
 * folded into [PeaksBuilder] as it comes, so only the levels are kept. Run
 * it off the main thread. A codec that fails or stalls part way is replaced
 * and carries on from the last sound decoded, up to [MAX_RESTARTS] times;
 * past that, or past [TOTAL_NS], what was read is kept. A failure before any
 * sound is read gives [WaveformRetryLater], so the file is tried again later;
 * a file it can't read at all gives null.
 */
class AndroidWaveformDecoder(
    private val context: Context,
) : WaveformDecoder {
    override suspend fun decode(uri: Uri): Peaks? {
        // A notch below normal while it runs, then back: below the screen's threads, but not in the background group,
        // where on a busy phone it got so little time that the codec watch gave up on it.
        val priority = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrNull()
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + Process.THREAD_PRIORITY_LESS_FAVORABLE) }
        try {
            return decodeOrNull(uri)
        } finally {
            if (priority != null) runCatching { Process.setThreadPriority(priority) }
        }
    }

    private suspend fun decodeOrNull(uri: Uri): Peaks? =
        try {
            decodeNow(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: CodecStalledException) {
            // A codec starved of time (an export running) or stuck at the start: try again later.
            throw WaveformRetryLater("stalled: ${e.message}")
        } catch (e: MediaCodec.CodecException) {
            throw WaveformRetryLater("codec error ${e.errorCode}")
        } catch (e: IllegalStateException) {
            // The platform's codec errors, and no codec free while an export holds them.
            throw WaveformRetryLater(e.javaClass.simpleName)
        } catch (e: SecurityException) {
            // A link not readable just now (its grant not yet restored): the kind only, never its path.
            throw WaveformRetryLater(e.javaClass.simpleName)
        } catch (e: Exception) {
            // Anything else (a file that is not media at all): no waveform for it.
            Log.w(TAG, "Waveform not read: ${e.javaClass.simpleName}")
            null
        }

    /** What a decode has read so far, kept across a codec restarted part way. */
    private class Progress {
        var builder: PeaksBuilder? = null
        var encoding = AudioFormat.ENCODING_PCM_16BIT

        /** The time of the last sound decoded, where a restarted codec carries on. */
        var lastUs = -1L

        /** After a restart, sound up to this time was read already and is dropped. */
        var resumeAfterUs = -1L
        var floats = FloatArray(0)
        var shorts = ShortArray(0)
    }

    private suspend fun decodeNow(uri: Uri): Peaks? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track =
                (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            // The input's own sample format, for a decoder (raw PCM) that hands out buffers before any format change.
            val progress = Progress()
            progress.encoding = pcmEncoding(format) ?: AudioFormat.ENCODING_PCM_16BIT
            if (progress.encoding !in READABLE) return null
            val watch = CodecWatch(stallNs = STALL_NS, totalNs = TOTAL_NS)
            var restarts = 0
            while (true) {
                try {
                    return decodeWith(extractor, format, progress, watch)
                } catch (e: CancellationException) {
                    // A kotlinx cancellation is an IllegalStateException too: never a codec to replace.
                    throw e
                } catch (e: IllegalStateException) {
                    // Nothing read yet: the codec failed at the start, which may pass (an export holding the codecs).
                    if (progress.lastUs < 0) throw e
                    // Read for too long, or failing again and again part way (a damaged stretch of the file): what was
                    // read is kept, the rest left flat, and it is not read again until the file changes.
                    if ((e is CodecStalledException && e.totalTime) || restarts >= MAX_RESTARTS) {
                        Log.w(TAG, "Waveform cut short after ${e.javaClass.simpleName}")
                        return progress.builder?.build()
                    }
                    // A codec error or stall part way through a long file (a busy phone): a new codec carries on from
                    // the last sound decoded, so an hour is not lost to one hiccup.
                    restarts++
                    Log.w(TAG, "Codec restarted after ${e.javaClass.simpleName} ($restarts of $MAX_RESTARTS)")
                    extractor.seekTo(progress.lastUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    // A seek that lands past the last sound read would leave a gap drawn as silence: kept as it is.
                    if (extractor.sampleTime < 0 || extractor.sampleTime > progress.lastUs) {
                        Log.w(TAG, "Waveform cut short: the file can't be resumed")
                        return progress.builder?.build()
                    }
                    // Sound up to the last one read again is dropped, not added to the current bucket twice.
                    progress.resumeAfterUs = progress.lastUs
                    watch.progressed()
                }
            }
        } finally {
            runCatching { extractor.release() }
        }
    }

    /** Decodes from where [extractor] is with a new codec, into [progress], to the end of the file. */
    private suspend fun decodeWith(
        extractor: MediaExtractor,
        format: MediaFormat,
        progress: Progress,
        watch: CodecWatch,
    ): Peaks? {
        val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var idleAfterInput = 0
            while (idleAfterInput < MAX_IDLE_POLLS) {
                coroutineContext.ensureActive()
                watch.check()
                // Every input buffer the codec has free, then every output it has ready, without waiting; it is waited
                // for only when neither moved. One buffer each way per turn, each with a wait, made the decode take
                // the poll's wait per frame (about 5 ms: 14 minutes for an hour of AAC).
                var moved = false
                var fed = 0
                while (!inputDone && fed < MAX_FEED) {
                    val index = decoder.dequeueInputBuffer(0)
                    if (index < 0) break
                    val input = decoder.getInputBuffer(index)!!
                    val size = extractor.readSampleData(input, 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                    fed++
                    moved = true
                    watch.progressed()
                }
                var drained = 0
                // A few outputs a turn at most, so the watch and a cancellation are looked at often, even with a codec
                // that keeps handing out empty buffers or format changes.
                while (drained < MAX_DRAIN) {
                    val out = decoder.dequeueOutputBuffer(info, if (moved) 0 else TIMEOUT_US)
                    if (out == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (inputDone && !moved) idleAfterInput++
                        break
                    }
                    drained++
                    // Progress is sound handed out (or the end), not an empty buffer or a format change.
                    if (out >= 0 && (info.size > 0 || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0)) {
                        watch.progressed()
                        moved = true
                        idleAfterInput = 0
                    }
                    when {
                        out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = decoder.outputFormat
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            progress.encoding = pcmEncoding(f) ?: AudioFormat.ENCODING_PCM_16BIT
                            if (progress.encoding !in READABLE) return null
                            // The levels so far stay: only the samples' layout changed (a stream that goes from mono to
                            // stereo carries on in stereo).
                            val b = progress.builder
                            if (b == null) progress.builder = PeaksBuilder(rate, channels) else b.setFormat(rate, channels)
                        }

                        out >= 0 -> {
                            val data = decoder.getOutputBuffer(out)!!.order(ByteOrder.nativeOrder())
                            data.position(info.offset)
                            data.limit(info.offset + info.size)
                            val b = progress.builder ?: PeaksBuilder(rate, channels).also { progress.builder = it }
                            if (info.presentationTimeUs > progress.resumeAfterUs) {
                                fold(data, info, b, progress)
                                if (info.size > 0) progress.lastUs = info.presentationTimeUs
                            }
                            decoder.releaseOutputBuffer(out, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return b.build()
                        }
                    }
                }
            }
            // A decoder that never signals the end, after all the input: what was decoded.
            return progress.builder?.build()
        } finally {
            runCatching { decoder.stop() }
            runCatching { decoder.release() }
        }
    }

    /** Reads one output buffer in bulk into [b], a bucket at a time: per-sample work here is what an hour costs. */
    private fun fold(
        data: java.nio.ByteBuffer,
        info: MediaCodec.BufferInfo,
        b: PeaksBuilder,
        progress: Progress,
    ) {
        val encoding = progress.encoding
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val count = info.size / 4
            if (progress.floats.size < count) progress.floats = FloatArray(count)
            data.asFloatBuffer().get(progress.floats, 0, count)
            if (count > 0) b.add(progress.floats, count, info.presentationTimeUs)
        } else if (encoding == AudioFormat.ENCODING_PCM_8BIT) {
            val count = info.size
            if (progress.floats.size < count) progress.floats = FloatArray(count)
            for (i in 0 until count) progress.floats[i] = ((data.get().toInt() and 0xFF) - 128) / 128f
            if (count > 0) b.add(progress.floats, count, info.presentationTimeUs)
        } else if (encoding == PCM_32BIT || encoding == PCM_24BIT_PACKED) {
            val bytes = if (encoding == PCM_32BIT) 4 else 3
            val count = info.size / bytes
            if (progress.floats.size < count) progress.floats = FloatArray(count)
            val floats = progress.floats
            for (i in 0 until count) {
                floats[i] =
                    if (bytes == 4) {
                        data.getInt() / 2_147_483_648f
                    } else {
                        val lo = data.get().toInt() and 0xFF
                        val mid = data.get().toInt() and 0xFF
                        val hi = data.get().toInt()
                        ((hi shl 16) or (mid shl 8) or lo) / 8_388_608f
                    }
            }
            if (count > 0) b.add(floats, count, info.presentationTimeUs)
        } else {
            val count = info.size / 2
            if (progress.shorts.size < count) progress.shorts = ShortArray(count)
            data.asShortBuffer().get(progress.shorts, 0, count)
            if (count > 0) b.addPcm16(progress.shorts, count, info.presentationTimeUs)
        }
    }

    /** [f]'s PCM sample format, when it says. */
    private fun pcmEncoding(f: MediaFormat): Int? =
        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else null

    companion object {
        private const val TAG = "WaveformDecoder"

        /** AudioFormat's 24-bit packed and 32-bit integer PCM (named in API 31; the values are older). */
        private const val PCM_24BIT_PACKED = 21
        private const val PCM_32BIT = 22
        private val READABLE =
            setOf(
                AudioFormat.ENCODING_PCM_16BIT,
                AudioFormat.ENCODING_PCM_FLOAT,
                AudioFormat.ENCODING_PCM_8BIT,
                PCM_24BIT_PACKED,
                PCM_32BIT,
            )
        private const val TIMEOUT_US = 10_000L

        /** After the input has ended, this many empty 10 ms polls end the decode: 30 s, as the stall allowance. */
        private const val MAX_IDLE_POLLS = 3000

        /** At most this many input buffers fed, and outputs read, in one turn. */
        private const val MAX_FEED = 8
        private const val MAX_DRAIN = 16

        /** A codec that fails part way is replaced this many times before the file is given up for now. */
        private const val MAX_RESTARTS = 3

        /** 30 s with no buffer moving: a decode in the background on a busy phone gets less time than the loudness check. */
        private const val STALL_NS = 30_000_000_000L

        /**
         * The longest one file may take: far more than an hour of sound
         * needs (WaveformTimingTest measures it), for a slow phone busy
         * with an export.
         */
        const val TOTAL_NS = 30L * 60 * 1_000_000_000
    }
}
