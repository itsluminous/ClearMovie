package com.itsluminous.clearmovie.render.plan

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.Speed
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoiceOver
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.WordsSource
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.setSpeed
import com.itsluminous.clearmovie.domain.model.setVoiceOver
import com.itsluminous.clearmovie.domain.model.setVolume
import com.itsluminous.clearmovie.domain.model.splitClip
import com.itsluminous.clearmovie.domain.model.trimVideo
import org.junit.Test
import kotlin.math.abs

/**
 * The two parts of a split play as one sound in the plan (cm-split-all-audio-video): the export decoded each part
 * as an item of its own, and the second started about 30 ms late, so every cut had a gap. A sound that carries on
 * from the one before is joined to it, with the same gain at every moment as the whole item had.
 */
class SplitSoundPlanTest {
    private val ids = SequentialIds("q")

    private fun project(): Project =
        ProjectFactory
            .blank(ProjectId("p"), ids)
            .addToMain(
                listOf(
                    VideoClip(ClipId("mv"), Fixtures.media("mv"), sourceDurationMs = 4_000),
                    PhotoClip(ClipId("ph"), Fixtures.media("ph"), 8_000),
                ),
                ids = ids,
            ).addTimedClip(
                VideoClip(ClipId("pv"), Fixtures.media("pv"), sourceDurationMs = 6_000, startMs = 1_000, pip = PipPlacement.DEFAULT),
                ids = ids,
            ).addTimedClip(
                AudioClip(
                    ClipId("m"),
                    Fixtures.media("m"),
                    0,
                    9_000,
                    sourceDurationMs = 12_000,
                    trimStartMs = 1_000,
                    trimEndMs = 10_000,
                    fadeInMs = 800,
                    fadeOutMs = 1_200,
                ),
                AudioRole.MUSIC,
                ids,
            ).addTimedClip(AudioClip(ClipId("v"), Fixtures.media("v"), 6_000, 3_000, sourceDurationMs = 3_000), AudioRole.VOICE, ids)

    private fun Project.splitAll(): Project =
        splitClip(ClipId("mv"), 1_500, ClipId("mv2"))
            .splitClip(ClipId("pv"), 2_500, ClipId("pv2"))
            .splitClip(ClipId("m"), 5_000, ClipId("m2"))
            .splitClip(ClipId("v"), 1_200, ClipId("v2"))

    private fun sounds(
        plan: RenderPlan,
        track: TrackId,
    ) = plan.audio.filter { it.trackId == track }.flatMap { it.segments.filterIsInstance<AudioSegment.Sound>() }

    @Test
    fun `each split sound plays as the one it was, with the same gain all through`() {
        val whole = project()
        val split = whole.splitAll()
        val builder = RenderPlanBuilder(null)
        val a = builder.build(whole)
        val b = builder.build(split)
        for (id in listOf("mv", "pv", "m", "v")) {
            val track = whole.trackOf(ClipId(id))!!.id
            val before = sounds(a, track)
            val after = sounds(b, track)
            assertThat(after.map { listOf(it.startUs, it.durationUs, it.clipStartUs, it.clipEndUs) })
                .isEqualTo(before.map { listOf(it.startUs, it.durationUs, it.clipStartUs, it.clipEndUs) })
            for ((x, y) in before.zip(after)) {
                var t = 0L
                while (t <= x.durationUs) {
                    assertThat(abs(x.gain.dbAt(t) - y.gain.dbAt(t))).isLessThan(1e-6)
                    t += 50_000
                }
            }
        }
        // The preview reads the MAIN video's second part's gain from the joined sound.
        val first = PreviewSchedule.of(a).main.single { it.startUs == 0L }
        val second = PreviewSchedule.of(b).main.single { it.startUs == 1_500_000L }
        assertThat(second.gain).isNotNull()
        for (t in listOf(0L, 500_000L, 2_000_000L)) {
            assertThat(second.gain!!.dbAt(t)).isWithin(1e-6).of(first.gain!!.dbAt(1_500_000L + t))
        }
    }

    @Test
    fun `a part turned down still plays as one sound, reaching its level over 10 ms, and a part that no longer carries on is its own`() {
        val split = project().splitAll()
        val builder = RenderPlanBuilder(null)
        // A part turned down keeps one item with a step in its gain at the cut.
        val row = split.trackOf(ClipId("m"))!!.id
        val same = sounds(builder.build(split), row).single()
        val music = sounds(builder.build(split.setVolume(ClipId("m2"), -12.0)), row)
        assertThat(music).hasSize(1)
        assertThat(music.single().gain.dbAt(4_000_000)).isWithin(1e-6).of(same.gain.dbAt(4_000_000))
        assertThat(music.single().gain.dbAt(6_000_000)).isWithin(1e-6).of(same.gain.dbAt(6_000_000) - 12.0)
        // The cut is at 5 s: no sample-instant step (it would click), 10 ms to the new level instead.
        val atCut = music.single().gain.dbAt(5_000_000)
        val halfway = music.single().gain.dbAt(5_005_000)
        val after = music.single().gain.dbAt(5_010_000)
        assertThat(atCut).isWithin(1e-6).of(same.gain.dbAt(5_000_000))
        assertThat(after).isWithin(1e-6).of(same.gain.dbAt(5_010_000) - 12.0)
        assertThat(halfway).isWithin(0.5).of((atCut + after) / 2)
        // A part trimmed so it no longer starts where the first stopped is its own item.
        val trimmed = builder.build(split.trimVideo(ClipId("pv2"), 3_000, 6_000))
        assertThat(sounds(trimmed, split.trackOf(ClipId("pv"))!!.id)).hasSize(2)
        // At another speed too.
        val fast = builder.build(split.setSpeed(ClipId("mv2"), Speed.X2))
        assertThat(sounds(fast, split.main.id).filter { it.media == Fixtures.media("mv") }).hasSize(2)
    }

    @Test
    fun `a video split at another speed and a voiced voice item still play as one sound each`() {
        val voiced =
            project().setVoiceOver(
                ClipId("v"),
                VoiceOver(VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH, WordsSource.SPOKEN, listOf(VoicePhrase(0, "Hello")), made),
            )
        val slow = voiced.trimVideo(ClipId("mv"), 0, 3_000).setSpeed(ClipId("mv"), Speed.X1_5)
        val builder = RenderPlanBuilder(null)
        // 3 s of file at 1.5x is 2 s; cut 1.001 s in, which the model rounds to a whole step of the speed.
        val split = slow.splitClip(ClipId("mv"), 1_001, ClipId("mv2")).splitClip(ClipId("v"), 1_200, ClipId("v2"))
        val before = builder.build(slow)
        val after = builder.build(split)
        for (track in listOf(slow.main.id, slow.trackOf(ClipId("v"))!!.id)) {
            val x = sounds(before, track).first()
            val y = sounds(after, track).first()
            assertThat(listOf(y.startUs, y.durationUs, y.clipStartUs, y.clipEndUs, y.speed))
                .isEqualTo(listOf(x.startUs, x.durationUs, x.clipStartUs, x.clipEndUs, x.speed))
            assertThat(y.media).isEqualTo(x.media)
        }
        assertThat(sounds(after, slow.trackOf(ClipId("v"))!!.id).single().media).isEqualTo(made)
    }

    private val made =
        com.itsluminous.clearmovie.domain.model.MediaRef.Copied(
            com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
                .nameFor("made1234made5678"),
        )
}
