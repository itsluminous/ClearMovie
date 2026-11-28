package com.itsluminous.clearmovie.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.then
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.project.ProjectSummary
import com.itsluminous.clearmovie.domain.model.LocalizedText
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.home.BLANK_TAG
import com.itsluminous.clearmovie.ui.home.HOME_LIST_TAG
import com.itsluminous.clearmovie.ui.home.HomeScreen
import com.itsluminous.clearmovie.ui.home.NEW_PRESET_TAG
import com.itsluminous.clearmovie.ui.home.PresetCard
import com.itsluminous.clearmovie.ui.home.presetEditTag
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * cm-home-preset-size, with the device's real text shaping: on a 320 dp
 * phone at the usual text size, in English, Hindi and Hinglish, a preset
 * card (with one file or two missing too), Start without a preset and New preset
 * are each a video card's size
 * (as wide, 80 dp tall), and a preset's Edit button keeps its 48 dp; at
 * the largest text, every card above My videos is one height. 320 dp
 * is the narrowest phone, and fits inside any test device's window.
 */
@RunWith(AndroidJUnit4::class)
class HomeCardSizeDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var content by mutableStateOf<(@Composable () -> Unit)?>(null)

    @Before
    fun show() = compose.setContent { content?.invoke() }

    private val own =
        PresetCard(
            RenderHarness.preset.copy(id = PresetId("my-own"), displayNameRes = null, displayName = LocalizedText.same("Spasht Dhaara")),
            PresetCard.State.Ready,
        )
    private val shipped = PresetCard(RenderHarness.preset, PresetCard.State.Ready)
    private val missing =
        PresetCard(
            RenderHarness.preset.copy(id = PresetId("my-missing"), displayNameRes = null, displayName = LocalizedText.same("School day")),
            PresetCard.State.Missing(2),
        )
    private val missingOne =
        PresetCard(
            RenderHarness.preset.copy(id = PresetId("my-missing-one"), displayNameRes = null, displayName = LocalizedText.same("Holi")),
            PresetCard.State.Missing(1),
        )

    // Changed today, as a video being made is: its date then shows without the year.
    private val now = System.currentTimeMillis()
    private val videos =
        listOf(
            ProjectSummary(ProjectId("v1"), name = "Party", presetId = null, updatedAt = now),
            ProjectSummary(ProjectId("v2"), name = null, presetId = null, updatedAt = now),
        )

    private fun at(
        tag: String,
        fontScale: Float = 1f,
        presets: List<PresetCard> = listOf(shipped, own, missing, missingOne),
    ) {
        content = {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 640.dp)) then
                    DeviceConfigurationOverride.FontScale(fontScale) then
                    DeviceConfigurationOverride.Locales(LocaleList(tag)),
            ) {
                ClearMovieTheme(dynamicColor = false) {
                    Surface {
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
        }
        compose.waitForIdle()
    }

    /** A card by its test tag or by a word it shows, scrolled into sight. */
    private fun card(tagOrText: String): SemanticsNodeInteraction {
        val tagged = tagOrText == NEW_PRESET_TAG || tagOrText == BLANK_TAG
        compose.onNodeWithTag(HOME_LIST_TAG).performScrollToNode(if (tagged) hasTestTag(tagOrText) else hasText(tagOrText))
        return (if (tagged) compose.onNodeWithTag(tagOrText) else compose.onNodeWithText(tagOrText)).assertIsDisplayed()
    }

    @Test
    fun aPresetCardIsAVideoCardsSize() {
        for (tag in listOf("en", "hi", "hi-Latn")) {
            at(tag)
            val video = card("Party").getUnclippedBoundsInRoot()
            assertWithMessage("$tag: video card height").that((video.bottom - video.top).value).isWithin(0.5f).of(80f)
            for (it in listOf(
                localized(tag, R.string.preset_event_frame_name),
                "Spasht Dhaara",
                "School day",
                "Holi",
                BLANK_TAG,
                NEW_PRESET_TAG,
            )) {
                val b = card(it).getUnclippedBoundsInRoot()
                assertWithMessage("$tag: $it width").that((b.right - b.left).value).isWithin(1f).of((video.right - video.left).value)
                assertWithMessage("$tag: $it height").that((b.bottom - b.top).value).isWithin(0.5f).of(80f)
            }
            card("Spasht Dhaara")
            compose
                .onNodeWithTag(
                    presetEditTag(own.preset.id),
                ).assertIsDisplayed()
                .assertTouchHeightIsEqualTo(48.dp)
                .assertTouchWidthIsEqualTo(48.dp)
        }
    }

    @Test
    fun atTheLargestTextEveryCardAboveMyVideosIsOneHeight() {
        for (tag in listOf("en", "hi", "hi-Latn")) {
            at(tag, fontScale = 2f)
            val heights =
                listOf(localized(tag, R.string.preset_event_frame_name), "Spasht Dhaara", "School day", BLANK_TAG, NEW_PRESET_TAG)
                    .associateWith { card(it).getUnclippedBoundsInRoot().let { b -> (b.bottom - b.top).value } }
            val first = heights.values.first()
            for ((name, h) in heights) assertWithMessage("$tag: $name height of $heights").that(h).isWithin(0.5f).of(first)
            assertWithMessage("$tag: taller than a video card at this size").that(first).isAtLeast(80f)
            // With no presets, only the two cards of the app's own words.
            at(tag, fontScale = 2f, presets = emptyList())
            val blank = card(BLANK_TAG).getUnclippedBoundsInRoot().let { (it.bottom - it.top).value }
            val new = card(NEW_PRESET_TAG).getUnclippedBoundsInRoot().let { (it.bottom - it.top).value }
            assertWithMessage("$tag, no presets: Start without a preset and New preset").that(blank).isWithin(0.5f).of(new)
        }
    }

    /** The string [id] in the language [tag], whatever the device's own language. */
    private fun localized(
        tag: String,
        id: Int,
    ): String {
        val config = android.content.res.Configuration(compose.activity.resources.configuration)
        config.setLocales(android.os.LocaleList.forLanguageTags(tag))
        return compose.activity.createConfigurationContext(config).getString(id)
    }
}
