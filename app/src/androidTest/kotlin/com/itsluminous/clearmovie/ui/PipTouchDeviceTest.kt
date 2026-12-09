package com.itsluminous.clearmovie.ui

import android.app.UiAutomation
import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
import com.itsluminous.clearmovie.domain.model.Corner
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.render.RenderHarness
import com.itsluminous.clearmovie.ui.editor.PIP_TOUCH_TAG
import com.itsluminous.clearmovie.ui.editor.PipTouch
import com.itsluminous.clearmovie.ui.editor.REDO_TAG
import com.itsluminous.clearmovie.ui.editor.UNDO_TAG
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
 * Picture in picture dragged and pinched on the preview in the real app (cm-pip-touch), on the preset's
 * frame: one finger moves the small photo, two fingers make it bigger, each gesture is one Undo, and the
 * saved video has the picture where the preview showed it. The photo is photo_quadrants.png (red, green,
 * blue and white quarters), so the preview's screen and the export's frame are read at the same quarter
 * of its box. Screens and the export are kept in render-tests/ for the record.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PipTouchDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private lateinit var project: Project
    private lateinit var preset: Preset
    private val pip = ClipId("pip-touch-photo")

    @Before
    fun setUp() {
        h.setUp()
        h.bindPreset()
        project =
            runBlocking {
                preset = requireNotNull(h.app.presetStore.effectivePreset(h.presetId))
                val p =
                    ProjectFactory
                        .fromPreset(ProjectId(RandomIds.next()), preset, h.app.presetStore.presetMedia(h.presetId))
                        .addToMain(listOf(h.video("fixtures/clip_light.mp4"), h.video("fixtures/clip_light.mp4")))
                        .addTimedClip(
                            h
                                .photo(PIP_MS)
                                .copy(id = pip, pip = PipPlacement(Corner.TOP_RIGHT, 0.3))
                                .withStartMs(PIP_START_MS),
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

    private fun placement(): PipPlacement? =
        (
            h.app.projectRepository.open.value
                ?.clip(pip) as? MediaClip
        )?.pip

    /** Where the item is drawn now, in canvas units, and the preview's size in pixels. */
    private fun box(): NormRect {
        val open = checkNotNull(h.app.projectRepository.open.value)
        return PipTouch.targetsAt(open, preset, PIP_START_MS + 1).single { it.clipId == pip }.rect
    }

    private fun previewPx(): Pair<Float, Float> {
        val size = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().size }
        return size.width.toFloat() to size.height.toFloat()
    }

    private fun centreOf(r: NormRect): Offset {
        val (w, hgt) = previewPx()
        return Offset(((r.x + r.w / 2) * w).toFloat(), ((r.y + r.h / 2) * hgt).toFloat())
    }

    @Test
    fun aDragMovesAndAPinchResizesThePictureInPictureAndTheExportPutsItWhereThePreviewShowedIt() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            upright(scenario)
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(clipTag(pip)) && exists(PIP_TOUCH_TAG) } }
            // A tap on the item on its row selects it and, paused, puts the playhead on it (cm-tap-seek).
            read { node(clipTag(pip)).performClick() }
            settle()
            val before = checkNotNull(placement())
            assertThat(before.inCorner).isTrue()
            Thread.sleep(SETTLE_MS * 2)
            shot("pip-touch-1-before")

            // One finger: from its corner towards the bottom left of the picture.
            val (w, hgt) = previewPx()
            val from = centreOf(box())
            read {
                node(PIP_TOUCH_TAG).performTouchInput {
                    down(from)
                    for (i in 1..STEPS) moveTo(from + Offset(-w * 0.45f, hgt * 0.3f) * (i / STEPS.toFloat()))
                    up()
                }
            }
            compose.waitUntil(TIMEOUT_MS) { placement() != before }
            settle()
            val dragged = checkNotNull(placement())
            Log.i(TAG, "PIPTOUCH dragged $before -> $dragged, box ${box()}")
            assertWithMessage("dragged off its corner").that(dragged.inCorner).isFalse()
            assertThat(dragged.scale).isEqualTo(before.scale)
            shot("pip-touch-2-dragged")

            // Two fingers apart: bigger.
            val c = centreOf(box())
            read {
                node(PIP_TOUCH_TAG).performTouchInput {
                    pinch(c - Offset(50f, 0f), c - Offset(85f, 0f), c + Offset(50f, 0f), c + Offset(85f, 0f), durationMillis = 600)
                }
            }
            compose.waitUntil(TIMEOUT_MS) { placement() != dragged }
            settle()
            val pinched = checkNotNull(placement())
            Log.i(TAG, "PIPTOUCH pinched $dragged -> $pinched, box ${box()}")
            assertWithMessage("bigger after the pinch").that(pinched.scale).isGreaterThan(dragged.scale)
            shot("pip-touch-3-pinched")

            // Each gesture is one step: Undo takes back the pinch only, Redo brings it back.
            read { node(UNDO_TAG).performClick() }
            compose.waitUntil(TIMEOUT_MS) { placement() == dragged }
            read { node(REDO_TAG).performClick() }
            compose.waitUntil(TIMEOUT_MS) { placement() == pinched }
            val rect = box()
            val (left, top) = read { node(PIP_TOUCH_TAG).fetchSemanticsNode().boundsInWindow.let { it.left to it.top } }

            fun shownAt(
                screen: Bitmap,
                q: Quarter,
            ): IntArray =
                rgbOnScreen(
                    screen,
                    left + ((rect.x + rect.w * q.qx) * w).toFloat(),
                    top + ((rect.y + rect.h * q.qy) * hgt).toFloat(),
                )
            // The screen is read until the preview has drawn the change (a software-GPU emulator can take a moment).
            var screen = shot("pip-touch-4-final")
            val drawnBy = System.currentTimeMillis() + TIMEOUT_MS
            while (QUARTERS.any { !RenderHarness.close(shownAt(screen, it), it.want, COLOUR_TOLERANCE) } &&
                System.currentTimeMillis() < drawnBy
            ) {
                Thread.sleep(500)
                screen = shot("pip-touch-4-final")
            }

            // The export, with the placement the editor saved.
            val outcome = runBlocking { h.pipeline().run(project.id, ExportQuality.GOOD, "pip-touch") {} }
            val done = (outcome as ExportOutcome.Done).done
            h.exported(done.uri)
            val kept = h.keep(done.uri, "pip-touch-export.mp4")
            val at = (PIP_START_MS + PIP_MS / 2) * 1000
            val frame = RenderHarness.frameAt(kept, at)
            RenderHarness.savePng(frame, "pip-touch-export-t${at / 1000}ms")
            RenderHarness.report(
                "PIPTOUCH final=$pinched rect=$rect export=${done.width}x${done.height} sampledAt=${at}us " +
                    "preview on screen at ($left, $top) size ${w}x$hgt px",
            )
            for ((name, qx, qy, want) in QUARTERS) {
                val nx = rect.x + rect.w * qx
                val ny = rect.y + rect.h * qy
                val exported = RenderHarness.rgb(frame, nx, ny)
                val shown = shownAt(screen, Quarter(name, qx, qy, want))
                RenderHarness.report("PIPTOUCH $name quarter at ($nx, $ny): export=${exported.toList()} preview=${shown.toList()}")
                assertWithMessage("export, $name quarter").that(RenderHarness.close(exported, want, COLOUR_TOLERANCE)).isTrue()
                assertWithMessage("preview, $name quarter").that(RenderHarness.close(shown, want, COLOUR_TOLERANCE)).isTrue()
            }
            // Where its corner had put it, the export now shows no part of the photo.
            val old = before.rectIn(PipTouch.targetsAt(project, preset, PIP_START_MS + 1).single().room, project.shape.aspect)
            val there = RenderHarness.rgb(frame, old.x + old.w * 0.75, old.y + old.h * 0.25)
            RenderHarness.report("PIPTOUCH old corner's place: ${there.toList()}")
            assertWithMessage(
                "the old corner no longer has it",
            ).that(QUARTERS.none { RenderHarness.close(there, it.want, COLOUR_TOLERANCE) }).isTrue()
        }
    }

    private data class Quarter(
        val name: String,
        val qx: Double,
        val qy: Double,
        val want: IntArray,
    )

    /** A screenshot of the whole screen, kept in render-tests/ as [name].png. */
    private fun shot(name: String): Bitmap {
        val bitmap = checkNotNull(automation.takeScreenshot())
        FileOutputStream(File(RenderHarness.outDir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    private fun rgbOnScreen(
        bitmap: Bitmap,
        x: Float,
        y: Float,
    ): IntArray = RenderHarness.rgb(bitmap, (x / bitmap.width).toDouble(), (y / bitmap.height).toDouble())

    /** Gives the preview time to draw what the model now says (a still is drawn by the preview itself). */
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
        const val TAG = "PipTouchDeviceTest"
        const val TIMEOUT_MS = 20_000L
        const val LAUNCH_TIMEOUT_MS = 60_000L
        const val SETTLE_MS = 1_500L
        const val STEPS = 20

        /** After the preset's 2 s intro, inside the first video, for 3 s. */
        const val PIP_START_MS = 2_500L
        const val PIP_MS = 3_000L

        /** The preview is drawn on screen and the export encoded: colours land within this of the photo's. */
        const val COLOUR_TOLERANCE = 48

        val QUARTERS =
            listOf(
                Quarter("red", 0.25, 0.25, intArrayOf(255, 0, 0)),
                Quarter("green", 0.75, 0.25, intArrayOf(0, 255, 0)),
                Quarter("blue", 0.25, 0.75, intArrayOf(0, 0, 255)),
                Quarter("white", 0.75, 0.75, intArrayOf(255, 255, 255)),
            )
    }
}
