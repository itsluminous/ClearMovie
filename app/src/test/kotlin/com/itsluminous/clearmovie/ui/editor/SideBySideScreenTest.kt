package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.SplitSide
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addSideBySideRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.domain.model.moveClip
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import com.itsluminous.clearmovie.ui.editor.timeline.RowType
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Two photos or videos side by side in the editor (cm-split-screen): an item on a Two pictures row shares the picture
 * with the main row's; Two pictures in either one's bar opens how they share it, each choice shown at once; the line
 * between the two is dragged on the preview; a panel visit is one undo step, and Cancel takes it all back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class SideBySideScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val side = ClipId("side1")
    private val row = TrackId("side")

    private val base: Project =
        ProjectFactory
            .fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("e"))
            .addToMain(listOf(Fixtures.photo("p1"), Fixtures.video("v2", 4000), Fixtures.photo("p3"), Fixtures.photo("p4")))

    /** v2's slot: the side item plays from half a second into it, for 3 s. */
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
        h.state!!.selected = side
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

    /** A point on the line between the two, at [along] of the way along it, in pixels of the preview. */
    private fun onLine(
        h: EditorHarness,
        along: Float = 0.5f,
    ): Offset {
        val t = target(h)
        val split = t.split!!
        val size = previewSize()
        val at = split.lineAt(t.room)
        return if (split.side.across) {
            Offset((at * size.width).toFloat(), ((t.room.y + t.room.h * along) * size.height).toFloat())
        } else {
            Offset(((t.room.x + t.room.w * along) * size.width).toFloat(), (at * size.height).toFloat())
        }
    }

    private fun drag(
        from: Offset,
        by: Offset,
    ) {
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            down(from)
            for (i in 1..10) moveTo(from + by * (i / 10f))
            up()
        }
        compose.waitForIdle()
    }

    @Test
    fun `an item on a Two pictures row shares the picture on the right, half each, with Two pictures in Fill or fit's place`() {
        val h = show()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
        compose.onNodeWithTag(barActionTag(EditAction.SIDE_BY_SIDE)).assertExists()
        compose.onNodeWithTag(barActionTag(EditAction.POSITION)).assertDoesNotExist()
        compose.onNodeWithTag(barActionTag(EditAction.FIT)).assertDoesNotExist()
        compose.onNodeWithTag(SPLIT_LINE_TAG).assertExists()
        // Top and bottom, then Swap places: each at once. Cancel takes the whole visit back.
        tapBar(EditAction.SIDE_BY_SIDE)
        assertThat(h.state!!.panel).isEqualTo(OpenPanel(Panel.SIDE_BY_SIDE, side))
        panel(SIDE_ACROSS_TAG).assertIsSelected()
        panel(SIDE_STACKED_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.BOTTOM, 0.5))
        panel(SIDE_SWAP_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.TOP, 0.5))
        // The slider's value is the top part's share (this item's, after the swap), so it moves as the line does.
        panel(SIDE_SHARE_TAG).performSemanticsAction(SemanticsActions.SetProgress) { it(30f) }
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.TOP, 0.3))
        panel(SIDE_SWAP_TAG).performClick()
        panel(SIDE_SHARE_TAG).performSemanticsAction(SemanticsActions.SetProgress) { it(25f) }
        compose.waitForIdle()
        // Now at the bottom: the top part, the main row's, is 25%, so this one has 75%.
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.BOTTOM, 0.75))
        panel(PANEL_CANCEL_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
        assertThat(h.canUndo).isFalse()
        // Kept with Done: one undo step.
        tapBar(EditAction.SIDE_BY_SIDE)
        panel(SIDE_STACKED_TAG).performClick()
        panel(PANEL_DONE_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.split().side).isEqualTo(SplitSide.BOTTOM)
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
    }

    @Test
    fun `the main row's item that shares the picture has Two pictures too, which changes the Side by side item`() {
        val h = show()
        h.state!!.selected = ClipId("v2")
        compose.waitForIdle()
        // Its line shows while it is selected, too, and a drag of it keeps the main item selected, with its bar.
        compose.onNodeWithTag(SPLIT_LINE_TAG).assertExists()
        val room = target(h).room
        drag(onLine(h), Offset(-(room.w * previewSize().width).toFloat() * 0.1f, 0f))
        assertThat(h.split().share).isWithin(0.02).of(0.6)
        assertThat(h.state!!.selected).isEqualTo(ClipId("v2"))
        h.actions.undo()
        compose.waitForIdle()
        tapBar(EditAction.SIDE_BY_SIDE)
        assertThat(h.state!!.panel).isEqualTo(OpenPanel(Panel.SIDE_BY_SIDE, side))
        panel(SIDE_STACKED_TAG).performClick()
        panel(PANEL_DONE_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.split().side).isEqualTo(SplitSide.BOTTOM)
        // A main-row item it does not play over has none.
        h.state!!.selected = ClipId("p4")
        compose.waitForIdle()
        compose.onNodeWithTag(barActionTag(EditAction.SIDE_BY_SIDE)).assertDoesNotExist()
    }

    @Test
    fun `the line dragged on the preview gives one side more room, within 20 to 80 percent, as one step with the panel's visit`() {
        val h = show()
        tapBar(EditAction.SIDE_BY_SIDE)
        val room = target(h).room
        val width = previewSize().width
        // Half the room's width to the left: the right part gets 80% (its most), not 100%.
        drag(onLine(h), Offset(-(room.w * width).toFloat() * 0.5f, 0f))
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.RIGHT, SideBySide.MAX_SHARE))
        // And back a little: 70%, which the panel's slider reads too.
        drag(onLine(h, along = 0.2f), Offset((room.w * width).toFloat() * 0.1f, 0f))
        assertThat(h.split().share).isWithin(0.011).of(0.7)
        assertThat(h.state!!.panel?.panel).isEqualTo(Panel.SIDE_BY_SIDE)
        compose.onNodeWithTag(SIDE_SHARE_TAG).assertExists()
        panel(PANEL_DONE_TAG).performClick()
        compose.waitForIdle()
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
    }

    @Test
    fun `with no panel open, a drag of the line is its own undo step, and a drag or pinch on a part moves nothing`() {
        val h = show()
        val start = h.split()
        val t = target(h)
        val size = previewSize()
        val inside = Offset(((t.rect.x + t.rect.w / 2) * size.width).toFloat(), ((t.rect.y + t.rect.h / 2) * size.height).toFloat())
        h.state!!.selected = null
        // While it plays the line is not drawn, and a drag where it is moves nothing.
        h.playing = true
        compose.waitForIdle()
        compose.onNodeWithTag(SPLIT_LINE_TAG).assertDoesNotExist()
        drag(onLine(h), Offset(-200f, 0f))
        assertThat(h.split()).isEqualTo(start)
        h.playing = false
        compose.waitForIdle()
        // Paused, the line shows with nothing selected.
        compose.onNodeWithTag(SPLIT_LINE_TAG).assertExists()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { click(inside) }
        compose.waitForIdle()
        assertThat(h.state!!.selected).isEqualTo(side)
        drag(inside, Offset(200f, 100f))
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            pinch(
                inside - Offset(20f, 0f),
                inside - Offset(90f, 0f),
                inside + Offset(20f, 0f),
                inside + Offset(90f, 0f),
                durationMillis = 400,
            )
        }
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(start)
        assertThat(h.canUndo).isFalse()
        // The line, 20 px off it (inside its 48 dp target): to the left gives the right part more.
        drag(onLine(h) + Offset(20f, 0f), Offset(-(t.room.w * size.width).toFloat() * 0.1f, 0f))
        assertThat(h.split().share).isWithin(0.02).of(0.6)
        assertThat(h.pauses).isAtLeast(1)
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(start)
    }

    @Test
    fun `a pinch across the line whose first finger is on the main video zooms the main video, never the item beside it`() {
        // cm-place-others: the middle of the fingers lands in the item's part, which a pinch never resizes.
        val h = show()
        h.state!!.selected = ClipId("v2")
        compose.waitForIdle()
        val start = h.split()
        val t = target(h)
        val size = previewSize()
        val line = onLine(h)
        // The line is upright here (side by side): the first finger well left of it, on the main video's part; the
        // second further right, so their middle is in the item's part, past the line's 48 dp.
        val reach = with(compose.density) { 48.dp.toPx() }
        val first = line - Offset(reach * 1.2f, 0f)
        val second = line + Offset(reach * 3.2f, 0f)
        assertThat(t.split!!.side.across).isTrue()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            pinch(first, first - Offset(80f, 0f), second, second + Offset(80f, 0f), durationMillis = 400)
        }
        compose.waitForIdle()
        assertThat(h.split()).isEqualTo(start)
        assertThat((h.project.clip(ClipId("v2")) as MediaClip).view?.zoom ?: 1.0).isGreaterThan(1.1)
        assertThat(second.x - first.x).isLessThan((t.room.w * size.width).toFloat())
    }

    @Test
    fun `Add row offers a Two pictures row, and an item moved onto a small picture row is small again`() {
        val h = show()
        h.state!!.selected = null
        compose.waitForIdle()
        tapBar(EditAction.ADD_ROW)
        panel(addRowTag(RowType.SIDE)).performClick()
        compose.waitForIdle()
        assertThat(h.project.tracks.count { it.sharesPicture }).isEqualTo(2)
        // Moved to a small picture row it keeps its corner and size and loses its side; back, it shares again.
        val small = h.project.addRow(TrackType.VISUAL, id = TrackId("pip")).moveClip(side, v2.startMs + 500, TrackId("pip"))
        assertThat((small.requireClip(side) as MediaClip).pip).isEqualTo(PipPlacement.DEFAULT)
        val back = small.addSideBySideRow(TrackId("side2")).moveClip(side, v2.startMs + 500, TrackId("side2"))
        assertThat((back.requireClip(side) as MediaClip).pip?.sideBySide).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
    }

    private fun tapBar(action: EditAction) {
        val scroller = compose.onAllNodes(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG)))
        if (scroller.fetchSemanticsNodes().isNotEmpty()) scroller.onFirst().performScrollToNode(hasTestTag(barActionTag(action)))
        compose.onNodeWithTag(barActionTag(action)).performClick()
        compose.waitForIdle()
    }

    private fun panel(tag: String): SemanticsNodeInteraction {
        val node = compose.onNodeWithTag(tag)
        val inScroll = compose.onAllNodes(hasTestTag(tag) and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()
        return if (inScroll) node.performScrollTo() else node
    }
}
