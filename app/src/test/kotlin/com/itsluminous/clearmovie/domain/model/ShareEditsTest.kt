package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Fixtures.assertValid
import com.itsluminous.clearmovie.domain.model.Fixtures.byRole
import com.itsluminous.clearmovie.domain.model.Fixtures.withFrameMusicRow
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Where shared sounds and shared photos and videos go in a video that already exists (cm-share-into-movie): a
 * sound after the last sound of its kind, or at the start of the photos and videos (after the intro) when there is
 * none; on that kind's row, or a new one; and photos and videos after the last one, before a video ending, with
 * the closing message and the frame keeping to the end.
 */
class ShareEditsTest {
    private val ids = SequentialIds("s")

    private fun sound(
        id: String,
        ms: Long = 5000,
    ) = AudioClip(ClipId(id), Fixtures.media(id), 0, ms, sourceDurationMs = ms)

    private fun Project.rowsOf(role: AudioRole): List<Track> =
        tracks.filter { it.type == TrackType.AUDIO && it.audioRole == role && it.presetRole == null }

    private fun Project.at(id: String): Clip = requireClip(ClipId(id))

    /** A blank project with 3 s, 4 s and 3 s of photos and videos: 10 s long, no intro. */
    private val blank = Fixtures.blankWith(Fixtures.photo("a"), Fixtures.video("b"), Fixtures.photo("c")).assertValid()

    /** The preset project (intro 6.5 s, crossfades, a spoken ending) with the same items. */
    private val preset =
        Fixtures
            .presetProject()
            .addToMain(listOf(Fixtures.photo("a"), Fixtures.video("b"), Fixtures.photo("c")), ids = ids)
            .withEffectDefaultsFor(listOf(ClipId("a"), ClipId("b"), ClipId("c")))
            .assertValid()

    @Test
    fun `with no row of its kind, a sound starts at 0 without an intro, on a new row, and the next one after it`() {
        assertThat(blank.rowsOf(AudioRole.MUSIC)).isEmpty()
        assertThat(blank.soundAppendPoint(AudioRole.MUSIC)).isEqualTo(null to 0L)

        val p = blank.appendSounds(listOf(sound("m1"), sound("m2", 2000)), AudioRole.MUSIC, ids).assertValid()

        val row = p.rowsOf(AudioRole.MUSIC).single()
        assertThat(row.clips.map { it.id.value }).containsExactly("m1", "m2").inOrder()
        assertThat(p.at("m1").startMs to p.at("m1").endMs).isEqualTo(0L to 5000L)
        assertThat(p.at("m2").startMs to p.at("m2").endMs).isEqualTo(5000L to 7000L)
        // A new sound row goes just under the photos and videos, as Add music does.
        assertThat(p.tracks.indexOf(row)).isEqualTo(p.tracks.indexOf(p.main) + 1)
        // Sounds add no length: the video is still its photos and videos.
        assertThat(p.totalDurationMs()).isEqualTo(10_000)
    }

    @Test
    fun `with an intro and no sound of its kind, a sound starts where the first item after the intro starts`() {
        val start = preset.contentStartMs()
        // The intro ends at 6.5 s; the crossfade into the first photo starts that photo 0.6 s earlier.
        assertThat(preset.introEndMs()).isEqualTo(6500)
        assertThat(start).isEqualTo(5900)

        val p = preset.appendSounds(listOf(sound("v1")), AudioRole.VOICE, ids).assertValid()

        val row = p.rowsOf(AudioRole.VOICE).single()
        assertThat(row.clips.single().startMs).isEqualTo(start)
        // The closing message is the preset's own voice row: it is never the row a shared voice goes on, and it
        // stays pinned to the end of the video.
        val closing = p.byRole(PresetRole.CLOSING_MESSAGE)
        assertThat(row.id).isNotEqualTo(closing.id)
        assertThat(closing.clips.single().id).isEqualTo(preset.closingMessage()!!.id)
        assertThat(p.closingMessage()!!.endMs).isEqualTo(p.totalDurationMs())
    }

    @Test
    fun `a sound goes right after the sound of its kind that ends last, on that row`() {
        val top = TrackId("top")
        val lower = TrackId("lower")
        val p0 =
            blank
                .addRow(TrackType.AUDIO, AudioRole.MUSIC, top)
                .addToTrack(top, Fixtures.audio("early", 0, 3000), 0)
                .addRow(TrackType.AUDIO, AudioRole.MUSIC, lower)
                .addToTrack(lower, Fixtures.audio("late", 2000, 6000), 2000)
                .assertValid()
        // The voice row's sound ends later still, but only music counts for music.
        val withVoice = p0.addTimedClip(Fixtures.audio("talk", 0, 9500), AudioRole.VOICE, ids).assertValid()
        val lowerRow = withVoice.requireTrack(lower)
        assertThat(withVoice.soundAppendPoint(AudioRole.MUSIC)).isEqualTo(lowerRow.id to 8000L)

        val p = withVoice.appendSounds(listOf(sound("m1"), sound("m2")), AudioRole.MUSIC, ids).assertValid()

        assertThat(p.requireTrack(lower).clips.map { it.id.value }).containsExactly("late", "m1", "m2").inOrder()
        assertThat(p.at("m1").startMs).isEqualTo(8000)
        assertThat(p.at("m2").startMs).isEqualTo(13_000)
        // Every other row is as it was.
        assertThat(p.requireTrack(top)).isEqualTo(withVoice.requireTrack(top))
        assertThat(p.rowsOf(AudioRole.VOICE)).isEqualTo(withVoice.rowsOf(AudioRole.VOICE))
        assertThat(p.rowsOf(AudioRole.MUSIC)).hasSize(2)
    }

    @Test
    fun `two rows whose last sounds end together give the one higher on the screen`() {
        val p0 =
            blank
                .addRow(TrackType.AUDIO, AudioRole.VOICE, TrackId("v1"))
                .addToTrack(TrackId("v1"), Fixtures.audio("x", 1000, 2000), 1000)
                .addRow(TrackType.AUDIO, AudioRole.VOICE, TrackId("v2"))
                .addToTrack(TrackId("v2"), Fixtures.audio("y", 0, 3000), 0)
                .assertValid()
        val higher = p0.rowsOf(AudioRole.VOICE).first().id

        assertThat(p0.soundAppendPoint(AudioRole.VOICE)).isEqualTo(higher to 3000L)
    }

    @Test
    fun `an empty row of its kind takes the sound, from the start of the photos and videos`() {
        val empty = TrackId("empty")
        val p0 = preset.addRow(TrackType.AUDIO, AudioRole.MUSIC, empty).assertValid()
        assertThat(p0.soundAppendPoint(AudioRole.MUSIC)).isEqualTo(empty to preset.contentStartMs())

        val p = p0.appendSounds(listOf(sound("m1")), AudioRole.MUSIC, ids).assertValid()

        assertThat(
            p
                .requireTrack(empty)
                .clips
                .single()
                .id.value,
        ).isEqualTo("m1")
        assertThat(p.rowsOf(AudioRole.MUSIC)).hasSize(1)
    }

    @Test
    fun `an older project's frame music row is the preset's, so shared music gets a row of its own`() {
        val legacy = Fixtures.legacyPresetProject(ids)
        val frameMusic = legacy.byRole(PresetRole.FRAME_MUSIC)
        assertThat(frameMusic.clips).isNotEmpty()

        val p = legacy.appendSounds(listOf(sound("m1")), AudioRole.MUSIC, ids).assertValid()

        assertThat(p.byRole(PresetRole.FRAME_MUSIC)).isEqualTo(frameMusic)
        assertThat(
            p
                .rowsOf(AudioRole.MUSIC)
                .single()
                .clips
                .single()
                .startMs,
        ).isEqualTo(legacy.contentStartMs())
    }

    @Test
    fun `a sound kept after the last one may start past the video's end, and that is said`() {
        val p0 = blank.appendSounds(listOf(sound("long", 12_000)), AudioRole.MUSIC, ids)
        assertThat(p0.soundsStartAfterEnd(listOf(ClipId("long")))).isFalse()

        val p = p0.appendSounds(listOf(sound("next")), AudioRole.MUSIC, ids).assertValid()

        assertThat(p.at("next").startMs).isEqualTo(12_000)
        assertThat(p.soundsStartAfterEnd(listOf(ClipId("next")))).isTrue()
        // A video with no photos or videos yet is 0 s long: every sound is past its end until some are added.
        val empty = ProjectFactory.blank(Fixtures.PROJECT_ID, ids).appendSounds(listOf(sound("only")), AudioRole.MUSIC, ids)
        assertThat(empty.at("only").startMs).isEqualTo(0)
        assertThat(empty.soundsStartAfterEnd(listOf(ClipId("only")))).isTrue()
    }

    @Test
    fun `nothing to add changes nothing, and a sound that is the preset's or already there is refused`() {
        assertThat(blank.appendSounds(emptyList(), AudioRole.MUSIC, ids)).isSameInstanceAs(blank)
        val p = blank.appendSounds(listOf(sound("m1")), AudioRole.MUSIC, ids)
        assertThrows(IllegalArgumentException::class.java) { p.appendSounds(listOf(sound("m1")), AudioRole.MUSIC, ids) }
        assertThrows(IllegalArgumentException::class.java) { blank.appendSounds(listOf(sound("d"), sound("d")), AudioRole.MUSIC, ids) }
        assertThrows(IllegalArgumentException::class.java) {
            blank.appendSounds(listOf(sound("e").copy(anchor = SpanAnchor.Ending)), AudioRole.VOICE, ids)
        }
        assertThrows(IllegalArgumentException::class.java) {
            blank.appendSounds(listOf(sound("f").copy(media = MediaRef.Preset(PresetSlot.ENDING))), AudioRole.VOICE, ids)
        }
    }

    @Test
    fun `shared photos and videos go after the last one, before a video ending, and the frame and closing message keep to the end`() {
        // A spoken ending: the closing message ends with the video, over the last item.
        val spoken = preset.addToMain(listOf(Fixtures.photo("d"), Fixtures.video("e")), ids = ids).assertValid()
        assertThat(spoken.mainClips.map { it.id.value }.drop(1)).containsExactly("a", "b", "c", "d", "e").inOrder()
        assertThat(spoken.closingMessage()!!.endMs).isEqualTo(spoken.totalDurationMs())
        assertThat(
            spoken
                .byRole(PresetRole.FRAME)
                .clips
                .single()
                .endMs,
        ).isEqualTo(spoken.totalDurationMs())

        // A video ending stays last on MAIN, after the new items.
        val withEnding =
            Fixtures
                .videoEndingProject(SequentialIds("w"))
                .addToMain(listOf(Fixtures.photo("a")), ids = ids)
                .addToMain(listOf(Fixtures.photo("d"), Fixtures.video("e")), ids = ids)
                .assertValid()
        val main = withEnding.mainClips
        assertThat(main.first()).isInstanceOf(IntroClip::class.java)
        assertThat(main.last()).isInstanceOf(EndingClip::class.java)
        assertThat(main.drop(1).dropLast(1).map { it.id.value }).containsExactly("a", "d", "e").inOrder()
        // The frame stops where the photos and videos stop, before the ending, as before.
        assertThat(
            withEnding
                .byRole(PresetRole.FRAME)
                .clips
                .single()
                .endMs,
        ).isEqualTo(withEnding.contentEndMs())
    }

    @Test
    fun `sounds next to a frame music row and a closing message keep both where the preset put them`() {
        val legacy = Fixtures.presetProject(SequentialIds("q")).withFrameMusicRow()
        val p =
            legacy
                .appendSounds(listOf(sound("m1")), AudioRole.MUSIC, ids)
                .appendSounds(listOf(sound("v1")), AudioRole.VOICE, ids)
                .assertValid()
        assertThat(p.byRole(PresetRole.CLOSING_MESSAGE)).isEqualTo(legacy.byRole(PresetRole.CLOSING_MESSAGE))
        assertThat(p.byRole(PresetRole.FRAME_MUSIC)).isEqualTo(legacy.byRole(PresetRole.FRAME_MUSIC))
        assertThat(p.at("m1").startMs).isEqualTo(legacy.contentStartMs())
        assertThat(p.at("v1").startMs).isEqualTo(legacy.contentStartMs())
    }

    @Test
    fun `a switched-off row is passed over, as placing a new sound passes it over`() {
        val off = TrackId("off")
        val p0 =
            blank
                .addRow(TrackType.AUDIO, AudioRole.MUSIC, off)
                .addToTrack(off, Fixtures.audio("hidden", 0, 6000), 0)
                .setTrackEnabled(off, false)
                .assertValid()
        assertThat(p0.soundAppendPoint(AudioRole.MUSIC)).isEqualTo(null to 0L)

        val p = p0.appendSounds(listOf(sound("m1")), AudioRole.MUSIC, ids).assertValid()

        assertThat(p.at("m1").startMs).isEqualTo(0)
        assertThat(p.trackOf(ClipId("m1"))!!.id).isNotEqualTo(off)
        assertThat(p.requireTrack(off)).isEqualTo(p0.requireTrack(off))
    }
}
