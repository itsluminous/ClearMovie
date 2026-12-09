package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.geometry.Offset
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Corner
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PipOrientation
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.PipShape
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.SplitSide
import com.itsluminous.clearmovie.domain.model.Spot
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.addSideBySideRow
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.domain.model.bringToTop
import com.itsluminous.clearmovie.domain.model.rotate
import com.itsluminous.clearmovie.domain.model.setPhotoDuration
import com.itsluminous.clearmovie.domain.model.setPip
import com.itsluminous.clearmovie.domain.model.setTrackEnabled
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.ui.components.PlaceGestureMath
import org.junit.Test

/** Picture in picture placed by touch on the preview (cm-pip-touch): which item a touch holds, and where it goes. */
class PipTouchTest {
    private val aspect = 16.0 / 9
    private val room = NormRect(0.1, 0.1, 0.8, 0.8)
    private val snap = 0.01

    private fun target(placement: PipPlacement) = PipTouch.Target(ClipId("p"), placement, room, placement.rectIn(room, aspect))

    @Test
    fun `the items showing at the playhead are the targets, where the plan draws them, the top one first`() {
        // In the rich project the row is drawn under the photos and videos: here it is brought to the top.
        val project = Fixtures.richProject().stack(TrackId("pip"), StackMove.TO_TOP)
        // pip1 shows from 8 s for 2.5 s.
        assertThat(PipTouch.targetsAt(project, Fixtures.preset, 7_999)).isEmpty()
        assertThat(PipTouch.targetsAt(project, Fixtures.preset, 10_500)).isEmpty()
        val targets = PipTouch.targetsAt(project, Fixtures.preset, 9_000)
        assertThat(targets.map { it.clipId }).containsExactly(ClipId("pip1"))
        val t = targets.single()
        val plan = RenderPlanBuilder(Fixtures.preset).build(project)
        val drawn =
            plan.visual
                .first { it.trackId == TrackId("pip") }
                .segments
                .filterIsInstance<com.itsluminous.clearmovie.render.plan.VisualSegment.Picture>()
                .single()
        assertThat((drawn.placement as com.itsluminous.clearmovie.render.plan.Placement.Pip).rect).isEqualTo(t.rect)
        // A row switched off shows nothing, and one under the photos and videos is hidden: neither holds a touch.
        assertThat(PipTouch.targetsAt(project.setTrackEnabled(TrackId("pip"), false), Fixtures.preset, 9_000)).isEmpty()
        assertThat(PipTouch.targetsAt(Fixtures.richProject(pipSideBySide = false), Fixtures.preset, 9_000)).isEmpty()
        // Side by side (cm-split-screen) the photos and videos leave it its part, so there it holds a touch.
        val under = PipTouch.targetsAt(Fixtures.richProject(), Fixtures.preset, 9_000).single()
        assertThat(under.split).isEqualTo(SideBySide(SplitSide.LEFT, 0.4))
        assertThat(under.rect).isEqualTo(SideBySide(SplitSide.LEFT, 0.4).ownRect(under.room))
    }

    @Test
    fun `only the top one of two items side by side holds a touch, as one under it is out of sight`() {
        val ids =
            com.itsluminous.clearmovie.domain.model
                .SequentialIds("c")
        val project =
            Fixtures
                .blankWith(Fixtures.video("a", 8000), ids = ids)
                .addSideBySideRow(TrackId("lower"))
                .addToTrack(TrackId("lower"), Fixtures.photo("p", 4000, pip = PipPlacement.DEFAULT), 1000, ids)
                .addSideBySideRow(TrackId("upper"))
                .addToTrack(TrackId("upper"), Fixtures.photo("q", 2000, pip = PipPlacement.DEFAULT), 2000, ids)
                .bringToTop(TrackId("upper"))
        assertThat(PipTouch.targetsAt(project, null, 1500).map { it.clipId }).containsExactly(ClipId("p"))
        assertThat(PipTouch.targetsAt(project, null, 2500).map { it.clipId }).containsExactly(ClipId("q"))
        // A small picture over them still holds one.
        val withSmall = project.addTimedClip(Fixtures.photo("s", 1000, pip = PipPlacement.DEFAULT).withStartMs(2000), ids = ids)
        assertThat(PipTouch.targetsAt(withSmall, null, 2500).map { it.clipId }).containsExactly(ClipId("s"), ClipId("q"))
    }

    @Test
    fun `the line between two pictures side by side is a 48 dp target along its whole length, the selected one first`() {
        val left = SideBySide(SplitSide.LEFT, 0.5)
        val a = PipTouch.Target(ClipId("a"), PipPlacement(sideBySide = left), room, left.ownRect(room))
        val top = SideBySide(SplitSide.TOP, 0.25)
        val b = PipTouch.Target(ClipId("b"), PipPlacement(sideBySide = top), room, top.ownRect(room))
        val small = target(PipPlacement.DEFAULT)
        // a's line is upright at x 0.5; b's level at y 0.3.
        assertThat(PipTouch.lineHit(listOf(small, a), 0.52, 0.85, 0.03, 0.03)?.clipId).isEqualTo(ClipId("a"))
        assertThat(PipTouch.lineHit(listOf(a), 0.54, 0.5, 0.03, 0.03)).isNull()
        assertThat(PipTouch.lineHit(listOf(a), 0.5, 0.95, 0.03, 0.03)).isNull()
        assertThat(PipTouch.lineHit(listOf(b), 0.8, 0.32, 0.03, 0.03)?.clipId).isEqualTo(ClipId("b"))
        assertThat(PipTouch.lineHit(listOf(b), 0.95, 0.3, 0.03, 0.03)).isNull()
        assertThat(PipTouch.lineHit(listOf(small), 0.5, 0.5, 0.5, 0.5)).isNull()
        // Where both lines are in reach, the selected item's is held.
        assertThat(PipTouch.lineHit(listOf(a, b), 0.5, 0.3, 0.03, 0.03)?.clipId).isEqualTo(ClipId("a"))
        assertThat(PipTouch.lineHit(listOf(a, b), 0.5, 0.3, 0.03, 0.03, preferred = ClipId("b"))?.clipId).isEqualTo(ClipId("b"))
    }

    @Test
    fun `a dragged line follows the finger across it, within 20 to 80 percent, and settles in the middle`() {
        val right = SideBySide(SplitSide.RIGHT, 0.5)
        val t = PipTouch.Target(ClipId("a"), PipPlacement(sideBySide = right), room, right.ownRect(room))
        // The room is 0.8 wide: 0.16 to the left gives the right part 70%. Only the move across the line counts.
        val (moved, middle) = PipTouch.movedLine(t, -0.16, 0.3, snap, snap)
        assertThat(moved).isEqualTo(SideBySide(SplitSide.RIGHT, 0.7))
        assertThat(middle).isFalse()
        assertThat(PipTouch.movedLine(t, -1.0, 0.0, snap, snap).first.share).isEqualTo(SideBySide.MAX_SHARE)
        assertThat(PipTouch.movedLine(t, 1.0, 0.0, snap, snap).first.share).isEqualTo(SideBySide.MIN_SHARE)
        val near = PipTouch.Target(ClipId("a"), PipPlacement(sideBySide = right.copy(share = 0.3)), room, right.ownRect(room))
        assertThat(PipTouch.movedLine(near, -0.155, 0.0, snap, snap)).isEqualTo(right to true)
        val bottom = SideBySide(SplitSide.BOTTOM, 0.5)
        val level = PipTouch.Target(ClipId("b"), PipPlacement(sideBySide = bottom), room, bottom.ownRect(room))
        assertThat(PipTouch.movedLine(level, 0.4, 0.08, snap, snap).first).isEqualTo(SideBySide(SplitSide.BOTTOM, 0.4))
    }

    @Test
    fun `a touch holds the selected item first, else the top one under it, and a small box is a 48 dp target`() {
        val a = PipTouch.Target(ClipId("a"), PipPlacement.DEFAULT, room, NormRect(0.4, 0.4, 0.2, 0.2))
        val b = PipTouch.Target(ClipId("b"), PipPlacement.DEFAULT, room, NormRect(0.5, 0.5, 0.2, 0.2))
        val both = listOf(a, b)
        assertThat(PipTouch.hit(both, 0.55, 0.55, 0.0, 0.0)?.clipId).isEqualTo(ClipId("a"))
        assertThat(PipTouch.hit(both, 0.55, 0.55, 0.0, 0.0, preferred = ClipId("b"))?.clipId).isEqualTo(ClipId("b"))
        assertThat(PipTouch.hit(both, 0.65, 0.65, 0.0, 0.0, preferred = ClipId("a"))?.clipId).isEqualTo(ClipId("b"))
        assertThat(PipTouch.hit(both, 0.1, 0.1, 0.0, 0.0)).isNull()
        val tiny = PipTouch.Target(ClipId("t"), PipPlacement.DEFAULT, room, NormRect(0.5, 0.5, 0.02, 0.02))
        assertThat(PipTouch.hit(listOf(tiny), 0.53, 0.53, 0.0, 0.0)).isNull()
        assertThat(PipTouch.hit(listOf(tiny), 0.53, 0.53, 0.1, 0.1)?.clipId).isEqualTo(ClipId("t"))
    }

    @Test
    fun `a drag moves the box with the finger, kept inside its room`() {
        val from = target(PipPlacement(Corner.TOP_LEFT, 0.3))
        val (moved, snaps) = PipTouch.transformed(from, 0.2, 0.15, 1.0, aspect, snap, snap)
        assertThat(moved.inCorner).isFalse()
        assertThat(moved.scale).isEqualTo(0.3)
        assertThat(snaps).isEqualTo(PipTouch.Snaps())
        val r = moved.rectIn(room, aspect)
        assertThat(r.x).isWithin(1e-9).of(from.rect.x + 0.2)
        assertThat(r.y).isWithin(1e-9).of(from.rect.y + 0.15)
        // Far past the bottom right: against that edge, never outside.
        val (far, _) = PipTouch.transformed(from, 5.0, 5.0, 1.0, aspect, snap, snap)
        assertThat(far.spot).isEqualTo(Spot(1.0, 1.0))
        val fr = far.rectIn(room, aspect)
        assertThat(fr.x + fr.w).isWithin(1e-9).of(room.x + room.w)
        assertThat(fr.y + fr.h).isWithin(1e-9).of(room.y + room.h)
    }

    @Test
    fun `a pinch resizes the box about its middle within the size range, and one in its corner stays there`() {
        val free = target(PipPlacement(Corner.TOP_LEFT, 0.3, Spot.CENTRE))
        val (bigger, _) = PipTouch.transformed(free, 0.0, 0.0, 2.0, aspect, snap, snap)
        assertThat(bigger.scale).isWithin(1e-9).of(0.6)
        assertThat(bigger.spot).isEqualTo(Spot.CENTRE)
        val (huge, _) = PipTouch.transformed(free, 0.0, 0.0, 10.0, aspect, snap, snap)
        assertThat(huge.scale).isEqualTo(PipPlacement.MAX_SCALE)
        val (tiny, _) = PipTouch.transformed(free, 0.0, 0.0, 0.01, aspect, snap, snap)
        assertThat(tiny.scale).isEqualTo(PipPlacement.MIN_SCALE)
        val cornered = target(PipPlacement(Corner.BOTTOM_RIGHT, 0.3))
        val (grown, snaps) = PipTouch.transformed(cornered, 0.005, -0.004, 1.5, aspect, snap, snap)
        assertThat(grown).isEqualTo(PipPlacement(Corner.BOTTOM_RIGHT, 0.3 * 1.5))
        assertThat(snaps.corner).isEqualTo(Corner.BOTTOM_RIGHT)
    }

    @Test
    fun `near a corner's place the box goes back into that corner, near the middle it is centred`() {
        val from = target(PipPlacement(Corner.TOP_LEFT, 0.3, Spot.CENTRE))
        val corner = PipPlacement.cornerRect(Corner.TOP_RIGHT, room, from.rect.w, from.rect.h, aspect)
        val (back, snaps) =
            PipTouch.transformed(
                from,
                corner.x - from.rect.x + 0.004,
                corner.y - from.rect.y - 0.003,
                1.0,
                aspect,
                snap,
                snap,
            )
        assertThat(back).isEqualTo(PipPlacement(Corner.TOP_RIGHT, 0.3))
        assertThat(back.rectIn(room, aspect)).isEqualTo(corner)
        assertThat(snaps.corner).isEqualTo(Corner.TOP_RIGHT)
        val (centred, s2) = PipTouch.transformed(from, 0.006, 0.2, 1.0, aspect, snap, snap)
        assertThat(centred.spot?.x).isEqualTo(0.5)
        assertThat(centred.spot?.y).isNotEqualTo(0.5)
        assertThat(s2).isEqualTo(PipTouch.Snaps(centreX = true))
        val (both, s3) = PipTouch.transformed(from, -0.004, 0.008, 1.0, aspect, snap, snap)
        assertThat(both.spot).isEqualTo(Spot.CENTRE)
        assertThat(s3).isEqualTo(PipTouch.Snaps(centreX = true, centreY = true))
    }

    @Test
    fun `a gesture starts once it moves or pinches past the touch slop`() {
        assertThat(PlaceGestureMath.pastSlop(Offset(3f, 4f), 0f, 0f, 8f)).isFalse()
        assertThat(PlaceGestureMath.pastSlop(Offset(4f, 6f), 0f, 0f, 8f)).isFalse()
        assertThat(PlaceGestureMath.pastSlop(Offset(6f, 9f), 0f, 0f, 8f)).isTrue()
        // A pinch, in or out, from where the fingers were when the second came down.
        assertThat(PlaceGestureMath.pastSlop(Offset.Zero, 60f, 54f, 8f)).isFalse()
        assertThat(PlaceGestureMath.pastSlop(Offset.Zero, 60f, 51f, 8f)).isTrue()
        assertThat(PlaceGestureMath.pastSlop(Offset.Zero, 60f, 69f, 8f)).isTrue()
    }

    @Test
    fun `placement edits share one merge key per item`() {
        assertThat(pipMergeKey(ClipId("a"))).isEqualTo(pipMergeKey(ClipId("a")))
        assertThat(pipMergeKey(ClipId("a"))).isNotEqualTo(pipMergeKey(ClipId("b")))
    }

    @Test
    fun `the preview keeps its players for a picture in picture moved or resized, never for one turned or trimmed`() {
        val rich = Fixtures.richProject()
        val pip = ClipId("pip1")
        val moved = rich.setPip(pip, PipPlacement(Corner.TOP_LEFT, 0.6, Spot(0.2, 0.9)))
        assertThat(moved).isNotEqualTo(rich)
        assertThat(moved.withoutDrawing()).isEqualTo(rich.withoutDrawing())
        assertThat(rich.rotate(pip).withoutDrawing()).isNotEqualTo(rich.withoutDrawing())
        assertThat(rich.setPhotoDuration(pip, 4000).withoutDrawing()).isNotEqualTo(rich.withoutDrawing())
    }

    @Test
    fun `a tick is due only when a line or corner is reached`() {
        val none = PipTouch.Snaps()
        assertThat(PipTouch.reaches(none, PipTouch.Snaps(centreX = true))).isTrue()
        assertThat(PipTouch.reaches(PipTouch.Snaps(centreX = true), PipTouch.Snaps(centreX = true))).isFalse()
        assertThat(PipTouch.reaches(PipTouch.Snaps(centreX = true, centreY = true), PipTouch.Snaps(centreX = true))).isFalse()
        assertThat(PipTouch.reaches(PipTouch.Snaps(centreX = true), none)).isFalse()
        assertThat(PipTouch.reaches(none, PipTouch.Snaps(corner = Corner.TOP_LEFT))).isTrue()
        assertThat(PipTouch.reaches(PipTouch.Snaps(corner = Corner.TOP_LEFT), PipTouch.Snaps(corner = Corner.TOP_LEFT))).isFalse()
        assertThat(PipTouch.reaches(PipTouch.Snaps(corner = Corner.TOP_LEFT), PipTouch.Snaps(corner = Corner.TOP_RIGHT))).isTrue()
    }

    @Test
    fun `a drag, a pinch or a snap keeps the picture's shape and way, and moves its own shape's box`() {
        // cm-pip-shapes: the box is the shape's (a circle's is square), and a gesture never turns it back.
        for (shape in PipShape.entries) {
            for (orientation in PipOrientation.entries) {
                val from = target(PipPlacement(Corner.TOP_RIGHT, 0.3, Spot(0.2, 0.25), shape = shape, orientation = orientation))
                val (dragged, _) = PipTouch.transformed(from, 0.05, 0.03, 1.0, aspect, snap, snap)
                val (pinched, _) = PipTouch.transformed(from, 0.0, 0.0, 1.5, aspect, snap, snap)
                val (cornered, snaps) = PipTouch.transformed(from, 1.0, -1.0, 1.0, aspect, 0.05, 0.05)
                for (p in listOf(dragged, pinched, cornered)) {
                    assertThat(p.shape).isEqualTo(shape)
                    assertThat(p.orientation).isEqualTo(orientation)
                }
                assertThat(snaps.corner).isEqualTo(Corner.TOP_RIGHT)
                assertThat(cornered.inCorner).isTrue()
                val r = dragged.rectIn(room, aspect)
                assertThat(r.w * aspect / r.h).isWithin(1e-9).of(from.placement.boxAspect)
                assertThat(r.x + r.w / 2).isWithin(1e-9).of(from.rect.x + from.rect.w / 2 + 0.05)
            }
        }
    }

    @Test
    fun `the preview keeps its players for a picture in picture given another shape`() {
        val rich = Fixtures.richProject(pipSideBySide = false)
        val pip = ClipId("pip1")
        val circle = rich.setPip(pip, PipPlacement(Corner.TOP_LEFT, 0.4, shape = PipShape.CIRCLE))
        assertThat(circle.withoutDrawing()).isEqualTo(rich.withoutDrawing())
    }
}
