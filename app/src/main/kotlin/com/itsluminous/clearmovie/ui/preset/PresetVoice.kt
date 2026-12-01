package com.itsluminous.clearmovie.ui.preset

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.ui.editor.VoiceFields
import com.itsluminous.clearmovie.ui.editor.VoiceMenu

const val PRESET_VOICE_TAG = "preset_voice"
const val PRESET_VOICE_CHOICE_TAG = "preset_default_voice"
const val PRESET_VOICE_LANGUAGE_TAG = "preset_default_voice_language"

/**
 * The preset's default language and voice (cm-preset-voice-default, cm-voice-pick-sheet): what a
 * new voice recording in its videos starts in, Language first, then the voices that say it, from
 * the voice sheet's own list ([menu]: the pack's voices where it runs, and the phone's own offline
 * voices, cm-voice-phone-tts). A voice this phone does not offer shows as No change, which is what
 * recordings get here; the preset keeps the voice it has. Each video can still pick another.
 */
@Composable
internal fun VoiceDefaultCard(
    voice: VoiceChoice,
    language: SpokenLanguage,
    menu: VoiceMenu,
    onVoice: (VoiceChoice) -> Unit,
    onLanguage: (SpokenLanguage) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.testTag(PRESET_VOICE_TAG),
    ) {
        // 24dp under the fields, as under the last row of the Animation and transition card.
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 24.dp).fillMaxWidth()) {
            Text(stringResource(R.string.preset_voice_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.preset_voice_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            VoiceFields(
                voice = if (menu.has(voice)) voice else VoiceChoice.NONE,
                language = language,
                menu = menu,
                onVoice = onVoice,
                onLanguage = onLanguage,
                forRecording = false,
                voiceTag = PRESET_VOICE_CHOICE_TAG,
                languageTag = PRESET_VOICE_LANGUAGE_TAG,
            )
        }
    }
}
