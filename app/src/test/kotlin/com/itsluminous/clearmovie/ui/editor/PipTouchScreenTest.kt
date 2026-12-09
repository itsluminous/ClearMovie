package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotSelected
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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Corner
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.Spot
import com.itsluminous.clearmovie.domain.model.TextClip
import com.itsluminous.clearmovie.domain.model.addText
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.setPip
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Picture in picture dragged and pinched on the preview (cm-pip-touch): a
 * drag moves it, a pinch resizes it, each one undo step; a tap selects it; a
 * touch elsewhere changes nothing; the Position panel shows and keeps what
 * touch did, and its Cancel takes the whole visit back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class PipTouchScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val pip = ClipId("pip1")

    private val project: Project =
        ProjectFactory
            .fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("e"))
            .addToMain(listOf(Fixtures.photo("p1"), Fixtures.video("v2", 4000), Fixtures.photo("p3"), Fixtures.photo("p4")))
            .addTimedClip(
                Fixtures.photo("pip1", 3000, pip = PipPlacement(Corner.TOP_RIGHT, 0.3)).withStartMs(5_000),
                ids = SequentialIds("k"),
            )

    private fun show(size: ScreenSize = ScreenSize.COMPACT): EditorHarness {
        val h = EditorHarness(project, Fixtures.preset)
        compose.setContent { h.At(size) }
        compose.waitForIdle()
        h.playheadUs = 6_000_000
        compose.waitForIdle()
        return h
    }

    private fun EditorHarness.placement(): PipPlacement = (project.clip(pip) as MediaClip).pip!!

    /** The middle of the item's box, in pixels of the preview's node. */
    private fun EditorHarness.boxCentre(): Offset {
        val t = PipTouch.targetsAt(project, Fixtures.preset, playheadUs / 1000).single { it.clipId == pip }
        return centreOf(t.rect)
    }

    private fun centreOf(r: NormRect): Offset {
        val size =
            compose
                .onNodeWithTag(PIP_TOUCH_TAG)
                .fetchSemanticsNode()
                .size
                .toSize()
        return Offset(((r.x + r.w / 2) * size.width).toFloat(), ((r.y + r.h / 2) * size.height).toFloat())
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
    fun `a drag moves the picture in picture with the finger, as one undo step`() {
        val h = show()
        val before = h.placement()
        val width =
            compose
                .onNodeWithTag(PIP_TOUCH_TAG)
                .fetchSemanticsNode()
                .size.width
        drag(h.boxCentre(), Offset(-width * 0.3f, width * 0.1f))
        val after = h.placement()
        assertThat(after.inCorner).isFalse()
        assertThat(after.scale).isEqualTo(before.scale)
        val room = PipTouch.targetsAt(h.project, Fixtures.preset, 6_000).single().room
        val was = before.rectIn(room, h.project.shape.aspect)
        val now = after.rectIn(room, h.project.shape.aspect)
        assertThat(now.x).isLessThan(was.x)
        assertThat(now.y).isGreaterThan(was.y)
        // The drag selected it and paused the video.
        assertThat(h.state!!.selected).isEqualTo(pip)
        assertThat(h.pauses).isAtLeast(1)
        // One step: one Undo puts it back in its corner.
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before)
    }

    @Test
    fun `a pinch makes it bigger or smaller, as one undo step`() {
        val h = show()
        val before = h.placement()
        val c = h.boxCentre()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            pinch(c - Offset(20f, 0f), c - Offset(80f, 0f), c + Offset(20f, 0f), c + Offset(80f, 0f), durationMillis = 400)
        }
        compose.waitForIdle()
        val bigger = h.placement()
        assertThat(bigger.scale).isGreaterThan(before.scale * 2)
        assertThat(bigger.scale).isAtMost(PipPlacement.MAX_SCALE)
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before)
        val c2 = h.boxCentre()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            pinch(c2 - Offset(140f, 0f), c2 - Offset(10f, 0f), c2 + Offset(140f, 0f), c2 + Offset(10f, 0f), durationMillis = 400)
        }
        compose.waitForIdle()
        assertThat(h.placement().scale).isLessThan(before.scale)
    }

    @Test
    fun `a tap on it selects it, and a touch elsewhere or away from its time leaves it where it is`() {
        val h = show()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { click(h.boxCentre()) }
        compose.waitForIdle()
        assertThat(h.state!!.selected).isEqualTo(pip)
        assertThat(h.canUndo).isFalse()
        val before = h.placement()
        // The far corner of the preview, away from the box.
        drag(
            Offset(
                10f,
                compose
                    .onNodeWithTag(PIP_TOUCH_TAG)
                    .fetchSemanticsNode()
                    .size.height - 10f,
            ),
            Offset(100f, -50f),
        )
        // What is there (the frame's border, cm-place-others) may move; the picture in picture does not.
        assertThat(h.placement()).isEqualTo(before)
        // Before its time it is not on the picture: a drag where it would be leaves it alone.
        val at = h.boxCentre()
        h.playheadUs = 1_000_000
        compose.waitForIdle()
        drag(at, Offset(-200f, 0f))
        assertThat(h.placement()).isEqualTo(before)
    }

    @Test
    fun `the Position panel shows what touch did, keeps it on Done, and Cancel takes the whole visit back`() {
        val h = show()
        val before = h.placement()
        h.state!!.selected = pip
        compose.waitForIdle()
        tapBar(EditAction.POSITION)
        assertThat(h.state!!.panel?.panel).isEqualTo(Panel.PIP_PLACE)
        // In its corner: that corner is chosen.
        compose.onNodeWithTag(pipCornerTag(Corner.TOP_RIGHT), useUnmergedTree = false).assertIsSelected()
        // Dragged while the panel is open: no corner is chosen any more, and the panel stays.
        val width =
            compose
                .onNodeWithTag(PIP_TOUCH_TAG)
                .fetchSemanticsNode()
                .size.width
        drag(h.boxCentre(), Offset(-width * 0.3f, 0f))
        assertThat(h.placement().inCorner).isFalse()
        assertThat(h.state!!.panel?.panel).isEqualTo(Panel.PIP_PLACE)
        compose.onNodeWithTag(pipCornerTag(Corner.TOP_RIGHT), useUnmergedTree = false).assertIsNotSelected()
        // A corner from the panel puts it back in a corner, at once.
        panel(pipCornerTag(Corner.BOTTOM_LEFT)).performClick()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before.copy(corner = Corner.BOTTOM_LEFT))
        // Cancel: the drag and the corner both go.
        panel(PANEL_CANCEL_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before)
        assertThat(h.canUndo).isFalse()
        // Done keeps the visit, as one undo step.
        tapBar(EditAction.POSITION)
        drag(h.boxCentre(), Offset(-width * 0.2f, width * 0.05f))
        panel(pipCornerTag(Corner.BOTTOM_RIGHT)).performClick()
        panel(PANEL_DONE_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before.copy(corner = Corner.BOTTOM_RIGHT))
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before)
    }

    @Test
    fun `a touch on the selected caption's box over the picture moves the caption, not the picture`() {
        // The picture in picture sits over the caption's usual place, at the bottom middle of the window.
        val base =
            project
                .setPip(
                    pip,
                    PipPlacement(Corner.TOP_RIGHT, 0.3, Spot(0.5, 1.0)),
                ).addText("Hello", 5_000, 3_000, SequentialIds("t"))
        val caption =
            base.tracks
                .flatMap { it.clips }
                .single { it is TextClip }
                .id
        val h = EditorHarness(base, Fixtures.preset)
        compose.setContent { h.At(ScreenSize.COMPACT) }
        h.playheadUs = 6_000_000
        h.state!!.selected = caption
        compose.waitForIdle()
        val pipBefore = h.placement()
        val box = (h.project.clip(caption) as TextClip).style.resolve(h.project.captionDefaults).box
        val pipRect = PipTouch.targetsAt(h.project, Fixtures.preset, 6_000).single().rect
        assertThat(
            box.x < pipRect.x + pipRect.w && pipRect.x < box.x + box.w && box.y < pipRect.y + pipRect.h && pipRect.y < box.y + box.h,
        ).isTrue()
        drag(centreOf(box), Offset(0f, -120f))
        assertThat(h.placement()).isEqualTo(pipBefore)
        assertThat(
            (h.project.clip(caption) as TextClip)
                .style
                .resolve(h.project.captionDefaults)
                .box.y,
        ).isLessThan(box.y)
    }

    @Test
    fun `no picture-in-picture gesture while the caption editor is open, and the preview is never made again`() {
        val base = project.addText("Hello", 5_000, 3_000, SequentialIds("t"))
        val caption =
            base.tracks
                .flatMap { it.clips }
                .single { it is TextClip }
                .id
        val h = EditorHarness(base, Fixtures.preset)
        compose.setContent { h.At(ScreenSize.COMPACT) }
        h.playheadUs = 6_000_000
        compose.waitForIdle()
        assertThat(h.previewsMade).isEqualTo(1)
        h.state!!.panel = OpenPanel(Panel.TEXT, caption)
        compose.waitForIdle()
        val before = h.placement()
        val width =
            compose
                .onNodeWithTag(PIP_TOUCH_TAG)
                .fetchSemanticsNode()
                .size.width
        drag(h.boxCentre(), Offset(-width * 0.3f, 0f))
        assertThat(h.placement()).isEqualTo(before)
        h.state!!.panel = null
        compose.waitForIdle()
        // Opening and closing the caption editor kept the same preview.
        assertThat(h.previewsMade).isEqualTo(1)
        drag(h.boxCentre(), Offset(-width * 0.3f, 0f))
        assertThat(h.placement()).isNotEqualTo(before)
        assertThat(h.previewsMade).isEqualTo(1)
    }

    @Test
    fun `a pinch whose fingers come down astride a small picture resizes it`() {
        val small = project.setPip(pip, PipPlacement(Corner.TOP_RIGHT, PipPlacement.MIN_SCALE, Spot.CENTRE))
        val h = EditorHarness(small, Fixtures.preset)
        compose.setContent { h.At(ScreenSize.COMPACT) }
        h.playheadUs = 6_000_000
        compose.waitForIdle()
        val c = h.boxCentre()
        val r = PipTouch.targetsAt(h.project, Fixtures.preset, 6_000).single().rect
        val size = compose.onNodeWithTag(PIP_TOUCH_TAG).fetchSemanticsNode().size
        // Each finger well outside the box (and outside its 48 dp touch area), the middle of the two on it.
        val apart = (r.w * size.width).toFloat() + 200f
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            pinch(c - Offset(apart, 0f), c - Offset(apart * 2, 0f), c + Offset(apart, 0f), c + Offset(apart * 2, 0f), durationMillis = 400)
        }
        compose.waitForIdle()
        assertThat(h.placement().scale).isGreaterThan(PipPlacement.MIN_SCALE * 1.5)
    }

    @Test
    fun `a pinch astride a small picture whose first finger lands on the photo under it resizes the small one`() {
        // cm-place-others: the photo under it (at 7 s, after the intro) can be held too, so the first finger alone would
        // take the photo.
        val small = project.setPip(pip, PipPlacement(Corner.TOP_RIGHT, PipPlacement.MIN_SCALE, Spot.CENTRE))
        val h = EditorHarness(small, Fixtures.preset)
        compose.setContent { h.At(ScreenSize.COMPACT) }
        h.playheadUs = 7_000_000
        compose.waitForIdle()
        val c = h.boxCentre()
        val r = PipTouch.targetsAt(h.project, Fixtures.preset, 7_000).single().rect
        val size = compose.onNodeWithTag(PIP_TOUCH_TAG).fetchSemanticsNode().size
        // Each finger just outside the box's 48 dp touch area, on the photo in the frame's window.
        val apart = maxOf((r.w * size.width).toFloat(), with(compose.density) { 48.dp.toPx() }) / 2 + 12f
        val all = PlaceTouch.targetsAt(h.project, Fixtures.preset, 7_000)
        val main = all.filterIsInstance<PlaceTouch.Picture>().single()
        val first = c - Offset(apart, 0f)
        val touch = with(compose.density) { 48.dp.toPx() }
        // The first finger alone holds the photo, not the small picture.
        assertThat(
            PlaceTouch.hit(
                all,
                first.x.toDouble() / size.width,
                first.y.toDouble() / size.height,
                touch / size.width.toDouble(),
                touch / size.height.toDouble(),
            ),
        ).isInstanceOf(PlaceTouch.Picture::class.java)
        assertThat(
            PlaceTouch.hit(
                listOf(main),
                first.x.toDouble() / size.width,
                first.y.toDouble() / size.height,
                1e-9,
                1e-9,
            ),
        ).isNotNull()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            pinch(first, c - Offset(apart * 1.7f, 0f), c + Offset(apart, 0f), c + Offset(apart * 1.7f, 0f), durationMillis = 400)
        }
        compose.waitForIdle()
        assertThat(h.placement().scale).isGreaterThan(PipPlacement.MIN_SCALE * 1.3)
        assertThat((h.project.mainClips.first { it is MediaClip } as MediaClip).view).isNull()
    }

    @Test
    fun `however the Position panel closes, its visit ends, and a drag after it is an undo step of its own`() {
        val h = show()
        val before = h.placement()
        h.state!!.selected = pip
        compose.waitForIdle()
        tapBar(EditAction.POSITION)
        panel(pipCornerTag(Corner.BOTTOM_LEFT)).performClick()
        compose.waitForIdle()
        val cornered = h.placement()
        assertThat(cornered).isEqualTo(before.copy(corner = Corner.BOTTOM_LEFT))
        // Back (or another item chosen) closes the panel without Done: what it showed is kept.
        h.state!!.panel = null
        compose.waitForIdle()
        val width =
            compose
                .onNodeWithTag(PIP_TOUCH_TAG)
                .fetchSemanticsNode()
                .size.width
        drag(h.boxCentre(), Offset(width * 0.3f, -width * 0.05f))
        assertThat(h.placement().inCorner).isFalse()
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(cornered)
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before)
    }

    @Test
    fun `a drag on another picture while the Position panel is open is still one undo step`() {
        val other = ClipId("pip2")
        val two =
            project.addTimedClip(
                Fixtures.photo("pip2", 3000, pip = PipPlacement(Corner.BOTTOM_LEFT, 0.3)).withStartMs(5_000),
                ids = SequentialIds("m"),
            )
        val h = EditorHarness(two, Fixtures.preset)
        compose.setContent { h.At(ScreenSize.COMPACT) }
        h.playheadUs = 6_000_000
        h.state!!.selected = pip
        compose.waitForIdle()
        tapBar(EditAction.POSITION)
        assertThat(h.state!!.panel?.clipId).isEqualTo(pip)
        val start = (h.project.clip(other) as MediaClip).pip
        val from = centreOf(PipTouch.targetsAt(h.project, Fixtures.preset, 6_000).single { it.clipId == other }.rect)
        val width =
            compose
                .onNodeWithTag(PIP_TOUCH_TAG)
                .fetchSemanticsNode()
                .size.width
        drag(from, Offset(width * 0.3f, -width * 0.1f))
        // The drag selected the other picture and closed the panel, as a tap on it would.
        assertThat(h.state!!.selected).isEqualTo(other)
        assertThat(h.state!!.panel).isNull()
        assertThat((h.project.clip(other) as MediaClip).pip).isNotEqualTo(start)
        h.actions.undo()
        compose.waitForIdle()
        assertThat((h.project.clip(other) as MediaClip).pip).isEqualTo(start)
    }

    @Test
    fun `a two-finger tap on a picture only selects it, and a second finger that does not move starts no pinch`() {
        val h = show()
        val before = h.placement()
        val c = h.boxCentre()
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            down(0, c - Offset(20f, 0f))
            down(1, c + Offset(20f, 0f))
            up(0)
            up(1)
        }
        compose.waitForIdle()
        assertThat(h.state!!.selected).isEqualTo(pip)
        assertThat(h.placement()).isEqualTo(before)
        assertThat(h.canUndo).isFalse()
        // One finger holds still, a second comes down and lifts: still nothing moved.
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            down(0, c)
            moveTo(0, c + Offset(1f, 0f))
            down(1, c + Offset(60f, 0f))
            moveTo(0, c + Offset(2f, 0f))
            up(1)
            up(0)
        }
        compose.waitForIdle()
        assertThat(h.placement()).isEqualTo(before)
        assertThat(h.canUndo).isFalse()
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
