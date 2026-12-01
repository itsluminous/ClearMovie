package com.itsluminous.clearmovie.ui.editor

import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice

/**
 * The voices a voice dropdown offers (cm-voice-phone-tts): No change, the voice pack's voices
 * ([pack], empty where the pack cannot run) and those of the other sources ([others], such as the
 * phone's own offline voices), in that order. The Record voice sheet, a voice item's panel, Type
 * the words and a preset's default voice all read this one list.
 */
data class VoiceMenu(
    val pack: List<VoiceChoice> = emptyList(),
    val others: List<VoiceChoice> = emptyList(),
) {
    /** Every voice but No change. */
    val voices: List<VoiceChoice> get() = pack + others

    /** Whether there is any voice to offer besides No change. */
    val any: Boolean get() = pack.isNotEmpty() || others.isNotEmpty()

    /** No change, then every voice. */
    fun all(): List<VoiceChoice> = listOf(VoiceChoice.NONE) + voices

    /** The voices that say [language], No change first unless not [allowNone]. */
    fun forLanguage(
        language: SpokenLanguage,
        allowNone: Boolean = true,
    ): List<VoiceChoice> = listOfNotNull(VoiceChoice.NONE.takeIf { allowNone }) + voices.filter { it.speaks(language) }

    /** Whether [voice] is offered here (No change always is). */
    fun has(voice: VoiceChoice): Boolean = voice == VoiceChoice.NONE || voice in voices

    /**
     * [voice], or for [language] it cannot say: for a pack voice the pack's Indian voice of the same
     * gender (as before); for another source's voice that source's first voice in [language], else
     * the pack's Indian female voice where the pack runs, else the first voice made on the phone
     * that says it (never a Gemini voice the user did not pick), else No change.
     */
    fun fallback(
        voice: VoiceChoice,
        language: SpokenLanguage,
    ): VoiceChoice =
        when {
            voice.speaks(language) -> {
                voice
            }

            voice.source == VoiceChoice.Source.PACK -> {
                voice.forLanguage(language)
            }

            else -> {
                others.firstOrNull { it.source == voice.source && it.speaks(language) }
                    ?: voice.forLanguage(language).takeIf { pack.isNotEmpty() }
                    // Never a voice made online (Gemini) the user did not pick (cm-voice-pick-sheet).
                    ?: voices.firstOrNull { it.speaks(language) && it.source != VoiceChoice.Source.GEMINI }
                    ?: VoiceChoice.NONE
            }
        }

    /** The number [voice] is shown with among the phone voices of its locale, when there is more than one (null: none). */
    fun number(voice: PhoneVoice): Int? {
        val group = others.filter { it is PhoneVoice && it.locale == voice.locale }
        val at = group.indexOf(voice)
        return if (group.size > 1 && at >= 0) at + 1 else null
    }
}
