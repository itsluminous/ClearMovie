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
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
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
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.SplitSide
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addSideBySideRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.PANEL_DONE_TAG
import com.itsluminous.clearmovie.ui.editor.PIP_TOUCH_TAG
import com.itsluminous.clearmovie.ui.editor.PipTouch
import com.itsluminous.clearmovie.ui.editor.SIDE_SHARE_TAG
import com.itsluminous.clearmovie.ui.editor.SIDE_STACKED_TAG
import com.itsluminous.clearmovie.ui.editor.SPLIT_LINE_TAG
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

/**
 * Two videos side by side in the real app (cm-split-screen), in the preset's frame: the main row plays
 * seconds.mp4 (one flat colour per second, a 440 Hz tone) and a Two pictures row clip_light.mp4 (grey 200 with a
 * moving grey block, a 550 Hz tone), then the first 3 s of seconds.mp4 again. The first shares the picture side by
 * side, its line dragged to give it more room; the second is made Top and bottom from its Two pictures panel and its
 * line dragged down, so both parts change colour each second. The
 * saved video has each part where the preview showed it. Screens and the export are kept in render-tests/.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class SideBySideDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private lateinit var project: Project
    private lateinit var preset: Preset
    private val first = ClipId("side-first")
    private val second = ClipId("side-second")
    private val row = TrackId("side-row")

    @Before
    fun setUp() {
        h.setUp()
        h.bindPreset()
        project =
            runBlocking {
                preset = requireNotNull(h.app.presetStore.effectivePreset(h.presetId))
                val seconds = MediaRef.Store(h.insert("fixtures/seconds.mp4", "video/mp4").toString())
                val light = MediaRef.Store(h.insert("fixtures/clip_light.mp4", "video/mp4").toString())
                val p =
                    ProjectFactory
                        .fromPreset(ProjectId(RandomIds.next()), preset, h.app.presetStore.presetMedia(h.presetId))
                        .addToMain(listOf(VideoClip(ClipId(RandomIds.next()), seconds, sourceDurationMs = 10_000)))
                        .addSideBySideRow(row)
                        .addToTrack(row, VideoClip(first, light, sourceDurationMs = 3000, pip = PipPlacement.DEFAULT), FIRST_MS)
                        .addToTrack(
                            row,
                            VideoClip(second, seconds, sourceDurationMs = 10_000, trimEndMs = 3000, pip = PipPlacement.DEFAULT),
                            SECOND_MS,
                        )
                assertThat(h.app.projectRepository.createDraft(p, inEditor = true)).isTrue()
                p
            }
    }

    @After
    fun tearDown() {
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        h.cleanUp()
    }

    private fun split(id: ClipId): SideBySide? =
        (
            h.app.projectRepository.open.value
                ?.clip(id) as? MediaClip
        )?.pip?.sideBySide

    private fun target(atMs: Long): PipTouch.Target {
        val open = checkNotNull(h.app.projectRepository.open.value)
        return PipTouch.targetsAt(open, preset, atMs).single { it.split != null }
    }

    private fun previewPx(): Pair<Float, Float> {
        val size = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().size }
        return size.width.toFloat() to size.height.toFloat()
    }

    /** The middle of the line between the two at [atMs], in pixels of the preview. */
    private fun lineMiddle(atMs: Long): Offset {
        val t = target(atMs)
        val s = t.split!!
        val (w, hgt) = previewPx()
        val at = s.lineAt(t.room)
        return if (s.side.across) {
            Offset((at * w).toFloat(), ((t.room.y + t.room.h * 0.6) * hgt).toFloat())
        } else {
            Offset(((t.room.x + t.room.w * 0.6) * w).toFloat(), (at * hgt).toFloat())
        }
    }

    private fun dragLine(
        atMs: Long,
        by: Offset,
    ) {
        val from = lineMiddle(atMs)
        read {
            node(PIP_TOUCH_TAG).performTouchInput {
                down(from)
                for (i in 1..STEPS) moveTo(from + by * (i / STEPS.toFloat()))
                up()
            }
        }
    }

    @Test
    fun twoVideosShareThePictureSideBySideAndTopAndBottomWithTheLineDraggedAndTheExportMatches() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            upright(scenario)
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(clipTag(first)) && exists(PIP_TOUCH_TAG) } }
            // The whole video across the timeline, so both items are on screen to tap on a phone of any size (CI's is
            // smaller than a Pixel's).
            tapBar(EditAction.FIT_ALL)
            // On its row it already shares the picture: on the right of this landscape video, half each.
            assertThat(split(first)).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
            read { node(clipTag(first)).performClick() }
            settle()
            compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { exists(SPLIT_LINE_TAG) } }
            shot("side-by-side-1-half")

            // The line, dragged to the left by a fifth of the window: the side-by-side video gets 70%.
            val room = target(FIRST_MS + 1).room
            val (w, hgt) = previewPx()
            dragLine(FIRST_MS + 1, Offset(-(room.w * w).toFloat() * 0.2f, 0f))
            compose.waitUntil(TIMEOUT_MS) { split(first)?.share != 0.5 }
            settle()
            val across = checkNotNull(split(first))
            Log.i(TAG, "SIDEBYSIDE first dragged to $across")
            assertThat(across.side).isEqualTo(SplitSide.RIGHT)
            assertThat(across.share).isWithin(0.03).of(0.7)
            val acrossScreen = drawn("side-by-side-2-dragged", FIRST_MS + 1, across)

            // The second one: Two pictures, Top and bottom, Done, then its line dragged down.
            // Near its right end: the "+" after the selected first item can reach over the second's middle.
            read { node(clipTag(second)).performTouchInput { click(percentOffset(0.9f, 0.5f)) } }
            settle()
            tapBar(EditAction.SIDE_BY_SIDE)
            read { panel(SIDE_STACKED_TAG).performClick() }
            settle()
            Thread.sleep(SETTLE_MS * 2)
            shot("side-by-side-3-panel")
            // Scrolled to its slider, the panel shows Swap places and the share too.
            read { panel(SIDE_SHARE_TAG) }
            settle()
            shot("side-by-side-3-panel-slider")
            read { panel(PANEL_DONE_TAG).performClick() }
            compose.waitUntil(TIMEOUT_MS) { split(second)?.side == SplitSide.BOTTOM }
            settle()
            dragLine(SECOND_MS + 1, Offset(0f, (room.h * hgt).toFloat() * 0.15f))
            compose.waitUntil(TIMEOUT_MS) { split(second)?.share != 0.5 }
            settle()
            val stacked = checkNotNull(split(second))
            Log.i(TAG, "SIDEBYSIDE second dragged to $stacked")
            assertThat(stacked.side).isEqualTo(SplitSide.BOTTOM)
            assertThat(stacked.share).isWithin(0.03).of(0.35)
            val stackedScreen =
                drawn("side-by-side-4-top-bottom", SECOND_MS + 1, stacked) { c ->
                    (0L..2L).any {
                        RenderHarness.close(c, secondColour(it), COLOUR_TOLERANCE)
                    }
                }

            // The export, with what the editor saved.
            val outcome = runBlocking { h.pipeline().run(project.id, ExportQuality.GOOD, "side-by-side") {} }
            val done = (outcome as ExportOutcome.Done).done
            h.exported(done.uri)
            val kept = h.keep(done.uri, "side-by-side-export.mp4")
            RenderHarness.report("SIDEBYSIDE export=${done.width}x${done.height} first=$across second=$stacked room=$room")
            val anySecond = { c: IntArray -> (0L..9L).any { RenderHarness.close(c, secondColour(it), COLOUR_TOLERANCE) } }
            for ((name, atMs, split, screen, own, ownShown) in listOf(
                Check("first", FIRST_MS + 1500, across, acrossScreen, LIGHT) { RenderHarness.close(it, LIGHT, COLOUR_TOLERANCE) },
                Check("second", SECOND_MS + 1500, stacked, stackedScreen, secondColour(1), anySecond),
            )) {
                val frame = RenderHarness.frameAt(kept, atMs * 1000)
                RenderHarness.savePng(frame, "side-by-side-export-t${atMs}ms")
                // Where seconds.mp4 starts, after the preset's intro.
                val mainStart = project.mainLayout().first { it.clip is VideoClip }.startMs
                val main = secondColour((atMs - mainStart) / 1000)
                for ((part, want) in listOf(split.otherRect(room) to main, split.ownRect(room) to own)) {
                    // Low in each part, under clip_light's moving block.
                    val nx = part.x + part.w * 0.5
                    val ny = part.y + part.h * 0.8
                    val exported = RenderHarness.rgb(frame, nx, ny)
                    val shown = onScreen(screen.bitmap, screen.left + (nx * w).toFloat(), screen.top + (ny * hgt).toFloat())
                    RenderHarness.report(
                        "SIDEBYSIDE $name at ${atMs}ms part $part: export=${exported.toList()} preview=${shown.toList()} want=${want.toList()}",
                    )
                    assertWithMessage("export, $name").that(RenderHarness.close(exported, want, COLOUR_TOLERANCE)).isTrue()
                    // The preview shows the moment the timeline tap put the playhead at: the main part is one of seconds.mp4's colours.
                    val shownRight = if (want === own) ownShown(shown) else anySecond(shown)
                    assertWithMessage("preview, $name").that(shownRight).isTrue()
                }
                // The line is where the model puts it: the export changes colour within a pixel or two of it.
                val line = split.lineAt(room)
                val probe = if (split.side.across) room.y + room.h * 0.8 else room.x + room.w * 0.5
                val edge = findEdge(frame, split.side.across, probe, line)
                RenderHarness.report("SIDEBYSIDE $name line model=$line export=$edge")
                assertWithMessage(
                    "export, $name line",
                ).that(edge).isWithin(3.0 / (if (split.side.across) frame.width else frame.height)).of(line)
            }
        }
    }

    private data class Check(
        val name: String,
        val atMs: Long,
        val split: SideBySide,
        val screen: Screen,
        /** What the side-by-side video's part shows then, and what the preview shows there at the playhead. */
        val own: IntArray,
        val ownShown: (IntArray) -> Boolean,
    )

    private data class Screen(
        val bitmap: Bitmap,
        val left: Float,
        val top: Float,
    )

    /** A screenshot once the preview at [atMs] shows the main row and the side-by-side video in their parts. */
    private fun drawn(
        name: String,
        atMs: Long,
        split: SideBySide,
        ready: (IntArray) -> Boolean = { RenderHarness.close(it, LIGHT, COLOUR_TOLERANCE) },
    ): Screen {
        val room = target(atMs).room
        val (w, hgt) = previewPx()
        val (left, top) = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().boundsInWindow.let { it.left to it.top } }
        val own = split.ownRect(room)
        var screen = shot(name)
        val by = System.currentTimeMillis() + TIMEOUT_MS
        val at = { b: Bitmap -> onScreen(b, left + ((own.x + own.w * 0.5) * w).toFloat(), top + ((own.y + own.h * 0.8) * hgt).toFloat()) }
        while (!ready(at(screen)) && System.currentTimeMillis() < by) {
            Thread.sleep(500)
            screen = shot(name)
        }
        RenderHarness.report("SIDEBYSIDE preview $name own part at ${at(screen).toList()}")
        return Screen(screen, left, top)
    }

    /** Where, along the row (or column) at [probe], the picture changes most within 5% of [near]. */
    private fun findEdge(
        frame: Bitmap,
        across: Boolean,
        probe: Double,
        near: Double,
    ): Double {
        val size = if (across) frame.width else frame.height
        val from = ((near - 0.05) * size).toInt().coerceAtLeast(1)
        val to = ((near + 0.05) * size).toInt().coerceAtMost(size - 2)
        var best = from
        var bestJump = -1
        for (i in from..to) {
            val a = pixel(frame, across, probe, i - 1)
            val b = pixel(frame, across, probe, i + 1)
            val jump = (0..2).sumOf { kotlin.math.abs(a[it] - b[it]) }
            if (jump > bestJump) {
                bestJump = jump
                best = i
            }
        }
        return best.toDouble() / size
    }

    private fun pixel(
        frame: Bitmap,
        across: Boolean,
        probe: Double,
        at: Int,
    ): IntArray {
        val x = if (across) at else (probe * frame.width).toInt()
        val y = if (across) (probe * frame.height).toInt() else at
        val c = frame.getPixel(x.coerceIn(0, frame.width - 1), y.coerceIn(0, frame.height - 1))
        return intArrayOf(android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c))
    }

    private fun tapBar(action: EditAction) {
        read {
            val scroller = compose.onAllNodes(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG)), useUnmergedTree = true)
            if (scroller.fetchSemanticsNodes().isNotEmpty()) scroller.onFirst().performScrollToNode(hasTestTag(barActionTag(action)))
            compose.onNodeWithTag(barActionTag(action)).performClick()
        }
        settle()
    }

    private fun panel(tag: String): SemanticsNodeInteraction {
        val inScroll = compose.onAllNodes(hasTestTag(tag) and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()
        val n = compose.onNodeWithTag(tag)
        return if (inScroll) n.performScrollTo() else n
    }

    /** A screenshot of the whole screen, kept in render-tests/ as [name].png. */
    private fun shot(name: String): Bitmap {
        val bitmap = checkNotNull(automation.takeScreenshot())
        FileOutputStream(File(RenderHarness.outDir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    private fun onScreen(
        bitmap: Bitmap,
        x: Float,
        y: Float,
    ): IntArray = RenderHarness.rgb(bitmap, (x / bitmap.width).toDouble(), (y / bitmap.height).toDouble())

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
        const val TAG = "SideBySideDeviceTest"
        const val TIMEOUT_MS = 20_000L
        const val LAUNCH_TIMEOUT_MS = 60_000L
        const val SETTLE_MS = 1_500L
        const val STEPS = 20

        const val FIRST_MS = 3_000L
        const val SECOND_MS = 7_000L

        /** The preview is drawn on screen and the export encoded: colours land within this of the file's. */
        const val COLOUR_TOLERANCE = 48

        val LIGHT = intArrayOf(200, 200, 200)

        /** seconds.mp4's colour in its second [s] (scripts/make-fixtures.sh). */
        fun secondColour(s: Long): IntArray {
            val c = listOf(0xE53935, 0xFB8C00, 0xFDD835, 0x43A047, 0x00ACC1, 0x1E88E5, 0x3949AB, 0x8E24AA, 0xD81B60, 0x6D4C41)[s.toInt()]
            return intArrayOf(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF)
        }
    }
}
