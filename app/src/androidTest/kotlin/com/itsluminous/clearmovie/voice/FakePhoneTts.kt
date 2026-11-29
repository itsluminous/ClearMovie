package com.itsluminous.clearmovie.voice

import com.itsluminous.clearmovie.data.voice.PhoneTts
import com.itsluminous.clearmovie.data.voice.VoiceFailure
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.voice.PhoneTtsVoice
import com.itsluminous.clearmovie.domain.voice.PhoneVoices
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.sin

/**
 * A stand-in for the phone's text-to-speech (cm-voice-phone-tts: the emulator has no engine). It
 * offers two offline Hindi voices and one Indian English one, plus a network voice, one not
 * installed and Google's Hindi language alias (never offered), with the features Google lists, and "says" each phrase as a WAV file the way an engine does: 16-bit
 * mono at [RATE], a tone of [TONE_HZ] in syllable-like bursts, [MS_PER_LETTER] per letter at its
 * own pace and shorter when faster, the header written once the sound is (as Android's
 * FileSynthesisCallback does).
 */
class FakePhoneTts : PhoneTts {
    /** What was said: voice name, text and speed. */
    val said = CopyOnWriteArrayList<Triple<String, String, Float>>()

    @Volatile
    var listed = 0

    override fun voices(): List<PhoneTtsVoice> {
        listed++
        return VOICES
    }

    override fun open(engine: String): PhoneTts.Session? =
        if (engine != ENGINE) {
            null
        } else {
            object : PhoneTts.Session {
                override fun say(
                    voice: PhoneVoice,
                    text: String,
                    speed: Float,
                    out: File,
                    poll: () -> Unit,
                ): Boolean {
                    val v = VOICES.firstOrNull { it.name == voice.voiceName } ?: throw VoiceFailure(VoiceFailure.Reason.NO_VOICE)
                    if (!PhoneVoices.offline(v.networkRequired, v.features)) throw VoiceFailure(VoiceFailure.Reason.NO_VOICE)
                    poll()
                    said += Triple(voice.voiceName, text, speed)
                    write(out, (text.codePointCount(0, text.length) * MS_PER_LETTER / speed).toLong())
                    return true
                }

                override fun close() = Unit
            }
        }

    private fun write(
        out: File,
        ms: Long,
    ) {
        val n = (ms * RATE / 1000).toInt()
        val pcm = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            // Bursts of 180 ms with 60 ms between them, like syllables.
            val on = (i * 1000L / RATE) % 240 < 180
            val s = if (on) 0.3 * sin(2 * PI * TONE_HZ * t) else 0.0
            pcm.putShort((s * Short.MAX_VALUE).toInt().toShort())
        }
        RandomAccessFile(out, "rw").use { f ->
            f.setLength(0)
            f.seek(44)
            f.write(pcm.array())
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray())
            h
                .put("fmt ".toByteArray())
                .putInt(16)
                .putShort(1)
                .putShort(1)
                .putInt(RATE)
                .putInt(RATE * 2)
                .putShort(2)
                .putShort(16)
            h.put("data".toByteArray()).putInt(n * 2)
            f.seek(0)
            f.write(h.array())
        }
    }

    companion object {
        const val ENGINE = "com.google.android.tts"
        const val RATE = 24_000
        const val TONE_HZ = 440.0
        const val MS_PER_LETTER = 70
        const val HINDI_1 = "hi-in-x-hia-local"
        const val HINDI_2 = "hi-in-x-hid-local"
        const val INDIAN_ENGLISH = "en-in-x-ene-local"

        /** The features Google's engine lists on every voice (its real engine does). */
        private val GOOGLE = setOf("networkTimeoutMs", "networkRetriesCount")

        val VOICES =
            listOf(
                PhoneTtsVoice(ENGINE, HINDI_1, "hi-IN", false, GOOGLE, 400),
                PhoneTtsVoice(ENGINE, HINDI_2, "hi-IN", false, GOOGLE, 400),
                PhoneTtsVoice(ENGINE, "hi-in-x-hia-network", "hi-IN", true, GOOGLE, 400),
                PhoneTtsVoice(ENGINE, "hi-in-x-hie-local", "hi-IN", false, GOOGLE + "notInstalled", 400),
                PhoneTtsVoice(ENGINE, "hi-IN-language", "hi-IN", false, GOOGLE + "legacySetLanguageVoice", 400),
                PhoneTtsVoice(ENGINE, INDIAN_ENGLISH, "en-IN", false, GOOGLE, 400),
            )
    }
}
