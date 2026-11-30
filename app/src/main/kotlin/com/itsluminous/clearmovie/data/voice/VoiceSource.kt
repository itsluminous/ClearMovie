package com.itsluminous.clearmovie.data.voice

import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * One place voices come from (cm-voice-phone-tts): the voice pack ([VoiceTools]), the phone's
 * own text-to-speech ([PhoneVoiceSource]) and Google Gemini's ([GeminiVoiceSource],
 * cm-voice-gemini). Each speaks the voices of its
 * [kind]; the editor asks the source of a voice to speak it, and every source makes the same
 * kind of file (AAC in M4A, each phrase at its time, [SpokenVoices]), so the plan,
 * loudness and ducking treat them alike. A source must not use the network unless the app's
 * network rules say it may. Call off the main thread.
 */
interface VoiceSource {
    /** The voices this source speaks. */
    val kind: VoiceChoice.Source

    /**
     * The source's voices on this phone now, in menu order (may wait for the engine; empty without
     * one), or null when they could not be listed now (an engine slow to start): worth asking again.
     */
    fun voices(): List<VoiceChoice>?

    /**
     * Tells when [voices] may have changed while the app runs (cm-voice-gemini: Gemini voices turned
     * on or off, or the key saved or removed, in Settings over the editor), so the menu lists them
     * again. Most sources' voices do not change this way.
     */
    val changes: Flow<Unit> get() = emptyFlow()

    /**
     * [phrases] spoken in [voice] into a new file of project [projectId]. A recording's phrases
     * keep their times and the file is [lengthMs] long (the recording's own length); typed
     * phrases ([lengthMs] null) are spoken one after another and get their times here.
     * [progress] gets the share of the phrases said, from 0 once the voice is ready to 1, and NaN
     * between the steps of getting ready (no figure yet); it may throw to stop the job there.
     */
    fun speak(
        projectId: ProjectId,
        phrases: List<VoicePhrase>,
        voice: VoiceChoice,
        language: SpokenLanguage,
        lengthMs: Long?,
        progress: (Float) -> Unit,
    ): SpokenVoice
}

/** The voice sources besides the voice pack, in menu order (cm-voice-phone-tts); a new source is added here. */
class VoiceSources(
    val list: List<VoiceSource>,
) {
    companion object {
        val NONE = VoiceSources(emptyList())
    }
}

/**
 * A job's progress that can also be told of a wait (cm-gemini-rate-limit): a source that must sit
 * out a limit before it can go on (Gemini's per-minute limit) tells [waiting] each step of the
 * wait, so the editor shows the time left, and a Stop it throws ends the wait there. Progress
 * reported again ends the wait.
 */
interface VoiceWaits : (Float) -> Unit {
    /** [seconds] (at least 1) more to wait before the source goes on; [asked] when the server said how long. */
    fun waiting(
        seconds: Int,
        asked: Boolean,
    )
}
