package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.CaptionStyle
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.Fixtures.byRole
import com.itsluminous.clearmovie.domain.model.FramePlace
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PictureView
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.Spot
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.addCaptionFor
import com.itsluminous.clearmovie.domain.model.addSideBySideRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.domain.model.rotate
import com.itsluminous.clearmovie.domain.model.setFit
import com.itsluminous.clearmovie.domain.model.setTrackEnabled
import com.itsluminous.clearmovie.domain.model.setView
import com.itsluminous.clearmovie.render.media3.PlacementGeometry
import com.itsluminous.clearmovie.render.plan.LayerRole
import com.itsluminous.clearmovie.render.plan.Placement
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.render.plan.Source
import com.itsluminous.clearmovie.render.plan.VisualSegment
import com.itsluminous.clearmovie.render.plan.pictureWindow
import com.itsluminous.clearmovie.render.plan.sideBySideSpans
import org.junit.Test

/** Captions, frames, photos and videos placed by touch on the preview (cm-place-others): what a touch holds, and where it goes. */
class PlaceTouchTest {
    private val preset = Fixtures.preset
    private val base: Project =
        Fixtures
            .presetProject()
            .addToMain(
                listOf(Fixtures.photo("a"), Fixtures.photo("b")),
            ).addCaptionFor(
                ClipId("a"),
                "Hello",
                com.itsluminous.clearmovie.domain.model
                    .SequentialIds("c"),
            )
    private val slot = base.mainLayout().first { it.clip.id == ClipId("a") }
    private val mid = slot.startMs + slot.durationMs / 2
    private val frameId =
        base
            .byRole(PresetRole.FRAME)
            .clips
            .single()
            .id
    private val captionId =
        base.tracks
            .flatMap { it.clips }
            .first { it is com.itsluminous.clearmovie.domain.model.TextClip }
            .id

    @Test
    fun `what shows at the playhead can be held, the top one first, and a row switched off offers nothing`() {
        val targets = PlaceTouch.targetsAt(base, preset, mid)
        assertThat(targets.map { it::class })
            .containsExactly(
                PlaceTouch.Caption::class,
                PlaceTouch.Frame::class,
                PlaceTouch.Picture::class,
            ).inOrder()
        assertThat(targets.map { it.clipId }).containsExactly(captionId, frameId, ClipId("a")).inOrder()
        val picture = targets.last() as PlaceTouch.Picture
        assertThat(picture.window).isEqualTo(pictureWindow(base, preset, slot.startMs, slot.endMs))
        // The intro is the preset's own: nothing to hold on MAIN then.
        assertThat(PlaceTouch.targetsAt(base, preset, 0).none { it is PlaceTouch.Picture }).isTrue()
        val off = base.setTrackEnabled(base.byRole(PresetRole.FRAME).id, false)
        assertThat(PlaceTouch.targetsAt(off, preset, mid).none { it is PlaceTouch.Frame }).isTrue()
    }

    @Test
    fun `a touch on the frame's picture area holds the photo under it, on its border the frame, and the selected one first`() {
        val targets = PlaceTouch.targetsAt(base, preset, mid)
        val frame = targets.filterIsInstance<PlaceTouch.Frame>().single()
        val area = frame.area!!
        val inArea = PlaceTouch.hit(targets, area.x + area.w * 0.3, area.y + area.h * 0.3, 0.0, 0.0)
        assertThat(inArea?.clipId).isEqualTo(ClipId("a"))
        // Under the window: the frame's strip.
        val onBorder = PlaceTouch.hit(targets, 0.5, area.y + area.h + (1 - area.y - area.h) / 2, 0.0, 0.0)
        assertThat(onBorder?.clipId).isEqualTo(frameId)
        // The frame selected: a touch anywhere on it holds it, its picture area too.
        assertThat(PlaceTouch.hit(targets, area.x + area.w * 0.3, area.y + area.h * 0.3, 0.0, 0.0, preferred = frameId)?.clipId)
            .isEqualTo(frameId)
        // The caption, drawn on top, holds a touch on its box.
        val box = base.captionDefaults.box
        assertThat(PlaceTouch.hit(targets, box.x + box.w / 2, box.y + box.h / 2, 0.0, 0.0)?.clipId).isEqualTo(captionId)
    }

    @Test
    fun `over a selected frame or photo, a caption or a picture in picture the finger is on is still held`() {
        val frame = PlaceTouch.Frame(ClipId("f"), NormRect.FULL, null, NormRect.FULL, NormRect(0.1, 0.1, 0.8, 0.6))
        val photo = PlaceTouch.Picture(ClipId("p"), NormRect(0.1, 0.1, 0.8, 0.6), 0.8, 0.6, PictureView.PLAIN)
        val caption = PlaceTouch.Caption(ClipId("c"), CaptionStyle(box = NormRect(0.3, 0.3, 0.4, 0.1)), CaptionStyle())
        val all = listOf(caption, frame, photo)
        for (selected in listOf(ClipId("f"), ClipId("p"))) {
            assertThat(PlaceTouch.hit(all, 0.5, 0.35, 0.0, 0.0, preferred = selected)?.clipId).isEqualTo(ClipId("c"))
            // Away from the caption: the selected one.
            assertThat(PlaceTouch.hit(all, 0.5, 0.6, 0.0, 0.0, preferred = selected)?.clipId).isEqualTo(selected)
        }
        // With nothing preferred (a tap): what is on top.
        assertThat(PlaceTouch.hit(all, 0.5, 0.6, 0.0, 0.0)?.clipId).isEqualTo(ClipId("p"))
        assertThat(PlaceTouch.hit(all, 0.5, 0.9, 0.0, 0.0)?.clipId).isEqualTo(ClipId("f"))
    }

    @Test
    fun `a pinch zooms about the fingers, so what is under them stays under them`() {
        val window = NormRect(0.1, 0.1, 0.8, 0.6)
        val from = PlaceTouch.Picture(ClipId("p"), window, 0.8, 0.6, PictureView.PLAIN)
        // Fingers on the window's left part, at a quarter across: that point of the picture stays there at 2x.
        val fx = window.x + window.w * 0.25
        val fy = window.y + window.h * 0.5
        val (zoomed, _) = PlaceTouch.viewed(from, 0.0, 0.0, 2.0, 0.0, 0.0, fx, fy)
        val r = zoomed.rectIn(window, 0.8, 0.6)
        // The point a quarter across the picture is still at fx.
        assertThat(r.x + r.w * 0.25).isWithin(1e-9).of(fx)
        assertThat(zoomed.spot.x).isLessThan(0.5)
    }

    @Test
    fun `a full-size frame never shows the middle guides, it has nowhere to go`() {
        val from = PlaceTouch.Frame(ClipId("f"), NormRect.FULL, null, NormRect.FULL, null)
        assertThat(PlaceTouch.framed(from, 0.0, 0.0, 1.0, 0.01, 0.01).second).isEqualTo(PipTouch.Snaps())
        // A frame narrower than the canvas but as tall: the upright guide only.
        val narrow = PlaceTouch.Frame(ClipId("f"), NormRect(0.125, 0.0, 0.75, 1.0), null, NormRect(0.125, 0.0, 0.75, 1.0), null)
        assertThat(PlaceTouch.framed(narrow, 0.0, 0.0, 1.0, 0.01, 0.01).second).isEqualTo(PipTouch.Snaps(centreX = true))
    }

    @Test
    fun `a frame with no picture area of its own is held only while selected`() {
        val frame = PlaceTouch.Frame(ClipId("f"), NormRect.FULL, null, NormRect.FULL, area = null)
        val photo = PlaceTouch.Picture(ClipId("p"), NormRect.FULL, 1.0, 1.0, PictureView.PLAIN)
        assertThat(PlaceTouch.hit(listOf(frame, photo), 0.5, 0.5, 0.0, 0.0)?.clipId).isEqualTo(ClipId("p"))
        assertThat(PlaceTouch.hit(listOf(frame, photo), 0.5, 0.5, 0.0, 0.0, preferred = ClipId("f"))?.clipId).isEqualTo(ClipId("f"))
    }

    @Test
    fun `a frame dragged and pinched moves with the fingers inside the canvas, and back near full size is full size`() {
        val from = PlaceTouch.Frame(ClipId("f"), NormRect.FULL, null, NormRect.FULL, NormRect(0.1, 0.1, 0.8, 0.6))
        val (half, snaps) = PlaceTouch.framed(from, 0.0, 0.0, 0.5, 0.01, 0.01)
        assertThat(half.scale).isWithin(1e-9).of(0.5)
        assertThat(half.spot).isEqualTo(Spot.CENTRE)
        assertThat(snaps).isEqualTo(PipTouch.Snaps(centreX = true, centreY = true))
        val small = PlaceTouch.Frame(ClipId("f"), NormRect.FULL, half, half.rectIn(NormRect.FULL), null)
        val (right, _) = PlaceTouch.framed(small, 0.1, 0.0, 1.0, 0.01, 0.01)
        assertThat(right.rectIn(NormRect.FULL).x).isWithin(1e-9).of(0.35)
        val (far, _) = PlaceTouch.framed(small, 5.0, -5.0, 1.0, 0.01, 0.01)
        assertThat(far.spot).isEqualTo(Spot(1.0, 0.0))
        val (tiny, _) = PlaceTouch.framed(small, 0.0, 0.0, 0.01, 0.01, 0.01)
        assertThat(tiny.scale).isEqualTo(FramePlace.MIN_SCALE)
        val (back, _) = PlaceTouch.framed(small, 0.0, 0.0, 1.95, 0.01, 0.01)
        assertThat(back.scale).isEqualTo(FramePlace.MAX_SCALE)
        assertThat(back.isPlain).isTrue()
    }

    @Test
    fun `a photo pinched zooms within the range, dragged shows another part, and never shows past its edge`() {
        val window = NormRect(0.1, 0.1, 0.8, 0.6)
        // A picture that fills its window exactly: only a zoom lets it move.
        val from = PlaceTouch.Picture(ClipId("p"), window, 0.8, 0.6, PictureView.PLAIN)
        val (still, _) = PlaceTouch.viewed(from, 0.2, 0.1, 1.0, 0.01, 0.01)
        assertThat(still.isPlain).isTrue()
        val (zoomed, _) = PlaceTouch.viewed(from, 0.0, 0.0, 2.0, 0.01, 0.01)
        assertThat(zoomed.zoom).isWithin(1e-9).of(2.0)
        assertThat(zoomed.spot).isEqualTo(Spot.CENTRE)
        val twice = from.copy(view = zoomed)
        // Dragged right by a quarter of the window's width: the picture's middle follows the finger.
        val (right, _) = PlaceTouch.viewed(twice, 0.2, 0.0, 1.0, 0.01, 0.01)
        val r = right.rectIn(window, 0.8, 0.6)
        assertThat(r.x + r.w / 2).isWithin(1e-9).of(window.x + window.w / 2 + 0.2)
        // Far: its left edge at the window's, never past it.
        val (far, _) = PlaceTouch.viewed(twice, 5.0, 5.0, 1.0, 0.01, 0.01)
        assertThat(far.spot).isEqualTo(Spot(0.0, 0.0))
        assertThat(PlaceTouch.viewed(from, 0.0, 0.0, 0.2, 0.01, 0.01).first.zoom).isEqualTo(PictureView.MIN_ZOOM)
        assertThat(PlaceTouch.viewed(from, 0.0, 0.0, 9.0, 0.01, 0.01).first.zoom).isEqualTo(PictureView.MAX_ZOOM)
        // Pinched back to almost no zoom: none, in the middle it was moved to.
        assertThat(PlaceTouch.viewed(twice, 0.0, 0.0, 0.51, 0.01, 0.01).first.zoom).isEqualTo(PictureView.MIN_ZOOM)
    }

    @Test
    fun `a photo's own shape decides how far it can move, and a quarter turn swaps it`() {
        val aspects = mapOf(Fixtures.photo("a").media to 1.0)
        val square = PlaceTouch.targetsAt(base, preset, mid, pictureAspect = aspects::get).filterIsInstance<PlaceTouch.Picture>().single()
        // A square photo fills the wide window by its width: taller than it, so it can move up and down.
        assertThat(square.fitW).isWithin(1e-9).of(square.window.w)
        assertThat(square.fitH).isGreaterThan(square.window.h)
        val unknown = PlaceTouch.targetsAt(base, preset, mid).filterIsInstance<PlaceTouch.Picture>().single()
        assertThat(unknown.fitW to unknown.fitH).isEqualTo(unknown.window.w to unknown.window.h)
        val fitted =
            PlaceTouch
                .targetsAt(
                    base.copy(
                        tracks =
                            base.tracks.map { t ->
                                t.copy(
                                    clips =
                                        t.clips.map {
                                            if (it.id ==
                                                ClipId("a")
                                            ) {
                                                (it as com.itsluminous.clearmovie.domain.model.PhotoClip).copy(fit = Fit.FIT_BARS)
                                            } else {
                                                it
                                            }
                                        },
                                )
                            },
                    ),
                    preset,
                    mid,
                    pictureAspect = aspects::get,
                ).filterIsInstance<PlaceTouch.Picture>()
                .single()
        assertThat(fitted.fitH).isWithin(1e-9).of(fitted.window.h)
        // Turned a quarter, the square photo is still square; a wide one becomes tall: it covers the window by its width.
        val wide = mapOf(Fixtures.photo("a").media to 2.0)
        val turned =
            PlaceTouch
                .targetsAt(
                    base.rotate(ClipId("a")),
                    preset,
                    mid,
                    pictureAspect = wide::get,
                ).filterIsInstance<PlaceTouch.Picture>()
                .single()
        assertThat(turned.fitW).isWithin(1e-9).of(turned.window.w)
        assertThat(turned.fitH).isWithin(1e-9).of(turned.window.w * base.shape.aspect * 2.0)
        val flat = PlaceTouch.targetsAt(base, preset, mid, pictureAspect = wide::get).filterIsInstance<PlaceTouch.Picture>().single()
        // Unturned, 2:1 in a window wider than that: also by its width, but only a little taller than the window.
        assertThat(flat.fitH).isWithin(1e-9).of(flat.window.w * base.shape.aspect / 2.0)
        assertThat(turned.fitH).isGreaterThan(flat.fitH * 3)
    }

    @Test
    fun `a caption pinched grows its box and its words together, kept where a drag may take it`() {
        val window = NormRect(0.0, 0.0, 1.0, 1.0)
        val usual = CaptionStyle.DEFAULT_BOX
        val safe = CaptionPlaces.safeArea(window, usual)
        val from = NormRect(0.3, 0.3, 0.4, 0.1)
        val (bigger, size, _) = CaptionPlaces.pinched(from, 64, 1.5, 0.0, 0.0, safe, safe, usual)
        assertThat(size).isEqualTo(96)
        assertThat(bigger.w).isWithin(1e-3).of(0.6)
        assertThat(bigger.h).isWithin(1e-3).of(0.15)
        assertThat(bigger.x + bigger.w / 2).isWithin(1e-3).of(0.5)
        // No smaller than easy to read, no bigger than its room.
        assertThat(CaptionPlaces.pinched(from, 64, 0.1, 0.0, 0.0, safe, safe, usual).second).isEqualTo(CaptionPlaces.MIN_PINCH_PX)
        val (huge, hugeSize, _) = CaptionPlaces.pinched(from, 64, 10.0, 0.0, 0.0, safe, safe, usual)
        assertThat(huge.w).isAtMost(safe.w + 1e-4)
        assertThat(hugeSize).isLessThan(64 * 10)
        // Only moved: its size stays, inside the safe area.
        val (moved, same, _) = CaptionPlaces.pinched(from, 64, 1.0, 5.0, 0.0, safe, safe, usual)
        assertThat(same).isEqualTo(64)
        assertThat(moved.x + moved.w).isWithin(1e-4).of(safe.x + safe.w)
    }

    @Test
    fun `a picture's and a frame's place edits share one merge key per item, apart from a picture in picture's`() {
        assertThat(placeMergeKey(ClipId("a"))).isEqualTo(placeMergeKey(ClipId("a")))
        assertThat(placeMergeKey(ClipId("a"))).isNotEqualTo(placeMergeKey(ClipId("b")))
        assertThat(placeMergeKey(ClipId("a"))).isNotEqualTo(pipMergeKey(ClipId("a")))
    }

    @Test
    fun `a row under the photos and videos offers nothing, but for an item side by side`() {
        val rich = Fixtures.richProject(pipSideBySide = false)
        // In the rich project the picture-in-picture row is drawn under the photos and videos.
        assertThat(PlaceTouch.targetsAt(rich, preset, 9_000).none { it.clipId == ClipId("pip1") }).isTrue()
        val top = rich.stack(TrackId("pip"), StackMove.TO_TOP)
        assertThat(PlaceTouch.targetsAt(top, preset, 9_000).first().clipId).isEqualTo(ClipId("pip1"))
        // On a Two pictures row (cm-split-screen) the photos and videos leave it its part, so it is offered there too.
        val shared = PlaceTouch.targetsAt(Fixtures.richProject(), preset, 9_000).filterIsInstance<PlaceTouch.Pip>()
        assertThat(shared.single().clipId).isEqualTo(ClipId("pip1"))
        assertThat(shared.single().pip.split).isNotNull()
    }

    /** [base] with photo a [fit] and turned a quarter, zoomed by [view], and a Two pictures item from [fromMs] for [ms]. */
    private fun sideBySide(
        fromMs: Long,
        ms: Long = 1000,
        view: PictureView = PictureView(1.5, Spot(0.2, 0.7)),
        fit: Fit = Fit.FIT_BLUR,
    ): Project =
        base
            .setFit(ClipId("a"), fit)
            .rotate(ClipId("a"))
            .setView(ClipId("a"), view)
            .addSideBySideRow(TrackId("side"))
            .addToTrack(TrackId("side"), Fixtures.photo("s", ms, pip = PipPlacement.DEFAULT), fromMs, SequentialIds("k"))

    /** Where the export draws photo a at [ms] of [p]: its window placement there, and the whole picture's rectangle. */
    private fun exported(
        p: Project,
        ms: Long,
        photo: String = "a",
    ): Pair<Placement.Window, NormRect> {
        val (cw, ch) = p.shape.size(720)
        val segment =
            RenderPlanBuilder(preset)
                .build(p, shortSide = 720)
                .visual
                .filter { it.role == LayerRole.MAIN || it.role == LayerRole.MAIN_B }
                .flatMap { it.segments }
                .filterIsInstance<VisualSegment.Picture>()
                .single {
                    it.source == Source.Photo(Fixtures.media(photo)) && ms * 1000 >= it.startUs &&
                        ms * 1000 < it.startUs + it.durationUs
                }
        val placement = segment.placement as Placement.Window
        // The photo is 4:3, unturned.
        val g = PlacementGeometry.of(placement, 400, 300, cw, ch)
        val w = g.content.w / g.source.w
        val h = g.content.h / g.source.h
        return placement to NormRect(g.content.x - g.source.x * w, g.content.y - g.source.y * h, w, h)
    }

    @Test
    fun `while a Two pictures item plays, the photo on the main row is held in its own part exactly as the export draws it`() {
        val side = sideBySide(slot.startMs + 400)
        val aspect = side.shape.size(720).let { (w, h) -> w.toDouble() / h }
        for (ms in listOf(slot.startMs + 200, slot.startMs + 900, slot.startMs + 1800)) {
            val (placement, drawn) = exported(side, ms)
            val t = PlaceTouch.targetsAt(side, preset, ms, aspect) { 4.0 / 3 }.filterIsInstance<PlaceTouch.Picture>().single()
            assertWithMessage("window at $ms").that(t.window).isEqualTo(placement.rect)
            for ((name, got, want) in listOf(
                Triple("x", t.shown.x, drawn.x),
                Triple("y", t.shown.y, drawn.y),
                Triple("w", t.shown.w, drawn.w),
                Triple("h", t.shown.h, drawn.h),
            )) {
                assertWithMessage("$name at $ms").that(got).isWithin(1e-6).of(want)
            }
        }
        // In its part it is cropped to fill, whatever its own fit; in its whole window, fitted with blur.
        assertThat(exported(side, slot.startMs + 900).first.fit).isEqualTo(Fit.FILL_CROP)
        assertThat(exported(side, slot.startMs + 200).first.fit).isEqualTo(Fit.FIT_BLUR)
        // The item's own part is held as a picture in picture with its line.
        val item = PlaceTouch.targetsAt(side, preset, slot.startMs + 900).filterIsInstance<PlaceTouch.Pip>().single()
        assertThat(item.pip.split).isNotNull()
    }

    @Test
    fun `a sliver too short to be cut is held where the export draws it`() {
        // An item that starts 30 ms into the photo: the export draws that first sliver in the part too.
        val early = sideBySide(slot.startMs + 30)
        val aspect = early.shape.size(720).let { (w, h) -> w.toDouble() / h }
        val (placement, _) = exported(early, slot.startMs + 10)
        val t = PlaceTouch.targetsAt(early, preset, slot.startMs + 10, aspect) { 4.0 / 3 }.filterIsInstance<PlaceTouch.Picture>().single()
        assertThat(t.window).isEqualTo(placement.rect)
        assertThat(placement.rect).isNotEqualTo(pictureWindow(early, preset, slot.startMs, slot.endMs))
        // An item that ends 30 ms into photo b: the export never cuts b for that sliver, so b keeps its whole window.
        val b = base.mainLayout().single { it.clip.id == ClipId("b") }
        val late = sideBySide(b.startMs - 970)
        val (whole, _) = exported(late, b.startMs + 10, photo = "b")
        val held = PlaceTouch.targetsAt(late, preset, b.startMs + 10, aspect) { 4.0 / 3 }.filterIsInstance<PlaceTouch.Picture>().single()
        assertThat(held.window).isEqualTo(whole.rect)
        assertThat(whole.rect).isEqualTo(pictureWindow(late, preset, b.startMs, b.endMs))
    }

    @Test
    fun `a drag that cannot move a picture one way keeps its place that way, for its other window`() {
        // Cropped to fill its part at no zoom, the photo has room one way only there; its place the other way, set in its
        // whole window (never the middle, so keeping it shows), stays.
        val probe = sideBySide(slot.startMs + 400)
        val aspect = probe.shape.size(720).let { (w, h) -> w.toDouble() / h }

        fun held(p: Project) =
            PlaceTouch
                .targetsAt(p, preset, slot.startMs + 900, aspect) {
                    4.0 / 3
                }.filterIsInstance<PlaceTouch.Picture>()
                .single()
        val shape = held(probe)
        val noRoomX = kotlin.math.abs(shape.fitW - shape.window.w) < 1e-9
        val noRoomY = kotlin.math.abs(shape.fitH - shape.window.h) < 1e-9
        assertThat(noRoomX != noRoomY).isTrue()
        val kept = 0.1
        val side = sideBySide(slot.startMs + 400, view = PictureView(1.0, Spot(if (noRoomX) kept else 0.5, if (noRoomY) kept else 0.5)))
        val (moved, _) = PlaceTouch.viewed(held(side), 0.05, 0.05, 1.0, 0.0, 0.0)
        assertThat(if (noRoomX) moved.spot.x else moved.spot.y).isEqualTo(kept)
        // The way it can move follows the finger.
        assertThat(if (noRoomX) moved.spot.y else moved.spot.x).isNotEqualTo(0.5)
    }
}
