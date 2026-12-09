package com.itsluminous.clearmovie.render.media3

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PictureView
import com.itsluminous.clearmovie.domain.model.PipShape
import com.itsluminous.clearmovie.domain.model.Rotation
import com.itsluminous.clearmovie.domain.model.Spot
import com.itsluminous.clearmovie.render.plan.Placement
import org.junit.Test

class PlacementGeometryTest {
    private val window = NormRect(0.0094, 0.0222, 0.9813, 0.7741)

    @Test
    fun `fill crop covers the window and crops the picture's long side, centred`() {
        // A 16:9 picture into the 2.25:1 window loses height (ARCHITECTURE section 3: about 21%).
        val g = PlacementGeometry.of(Placement.Window(window, Fit.FILL_CROP), 1920, 1080, 1920, 1080)
        assertThat(g.content).isEqualTo(window)
        assertThat(g.source.w).isWithin(1e-9).of(1.0)
        assertThat(1 - g.source.h).isWithin(0.01).of(0.21)
        assertThat(g.source.y).isWithin(1e-9).of((1 - g.source.h) / 2)
        assertThat(g.mode).isEqualTo(PlacementGeometry.Mode.PLAIN)
    }

    @Test
    fun `fit with bars keeps the whole picture, centred, with bars around it`() {
        val g = PlacementGeometry.of(Placement.Window(window, Fit.FIT_BARS), 1080, 1920, 1920, 1080)
        assertThat(g.source).isEqualTo(NormRect.FULL)
        assertThat(g.content.h).isWithin(1e-9).of(window.h)
        // Portrait 9:16 at window height: width = h * 1080 * 9/16 / 1920 of the canvas.
        assertThat(g.content.w).isWithin(1e-9).of(window.h * 1080 * 9.0 / 16 / 1920)
        assertThat(g.content.x + g.content.w / 2).isWithin(1e-9).of(window.x + window.w / 2)
        assertThat(g.window).isEqualTo(window)
        assertThat(g.mode).isEqualTo(PlacementGeometry.Mode.BARS)
    }

    @Test
    fun `fit with blur samples a cover crop for the background`() {
        val g = PlacementGeometry.of(Placement.Window(window, Fit.FIT_BLUR), 1080, 1920, 1920, 1080)
        assertThat(g.mode).isEqualTo(PlacementGeometry.Mode.BLUR)
        assertThat(g.background.w).isWithin(1e-9).of(1.0)
        assertThat(g.background.h).isLessThan(1.0)
    }

    @Test
    fun `a quarter turn swaps the picture's sides`() {
        val g = PlacementGeometry.of(Placement.Window(window, Fit.FIT_BARS, Rotation.R90), 1920, 1080, 1920, 1080)
        assertThat(g.quarterTurns).isEqualTo(1)
        // Rotated, the 16:9 landscape becomes portrait, so it fits by height.
        assertThat(g.content.h).isWithin(1e-9).of(window.h)
        assertThat(g.content.w).isLessThan(window.w / 2)
    }

    @Test
    fun `a picture in picture keeps its shape, with the same box, crop and border as a rectangle`() {
        // cm-pip-shapes: the shape only cuts the box; the picture is placed in it exactly as in a rectangle.
        val rect = NormRect(0.6, 0.05, 0.2, 0.35)
        for (fit in Fit.entries) {
            val plain = PlacementGeometry.of(Placement.Pip(rect, fit = fit), 720, 1280, 1920, 1080)
            assertThat(plain.shape).isEqualTo(PipShape.RECTANGLE)
            for (shape in listOf(PipShape.CIRCLE, PipShape.CLOUD)) {
                val g = PlacementGeometry.of(Placement.Pip(rect, fit = fit, shape = shape), 720, 1280, 1920, 1080)
                assertThat(g).isEqualTo(plain.copy(shape = shape))
            }
        }
        // Only a picture in picture is cut.
        assertThat(PlacementGeometry.of(Placement.Window(window, Fit.FILL_CROP), 1920, 1080, 1920, 1080).shape)
            .isEqualTo(PipShape.RECTANGLE)
    }

    @Test
    fun `picture in picture has a border scaled to the output`() {
        val rect = NormRect(0.6, 0.05, 0.35, 0.35)
        val g1080 = PlacementGeometry.of(Placement.Pip(rect), 800, 450, 1920, 1080)
        val g480 = PlacementGeometry.of(Placement.Pip(rect), 800, 450, 854, 480)
        assertThat(g1080.borderX * 1920).isWithin(1e-9).of(4.0)
        assertThat(g480.borderY * 480).isWithin(1e-9).of(2.0)
        assertThat(g1080.content).isEqualTo(rect)
    }

    @Test
    fun `side by side, a picture fills its part of the window, cropped round its middle, with no border`() {
        // cm-split-screen: an upright 720 x 1280 video in the right 40% of a 1920 x 1080 video, and a wide one in the rest.
        val mine = NormRect(0.6, 0.0, 0.4, 1.0)
        val g = PlacementGeometry.of(Placement.Pip(mine, fit = Fit.FILL_CROP, border = false), 720, 1280, 1920, 1080)
        assertThat(g.borderX).isEqualTo(0.0)
        assertThat(g.borderY).isEqualTo(0.0)
        assertThat(g.content).isEqualTo(mine)
        assertThat(g.window).isEqualTo(mine)
        // The part is 768 x 1080 px: the picture's whole width, and the middle 768 / 720 * 1280 / 1080 of its height.
        assertThat(g.source.w).isWithin(1e-9).of(1.0)
        assertThat(g.source.h).isWithin(1e-9).of(1080.0 / (1280.0 * 768.0 / 720.0))
        assertThat(g.source.y + g.source.h / 2).isWithin(1e-9).of(0.5)
        val theirs = NormRect(0.0, 0.0, 0.6, 1.0)
        val main = PlacementGeometry.of(Placement.Window(theirs, Fit.FILL_CROP), 1920, 1080, 1920, 1080)
        // 1152 x 1080 px of a 1920 x 1080 picture: its full height and the middle 1152 px of its width.
        assertThat(main.source.h).isWithin(1e-9).of(1.0)
        assertThat(main.source.w).isWithin(1e-9).of(1152.0 / 1920.0)
        assertThat(main.source.x + main.source.w / 2).isWithin(1e-9).of(0.5)
    }

    @Test
    fun `a fitted picture in picture shows all of itself in its box, with its blur or bars and the border around the box`() {
        // cm-fit-type: an upright video in the 16:9 picture-in-picture box of a 1920 x 1080 video.
        val rect = NormRect(0.6, 0.05, 0.35, 0.35)
        for (fit in listOf(Fit.FIT_BLUR, Fit.FIT_BARS)) {
            val g = PlacementGeometry.of(Placement.Pip(rect, fit = fit), 720, 1280, 1920, 1080)
            assertThat(g.mode).isEqualTo(if (fit == Fit.FIT_BLUR) PlacementGeometry.Mode.BLUR else PlacementGeometry.Mode.BARS)
            assertThat(g.window).isEqualTo(rect)
            // All of the picture, as tall as the box and centred in it.
            assertThat(g.source).isEqualTo(NormRect.FULL)
            assertThat(g.content.h).isWithin(1e-9).of(rect.h)
            assertThat(g.content.w * 1920 / (g.content.h * 1080)).isWithin(1e-9).of(720.0 / 1280.0)
            assertThat(g.content.x + g.content.w / 2).isWithin(1e-9).of(rect.x + rect.w / 2)
            assertThat(g.borderX * 1920).isWithin(1e-9).of(4.0)
        }
        // Fill, as before: cover-cropped, the box is the picture.
        val fill = PlacementGeometry.of(Placement.Pip(rect), 720, 1280, 1920, 1080)
        assertThat(fill.mode).isEqualTo(PlacementGeometry.Mode.PLAIN)
        assertThat(fill.content).isEqualTo(rect)
        assertThat(fill.window).isEqualTo(rect)
    }

    @Test
    fun `full frame and caption boxes draw the whole picture`() {
        assertThat(PlacementGeometry.of(Placement.FullFrame, 10, 10, 1920, 1080).content).isEqualTo(NormRect.FULL)
        val box = NormRect(0.16, 0.62, 0.81, 0.14)
        val g = PlacementGeometry.of(Placement.Box(box), 1555, 151, 1920, 1080)
        assertThat(g.content).isEqualTo(box)
        assertThat(g.source).isEqualTo(NormRect.FULL)
    }

    /** The picture's shape on the canvas, in pixels, width over height. */
    private fun PlacementGeometry.contentAspect(
        canvasW: Int,
        canvasH: Int,
    ) = content.w * canvasW / (content.h * canvasH)

    @Test
    fun `a landscape video on a portrait canvas is cropped, fitted or blurred as its turned shape (cm-rotate-video)`() {
        val full = NormRect.FULL
        for (rotation in Rotation.entries) {
            val turned = rotation == Rotation.R90 || rotation == Rotation.R270
            // The shape the user sees: 16:9, or 9:16 once turned a quarter.
            val shown = if (turned) 720.0 / 1280 else 1280.0 / 720
            for (fit in Fit.entries) {
                val g = PlacementGeometry.of(Placement.Window(full, fit, rotation), 1280, 720, 1080, 1920)
                assertThat(g.quarterTurns).isEqualTo(rotation.degrees / 90)
                assertThat(g.window).isEqualTo(full)
                when (fit) {
                    Fit.FILL_CROP -> {
                        // It covers the canvas; a turned 9:16 picture fits a 9:16 canvas uncut.
                        assertThat(g.content).isEqualTo(full)
                        assertThat(g.mode).isEqualTo(PlacementGeometry.Mode.PLAIN)
                        if (turned) {
                            assertThat(g.source.w).isWithin(1e-9).of(1.0)
                            assertThat(g.source.h).isWithin(1e-9).of(1.0)
                        } else {
                            // 1080 / (1280 * 1920 / 720) of its width, centred.
                            assertThat(g.source.w).isWithin(1e-9).of(1080.0 / (1280 * 1920.0 / 720))
                            assertThat(g.source.x + g.source.w / 2).isWithin(1e-9).of(0.5)
                            assertThat(g.source.h).isWithin(1e-9).of(1.0)
                        }
                    }

                    Fit.FIT_BARS, Fit.FIT_BLUR -> {
                        // All of it, at its turned shape, centred, with bars or blur round it.
                        assertThat(g.contentAspect(1080, 1920)).isWithin(1e-6).of(shown)
                        assertThat(g.content.x + g.content.w / 2).isWithin(1e-9).of(0.5)
                        assertThat(g.content.y + g.content.h / 2).isWithin(1e-9).of(0.5)
                        assertThat(maxOf(g.content.w, g.content.h)).isWithin(1e-9).of(1.0)
                        assertThat(g.source).isEqualTo(full)
                        val mode = if (fit == Fit.FIT_BARS) PlacementGeometry.Mode.BARS else PlacementGeometry.Mode.BLUR
                        assertThat(g.mode).isEqualTo(mode)
                        // The blur behind it is a cover crop of the turned picture.
                        assertThat(g.background.w <= 1.0 && g.background.h <= 1.0).isTrue()
                        if (turned) assertThat(g.background.w * g.background.h).isWithin(1e-9).of(1.0)
                    }
                }
            }
        }
    }

    @Test
    fun `a portrait photo on a landscape canvas fills it once turned, and is pillarboxed upright`() {
        val full = NormRect.FULL
        val upright = PlacementGeometry.of(Placement.Window(full, Fit.FIT_BARS, Rotation.R180), 900, 1600, 1920, 1080)
        assertThat(upright.contentAspect(1920, 1080)).isWithin(1e-6).of(900.0 / 1600)
        assertThat(upright.content.h).isWithin(1e-9).of(1.0)
        assertThat(upright.content.w).isWithin(1e-9).of(1080.0 * 900 / 1600 / 1920)
        assertThat(upright.quarterTurns).isEqualTo(2)
        for (rotation in listOf(Rotation.R90, Rotation.R270)) {
            val g = PlacementGeometry.of(Placement.Window(full, Fit.FIT_BARS, rotation), 900, 1600, 1920, 1080)
            assertThat(g.content.w).isWithin(1e-9).of(1.0)
            assertThat(g.content.h).isWithin(1e-9).of(1.0)
            val filled = PlacementGeometry.of(Placement.Window(full, Fit.FILL_CROP, rotation), 900, 1600, 1920, 1080)
            assertThat(filled.source.w).isWithin(1e-9).of(1.0)
            assertThat(filled.source.h).isWithin(1e-9).of(1.0)
        }
        // Filled upright, only the middle 1080 / (1600 * 1920 / 900) of its height shows.
        val filled = PlacementGeometry.of(Placement.Window(full, Fit.FILL_CROP, Rotation.R0), 900, 1600, 1920, 1080)
        assertThat(filled.source.h).isWithin(1e-9).of(1080.0 / (1600 * 1920.0 / 900))
        assertThat(filled.source.w).isWithin(1e-9).of(1.0)
    }

    @Test
    fun `a 4 by 3 video turned a quarter on a portrait canvas fits with bars above and below, and fills cut at the sides`() {
        val full = NormRect.FULL
        for (rotation in listOf(Rotation.R90, Rotation.R270)) {
            // Turned it is 480 x 640: 360 wide on a 360 x 640 canvas, 480 high, so y 0.125..0.875.
            val bars = PlacementGeometry.of(Placement.Window(full, Fit.FIT_BARS, rotation), 640, 480, 360, 640)
            assertThat(bars.content.x).isWithin(1e-9).of(0.0)
            assertThat(bars.content.w).isWithin(1e-9).of(1.0)
            assertThat(bars.content.y).isWithin(1e-9).of(0.125)
            assertThat(bars.content.h).isWithin(1e-9).of(0.75)
            // Filled, 640 high and 480 wide: the middle 360 / 480 of its width shows.
            val fill = PlacementGeometry.of(Placement.Window(full, Fit.FILL_CROP, rotation), 640, 480, 360, 640)
            assertThat(fill.content).isEqualTo(full)
            assertThat(fill.source.w).isWithin(1e-9).of(0.75)
            assertThat(fill.source.x).isWithin(1e-9).of(0.125)
            assertThat(fill.source.h).isWithin(1e-9).of(1.0)
        }
    }

    @Test
    fun `a picture in picture video is fitted at its turned shape in its box`() {
        val box = NormRect(0.6, 0.05, 0.35, 0.35)
        val g = PlacementGeometry.of(Placement.Pip(box, Rotation.R90, Fit.FIT_BARS), 1280, 720, 1920, 1080)
        assertThat(g.quarterTurns).isEqualTo(1)
        assertThat(g.contentAspect(1920, 1080)).isWithin(1e-6).of(720.0 / 1280)
        assertThat(g.content.h).isWithin(1e-9).of(box.h)
        assertThat(g.window).isEqualTo(box)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `zero sizes are refused`() {
        PlacementGeometry.of(Placement.FullFrame, 0, 10, 1920, 1080)
    }

    @Test
    fun `a zoomed and moved picture keeps its window filled and shows the part its place says`() {
        // cm-place-others: a 16:9 picture filling a 16:9 canvas, zoomed twice, its left edge at the window's.
        val full = NormRect.FULL
        val view = PictureView(2.0, Spot(0.0, 1.0))
        val g = PlacementGeometry.of(Placement.Window(full, Fit.FILL_CROP, Rotation.R0, view), 1920, 1080, 1920, 1080)
        assertThat(g.content).isEqualTo(full)
        // The left half across, the bottom half down.
        assertThat(g.source.x).isWithin(1e-9).of(0.0)
        assertThat(g.source.w).isWithin(1e-9).of(0.5)
        assertThat(g.source.y).isWithin(1e-9).of(0.5)
        assertThat(g.source.h).isWithin(1e-9).of(0.5)
        // A plain view is the picture as before, to the last digit.
        val plain = PlacementGeometry.of(Placement.Window(window, Fit.FIT_BLUR, Rotation.R90, PictureView.PLAIN), 1080, 1920, 1920, 1080)
        assertThat(plain).isEqualTo(PlacementGeometry.of(Placement.Window(window, Fit.FIT_BLUR, Rotation.R90), 1080, 1920, 1920, 1080))
    }

    @Test
    fun `a zoomed picture in a window with no size is drawn as its fit gives it, never as NaN`() {
        for (fit in Fit.entries) {
            for (empty in listOf(NormRect(0.2, 0.2, 0.0, 0.5), NormRect(0.2, 0.2, 0.5, 0.0))) {
                val zoomed =
                    PlacementGeometry.of(
                        Placement.Window(empty, fit, Rotation.R0, PictureView(2.0, Spot(0.1, 0.9))),
                        640,
                        480,
                        1920,
                        1080,
                    )
                val plain = PlacementGeometry.of(Placement.Window(empty, fit, Rotation.R0), 640, 480, 1920, 1080)
                assertThat(zoomed).isEqualTo(plain)
                for (r in listOf(zoomed.content, zoomed.source, zoomed.window)) {
                    assertThat(listOf(r.x, r.y, r.w, r.h).all { it.isFinite() }).isTrue()
                }
            }
        }
    }

    @Test
    fun `a fitted picture moves inside its window, and zoomed past it is clipped by the window, its surround kept`() {
        // A portrait picture fitted with bars in the 2.25:1 window, moved to the window's left edge.
        val left =
            PlacementGeometry.of(
                Placement.Window(window, Fit.FIT_BARS, Rotation.R0, PictureView(1.0, Spot(0.0, 0.5))),
                1080,
                1920,
                1920,
                1080,
            )
        assertThat(left.content.x).isWithin(1e-9).of(window.x)
        assertThat(left.source).isEqualTo(NormRect.FULL)
        assertThat(left.window).isEqualTo(window)
        assertThat(left.mode).isEqualTo(PlacementGeometry.Mode.BARS)
        // Zoomed four times, it is taller than the window: the window clips it, and its top part shows.
        val big =
            PlacementGeometry.of(
                Placement.Window(window, Fit.FIT_BLUR, Rotation.R0, PictureView(4.0, Spot(0.5, 0.0))),
                1080,
                1920,
                1920,
                1080,
            )
        assertThat(big.content.y).isWithin(1e-9).of(window.y)
        assertThat(big.content.h).isWithin(1e-9).of(window.h)
        assertThat(big.source.y).isWithin(1e-9).of(0.0)
        assertThat(big.source.h).isWithin(1e-9).of(0.25)
        val plain = PlacementGeometry.of(Placement.Window(window, Fit.FIT_BLUR), 1080, 1920, 1920, 1080)
        assertThat(big.background).isEqualTo(plain.background)
        assertThat(big.mode).isEqualTo(PlacementGeometry.Mode.BLUR)
    }

    @Test
    fun `a turned picture is zoomed and moved as it shows, turned`() {
        // A 16:9 picture turned a quarter is 9:16; filling the 16:9 canvas, it is as wide as the canvas and much taller.
        val g =
            PlacementGeometry.of(
                Placement.Window(NormRect.FULL, Fit.FILL_CROP, Rotation.R90, PictureView(1.0, Spot(0.5, 0.0))),
                1920,
                1080,
                1920,
                1080,
            )
        assertThat(g.quarterTurns).isEqualTo(1)
        assertThat(g.content).isEqualTo(NormRect.FULL)
        // Its top shows: the source starts at the top of the turned picture, as wide as it.
        assertThat(g.source.y).isWithin(1e-9).of(0.0)
        assertThat(g.source.w).isWithin(1e-9).of(1.0)
        assertThat(g.source.h).isWithin(1e-6).of((1080.0 / 1920) * (1080.0 / 1920))
        val bottom =
            PlacementGeometry.of(
                Placement.Window(NormRect.FULL, Fit.FILL_CROP, Rotation.R90, PictureView(1.0, Spot(0.5, 1.0))),
                1920,
                1080,
                1920,
                1080,
            )
        assertThat(bottom.source.y + bottom.source.h).isWithin(1e-9).of(1.0)
    }
}
