package com.itsluminous.clearmovie.render

import android.graphics.Bitmap
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.PresetMedia
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addSideBySideRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.render.RenderHarness.fixture
import com.itsluminous.clearmovie.render.RenderHarness.report
import com.itsluminous.clearmovie.render.RenderHarness.savePng
import com.itsluminous.clearmovie.render.plan.PreviewSchedule
import com.itsluminous.clearmovie.render.plan.PreviewSchedule.LaneEntry
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.render.preview.LayeredPreviewEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Paused, a Two pictures row shows the frame of its item at the playhead, even when the phone's main thread is
 * busy right after the playhead moves (cm-two-pictures-paused). The row plays clip_light.mp4 from 3 s to 6 s
 * (grey 200 with a grey 128 block moving 200 px a second, scripts/make-fixtures.sh), then nothing for a second,
 * then seconds.mp4. A row that was played to put its first frame up, and stopped by the main thread a moment
 * later, ran on while the main thread was busy: past the playhead, and past the item's end into seconds.mp4, so a
 * paused Two pictures part showed the wrong video. Here the main thread is held busy just after each paused seek,
 * then the block's place says which moment of clip_light the row shows. The main row and the frame (keyed, so
 * drawn through video effects) are checked too. Last, with the playhead left where it is, the rows get new surfaces,
 * then smaller ones and their size again, as when a panel opens and closes: a keyed frame paused through that kept
 * a picture drawn for the smaller size, in a corner of its surface.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PreviewPausedLaneDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun pausedRowsShowTheFrameAtThePlayheadWhenTheMainThreadIsBusy() {
        val ids = SequentialIds("p")
        val row = TrackId("side-row")
        val project =
            ProjectFactory
                .fromPreset(
                    ProjectId("paused-lane"),
                    RenderHarness.preset,
                    PresetMedia(introMs = 2000, frameMs = 12_000, endingMs = 3000),
                    ids,
                ).addToMain(listOf(VideoClip(ClipId("main"), fixture("seconds.mp4"), sourceDurationMs = 10_000)), ids = ids)
                .addSideBySideRow(row)
                .addToTrack(
                    row,
                    VideoClip(ClipId("light"), fixture("clip_light.mp4"), sourceDurationMs = 3000, pip = PipPlacement.DEFAULT),
                    3000,
                ).addToTrack(
                    row,
                    VideoClip(
                        ClipId("after"),
                        fixture("seconds.mp4"),
                        sourceDurationMs = 10_000,
                        trimEndMs = 3000,
                        pip = PipPlacement.DEFAULT,
                    ),
                    7000,
                )
        val schedule = PreviewSchedule.of(RenderPlanBuilder(RenderHarness.preset).build(project, shortSide = 720))
        val side =
            schedule.overlays.indexOfFirst { lane ->
                lane.entries.any { (it as? LaneEntry.Play)?.media == fixture("clip_light.mp4") }
            }
        val light = schedule.overlays[side].entries.first { (it as? LaneEntry.Play)?.media == fixture("clip_light.mp4") }
        val frameLane = schedule.overlays.indexOfFirst { lane -> lane.entries.any { (it as? LaneEntry.Play)?.key != null } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val results = mutableListOf<String>()
        var failed = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var main: TextureView
            lateinit var views: MutableList<TextureView>
            lateinit var engine: LayeredPreviewEngine
            lateinit var layout: FrameLayout
            scenario.onActivity { activity ->
                main = TextureView(activity)
                views = schedule.overlays.map { TextureView(activity).apply { isOpaque = false } }.toMutableList()
                layout =
                    FrameLayout(activity).apply {
                        addView(main, ViewGroup.LayoutParams(VIEW_W, VIEW_H))
                        views.forEach { addView(it, ViewGroup.LayoutParams(VIEW_W, VIEW_H)) }
                    }
                activity.setContentView(layout)
                engine = LayeredPreviewEngine(activity, scope)
                engine.setMainSurface(main)
                engine.load(schedule, RenderHarness.resolver(), startUs = 0, play = false)
                views.forEachIndexed { i, v -> engine.setOverlaySurface(i, v) }
            }
            Thread.sleep(SETTLE_MS)

            fun bitmapOf(view: TextureView): Bitmap? {
                var b: Bitmap? = null
                instrumentation.runOnMainSync { b = view.bitmap }
                return b
            }

            // Paused at [clipMs] into clip_light, the main thread busy for [busyMs] right after the seek. Without a
            // seek, the playhead stays where it is and every row gets a new surface, or its surface is made smaller
            // and then its size again, as when the preview is laid out again (a panel opened and closed).
            fun check(
                clipMs: Long,
                busyMs: Long,
                change: Change = Change.SEEK,
            ) {
                val atUs = light.startUs + clipMs * 1000
                var blinks = 0
                val seen = mutableListOf<String>()
                if (change == Change.RESIZED || change == Change.RESHAPED) {
                    // Smaller (or, reshaped, only narrower, as a Two pictures line drag makes a part), then back.
                    val h = if (change == Change.RESIZED) VIEW_H * 7 / 10 else VIEW_H
                    instrumentation.runOnMainSync { views.forEach { it.layoutParams = FrameLayout.LayoutParams(VIEW_W * 7 / 10, h) } }
                    Thread.sleep(SETTLE_MS)
                    instrumentation.runOnMainSync { views.forEach { it.layoutParams = FrameLayout.LayoutParams(VIEW_W, VIEW_H) } }
                    // Looked at every 40 ms while it is drawn again. The frame may show the picture drawn for the
                    // smaller size until it is drawn again (as it did before, until the seek that followed); once
                    // drawn again it stays whole, and the Two pictures row never shows anything but clip_light.
                    var whole = false
                    var stale = false
                    val until = System.currentTimeMillis() + SETTLE_MS
                    while (System.currentTimeMillis() < until) {
                        val f = bitmapOf(views[frameLane])
                        val edge = f?.let { RenderHarness.rgb(it, 0.995, 0.5, r = 1) }
                        val isWhole = edge?.let { it[0] > 150 && it[1] < 80 } == true
                        if (!isWhole) stale = true
                        if (stale && whole && !isWhole) blinks++
                        if (stale) whole = whole || isWhole
                        val row = bitmapOf(views[side])?.let { RenderHarness.rgb(it, 0.5, 0.8) }
                        if (row == null || !RenderHarness.close(row, LIGHT, 40)) blinks++
                        seen +=
                            "${if (isWhole) "F" else "f"}${if (row != null &&
                                RenderHarness.close(
                                    row,
                                    LIGHT,
                                    40,
                                )
                            ) {
                                "R"
                            } else {
                                "r${row?.toList()}"
                            }}"
                        Thread.sleep(40)
                    }
                }
                instrumentation.runOnMainSync {
                    if (change == Change.NEW_SURFACES) {
                        views.indices.forEach { i ->
                            val old = views[i]
                            val fresh = TextureView(old.context).apply { isOpaque = false }
                            layout.removeView(old)
                            engine.releaseOverlaySurface(i, old)
                            layout.addView(fresh, ViewGroup.LayoutParams(VIEW_W, VIEW_H))
                            engine.setOverlaySurface(i, fresh)
                            views[i] = fresh
                        }
                    } else if (change == Change.SEEK) {
                        engine.seekTo(atUs)
                    }
                    Thread.sleep(busyMs)
                }
                Thread.sleep(SETTLE_MS)
                // What the row shows, and still shows a while later (it must not move while paused).
                val first = bitmapOf(views[side])
                Thread.sleep(HOLD_MS)
                val later = bitmapOf(views[side])
                val name = "paused-lane-${clipMs}ms-busy${busyMs}ms-${change.name.lowercase()}"
                later?.let { savePng(it, name) }
                val shown = later?.let(::blockMs)
                val held = first?.let(::blockMs)
                val ground = later?.let { RenderHarness.rgb(it, 0.5, 0.8) }
                val ok =
                    blinks == 0 &&
                        shown != null &&
                        abs(shown - clipMs) <= TOLERANCE_MS &&
                        held == shown &&
                        ground?.let { RenderHarness.close(it, LIGHT, 40) } == true
                // The main row at the same moment (seconds.mp4, one colour a second) and the preset's frame.
                val mainShown = bitmapOf(main)?.let { RenderHarness.rgb(it, 0.5, 0.5) }
                // The frame (keyed, so drawn through video effects) at its own moment too: its white block moves
                // 300 px a second along its strip, every 4 s.
                val frameBitmap = bitmapOf(views[frameLane])
                val frameEntry = schedule.overlays[frameLane].entries.last { it.startUs <= atUs } as LaneEntry.Play
                val frameWant = ((frameEntry.clipStartUs + atUs - frameEntry.startUs) / 1000) % FRAME_PERIOD_MS
                val frameShows = frameBitmap?.let(::frameBlockMs)
                // Its red border at the right edge: the whole frame is drawn over the whole surface.
                val frameEdge = frameBitmap?.let { RenderHarness.rgb(it, 0.995, 0.5, r = 1) }
                val frameOk =
                    frameEdge?.let { it[0] > 150 && it[1] < 80 } == true &&
                        frameBitmap.let(::stripShown) &&
                        frameShows != null &&
                        abs(frameShows - frameWant) <= TOLERANCE_MS
                val surfaces = if (change == Change.SEEK) "" else ", ${change.name.lowercase().replace('_', ' ')}"
                val verdict = if (ok && frameOk) "right" else "WRONG"
                val looks = seen.joinToString("")
                val line =
                    "paused lane at clip ${clipMs}ms, main thread busy ${busyMs}ms$surfaces: block says ${shown}ms (first look $held), " +
                        "ground ${ground?.toList()}, main ${mainShown?.toList()}, frame at ${frameShows}ms of ${frameWant}ms " +
                        "(edge ${frameEdge?.toList()}), blinks $blinks $looks, $verdict"
                results += line
                report(line)
                if (!ok || !frameOk) failed = true
            }
            // Not busy: the plain paused seek.
            check(clipMs = 1500, busyMs = 0)
            // Busy longer than what is left of the item (as on the full-size emulator), and near the item's end.
            check(clipMs = 1500, busyMs = 3500)
            check(clipMs = 2700, busyMs = 1200)
            check(clipMs = 600, busyMs = 2000)
            check(clipMs = 600, busyMs = 0, change = Change.NEW_SURFACES)
            check(clipMs = 600, busyMs = 0, change = Change.RESIZED)
            check(clipMs = 600, busyMs = 0, change = Change.RESHAPED)
            // Past the row's gap, on its next item (seconds.mp4, one colour a second): the right video, at its moment.
            val after = schedule.overlays[side].entries.last { it is LaneEntry.Play }
            val afterUs = after.startUs + 1_500_000
            instrumentation.runOnMainSync {
                engine.seekTo(afterUs)
                Thread.sleep(2000)
            }
            Thread.sleep(SETTLE_MS)
            val afterShown = bitmapOf(views[side])?.let { RenderHarness.rgb(it, 0.5, 0.5) }
            val afterOk = afterShown?.let { RenderHarness.close(it, SECOND_1, 40) } == true
            val afterLine =
                "paused lane on its next item at 1500ms, main thread busy 2000ms: ${afterShown?.toList()}, " +
                    if (afterOk) "right" else "WRONG"
            results += afterLine
            report(afterLine)
            if (!afterOk) failed = true
            instrumentation.runOnMainSync { engine.release() }
        }
        scope.cancel()
        val summary = "paused two pictures lane: ${results.joinToString("; ")}"
        assertWithMessage(summary).that(failed).isFalse()
    }

    private enum class Change { SEEK, NEW_SURFACES, RESIZED, RESHAPED }

    /** The moment of clip_light [b] shows, from where its block is (x = 200 px a second of 1280), or null if none. */
    private fun blockMs(b: Bitmap): Long? {
        val y = (b.height * BLOCK_Y).toInt()
        var left = -1
        var right = -1
        for (x in 0 until b.width) {
            val c = b.getPixel(x, y)
            val luma =
                RenderHarness.luma(
                    intArrayOf(android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c)),
                )
            if (abs(luma - BLOCK_LUMA) < 25) {
                if (left < 0) left = x
                right = x
            }
        }
        if (left < 0 || right - left < b.width * 0.03) return null
        val px = left.toDouble() / b.width * SOURCE_W
        return (px / BLOCK_PX_PER_S * 1000).toLong()
    }

    /** The moment of frame.mp4 [b] shows (its white block at x = 400 + 300 px a second of 1920), or null if none. */
    private fun frameBlockMs(b: Bitmap): Long? {
        val y = (b.height * FRAME_BLOCK_Y).toInt()
        var left = -1
        for (x in (b.width * FRAME_SEARCH_FROM).toInt() until b.width) {
            val c = b.getPixel(x, y)
            if (android.graphics.Color.red(c) > 225 && android.graphics.Color.green(c) > 225 && android.graphics.Color.blue(c) > 225) {
                left = x
                break
            }
        }
        if (left < 0) return null
        val px = left.toDouble() / b.width * FRAME_W - FRAME_BLOCK_FROM
        return (px / FRAME_PX_PER_S * 1000).toLong()
    }

    /** The frame's blue strip (0x1440B4), opaque, under the window at the right edge (where its block never goes). */
    private fun stripShown(b: Bitmap): Boolean {
        val c = b.getPixel(b.width * 95 / 100, b.height * 885 / 1000)
        return android.graphics.Color.alpha(c) > 200 && android.graphics.Color.blue(c) > 120 && android.graphics.Color.red(c) < 90
    }

    private companion object {
        const val VIEW_W = 640
        const val VIEW_H = 360
        const val SETTLE_MS = 1500L
        const val HOLD_MS = 1000L

        /** A frame and a half at 30 fps, plus the seek's own snap to a frame. */
        const val TOLERANCE_MS = 70L
        val LIGHT = intArrayOf(200, 200, 200)

        /** seconds.mp4 in its second 1 (0xFB8C00, scripts/make-fixtures.sh). */
        val SECOND_1 = intArrayOf(0xFB, 0x8C, 0x00)

        /** clip_light's block: grey 128, 60x40 at y 20 of 720, moving 200 px a second along 1280. */
        const val BLOCK_Y = 40.0 / 720
        const val BLOCK_LUMA = 128.0
        const val SOURCE_W = 1280.0
        const val BLOCK_PX_PER_S = 200.0

        /** frame.mp4's block: white, 120x100 at y 900 of 1080, x 400 + 300 px a second, every 4 s (past its logo). */
        const val FRAME_BLOCK_Y = 950.0 / 1080
        const val FRAME_SEARCH_FROM = 300.0 / 1920
        const val FRAME_W = 1920.0
        const val FRAME_BLOCK_FROM = 400.0
        const val FRAME_PX_PER_S = 300.0
        const val FRAME_PERIOD_MS = 4000L
    }
}
