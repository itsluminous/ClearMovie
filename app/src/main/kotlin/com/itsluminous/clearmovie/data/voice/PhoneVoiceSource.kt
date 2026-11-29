package com.itsluminous.clearmovie.data.voice

import android.util.Log
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.voice.PhoneVoices
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The phone's own voices as a [VoiceSource] (cm-voice-phone-tts): the offline Hindi and Indian,
 * British and American English voices of the phone's text-to-speech engines. Each phrase is
 * written to a WAV file in [scratch] by the engine, read back and deleted, then the phrases are
 * fitted and written as the voice pack's are ([SpokenVoices]). It needs nothing from the voice
 * pack; finding the words of a recording still does (its recognizer).
 */
class PhoneVoiceSource(
    private val tts: () -> PhoneTts,
    private val recordings: VoiceRecordings,
    private val scratch: File,
) : VoiceSource {
    override val kind: VoiceChoice.Source get() = VoiceChoice.Source.PHONE

    /** True while a job speaks: its phrase files are its own. */
    private val busy = AtomicBoolean(false)

    override fun voices(): List<VoiceChoice>? {
        // A phrase file left by a job the app did not live to finish (the words, as sound) goes now, unless one runs.
        if (busy.compareAndSet(false, true)) {
            try {
                scratch.listFiles()?.forEach { it.delete() }
            } finally {
                busy.set(false)
            }
        }
        val all = runCatching { tts().voices() }.getOrNull() ?: return null
        return PhoneVoices.offered(all)
    }

    override fun speak(
        projectId: ProjectId,
        phrases: List<VoicePhrase>,
        voice: VoiceChoice,
        language: SpokenLanguage,
        lengthMs: Long?,
        progress: (Float) -> Unit,
    ): SpokenVoice =
        synchronized(this) {
            busy.set(true)
            try {
                speakLocked(projectId, phrases, voice, language, lengthMs, progress)
            } finally {
                busy.set(false)
            }
        }

    private fun speakLocked(
        projectId: ProjectId,
        phrases: List<VoicePhrase>,
        voice: VoiceChoice,
        language: SpokenLanguage,
        lengthMs: Long?,
        progress: (Float) -> Unit,
    ): SpokenVoice =
        run {
            val phone = requireNotNull(voice as? PhoneVoice) { "not a phone voice" }
            require(phone.speaks(language)) { "That voice can't say these words" }
            val said = phrases.filter { it.text.isNotBlank() }
            if (said.isEmpty()) throw VoiceFailure(VoiceFailure.Reason.NO_WORDS)
            if ((lengthMs ?: 0) > PackVoiceTools.MAX_MS) throw VoiceFailure(VoiceFailure.Reason.TOO_LONG)
            val start = System.nanoTime()
            progress(Float.NaN)
            // A file left by a job the app did not live to finish goes first.
            scratch.mkdirs()
            scratch.listFiles()?.forEach { it.delete() }
            // An engine that could not be reached now (starting, or busy) is worth trying again.
            val spoken =
                (tts().open(phone.engine) ?: throw VoiceFailure(VoiceFailure.Reason.FAILED)).use { session ->
                    progress(0f)
                    val phraseVoice =
                        object : PhraseVoice {
                            private var first = 0
                            private var files = 0
                            override val rate: Int get() = first

                            override fun say(
                                index: Int,
                                speed: Float,
                            ): ShortArray {
                                val shown = index.toFloat() / said.size * SAYING_SHARE
                                // A file of its own each time: an engine told to stop may still write to the last one.
                                val wav = File(scratch, "phrase-${++files}.wav")
                                try {
                                    if (!session.say(phone, said[index].text, speed, wav) { progress(shown) }) {
                                        throw VoiceFailure(VoiceFailure.Reason.FAILED)
                                    }
                                    val pcm = Wav.read(wav, PHRASE_MAX_MS) ?: throw VoiceFailure(VoiceFailure.Reason.FAILED)
                                    // Every phrase at the first one's rate, which the AAC encoder takes.
                                    if (first == 0) first = aacRate(pcm.rate)
                                    return AudioPcm.resample(pcm.samples, pcm.rate, first)
                                } finally {
                                    wav.delete()
                                }
                            }
                        }
                    SpokenVoices.say(said, lengthMs, phraseVoice, progress)
                }
            val result = SpokenVoices.write(projectId, said, lengthMs, spoken, recordings, emptyList(), progress)
            // Only the time and the length, never the words (cm-voice-progress).
            Log.i(TAG, "Phone voice made in ${(System.nanoTime() - start) / 1_000_000} ms; ${result.lengthMs} ms long")
            result
        }

    internal companion object {
        private const val TAG = "PhoneVoice"

        /** The rate a voice whose engine writes [rate] is kept at: the next AAC rate up, never down. */
        fun aacRate(rate: Int): Int = AAC_RATES.filter { it >= rate }.minOrNull() ?: AAC_RATES.max()

        /** The share of the progress shown while a phrase is being said: as [SpokenVoices.say] reports it. */
        const val SAYING_SHARE = 0.9f

        /** The longest one phrase may be (at most 500 letters). */
        const val PHRASE_MAX_MS = 3L * 60 * 1000

        /**
         * The rates the AAC encoder takes for certain at the voice files' 96 kbit/s; an engine's
         * other rate is resampled up to the next one (never down, so nothing aliases; [Wav] reads
         * at most 48 kHz).
         */
        val AAC_RATES = listOf(16_000, 22_050, 24_000, 32_000, 44_100, 48_000)
    }
}
