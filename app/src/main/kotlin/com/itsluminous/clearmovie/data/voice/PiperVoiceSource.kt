package com.itsluminous.clearmovie.data.voice

import com.itsluminous.clearmovie.domain.model.PiperVoice
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase

/**
 * Piper's two Hindi voices as a [VoiceSource] (cm-voice-piper). They come in an add-on of the
 * voice pack and run on its engine, so they are offered wherever the pack runs and its Piper
 * add-on is listed, whether or not it is added yet (choosing one asks for it, as a pack voice
 * does), and [tools] speaks them, under the same lock as adding and removing the pack's files.
 */
class PiperVoiceSource(
    private val tools: VoiceTools,
) : VoiceSource {
    override val kind: VoiceChoice.Source get() = VoiceChoice.Source.PIPER

    override fun voices(): List<VoiceChoice> {
        val manifest = tools.manifest ?: return emptyList()
        if (!tools.supported || tools.engineWorks == false || manifest.piper().isEmpty()) return emptyList()
        return PiperVoice.entries
    }

    override fun speak(
        projectId: ProjectId,
        phrases: List<VoicePhrase>,
        voice: VoiceChoice,
        language: SpokenLanguage,
        lengthMs: Long?,
        progress: (Float) -> Unit,
    ): SpokenVoice {
        require(voice is PiperVoice) { "not a Piper voice" }
        return tools.speak(projectId, phrases, voice, language, lengthMs, progress)
    }
}
