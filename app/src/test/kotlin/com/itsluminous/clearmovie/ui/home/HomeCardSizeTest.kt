package com.itsluminous.clearmovie.ui.home

import android.content.Context
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.project.ProjectSummary
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.LocalizedText
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * cm-home-preset-size: a preset card is the size of a video card under My
 * videos (as wide, 80 dp tall), and so are Start without a preset and New
 * preset, on a phone held upright, two to a row on a wide window, and in
 * Hindi and Hinglish; a preset's Edit button keeps its 48 dp. The window is
 * the test device's own (no forced size), so sizes read in true dp.
 */
@RunWith(RobolectricTestRunner::class)
class HomeCardSizeTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val ready = PresetCard(Fixtures.preset, PresetCard.State.Ready)
    private val own = "Spasht Dhaara"
    private val missing =
        PresetCard(
            Fixtures.preset.copy(id = PresetId("my-own"), displayNameRes = null, displayName = LocalizedText.same(own)),
            PresetCard.State.Missing(2),
        )
    private val videos =
        listOf(
            ProjectSummary(ProjectId("v1"), name = "Party", presetId = null, updatedAt = 1_700_000_000_000),
            ProjectSummary(ProjectId("v2"), name = null, presetId = null, updatedAt = 1_700_000_000_000),
        )

    private fun show(presets: List<PresetCard>) {
        compose.setContent {
            ClearMovieTheme(dynamicColor = false) {
                HomeScreen(
                    presets,
                    videos,
                    busy = false,
                    onPreset = {},
                    onStartBlank = {},
                    onVideo = {},
                    onOpenSettings = {},
                    onEditPreset = {},
                    onNewPreset = {},
                )
            }
        }
    }

    /** A card by its test tag or by a word it shows, scrolled into sight (a card merges its words, so the node is the card). */
    private fun card(tagOrText: String): SemanticsNodeInteraction {
        val tagged = tagOrText == NEW_PRESET_TAG || tagOrText == BLANK_TAG
        compose.onNodeWithTag(HOME_LIST_TAG).performScrollToNode(if (tagged) hasTestTag(tagOrText) else hasText(tagOrText))
        return (if (tagged) compose.onNodeWithTag(tagOrText) else compose.onNodeWithText(tagOrText)).assertIsDisplayed()
    }

    /**
     * Every card is as wide and as tall as the video card "Party". (Robolectric's fonts are taller than a
     * device's, so the 80 dp itself is checked on a device, by HomeCardSizeDeviceTest.)
     */
    private fun assertVideoSize(vararg tagsOrTexts: String) {
        val video = card("Party").getUnclippedBoundsInRoot()
        for (it in tagsOrTexts) {
            val b = card(it).getUnclippedBoundsInRoot()
            assertWithMessage("$it width").that((b.right - b.left).value).isWithin(1f).of((video.right - video.left).value)
            assertWithMessage("$it height").that((b.bottom - b.top).value).isWithin(0.5f).of((video.bottom - video.top).value)
        }
    }

    private val presetNames get() = arrayOf(context.getString(R.string.preset_event_frame_name), own)

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `on a phone every card is a video card's size`() {
        show(listOf(ready, missing))
        assertVideoSize(*presetNames, BLANK_TAG, NEW_PRESET_TAG)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `with no presets Start without a preset and New preset are a video card's size`() {
        show(emptyList())
        assertVideoSize(BLANK_TAG, NEW_PRESET_TAG)
    }

    @Test
    @Config(qualifiers = "w900dp-h480dp")
    fun `two to a row, every card is a video card's size`() {
        show(listOf(ready, missing))
        assertVideoSize(*presetNames, BLANK_TAG, NEW_PRESET_TAG)
    }

    @Test
    @Config(qualifiers = "hi-w411dp-h891dp")
    fun `in Hindi every card is a video card's size`() {
        show(listOf(ready, missing))
        assertVideoSize(*presetNames, BLANK_TAG, NEW_PRESET_TAG)
    }

    @Test
    @Config(qualifiers = "b+hi+Latn-w411dp-h891dp")
    fun `in Hinglish every card is a video card's size`() {
        show(listOf(ready, missing))
        assertVideoSize(*presetNames, BLANK_TAG, NEW_PRESET_TAG)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `a preset's Edit button keeps its 48 dp inside the card`() {
        show(listOf(ready))
        val preset = card(context.getString(R.string.preset_event_frame_name)).getUnclippedBoundsInRoot()
        val edit = compose.onNodeWithTag(presetEditTag(ready.preset.id))
        edit.assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp)
        val b = edit.getUnclippedBoundsInRoot()
        assertThat(b.right).isAtMost(preset.right)
        assertThat(b.top).isAtLeast(preset.top)
        assertThat(b.bottom).isAtMost(preset.bottom)
    }
}
