package com.itsluminous.clearmovie.data.voice

import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.voice.PhoneTtsVoice
import java.io.File
import java.io.RandomAccessFile

/**
 * The phone's own text-to-speech engines (cm-voice-phone-tts), behind a seam tests replace (the
 * emulator has no engine). [AndroidPhoneTts] is Android's TextToSpeech. Blocking: call off the
 * main thread.
 */
interface PhoneTts {
    /**
     * Every voice of every engine that came with the phone, as the engines report them; empty
     * without one, and null when an engine could not be reached or read now (worth asking again).
     */
    fun voices(): List<PhoneTtsVoice>?

    /**
     * A connection to [engine] for one job, or null when it could not be reached now (it may be
     * starting, or busy: worth trying again). Throws [VoiceFailure] with
     * [VoiceFailure.Reason.NO_VOICE] when the phone has no such engine, or it did not come with
     * the phone.
     */
    fun open(engine: String): Session?

    /** One engine, connected. */
    interface Session : AutoCloseable {
        /**
         * Says [text] in [voice] at [speed] (1 is its own pace) into [out], a WAV file. True when
         * the file was written. Throws [VoiceFailure] with [VoiceFailure.Reason.NO_VOICE] when
         * the engine no longer has the voice, it is no longer an offline voice of its locale
         * ([com.itsluminous.clearmovie.domain.voice.PhoneVoices.offline]), or the engine refuses
         * it. [poll] runs while the engine works, and may throw to stop it.
         */
        fun say(
            voice: PhoneVoice,
            text: String,
            speed: Float,
            out: File,
            poll: () -> Unit,
        ): Boolean
    }

    companion object {
        /** No engine: the phone offers no voices of its own. */
        val NONE =
            object : PhoneTts {
                override fun voices() = emptyList<PhoneTtsVoice>()

                override fun open(engine: String): Session? = null
            }

        /**
         * The most a phrase's WAV file may hold (3 minutes of 48 kHz stereo 16-bit, about 35 MB): an
         * engine writing more is stopped, and [Wav] reads no more.
         */
        const val MAX_WAV_BYTES = 3L * 60 * 48_000 * 2 * 2 + 1024
    }
}

/** Reads the WAV files text-to-speech engines write (cm-voice-phone-tts). */
object Wav {
    /** Mono 16-bit samples at [rate]. */
    class Pcm(
        val samples: ShortArray,
        val rate: Int,
    )

    private const val PCM = 1
    private const val FLOAT = 3
    private const val EXTENSIBLE = 0xFFFE

    /**
     * The sound of [file] as mono 16-bit samples (channels mixed), at most [maxMs] of it; null
     * when it is not a WAV file this reads (mono or stereo, at most 48 kHz, PCM of 8, 16, 24 or
     * 32 bits, or 32-bit float).
     */
    fun read(
        file: File,
        maxMs: Long,
    ): Pcm? =
        runCatching {
            RandomAccessFile(file, "r").use { f ->
                val head = ByteArray(12)
                if (f.length() < 12 || f.length() > PhoneTts.MAX_WAV_BYTES) return null
                f.readFully(head)
                if (String(head, 0, 4, Charsets.US_ASCII) != "RIFF" || String(head, 8, 4, Charsets.US_ASCII) != "WAVE") return null
                var format = -1
                var channels = 0
                var rate = 0
                var bits = 0
                while (f.filePointer + 8 <= f.length()) {
                    val id = ByteArray(4).also { f.readFully(it) }.toString(Charsets.US_ASCII)
                    val size = Integer.toUnsignedLong(Integer.reverseBytes(f.readInt()))
                    val start = f.filePointer
                    when (id) {
                        "fmt " -> {
                            if (size < 16) return null
                            val b = ByteArray(minOf(size, 40).toInt()).also { f.readFully(it) }
                            format = le16(b, 0)
                            channels = le16(b, 2)
                            rate = le32(b, 4)
                            bits = le16(b, 14)
                            if (format == EXTENSIBLE && b.size >= 26) format = le16(b, 24)
                        }

                        "data" -> {
                            // Mono or stereo up to 48 kHz: what engines write, and a bound on the memory a broken one can take.
                            if (format < 0 || channels !in 1..2 || rate !in 4_000..48_000) return null
                            val bytesPer = bits / 8
                            if (bits % 8 != 0 || bytesPer !in 1..4) return null
                            if (format != PCM && !(format == FLOAT && bits == 32)) return null
                            // An engine stopped before it finished may leave the size unset: the rest of the file is the sound.
                            val left = f.length() - start
                            val bytes = if (size == 0L || size > left) left else size
                            val frame = bytesPer * channels
                            val frames = minOf(bytes / frame, maxMs * rate / 1000).toInt()
                            val data = ByteArray(frames * frame).also { f.readFully(it) }
                            return Pcm(mix(data, frames, channels, bytesPer, format == FLOAT), rate)
                        }
                    }
                    // Chunks are padded to an even size.
                    f.seek(start + size + (size and 1))
                }
                null
            }
        }.getOrNull()

    private fun mix(
        data: ByteArray,
        frames: Int,
        channels: Int,
        bytesPer: Int,
        float: Boolean,
    ): ShortArray =
        ShortArray(frames) { i ->
            var sum = 0.0
            for (c in 0 until channels) {
                val at = (i * channels + c) * bytesPer
                sum +=
                    when {
                        float -> Float.fromBits(le32(data, at)).coerceIn(-1f, 1f) * Short.MAX_VALUE.toDouble()
                        bytesPer == 1 -> ((data[at].toInt() and 0xFF) - 128) * 256.0
                        bytesPer == 2 -> le16(data, at).toShort().toDouble()
                        bytesPer == 3 -> ((data[at + 2].toInt() shl 8) or (data[at + 1].toInt() and 0xFF)).toDouble()
                        else -> (le32(data, at) shr 16).toDouble()
                    }
            }
            (sum / channels).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

    private fun le16(
        b: ByteArray,
        at: Int,
    ): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun le32(
        b: ByteArray,
        at: Int,
    ): Int = le16(b, at) or (le16(b, at + 2) shl 16)
}
