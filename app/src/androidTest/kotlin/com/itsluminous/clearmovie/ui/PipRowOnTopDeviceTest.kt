package com.itsluminous.clearmovie.ui

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ClipData
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.isInternal
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.media.MediaPermissions
import com.itsluminous.clearmovie.domain.export.ExportQuality
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Corner
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.totalDurationMs
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.editor.BAR_TAG
import com.itsluminous.clearmovie.ui.editor.PIP_TOUCH_TAG
import com.itsluminous.clearmovie.ui.editor.PipTouch
import com.itsluminous.clearmovie.ui.editor.addRowTag
import com.itsluminous.clearmovie.ui.editor.barActionTag
import com.itsluminous.clearmovie.ui.editor.insertOptionTag
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.RowType
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.editor.timeline.rowHeaderTag
import com.itsluminous.clearmovie.work.ExportOutcome
import kotlinx.coroutines.runBlocking
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * A new picture-in-picture row is drawn on top in the real app (cm-pip-row-on-top). On the preset's frame, a video
 * already has a big blue photo in picture in picture at the top right. Add row > Picture in picture and Add here put
 * photo_quadrants.png (red, green, blue and white quarters) at the same corner, smaller: it shows over the blue photo
 * in the preview and in the saved video. Send backward puts it under the blue photo (only blue shows there), Bring
 * forward on top again, and each saved video shows what the preview showed. Screens, frames and the saved videos are
 * kept in render-tests/ for the record.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PipRowOnTopDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private lateinit var project: Project
    private lateinit var preset: Preset
    private lateinit var quadrants: Uri
    private val blue = ClipId("on-top-blue")

    @Before
    fun setUp() {
        h.setUp()
        h.bindPreset()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        MediaPermissions.toRequest(Build.VERSION.SDK_INT).forEach { automation.grantRuntimePermission(context.packageName, it) }
        quadrants = h.insert("fixtures/photo_quadrants.png", "image/png")
        project =
            runBlocking {
                preset = requireNotNull(h.app.presetStore.effectivePreset(h.presetId))
                val p =
                    ProjectFactory
                        .fromPreset(ProjectId(RandomIds.next()), preset, h.app.presetStore.presetMedia(h.presetId))
                        .addToMain(listOf(h.video("fixtures/clip_light.mp4"), h.video("fixtures/clip_light.mp4")))
                        .addTimedClip(
                            h
                                .photo(PIP_MS, "fixtures/photo_blue.png")
                                .copy(id = blue, pip = PipPlacement(Corner.TOP_RIGHT, BIG_SCALE))
                                .withStartMs(PIP_START_MS),
                        )
                assertThat(h.app.projectRepository.createDraft(p, inEditor = true)).isTrue()
                p
            }
        Intents.init()
    }

    @After
    fun tearDown() {
        runCatching { Intents.release() }
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        h.cleanUp()
    }

    private fun open(): Project = checkNotNull(h.app.projectRepository.open.value)

    private fun blueRow(): TrackId = checkNotNull(open().trackOf(blue)).id

    @Test
    fun aNewPictureInPictureRowIsDrawnOnTopAndSendBackwardAndBringForwardMoveItInThePreviewAndTheSavedVideo() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            upright(scenario)
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(clipTag(blue)) && exists(PIP_TOUCH_TAG) } }
            // The playhead inside the blue photo's time, where the new photo is added.
            seekTo(SEEK_MS.toFloat() / open().totalDurationMs())
            settle()
            shot("on-top-0-before")

            // Add row > Picture in picture: a new row, selected; Add here > the gallery answers with the quadrants.
            deselect()
            bar(EditAction.ADD_ROW)
            tap(addRowTag(RowType.PIP))
            compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { exists(barActionTag(EditAction.ADD_HERE)) } }
            val added =
                open()
                    .tracks
                    .filter { it.type == TrackType.VISUAL && it.id != blueRow() }
                    .single()
                    .id
            val stackingAdded = open().stacking
            shot("on-top-1-row-added")
            bar(EditAction.ADD_HERE)
            pickerAnswers(quadrants)
            tap(insertOptionTag("gallery"))
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { open().requireTrack(added).clips.isNotEmpty() }
            val item =
                open()
                    .requireTrack(added)
                    .clips
                    .single()
                    .id
            settle()
            val atMs = open().requireClip(item).startMs + SAMPLE_AFTER_MS
            RenderHarness.report(
                "ONTOP new photo ${open().requireClip(item).startMs}..${open().requireClip(item).endMs} ms, read at $atMs ms",
            )
            assertWithMessage("both photos show at $atMs ms")
                .that(atMs >= open().requireClip(blue).startMs && atMs < open().requireClip(blue).endMs)
                .isTrue()
            seekTo(atMs.toFloat() / open().totalDurationMs())
            settle()
            val rect = rectOf(item, atMs)
            assertWithMessage("the new photo lies inside the blue one").that(inside(rect, rectOf(blue, atMs))).isTrue()
            // Read first, so a run that fails below still keeps what the screen showed.
            val shownOnTop = previewShows(rect, "on-top-2-added-on-top", onTop = true)

            // The new row is the top picture layer: over the blue photo's row and the frame, under the words.
            val frameRow = open().tracks.single { it.presetRole == PresetRole.FRAME }.id
            val order = open().stacking
            RenderHarness.report("ONTOP stacking after add=${stackingAdded.map { it.value }} with item=${order.map { it.value }}")
            assertThat(order.indexOf(added)).isGreaterThan(order.indexOf(blueRow()))
            assertThat(order.indexOf(added)).isGreaterThan(order.indexOf(frameRow))
            assertThat(order.drop(order.indexOf(added) + 1).map { open().requireTrack(it).type }.toSet())
                .isEqualTo(setOf(TrackType.TEXT))
            assertWithMessage("the preview shows the new photo on top").that(shownOnTop).isTrue()
            val onTopExport = exportShows(atMs, rect, "on-top-export-added", onTop = true)

            // Send backward on the new row: now under the blue photo, so only blue shows where it is.
            tap(rowHeaderTag(added.value))
            bar(EditAction.SEND_BACKWARD)
            compose.waitUntil(TIMEOUT_MS) { open().stacking.indexOf(added) < open().stacking.indexOf(blueRow()) }
            settle()
            assertThat(previewShows(rect, "on-top-3-sent-backward", onTop = false)).isTrue()
            val backExport = exportShows(atMs, rect, "on-top-export-sent-backward", onTop = false)

            // Bring forward: on top again, the order it had when it was added.
            bar(EditAction.BRING_FORWARD)
            compose.waitUntil(TIMEOUT_MS) { open().stacking == order }
            settle()
            assertThat(previewShows(rect, "on-top-4-brought-forward", onTop = true)).isTrue()
            val forwardExport = exportShows(atMs, rect, "on-top-export-brought-forward", onTop = true)
            RenderHarness.report("ONTOP exports added=$onTopExport sentBackward=$backExport broughtForward=$forwardExport")
        }
    }

    // ---- what is drawn ------------------------------------------------------------------------------

    private fun rectOf(
        id: ClipId,
        atMs: Long,
    ): NormRect {
        check(open().requireClip(id) is MediaClip)
        return PipTouch.targetsAt(open(), preset, atMs).single { it.clipId == id }.rect
    }

    private fun inside(
        a: NormRect,
        b: NormRect,
    ): Boolean = a.x >= b.x && a.y >= b.y && a.x + a.w <= b.x + b.w && a.y + a.h <= b.y + b.h

    /** Whether the screen shows the quadrants at [rect] ([onTop]) or blue all over it, read until the preview has drawn. */
    private fun previewShows(
        rect: NormRect,
        name: String,
        onTop: Boolean,
    ): Boolean {
        val bounds = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().boundsInWindow }
        val end = System.currentTimeMillis() + TIMEOUT_MS
        var screen = shot(name)
        while (true) {
            val samples =
                QUARTERS.map { q ->
                    val x = bounds.left + (rect.x + rect.w * q.qx).toFloat() * bounds.width
                    val y = bounds.top + (rect.y + rect.h * q.qy).toFloat() * bounds.height
                    q to onScreen(screen, x, y)
                }
            val ok = samples.all { (q, got) -> RenderHarness.close(got, if (onTop) q.want else BLUE, COLOUR_TOLERANCE) }
            if (ok || System.currentTimeMillis() > end) {
                RenderHarness.report("ONTOP preview $name onTop=$onTop " + samples.joinToString { (q, got) -> "${q.name}=${got.toList()}" })
                return ok
            }
            Thread.sleep(500)
            screen = shot(name)
        }
    }

    /** Saves the video as it stands and reads its frame at [atMs] at [rect]: the same as the preview. */
    private fun exportShows(
        atMs: Long,
        rect: NormRect,
        name: String,
        onTop: Boolean,
    ): String {
        // The export reads the saved project: wait until the editor has saved the order the preview shows.
        val shown = open().stacking
        compose.waitUntil(TIMEOUT_MS) { runBlocking { h.app.projectRepository.read(project.id) }?.stacking == shown }
        val outcome = runBlocking { h.pipeline().run(project.id, ExportQuality.SMALL, name) {} }
        val done = (outcome as ExportOutcome.Done).done
        h.exported(done.uri)
        val kept = h.keep(done.uri, "$name.mp4")
        val at = atMs * 1000
        val frame = RenderHarness.frameAt(kept, at)
        RenderHarness.savePng(frame, "$name-t${at / 1000}ms")
        for (q in QUARTERS) {
            val got = RenderHarness.rgb(frame, rect.x + rect.w * q.qx, rect.y + rect.h * q.qy)
            RenderHarness.report("ONTOP export $name onTop=$onTop ${q.name} quarter=${got.toList()}")
            val want = if (onTop) q.want else BLUE
            assertWithMessage("$name, ${q.name} quarter").that(RenderHarness.close(got, want, COLOUR_TOLERANCE)).isTrue()
        }
        return "${kept.name} ${done.width}x${done.height} at ${at}us"
    }

    // ---- driving the app ----------------------------------------------------------------------------

    /** The picker answers with [uri], as the system Photo Picker does. */
    private fun pickerAnswers(uri: Uri) {
        val data =
            Intent().apply {
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        intending(not(isInternal())).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, data))
    }

    /** Taps [tag] as TalkBack does (its own click action), so nothing drawn over it is hit. */
    private fun tap(tag: String) {
        compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { exists(tag) } }
        read { node(tag).performSemanticsAction(SemanticsActions.OnClick) }
        runCatching { compose.waitForIdle() }
    }

    /** Scrolls the bar to [action] and taps it. */
    private fun bar(action: EditAction) {
        val t = barActionTag(action)
        compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { exists(BAR_TAG) } }
        val scroller = hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG))
        read {
            if (compose.onAllNodes(scroller, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
                runCatching { compose.onNode(scroller, useUnmergedTree = true).performScrollToNode(hasTestTag(t)) }
            }
        }
        tap(t)
    }

    /** The playhead at [share] of the video, as the playback slider's own action puts it (TalkBack's). */
    private fun seekTo(share: Float) {
        val label = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.editor_seek)
        val slider = hasContentDescription(label)
        compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { compose.onAllNodes(slider).fetchSemanticsNodes().isNotEmpty() } }
        read { compose.onNode(slider).performSemanticsAction(SemanticsActions.SetProgress) { it(share) } }
        runCatching { compose.waitForIdle() }
    }

    /** Nothing selected and no panel: a tap in the timeline's empty bottom-right corner. */
    private fun deselect() {
        read { node(TIMELINE_TAG).performTouchInput { click(Offset(width - 6f, height - 6f)) } }
        runCatching { compose.waitForIdle() }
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

    private data class Quarter(
        val name: String,
        val qx: Double,
        val qy: Double,
        val want: IntArray,
    )

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val LAUNCH_TIMEOUT_MS = 60_000L
        const val SETTLE_MS = 1_500L

        /** After the preset's 2 s intro, inside the first video, for 3 s. */
        const val PIP_START_MS = 2_500L
        const val PIP_MS = 3_000L

        /** Where the playhead is put first: inside the blue photo's time, so the new photo starts there. */
        const val SEEK_MS = 3_000L

        /** Both photos are read this long after the new one starts, inside the blue photo's time. */
        const val SAMPLE_AFTER_MS = 500L

        /** The blue photo's size: large enough that the new, default-sized photo at the same corner lies inside it. */
        const val BIG_SCALE = 0.6

        /** The preview is drawn on screen and the export encoded: colours land within this of the photo's. */
        const val COLOUR_TOLERANCE = 48

        /** photo_blue.png's colour. */
        val BLUE = intArrayOf(32, 64, 224)

        val QUARTERS =
            listOf(
                Quarter("red", 0.25, 0.25, intArrayOf(255, 0, 0)),
                Quarter("green", 0.75, 0.25, intArrayOf(0, 255, 0)),
                Quarter("blue", 0.25, 0.75, intArrayOf(0, 0, 255)),
                Quarter("white", 0.75, 0.75, intArrayOf(255, 255, 255)),
            )
    }
}
