package com.itsluminous.clearmovie.ui.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.settings.GeminiState
import com.itsluminous.clearmovie.domain.model.AppSettings
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Settings' Gemini voices (cm-voice-gemini): turning them on shows the notice first and does
 * nothing until Agree; the key is masked as it is typed and shown back by its last four
 * characters only; turning off and Remove work even with Change voice off.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsGeminiTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val key = "test-not-a-real-key-0123456789abcdWXYZ"

    private var state by mutableStateOf(GeminiState())
    private var voiceChange by mutableStateOf(true)
    private var agreed = 0
    private var offs = 0
    private val saved = mutableListOf<String>()
    private var removed = 0

    private fun show() {
        compose.setContent {
            ClearMovieTheme(dynamicColor = false) {
                SettingsScreen(
                    settings = AppSettings(),
                    dynamicColorSupported = false,
                    languages = emptyList(),
                    selectedLanguageTag = null,
                    versionName = "0.1.0",
                    onBack = {},
                    onThemeModeSelected = {},
                    onDynamicColorChanged = {},
                    onLanguageSelected = {},
                    voiceChange = voiceChange,
                    gemini = state,
                    onGeminiAgree = {
                        agreed++
                        state = state.copy(on = true)
                    },
                    onGeminiOff = {
                        offs++
                        state = state.copy(on = false)
                    },
                    onGeminiSaveKey = { k, done ->
                        saved += k
                        state = state.copy(keyEnd = k.takeLast(4))
                        done(GeminiKeySave.SAVED)
                    },
                    onGeminiRemoveKey = {
                        removed++
                        state = state.copy(keyEnd = null)
                    },
                )
            }
        }
    }

    private fun string(id: Int) = context.getString(id)

    @Test
    fun `turning Gemini voices on shows the notice, and only Agree turns them on`() {
        show()
        compose
            .onNodeWithTag(SETTINGS_GEMINI_TAG)
            .performScrollTo()
            .assertIsOff()
            .performClick()
        compose.onNodeWithTag(SETTINGS_GEMINI_NOTICE_TAG).assertIsDisplayed()
        for (
        line in
        listOf(
            R.string.settings_gemini_notice_sent,
            R.string.settings_gemini_notice_free_tier,
            R.string.settings_gemini_notice_age,
            R.string.settings_gemini_notice_key,
            R.string.settings_gemini_notice_account,
            R.string.settings_gemini_notice_off,
        )
        ) {
            compose.onNodeWithText(string(line)).assertIsDisplayed()
        }
        // Cancel: still off, nothing agreed.
        compose.onNodeWithText(string(R.string.action_cancel)).performClick()
        compose.onAllNodesWithTag(SETTINGS_GEMINI_NOTICE_TAG).assertCountEquals(0)
        assertThat(agreed).isEqualTo(0)
        compose.onNodeWithTag(SETTINGS_GEMINI_TAG).assertIsOff().performClick()
        compose.onNodeWithTag(SETTINGS_GEMINI_AGREE_TAG).performClick()
        assertThat(agreed).isEqualTo(1)
        compose.onNodeWithTag(SETTINGS_GEMINI_TAG).assertIsOn()
        compose.onNodeWithText(string(R.string.settings_gemini_summary_need_key)).assertIsDisplayed()
        // Off again at once, with no question.
        compose.onNodeWithTag(SETTINGS_GEMINI_TAG).performClick()
        assertThat(offs).isEqualTo(1)
        compose.onAllNodesWithTag(SETTINGS_GEMINI_NOTICE_TAG).assertCountEquals(0)
    }

    @Test
    fun `the key is masked as it is typed, and shown back by its last four characters only`() {
        state = GeminiState(on = true)
        show()
        compose.onNodeWithTag(SETTINGS_GEMINI_KEY_SAVE_TAG).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(SETTINGS_GEMINI_KEY_FIELD_TAG).performTextInput(key)
        // Masked: what the field shows is dots, never the key; and not offered to autofill (a password manager's copy).
        val field = compose.onNodeWithTag(SETTINGS_GEMINI_KEY_FIELD_TAG).fetchSemanticsNode().config
        assertThat(field[SemanticsProperties.EditableText].text).isEqualTo("\u2022".repeat(key.length))
        assertThat(field.contains(SemanticsProperties.Password)).isTrue()
        assertThat(field[SemanticsProperties.ContentDataType]).isEqualTo(ContentDataType.None)
        compose.onNodeWithTag(SETTINGS_GEMINI_KEY_SAVE_TAG).assertIsEnabled().performClick()
        assertThat(saved).containsExactly(key)
        compose.onNodeWithTag(SETTINGS_GEMINI_KEY_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.settings_gemini_key_end, "WXYZ")).assertIsDisplayed()
        compose.onAllNodesWithText(key.dropLast(4), substring = true).assertCountEquals(0)
        compose.onAllNodesWithTag(SETTINGS_GEMINI_KEY_FIELD_TAG).assertCountEquals(0)
        // Remove asks first.
        compose.onNodeWithTag(SETTINGS_GEMINI_KEY_REMOVE_TAG).performClick()
        compose.onNodeWithText(string(R.string.settings_gemini_key_remove_title)).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_REMOVE_CONFIRM_TAG).performClick()
        assertThat(removed).isEqualTo(1)
        compose.onNodeWithTag(SETTINGS_GEMINI_KEY_FIELD_TAG).assertIsDisplayed()
    }

    @Test
    fun `what cannot be a key is not saved, and says so`() {
        state = GeminiState(on = true)
        compose.setContent {
            ClearMovieTheme(dynamicColor = false) {
                GeminiRows(state, true, {}, {}, { _, done -> done(GeminiKeySave.NOT_A_KEY) }, {})
            }
        }
        compose.onNodeWithTag(SETTINGS_GEMINI_KEY_FIELD_TAG).performTextInput("short")
        compose.onNodeWithTag(SETTINGS_GEMINI_KEY_SAVE_TAG).performClick()
        compose.onNodeWithText(string(R.string.settings_gemini_key_not_a_key)).assertIsDisplayed()
    }

    @Test
    fun `with Change voice off they cannot be turned on, but can be turned off and the key removed`() {
        voiceChange = false
        show()
        compose.onAllNodesWithTag(SETTINGS_GEMINI_TAG).assertCountEquals(0)
        state = GeminiState(on = false, keyEnd = "WXYZ")
        compose.waitForIdle()
        compose.onNodeWithTag(SETTINGS_GEMINI_TAG).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.settings_gemini_summary_off)).assertIsDisplayed()
        compose.onNodeWithTag(SETTINGS_GEMINI_KEY_REMOVE_TAG).performScrollTo().assertIsDisplayed()
        // On with no key: no key is taken while voices cannot be used, only turning off.
        state = GeminiState(on = true)
        compose.waitForIdle()
        compose.onAllNodesWithTag(SETTINGS_GEMINI_KEY_FIELD_TAG).assertCountEquals(0)
        // And says what to do instead of pointing at a field that is not there.
        compose.onNodeWithText(string(R.string.settings_gemini_summary_off)).assertIsDisplayed()
        compose.onAllNodesWithText(string(R.string.settings_gemini_summary_need_key)).assertCountEquals(0)
        state = GeminiState(on = true, keyEnd = "WXYZ")
        compose.waitForIdle()
        compose
            .onNodeWithTag(SETTINGS_GEMINI_TAG)
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertThat(offs).isEqualTo(1)
    }

    @Test
    fun `nothing of Gemini shows until its state is read`() {
        compose.setContent {
            ClearMovieTheme(dynamicColor = false) {
                SettingsScreen(
                    settings = AppSettings(),
                    dynamicColorSupported = false,
                    languages = emptyList(),
                    selectedLanguageTag = null,
                    versionName = "0.1.0",
                    onBack = {},
                    onThemeModeSelected = {},
                    onDynamicColorChanged = {},
                    onLanguageSelected = {},
                    gemini = null,
                )
            }
        }
        compose.onAllNodesWithTag(SETTINGS_GEMINI_TAG).assertCountEquals(0)
    }
}
