package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.LayoutDirection
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.PlayheadSide
import com.itsluminous.clearmovie.ui.editor.timeline.PlayheadSideKey
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_MAIN_ROW_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_PLAYHEAD_HINT_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.TIMELINE_RULER_TAG
import com.itsluminous.clearmovie.ui.editor.timeline.ZoomState
import com.itsluminous.clearmovie.ui.editor.timeline.clipTag
import com.itsluminous.clearmovie.ui.theme.ClearMovieTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The arrow on the ruler while the playhead is scrolled out of view
 * (cm-playhead-offscreen-hint): at the left edge when the playhead is
 * earlier than the view, at the right when later, gone as soon as it shows.
 * Never while playing with the view following the playhead (no flicker at a
 * page turn), and drawn only, so a tap there moves the playhead as anywhere
 * on the ruler.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class PlayheadHintScreenTest {
    @get:Rule
    val compose = createComposeRule()

    /** Twelve photos of 3 s: 36 s, wider than a phone's view at 50 ms a dp. */
    private val project: Project = Fixtures.blankWith(*(1..12).map { Fixtures.photo("p$it") }.toTypedArray())

    /** A phone held upright, shown at 50 ms a dp from 6 s: about 6 s to 22 s in view. */
    private fun show(
        playheadMs: Long,
        playing: Boolean = false,
        rtl: Boolean = false,
    ): EditorHarness {
        val h = EditorHarness(project, null)
        h.playing = playing
        h.playheadUs = playheadMs * 1000
        if (rtl) {
            compose.setContent {
                DeviceConfigurationOverride(
                    DeviceConfigurationOverride.ForcedSize(ScreenSize.COMPACT.size) then
                        DeviceConfigurationOverride.LayoutDirection(LayoutDirection.Rtl),
                ) { ClearMovieTheme(dynamicColor = false) { h.Content() } }
            }
        } else {
            compose.setContent { h.At(ScreenSize.COMPACT, 1f) }
        }
        compose.waitForIdle()
        compose.runOnIdle { h.state!!.zoom = ZoomState(msPerDp = 50.0, scrollMs = 6000.0, fitAll = false) }
        compose.waitForIdle()
        return h
    }

    private fun hints() = compose.onAllNodesWithTag(TIMELINE_PLAYHEAD_HINT_TAG, useUnmergedTree = true).fetchSemanticsNodes()

    /** The one arrow showing, with which way it points and its bounds in dp. */
    private fun hint(): Pair<PlayheadSide, Rect> {
        val node = hints().single()
        val d = compose.density.density
        val b = node.boundsInRoot
        return node.config[PlayheadSideKey] to Rect(b.left / d, b.top / d, b.right / d, b.bottom / d)
    }

    private fun ruler(): Rect {
        val d = compose.density.density
        val b = compose.onNodeWithTag(TIMELINE_RULER_TAG).fetchSemanticsNode().boundsInRoot
        return Rect(b.left / d, b.top / d, b.right / d, b.bottom / d)
    }

    private fun moveTo(
        h: EditorHarness,
        ms: Long,
    ) {
        compose.runOnIdle { h.playheadUs = ms * 1000 }
        compose.waitForIdle()
    }

    @Test
    fun `an arrow at the left edge of the ruler while the playhead is earlier than the view, at the right while later`() {
        val h = show(playheadMs = 0)
        val (before, left) = hint()
        assertThat(before).isEqualTo(PlayheadSide.BEFORE)
        // Just right of the row icons (48 dp), on the ruler, 32 dp wide.
        assertThat(left.left - ruler().left).isWithin(1f).of(48f)
        assertThat(left.width).isWithin(1f).of(32f)
        assertThat(left.top).isWithin(1f).of(ruler().top)
        assertThat(left.bottom).isWithin(1f).of(ruler().bottom)
        moveTo(h, 30_000)
        val (after, right) = hint()
        assertThat(after).isEqualTo(PlayheadSide.AFTER)
        assertThat(right.right).isWithin(1f).of(ruler().right)
        // Back in view: no arrow.
        moveTo(h, 12_000)
        assertThat(hints()).isEmpty()
    }

    @Test
    fun `the arrow goes as soon as the view is scrolled back to the playhead, and comes when it is scrolled off`() {
        val h = show(playheadMs = 12_000)
        assertThat(hints()).isEmpty()
        // A swipe to the left brings later parts into view: the playhead goes off to the left.
        compose.onNodeWithTag(TIMELINE_MAIN_ROW_TAG, useUnmergedTree = true).performTouchInput {
            swipe(Offset(width * 0.9f, centerY), Offset(width * 0.1f, centerY))
        }
        compose.waitForIdle()
        assertThat(h.state!!.zoom!!.xOf(12_000.0)).isLessThan(-6.0)
        assertThat(hint().first).isEqualTo(PlayheadSide.BEFORE)
        // The view put back where the playhead shows: gone.
        compose.runOnIdle { h.state!!.zoom = h.state!!.zoom!!.copy(scrollMs = 6000.0) }
        compose.waitForIdle()
        assertThat(hints()).isEmpty()
    }

    @Test
    fun `a tap on the arrow moves the playhead there, as anywhere on the ruler`() {
        val h = show(playheadMs = 30_000)
        val (_, box) = hint()
        h.calls.clear()
        val d = compose.density.density
        compose.onNodeWithTag(TIMELINE_RULER_TAG).performTouchInput {
            click(Offset((box.center.x - ruler().left) * d, height / 2f))
        }
        compose.waitForIdle()
        val seek =
            h.calls
                .single { it.startsWith("seek:") }
                .removePrefix("seek:")
                .toLong()
        // The time under the finger, near the right edge of the view (about 23 s), so the playhead shows again.
        assertThat(seek).isIn(Range.closed(21_000L, 24_000L))
        assertThat(hints()).isEmpty()
    }

    @Test
    fun `while playing, the view follows the playhead with no arrow in any frame, and after a swipe the arrow shows`() {
        val h = show(playheadMs = 12_000, playing = true)
        compose.mainClock.autoAdvance = false
        // The playhead runs past the right edge: in the frame before the view turns its page, and after, no arrow.
        compose.runOnIdle { h.playheadUs = 30_000_000 }
        repeat(4) {
            compose.mainClock.advanceTimeByFrame()
            assertThat(hints()).isEmpty()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertThat(h.state!!.zoom!!.scrollMs).isGreaterThan(6000.0)
        assertThat(hints()).isEmpty()
        // Moved along the time by hand, the view stops following: the playhead running out of it has its arrow.
        compose.onNodeWithTag(clipTag(ClipId("p9")), useUnmergedTree = true).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        moveTo(h, 1_000)
        assertThat(hint().first).isEqualTo(PlayheadSide.BEFORE)
    }

    @Test
    fun `while playing with a finger resting on the rows the arrow shows, and goes once the finger lifts`() {
        val h = show(playheadMs = 12_000, playing = true)
        val rows = compose.onNodeWithTag(TIMELINE_MAIN_ROW_TAG, useUnmergedTree = true)
        // A finger down and held still: the view does not follow, so the playhead running past the edge has its arrow.
        rows.performTouchInput { down(center) }
        moveTo(h, 30_000)
        assertThat(hint().first).isEqualTo(PlayheadSide.AFTER)
        assertThat(h.state!!.zoom!!.scrollMs).isEqualTo(6000.0)
        // Lifted (a tap, which while playing also moves the playhead to the item tapped): the view follows again, the
        // playhead is in view, and the arrow goes, with no flash back.
        compose.mainClock.autoAdvance = false
        rows.performTouchInput { up() }
        val seen = mutableListOf<Boolean>()
        repeat(6) {
            compose.mainClock.advanceTimeByFrame()
            seen += hints().isNotEmpty()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertThat(seen.dropWhile { it }.none { it }).isTrue()
        assertThat(hints()).isEmpty()
        assertThat(h.state!!.zoom!!.xOf(h.playheadUs / 1000.0)).isIn(Range.closed(-6.0, 357.0))
    }

    @Test
    fun `at fit all the whole video shows, so there is never an arrow`() {
        val h = show(playheadMs = 0)
        assertThat(hints()).isNotEmpty()
        compose.runOnIdle { h.fitAll() }
        compose.waitForIdle()
        for (ms in listOf(0L, 18_000L, 36_000L)) {
            moveTo(h, ms)
            assertThat(hints()).isEmpty()
        }
    }

    @Test
    fun `in a right-to-left layout the arrow is at the start edge, as the playhead is`() {
        show(playheadMs = 0, rtl = true)
        val (before, box) = hint()
        assertThat(before).isEqualTo(PlayheadSide.BEFORE)
        // The row icons are at the right then, and the arrow just left of them.
        assertThat(ruler().right - box.right).isWithin(1f).of(48f)
    }
}
