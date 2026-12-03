package com.itsluminous.clearmovie.render.plan

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.Fixtures.assertValid
import com.itsluminous.clearmovie.domain.model.Fixtures.byRole
import com.itsluminous.clearmovie.domain.model.Fixtures.withFrameMusicRow
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.PresetSlot
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectCodec
import com.itsluminous.clearmovie.domain.model.ProjectDecodeResult
import com.itsluminous.clearmovie.domain.model.ProjectMigrations
import com.itsluminous.clearmovie.domain.model.ResizeEdge
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.Track
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.resizeClip
import com.itsluminous.clearmovie.domain.model.setAudioFades
import com.itsluminous.clearmovie.domain.model.setTalkLowering
import com.itsluminous.clearmovie.domain.model.setTrackEnabled
import com.itsluminous.clearmovie.domain.model.setTrackMuted
import com.itsluminous.clearmovie.domain.model.setVolume
import com.itsluminous.clearmovie.domain.model.trimAudio
import org.junit.Test

/**
 * An older project's frame music row (cm-frame-item-controls): reading a project stored before schema 11 moves the
 * row's sound onto the preset frame where that plays exactly what it did, keeping its volume, fades, Mute row and
 * Lower for talk; any other project keeps its row, with the frame silent. Either way the video sounds as it did:
 * its plan's sound is the same, item for item.
 */
class FrameSoundFoldTest {
    private val codec = ProjectCodec()

    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/fixtures/project/$name")) { "missing fixture $name" }.readText()

    private fun read(text: String): ProjectDecodeResult.Ok {
        val result = codec.decode(text)
        assertThat(result).isInstanceOf(ProjectDecodeResult.Ok::class.java)
        return result as ProjectDecodeResult.Ok
    }

    /** [p] stored as schema 10 wrote it. */
    private fun asV10(p: Project): String =
        codec.encode(p).replace("\"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION}", "\"schemaVersion\": 10")

    /** The preset project with 12 s of photos, a voice and music of the user's, and its frame music row as 0.0.10 had it. */
    private fun older(change: (Project) -> Project = { it }): Project {
        val ids = SequentialIds("o")
        val p =
            Fixtures
                .presetProject(ids)
                .addToMain(listOf(Fixtures.photo("a", 6000), Fixtures.video("v", 6000)), ids = ids)
                .addTimedClip(Fixtures.audio("voice", 8000, 2000), com.itsluminous.clearmovie.domain.model.AudioRole.VOICE, ids)
                .addTimedClip(Fixtures.audio("song", 12_000, 3000), com.itsluminous.clearmovie.domain.model.AudioRole.MUSIC, ids)
                .withFrameMusicRow()
        // The frame row of a 0.0.10 project was never muted: its sound was the row's.
        val unmuted = p.copy(tracks = p.tracks.map { if (it.presetRole == PresetRole.FRAME) it.copy(muted = false) else it })
        return change(unmuted).assertValid()
    }

    private val Project.music: Track get() = byRole(PresetRole.FRAME_MUSIC)

    private val Project.musicClip: AudioClip get() = music.clips.single() as AudioClip

    private val Project.frame: OverlayClip get() = byRole(PresetRole.FRAME).clips.single() as OverlayClip

    /** What 0.0.10 played: its frame music row, the frame silent (its sound plays only as the row). */
    private fun Project.asPlayedBefore(): Project =
        copy(
            tracks =
                tracks.map {
                    if (it.presetRole ==
                        PresetRole.FRAME
                    ) {
                        it.copy(muted = true)
                    } else {
                        it
                    }
                },
        )

    /** The sound of [p], item by item, without the row each is on. */
    private fun sound(p: Project): List<List<AudioSegment>> {
        val table = LoudnessTable { if (it == Fixtures.media("song") || it == Fixtures.media("voice")) -20.0 else null }
        return RenderPlanBuilder(Fixtures.preset, table)
            .build(p)
            .audio
            .map { it.segments }
            .sortedBy { it.toString() }
    }

    @Test
    fun `a frame music row in step with its frame moves onto it, with its volume, fades, mute and talk level`() {
        val stored =
            older { p ->
                val m = p.musicClip.id
                p
                    .setVolume(m, -14.0)
                    .setAudioFades(m, 1500, 900)
                    .setTalkLowering(p.music.id, lower = true, levelDb = -9.0)
            }
        val result = read(asV10(stored))
        assertThat(result.repaired).isTrue()
        val p = result.project.assertValid()
        assertThat(p.tracks.none { it.presetRole == PresetRole.FRAME_MUSIC }).isTrue()
        assertThat(p.frame.volumeDb).isEqualTo(-14.0)
        assertThat(p.frame.fadeInMs to p.frame.fadeOutMs).isEqualTo(1500L to 900L)
        val row = p.byRole(PresetRole.FRAME)
        assertThat(row.lowerToDb).isEqualTo(-9.0)
        assertThat(row.muted).isFalse()
        // It sounds exactly as it did: the same items at the same times, levels, ducking and fades.
        assertThat(sound(p)).isEqualTo(sound(stored.asPlayedBefore()))
        val frameSound = sound(p).flatten().filterIsInstance<AudioSegment.Sound>().filter { it.media == MediaRef.Preset(PresetSlot.FRAME) }
        assertThat(frameSound).isNotEmpty()
        assertThat(frameSound.first().gain.dbAt(0)).isLessThan(-40.0)
        // Saved back, it reads as it is.
        assertThat(read(codec.encode(p)).repaired).isFalse()
        // A muted music row mutes the frame's sound.
        val muted = read(asV10(older { it.setTrackMuted(it.music.id, true) })).project
        assertThat(muted.byRole(PresetRole.FRAME).muted).isTrue()
        assertThat(sound(muted)).isEqualTo(sound(older { it.setTrackMuted(it.music.id, true) }.asPlayedBefore()))
    }

    @Test
    fun `with the frame switched off its sound plays on, as its music row did`() {
        val stored = older { it.setTrackEnabled(it.byRole(PresetRole.FRAME).id, false) }
        val p = read(asV10(stored)).project
        assertThat(p.tracks.none { it.presetRole == PresetRole.FRAME_MUSIC }).isTrue()
        assertThat(p.byRole(PresetRole.FRAME).enabled).isFalse()
        assertThat(sound(p)).isEqualTo(sound(stored.asPlayedBefore()))
    }

    @Test
    fun `a frame music row trimmed or dragged apart from its frame stays, and the frame stays silent`() {
        for (stored in listOf(
            older { it.trimAudio(it.musicClip.id, 1000, 5000) },
            older { it.resizeClip(it.musicClip.id, ResizeEdge.END, it.musicClip.endMs - 2000) },
        )) {
            val p = read(asV10(stored)).project.assertValid()
            assertThat(p.music.clips).isEqualTo(stored.music.clips)
            assertThat(p.byRole(PresetRole.FRAME).muted).isTrue()
            assertThat(sound(p)).isEqualTo(sound(stored.asPlayedBefore()))
        }
        // A music row switched off (never by the app, but a file may say so): it stays, silent, and so does the frame.
        val off =
            older { p ->
                p.copy(
                    tracks =
                        p.tracks.map {
                            if (it.presetRole ==
                                PresetRole.FRAME_MUSIC
                            ) {
                                it.copy(enabled = false)
                            } else {
                                it
                            }
                        },
                )
            }
        val readOff = read(asV10(off)).project
        assertThat(readOff.tracks.any { it.presetRole == PresetRole.FRAME_MUSIC }).isTrue()
        assertThat(sound(readOff)).isEqualTo(sound(off.asPlayedBefore()))
        // Its music deleted: the frame stays silent, as it was.
        val deleted = older { p -> p.copy(tracks = p.tracks.filterNot { it.presetRole == PresetRole.FRAME_MUSIC }) }
        val p = read(asV10(deleted)).project
        assertThat(p.byRole(PresetRole.FRAME).muted).isTrue()
        assertThat(sound(p)).isEqualTo(sound(deleted.asPlayedBefore()))
    }

    @Test
    fun `a project 0_0_10 saved on a phone reads with its frame playing its music, as it did`() {
        // Exported from 0.0.10 on the emulator: a preset with an intro and a frame, the frame music at 50% with fades.
        val text = fixture("frame-music-v10.json")
        // As 0.0.10 read it: the JSON as it is, nothing moved.
        val before = ProjectCodec.json.decodeFromString(Project.serializer(), text).assertValid()
        val result = read(text)
        assertThat(result.fromVersion).isEqualTo(10)
        assertThat(result.repaired).isTrue()
        val p = result.project.assertValid()
        assertThat(p.tracks.map { it.presetRole }).containsExactly(null, PresetRole.FRAME, null).inOrder()
        assertThat(p.frame.volumeDb).isWithin(1e-9).of(-6.020599913279624)
        assertThat(p.frame.fadeInMs to p.frame.fadeOutMs).isEqualTo(1100L to 800L)
        assertThat(sound(p)).isEqualTo(sound(before.asPlayedBefore()))
        assertThat(p.frame.id).isEqualTo(ClipId("d379cd59-35d3-462a-8e4d-0d93af62dabe"))
    }
}
