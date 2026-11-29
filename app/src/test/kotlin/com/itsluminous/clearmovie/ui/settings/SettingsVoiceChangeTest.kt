package com.itsluminous.clearmovie.ui.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.files.StorageReport
import com.itsluminous.clearmovie.data.voice.HindiOnPhone
import com.itsluminous.clearmovie.data.voice.PackDownloadState
import com.itsluminous.clearmovie.data.voice.PackProgress
import com.itsluminous.clearmovie.domain.model.AppSettings
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Settings' Change voice (cm-voice-toggle): the switch, and what Storage shows with it off: with no
 * voice pack on the phone, neither it nor its Hindi rows; with it here, all of them, to remove.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsVoiceChangeTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int) = context.getString(id)

    private val hd = VoicePackFile("speech-hindi-hd.zip", VoicePackFile.SPEECH_HI_HD, 350_000_000, 890_000_000, 1, "a".repeat(64))
    private val standard = VoicePackFile("speech-hindi.zip", VoicePackFile.SPEECH_HI, 44_000_000, 82_000_000, 1, "b".repeat(64))

    private fun offer(
        download: PackDownloadState = PackDownloadState.Idle,
        onPhone: HindiOnPhone = HindiOnPhone(),
    ) = HindiHdOffer(
        HindiModel.LIGHT,
        if (onPhone.hd) emptyList() else listOf(hd),
        download,
        onPhone,
        standardFiles = listOf(standard),
        hdNames = setOf(hd.file),
    )

    private val turned = mutableListOf<Boolean>()

    private fun show(
        on: Boolean?,
        packBytes: Long,
        hindi: HindiHdOffer? = offer(),
        supported: Boolean = true,
    ) {
        var current by mutableStateOf(on)
        compose.setContent {
            ClearMovieTheme(dynamicColor = false) {
                SettingsScreen(
                    settings = AppSettings(),
                    dynamicColorSupported = true,
                    languages = emptyList(),
                    selectedLanguageTag = null,
                    versionName = "0.1.0",
                    onBack = {},
                    onThemeModeSelected = {},
                    onDynamicColorChanged = {},
                    onLanguageSelected = {},
                    storage = StorageReport(emptyList(), presetBytes = 12_000_000, cacheBytes = 3_000_000),
                    voicePackBytes = packBytes,
                    hindiHd = hindi,
                    voiceChange = current,
                    voiceChangeSupported = supported,
                    onVoiceChange = {
                        turned += it
                        current = it
                    },
                )
            }
        }
    }

    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `the switch says what it does, and turning it on shows the Hindi rows`() {
        show(on = false, packBytes = 0)
        compose.onNodeWithText(string(R.string.settings_voice_change)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(string(R.string.settings_voice_change_summary)).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_VOICE_CHANGE_TAG).assertIsOff()
        assertThat(shown(SETTINGS_HINDI_HD_TAG)).isFalse()
        compose.onNodeWithTag(SETTINGS_VOICE_CHANGE_TAG).performClick()
        assertThat(turned).containsExactly(true)
        compose.onNodeWithTag(SETTINGS_VOICE_CHANGE_TAG).assertIsOn()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_STANDARD_HINDI_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `off without the voice pack, Storage has no voice pack and no Hindi rows`() {
        show(on = false, packBytes = 0)
        assertThat(shown(SETTINGS_REMOVE_PACK_TAG)).isFalse()
        assertThat(shown(SETTINGS_HINDI_HD_TAG)).isFalse()
        assertThat(shown(SETTINGS_STANDARD_HINDI_TAG)).isFalse()
        compose.onNodeWithTag(SETTINGS_STORAGE_PRESETS_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `off with the voice pack and Hindi HD on the phone, both stay to remove, with nothing to download`() {
        show(on = false, packBytes = 290_000_000, hindi = offer(onPhone = HindiOnPhone(hdBytes = 890_000_000)))
        compose.onNodeWithTag(SETTINGS_REMOVE_PACK_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(string(R.string.settings_storage_voice_pack_includes)).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_REMOVE_TAG).performScrollTo().assertIsDisplayed()
        // Standard Hindi is not on the phone, and nothing offers a download.
        assertThat(shown(SETTINGS_STANDARD_HINDI_TAG)).isFalse()
        assertThat(shown(SETTINGS_HINDI_HD_DOWNLOAD_TAG)).isFalse()
        assertThat(shown(SETTINGS_STANDARD_HINDI_DOWNLOAD_TAG)).isFalse()
    }

    @Test
    fun `off with Hindi HD partly here, it offers Remove and says it is added, without its download`() {
        show(on = false, packBytes = 290_000_000, hindi = offer(onPhone = HindiOnPhone(hdBytes = 890_000_000)).copy(files = listOf(hd)))
        compose.onNodeWithTag(SETTINGS_HINDI_HD_REMOVE_TAG).performScrollTo().assertIsDisplayed()
        assertThat(shown(SETTINGS_HINDI_HD_DOWNLOAD_TAG)).isFalse()
    }

    @Test
    fun `off with the voice pack but no Hindi on the phone, only the pack's row shows`() {
        show(on = false, packBytes = 290_000_000)
        compose.onNodeWithTag(SETTINGS_REMOVE_PACK_TAG).performScrollTo().assertIsDisplayed()
        assertThat(shown(SETTINGS_HINDI_HD_TAG)).isFalse()
        assertThat(shown(SETTINGS_STANDARD_HINDI_TAG)).isFalse()
    }

    @Test
    fun `on, Storage shows the voice pack and both Hindi rows as before`() {
        show(on = true, packBytes = 290_000_000)
        compose.onNodeWithTag(SETTINGS_VOICE_CHANGE_TAG).assertIsOn()
        compose.onNodeWithTag(SETTINGS_REMOVE_PACK_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_HINDI_HD_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_STANDARD_HINDI_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `off without the pack, a download under way does not bring the Hindi rows back`() {
        show(on = false, packBytes = 0, hindi = offer(PackDownloadState.Running("w", PackProgress(1, 10), setOf(hd.file))))
        assertThat(shown(SETTINGS_HINDI_HD_TAG)).isFalse()
    }

    @Test
    fun `not read yet, neither the switch nor the Hindi rows show`() {
        show(on = null, packBytes = 0)
        assertThat(shown(SETTINGS_VOICE_CHANGE_TAG)).isFalse()
        assertThat(shown(SETTINGS_HINDI_HD_TAG)).isFalse()
    }

    @Test
    fun `where the voice pack cannot run the switch still works, for the phone's own voices, and no Hindi download shows`() {
        // cm-voice-phone-tts: the phone's own voices may run where the pack cannot, and the switch hides them too.
        show(on = true, packBytes = 0, hindi = offer(), supported = false)
        assertThat(shown(SETTINGS_HINDI_HD_TAG)).isFalse()
        compose
            .onNodeWithTag(SETTINGS_VOICE_CHANGE_TAG)
            .performScrollTo()
            .assertIsOn()
            .assertIsEnabled()
        compose.onNodeWithText(string(R.string.settings_voice_change_summary)).assertIsDisplayed()
    }
}
