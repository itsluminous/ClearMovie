package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.toSize
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.SplitSide
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.addSideBySideRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.domain.model.setPip
import com.itsluminous.clearmovie.testing.ScreenSize
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Two pictures swapped on the preview by holding one part and sliding it to the other side
 * (cm-two-pictures-drag-swap): past the middle they swap, back past it they swap back, the whole hold is one undo
 * step (none when they end as they began), and a drag that moves at once, or one on the line, works as before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class PartSwapScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val side = ClipId("side1")
    private val row = TrackId("side")

    private val base: Project =
        ProjectFactory
            .fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("e"))
            .addToMain(listOf(Fixtures.photo("p1"), Fixtures.video("v2", 4000), Fixtures.photo("p3")))

    private val v2 = base.mainLayout().single { it.clip.id == ClipId("v2") }

    private val project: Project =
        base
            .addSideBySideRow(row)
            .addToTrack(row, Fixtures.video("side1", 3000, pip = PipPlacement.DEFAULT), v2.startMs + 500, SequentialIds("k"))

    private val playMs = v2.startMs + 1_500

    private fun show(start: Project = project): EditorHarness {
        val h = EditorHarness(start, Fixtures.preset)
        compose.setContent { h.At(ScreenSize.COMPACT) }
        compose.waitForIdle()
        h.playheadUs = playMs * 1000
        compose.waitForIdle()
        return h
    }

    private fun EditorHarness.split(): SideBySide = (project.clip(side) as MediaClip).pip!!.sideBySide!!

    private fun target(h: EditorHarness) = PipTouch.targetsAt(h.project, Fixtures.preset, playMs).single { it.clipId == side }

    private fun previewSize() =
        compose
            .onNodeWithTag(PIP_TOUCH_TAG)
            .fetchSemanticsNode()
            .size
            .toSize()

    private fun px(
        x: Double,
        y: Double,
    ): Offset = previewSize().let { Offset((x * it.width).toFloat(), (y * it.height).toFloat()) }

    private fun middle(r: NormRect) = px(r.x + r.w / 2, r.y + r.h / 2)

    /** The phone's touch-and-hold time, waited out on the test's clock, which the gesture's own wait runs on. */
    private fun waitOutHold() {
        var holdMs = 0L
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            holdMs = viewConfiguration.longPressTimeoutMillis + 100
            advanceEventTime(holdMs)
        }
        compose.mainClock.advanceTimeBy(holdMs)
        compose.waitForIdle()
    }

    /** Held still at [from] for longer than the hold time, then moved to [to]. */
    private fun holdAndSlide(
        from: Offset,
        to: Offset,
        lift: Boolean = true,
    ) {
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            down(from)
        }
        waitOutHold()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            for (i in 1..8) moveTo(from + (to - from) * (i / 8f))
        }
        compose.waitForIdle()
        if (lift) {
            compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { up() }
            compose.waitForIdle()
        }
    }

    @Test
    fun `side by side, the left part held and slid right swaps past the middle, as one undo step`() {
        val h = show()
        val t = target(h)
        val start = h.split()
        assertThat(start).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
        val left = middle(start.otherRect(t.room))
        val right = middle(start.ownRect(t.room))
        holdAndSlide(left, right, lift = false)
        // Swapped while still held: the item is on the left now, and the held part is drawn lifted.
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.LEFT, 0.5))
        compose.onNodeWithTag(LIFTED_PART_TAG).assertExists()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithTag(LIFTED_PART_TAG).assertDoesNotExist()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.LEFT, 0.5))
        // The main row's video was held, so it is the one selected.
        assertThat(h.state!!.selected).isEqualTo(ClipId("v2"))
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(start)
        assertThat(h.canUndo).isFalse()
    }

    @Test
    fun `slid across and back before the finger lifts, the two are as they began, with no undo step`() {
        val h = show()
        val t = target(h)
        val start = h.split()
        val right = middle(start.ownRect(t.room))
        val left = middle(start.otherRect(t.room))
        holdAndSlide(right, left, lift = false)
        assertThat(h.split().side).isEqualTo(SplitSide.LEFT)
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            for (i in 1..8) moveTo(left + (right - left) * (i / 8f))
            up()
        }
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(start)
        assertThat(h.canUndo).isFalse()
    }

    @Test
    fun `top and bottom, the top part held and slid down swaps, and slid back up swaps back`() {
        val stacked = project.setPip(side, PipPlacement.DEFAULT.copy(sideBySide = SideBySide(SplitSide.BOTTOM, 0.5)))
        val h = show(stacked)
        val t = target(h)
        val split = h.split()
        val top = middle(split.otherRect(t.room))
        val bottom = middle(split.ownRect(t.room))
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            down(top)
        }
        waitOutHold()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { for (i in 1..8) moveTo(top + (bottom - top) * (i / 8f)) }
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.TOP, 0.5))
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { for (i in 1..8) moveTo(bottom + (top - bottom) * (i / 8f)) }
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.BOTTOM, 0.5))
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { for (i in 1..8) moveTo(top + (bottom - top) * (i / 8f)) }
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { up() }
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.TOP, 0.5))
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.BOTTOM, 0.5))
    }

    @Test
    fun `a drag that moves at once still moves nothing on the parts, and one on the line still moves the line`() {
        val h = show()
        val t = target(h)
        val start = h.split()
        val left = middle(start.otherRect(t.room))
        val right = middle(start.ownRect(t.room))
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            down(left)
            for (i in 1..10) moveTo(left + (right - left) * (i / 10f))
            up()
        }
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(start)
        assertThat(h.canUndo).isFalse()
        // Held still on the line, then moved: the line is dragged, as before, and nothing swaps.
        val line = px(start.lineAt(t.room), t.room.y + t.room.h / 2)
        holdAndSlide(line, line + Offset(-(t.room.w * previewSize().width).toFloat() * 0.1f, 0f))
        assertThat(h.split().side).isEqualTo(SplitSide.RIGHT)
        assertThat(h.split().share).isWithin(0.02).of(0.6)
    }

    @Test
    fun `a hold while the video plays pauses it, and inside a Two pictures panel visit Cancel takes the swap back`() {
        val h = show()
        val t = target(h)
        val start = h.split()
        h.state!!.selected = side
        h.state!!.panel = OpenPanel(Panel.SIDE_BY_SIDE, side)
        h.playing = true
        compose.waitForIdle()
        holdAndSlide(middle(start.ownRect(t.room)), middle(start.otherRect(t.room)))
        assertThat(h.pauses).isAtLeast(1)
        assertThat(h.split().side).isEqualTo(SplitSide.LEFT)
        // The item stays selected, with its panel open.
        assertThat(h.state!!.panel).isEqualTo(OpenPanel(Panel.SIDE_BY_SIDE, side))
        compose.onNodeWithTag(PANEL_CANCEL_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(start)
        assertThat(h.canUndo).isFalse()
    }

    @Test
    fun `a second finger on a hold that has not moved yet makes it a pinch of the main video, as before`() {
        val h = show()
        h.state!!.selected = ClipId("v2")
        compose.waitForIdle()
        val t = target(h)
        val start = h.split()
        val left = middle(start.otherRect(t.room))
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { down(0, left) }
        waitOutHold()
        compose.onNodeWithTag(LIFTED_PART_TAG).assertExists()
        val other = left + Offset(0f, 120f)
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            down(1, other)
            for (i in 1..10) {
                updatePointerTo(0, left - Offset(0f, 8f * i))
                updatePointerTo(1, other + Offset(0f, 8f * i))
                move()
            }
            up(0)
            up(1)
        }
        compose.waitForIdle()
        compose.onNodeWithTag(LIFTED_PART_TAG).assertDoesNotExist()
        assertThat(h.split()).isEqualTo(start)
        assertThat((h.project.clip(ClipId("v2")) as MediaClip).view?.zoom ?: 1.0).isGreaterThan(1.1)
    }

    @Test
    fun `a hold lifted where it was held is a tap, which selects what is on top, and swaps and saves nothing`() {
        val h = show()
        h.state!!.selected = ClipId("v2")
        compose.waitForIdle()
        val t = target(h)
        val start = h.split()
        val right = middle(start.ownRect(t.room))
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { down(right) }
        waitOutHold()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithTag(LIFTED_PART_TAG).assertDoesNotExist()
        assertThat(h.split()).isEqualTo(start)
        assertThat(h.state!!.selected).isEqualTo(side)
        assertThat(h.canUndo).isFalse()
    }

    @Test
    fun `with another item's panel open, a hold does not swap, so that panel's Cancel still takes back its visit`() {
        val h = show()
        h.state!!.selected = ClipId("v2")
        h.state!!.panel = OpenPanel(Panel.PLACE, ClipId("v2"))
        compose.waitForIdle()
        val t = target(h)
        val start = h.split()
        holdAndSlide(middle(start.otherRect(t.room)), middle(start.ownRect(t.room)))
        compose.onNodeWithTag(LIFTED_PART_TAG).assertDoesNotExist()
        assertThat(h.split()).isEqualTo(start)
    }

    @Test
    fun `with the item on 70 percent on the left, the main part held swaps once the finger is past the line, and back`() {
        val unequal = project.setPip(side, PipPlacement.DEFAULT.copy(sideBySide = SideBySide(SplitSide.LEFT, 0.7)))
        val h = show(unequal)
        val t = target(h)
        val start = h.split()
        val line = start.lineAt(t.room)
        val y = t.room.y + t.room.h / 2
        val right = px(t.room.x + t.room.w * 0.85, y)
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { down(right) }
        waitOutHold()
        // Left of the line by a little less than the band: not yet.
        val before = px(line - t.room.w * PartSwap.BAND * 0.5, y)
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { for (i in 1..8) moveTo(right + (before - right) * (i / 8f)) }
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(start)
        val past = px(line - t.room.w * PartSwap.BAND * 2, y)
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { for (i in 1..4) moveTo(before + (past - before) * (i / 4f)) }
        compose.waitForIdle()
        // Each keeps its size: the item now takes the right 70%.
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.RIGHT, 0.7))
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            for (i in 1..8) moveTo(past + (right - past) * (i / 8f))
            up()
        }
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(start)
        assertThat(h.canUndo).isFalse()
    }
}
