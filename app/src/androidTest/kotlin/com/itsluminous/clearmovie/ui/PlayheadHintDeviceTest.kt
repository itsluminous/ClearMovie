package com.itsluminous.clearmovie.ui

import android.app.UiAutomation
import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.android.ComposeNotIdleException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.MainActivity
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.export.ExportHarness
import com.itsluminous.clearmovie.ui.editor.timeline.PlayheadSide
import com.itsluminous.clearmovie.ui.editor.timeline.PlayheadSideKey
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_MAIN_ROW_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_PLAYHEAD_HINT_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_PLAYHEAD_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_RULER_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TimelineGeometry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * The arrow on the ruler in the real app while the playhead is scrolled out
 * of view (cm-playhead-offscreen-hint), on a phone held upright, on a video
 * about 40 s long that opens at the normal scale (about 10 s across): swiped
 * on, the playhead at 0:00 goes off to the left and the arrow shows at the
 * left edge of the ruler, beside the row icons; a tap on the arrow brings the
 * playhead into view without moving it, and the arrow goes; the playhead moved
 * near the end with the view at the start is off to the right, with the arrow
 * at the right edge, and a tap on that one brings it back the same way.
 *
 * With `-e screenshots <prefix>` it also saves the timeline in each of the
 * three states to the app's files (screens/<prefix>-playhead-*.png).
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PlayheadHintDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val h = ExportHarness()
    private val automation: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val prefix: String? get() = InstrumentationRegistry.getArguments().getString("screenshots")

    @Before
    fun setUp() {
        h.setUp()
        h.bindPreset()
        val items = h.typicalItems() + (1..8).map { h.photo() }
        runBlocking {
            val preset = requireNotNull(h.app.presetStore.effectivePreset(h.presetId))
            val p =
                ProjectFactory
                    .fromPreset(ProjectId(RandomIds.next()), preset, h.app.presetStore.presetMedia(h.presetId))
                    .addToMain(items)
            assertThat(p.tracks.any { it.type == TrackType.MAIN }).isTrue()
            assertThat(h.app.projectRepository.createDraft(p, inEditor = true)).isTrue()
        }
    }

    @After
    fun tearDown() {
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        h.cleanUp()
    }

    @Test
    fun theArrowShowsOnTheSideThePlayheadIsOnAndGoesWhenItShows() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            turn(scenario)
            compose.waitUntil(LAUNCH_TIMEOUT_MS) { notYetIfBusy { exists(TIMELINE_MAIN_ROW_TAG) } }
            // The playhead at 0:00 (the ruler's accessibility action), in view at the start: no arrow.
            read { node(TIMELINE_RULER_TAG).performSemanticsAction(SemanticsActions.SetProgress) { it(0f) } }
            expectHint(null)

            // Swiped to later parts: 0:00 is off to the left.
            swipeAlong(towardsLater = true)
            compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { playheadOff() == PlayheadSide.BEFORE } }
            expectHint(PlayheadSide.BEFORE)
            shot("left")

            // A tap on the arrow: the view goes back to the playhead, which stays at 0:00, and the arrow goes.
            tapHint()
            compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { playheadOff() == null } }
            expectHint(null)
            assertThat(read { playheadSeconds() }).isEqualTo(0)
            shot("in-view")

            // The playhead moved near the end (the ruler's accessibility action), the view left at the start: it is off
            // to the right, and its arrow there brings it back the same way.
            read { node(TIMELINE_RULER_TAG).performSemanticsAction(SemanticsActions.SetProgress) { it(0.9f) } }
            compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { playheadOff() == PlayheadSide.AFTER } }
            expectHint(PlayheadSide.AFTER)
            shot("right")
            val at = read { playheadSeconds() }
            tapHint()
            compose.waitUntil(TIMEOUT_MS) { notYetIfBusy { playheadOff() == null } }
            expectHint(null)
            assertThat(read { playheadSeconds() }).isEqualTo(at)
            // Brought in from the right, the side the arrow pointed to: about three quarters of the way across.
            read {
                val timeline = bounds(TIMELINE_TAG)
                val line = bounds(TIMELINE_PLAYHEAD_TAG).let { (it.left + it.right) / 2 }
                // Over the time span: after the row icons and the 6 dp beside them, before the 28 dp at the right end.
                val span = timeline.right - timeline.left - HEADER - START_ROOM - END_ROOM
                val share = (line - timeline.left - HEADER - START_ROOM) / span
                Log.i(ExportHarness.TAG, "playhead after the right-hand arrow: $share of the way across")
                assertWithMessage("where the playhead is brought").that(share).isWithin(0.05f).of(0.75f)
            }
            shot("right-shown")
        }
    }

    /** A real tap on the middle of the arrow, through the timeline's own touch handler. */
    private fun tapHint() {
        val timeline = read { bounds(TIMELINE_TAG) }
        val hint = read { bounds(TIMELINE_PLAYHEAD_HINT_TAG) }
        compose.onNodeWithTag(TIMELINE_TAG).performTouchInput {
            click(Offset(((hint.left + hint.right) / 2 - timeline.left).toPx(), ((hint.top + hint.bottom) / 2 - timeline.top).toPx()))
        }
        compose.waitForIdle()
    }

    /** The playhead's time, whole seconds, from what the ruler tells TalkBack ("Now at 0:17"). */
    private fun playheadSeconds(): Int {
        val state =
            node(TIMELINE_RULER_TAG)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription)
                .orEmpty()
        val (m, sec) = Regex("""(\d+):(\d\d)""").find(state)?.destructured ?: error("no time in the ruler's state \"$state\"")
        return m.toInt() * 60 + sec.toInt()
    }

    /**
     * Whether the playhead's line is out of the timeline's view, and on which side: its centre left of where the
     * time span's room begins (just right of the row icons) or right of the timeline's right edge.
     */
    private fun playheadOff(): PlayheadSide? {
        val line = bounds(TIMELINE_PLAYHEAD_TAG).let { (it.left + it.right) / 2 }
        val timeline = bounds(TIMELINE_TAG)
        return when {
            line < timeline.left + HEADER -> PlayheadSide.BEFORE
            line > timeline.right -> PlayheadSide.AFTER
            else -> null
        }
    }

    /** The arrow on the ruler: none, or one pointing to [side], at that edge of the ruler's time span. */
    private fun expectHint(side: PlayheadSide?) {
        compose.waitUntil(TIMEOUT_MS) {
            notYetIfBusy {
                val shown = compose.onAllNodes(hasTestTag(TIMELINE_PLAYHEAD_HINT_TAG), useUnmergedTree = true).fetchSemanticsNodes()
                if (side == null) shown.isEmpty() else shown.singleOrNull()?.config?.getOrNull(PlayheadSideKey) == side
            }
        }
        if (side == null) return
        read {
            val hint = bounds(TIMELINE_PLAYHEAD_HINT_TAG)
            val ruler = bounds(TIMELINE_RULER_TAG)
            Log.i(ExportHarness.TAG, "playhead hint $side: ${hint.left}-${hint.right} x ${hint.top}-${hint.bottom}, ruler $ruler")
            assertWithMessage("hint on the ruler").that(hint.top.value).isWithin(1f).of(ruler.top.value)
            assertWithMessage("hint on the ruler").that(hint.bottom.value).isWithin(1f).of(ruler.bottom.value)
            assertWithMessage("hint width").that((hint.right - hint.left).value).isWithin(1f).of(28f)
            if (side == PlayheadSide.BEFORE) {
                assertWithMessage("hint beside the row icons").that((hint.left - ruler.left).value).isWithin(1f).of(HEADER.value)
            } else {
                assertWithMessage("hint at the right edge").that(hint.right.value).isWithin(1f).of(ruler.right.value)
            }
        }
    }

    /** A slow swipe along the photos and videos row, clear of its own "+" at the right end, so it moves the view rather than flinging it. */
    private fun swipeAlong(towardsLater: Boolean) {
        read {
            node(TIMELINE_MAIN_ROW_TAG).performTouchInput {
                val y = centerY
                val (from, to) = if (towardsLater) width * 0.8f to width * 0.1f else width * 0.1f to width * 0.8f
                swipe(Offset(from, y), Offset(to, y), SWIPE_MS)
            }
        }
        compose.waitForIdle()
    }

    /** The whole screen, when asked for screenshots. */
    private fun shot(name: String) {
        val p = prefix ?: return
        Thread.sleep(SETTLE_MS)
        val bitmap = read { compose.onRoot().captureToImage().asAndroidBitmap() }
        val dir = File(checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)), "screens")
        dir.mkdirs()
        FileOutputStream(File(dir, "$p-playhead-$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun turn(scenario: ActivityScenario<MainActivity>) {
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        compose.waitUntil(LAUNCH_TIMEOUT_MS) {
            var turned = false
            runCatching {
                scenario.onActivity { turned = it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
            }
            turned
        }
    }

    private fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun bounds(tag: String): DpRect = node(tag).getUnclippedBoundsInRoot()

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
            } catch (e: AssertionError) {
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
        } catch (e: AssertionError) {
            false
        }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val LAUNCH_TIMEOUT_MS = 60_000L
        const val SWIPE_MS = 600L
        const val SETTLE_MS = 500L

        /** The row icons' width, left of the ruler's time span. */
        val HEADER: Dp = 48.dp

        /** The room before the time span (beside the row icons) and after it (under the rows' own "+"). */
        val START_ROOM: Dp = TimelineGeometry.START_ROOM_DP.dp
        val END_ROOM: Dp = TimelineGeometry.END_ROOM_DP.dp
    }
}
