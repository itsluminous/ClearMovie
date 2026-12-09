package com.itsluminous.clearmovie.render.plan

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Anim
import com.itsluminous.clearmovie.domain.model.AnimKind
import com.itsluminous.clearmovie.domain.model.AnimSlot
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MainClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.PipShape
import com.itsluminous.clearmovie.domain.model.PresetMedia
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.Rotation
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.SplitSide
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.Transition
import com.itsluminous.clearmovie.domain.model.TransitionKind
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addSideBySideRow
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.domain.model.bringToTop
import com.itsluminous.clearmovie.domain.model.sendToBottom
import com.itsluminous.clearmovie.domain.model.setAnimation
import com.itsluminous.clearmovie.domain.model.setPip
import com.itsluminous.clearmovie.domain.model.setTrackEnabled
import com.itsluminous.clearmovie.domain.model.setTransition
import org.junit.Test

/**
 * Two pictures side by side in the plan (cm-split-screen): while a side-by-side picture in picture plays, the main
 * row's photos and videos are drawn in the rest of the frame window, filled and cropped round their middle, and the
 * item in its part, with no border; before and after it, and under the preset's intro, everything is as before.
 */
class SideBySidePlanTest {
    private fun video(
        id: String,
        ms: Long = 4000,
        fit: Fit = Fit.FIT_BLUR,
    ) = VideoClip(ClipId(id), Fixtures.media(id), sourceDurationMs = ms, fit = fit)

    private val split = SideBySide(SplitSide.RIGHT, 0.4)

    /** MAIN: a then b, 4 s each; a side-by-side video p from [startMs] for [ms], on a row of its own. */
    private fun project(
        startMs: Long = 1000,
        ms: Long = 4000,
        side: SideBySide? = split,
        vararg main: MainClip = arrayOf(video("a"), video("b")),
    ): Project {
        val ids = SequentialIds("s")
        return Fixtures
            .blankWith(*main, ids = ids)
            .addTimedClip(
                VideoClip(
                    ClipId("p"),
                    Fixtures.media("p"),
                    ms,
                    startMs = startMs,
                    fit = Fit.FIT_BARS,
                    pip = PipPlacement(sideBySide = side),
                ),
                ids = ids,
            )
    }

    private fun RenderPlan.pictures(role: LayerRole) =
        visual.filter { it.role == role }.flatMap { it.segments.filterIsInstance<VisualSegment.Picture>() }

    private fun RenderPlan.assertGapFree() {
        for (layer in visual) {
            var t = 0L
            for (s in layer.segments) {
                assertThat(s.startUs).isEqualTo(t)
                assertThat(s.durationUs).isGreaterThan(0L)
                t = s.endUs
            }
            assertThat(t).isEqualTo(durationUs)
        }
    }

    private val mine = split.ownRect(NormRect.FULL)
    private val theirs = split.otherRect(NormRect.FULL)

    @Test
    fun `while it plays the main row is in the other part, cropped, and whole again once it ends`() {
        val plan = RenderPlanBuilder().build(project())
        plan.assertGapFree()
        val main = plan.pictures(LayerRole.MAIN)
        assertThat(main.map { it.startUs to it.endUs })
            .containsExactly(0L to 1_000_000L, 1_000_000L to 4_000_000L, 4_000_000L to 5_000_000L, 5_000_000L to 8_000_000L)
            .inOrder()
        assertThat(main.map { it.placement })
            .containsExactly(
                Placement.Window(NormRect.FULL, Fit.FIT_BLUR),
                Placement.Window(theirs, Fit.FILL_CROP),
                Placement.Window(theirs, Fit.FILL_CROP),
                Placement.Window(NormRect.FULL, Fit.FIT_BLUR),
            ).inOrder()
        // A video cut where the item starts plays on from the same place in its file and in its clip.
        val cut = main[1]
        assertThat((cut.source as Source.Video).clipStartUs).isEqualTo(1_000_000L)
        assertThat(cut.clipOffsetUs).isEqualTo(1_000_000L)
        assertThat((main[3].source as Source.Video).clipStartUs).isEqualTo(1_000_000L)
        // The item fills its own part, cropped, with no border, whatever its own fit.
        val p = plan.pictures(LayerRole.VISUAL).single()
        assertThat(p.placement).isEqualTo(Placement.Pip(mine, Rotation.R0, Fit.FILL_CROP, border = false))
        assertThat(p.startUs to p.endUs).isEqualTo(1_000_000L to 5_000_000L)
    }

    @Test
    fun `a shaped item on a Two pictures row fills its part with no shape, its shape kept for later`() {
        // cm-pip-shapes: the rich project's Two pictures item has a cloud waiting, held portrait.
        val project = Fixtures.richProject()
        val pip = (project.requireClip(ClipId("pip1")) as com.itsluminous.clearmovie.domain.model.MediaClip).pip!!
        assertThat(pip.shape).isEqualTo(PipShape.CLOUD)
        assertThat(pip.sideBySide).isNotNull()
        val pieces =
            RenderPlanBuilder(Fixtures.preset)
                .build(project)
                .visual
                .first { it.trackId == TrackId("pip") }
                .segments
                .filterIsInstance<VisualSegment.Picture>()
        assertThat(pieces).isNotEmpty()
        for (piece in pieces) {
            val placement = piece.placement as Placement.Pip
            assertThat(placement.border).isFalse()
            assertThat(placement.shape).isEqualTo(PipShape.RECTANGLE)
        }
        // Shaped placements side by side cannot be made at all.
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            Placement.Pip(NormRect.FULL, border = false, shape = PipShape.CIRCLE)
        }
        // Back to a small picture, the same item is a cloud again.
        val moved = Fixtures.richProject(pipSideBySide = false)
        val placed =
            RenderPlanBuilder(Fixtures.preset)
                .build(moved)
                .visual
                .first { it.trackId == TrackId("pip") }
                .segments
                .filterIsInstance<VisualSegment.Picture>()
                .single()
                .placement as Placement.Pip
        assertThat(placed.shape).isEqualTo(PipShape.CLOUD)
        assertThat(placed.border).isTrue()
    }

    @Test
    fun `a small picture in picture leaves the main row whole and keeps its fit and border`() {
        val plan = RenderPlanBuilder().build(project(side = null))
        assertThat(
            plan.pictures(LayerRole.MAIN).map { it.placement }.distinct(),
        ).containsExactly(Placement.Window(NormRect.FULL, Fit.FIT_BLUR))
        val p = plan.pictures(LayerRole.VISUAL).single().placement as Placement.Pip
        assertThat(p.border).isTrue()
        assertThat(p.fit).isEqualTo(Fit.FIT_BARS)
    }

    @Test
    fun `an item that runs past the video's end is cut with it, the main row's last item halved to the end`() {
        val plan = RenderPlanBuilder().build(project(startMs = 6000, ms = 9000))
        plan.assertGapFree()
        val main = plan.pictures(LayerRole.MAIN)
        assertThat(main.last().startUs to main.last().endUs).isEqualTo(6_000_000L to 8_000_000L)
        assertThat((main.last().placement as Placement.Window).rect).isEqualTo(theirs)
        assertThat(plan.pictures(LayerRole.VISUAL).single().endUs).isEqualTo(8_000_000L)
    }

    @Test
    fun `no sliver is cut off an item, a start or end within 50 ms of its edge moves to the edge`() {
        // p starts 20 ms after a does and ends 30 ms before b does.
        val plan = RenderPlanBuilder().build(project(startMs = 20, ms = 7950))
        plan.assertGapFree()
        val main = plan.pictures(LayerRole.MAIN)
        assertThat(main.map { it.startUs to it.endUs }).containsExactly(0L to 4_000_000L, 4_000_000L to 8_000_000L).inOrder()
        assertThat(main.map { (it.placement as Placement.Window).rect }.distinct()).containsExactly(theirs)
        // Inside an item too: a 40 ms stretch between two shared ones shares with them, and one 30 ms long is not cut.
        val whole = RenderPlanBuilder().build(project(side = null)).pictures(LayerRole.MAIN).first()
        val pieces = halvedBy(whole, 0, listOf(SideBySideSpan(1_000_000, 2_000_000, theirs), SideBySideSpan(2_040_000, 3_000_000, theirs)))
        assertThat(pieces.map { it.startUs to it.durationUs })
            .containsExactly(
                0L to 1_000_000L,
                1_000_000L to 2_000_000L,
                3_000_000L to 1_000_000L,
            ).inOrder()
        assertThat(pieces.map { (it.placement as Placement.Window).rect }).containsExactly(NormRect.FULL, theirs, NormRect.FULL).inOrder()
        assertThat(halvedBy(whole, 0, listOf(SideBySideSpan(2_000_000, 2_030_000, theirs)))).containsExactly(whole)
        assertThat(halvedBy(whole.copy(placement = Placement.FullFrame), 0, listOf(SideBySideSpan(0, 4_000_000, theirs)))).hasSize(1)
    }

    @Test
    fun `where two play at once, the one drawn on top decides, and a row switched off or below the photos counts as drawn`() {
        val ids = SequentialIds("t")
        val top = SideBySide(SplitSide.TOP, 0.3)
        var p =
            Fixtures
                .blankWith(video("a", 8000), ids = ids)
                .addTimedClip(
                    VideoClip(ClipId("p"), Fixtures.media("p"), 4000, startMs = 1000, pip = PipPlacement(sideBySide = split)),
                    ids = ids,
                ).addSideBySideRow(TrackId("upper"))
                .addToTrack(
                    TrackId("upper"),
                    VideoClip(ClipId("q"), Fixtures.media("q"), 4000, pip = PipPlacement(sideBySide = top)),
                    3000,
                    ids,
                ).bringToTop(TrackId("upper"))
        val upper = top.otherRect(NormRect.FULL)
        val rects = { pr: Project ->
            RenderPlanBuilder().build(pr).pictures(LayerRole.MAIN).map { it.startUs to (it.placement as Placement.Window).rect }
        }
        assertThat(rects(p))
            .containsExactly(0L to NormRect.FULL, 1_000_000L to theirs, 3_000_000L to upper, 7_000_000L to NormRect.FULL)
            .inOrder()
        // The upper row switched off: only p shares the picture.
        p = p.setTrackEnabled(TrackId("upper"), false)
        assertThat(rects(p)).containsExactly(0L to NormRect.FULL, 1_000_000L to theirs, 5_000_000L to NormRect.FULL).inOrder()
        // Drawn under the photos and videos, p still has its part: the photos and videos leave it to it.
        val under = p.sendToBottom(p.trackOf(ClipId("p"))!!.id)
        assertThat(rects(under)).isEqualTo(rects(p))
    }

    @Test
    fun `under the item on top, another one is drawn in that one's part, so neither covers the main row`() {
        val ids = SequentialIds("u")
        val top = SideBySide(SplitSide.LEFT, 0.3)
        val p =
            Fixtures
                .blankWith(video("a", 8000), ids = ids)
                .addTimedClip(
                    VideoClip(ClipId("p"), Fixtures.media("p"), 4000, startMs = 1000, pip = PipPlacement(sideBySide = split)),
                    ids = ids,
                ).addSideBySideRow(TrackId("upper"))
                .addToTrack(
                    TrackId("upper"),
                    VideoClip(ClipId("q"), Fixtures.media("q"), 2000, pip = PipPlacement(sideBySide = top)),
                    2000,
                    ids,
                ).bringToTop(TrackId("upper"))
        val plan = RenderPlanBuilder().build(p)
        plan.assertGapFree()
        val lower =
            plan.visual
                .filter { it.role == LayerRole.VISUAL }
                .flatMap { it.segments.filterIsInstance<VisualSegment.Picture>() }
                .filter { (it.source as Source.Video).media == Fixtures.media("p") }
        assertThat(lower.map { it.startUs to (it.placement as Placement.Pip).rect })
            .containsExactly(1_000_000L to mine, 2_000_000L to top.ownRect(NormRect.FULL), 4_000_000L to mine)
            .inOrder()
        // Each piece plays on in its file where the one before stopped.
        assertThat(lower.map { (it.source as Source.Video).clipStartUs }).containsExactly(0L, 1_000_000L, 3_000_000L).inOrder()
    }

    @Test
    fun `two neighbours made to share alike still cut the main row as before, so the preview does not reload`() {
        val ids = SequentialIds("n")
        val a =
            Fixtures
                .blankWith(video("a", 8000), ids = ids)
                .addTimedClip(
                    VideoClip(ClipId("p"), Fixtures.media("p"), 2000, startMs = 1000, pip = PipPlacement(sideBySide = split)),
                    ids = ids,
                ).addTimedClip(
                    VideoClip(
                        ClipId("q"),
                        Fixtures.media("q"),
                        2000,
                        startMs = 3000,
                        pip = PipPlacement(sideBySide = split.copy(share = 0.6)),
                    ),
                    ids = ids,
                )
        val b = a.setPip(ClipId("q"), PipPlacement(sideBySide = split))
        val sa = PreviewSchedule.of(RenderPlanBuilder().build(a))
        val sb = PreviewSchedule.of(RenderPlanBuilder().build(b))
        assertThat(sb.main.map { it.startUs }).isEqualTo(sa.main.map { it.startUs })
        assertThat(sb.differsOnlyInDrawing(sa)).isTrue()
    }

    @Test
    fun `in the preset's frame the window is shared, and the intro stays whole under the item`() {
        val ids = SequentialIds("x")
        val preset = Fixtures.preset
        val project =
            ProjectFactory
                .fromPreset(ProjectId("p"), preset, PresetMedia(introMs = 2000, frameMs = 4000, endingMs = 3000), ids)
                .addToMain(listOf(PhotoClip(ClipId("a"), Fixtures.media("a"), 3000, rotation = Rotation.R90)), ids = ids)
                .addTimedClip(
                    PhotoClip(ClipId("p"), Fixtures.media("p"), 2000, startMs = 1000, pip = PipPlacement(sideBySide = split)),
                    ids = ids,
                )
        val plan = RenderPlanBuilder(preset).build(project)
        plan.assertGapFree()
        val window = frameWindow(project, preset)
        val main = (plan.pictures(LayerRole.MAIN) + plan.pictures(LayerRole.MAIN_B)).sortedBy { it.startUs }
        // The intro (0 to 2 s) is the preset's own and full frame throughout; the photo shares the window until 3 s.
        assertThat(main.first().placement).isEqualTo(Placement.FullFrame)
        val photo = main.filter { it.source is Source.Photo }
        assertThat(photo.first().placement).isEqualTo(Placement.Window(split.otherRect(window), Fit.FILL_CROP, Rotation.R90))
        assertThat(photo.last().placement).isEqualTo(Placement.Window(window, Fit.FILL_CROP, Rotation.R90))
        assertThat((plan.pictures(LayerRole.VISUAL).single().placement as Placement.Pip).rect).isEqualTo(split.ownRect(window))
    }

    @Test
    fun `an animation and a transition run on across the cut, each piece moving in its own part`() {
        val ids = SequentialIds("m")
        val project =
            Fixtures
                .blankWith(video("a"), video("b"), ids = ids)
                .setTransition(ClipId("a"), Transition(TransitionKind.CROSSFADE, 1000))
                .setAnimation(ClipId("b"), AnimSlot.END, Anim(AnimKind.FADE_OUT, 700))
                .addTimedClip(
                    VideoClip(ClipId("p"), Fixtures.media("p"), 3000, startMs = 2000, pip = PipPlacement(sideBySide = split)),
                    ids = ids,
                )
        val plan = RenderPlanBuilder().build(project)
        plan.assertGapFree()
        // b (lane B) starts at 3 s under the transition, inside p's 2 to 5 s: its first piece shares the window.
        val b = plan.pictures(LayerRole.MAIN_B).filter { (it.source as? Source.Video)?.media == Fixtures.media("b") }
        assertThat(b.map { it.startUs }).containsExactly(3_000_000L, 5_000_000L).inOrder()
        assertThat(b.map { it.clipOffsetUs }).containsExactly(0L, 2_000_000L).inOrder()
        assertThat(b.map { it.motion?.rect }).containsExactly(theirs, NormRect.FULL).inOrder()
        assertThat(b.first().motion?.transitionIn).isNotNull()
        assertThat(b.map { it.motion?.end }.distinct()).containsExactly(Anim(AnimKind.FADE_OUT, 700))
        // a's end is under the transition too, and cut at 2 s.
        val a = plan.pictures(LayerRole.MAIN)
        assertThat(a.map { it.startUs to (it.placement as Placement.Window).rect })
            .containsExactly(
                0L to NormRect.FULL,
                2_000_000L to theirs,
            ).inOrder()
    }

    @Test
    fun `the line moved changes only where things are drawn, and the preview takes it without reloading`() {
        val before = project()
        val after = before.setPip(ClipId("p"), PipPlacement(sideBySide = split.copy(share = 0.65)))
        val a = PreviewSchedule.of(RenderPlanBuilder().build(before))
        val b = PreviewSchedule.of(RenderPlanBuilder().build(after))
        assertThat(a).isNotEqualTo(b)
        assertThat(b.differsOnlyInDrawing(a)).isTrue()
        // Turned on or off, the main row is cut in other places: the players load again.
        val small = PreviewSchedule.of(RenderPlanBuilder().build(project(side = null)))
        assertThat(small.differsOnlyInDrawing(a)).isFalse()
        assertThat(a.differsOnlyInDrawing(small)).isFalse()
        // The schedule's MAIN entries follow the plan's pieces, each with its own place.
        assertThat(
            a.main.map { (it.placement as Placement.Window).rect },
        ).containsExactly(NormRect.FULL, theirs, theirs, NormRect.FULL).inOrder()
    }
}
