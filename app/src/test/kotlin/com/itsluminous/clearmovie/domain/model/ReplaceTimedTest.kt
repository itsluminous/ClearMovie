package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Fixtures.assertValid
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Replace on music, a sound and a picture-in-picture photo or video (cm-music-access): the picked file takes the
 * item's place and the item keeps its settings, never growing into the next item on its row.
 */
class ReplaceTimedTest {
    private val musicRow = TrackId("music")
    private val pipRow = TrackId("pip")
    private val ids = SequentialIds("r")
    private val newSong = MediaRef.Store("content://com.android.providers.media.documents/document/audio%3A9")

    private val song =
        AudioClip(
            ClipId("song"),
            Fixtures.media("old-song"),
            startMs = 0,
            durationMs = 8_000,
            sourceDurationMs = 30_000,
            trimStartMs = 4_000,
            trimEndMs = 12_000,
            volumeDb = -6.0,
            fadeInMs = 1_000,
            fadeOutMs = 2_000,
        )

    private val project: Project =
        Fixtures
            .blankWith(Fixtures.photo("a", 20_000))
            .addRow(TrackType.AUDIO, AudioRole.MUSIC, id = musicRow)
            .addToTrack(musicRow, song, 2_000, ids)
            .addToTrack(musicRow, Fixtures.audio("next", 0, 2_000), 10_000, ids)
            .addRow(TrackType.VISUAL, id = pipRow)
            .addToTrack(pipRow, Fixtures.photo("pip", 3_000, PipPlacement(Corner.BOTTOM_LEFT, 0.3)).copy(fit = Fit.FIT_BARS), 5_000, ids)
            .assertValid()

    @Test
    fun `a sound keeps its start, trim, volume and fades when the new file is long enough`() {
        val p = project.replaceSound(song.id, newSong, 60_000).assertValid()
        val renewed = p.clip(song.id) as AudioClip
        assertThat(renewed.media).isEqualTo(newSong)
        assertThat(renewed.startMs).isEqualTo(2_000)
        assertThat(renewed.trimStartMs to renewed.trimEndMs).isEqualTo(4_000L to 12_000L)
        assertThat(renewed.durationMs).isEqualTo(8_000)
        assertThat(renewed.volumeDb).isEqualTo(-6.0)
        assertThat(renewed.fadeInMs to renewed.fadeOutMs).isEqualTo(1_000L to 2_000L)
        assertThat(p.trackOf(song.id)!!.id).isEqualTo(musicRow)
    }

    @Test
    fun `a shorter file plays from its start and the item only gets shorter, its fades shrinking to fit`() {
        val p = project.replaceSound(song.id, newSong, 2_400).assertValid()
        val renewed = p.clip(song.id) as AudioClip
        assertThat(renewed.trimStartMs to renewed.trimEndMs).isEqualTo(0L to 2_400L)
        assertThat(renewed.durationMs).isEqualTo(2_400)
        assertThat(renewed.startMs).isEqualTo(2_000)
        assertThat(renewed.fadeInMs + renewed.fadeOutMs).isAtMost(2_400)
        // The next item on the row is where it was.
        assertThat(p.clip(ClipId("next"))!!.startMs).isEqualTo(10_000)
    }

    @Test
    fun `a file too short for the old trim plays from its start rather than shrinking the item to its tail`() {
        // 4.2 s holds less than the 8 s trimmed from 4 s: it plays from 0, for all of its 4.2 s.
        val renewed = project.replaceSound(song.id, newSong, 4_200).assertValid().clip(song.id) as AudioClip
        assertThat(renewed.trimStartMs to renewed.trimEndMs).isEqualTo(0L to 4_200L)
        assertThat(renewed.durationMs).isEqualTo(4_200)
    }

    @Test
    fun `a repeating sound keeps its length, and a changed voice timed to the old trim is dropped`() {
        val looping = project.updateSoundForTest { it.copy(repeat = true, durationMs = 7_000, trimStartMs = 0, trimEndMs = 3_000) }
        val renewed = looping.replaceSound(song.id, newSong, 2_000).assertValid().clip(song.id) as AudioClip
        assertThat(renewed.repeat).isTrue()
        assertThat(renewed.durationMs).isEqualTo(7_000)
        assertThat(renewed.trimEndMs).isEqualTo(2_000)
        assertThat(renewed.voiceOver).isNull()
    }

    @Test
    fun `the closing message and a preset file are not replaced this way`() {
        val preset = Fixtures.presetProject()
        val closing = requireNotNull(preset.closingMessage())
        assertThrows(IllegalArgumentException::class.java) { preset.replaceSound(closing.id, newSong, 5_000) }
        // An older project's frame music row (cm-frame-item-controls).
        val older = Fixtures.legacyPresetProject()
        val frameMusic =
            older
                .tracks
                .single { it.presetRole == PresetRole.FRAME_MUSIC }
                .clips
                .single()
        assertThrows(IllegalArgumentException::class.java) { older.replaceSound(frameMusic.id, newSong, 5_000) }
        assertThrows(IllegalArgumentException::class.java) {
            project.replaceSound(song.id, MediaRef.Preset(PresetSlot.ENDING), 5_000)
        }
        assertThrows(IllegalArgumentException::class.java) { project.replaceSound(ClipId("pip"), newSong, 5_000) }
    }

    @Test
    fun `a picture-in-picture photo replaced by a video keeps its place, corner, fit and length at most`() {
        val video = VideoClip(ClipId("new"), Fixtures.media("new-video"), sourceDurationMs = 12_000)
        val p = project.replacePipItem(ClipId("pip"), video).assertValid()
        val renewed = p.clip(ClipId("pip")) as VideoClip
        assertThat(renewed.media).isEqualTo(Fixtures.media("new-video"))
        assertThat(renewed.startMs).isEqualTo(5_000)
        assertThat(renewed.pip).isEqualTo(PipPlacement(Corner.BOTTOM_LEFT, 0.3))
        assertThat(renewed.fit).isEqualTo(Fit.FIT_BARS)
        assertThat(renewed.durationMs).isEqualTo(3_000)
        assertThat(p.trackOf(ClipId("pip"))!!.id).isEqualTo(pipRow)
    }

    @Test
    fun `a picture-in-picture video replaced by a photo keeps its length, and a short video stays short`() {
        val withVideo =
            project
                .replacePipItem(ClipId("pip"), VideoClip(ClipId("v"), Fixtures.media("v"), sourceDurationMs = 12_000))
                .assertValid()
        val photo = withVideo.replacePipItem(ClipId("pip"), Fixtures.photo("p2", 9_000)).assertValid().clip(ClipId("pip")) as PhotoClip
        assertThat(photo.durationMs).isEqualTo(3_000)
        assertThat(photo.startMs).isEqualTo(5_000)
        val short =
            project
                .replacePipItem(ClipId("pip"), VideoClip(ClipId("s"), Fixtures.media("s"), sourceDurationMs = 1_500))
                .assertValid()
                .clip(ClipId("pip")) as VideoClip
        assertThat(short.durationMs).isEqualTo(1_500)
    }

    @Test
    fun `the same video picked again keeps its trim, speed, loops, volume and rotation`() {
        val video = VideoClip(ClipId("v"), Fixtures.media("v"), sourceDurationMs = 20_000)
        val placed = project.replacePipItem(ClipId("pip"), video).assertValid()
        // From a photo: from the start for at most the photo's 3 s, at normal speed.
        assertThat((placed.clip(ClipId("pip")) as VideoClip).durationMs).isEqualTo(3_000)
        val tuned =
            placed.withPipVideoForTest {
                it.copy(trimStartMs = 1_000, trimEndMs = 4_000, speed = Speed.X2, loops = 2, volumeDb = -3.0, rotation = Rotation.R90)
            }
        val again =
            tuned
                .replacePipItem(ClipId("pip"), VideoClip(ClipId("w"), Fixtures.media("v"), sourceDurationMs = 20_000))
                .assertValid()
                .clip(ClipId("pip")) as VideoClip
        assertThat(listOf(again.trimStartMs, again.trimEndMs)).containsExactly(1_000L, 4_000L).inOrder()
        assertThat(again.speed).isEqualTo(Speed.X2)
        assertThat(again.loops).isEqualTo(2)
        assertThat(again.volumeDb).isEqualTo(-3.0)
        assertThat(again.rotation).isEqualTo(Rotation.R90)
        assertThat(again.durationMs).isEqualTo(tuned.clip(ClipId("pip"))!!.durationMs)
        // A file too short for that trim plays from its start, at normal speed, no longer than before; a photo in
        // its place does not take a video's quarter turn.
        val short =
            tuned
                .replacePipItem(ClipId("pip"), VideoClip(ClipId("x"), Fixtures.media("x"), sourceDurationMs = 2_000))
                .assertValid()
                .clip(ClipId("pip")) as VideoClip
        assertThat(listOf(short.trimStartMs, short.trimEndMs)).containsExactly(0L, 2_000L).inOrder()
        assertThat(short.loops).isEqualTo(1)
        assertThat(short.speed).isEqualTo(Speed.X1)
        val photo = tuned.replacePipItem(ClipId("pip"), Fixtures.photo("p3")).assertValid().clip(ClipId("pip")) as PhotoClip
        assertThat(photo.rotation).isEqualTo(Rotation.R0)
        assertThat(photo.durationMs).isEqualTo(tuned.clip(ClipId("pip"))!!.durationMs)
    }

    private fun Project.updateSoundForTest(change: (AudioClip) -> AudioClip): Project =
        withTrackClips(musicRow, requireTrack(musicRow).clips.map { if (it.id == song.id) change(it as AudioClip) else it })

    private fun Project.withPipVideoForTest(change: (VideoClip) -> VideoClip): Project =
        withTrackClips(pipRow, requireTrack(pipRow).clips.map { if (it.id == ClipId("pip")) change(it as VideoClip) else it })

    @Test
    fun `only a picture-in-picture item is replaced this way`() {
        assertThrows(IllegalArgumentException::class.java) { project.replacePipItem(ClipId("a"), Fixtures.photo("b")) }
        assertThrows(IllegalArgumentException::class.java) { project.replacePipItem(song.id, Fixtures.photo("b")) }
    }
}
