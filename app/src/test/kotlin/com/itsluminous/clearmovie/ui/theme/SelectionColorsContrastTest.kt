package com.itsluminous.clearmovie.ui.theme

import androidx.compose.ui.graphics.Color
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import kotlin.math.pow

/**
 * The selected item's outline (cm-selection-glow) must stand out on every
 * item colour and every row, in light and in dark. It is a two-tone line, a
 * near-white cream between near-black keylines, so against any colour one of
 * the two clears 3:1 (WCAG's minimum for a graphic that has to be seen): the
 * first three tests hold that property, and fail if the cream or the keyline
 * drifts towards a mid tone. The rows test also names which of the two does
 * the work, with room to spare: the keyline on a light row (the cream alone
 * nearly matches it) and the cream on a dark one. The cream and the keyline
 * clear 7:1 against each other, so the outline reads as one line.
 */
class SelectionColorsContrastTest {
    private val seen = 3.0

    @Test
    fun `the cream or its keyline clears 3 to 1 on every item colour, light and dark`() {
        for ((name, colors) in listOf("Light" to MediaColors.Light, "Dark" to MediaColors.Dark)) {
            val fills =
                mapOf(
                    "photo and video" to colors.visualClip,
                    "caption" to colors.textClip,
                    "music and voice" to colors.audioClip,
                    "frame" to colors.frameClip,
                    "preview" to colors.previewBackground,
                )
            fills.forEach { (item, fill) -> assertStandsOut("$name $item", colors, fill) }
        }
    }

    @Test
    fun `the cream or its keyline clears 3 to 1 on the rows and on the error colour of both schemes`() {
        for ((name, scheme, colors) in listOf(
            Triple("Light", FallbackLightScheme, MediaColors.Light),
            Triple("Dark", FallbackDarkScheme, MediaColors.Dark),
        )) {
            mapOf(
                "row" to scheme.surfaceContainerLow,
                "row header" to scheme.surfaceContainerHigh,
                "surface" to scheme.surface,
                "missing item" to scheme.errorContainer,
            ).forEach { (what, fill) -> assertStandsOut("$name $what", colors, fill) }
        }
    }

    @Test
    fun `on a light row the keyline holds the edge, on a dark row the cream does`() {
        for (row in listOf(FallbackLightScheme.surfaceContainerLow, FallbackLightScheme.surfaceContainerHigh)) {
            assertWithMessage("light row ${row.hex()}").that(contrast(MediaColors.Light.selectionKeyline, row)).isAtLeast(7.0)
        }
        for (row in listOf(FallbackDarkScheme.surfaceContainerLow, FallbackDarkScheme.surfaceContainerHigh)) {
            assertWithMessage("dark row ${row.hex()}").that(contrast(MediaColors.Dark.selection, row)).isAtLeast(7.0)
        }
    }

    @Test
    fun `the cream or its keyline clears 3 to 1 on any grey, so on any picture`() {
        // A video's thumbnails and the preview's picture can be any colour: every level of grey stands in for them.
        for (level in 0..255) {
            val grey = Color(level, level, level)
            assertStandsOut("grey $level", MediaColors.Light, grey)
        }
    }

    @Test
    fun `the cream and the keyline clear 7 to 1 against each other`() {
        for (colors in listOf(MediaColors.Light, MediaColors.Dark)) {
            assertThat(contrast(colors.selection, colors.selectionKeyline)).isAtLeast(7.0)
        }
    }

    @Test
    fun `the cream and the keyline are the same in light and dark, only the glow differs`() {
        assertThat(MediaColors.Light.selection).isEqualTo(MediaColors.Dark.selection)
        assertThat(MediaColors.Light.selectionKeyline).isEqualTo(MediaColors.Dark.selectionKeyline)
        // The glow is never faint: its blur is what makes it soft.
        for (colors in listOf(MediaColors.Light, MediaColors.Dark)) {
            assertThat(colors.selectionGlow.alpha).isIn(Range.closed(0.5f, 1f))
        }
    }

    private fun assertStandsOut(
        what: String,
        colors: MediaColors,
        fill: Color,
    ) {
        val best = maxOf(contrast(colors.selection, fill), contrast(colors.selectionKeyline, fill))
        assertWithMessage("$what: ${fill.hex()}").that(best).isAtLeast(seen)
    }

    private fun channel(c: Float): Double = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun luminance(color: Color): Double = 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)

    private fun contrast(
        a: Color,
        b: Color,
    ): Double {
        val (high, low) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (high + 0.05) / (low + 0.05)
    }

    private fun Color.hex(): String = "#%02X%02X%02X".format((red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())
}
