package com.itsluminous.clearmovie.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * labelHeight (cm-home-preset-size) says how tall an AutoSizeLabel is
 * before it is drawn: on one line at full size, on one line shrunk, and on
 * two lines at 10 sp, in a card's title and its line under it, at the
 * usual and the largest text size.
 */
@RunWith(RobolectricTestRunner::class)
class LabelHeightTest {
    @get:Rule
    val compose = createComposeRule()

    private val texts =
        listOf(
            "Ready",
            "Only your photos and videos",
            "1 file missing, tap to fix",
            "Start without a preset, with a label much too long for its box even at ten points",
        )

    @Composable
    private fun Labels(
        widths: List<Int>,
        predicted: MutableMap<String, Float>,
    ) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        // Unbounded, so a label past the window's edge is laid out as it would be in sight.
        Column(Modifier.wrapContentHeight(unbounded = true)) {
            for ((s, style) in listOf(MaterialTheme.typography.titleMedium, MaterialTheme.typography.bodyMedium).withIndex()) {
                for (w in widths) {
                    for ((i, text) in texts.withIndex()) {
                        val tag = "$s-$w-$i"
                        predicted[tag] = with(density) { labelHeight(measurer, text, style, w.dp.roundToPx()).toDp().value }
                        AutoSizeLabel(text, Modifier.width(w.dp).testTag(tag), style = style)
                    }
                }
            }
        }
    }

    private fun check(fontScale: Float) {
        val widths = listOf(80, 160, 400)
        val predicted = mutableMapOf<String, Float>()
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(fontScale)) {
                ClearMovieTheme(dynamicColor = false) { Labels(widths, predicted) }
            }
        }
        compose.waitForIdle()
        for ((tag, height) in predicted) {
            val b = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertWithMessage("$tag at font scale $fontScale").that((b.bottom - b.top).value).isWithin(0.5f).of(height)
        }
    }

    @Test
    fun `it is as tall as the label draws at the usual text size`() = check(1f)

    @Test
    fun `it is as tall as the label draws at the largest text size`() = check(2f)
}
