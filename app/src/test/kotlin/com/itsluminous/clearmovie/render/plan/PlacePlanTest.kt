package com.itsluminous.clearmovie.render.plan

import com.google.common.truth.Truth.assertThat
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
import com.itsluminous.clearmovie.domain.model.addSideBySideRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.domain.model.rotate
import com.itsluminous.clearmovie.domain.model.setFit
import com.itsluminous.clearmovie.domain.model.setFramePlace
import com.itsluminous.clearmovie.domain.model.setPhotoDuration
import com.itsluminous.clearmovie.domain.model.setView
import com.itsluminous.clearmovie.ui.editor.withoutDrawing
import org.junit.Test

/** Frames moved or made smaller and photos or videos zoomed and moved, in the plan the preview and the export share (cm-place-others). */
class PlacePlanTest {
    private val preset = Fixtures.preset
    private val base: Project = Fixtures.presetProject().addToMain(listOf(Fixtures.photo("a"), Fixtures.photo("b")))
    private val frameId get() =
        base
            .byRole(PresetRole.FRAME)
            .clips
            .single()
            .id

    private fun plan(p: Project) = RenderPlanBuilder(preset).build(p, shortSide = 720)

    private fun RenderPlan.pictures(role: LayerRole) =
        visual.filter { it.role == role }.flatMap { it.segments }.filterIsInstance<VisualSegment.Picture>()

    @Test
    fun `a frame made smaller and moved is drawn there, and the photos under it go into its picture area with it`() {
        val place = FramePlace(0.5, Spot(1.0, 1.0))
        val placed = base.setFramePlace(frameId, place)
        val p = plan(placed)
        val frame = p.pictures(LayerRole.OVERLAY).first()
        val rect = (frame.placement as Placement.Box).rect
        assertThat(rect).isEqualTo(place.rectIn(NormRect.FULL))
        assertThat(rect.x + rect.w).isWithin(1e-9).of(1.0)
        // The photos' window is the frame's picture area, inside where the frame is drawn now.
        val window = (p.pictures(LayerRole.MAIN).first { it.source is Source.Photo }.placement as Placement.Window).rect
        val area = preset.frame!!.contentRect
        assertThat(window.x).isWithin(1e-9).of(rect.x + area.x * rect.w)
        assertThat(window.w).isWithin(1e-9).of(area.w * rect.w)
        assertThat(window.y).isWithin(1e-9).of(rect.y + area.y * rect.h)
        // The window photos fall back to (an item under the frame for less than half its time) moves too; the one
        // captions keep to stays where the frame usually is.
        assertThat(frameWindow(placed, preset, placed = true)).isEqualTo(window)
        assertThat(frameWindow(placed, preset)).isEqualTo(frameWindow(base, preset))
        // Not placed, it is drawn over the whole canvas as before.
        assertThat(plan(base).pictures(LayerRole.OVERLAY).first().placement).isEqualTo(Placement.FullFrame)
    }

    @Test
    fun `a photo's zoom and place go with its window placement, and none is the plain fill or fit`() {
        val view = PictureView(2.0, Spot(0.0, 0.25))
        val p = plan(base.setView(ClipId("a"), view))
        val placements = p.pictures(LayerRole.MAIN).filter { it.source is Source.Photo }.map { it.placement as Placement.Window }
        assertThat(placements.map { it.view }).containsExactly(view, null).inOrder()
        assertThat(plan(base).pictures(LayerRole.MAIN).filter { it.source is Source.Photo }.map { (it.placement as Placement.Window).view })
            .containsExactly(null, null)
    }

    @Test
    fun `a frame moved or a photo zoomed differs only in drawing, so the players carry on`() {
        fun schedule(p: Project) = PreviewSchedule.of(plan(p))
        val zoomed = base.setView(ClipId("a"), PictureView(1.5, Spot(0.3, 0.7)))
        val moved = base.setFramePlace(frameId, FramePlace(0.6, Spot(0.0, 0.0)))
        assertThat(schedule(zoomed)).isNotEqualTo(schedule(base))
        assertThat(schedule(zoomed).differsOnlyInDrawing(schedule(base))).isTrue()
        assertThat(schedule(moved)).isNotEqualTo(schedule(base))
        assertThat(schedule(moved).differsOnlyInDrawing(schedule(base))).isTrue()
        assertThat(zoomed.withoutDrawing()).isEqualTo(base.withoutDrawing())
        assertThat(moved.withoutDrawing()).isEqualTo(base.withoutDrawing())
        // What the players show still reloads: a turn, a length.
        assertThat(schedule(zoomed.rotate(ClipId("a"))).differsOnlyInDrawing(schedule(zoomed))).isFalse()
        assertThat(schedule(moved.setPhotoDuration(ClipId("a"), 5000)).differsOnlyInDrawing(schedule(moved))).isFalse()
    }

    @Test
    fun `a zoomed photo keeps its zoom and place in its own part while a Two pictures item plays`() {
        // cm-split-screen with cm-place-others: the photo is cropped to fill its part, then zoomed and moved there.
        val view = PictureView(2.0, Spot(0.0, 0.25))
        val a = base.mainLayout().single { it.clip.id == ClipId("a") }
        val side =
            base
                .setView(ClipId("a"), view)
                .addSideBySideRow(TrackId("side"))
                .addToTrack(TrackId("side"), Fixtures.photo("s", 1000, pip = PipPlacement.DEFAULT), a.startMs + 500, SequentialIds("k"))
        val pieces = plan(side).pictures(LayerRole.MAIN).filter { it.source == Source.Photo(Fixtures.media("a")) }
        val whole = (pieces.first().placement as Placement.Window).rect
        val shared = pieces.map { it.placement as Placement.Window }.filter { it.rect != whole }
        assertThat(pieces.size).isAtLeast(2)
        assertThat(shared).isNotEmpty()
        assertThat(shared.all { it.view == view && it.fit == Fit.FILL_CROP }).isTrue()
        assertThat(pieces.map { (it.placement as Placement.Window).view }.toSet()).containsExactly(view)
        // Its part is the main row's share of the stretch, and it is drawn cropped to fill there whatever its own fit.
        val span = sideBySideSpans(side, plan(side).durationUs) { pictureWindow(side, preset, it.startMs, it.endMs) }.single()
        assertThat(shared.map { it.rect }.toSet()).containsExactly(span.mainRect)
        val blurred =
            plan(side.setFit(ClipId("a"), Fit.FIT_BLUR)).pictures(LayerRole.MAIN).filter {
                it.source ==
                    Source.Photo(Fixtures.media("a"))
            }
        assertThat(
            blurred.map { (it.placement as Placement.Window).fit },
        ).containsExactly(Fit.FIT_BLUR, Fit.FILL_CROP, Fit.FIT_BLUR).inOrder()
    }
}
