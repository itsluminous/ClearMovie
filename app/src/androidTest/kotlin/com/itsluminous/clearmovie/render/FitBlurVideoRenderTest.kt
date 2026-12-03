package com.itsluminous.clearmovie.render

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Corner
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.Rotation
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.setShape
import com.itsluminous.clearmovie.domain.model.trimVideo
import com.itsluminous.clearmovie.render.RenderHarness.fixture
import com.itsluminous.clearmovie.render.RenderHarness.frameAt
import com.itsluminous.clearmovie.render.RenderHarness.report
import com.itsluminous.clearmovie.render.RenderHarness.rgb
import com.itsluminous.clearmovie.render.RenderHarness.savePng
import com.itsluminous.clearmovie.render.plan.PreviewSchedule
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.render.preview.LayeredPreviewEngine
import com.itsluminous.clearmovie.render.preview.StillLoader
import com.itsluminous.clearmovie.ui.editor.LayeredPreview
import com.itsluminous.clearmovie.ui.editor.PREVIEW_TAG
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Fit, blurred background on a video (cm-fit-type): the background is the
 * moving video's own blurred picture, as YouTube shows an upright video on a
 * wide screen, in the export and in the editor's preview, for a MAIN item and
 * for a picture-in-picture item. `seconds.mp4` is one flat colour per second
 * (scripts/make-fixtures.sh), so the background's colour says which second of
 * the video it was taken from.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class FitBlurVideoRenderTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The colour of each second of seconds.mp4 (as PreviewTimingDeviceTest). */
    private val secondColours =
        listOf(0xE53935, 0xFB8C00, 0xFDD835, 0x43A047, 0x00ACC1, 0x1E88E5, 0x3949AB, 0x8E24AA, 0xD81B60, 0x6D4C41)

    /** The second whose colour [c] is, darkened as the background is (to 80%), or not. */
    private fun secondOf(
        c: IntArray,
        darkened: Boolean = true,
    ): Int = secondColours.indices.minBy { distanceTo(c, it, darkened) }

    /** How far [c] is from the colour of [second] (squared, in RGB), darkened as the background is or not. */
    private fun distanceTo(
        c: IntArray,
        second: Int,
        darkened: Boolean,
    ): Double {
        val k = if (darkened) 0.8 else 1.0
        val s = secondColours[second]
        val dr = c[0] - (s shr 16 and 0xFF) * k
        val dg = c[1] - (s shr 8 and 0xFF) * k
        val db = c[2] - (s and 0xFF) * k
        return dr * dr + dg * dg + db * db
    }

    /** Whether [c] is some second's background colour at all, not merely nearest to one (grey is nearest to second 2). */
    private fun isASecondsBackground(c: IntArray): Boolean = distanceTo(c, secondOf(c), darkened = true) <= MATCH_LIMIT * MATCH_LIMIT

    /**
     * Whether [c] is the background's darkening over no picture at all: the tint ([EMPTY_TINT]) alone, as an empty
     * surface read for the background shows (cm-flaky-render-test).
     */
    private fun isEmptyTint(c: IntArray): Boolean = c.all { abs(it - EMPTY_TINT) <= EMPTY_TINT_SLACK }

    /** A wide video on an upright canvas, all of it shown: blurred bands above and below it. */
    private fun upright(): Project {
        val ids = SequentialIds("u")
        return ProjectFactory
            .blank(ProjectId("fit-blur-video"), ids)
            .setShape(CanvasShape.PORTRAIT)
            .addToMain(listOf(VideoClip(ids.clipId(), fixture("seconds.mp4"), sourceDurationMs = 10_000, fit = Fit.FIT_BLUR)), ids = ids)
    }

    @Test
    fun theExportsBackgroundIsTheMovingVideosOwnBlurredPicture() {
        val out = RenderHarness.export(RenderPlanBuilder().build(upright(), shortSide = 480), "fit-blur-video")
        for (second in listOf(0, 3, 6)) {
            val f = frameAt(out.file, second * 1_000_000L + 500_000)
            savePng(f, "fit-blur-video-t$second.5")
            // The band above the picture (the picture is 9/16 of the width tall, in the middle).
            val band = rgb(f, 0.5, 0.12, r = 6)
            val picture = rgb(f, 0.5, 0.5, r = 6)
            report("fit-blur video export t=$second.5 s: band ${band.toList()} picture ${picture.toList()}")
            assertWithMessage("picture at $second.5 s").that(secondOf(picture, darkened = false)).isEqualTo(second)
            assertWithMessage("background at $second.5 s follows the video").that(secondOf(band)).isEqualTo(second)
        }
    }

    /** A wide video turned upright in a picture-in-picture box, all of it shown: blurred bands beside it, the border round the box. */
    @Test
    fun aFittedPictureInPictureVideoHasItsBlurredPictureBesideItAndTheBorderRoundItsBox() {
        val ids = SequentialIds("p")
        val pip = PipPlacement(Corner.TOP_RIGHT, 0.5)
        val project =
            ProjectFactory
                .blank(ProjectId("fit-blur-pip"), ids)
                .addToMain(listOf(VideoClip(ids.clipId(), fixture("clip_dark.mp4"), sourceDurationMs = 3000)), ids = ids)
                .addTimedClip(
                    VideoClip(
                        ids.clipId(),
                        fixture("seconds.mp4"),
                        sourceDurationMs = 10_000,
                        rotation = Rotation.R90,
                        fit = Fit.FIT_BLUR,
                        pip = pip,
                    ),
                    ids = ids,
                )
        val rect = RenderPlanBuilder.pipRect(pip, com.itsluminous.clearmovie.domain.model.NormRect.FULL, 16.0 / 9)
        val out = RenderHarness.export(RenderPlanBuilder().build(project, shortSide = 720), "fit-blur-pip")
        for (second in listOf(0, 2)) {
            val f = frameAt(out.file, second * 1_000_000L + 500_000)
            savePng(f, "fit-blur-pip-t$second.5")
            // The picture is 9/16 of the box's height wide, in its middle: the band a tenth of the box in from its edge.
            val side = rgb(f, rect.x + rect.w * 0.1, rect.y + rect.h / 2)
            val picture = rgb(f, rect.x + rect.w / 2, rect.y + rect.h / 2)
            // Just outside the box's top edge: the white border.
            val border = rgb(f, rect.x + rect.w * 0.1, rect.y - 1.5 / 720, r = 0)
            report("fit-blur pip export t=$second.5 s: side ${side.toList()} picture ${picture.toList()} border ${border.toList()}")
            assertWithMessage("pip picture at $second.5 s").that(secondOf(picture, darkened = false)).isEqualTo(second)
            assertWithMessage("pip background at $second.5 s").that(secondOf(side)).isEqualTo(second)
            // Darkened as the export darkens it: dimmer than the picture.
            assertThat(side.sum()).isLessThan(picture.sum())
            assertWithMessage("white border round the box").that(border.all { it > 170 }).isTrue()
        }
    }

    /**
     * [project] in the editor's preview, [w] x [h] dp, its engine loaded and stopped at 0.5 s;
     * [check] gets a way to grab the preview and the engine. Released after.
     */
    private fun inPreview(
        project: Project,
        w: Int,
        h: Int,
        check: (grab: () -> Bitmap, engine: LayeredPreviewEngine) -> Unit,
    ) {
        val schedule = PreviewSchedule.of(RenderPlanBuilder().build(project, shortSide = 720))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val activity = compose.activity
        val engine = LayeredPreviewEngine(activity, scope)
        val stills = StillLoader(activity)
        val resolver = RenderHarness.resolver()
        instrumentation.runOnMainSync { engine.load(schedule, resolver, startUs = 500_000, play = false) }
        compose.setContent {
            val state by engine.state.collectAsState()
            ClearMovieTheme(dynamicColor = false) {
                LayeredPreview(engine, schedule, state, stills, resolver, Modifier.size(w.dp, h.dp))
            }
        }
        try {
            check({
                compose.waitForIdle()
                compose.onNodeWithTag(PREVIEW_TAG).captureToImage().asAndroidBitmap()
            }, engine)
        } finally {
            instrumentation.runOnMainSync { engine.release() }
            scope.cancel()
        }
    }

    /**
     * Stopped at each of [moments] (us), the second the picture shows (sampled at [picture]) and
     * the second its background shows (at [band]), once both settle on the second wanted.
     */
    private fun stoppedAt(
        grab: () -> Bitmap,
        engine: LayeredPreviewEngine,
        moments: List<Pair<Long, Int>>,
        picture: Pair<Double, Double>,
        band: Pair<Double, Double>,
        name: String,
        /**
         * Wait for the band to match the picture shown rather than the model's second (see the PiP test): a
         * picture of the second wanted or the one after it, never the moment before the seek still on the surface.
         */
        asShown: Boolean = false,
        /** Gets each grab, at any moment, whose picture or background is the darkening over no picture. */
        empties: MutableList<String>? = null,
    ): List<String> =
        moments.map { (us, wanted) ->
            instrumentation.runOnMainSync { engine.seekTo(us) }
            var b = IntArray(3)
            var p = IntArray(3)
            var shot: Bitmap? = null
            val until = System.currentTimeMillis() + SETTLE_LIMIT_MS
            do {
                Thread.sleep(300)
                shot = grab()
                b = rgb(shot, band.first, band.second, r = 3)
                p = rgb(shot, picture.first, picture.second, r = 3)
                if (isEmptyTint(b) || isEmptyTint(p)) empties?.add("${us / 1000} ms: picture ${p.toList()} band ${b.toList()}")
                val second = if (asShown) secondOf(p, darkened = false).takeIf { it == wanted || it == wanted + 1 } else wanted
            } while (
                (!isASecondsBackground(b) || second == null || secondOf(b) != second || secondOf(p, darkened = false) != second) &&
                System.currentTimeMillis() < until
            )
            savePng(checkNotNull(shot), "$name-at${us / 1000}ms")
            report(
                "$name at ${us / 1000} ms: picture ${p.toList()} (second ${secondOf(
                    p,
                    false,
                )}), band ${b.toList()} (second ${secondOf(b)})",
            )
            "${us / 1000}:${secondOf(p, darkened = false)}/${secondOf(b)}"
        }

    /**
     * The editor's preview, stopped at moments of two blurred videos one after the other (0..3 s
     * and 5..8 s of the file): the bands settle on that moment's colour, not the item's first frame
     * held, nor the item before's. Then, playing, the bands move on with the picture and never lead it.
     */
    @Test
    fun thePreviewsBackgroundFollowsTheVideo() {
        val ids = SequentialIds("v")
        val project =
            ProjectFactory
                .blank(ProjectId("fit-blur-preview"), ids)
                .setShape(CanvasShape.PORTRAIT)
                .addToMain(
                    listOf(
                        VideoClip(ClipId("a"), fixture("seconds.mp4"), sourceDurationMs = 10_000, fit = Fit.FIT_BLUR),
                        VideoClip(ClipId("b"), fixture("seconds.mp4"), sourceDurationMs = 10_000, fit = Fit.FIT_BLUR),
                    ),
                    ids = ids,
                ).trimVideo(ClipId("a"), 0, 3000)
                .trimVideo(ClipId("b"), 5000, 8000)
        inPreview(project, 270, 480) { grab, engine ->
            val empties = mutableListOf<String>()
            val seen =
                stoppedAt(
                    grab,
                    engine,
                    // 4.5 s is b's file 6.5 s: a background held at b's first frame (second 5) would show.
                    listOf(500_000L to 0, 2_500_000L to 2, 4_500_000L to 6, 5_500_000L to 7),
                    picture = 0.5 to 0.5,
                    band = 0.5 to 0.12,
                    name = "fit-blur-video-preview",
                    empties = empties,
                )
            assertWithMessage("never the background of an empty surface").that(empties).isEmpty()
            // Each moment: the picture's second and the background's.
            assertThat(seen).containsExactly("500:0/0", "2500:2/2", "4500:6/6", "5500:7/7").inOrder()

            // Playing from 0.5 s: the background moves on with the video, never ahead of the picture.
            instrumentation.runOnMainSync { engine.seekTo(500_000) }
            Thread.sleep(1_500)
            instrumentation.runOnMainSync { engine.play() }
            val bands = mutableListOf<Int>()
            val ahead = mutableListOf<String>()
            repeat(PLAY_SAMPLES) {
                Thread.sleep(350)
                val shot = grab()
                val b = secondOf(rgb(shot, 0.5, 0.12, r = 3))
                val p = secondOf(rgb(shot, 0.5, 0.5, r = 3), darkened = false)
                report("fit-blur-video-preview playing: picture second $p, band second $b")
                bands += b
                // The file's seconds only go up through a and b: the background may trail the picture, never lead it.
                if (b > p) ahead += "band $b over picture $p"
            }
            instrumentation.runOnMainSync { engine.pause() }
            assertWithMessage("the background moved while playing: $bands").that(bands.distinct().size).isAtLeast(2)
            assertWithMessage("never ahead of the picture").that(ahead).isEmpty()
        }
    }

    /** The same for a fitted picture-in-picture video: the blur beside it in its box follows it. */
    @Test
    fun thePreviewsPictureInPictureBackgroundFollowsItsVideo() {
        val ids = SequentialIds("q")
        val pip = PipPlacement(Corner.TOP_RIGHT, 0.5)
        val project =
            ProjectFactory
                .blank(ProjectId("fit-blur-pip-preview"), ids)
                .addToMain(listOf(VideoClip(ids.clipId(), fixture("clip_dark.mp4"), sourceDurationMs = 3000)), ids = ids)
                .addTimedClip(
                    VideoClip(
                        ids.clipId(),
                        fixture("seconds.mp4"),
                        sourceDurationMs = 10_000,
                        rotation = Rotation.R90,
                        fit = Fit.FIT_BLUR,
                        pip = pip,
                    ),
                    ids = ids,
                )
        val rect = RenderPlanBuilder.pipRect(pip, com.itsluminous.clearmovie.domain.model.NormRect.FULL, 16.0 / 9)
        val moments = listOf(500_000L to 0, 2_500_000L to 2)
        inPreview(project, 640, 360) { grab, engine ->
            val empties = mutableListOf<String>()
            val seen =
                stoppedAt(
                    grab,
                    engine,
                    moments,
                    picture = rect.x + rect.w / 2 to rect.y + rect.h / 2,
                    band = rect.x + rect.w * 0.1 to rect.y + rect.h / 2,
                    name = "fit-blur-pip-preview",
                    asShown = true,
                    empties = empties,
                )
            // Its surface empty, before its first picture, the box shows the item's first frame blurred, never the
            // darkening over nothing: a flat grey, which is nearest to second 2's yellow and passed for it.
            assertWithMessage("never the background of an empty surface").that(empties).isEmpty()
            // A stopped picture-in-picture video plays on a little past a seek until its first frame is on screen
            // (LayeredPreviewEngine.showStill), so its picture may be the next second's: the background is checked
            // against the picture shown, at each moment, and must move with it.
            val pairs = seen.map { it.substringAfter(':').split('/').map(String::toInt) }
            assertWithMessage("the picture is the moment stopped at, or just after it: $seen")
                .that(pairs.map { it[0] }.zip(moments.map { it.second }).all { (p, wanted) -> p == wanted || p == wanted + 1 })
                .isTrue()
            assertWithMessage("the background is the picture's own: $seen").that(pairs.all { (p, b) -> p == b }).isTrue()
            assertWithMessage("it moved with the picture: $seen").that(pairs.map { it[0] }.distinct()).hasSize(2)
        }
    }

    private companion object {
        /** How long a stopped seek may take to put its frame, and the background taken from it, up. */
        const val SETTLE_LIMIT_MS = 8000L

        /** Samples taken while playing, 350 ms apart (about 2.5 s of the first item). */
        const val PLAY_SAMPLES = 7

        /**
         * How far (in RGB) a background may be from its second's darkened colour: the preview's were within about
         * 25 in CI's and local runs' reports, and the empty surface's grey (204, 204, 204) is over 150 from every second's.
         */
        const val MATCH_LIMIT = 80.0

        /** Each channel of the background's darkening (LayeredPreview's 0xCCCCCC multiply) drawn over no picture. */
        const val EMPTY_TINT = 0xCC
        const val EMPTY_TINT_SLACK = 6
    }
}
