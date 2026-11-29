package com.itsluminous.clearmovie.data.record

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.itsluminous.clearmovie.data.media.CodecWatch
import com.itsluminous.clearmovie.domain.record.RecordingSync
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * One voice recording: the microphone's sound, encoded as AAC into an M4A
 * file ([target]) on a thread of its own while it is captured.
 *
 * The microphone starts at once ([start]), before the picture moves, and
 * what it hears is held back until the editor says when the first picture
 * showed ([startAt]); the frames before that moment are dropped, so the
 * file begins with what was said as the picture started (see
 * [RecordingSync]). [finish] ends it at a moment (the tap on Stop, the end
 * of the video, an interruption), keeping every frame captured up to then.
 *
 * Pause both (cm-record-pauses) holds the file: [pauseAt] keeps the sound up
 * to the tap and lets go of the microphone; [resume]
 * opens a new one ([nextMic]) and [continueAt] says when the picture moved
 * again, and the file goes on with the sound captured then, with no gap.
 *
 * Only [target] is written; the caller moves it to its final name.
 */
class VoiceRecorder(
    mic: MicSource,
    private val target: File,
    private val nanoTime: () -> Long = System::nanoTime,
    /** A new microphone for [resume]; null when this recording cannot be paused. */
    private val nextMic: (() -> MicSource)? = null,
) {
    /** What a recording came to. */
    data class Result(
        /** Frames written to the file. */
        val frames: Long,
        val sampleRate: Int,
        /** Whether the file is complete and playable. */
        val ok: Boolean,
        /** How the capture timestamps were known: from the microphone, or estimated from arrival times. */
        val timestamps: String,
    ) {
        /**
         * How long the file plays for what was recorded: its frames, and the
         * encoder's priming in front of them (which stands for the frames
         * dropped at the start, so the last words are not cut off).
         */
        val durationMs: Long get() = if (frames <= 0) 0 else RecordingSync.msOf(frames + ENCODER_DELAY_FRAMES, sampleRate)
    }

    /** The microphone recording now (a new one after each [resume]). */
    @Volatile
    private var mic: MicSource = mic

    @Volatile
    private var startNs: Long? = null

    @Volatile
    private var endNs: Long? = null

    /** Pause both asked: the sound is kept up to this moment, then the microphone goes. */
    @Volatile
    private var cutNs: Long? = null

    /** When the picture moved again after [resume]: the file goes on with the sound captured then. */
    @Volatile
    private var resumedNs: Long? = null

    @Volatile
    private var running = false

    @Volatile
    private var result: Result? = null
    private var thread: Thread? = null

    /**
     * Waits (blocking, up to [timeoutMs]) until this recording has let go of its microphone: at
     * Pause voice's end, before a new item opens another, so two are never open at once.
     */
    fun awaitMicOff(timeoutMs: Long = JOIN_MS) {
        lock.withLock {
            val until = nanoTime() + timeoutMs * 1_000_000
            while (!micOff && thread != null) {
                val left = (until - nanoTime()) / 1_000_000
                if (left <= 0) break
                changed.await(left, TimeUnit.MILLISECONDS)
            }
        }
    }

    /** Guarded by [lock]: the last session let go of its microphone (set again when [resume] hands over a new one). */
    private var micOff = false

    /** True once the recording thread has ended (finished, cancelled, or the microphone failed or was taken). */
    val ended: Boolean get() = done

    @Volatile
    private var done = false

    /** True once the microphone failed while recording, or Android silenced it (a call). */
    val interrupted: Boolean get() = micFailed || mic.silenced

    @Volatile
    private var micFailed = false

    private val lock = ReentrantLock()

    /** Signalled when [held], [handed] or the end changes. */
    private val changed = lock.newCondition()
    private var cancelled = false

    /** Guarded by [lock]: the recording thread has let go of the microphone after [pauseAt], and waits. */
    private var held = false

    /** Guarded by [lock]: the microphone [resume] opened, for the recording thread to take. */
    private var handed: MicSource? = null

    /**
     * Opens the microphone and starts capturing. False when it cannot be
     * opened, or the recording was cancelled first (nothing is written then,
     * and the microphone stays closed).
     */
    fun start(): Boolean =
        lock.withLock {
            check(thread == null) { "A recorder records once" }
            if (cancelled) return false
            if (!mic.start()) {
                mic.release()
                return false
            }
            running = true
            thread =
                Thread({ record() }, "voice-recorder").apply {
                    priority = Thread.MAX_PRIORITY
                    start()
                }
            true
        }

    /** The moment, on the monotonic clock, the first picture showed: the file starts with the sound captured then. */
    fun startAt(wallNs: Long) {
        if (startNs == null) startNs = wallNs
    }

    /**
     * Pause both (cm-record-pauses): the sound captured up to [wallNs] (the
     * tap) is kept, and then the microphone is let go of. The file stays open
     * for [resume].
     */
    fun pauseAt(wallNs: Long) {
        lock.withLock {
            if (held || cutNs != null || endNs != null || !running) return
            cutNs = wallNs
        }
    }

    /**
     * After [pauseAt]: opens a new microphone, so the file can go on from the
     * moment given to [continueAt]. Blocks while it opens. False when it cannot
     * be opened (another app holds it), or the recording ended meanwhile; the
     * file stays held then.
     */
    fun resume(): Boolean {
        val make = nextMic ?: return false
        lock.withLock {
            val until = nanoTime() + JOIN_MS * 1_000_000
            while (!held && cutNs != null && running && !done && !cancelled && endNs == null) {
                val left = (until - nanoTime()) / 1_000_000
                if (left <= 0) break
                changed.await(left, TimeUnit.MILLISECONDS)
            }
            if (!held || handed != null || cancelled || endNs != null) return false
        }
        val m = make()
        if (!m.start()) {
            m.release()
            return false
        }
        lock.withLock {
            if (!held || handed != null || cancelled || endNs != null) {
                m.release()
                return false
            }
            resumedNs = null
            micOff = false
            handed = m
            changed.signalAll()
        }
        return true
    }

    /** The moment, after [resume], the picture moved again: the file goes on with the sound captured then. */
    fun continueAt(wallNs: Long) {
        if (resumedNs == null) resumedNs = wallNs
    }

    /**
     * Ends the recording at [wallNs] (by default now) and waits for the file
     * to be written. Frames captured up to that moment are kept, even those
     * still in the microphone's buffer. When [startAt] was never called the
     * file starts at [fallbackStartNs], or at the first frame. Held by Pause
     * both, the file ends where it was held.
     */
    fun finish(
        wallNs: Long = nanoTime(),
        fallbackStartNs: Long? = null,
    ): Result {
        if (startNs == null) startNs = fallbackStartNs ?: Long.MIN_VALUE
        endAt(wallNs)
        val t = thread
        if (t != null) {
            t.join(JOIN_MS)
            if (t.isAlive) {
                running = false
                t.join(JOIN_MS)
            }
        }
        return result ?: Result(0, mic.sampleRate, ok = false, timestamps = "none")
    }

    /**
     * Says the recording ends at [wallNs], without waiting: a microphone [resume] is opening is then
     * never handed over, and a held recording stops waiting. [finish] still writes the file.
     */
    fun endAt(wallNs: Long) {
        lock.withLock {
            endNs = wallNs
            changed.signalAll()
        }
    }

    /** Stops at once (or keeps the microphone from opening, if [start] has not run yet) and deletes what was written. */
    fun cancel() {
        val t =
            lock.withLock {
                cancelled = true
                running = false
                endNs = nanoTime()
                changed.signalAll()
                thread
            }
        t?.join(JOIN_MS)
        target.delete()
    }

    // ---------------------------------------------------------------- the recording thread

    private val rate = mic.sampleRate

    /** Frame and capture time from the microphone, or the earliest-arrival estimate (one microphone session). */
    private var anchorFrame = 0L
    private var anchorNs = 0L
    private var haveAnchor = false
    private var micStamps = false
    private var bestArrival = Long.MAX_VALUE

    /** Whether any session's timestamps were estimated from arrival times. */
    private var estimated = false

    private fun record() {
        val encoder = AacEncoder(target, rate)
        var ok = false
        try {
            encoder.open()
            var first = true
            // One session per microphone: the first, then one after each Pause both.
            while (session(encoder, first)) {
                mic = holdForNext() ?: break
                first = false
            }
            ok = encoder.close()
        } catch (e: IOException) {
            // The kind only: the message can name the app's private file.
            Log.w(TAG, "Recording failed: ${e.javaClass.simpleName}")
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Recording failed: ${e.javaClass.simpleName}")
        } catch (e: MediaCodec.CodecException) {
            Log.w(TAG, "Recording failed: ${e.javaClass.simpleName}")
        } finally {
            encoder.release()
            mic.release()
            lock.withLock {
                handed?.release()
                handed = null
                held = false
                done = true
                micOff = true
                changed.signalAll()
            }
        }
        val timestamps = if (estimated) "arrival" else "microphone"
        Log.i(TAG, "Recorded ${encoder.written} frames at $rate Hz; timestamps from $timestamps; ok=$ok")
        result = Result(if (ok) encoder.written else 0, rate, ok && encoder.written > 0, timestamps)
    }

    /**
     * Records one microphone session into [encoder]: the first from [startNs], a later one from
     * [resumedNs]. True when it ended at Pause both (the file goes on), false at the end.
     */
    private fun session(
        encoder: AacEncoder,
        first: Boolean,
    ): Boolean {
        val m = mic
        anchorFrame = 0
        anchorNs = 0
        haveAnchor = false
        micStamps = false
        bestArrival = Long.MAX_VALUE
        val buffer = ShortArray(CHUNK_FRAMES)
        val pending = ArrayDeque<Pair<Long, ShortArray>>()
        var read = 0L
        var keepFrom: Long? = null
        var paused = false

        fun soundStart(): Long? = if (first) startNs else resumedNs

        // The first frame kept; a session that began after its sound's start gets silence for what it missed.
        fun firstKept(start: Long): Long {
            if (start == Long.MIN_VALUE || !haveAnchor) return 0
            val from = RecordingSync.keepFromFrame(frameAt(start), first, ENCODER_DELAY_FRAMES)
            if (from < 0) encoder.silence(minOf(-from, MAX_SILENCE_FRAMES))
            return from.coerceAtLeast(0)
        }

        // Pause both cuts exactly at its moment; the end keeps the priming's worth more.
        fun endFrame(): Long? =
            cutNs?.let { RecordingSync.keepUntilFrame(frameAt(it), atPause = true, ENCODER_DELAY_FRAMES) }
                ?: endNs?.let { RecordingSync.keepUntilFrame(frameAt(it), atPause = false, ENCODER_DELAY_FRAMES) }
        while (running) {
            val n = m.read(buffer)
            if (n < 0) {
                micFailed = true
                break
            }
            if (n == 0) continue
            val firstFrame = read
            read += n
            noteArrival(read, nanoTime())
            val chunk = buffer.copyOf(n)
            val start = soundStart()
            if (keepFrom == null && start != null && haveAnchor) keepFrom = firstKept(start)
            val end = endFrame()
            val from = keepFrom
            pending.addLast(firstFrame to chunk)
            if (from == null) {
                // At most a few seconds are held back: the countdown and the player's start.
                while (pending.size * CHUNK_FRAMES > MAX_PENDING_FRAMES) pending.removeFirst()
            } else {
                // The newest frames wait a moment, so a pause that reaches the recorder a little after its moment
                // still cuts there.
                while (pending.isNotEmpty() && read - pending.first().let { it.first + it.second.size } >= HOLDBACK_FRAMES) {
                    val (f, c) = pending.removeFirst()
                    encoder.feed(f, c, from, end)
                }
            }
            if (end != null && read >= end) {
                paused = cutNs != null
                break
            }
            // A wrong timestamp must never keep the recording going long after Stop or a pause.
            if ((cutNs ?: endNs)?.let { nanoTime() - it > LATE_STOP_NS } == true) {
                paused = cutNs != null
                break
            }
            if (m.silenced) break
        }
        // The microphone goes at once, before what is held back is encoded.
        m.release()
        lock.withLock {
            micOff = true
            changed.signalAll()
        }
        // What is still held back; stopped before the start was known (Stop in the first moment), what can be placed.
        val start = soundStart()
        val from = keepFrom ?: start?.let(::firstKept)
        if (from != null) {
            val end = if (haveAnchor) endFrame() else null
            for ((f, c) in pending) encoder.feed(f, c, from, end)
        }
        if (!micStamps) estimated = estimated || haveAnchor
        Log.i(
            TAG,
            "Session ${if (first) "first" else "after a pause"}: read $read frames, kept from ${keepFrom ?: -1}, ${encoder.written} in the file",
        )
        return paused && running
    }

    /** After Pause both (the session let go of its microphone): waits for [resume]'s, or for the end. Null at the end. */
    private fun holdForNext(): MicSource? {
        lock.withLock {
            cutNs = null
            held = true
            changed.signalAll()
            while (handed == null && endNs == null && running && !cancelled) changed.await(HOLD_WAIT_MS, TimeUnit.MILLISECONDS)
            held = false
            val next = handed
            handed = null
            if (endNs != null || !running || cancelled) {
                next?.release()
                return null
            }
            return next
        }
    }

    private fun noteArrival(
        framesRead: Long,
        now: Long,
    ) {
        val stamp = mic.timestamp()
        if (stamp != null) {
            anchorFrame = stamp.first
            anchorNs = stamp.second
            haveAnchor = true
            micStamps = true
            return
        }
        if (micStamps) return
        // No timestamp from the microphone: the last frame read reached it no later than now. The
        // earliest such estimate (the read that waited least) is the closest.
        val zero = now - (framesRead * NANOS / rate)
        if (zero < bestArrival) {
            bestArrival = zero
            anchorFrame = 0
            anchorNs = zero
            haveAnchor = true
        }
    }

    private fun frameAt(wallNs: Long): Long = RecordingSync.frameAt(wallNs, anchorFrame, anchorNs, rate)

    /** AAC-LC into an M4A file, fed frames in order (also the voice pack's voices, cm-voice-choice). */
    internal class AacEncoder(
        private val file: File,
        private val rate: Int,
    ) {
        private var codec: MediaCodec? = null
        private var muxer: MediaMuxer? = null
        private var track = -1
        private val info = MediaCodec.BufferInfo()

        /** Frames of sound fed so far (the [close] padding not counted). */
        var written = 0L
            private set

        /** Frames handed to the encoder, the padding included: their timestamps. */
        private var fed = 0L
        private var muxed = 0

        fun open() {
            val format =
                MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_FRAMES * 2 * 4)
                }
            file.parentFile?.mkdirs()
            muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            // Android's own AAC encoder, whose priming (ENCODER_DELAY_FRAMES) is known; another only if it is missing.
            val name = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { it.isEncoder && it.name in KNOWN_ENCODERS }?.name
            val c =
                if (name != null) {
                    MediaCodec.createByCodecName(name)
                } else {
                    MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                }
            // Kept before configuring, so release() frees an encoder that fails to configure or start.
            codec = c
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
        }

        /** Encodes the frames of [chunk] (which starts at frame [first]) from [from] and before [end]. */
        fun feed(
            first: Long,
            chunk: ShortArray,
            from: Long,
            end: Long?,
        ) {
            val skip = (from - first).coerceIn(0, chunk.size.toLong()).toInt()
            val stop = (if (end == null) chunk.size.toLong() else (end - first)).coerceIn(skip.toLong(), chunk.size.toLong()).toInt()
            if (stop <= skip) return
            val bytes = ByteBuffer.allocate((stop - skip) * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in skip until stop) bytes.putShort(chunk[i])
            bytes.flip()
            val c = requireNotNull(codec)
            // An encoder that stops taking input must not keep the recording thread (or a voice being made) forever.
            val watch = CodecWatch(stallNs = ENCODER_STALL_NS)
            while (bytes.hasRemaining()) {
                watch.check()
                val index = c.dequeueInputBuffer(TIMEOUT_US)
                if (index >= 0) {
                    watch.progressed()
                    val input = requireNotNull(c.getInputBuffer(index))
                    input.clear()
                    val n = minOf(input.remaining(), bytes.remaining()) and 1.inv()
                    val slice = bytes.duplicate()
                    slice.limit(slice.position() + n)
                    input.put(slice)
                    bytes.position(bytes.position() + n)
                    c.queueInputBuffer(index, 0, n, RecordingSync.ptsUs(fed, rate), 0)
                    fed += n / 2
                    written += n / 2
                }
                drain(endOfStream = false)
            }
        }

        /** Encodes [frames] frames of silence (a microphone session that began after its sound's start). */
        fun silence(frames: Long) {
            var left = frames
            val zeros = ShortArray(CHUNK_FRAMES)
            while (left > 0) {
                val n = minOf(left, CHUNK_FRAMES.toLong()).toInt()
                feed(0, zeros, 0, n.toLong())
                left -= n
            }
        }

        /**
         * Ends the stream and writes the file; true when it is complete. [TAIL_PAD_FRAMES] of silence go
         * in first, not counted in [written]: Android 14's `c2.android.aac.encoder` drops about three
         * frames at the end of its input (cm-voice-phone-tts, seen on an Android 14 image), and the file
         * must never be shorter than the frames written, or an export refuses the item ("A clip is
         * longer than its file"). Where nothing is dropped the file only ends in that much silence.
         */
        fun close(): Boolean {
            val c = codec ?: return false
            if (written > 0) {
                val real = written
                feed(0, ShortArray(TAIL_PAD_FRAMES), 0, null)
                written = real
            }
            var queued = false
            repeat(EOS_TRIES) {
                if (!queued) {
                    val index = c.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        c.queueInputBuffer(index, 0, 0, RecordingSync.ptsUs(fed, rate), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        queued = true
                    }
                }
            }
            if (!queued) return false
            val done = drain(endOfStream = true)
            val m = muxer ?: return false
            if (track < 0 || muxed == 0) return false
            m.stop()
            return done
        }

        /** Moves encoded frames to the file; with [endOfStream], until the encoder says it is done. */
        private fun drain(endOfStream: Boolean): Boolean {
            val c = codec ?: return false
            var idle = 0
            while (true) {
                val index = c.dequeueOutputBuffer(info, if (endOfStream) TIMEOUT_US else 0)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream || ++idle > EOS_TRIES) return false
                    }

                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val m = requireNotNull(muxer)
                        track = m.addTrack(c.outputFormat)
                        m.start()
                    }

                    index >= 0 -> {
                        val out = requireNotNull(c.getOutputBuffer(index))
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!config && info.size > 0 && track >= 0) {
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            requireNotNull(muxer).writeSampleData(track, out, info)
                            muxed++
                        }
                        c.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                    }

                    // Another status (the old INFO_OUTPUT_BUFFERS_CHANGED): counted, so a codec repeating it cannot spin here.
                    else -> {
                        if (++idle > EOS_TRIES) return false
                    }
                }
            }
        }

        fun release() {
            codec?.let {
                runCatching { it.stop() }
                // A broken encoder's release must not skip the muxer's (or, in record(), the microphone's).
                runCatching { it.release() }
            }
            codec = null
            muxer?.let { runCatching { it.release() } }
            muxer = null
        }
    }

    companion object {
        private const val TAG = "VoiceRecorder"
        private const val NANOS = 1_000_000_000L
        const val CHUNK_FRAMES = 1024

        /** Silence after the last frame of a file ([AacEncoder.close]): four AAC frames. */
        internal const val TAIL_PAD_FRAMES = 4 * 1024
        private const val MAX_PENDING_FRAMES = 10 * AudioRecordMic.SAMPLE_RATE
        private const val BIT_RATE = 96_000
        private const val TIMEOUT_US = 10_000L
        private const val EOS_TRIES = 200

        /**
         * How long an encoder may refuse input before the recording ends: under [finish]'s first
         * join ([JOIN_MS]), so an encoder that stops taking input (its calls still timing out) has let
         * go of the microphone by the time that join returns; one whose calls block for seconds takes
         * longer (see [CodecWatch]). A working AAC encoder takes a buffer within milliseconds.
         */
        internal const val ENCODER_STALL_NS = 2_500_000_000L
        private const val JOIN_MS = 3_000L
        private const val LATE_STOP_NS = 1_500_000_000L

        /** The newest frames wait this long before they are encoded: a pause that arrives late can still cut that far back. */
        private const val HOLDBACK_FRAMES = AudioRecordMic.SAMPLE_RATE / 5L

        /** How often a recording held by Pause both looks again whether it ended. */
        private const val HOLD_WAIT_MS = 250L

        /** At most this much silence is put in for a microphone that started late: a wrong timestamp, else. */
        private const val MAX_SILENCE_FRAMES = AudioRecordMic.SAMPLE_RATE.toLong()

        /**
         * Frames the AAC encoder puts before the sound (its priming), which
         * players then play as silence: the file starts this many frames
         * later, so the words still land on their picture. Measured on the
         * export (see docs/architecture.md, Voice recording).
         */
        const val ENCODER_DELAY_FRAMES = 2048L

        /** Android's software AAC encoder (Codec2, then the older OMX name), which every phone has. */
        private val KNOWN_ENCODERS = setOf("c2.android.aac.encoder", "OMX.google.aac.encoder")
    }
}
