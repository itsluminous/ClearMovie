package com.itsluminous.clearmovie.render

import android.graphics.Bitmap
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.Rotation
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.Transition
import com.itsluminous.clearmovie.domain.model.TransitionKind
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.applyTransitionToAll
import com.itsluminous.clearmovie.domain.model.mainSlot
import com.itsluminous.clearmovie.domain.model.normalized
import com.itsluminous.clearmovie.domain.model.setShape
import com.itsluminous.clearmovie.render.RenderHarness.fixture
import com.itsluminous.clearmovie.render.RenderHarness.frameAt
import com.itsluminous.clearmovie.render.RenderHarness.report
import com.itsluminous.clearmovie.render.RenderHarness.rgb
import com.itsluminous.clearmovie.render.RenderHarness.savePng
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A video on MAIN turned by Rotate, in a portrait video (cm-rotate-video): each quarter turn is drawn clockwise
 * in the saved video, its Fill or fit applied to the turned shape (covered, or fitted with bars or blur), a
 * crossfade into a turned video blends the turned picture, and a phone's upright clip (stored on its side with
 * a rotation in the file) turns from the way it is shown. quadrants.mp4 is photo_quadrants.png as a 2 s
 * 640x480 video: red top left, green top right, blue bottom left, white bottom right. quadrants_rot90.mp4 shows
 * the same at 480x640, stored turned a quarter anticlockwise with a 90 degree rotation, as a phone records it.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class RotatedVideoRenderTest {
    private enum class Colour { RED, GREEN, BLUE, WHITE, BLACK }

    /** What a sampled colour is, by its brightest channels (the encode shifts exact values). */
    private fun IntArray.colour(): Colour? {
        val (r, g, b) = Triple(this[0], this[1], this[2])
        return when {
            r > 180 && g > 180 && b > 180 -> Colour.WHITE
            r < 40 && g < 40 && b < 40 -> Colour.BLACK
            r > 150 && g < 90 && b < 90 -> Colour.RED
            g > 150 && r < 90 && b < 90 -> Colour.GREEN
            b > 150 && r < 90 && g < 90 -> Colour.BLUE
            else -> null
        }
    }

    @Test
    fun eachQuarterTurnOfAVideoIsDrawnClockwiseWithItsFitAndInItsTransition() {
        val ids = SequentialIds("rv")

        fun video(
            rotation: Rotation,
            fit: Fit,
            file: String = "quadrants.mp4",
        ) = VideoClip(ids.clipId(), fixture(file), sourceDurationMs = 2000, trimEndMs = 1000, rotation = rotation, fit = fit)
        val items =
            listOf(
                video(Rotation.R90, Fit.FILL_CROP),
                video(Rotation.R180, Fit.FIT_BARS),
                video(Rotation.R270, Fit.FIT_BLUR),
                video(Rotation.R90, Fit.FIT_BARS),
                video(Rotation.R0, Fit.FIT_BARS),
                video(Rotation.R90, Fit.FIT_BARS, "quadrants_rot90.mp4"),
            )
        val project =
            ProjectFactory
                .blank(ProjectId("rotate-video"), ids)
                .addToMain(items, ids = ids)
                .setShape(CanvasShape.PORTRAIT)
                .applyTransitionToAll(Transition(TransitionKind.CROSSFADE, CROSSFADE_MS))
                .normalized()
        val plan = RenderPlanBuilder().build(project, shortSide = 360)
        assertThat(plan.width to plan.height).isEqualTo(360 to 640)
        val out = RenderHarness.export(plan, "rotate-video")

        fun startUs(id: ClipId) = requireNotNull(project.mainSlot(id)).startMs * 1000
        val failures = mutableListOf<String>()

        fun check(
            name: String,
            frame: Bitmap,
            points: Map<Pair<Double, Double>, Colour>,
        ) {
            for ((p, want) in points) {
                val got = rgb(frame, p.first, p.second)
                report("rotate-video $name at ${p.first},${p.second} = ${got.toList()} want $want")
                if (got.colour() != want) failures += "$name at ${p.first},${p.second}: ${got.toList()}, want $want"
            }
        }

        // Each item's middle: past the crossfade into it, before the one out of it.
        val middles = items.map { frameAt(out.file, startUs(it.id) + ITEM_MIDDLE_US) }
        middles.forEachIndexed { i, f -> savePng(f, "rotate-video-item${i + 1}") }
        // A quarter turn clockwise, 3:4 now, covers the 9:16 canvas, its sides cut: no bars, blue top left, red top right.
        check(
            "90 fill",
            middles[0],
            mapOf(
                (0.25 to 0.04) to Colour.BLUE,
                (0.25 to 0.25) to Colour.BLUE,
                (0.75 to 0.25) to Colour.RED,
                (0.25 to 0.75) to Colour.WHITE,
                (0.75 to 0.75) to Colour.GREEN,
            ),
        )
        // Upside down it is 4:3 again, fitted to the width (y 0.29..0.71) with bars above and below.
        check(
            "180 bars",
            middles[1],
            mapOf(
                (0.5 to 0.1) to Colour.BLACK,
                (0.5 to 0.9) to Colour.BLACK,
                (0.25 to 0.42) to Colour.WHITE,
                (0.75 to 0.42) to Colour.BLUE,
                (0.25 to 0.58) to Colour.GREEN,
                (0.75 to 0.58) to Colour.RED,
            ),
        )
        // Three quarters, 3:4, fitted (y 0.125..0.875): green top left, white top right, its own blur above.
        check(
            "270 blur",
            middles[2],
            mapOf(
                (0.25 to 0.3) to Colour.GREEN,
                (0.75 to 0.3) to Colour.WHITE,
                (0.25 to 0.7) to Colour.RED,
                (0.75 to 0.7) to Colour.BLUE,
            ),
        )
        // Above it, its blurred copy, darkened as the export darkens it (to 80%): not a bar, nor the picture itself.
        val blur = rgb(middles[2], 0.25, 0.04)
        val below = rgb(middles[2], 0.25, 0.3)
        report("rotate-video 270 blur above the picture = ${blur.toList()}, the picture under it ${below.toList()}")
        if (blur.max() < MIN_BLUR || blur.max() > below.max() * DARKENED) {
            failures += "270 blur above the picture: ${blur.toList()} against the picture's ${below.toList()}"
        }
        // A quarter turn fitted: 3:4 between bars above and below.
        check(
            "90 bars",
            middles[3],
            mapOf(
                (0.5 to 0.05) to Colour.BLACK,
                (0.25 to 0.3) to Colour.BLUE,
                (0.75 to 0.3) to Colour.RED,
                (0.25 to 0.7) to Colour.WHITE,
                (0.75 to 0.7) to Colour.GREEN,
            ),
        )
        // Upright again: as the file, between bars.
        check(
            "0 bars",
            middles[4],
            mapOf(
                (0.5 to 0.1) to Colour.BLACK,
                (0.25 to 0.42) to Colour.RED,
                (0.75 to 0.42) to Colour.GREEN,
                (0.25 to 0.58) to Colour.BLUE,
                (0.75 to 0.58) to Colour.WHITE,
            ),
        )
        // A phone's upright clip turned a quarter: turned from how it is shown, so 4:3 between bars, blue top left.
        check(
            "upright clip turned 90",
            middles[5],
            mapOf(
                (0.5 to 0.1) to Colour.BLACK,
                (0.25 to 0.42) to Colour.BLUE,
                (0.75 to 0.42) to Colour.RED,
                (0.25 to 0.58) to Colour.WHITE,
                (0.75 to 0.58) to Colour.GREEN,
            ),
        )
        // Halfway through the crossfade from the turned first item into the upside-down second: at the top left the
        // first's blue is half faded into the second's black bar.
        val half = frameAt(out.file, startUs(items[1].id) + CROSSFADE_MS * 1000 / 2)
        savePng(half, "rotate-video-crossfade")
        val mix = rgb(half, 0.25, 0.1)
        report("rotate-video crossfade at 0.25,0.1 = ${mix.toList()}")
        assertWithMessage("crossfade mix ${mix.toList()}").that(mix[2]).isIn(Range.closed(50, 200))
        assertWithMessage("crossfade mix ${mix.toList()}").that(maxOf(mix[0], mix[1])).isLessThan(60)
        assertWithMessage(failures.joinToString("; ")).that(failures).isEmpty()
    }

    private companion object {
        const val CROSSFADE_MS = 400L
        const val ITEM_MIDDLE_US = 500_000L

        /** Its blurred picture is never as dark as a bar. */
        const val MIN_BLUR = 40

        /** ...and is darker than the picture (the export draws it at 80%). */
        const val DARKENED = 0.9
    }
}
