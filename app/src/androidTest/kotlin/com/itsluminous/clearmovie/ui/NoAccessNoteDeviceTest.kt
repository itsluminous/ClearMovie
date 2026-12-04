package com.itsluminous.clearmovie.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.ui.components.MAX_LABEL_LINES
import com.itsluminous.clearmovie.ui.editor.EDITOR_NO_ACCESS_BUTTON_TAG
import com.itsluminous.clearmovie.ui.editor.EDITOR_NO_ACCESS_TAG
import com.itsluminous.clearmovie.ui.editor.NoAccessBanner
import com.itsluminous.clearmovie.ui.editor.NoAccessNote
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The editor's note about photos and videos ClearMovie can't open while it may
 * not see every photo (access lowered after they were added), with the
 * device's real text shaping: on a 320 dp phone, in English, Hindi and
 * Hinglish, at the usual and the largest text, the words show in full (at the
 * largest, only the title, so the note stays small), the button keeps its
 * 48 dp and its label at most two lines, and a tap reaches Allow all photos
 * (or Open Settings when Android won't ask again).
 *
 * Lowering the app's real photo access inside an instrumented test is not
 * possible: Android ends the app's process, and the test with it, when a
 * permission is taken back. The whole flow with a real permission change is
 * checked by hand on the emulator (cm-unused-missing-tile).
 */

@RunWith(AndroidJUnit4::class)
class NoAccessNoteDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var content by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var taps = 0

    @Before
    fun show() = compose.setContent { content?.invoke() }

    private fun at(
        tag: String,
        fontScale: Float,
        note: NoAccessNote,
    ) {
        taps = 0
        content = {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 640.dp)) then
                    DeviceConfigurationOverride.FontScale(fontScale) then
                    DeviceConfigurationOverride.Locales(LocaleList(tag)),
            ) {
                ClearMovieTheme(dynamicColor = false) {
                    // About the room the rows have on a phone held upright (the note sits above them); the Box lets
                    // it be less than the window.
                    Surface { Box { Column(Modifier.height(ROWS_ROOM)) { NoAccessBanner(note, onAllowAll = { taps++ }) } } }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun localized(
        tag: String,
        id: Int,
    ): String {
        val config = android.content.res.Configuration(compose.activity.resources.configuration)
        config.setLocales(android.os.LocaleList.forLanguageTags(tag))
        return compose.activity.createConfigurationContext(config).getString(id)
    }

    private fun quantity(
        tag: String,
        id: Int,
        n: Int,
    ): String {
        val config = android.content.res.Configuration(compose.activity.resources.configuration)
        config.setLocales(android.os.LocaleList.forLanguageTags(tag))
        return compose.activity
            .createConfigurationContext(config)
            .resources
            .getQuantityString(id, n, n)
    }

    @Test
    fun theNoteSaysWhyAndItsButtonFitsInEveryLanguageAndTextSize() {
        for (tag in listOf("en", "hi", "hi-Latn")) {
            for (font in listOf(1f, 2f)) {
                for (settings in listOf(false, true)) {
                    at(tag, font, NoAccessNote(3, openSettings = settings))
                    val where = "$tag at $font, openSettings=$settings"
                    try {
                        checkNote(tag, font, settings, where)
                    } catch (e: AssertionError) {
                        throw AssertionError("$where: ${e.message}", e)
                    }
                }
            }
        }
    }

    private fun checkNote(
        tag: String,
        font: Float,
        settings: Boolean,
        where: String,
    ) {
        compose.onNodeWithTag(EDITOR_NO_ACCESS_TAG).assertIsDisplayed()
        val inNote = hasAnyAncestor(hasTestTag(EDITOR_NO_ACCESS_TAG))
        compose.onNode(hasText(localized(tag, R.string.editor_no_access_title)) and inNote).assertIsDisplayed()
        val body = if (settings) R.plurals.editor_no_access_settings_body else R.plurals.editor_no_access_body
        val bodyNodes = compose.onAllNodes(hasText(quantity(tag, body, 3)) and inNote).fetchSemanticsNodes()
        // The second sentence at the usual text; at the largest, title and button only, so the rows stay in sight.
        // A screen reader hears it on the title then.
        assertWithMessage("$where: body shown").that(bodyNodes.size).isEqualTo(if (font < 1.5f) 1 else 0)
        val label = localized(tag, if (settings) R.string.media_access_open_settings else R.string.media_access_allow_all)
        val button = compose.onNodeWithTag(EDITOR_NO_ACCESS_BUTTON_TAG).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val box = compose.onNodeWithTag(EDITOR_NO_ACCESS_TAG).getUnclippedBoundsInRoot()
        val b = button.getUnclippedBoundsInRoot()
        assertWithMessage("$where: the button stays inside the note").that(b.right.value).isAtMost(box.right.value + 0.5f)
        // Up to three lines of title and the button at the largest text: a third of a 640 dp phone at most.
        assertWithMessage("$where: the note's height").that((box.bottom - box.top).value).isAtMost(if (font < 1.5f) 240f else 260f)
        val layouts = mutableListOf<TextLayoutResult>()
        compose
            .onNode(hasText(label) and hasAnyAncestor(hasTestTag(EDITOR_NO_ACCESS_BUTTON_TAG)), useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        val layout = layouts.single()
        assertWithMessage("$where: label lines").that(layout.lineCount).isAtMost(MAX_LABEL_LINES)
        assertWithMessage("$where: label cut off").that(layout.hasVisualOverflow).isFalse()
        button.performClick()
        compose.waitForIdle()
        assertWithMessage("$where: taps").that(taps).isEqualTo(1)
    }
}

/** The rows' room on a phone held upright, as measured on an Android 16 emulator (about 515 dp). */
private val ROWS_ROOM = 520.dp
