package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import androidx.compose.ui.unit.toSize
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.Fixtures.byRole
import com.itsluminous.clearmovie.domain.model.FramePlace
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.PictureView
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.Spot
import com.itsluminous.clearmovie.domain.model.TextClip
import com.itsluminous.clearmovie.domain.model.addText
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.domain.model.setFramePlace
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Captions, frames, photos and videos dragged and pinched on the preview
 * (cm-place-others): each gesture one undo step, the item it holds the one a
 * touch is on (the selected one first, else the one on top), and Position in
 * the bar doing the same with taps.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class PlaceTouchScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val photo = ClipId("p1")

    private val project: Project =
        ProjectFactory
            .fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("e"))
            .addToMain(listOf(Fixtures.photo("p1", 4000), Fixtures.video("v2", 4000), Fixtures.photo("p3")))

    private val frame get() =
        project
            .byRole(PresetRole.FRAME)
            .clips
            .single()
            .id
    private val atMs get() = project.mainLayout().first { it.clip.id == photo }.let { it.startMs + it.durationMs / 2 }

    private fun show(p: Project = project): EditorHarness {
        val h = EditorHarness(p, Fixtures.preset)
        // The photo is square: it covers the wide window by its width, so it can move up and down at once.
        h.pictureAspects = mapOf(Fixtures.photo("p1").media to 1.0)
        compose.setContent { h.At(ScreenSize.COMPACT) }
        compose.waitForIdle()
        h.playheadUs = atMs * 1000
        compose.waitForIdle()
        return h
    }

    private fun size() =
        compose
            .onNodeWithTag(PIP_TOUCH_TAG)
            .fetchSemanticsNode()
            .size
            .toSize()

    private fun at(
        x: Double,
        y: Double,
    ): Offset = Offset((x * size().width).toFloat(), (y * size().height).toFloat())

    private fun centreOf(r: NormRect) = at(r.x + r.w / 2, r.y + r.h / 2)

    private fun EditorHarness.targets() = PlaceTouch.targetsAt(project, Fixtures.preset, playheadUs / 1000) { pictureAspects[it] }

    private fun EditorHarness.view() = (project.clip(photo) as MediaClip).view

    private fun EditorHarness.place() = (project.clip(frame) as OverlayClip).place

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

    private fun pinchOut(c: Offset) {
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            pinch(c - Offset(20f, 0f), c - Offset(120f, 0f), c + Offset(20f, 0f), c + Offset(120f, 0f), durationMillis = 400)
        }
        compose.waitForIdle()
    }

    @Test
    fun `a drag on the photo in the frame's window moves it, a pinch zooms it, each one undo step`() {
        val h = show()
        val window =
            h
                .targets()
                .filterIsInstance<PlaceTouch.Picture>()
                .single()
                .window
        drag(centreOf(window), Offset(0f, -size().height * 0.1f))
        val moved = h.view()
        assertThat(moved).isNotNull()
        assertThat(moved!!.zoom).isEqualTo(1.0)
        // Moved up: more of its bottom shows.
        assertThat(moved.spot.y).isGreaterThan(0.5)
        assertThat(h.state!!.selected).isEqualTo(photo)
        assertThat(h.pauses).isAtLeast(1)
        // The frame did not move.
        assertThat(h.place()).isNull()
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.view()).isNull()
        pinchOut(centreOf(window))
        assertThat(h.view()!!.zoom).isGreaterThan(1.5)
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.view()).isNull()
        assertThat(h.canUndo).isFalse()
    }

    @Test
    fun `a pinch zooms the photo about the middle of the fingers, whichever came down first`() {
        val h = show()
        val before = h.targets().filterIsInstance<PlaceTouch.Picture>().single()
        val window = before.window
        val px = size().width
        // The middle of the fingers, right of the window's middle; the first finger 100 px left of it.
        val mx = window.x + window.w * 0.6
        val my = window.y + window.h * 0.5
        val m = at(mx, my)
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            pinch(m - Offset(100f, 0f), m - Offset(200f, 0f), m + Offset(100f, 0f), m + Offset(200f, 0f), durationMillis = 400)
        }
        compose.waitForIdle()
        val after = h.targets().filterIsInstance<PlaceTouch.Picture>().single()
        assertThat(after.view.zoom).isWithin(0.15).of(2.0)
        // What was between the fingers is still there: the same point of the photo under their middle.
        val u0 = (mx - before.shown.x) / before.shown.w
        val u1 = (mx - after.shown.x) / after.shown.w
        assertThat(u1).isWithin(8.0 / (after.shown.w * px)).of(u0)
    }

    @Test
    fun `a drag on the frame's border moves the frame and its window, a pinch makes it smaller, each one undo step`() {
        val h = show()
        val f = h.targets().filterIsInstance<PlaceTouch.Frame>().single()
        val area = f.area!!
        // On the frame's strip under its window.
        val strip = at(0.5, area.y + area.h + (1 - area.y - area.h) / 2)
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput {
            pinch(
                strip - Offset(160f, 0f),
                strip - Offset(40f, 0f),
                strip + Offset(160f, 0f),
                strip + Offset(40f, 0f),
                durationMillis = 400,
            )
        }
        compose.waitForIdle()
        val smaller = h.place()
        assertThat(smaller).isNotNull()
        assertThat(smaller!!.scale).isLessThan(0.9)
        assertThat(h.state!!.selected).isEqualTo(frame)
        // The photos' window went with the frame: inside where it is drawn now.
        val window =
            h
                .targets()
                .filterIsInstance<PlaceTouch.Picture>()
                .single()
                .window
        val drawn = smaller.rectIn(NormRect.FULL)
        assertThat(window.x).isAtLeast(drawn.x - 1e-9)
        assertThat(window.x + window.w).isAtMost(drawn.x + drawn.w + 1e-9)
        // Selected, a drag anywhere on it moves it: here its window, to the left.
        val now = h.targets().filterIsInstance<PlaceTouch.Frame>().single()
        drag(centreOf(now.rect), Offset(-size().width * 0.2f, 0f))
        assertThat(h.place()!!.spot.x).isLessThan(0.5)
        assertThat(h.view()).isNull()
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.place()).isEqualTo(smaller)
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.place()).isNull()
    }

    @Test
    fun `a caption on top is held before the photo under it, dragged and pinched, each one undo step`() {
        val base = project.addText("Hello", atMs - 500, 2_000, SequentialIds("t"))
        val caption =
            base.tracks
                .flatMap { it.clips }
                .single { it is TextClip }
                .id
        val h = show(base)

        fun box() = (h.project.clip(caption) as TextClip).style.resolve(h.project.captionDefaults)
        val before = box()
        // Not selected yet: the drag selects it and moves it.
        drag(centreOf(before.box), Offset(0f, -size().height * 0.15f))
        assertThat(h.state!!.selected).isEqualTo(caption)
        assertThat(box().box.y).isLessThan(before.box.y)
        assertThat(h.view()).isNull()
        val moved = box()
        // Pinched: its words and its box grow together.
        pinchOut(centreOf(moved.box))
        val bigger = box()
        assertThat(bigger.sizePx).isGreaterThan(moved.sizePx)
        assertThat(bigger.box.w).isGreaterThan(moved.box.w)
        h.actions.undo()
        compose.waitForIdle()
        assertThat(box()).isEqualTo(moved)
        h.actions.undo()
        compose.waitForIdle()
        assertThat(box()).isEqualTo(before)
    }

    @Test
    fun `a touch just outside the selected caption's box stays with the caption, never the photo under it`() {
        val base = project.addText("Hello", atMs - 500, 2_000, SequentialIds("t"))
        val caption =
            base.tracks
                .flatMap { it.clips }
                .single { it is TextClip }
                .id
        val h = show(base)
        h.state!!.selected = caption
        compose.waitForIdle()

        fun box() = (h.project.clip(caption) as TextClip).style.resolve(h.project.captionDefaults).box
        val before = box()
        // 12 px above the box, a quarter of the way along it: far from every handle, on the photo.
        val from = at(before.x + before.w * 0.25, before.y) - Offset(0f, 12f)
        // The photo is under that point.
        val under = PlaceTouch.hit(h.targets(), from.x.toDouble() / size().width, from.y.toDouble() / size().height, 1e-9, 1e-9)
        assertThat(under?.clipId).isEqualTo(photo)
        drag(from, Offset(0f, -size().height * 0.1f))
        // The caption's box keeps that margin (its handles are held from there): the caption moves, the photo does not.
        assertThat(box().y).isLessThan(before.y)
        assertThat(h.view()).isNull()
        assertThat(h.place()).isNull()
        assertThat(h.state!!.selected).isEqualTo(caption)
    }

    @Test
    fun `Position on a frame places it with taps and Back to normal, Cancel takes the visit back and Done keeps it`() {
        // At full size the frame can't move: its place choices are greyed out and none is shown chosen.
        val h = show()
        h.state!!.selected = frame
        compose.waitForIdle()
        tapBar(EditAction.POSITION)
        assertThat(h.state!!.panel?.panel).isEqualTo(Panel.PLACE)
        for (axis in listOf("x", "y")) {
            for (i in 0..2) {
                compose
                    .onNodeWithTag(
                        placeChoiceTag(axis, i),
                        useUnmergedTree = false,
                    ).assertIsNotEnabled()
                    .assertIsNotSelected()
            }
        }
        compose.onNodeWithTag(PLACE_RESET_TAG).assertIsNotEnabled()
        panel(PANEL_CANCEL_TAG).performClick()
        compose.waitForIdle()
        // Smaller, it can.
        val small = FramePlace(0.6)
        h.actions.edit { setFramePlace(frame, small) }
        compose.waitForIdle()
        tapBar(EditAction.POSITION)
        compose.onNodeWithTag(placeChoiceTag("x", 1), useUnmergedTree = false).assertIsEnabled().assertIsSelected()
        panel(placeChoiceTag("x", 2)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(placeChoiceTag("x", 2), useUnmergedTree = false).assertIsSelected()
        compose.onNodeWithTag(placeChoiceTag("x", 1), useUnmergedTree = false).assertIsNotSelected()
        panel(placeChoiceTag("y", 0)).performClick()
        compose.waitForIdle()
        assertThat(h.place()).isEqualTo(FramePlace(0.6, Spot(1.0, 0.0)))
        panel(PANEL_CANCEL_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.place()).isEqualTo(small)
        tapBar(EditAction.POSITION)
        panel(placeChoiceTag("x", 0)).performClick()
        compose.waitForIdle()
        assertThat(h.place()?.spot?.x).isEqualTo(0.0)
        panel(PLACE_RESET_TAG).performClick()
        compose.waitForIdle()
        assertThat(h.place()).isNull()
        panel(PANEL_DONE_TAG).performClick()
        compose.waitForIdle()
        // The left and Back to normal, one undo step: back to the smaller frame.
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.place()).isEqualTo(small)
    }

    @Test
    fun `a tap selects what is on top, while a drag on the selected photo moves the photo and a caption on top still moves itself`() {
        val base = project.addText("Hello", atMs - 500, 2_000, SequentialIds("t"))
        val caption =
            base.tracks
                .flatMap { it.clips }
                .single { it is TextClip }
                .id
        val h = show(base)
        h.state!!.selected = frame
        compose.waitForIdle()
        val window =
            h
                .targets()
                .filterIsInstance<PlaceTouch.Picture>()
                .single()
                .window
        // The frame selected: a tap on the photo selects the photo, not the frame again.
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { click(centreOf(window)) }
        compose.waitForIdle()
        assertThat(h.state!!.selected).isEqualTo(photo)
        // The photo selected: a drag on the caption over it moves the caption.
        val box = (h.project.clip(caption) as TextClip).style.resolve(h.project.captionDefaults).box
        drag(centreOf(box), Offset(0f, -size().height * 0.1f))
        assertThat(
            (h.project.clip(caption) as TextClip)
                .style
                .resolve(h.project.captionDefaults)
                .box.y,
        ).isLessThan(box.y)
        assertThat(h.view()).isNull()
        assertThat(h.state!!.selected).isEqualTo(caption)
    }

    @Test
    fun `Position on a photo shows what touch did, and its zoom follows a pinch`() {
        val h = show()
        h.state!!.selected = photo
        compose.waitForIdle()
        tapBar(EditAction.POSITION)
        assertThat(h.state!!.panel?.panel).isEqualTo(Panel.PLACE)
        val window =
            h
                .targets()
                .filterIsInstance<PlaceTouch.Picture>()
                .single()
                .window
        pinchOut(centreOf(window))
        // Still open: the pinch joined its visit.
        assertThat(h.state!!.panel?.panel).isEqualTo(Panel.PLACE)
        assertThat(h.view()!!.zoom).isGreaterThan(1.5)
        panel(placeChoiceTag("x", 0)).performClick()
        compose.waitForIdle()
        assertThat(h.view()!!.spot.x).isEqualTo(0.0)
        panel(PANEL_DONE_TAG).performClick()
        compose.waitForIdle()
        // The pinch and the tap, one undo step.
        h.actions.undo()
        compose.waitForIdle()
        assertThat(h.view()).isNull()
        assertThat(h.canUndo).isFalse()
    }

    @Test
    fun `a tap on the photo selects it and changes nothing, and nothing is held during the intro`() {
        val h = show()
        val window =
            h
                .targets()
                .filterIsInstance<PlaceTouch.Picture>()
                .single()
                .window
        compose.onNodeWithTag(PIP_TOUCH_TAG).performTouchInput { click(centreOf(window)) }
        compose.waitForIdle()
        assertThat(h.state!!.selected).isEqualTo(photo)
        assertThat(h.canUndo).isFalse()
        h.playheadUs = 500_000
        compose.waitForIdle()
        val before = h.project
        drag(centreOf(window), Offset(100f, 50f))
        assertThat(h.project).isEqualTo(before)
    }

    @Test
    fun `a video placed as PictureView is drawn by the plan the preview uses`() {
        val zoomed =
            project.copy(
                tracks =
                    project.tracks.map { t ->
                        t.copy(
                            clips =
                                t.clips.map {
                                    if (it.id ==
                                        photo
                                    ) {
                                        (it as MediaClip).withView(PictureView(2.0))
                                    } else {
                                        it
                                    }
                                },
                        )
                    },
            )
        val h = show(zoomed)
        assertThat(h.view()).isEqualTo(PictureView(2.0))
        assertThat(
            h
                .targets()
                .filterIsInstance<PlaceTouch.Picture>()
                .single()
                .view,
        ).isEqualTo(PictureView(2.0))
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
