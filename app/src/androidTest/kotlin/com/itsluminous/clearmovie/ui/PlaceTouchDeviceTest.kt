package com.itsluminous.clearmovie.ui

import android.app.UiAutomation
import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TextClip
import com.itsluminous.clearmovie.domain.model.addText
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.PIP_TOUCH_TAG
import com.itsluminous.clearmovie.ui.editor.PlaceTouch
import com.itsluminous.clearmovie.ui.editor.REDO_TAG
import com.itsluminous.clearmovie.ui.editor.UNDO_TAG
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.work.ExportOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * Captions, frames, photos and videos dragged and pinched on the preview in the real app (cm-place-others), on the
 * preset's frame: the frame pinched smaller and moved, the photo zoomed and moved in its window, the caption moved and
 * pinched bigger, the video zoomed and moved, each gesture one Undo; then the saved video shows the photo and the
 * video where the preview showed them. Both are quadrant pictures (red, green, blue and white quarters), so the
 * colour the model puts at each point is known, and the screen and the export are read there. Screens and the export
 * are kept in render-tests/ for the record.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PlaceTouchDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private lateinit var project: Project
    private lateinit var preset: Preset
    private var photo = ClipId("unset")
    private var video = ClipId("unset")
    private var caption = ClipId("unset")
    private lateinit var aspects: Map<MediaRef, Double>

    @Before
    fun setUp() {
        h.setUp()
        h.bindPreset()
        project =
            runBlocking {
                preset = requireNotNull(h.app.presetStore.effectivePreset(h.presetId))
                val p = h.photo(PHOTO_MS)
                val v = h.video("fixtures/quadrants.mp4").copy(sourceDurationMs = VIDEO_MS, trimEndMs = VIDEO_MS)
                photo = p.id
                video = v.id
                aspects = mapOf(p.media to 640.0 / 360, v.media to 640.0 / 480)
                var made =
                    ProjectFactory
                        .fromPreset(ProjectId(RandomIds.next()), preset, h.app.presetStore.presetMedia(h.presetId))
                        .addToMain(listOf(p, v))
                val slot = made.mainLayout().first { it.clip.id == photo }
                made = made.addText("Namaste", slot.startMs + 500, PHOTO_MS - 1000)
                caption =
                    made.tracks
                        .flatMap { it.clips }
                        .single { it is TextClip }
                        .id
                assertThat(h.app.projectRepository.createDraft(made, inEditor = true)).isTrue()
                made
            }
    }

    @After
    fun tearDown() {
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        h.cleanUp()
    }

    private fun open(): Project = checkNotNull(h.app.projectRepository.open.value)

    private fun frameId(): ClipId =
        open()
            .tracks
            .single { it.presetRole == PresetRole.FRAME }
            .clips
            .single()
            .id

    private fun slotMid(id: ClipId): Long = open().mainLayout().first { it.clip.id == id }.let { it.startMs + it.durationMs / 2 }

    private fun targets(atMs: Long) = PlaceTouch.targetsAt(open(), preset, atMs) { aspects[it] }

    private fun previewPx(): Pair<Float, Float> {
        val size = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().size }
        return size.width.toFloat() to size.height.toFloat()
    }

    private fun at(
        x: Double,
        y: Double,
    ): Offset {
        val (w, hgt) = previewPx()
        return Offset((x * w).toFloat(), (y * hgt).toFloat())
    }

    private fun centreOf(r: NormRect) = at(r.x + r.w / 2, r.y + r.h / 2)

    private fun drag(
        from: Offset,
        by: Offset,
    ) = read {
        node(PIP_TOUCH_TAG).performTouchInput {
            down(from)
            for (i in 1..STEPS) moveTo(from + by * (i / STEPS.toFloat()))
            up()
        }
    }

    private fun pinch(
        c: Offset,
        from: Float,
        to: Float,
    ) = read {
        node(PIP_TOUCH_TAG).performTouchInput {
            pinch(c - Offset(from, 0f), c - Offset(to, 0f), c + Offset(from, 0f), c + Offset(to, 0f), durationMillis = 700)
        }
    }

    /** Waits until [what] of the open project changes from [was], then returns it. */
    private fun <T> changed(
        was: T,
        what: () -> T,
    ): T {
        compose.waitUntil(TIMEOUT_MS) { what() != was }
        settle()
        return what()
    }

    @Test
    fun framePhotoCaptionAndVideoAreDraggedAndPinchedAndTheExportShowsThemAsThePreviewDid() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            upright(scenario)
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(clipTag(photo)) && exists(PIP_TOUCH_TAG) } }
            // The whole video across the timeline, so every item is on screen to tap on a phone of any size (CI's is
            // smaller than a Pixel's).
            tapBar(EditAction.FIT_ALL)
            read { node(clipTag(photo)).performClick() }
            settle()
            Thread.sleep(SETTLE_MS * 2)
            shot("place-1-before")
            val (w, hgt) = previewPx()
            val atPhoto = slotMid(photo)

            // The frame. The preset's caption sits on its strip, and a touch takes what is on top, so the frame is
            // selected on its row first: then a touch anywhere on it holds it. Two fingers together, smaller; then one
            // finger, to the right.
            val frame = frameId()

            fun place() = (open().clip(frame) as OverlayClip).place
            read { node(clipTag(frame)).performClick() }
            settle()
            val usual = targets(atPhoto).filterIsInstance<PlaceTouch.Frame>().single()
            pinch(centreOf(usual.area!!), w * 0.3f, w * 0.19f)
            val smaller = checkNotNull(changed(null) { place() })
            Log.i(TAG, "PLACE frame pinched -> $smaller")
            assertWithMessage("the frame is smaller").that(smaller.scale).isLessThan(0.85)
            assertWithMessage("the frame is not at its smallest").that(smaller.scale).isGreaterThan(0.45)
            shot("place-2-frame-pinched")
            drag(centreOf(targets(atPhoto).filterIsInstance<PlaceTouch.Frame>().single().rect), Offset(w * 0.08f, 0f))
            val moved = checkNotNull(changed(smaller) { place() })
            Log.i(TAG, "PLACE frame dragged -> $moved")
            assertWithMessage("the frame moved right").that(moved.spot.x).isGreaterThan(smaller.spot.x)
            shot("place-3-frame-dragged")

            // The photo, in the frame's window (the frame no longer selected): two fingers apart, zoomed; then one finger,
            // up and to the left.
            read { node(clipTag(photo)).performClick() }
            settle()

            fun photoView() = (open().clip(photo) as MediaClip).view
            val window = targets(atPhoto).filterIsInstance<PlaceTouch.Picture>().single().window
            pinch(centreOf(window), w * 0.06f, w * 0.12f)
            val zoomed = checkNotNull(changed(null) { photoView() })
            assertWithMessage("the photo is zoomed").that(zoomed.zoom).isGreaterThan(1.5)
            assertWithMessage("the photo is not at its largest").that(zoomed.zoom).isLessThan(3.0)
            shot("place-4-photo-pinched")
            drag(at(window.x + window.w * 0.3, window.y + window.h * 0.3), Offset(-w * 0.1f, -hgt * 0.08f))
            val panned = checkNotNull(changed(zoomed) { photoView() })
            Log.i(TAG, "PLACE photo $zoomed -> $panned")
            shot("place-5-photo-dragged")

            // The caption, on top of the photo: up, then bigger.
            fun captionStyle() = (open().clip(caption) as TextClip).style.resolve(open().captionDefaults)
            val words = captionStyle()
            // To the top of the picture, off the photo.
            drag(centreOf(words.box), Offset(0f, -hgt * 0.9f))
            val raised = changed(words) { captionStyle() }
            assertWithMessage("the caption moved up").that(raised.box.y).isLessThan(words.box.y)
            pinch(centreOf(raised.box), w * 0.08f, w * 0.18f)
            val bigger = changed(raised) { captionStyle() }
            Log.i(TAG, "PLACE caption $words -> $raised -> $bigger")
            assertWithMessage("the caption's words are bigger").that(bigger.sizePx).isGreaterThan(raised.sizePx)
            assertWithMessage("the photo stayed").that(photoView()).isEqualTo(panned)
            shot("place-6-caption")

            // The video: zoomed and moved, then one Undo takes back only the move, and Redo brings it back.
            read { node(clipTag(video)).performClick() }
            settle()
            val atVideo = slotMid(video)

            fun videoView() = (open().clip(video) as MediaClip).view
            val vWindow = targets(atVideo).filterIsInstance<PlaceTouch.Picture>().single().window
            pinch(centreOf(vWindow), w * 0.06f, w * 0.12f)
            val vZoomed = checkNotNull(changed(null) { videoView() })
            drag(centreOf(vWindow), Offset(w * 0.1f, hgt * 0.06f))
            val vPanned = checkNotNull(changed(vZoomed) { videoView() })
            Log.i(TAG, "PLACE video $vZoomed -> $vPanned")
            read { node(UNDO_TAG).performClick() }
            compose.waitUntil(TIMEOUT_MS) { videoView() == vZoomed }
            read { node(REDO_TAG).performClick() }
            compose.waitUntil(TIMEOUT_MS) { videoView() == vPanned }
            settle()
            Thread.sleep(SETTLE_MS)
            val videoScreen = shot("place-7-video")

            // Back on the photo, for its screen. Near its left end: on a narrow phone (CI's) the "+" before the selected
            // video reaches over the photo's middle.
            read { node(clipTag(photo)).performTouchInput { click(percentOffset(0.15f, 0.5f)) } }
            settle()
            Thread.sleep(SETTLE_MS * 2)
            val photoScreen = shot("place-8-photo-final")

            val outcome = runBlocking { h.pipeline().run(project.id, ExportQuality.GOOD, "place-touch") {} }
            val done = (outcome as ExportOutcome.Done).done
            h.exported(done.uri)
            val kept = h.keep(done.uri, "place-touch-export.mp4")
            val (left, top) = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().boundsInWindow.let { it.left to it.top } }
            RenderHarness.report(
                "PLACE final frame=${place()} photo=${photoView()} video=${videoView()} " +
                    "caption=${captionStyle().box} size=${captionStyle().sizePx} " +
                    "export=${done.width}x${done.height} preview at ($left, $top) ${w}x$hgt photoMs=$atPhoto videoMs=$atVideo",
            )
            val avoid = captionStyle().box
            for ((name, id, ms, screen) in listOf(Quad("photo", photo, atPhoto, photoScreen), Quad("video", video, atVideo, videoScreen))) {
                val frameBitmap = RenderHarness.frameAt(kept, ms * 1000)
                RenderHarness.savePng(frameBitmap, "place-touch-export-$name-t${ms}ms")
                val t = targets(ms).filterIsInstance<PlaceTouch.Picture>().single { it.clipId == id }
                val p = t.shown
                var checked = 0
                for (u in GRID) {
                    for (v in GRID) {
                        val x = t.window.x + t.window.w * u
                        val y = t.window.y + t.window.h * v
                        if (name == "photo" && x in avoid.x - 0.02..avoid.x + avoid.w + 0.02 &&
                            y in avoid.y - 0.02..avoid.y + avoid.h + 0.02
                        ) {
                            continue
                        }
                        val pu = (x - p.x) / p.w
                        val pv = (y - p.y) / p.h
                        if (abs(pu - 0.5) < EDGE || abs(pv - 0.5) < EDGE) continue
                        val want = quadrant(pu, pv)
                        val exported = RenderHarness.rgb(frameBitmap, x, y)
                        val shown = RenderHarness.rgb(screen, ((left + x * w) / screen.width), ((top + y * hgt) / screen.height))
                        RenderHarness.report(
                            "PLACE $name at ($x, $y) picture ($pu, $pv): want=${want.toList()} export=${exported.toList()} preview=${shown.toList()}",
                        )
                        assertWithMessage("export, $name at ($x, $y)").that(RenderHarness.close(exported, want, COLOUR_TOLERANCE)).isTrue()
                        assertWithMessage("preview, $name at ($x, $y)").that(RenderHarness.close(shown, want, COLOUR_TOLERANCE)).isTrue()
                        checked++
                    }
                }
                assertWithMessage("points checked on the $name").that(checked).isAtLeast(6)
            }
        }
    }

    private data class Quad(
        val name: String,
        val id: ClipId,
        val ms: Long,
        val screen: Bitmap,
    )

    /** The quadrant pictures' colour at ([u], [v]) of the picture: red, green, blue and white quarters. */
    private fun quadrant(
        u: Double,
        v: Double,
    ): IntArray =
        when {
            u < 0.5 && v < 0.5 -> intArrayOf(255, 0, 0)
            u >= 0.5 && v < 0.5 -> intArrayOf(0, 255, 0)
            u < 0.5 -> intArrayOf(0, 0, 255)
            else -> intArrayOf(255, 255, 255)
        }

    /** A screenshot of the whole screen, kept in render-tests/ as [name].png. */
    private fun shot(name: String): Bitmap {
        val bitmap = checkNotNull(automation.takeScreenshot())
        FileOutputStream(File(RenderHarness.outDir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    private fun tapBar(action: EditAction) {
        read {
            val scroller = compose.onAllNodes(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG)), useUnmergedTree = true)
            if (scroller.fetchSemanticsNodes().isNotEmpty()) scroller.onFirst().performScrollToNode(hasTestTag(barActionTag(action)))
            compose.onNodeWithTag(barActionTag(action)).performClick()
        }
        settle()
    }

    /** Gives the preview time to draw what the model now says. */
    private fun settle() {
        Thread.sleep(SETTLE_MS)
        runCatching { compose.waitForIdle() }
    }

    private fun upright(scenario: ActivityScenario<MainActivity>) {
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        compose.waitUntil(LAUNCH_TIMEOUT_MS) {
            var turned = false
            runCatching {
                scenario.onActivity {
                    turned = it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                }
            }
            turned
        }
    }

    private fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun exists(tag: String): Boolean =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** [block], tried again while Compose is busy (the preview's players post frames on a software-GPU emulator). */
    private fun <T> read(block: () -> T): T {
        val end = System.currentTimeMillis() + TIMEOUT_MS
        while (true) {
            try {
                return block()
            } catch (e: ComposeNotIdleException) {
                if (System.currentTimeMillis() > end) throw e
            } catch (e: ComposeTimeoutException) {
                if (System.currentTimeMillis() > end) throw e
            }
            Thread.sleep(200)
        }
    }

    private fun notYetIfBusy(check: () -> Boolean): Boolean =
        try {
            check()
        } catch (e: ComposeNotIdleException) {
            false
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") != true) throw e
            false
        }

    private companion object {
        const val TAG = "PlaceTouchDeviceTest"
        const val TIMEOUT_MS = 20_000L
        const val LAUNCH_TIMEOUT_MS = 60_000L
        const val SETTLE_MS = 1_500L
        const val STEPS = 20
        const val PHOTO_MS = 4_000L
        const val VIDEO_MS = 2_000L

        /** The preview is drawn on screen and the export encoded: colours land within this of the picture's. */
        const val COLOUR_TOLERANCE = 56

        /** Points nearer than this (share of the picture) to a quarter's edge are not read: scaling blurs the edge. */
        const val EDGE = 0.04

        /** Where in the window points are read, each way. */
        val GRID = listOf(0.12, 0.3, 0.5, 0.7, 0.88)
    }
}
