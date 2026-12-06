package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.LayoutDirection
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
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
 * page turn). A tap on it (28 dp across, kupraki's call) brings the playhead
 * into view without moving it; a tap beside it and a drag from it are the
 * ruler's, as before.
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
        // Just right of the row icons (48 dp), on the ruler, 28 dp wide and as tall as the ruler (28 dp).
        assertThat(left.left - ruler().left).isWithin(1f).of(48f)
        assertThat(left.width).isWithin(1f).of(28f)
        assertThat(left.height).isWithin(1f).of(28f)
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

    /** A tap on the ruler [dxDp] from the middle of the arrow's box (negative: towards the view's middle). */
    private fun tapRulerBesideHint(dxDp: Float = 0f) {
        val (_, box) = hint()
        val d = compose.density.density
        compose.onNodeWithTag(TIMELINE_RULER_TAG).performTouchInput {
            click(Offset((box.center.x + dxDp - ruler().left) * d, height / 2f))
        }
        compose.waitForIdle()
    }

    private fun seeks(h: EditorHarness) = h.calls.filter { it.startsWith("seek:") }

    @Test
    fun `a tap on the arrow brings the playhead into view and leaves it where it is, on either side`() {
        val h = show(playheadMs = 30_000)
        assertThat(hint().first).isEqualTo(PlayheadSide.AFTER)
        h.calls.clear()
        tapRulerBesideHint()
        assertThat(seeks(h)).isEmpty()
        assertThat(h.playheadUs).isEqualTo(30_000_000)
        assertThat(h.state!!.zoom!!.xOf(30_000.0)).isIn(Range.closed(0.0, 340.0))
        assertThat(hints()).isEmpty()
        // Back to a view from 6 s, the playhead at 0:00 off to the left: the arrow there does the same.
        compose.runOnIdle { h.state!!.zoom = h.state!!.zoom!!.copy(scrollMs = 6000.0) }
        moveTo(h, 0)
        assertThat(hint().first).isEqualTo(PlayheadSide.BEFORE)
        tapRulerBesideHint()
        assertThat(seeks(h)).isEmpty()
        assertThat(h.playheadUs).isEqualTo(0)
        assertThat(h.state!!.zoom!!.scrollMs).isEqualTo(0.0)
        assertThat(hints()).isEmpty()
    }

    @Test
    fun `a tap on the ruler just past the arrow's 28 dp moves the playhead there, as before`() {
        val h = show(playheadMs = 30_000)
        h.calls.clear()
        // 14 dp from the box's middle is its edge; 18 dp is 4 dp past it, on the ruler.
        tapRulerBesideHint(dxDp = -18f)
        val seek = seeks(h).single().removePrefix("seek:").toLong()
        // Near the right edge of the view (about 6 s + 300 dp at 50 ms a dp), so the playhead is in view there.
        assertThat(seek).isIn(Range.closed(20_000L, 23_000L))
        assertThat(hints()).isEmpty()
    }

    @Test
    fun `a tap on the arrow that shakes a little is still a tap, and a drag from it scrolls the view, never the playhead`() {
        val h = show(playheadMs = 30_000)
        val (_, box) = hint()
        val d = compose.density.density

        fun from(dxDp: Float) =
            compose.onNodeWithTag(TIMELINE_RULER_TAG).performTouchInput {
                val y = height / 2f
                val x = (box.center.x - ruler().left) * d
                swipe(Offset(x, y), Offset(x + dxDp * d, y), 200)
            }
        h.calls.clear()
        // 12 dp of shake: more than the 8 dp a move needs elsewhere, under the arrow's 16 dp.
        from(-12f)
        compose.waitForIdle()
        assertThat(seeks(h)).isEmpty()
        assertThat(hints()).isEmpty()
        assertThat(h.state!!.zoom!!.xOf(30_000.0)).isIn(Range.closed(0.0, 340.0))
        // Off to the left again, a long drag from that arrow: the view moves, the playhead stays at 30 s.
        compose.runOnIdle { h.state!!.zoom = h.state!!.zoom!!.copy(scrollMs = 34_000.0) }
        compose.waitForIdle()
        val before = h.state!!.zoom!!.scrollMs
        val (side, left) = hint()
        assertThat(side).isEqualTo(PlayheadSide.BEFORE)
        compose.onNodeWithTag(TIMELINE_RULER_TAG).performTouchInput {
            val y = height / 2f
            val x = (left.center.x - ruler().left) * d
            swipe(Offset(x, y), Offset(x + 120 * d, y), 400)
        }
        compose.waitForIdle()
        assertThat(seeks(h)).isEmpty()
        assertThat(h.playheadUs).isEqualTo(30_000_000)
        assertThat(h.state!!.zoom!!.scrollMs).isLessThan(before)
    }

    @Test
    fun `a shake that ends just outside the arrow's box is still a tap on the arrow`() {
        val h = show(playheadMs = 30_000)
        val (_, box) = hint()
        val d = compose.density.density
        h.calls.clear()
        // From 6 dp inside the right-hand box's left edge to 6 dp outside it: 12 dp, under twice the slop.
        compose.onNodeWithTag(TIMELINE_RULER_TAG).performTouchInput {
            val y = height / 2f
            swipe(Offset((box.left + 6 - ruler().left) * d, y), Offset((box.left - 6 - ruler().left) * d, y), 150)
        }
        compose.waitForIdle()
        assertThat(seeks(h)).isEmpty()
        assertThat(hints()).isEmpty()
        assertThat(h.playheadUs).isEqualTo(30_000_000)
    }

    @Test
    fun `quick repeated taps on the arrow, as a novice gives when nothing seems to happen, never move the playhead`() {
        val h = show(playheadMs = 30_000)
        val (_, box) = hint()
        val d = compose.density.density
        h.calls.clear()
        compose.mainClock.autoAdvance = false

        fun tapThere() =
            compose.onNodeWithTag(TIMELINE_RULER_TAG).performTouchInput {
                click(Offset((box.center.x - ruler().left) * d, height / 2f))
            }
        // Four taps 200 ms apart: the playhead is in view and the arrow gone after the first, but each tap keeps the
        // box the arrow's for the double-tap time from itself, so none is a tap on the ruler.
        tapThere()
        repeat(3) {
            compose.mainClock.advanceTimeBy(200)
            tapThere()
        }
        compose.mainClock.advanceTimeBy(500)
        assertThat(seeks(h)).isEmpty()
        assertThat(h.playheadUs).isEqualTo(30_000_000)
        assertThat(h.state!!.zoom!!.xOf(30_000.0)).isIn(Range.closed(200.0, 300.0))
        assertThat(hints()).isEmpty()
        // Past the window, a tap there is a tap on the ruler again: the playhead moves to the time under the finger.
        tapThere()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val seek = seeks(h).single().removePrefix("seek:").toLong()
        assertThat(h.state!!.zoom!!.xOf(seek.toDouble())).isIn(Range.closed(320.0, 363.0))
    }

    @Test
    fun `a second tap while the arrow still shows does not start the slide again`() {
        val h = show(playheadMs = 30_000)
        val (_, box) = hint()
        val d = compose.density.density
        compose.mainClock.autoAdvance = false

        fun tapThere() =
            compose.onNodeWithTag(TIMELINE_RULER_TAG).performTouchInput {
                click(Offset((box.center.x - ruler().left) * d, height / 2f))
            }
        tapThere()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        val early = h.state!!.zoom!!.scrollMs
        assertThat(hints()).isNotEmpty()
        tapThere()
        // The view goes on from where it was, never back to where the slide began.
        var last = early
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            val now = h.state!!.zoom!!.scrollMs
            assertThat(now).isAtLeast(last)
            last = now
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertThat(h.state!!.zoom!!.xOf(30_000.0)).isIn(Range.closed(200.0, 300.0))
    }

    @Test
    fun `TalkBack's click on the arrow leaves no window, so a tap there at once is a tap on the ruler`() {
        val h = show(playheadMs = 30_000)
        val (_, box) = hint()
        val d = compose.density.density
        compose.onNodeWithTag(TIMELINE_PLAYHEAD_HINT_TAG, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertThat(hints()).isEmpty()
        h.calls.clear()
        compose.onNodeWithTag(TIMELINE_RULER_TAG).performTouchInput {
            click(Offset((box.center.x - ruler().left) * d, height / 2f))
        }
        compose.waitForIdle()
        assertThat(seeks(h)).hasSize(1)
    }

    @Test
    fun `while playing, TalkBack hears the arrow's name without a time that changes every second`() {
        val h = show(playheadMs = 12_000, playing = true)
        compose.onNodeWithTag(TIMELINE_MAIN_ROW_TAG, useUnmergedTree = true).performTouchInput {
            swipe(Offset(width * 0.9f, centerY), Offset(width * 0.1f, centerY))
        }
        compose.waitForIdle()
        moveTo(h, 13_000)
        compose.onNodeWithTag(TIMELINE_PLAYHEAD_HINT_TAG, useUnmergedTree = true).assertContentDescriptionEquals("Back to the line")
    }

    @Test
    fun `the view slides to the playhead, and a finger on the timeline stops it where it is`() {
        val h = show(playheadMs = 30_000)
        compose.mainClock.autoAdvance = false
        tapRulerBesideHint()
        // Part way: moved, not yet there.
        compose.mainClock.advanceTimeBy(100)
        val partWay = h.state!!.zoom!!.scrollMs
        assertThat(partWay).isGreaterThan(6000.0)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val there = h.state!!.zoom!!.scrollMs
        assertThat(partWay).isLessThan(there)
        // Arriving from the right, the side the arrow pointed to: the playhead three quarters of the way across.
        assertThat(h.state!!.zoom!!.xOf(30_000.0)).isIn(Range.closed(200.0, 300.0))
        // Again, from the start, with a finger put down part way: the slide stops there.
        compose.runOnIdle { h.state!!.zoom = h.state!!.zoom!!.copy(scrollMs = 6000.0) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        tapRulerBesideHint()
        compose.mainClock.advanceTimeBy(100)
        // Held for less than a long-press (500 ms), so it is a tap when lifted, and no item's menu opens.
        compose.onNodeWithTag(TIMELINE_MAIN_ROW_TAG, useUnmergedTree = true).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(50)
        val stopped = h.state!!.zoom!!.scrollMs
        compose.mainClock.advanceTimeBy(250)
        assertThat(h.state!!.zoom!!.scrollMs).isEqualTo(stopped)
        assertThat(stopped).isLessThan(there)
        compose.onNodeWithTag(TIMELINE_MAIN_ROW_TAG, useUnmergedTree = true).performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertThat(h.state!!.panel).isNull()
    }

    @Test
    fun `a zoom change made during the slide wins, so Fit all pressed part way stays fit all`() {
        val h = show(playheadMs = 30_000)
        compose.mainClock.autoAdvance = false
        tapRulerBesideHint()
        compose.mainClock.advanceTimeBy(100)
        assertThat(h.state!!.zoom!!.scrollMs).isGreaterThan(6000.0)
        compose.runOnIdle { h.fitAll() }
        compose.mainClock.advanceTimeBy(500)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertThat(h.state!!.zoom!!.fitAll).isTrue()
        assertThat(h.state!!.zoom!!.scrollMs).isEqualTo(0.0)
    }

    @Test
    fun `TalkBack offers the arrow as a button that shows the playhead, named in the app's language`() {
        val h = show(playheadMs = 30_000)
        val node = compose.onNodeWithTag(TIMELINE_PLAYHEAD_HINT_TAG, useUnmergedTree = true)
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        node.assertContentDescriptionEquals("Back to the line, now at 0:30")
        h.calls.clear()
        node.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertThat(seeks(h)).isEmpty()
        assertThat(h.state!!.zoom!!.xOf(30_000.0)).isIn(Range.closed(0.0, 340.0))
        assertThat(hints()).isEmpty()
    }

    @Test
    fun `while playing after a swipe, a tap on the arrow brings the playhead back and the view follows it again`() {
        val h = show(playheadMs = 12_000, playing = true)
        // Moved along the time by hand: the view stops following, and the playhead runs out of it.
        compose.onNodeWithTag(TIMELINE_MAIN_ROW_TAG, useUnmergedTree = true).performTouchInput {
            swipe(Offset(width * 0.9f, centerY), Offset(width * 0.1f, centerY))
        }
        compose.waitForIdle()
        moveTo(h, 13_000)
        assertThat(hint().first).isEqualTo(PlayheadSide.BEFORE)
        tapRulerBesideHint()
        assertThat(hints()).isEmpty()
        // Following again: the playhead running on past the right edge is brought along, with no arrow.
        moveTo(h, 34_000)
        assertThat(hints()).isEmpty()
        assertThat(h.state!!.zoom!!.xOf(34_000.0)).isIn(Range.closed(0.0, 340.0))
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
        assertThat(box.width).isWithin(1f).of(28f)
    }
}
