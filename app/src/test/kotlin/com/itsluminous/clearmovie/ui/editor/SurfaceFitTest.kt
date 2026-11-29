package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.Rotation
import org.junit.Test

/**
 * Where the preview lays out a video's surface (cm-rotate-video): once turned and scaled, it covers or
 * fits its window as the export's picture does, and its laid-out size never changes with the turn, so a
 * Rotate never waits for the surface to be laid out again.
 */
class SurfaceFitTest {
    private val windows = listOf(90.dp to 160.dp, 160.dp to 90.dp, 100.dp to 100.dp, 120.dp to 47.dp)
    private val aspects = listOf(16f / 9, 9f / 16, 1f, 4f / 3, 21f / 9)

    /** The picture's size on screen: laid out, scaled, then a quarter turn swaps its sides. */
    private fun shown(
        f: SurfaceFit,
        rotation: Rotation,
    ): Pair<Float, Float> {
        val w = f.width.value * f.scale
        val h = f.height.value * f.scale
        return if (rotation.degrees % 180 != 0) h to w else w to h
    }

    @Test
    fun `turned and scaled, the picture covers its window to fill it, and sits inside it to fit`() {
        for ((winW, winH) in windows) {
            for (aspect in aspects) {
                for (rotation in Rotation.entries) {
                    for (fit in Fit.entries) {
                        val what = "$aspect in ${winW}x$winH turned $rotation, $fit"
                        val f = surfaceFit(aspect, rotation, winW, winH, fit)
                        val (w, h) = shown(f, rotation)
                        val turnedAspect = if (rotation.degrees % 180 != 0) 1 / aspect else aspect
                        assertWithMessage(what).that(w / h).isWithin(1e-3f).of(turnedAspect)
                        val wx = w / winW.value
                        val hx = h / winH.value
                        if (fit == Fit.FILL_CROP) {
                            // Covers: both sides at least the window's, one of them equal.
                            assertWithMessage(what).that(minOf(wx, hx)).isWithin(1e-3f).of(1f)
                        } else {
                            // Fits: both sides at most the window's, one of them equal.
                            assertWithMessage(what).that(maxOf(wx, hx)).isWithin(1e-3f).of(1f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `the surface keeps one laid-out size through every turn, only its scale changes`() {
        for ((winW, winH) in windows) {
            for (aspect in aspects) {
                for (fit in Fit.entries) {
                    val sizes = Rotation.entries.map { surfaceFit(aspect, it, winW, winH, fit) }
                    assertThat(sizes.map { it.width to it.height }.toSet()).hasSize(1)
                    // Upright and upside down it is drawn at the size it is laid out at.
                    assertThat(sizes[Rotation.R0.ordinal].scale).isWithin(1e-6f).of(1f)
                    assertThat(sizes[Rotation.R180.ordinal].scale).isWithin(1e-6f).of(1f)
                    assertThat(sizes[Rotation.R90.ordinal].scale).isWithin(1e-6f).of(sizes[Rotation.R270.ordinal].scale)
                }
            }
        }
    }

    @Test
    fun `a window with no width or height, or a video of no width, scales by one, never by NaN`() {
        val windows = listOf(0.dp to 160.dp, 90.dp to 0.dp, 0.dp to 0.dp)
        for ((winW, winH) in windows) {
            for (rotation in Rotation.entries) {
                for (fit in Fit.entries) {
                    for (aspect in listOf(16f / 9, 0f)) {
                        val f = surfaceFit(aspect, rotation, winW, winH, fit)
                        assertWithMessage("$aspect in ${winW}x$winH turned $rotation, $fit").that(f.scale.isFinite()).isTrue()
                    }
                }
            }
        }
    }

    @Test
    fun `a video of a shape not known yet covers its window at every turn`() {
        for (rotation in Rotation.entries + listOf(null)) {
            val f = unknownFit(rotation, 90.dp, 160.dp)
            val (w, h) = shown(f, rotation ?: Rotation.R0)
            assertWithMessage("turned $rotation").that(w to h).isEqualTo(90f to 160f)
        }
    }

    @Test
    fun `a landscape video turned a quarter in a portrait window fills it exactly`() {
        val f = surfaceFit(16f / 9, Rotation.R90, 90.dp, 160.dp, Fit.FILL_CROP)
        // Laid out as upright (it covers the window by height: 284 x 160), drawn at 9/16 of that, then turned: 90 x 160.
        assertThat(f.height).isEqualTo(160.dp)
        assertThat(f.width.value).isWithin(0.01f).of(160f * 16 / 9)
        val (w, h) = shown(f, Rotation.R90)
        assertThat(w).isWithin(0.01f).of(90f)
        assertThat(h).isWithin(0.01f).of(160f)
    }
}
