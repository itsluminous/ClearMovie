package com.itsluminous.clearmovie.render.plan

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.Fixtures.assertValid
import com.itsluminous.clearmovie.domain.model.Fixtures.byRole
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.Rotation
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.Speed
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rotate
import com.itsluminous.clearmovie.domain.model.setFrameLook
import com.itsluminous.clearmovie.domain.model.setFrameLoop
import com.itsluminous.clearmovie.domain.model.setFrameSpeed
import com.itsluminous.clearmovie.domain.model.setTrackEnabled
import com.itsluminous.clearmovie.domain.model.splitClip
import com.itsluminous.clearmovie.domain.model.trimFrame
import com.itsluminous.clearmovie.domain.waveform.Peaks
import com.itsluminous.clearmovie.domain.waveform.SoundShape
import com.itsluminous.clearmovie.domain.waveform.WaveformPlan
import org.junit.Test

/**
 * A frame's video controls in the plan (cm-frame-item-controls): its picture and its sound come from the same copies
 * of its part, so they stay together through trim, split, speed and Loop; a quarter turn draws it whole at its
 * turned shape, its picture area turned with it.
 */
class FrameControlsPlanTest {
    private val ids = SequentialIds("fc")
    private val fr = ClipId("fr")

    /** The frame's sound at the music target, so it plays at its volume. */
    private val measured = LoudnessTable { if (it == Fixtures.media("fr")) RenderPlanBuilder.MUSIC_LUFS else null }

    /** Two 6 s photos, and a repeating frame from a 4 s file over 1..11 s. */
    private fun project(): Project =
        Fixtures
            .blankWith(Fixtures.photo("p1", 6000), Fixtures.photo("p2", 6000), ids = ids)
            .addTimedClip(OverlayClip(fr, Fixtures.media("fr"), 1000, 10_000, sourceDurationMs = 4000), ids = ids)
            .assertValid()

    private val Project.frameRow: TrackId get() = tracks.single { it.type == TrackType.OVERLAY }.id

    private fun RenderPlan.pictures(row: TrackId) = visual.single { it.trackId == row }.segments.filterIsInstance<VisualSegment.Picture>()

    private fun RenderPlan.sounds(row: TrackId) = audio.single { it.trackId == row }.segments.filterIsInstance<AudioSegment.Sound>()

    /**
     * Picture and sound play the same moment of the file at every moment of the video, at the same speed: checked at
     * the start, middle and last millisecond of every picture (the sound of two parts that carry on is one item).
     */
    private fun RenderPlan.assertInStep(row: TrackId) {
        val pictures = pictures(row)
        val sounds = sounds(row)
        assertThat(sounds.sumOf { it.durationUs }).isEqualTo(pictures.sumOf { it.durationUs })
        for (p in pictures) {
            val v = p.source as Source.Video
            for (t in listOf(p.startUs, p.startUs + p.durationUs / 2, p.endUs - 1000)) {
                val s = sounds.single { t >= it.startUs && t < it.endUs }
                assertThat(s.speed).isEqualTo(v.speed)
                val picture = v.clipStartUs + v.speed.sourceUs(t - p.startUs)
                val sound = s.clipStartUs + s.speed.sourceUs(t - s.startUs)
                assertWithMessage("file time at $t").that(sound).isEqualTo(picture)
            }
        }
    }

    @Test
    fun `trimmed and sped up, a repeating frame's picture and sound repeat its part together`() {
        val p = project().trimFrame(fr, 500, 2500).setFrameSpeed(fr, Speed.X2).assertValid()
        val plan = RenderPlanBuilder(null, measured).build(p)
        plan.assertInStep(p.frameRow)
        val pictures = plan.pictures(p.frameRow)
        // A 2 s part at 2x: a pass every second, ten of them over 10 s.
        assertThat(pictures).hasSize(10)
        assertThat(pictures.map { it.startUs }).isEqualTo((1..10).map { it * 1_000_000L })
        assertThat(pictures.all { (it.source as Source.Video).clipStartUs == 500_000L }).isTrue()
        assertThat(pictures.all { (it.source as Source.Video).clipEndUs == 2_500_000L }).isTrue()
        // Each join dips, as a repeating music item does.
        val sounds = plan.sounds(p.frameRow)
        assertThat(sounds[1].gain.dbAt(0)).isEqualTo(GainEnvelope.SILENT_DB)
    }

    @Test
    fun `a split repeating frame's second part carries on where the first stopped, picture and sound`() {
        val p = project().trimFrame(fr, 0, 3000).splitClip(fr, 4000, ClipId("fr2")).assertValid()
        val plan = RenderPlanBuilder(null, measured).build(p)
        plan.assertInStep(p.frameRow)
        val pictures = plan.pictures(p.frameRow)
        // First part: 1..5 s, a 3 s pass then 1 s of the next. Second: from 1 s into its part, at 5 s.
        val at5 = pictures.single { it.startUs == 5_000_000L }
        assertThat((at5.source as Source.Video).clipStartUs).isEqualTo(1_000_000)
        val before5 = pictures.last { it.startUs < 5_000_000L }
        assertThat((before5.source as Source.Video).clipStartUs + before5.durationUs).isEqualTo(1_000_000)
        // So the file plays on without a jump across the cut: the same file time either side of it.
    }

    @Test
    fun `a frame played once ends with its part, and its sound with it`() {
        val p =
            project()
                .setFrameLoop(fr, false)
                .trimFrame(fr, 1000, 3000)
                .setFrameSpeed(fr, Speed.X0_5)
                .assertValid()
        val plan = RenderPlanBuilder(null, measured).build(p)
        plan.assertInStep(p.frameRow)
        val picture = plan.pictures(p.frameRow).single()
        assertThat(picture.startUs to picture.durationUs).isEqualTo(1_000_000L to 4_000_000L)
        val source = picture.source as Source.Video
        assertThat(source.clipStartUs to source.clipEndUs).isEqualTo(1_000_000L to 3_000_000L)
        // A split part played once starts where it was in its part, and plays to the part's end.
        val split = project().splitClip(fr, 3000, ClipId("fr2")).setFrameLoop(ClipId("fr2"), false).assertValid()
        val splitPlan = RenderPlanBuilder(null, measured).build(split)
        splitPlan.assertInStep(split.frameRow)
        val tail = splitPlan.pictures(split.frameRow).single { it.startUs == 4_000_000L }
        assertThat(tail.durationUs).isEqualTo(1_000_000)
        assertThat((tail.source as Source.Video).clipStartUs).isEqualTo(3_000_000)
    }

    @Test
    fun `a frame turned a quarter is drawn whole at its turned shape, its picture area turned with it`() {
        val area = NormRect(0.1, 0.1, 0.5, 0.6)
        val p =
            project()
                .setFrameLook(fr, Fixtures.preset.frame!!.key, area)
                .rotate(fr)
                .assertValid()
        val plan = RenderPlanBuilder(null, measured).build(p)
        val placement = plan.pictures(p.frameRow).first().placement as Placement.Box
        assertThat(placement.rotation).isEqualTo(Rotation.R90)
        // A 16:9 frame on a 16:9 canvas, turned: 9:16, the canvas's full height, centred.
        val w = (9.0 / 16) / (16.0 / 9)
        assertThat(placement.rect.x).isWithin(1e-9).of((1 - w) / 2)
        assertThat(placement.rect.w).isWithin(1e-9).of(w)
        assertThat(placement.rect.h).isWithin(1e-9).of(1.0)
        // The area turned clockwise: its left edge becomes its top, in the turned frame's box.
        val window = pictureWindow(p, null, 1000, 11_000)
        val turned = NormRect(1 - area.y - area.h, area.x, area.h, area.w)
        assertThat(window.x).isWithin(1e-9).of(placement.rect.x + turned.x * placement.rect.w)
        assertThat(window.y).isWithin(1e-9).of(turned.y)
        assertThat(window.w).isWithin(1e-9).of(turned.w * placement.rect.w)
        assertThat(window.h).isWithin(1e-9).of(turned.h)
        // A half turn keeps its box, and an unturned frame is drawn as it always was.
        val half =
            RenderPlanBuilder(null, measured)
                .build(p.rotate(fr))
                .pictures(p.frameRow)
                .first()
                .placement as Placement.Box
        assertThat(half.rect).isEqualTo(NormRect.FULL)
        val plain = project()
        assertThat(
            RenderPlanBuilder(null, measured)
                .build(plain)
                .pictures(plain.frameRow)
                .first()
                .placement,
        ).isEqualTo(Placement.FullFrame)
        // Upright video, a frame turned: a landscape picture across the canvas's full width.
        assertThat(frameRect(NormRect.FULL, Rotation.R270, CanvasShape.PORTRAIT.aspect).w).isWithin(1e-9).of(1.0)
        assertThat(frameAreaOnCanvas(area, NormRect.FULL, Rotation.R0, 16.0 / 9)).isEqualTo(area)
    }

    @Test
    fun `the preset frame plays its own sound, and on while it is switched off`() {
        val ids = SequentialIds("ps")
        val p = Fixtures.presetProject(ids).addToMain(listOf(Fixtures.photo("a", 9000)), ids = ids).assertValid()
        val row = p.byRole(PresetRole.FRAME).id
        val plan = RenderPlanBuilder(Fixtures.preset).build(p)
        assertThat(plan.audio.single { it.trackId == row }.role).isEqualTo(AudioLayerRole.MUSIC)
        val off = RenderPlanBuilder(Fixtures.preset).build(p.setTrackEnabled(row, false))
        assertThat(off.visual.none { it.trackId == row }).isTrue()
        assertThat(off.audio.single { it.trackId == row }.segments).isEqualTo(plan.audio.single { it.trackId == row }.segments)
    }

    @Test
    fun `a frame's waveform follows its speed and where its part starts`() {
        // A file loud in its second second only.
        val peaks = Peaks(100_000, ByteArray(40) { if (it in 10 until 20) Peaks.quantize(-6.0) else Peaks.quantize(Peaks.SILENT_DB) })
        val shape = SoundShape(0, 4000, true, 0.0, 0, 0, Speed.X2, phaseMs = 1000)
        // From 1 s into its part at 2x: loud for the first half second of the item.
        assertThat(WaveformPlan.level(peaks, shape, 0, 4000, 100.0, 300.0)).isGreaterThan(0.5f)
        assertThat(WaveformPlan.level(peaks, shape, 0, 4000, 700.0, 900.0)).isEqualTo(0f)
        // Played once at 2x from its start: loud between 0.5 s and 1 s.
        val once = SoundShape(0, 4000, false, 0.0, 0, 0, Speed.X2)
        assertThat(WaveformPlan.level(peaks, once, 0, 2000, 600.0, 900.0)).isGreaterThan(0.5f)
        assertThat(WaveformPlan.level(peaks, once, 0, 2000, 100.0, 400.0)).isEqualTo(0f)
    }
}
