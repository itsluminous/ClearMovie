package com.itsluminous.clearmovie.data.voice

import com.itsluminous.clearmovie.data.record.VoiceRecorder
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.voice.PhraseFit
import com.itsluminous.clearmovie.domain.voice.Phrases
import java.io.File

/** How a voice source says the phrases of one job: each at a speed, as 16-bit mono samples at [rate]. */
interface PhraseVoice {
    /** The sample rate of what [say] gives; read only after the first [say]. */
    val rate: Int

    /** Phrase [index] said at [speed] (1 is the voice's own pace). */
    fun say(
        index: Int,
        speed: Float,
    ): ShortArray
}

/**
 * The part of making a voice that every source shares (cm-voice-phone-tts): each phrase said at
 * its time, up to [PhraseFit]'s faster pace when it would run into the next, cut with a short
 * fade where it still does; typed phrases one after another; then the file, AAC in M4A, as a
 * recording is, so trims, splits, loudness and ducking treat it the same.
 */
object SpokenVoices {
    /** The share of a voice's progress for saying its phrases; the rest is writing its file. */
    private const val PHRASES_SHARE = 0.9f
    private const val FADE_MS = 30

    /** The phrases of one job said, before they are placed: each one's samples, at [rate]. */
    class Said internal constructor(
        val audio: List<ShortArray>,
        val rate: Int,
    )

    /**
     * [said] (none blank) spoken by [voice]: a recording's phrases ([lengthMs] its length) each
     * fitted before the next one starts, typed phrases ([lengthMs] null) at the voice's pace.
     * [progress] gets the share said; it may throw to stop the job there.
     */
    fun say(
        said: List<VoicePhrase>,
        lengthMs: Long?,
        voice: PhraseVoice,
        progress: (Float) -> Unit,
    ): Said {
        require(said.isNotEmpty())
        val spoken = mutableListOf<ShortArray>()
        said.forEachIndexed { i, p ->
            var audio = voice.say(i, 1f)
            if (lengthMs != null) {
                val next = said.getOrNull(i + 1)?.startMs ?: lengthMs
                val fit = PhraseFit.of(audio.size * 1000L / voice.rate, next - p.startMs - PhraseFit.BREATH_MS)
                if (fit.speed > 1f) audio = voice.say(i, fit.speed)
            }
            spoken += audio
            progress((i + 1f) / said.size * PHRASES_SHARE)
        }
        return Said(spoken, voice.rate)
    }

    /**
     * [spoken], the phrases [said] as [say] gave them, placed into a new file of [projectId]: a
     * recording's phrases at their times in a file [lengthMs] long, or typed phrases ([lengthMs]
     * null) one after another. [progress]'s last call, as the file is kept, is the last point a
     * Stop takes effect: then nothing is kept.
     */
    fun write(
        projectId: ProjectId,
        said: List<VoicePhrase>,
        lengthMs: Long?,
        spoken: Said,
        recordings: VoiceRecordings,
        byRule: List<String>,
        progress: (Float) -> Unit,
    ): SpokenVoice {
        val rate = spoken.rate
        val audio = spoken.audio
        require(audio.size == said.size && said.isNotEmpty())
        // Typed words start after the encoder's priming (which writeAac leaves out), so their first sound is kept.
        val lead = VoiceRecorder.ENCODER_DELAY_FRAMES * 1000 / rate + 1
        val starts =
            if (lengthMs == null) {
                Phrases.placeTyped(audio.map { it.size * 1000L / rate }).map { it + lead }
            } else {
                said.map { it.startMs }
            }
        val total = lengthMs ?: (starts.last() + audio.last().size * 1000L / rate + Phrases.TYPED_GAP_MS)
        val buffer = ShortArray((total * rate / 1000).toInt() + 1)
        audio.forEachIndexed { i, a ->
            val at = (starts[i] * rate / 1000).toInt()
            // A phrase that still runs into the next one ends where it starts, with a short fade.
            val end =
                minOf(
                    a.size,
                    (starts.getOrNull(i + 1)?.let { (it - starts[i]) * rate / 1000 }?.toInt() ?: a.size),
                    buffer.size - at,
                )
            val fade = rate * FADE_MS / 1000
            for (k in 0 until end) {
                val g = if (end < a.size && k > end - fade) (end - k).toFloat() / fade else 1f
                buffer[at + k] = (a[k] * g).toInt().toShort()
            }
        }
        val pending = recordings.newRecording(projectId)
        val ok = writeAac(buffer, rate, pending.part)
        val stopped = runCatching { progress(1f) }.exceptionOrNull()
        if (stopped != null || !ok || !recordings.keep(pending)) {
            recordings.discard(pending)
            throw stopped ?: VoiceFailure(VoiceFailure.Reason.FAILED)
        }
        return SpokenVoice(
            pending.ref,
            said.mapIndexed { i, p -> p.copy(startMs = starts[i]) },
            total,
            byRule.distinct(),
            audio.indices.filter { i ->
                starts.getOrNull(i + 1)?.let { audio[i].size * 1000L / rate > it - starts[i] } == true
            },
        )
    }

    /**
     * Writes [pcm] as AAC-LC in M4A. The encoder's priming plays as silence
     * at the start, so the first frames of [pcm] are left out to match:
     * the words then land at their times, as in a recording.
     */
    private fun writeAac(
        pcm: ShortArray,
        rate: Int,
        file: File,
    ): Boolean {
        val encoder = VoiceRecorder.AacEncoder(file, rate)
        return try {
            encoder.open()
            val skip = VoiceRecorder.ENCODER_DELAY_FRAMES
            var at = 0L
            val chunk = VoiceRecorder.CHUNK_FRAMES
            while (at < pcm.size) {
                val n = minOf(chunk.toLong(), pcm.size - at).toInt()
                encoder.feed(at, pcm.copyOfRange(at.toInt(), at.toInt() + n), from = skip, end = null)
                at += n
            }
            encoder.close()
        } catch (e: Exception) {
            file.delete()
            false
        } finally {
            encoder.release()
        }
    }
}
