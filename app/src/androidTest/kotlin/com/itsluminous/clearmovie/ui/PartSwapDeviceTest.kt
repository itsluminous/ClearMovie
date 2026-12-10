package com.itsluminous.clearmovie.ui

import android.app.UiAutomation
import android.content.res.Configuration
import android.graphics.Bitmap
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
import com.itsluminous.clearmovie.ui.editor.LIFTED_PART_TAG
import com.itsluminous.clearmovie.ui.editor.PIP_TOUCH_TAG
import com.itsluminous.clearmovie.ui.editor.PipTouch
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
 * Two pictures swapped by holding one part and sliding it to the other side, in the real app
 * (cm-two-pictures-drag-swap). The main row plays seconds.mp4 (one flat colour per second) and a Two pictures row
 * clip_light.mp4 (grey 200) twice: on the right, then at the bottom. The main row's part of each is held and slid
 * across: the left one to the right, the top one down. Each swaps, the preview draws them swapped (grey where the
 * main row's colour was), and the saved video has each part where the preview showed it.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PartSwapDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private lateinit var project: Project
    private lateinit var preset: Preset
    private val first = ClipId("swap-first")
    private val second = ClipId("swap-second")
    private val row = TrackId("swap-row")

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
                            VideoClip(
                                second,
                                light,
                                sourceDurationMs = 3000,
                                pip = PipPlacement.DEFAULT.copy(sideBySide = SideBySide(SplitSide.BOTTOM, 0.5)),
                            ),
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

    private fun open(): Project = checkNotNull(h.app.projectRepository.open.value)

    private fun split(id: ClipId): SideBySide? = (open().clip(id) as? MediaClip)?.pip?.sideBySide

    private fun target(atMs: Long): PipTouch.Target = PipTouch.targetsAt(open(), preset, atMs).single { it.split != null }

    private fun previewPx(): Pair<Float, Float> {
        val size = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().size }
        return size.width.toFloat() to size.height.toFloat()
    }

    private fun middle(r: NormRect): Offset {
        val (w, hgt) = previewPx()
        return Offset(((r.x + r.w / 2) * w).toFloat(), ((r.y + r.h / 2) * hgt).toFloat())
    }

    /**
     * [from] held still past the hold time, slid to [to] step by step, and lifted, with a screenshot while held. At every
     * step the lifted card under the finger shows the held part's own picture, one of seconds.mp4's colours, never the
     * grey of the other part: no frame flashes the other picture as the two swap.
     */
    private fun holdAndSlide(
        from: Offset,
        to: Offset,
        heldShot: String,
    ) {
        val (left, top) = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().boundsInWindow.let { it.left to it.top } }
        // The line the finger goes past, drawn faint over the card while held, in pixels along the slide.
        val across = abs(to.x - from.x) > abs(to.y - from.y)
        val along = { o: Offset -> if (across) o.x else o.y }
        val (w, hgt) = previewPx()
        val pair = target(if (across) FIRST_MS + 1 else SECOND_MS + 1)
        val guide = (pair.split!!.lineAt(pair.room) * (if (across) w else hgt)).toFloat()
        val guideReach =
            12f *
                InstrumentationRegistry
                    .getInstrumentation()
                    .targetContext.resources.displayMetrics.density
        var holdMs = 0L
        read {
            node(PIP_TOUCH_TAG).performTouchInput {
                holdMs = viewConfiguration.longPressTimeoutMillis + 100
                down(from)
                advanceEventTime(holdMs)
            }
        }
        // The phone's touch-and-hold time, waited out on the test's clock, which the gesture's own wait runs on.
        compose.mainClock.advanceTimeBy(holdMs)
        for (i in 1..STEPS) {
            val at = from + (to - from) * (i / STEPS.toFloat())
            read { node(PIP_TOUCH_TAG).performTouchInput { moveTo(at) } }
            runCatching { compose.waitForIdle() }
            // A little behind the finger along the slide, inside the card (the card trails the finger by the touch
            // slop), and off the faint line drawn over it while held.
            // Two places behind the finger, far enough apart that one of them is clear of the line.
            val way = (to - from) / (to - from).getDistance()
            val probe = listOf(0.5f, 2.6f).map { at - way * (it * guideReach) }.first { abs(along(it) - guide) >= guideReach }
            val seen = onScreen(checkNotNull(automation.takeScreenshot()), left + probe.x, top + probe.y)
            RenderHarness.report("PARTSWAP $heldShot step $i card=${seen.toList()}")
            assertWithMessage("the card shows the held picture at step $i")
                .that((0L..9L).any { RenderHarness.close(seen, secondColour(it), COLOUR_TOLERANCE) })
                .isTrue()
        }
        assertWithMessage("the held part is drawn lifted").that(exists(LIFTED_PART_TAG)).isTrue()
        shot(heldShot)
        read { node(PIP_TOUCH_TAG).performTouchInput { up() } }
        compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { !exists(LIFTED_PART_TAG) } }
    }

    @Test
    fun theMainPartHeldAndSlidAcrossSwapsSideBySideAndTopAndBottomAndTheExportMatches() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            upright(scenario)
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(clipTag(first)) && exists(PIP_TOUCH_TAG) } }
            tapBar(EditAction.FIT_ALL)
            assertThat(split(first)).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
            read { node(clipTag(first)).performTouchInput { click(percentOffset(0.5f, 0.5f)) } }
            settle()

            // Side by side: the main row's part, on the left, held and slid to the right part's middle.
            val room = target(FIRST_MS + 1).room
            val begun = SideBySide(SplitSide.RIGHT, 0.5)
            holdAndSlide(middle(begun.otherRect(room)), middle(begun.ownRect(room)), "part-swap-1-held")
            compose.waitUntil(TIMEOUT_MS) { split(first)?.side == SplitSide.LEFT }
            settle()
            val across = checkNotNull(split(first))
            assertThat(across).isEqualTo(SideBySide(SplitSide.LEFT, 0.5))
            val acrossScreen = drawn("part-swap-2-swapped", FIRST_MS + 1, across)

            // Top and bottom: the main row's part, at the top, held and slid down.
            read { node(clipTag(second)).performTouchInput { click(percentOffset(0.9f, 0.5f)) } }
            settle()
            val start = SideBySide(SplitSide.BOTTOM, 0.5)
            assertThat(split(second)).isEqualTo(start)
            val stackedRoom = target(SECOND_MS + 1).room
            holdAndSlide(middle(start.otherRect(stackedRoom)), middle(start.ownRect(stackedRoom)), "part-swap-3-held-top")
            compose.waitUntil(TIMEOUT_MS) { split(second)?.side == SplitSide.TOP }
            settle()
            val stacked = checkNotNull(split(second))
            assertThat(stacked).isEqualTo(SideBySide(SplitSide.TOP, 0.5))
            val stackedScreen = drawn("part-swap-4-swapped-top", SECOND_MS + 1, stacked)

            // The export, with what the editor saved.
            val outcome = runBlocking { h.pipeline().run(project.id, ExportQuality.GOOD, "part-swap") {} }
            val done = (outcome as ExportOutcome.Done).done
            h.exported(done.uri)
            val kept = h.keep(done.uri, "part-swap-export.mp4")
            RenderHarness.report("PARTSWAP export=${done.width}x${done.height} first=$across second=$stacked room=$room")
            val (w, hgt) = previewPx()
            val mainStart = project.mainLayout().first { it.clip is VideoClip }.startMs
            for ((name, atMs, split, screen, own) in listOf(
                Check("first", FIRST_MS + 1500, across, acrossScreen, LIGHT),
                Check("second", SECOND_MS + 1500, stacked, stackedScreen, LIGHT),
            )) {
                val frame = RenderHarness.frameAt(kept, atMs * 1000)
                RenderHarness.savePng(frame, "part-swap-export-t${atMs}ms")
                val main = secondColour((atMs - mainStart) / 1000)
                for ((part, want) in listOf(split.otherRect(room) to main, split.ownRect(room) to own)) {
                    val nx = part.x + part.w * 0.5
                    val ny = part.y + part.h * 0.8
                    val exported = RenderHarness.rgb(frame, nx, ny)
                    val shown = onScreen(screen.bitmap, screen.left + (nx * w).toFloat(), screen.top + (ny * hgt).toFloat())
                    RenderHarness.report(
                        "PARTSWAP $name at ${atMs}ms part $part: export=${exported.toList()} preview=${shown.toList()} want=${want.toList()}",
                    )
                    assertWithMessage("export, $name").that(RenderHarness.close(exported, want, COLOUR_TOLERANCE)).isTrue()
                    // The item's part is grey where the main row's colour was before the swap. The main row's part shows the
                    // moment the timeline tap put the playhead at: one of seconds.mp4's colours, never the grey.
                    val shownRight =
                        if (want === own) {
                            RenderHarness.close(shown, LIGHT, COLOUR_TOLERANCE)
                        } else {
                            (0L..9L).any { RenderHarness.close(shown, secondColour(it), COLOUR_TOLERANCE) } &&
                                !RenderHarness.close(shown, LIGHT, COLOUR_TOLERANCE)
                        }
                    assertWithMessage("preview, $name").that(shownRight).isTrue()
                }
            }
        }
    }

    private data class Check(
        val name: String,
        val atMs: Long,
        val split: SideBySide,
        val screen: Screen,
        val own: IntArray,
    )

    private data class Screen(
        val bitmap: Bitmap,
        val left: Float,
        val top: Float,
    )

    /** A screenshot once the preview at [atMs] shows the Two pictures item's part as [ready] wants it. */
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
        RenderHarness.report("PARTSWAP preview $name own part at ${at(screen).toList()}")
        return Screen(screen, left, top)
    }

    private fun tapBar(action: EditAction) {
        read {
            val scroller = compose.onAllNodes(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG)), useUnmergedTree = true)
            if (scroller.fetchSemanticsNodes().isNotEmpty()) scroller.onFirst().performScrollToNode(hasTestTag(barActionTag(action)))
            compose.onNodeWithTag(barActionTag(action)).performClick()
        }
        settle()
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
