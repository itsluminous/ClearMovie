package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Fixtures.assertValid
import com.itsluminous.clearmovie.domain.model.Fixtures.byRole
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Split on every item with time (cm-split-all-audio-video): picture-in-picture
 * videos, music and sounds, recorded, voiced and typed voice items. Two items
 * on the same row that together play what the one played.
 */
class SplitEverywhereTest {
    private val ids = SequentialIds("s")
    private val pipRow = TrackId("pip")
    private val musicRow = TrackId("music")
    private val voiceRow = TrackId("voice")
    private val recording = MediaRef.Copied(VoiceRecordingFiles.nameFor("abcd1234efgh5678"))
    private val made = MediaRef.Copied(VoiceRecordingFiles.nameFor("made1234made5678"))
    private val words =
        listOf(VoicePhrase(500, "Welcome to the annual day"), VoicePhrase(3_000, "Please take your seats"), VoicePhrase(6_000, "Enjoy"))

    private fun base() = Fixtures.blankWith(Fixtures.photo("a", 30_000), ids = ids)

    private fun Project.audio(id: String) = requireClip(ClipId(id)) as AudioClip

    private fun Project.video(id: String) = requireClip(ClipId(id)) as VideoClip

    @Test
    fun `a picture-in-picture video splits into two adjacent parts that keep its look, sound and offsets`() {
        val p =
            base()
                .addRow(TrackType.VISUAL, id = pipRow)
                .addToTrack(pipRow, Fixtures.video("pv", 10_000, PipPlacement(Corner.BOTTOM_LEFT, 0.5)), 2_000, ids)
                .trimVideo(ClipId("pv"), 1_000, 9_000)
                .rotate(ClipId("pv"))
                .setFit(ClipId("pv"), Fit.FIT_BLUR)
                .setVolume(ClipId("pv"), -6.0)
                .setTalkLowering(pipRow, lower = true, levelDb = -30.0)
                .setAnimation(ClipId("pv"), AnimSlot.START, Anim(AnimKind.FADE_IN))
                .setAnimation(ClipId("pv"), AnimSlot.END, Anim(AnimKind.FADE_OUT))
                .assertValid()
        val before = p.video("pv")
        assertThat(p.splitRange(ClipId("pv"))).isEqualTo(100L..7_900L)
        val split = p.splitClip(ClipId("pv"), 3_000, ClipId("pv2")).assertValid()
        val first = split.video("pv")
        val second = split.video("pv2")
        assertThat(split.requireTrack(pipRow).clips.map { it.id.value }).containsExactly("pv", "pv2").inOrder()
        assertThat(first.startMs to first.endMs).isEqualTo(2_000L to 5_000L)
        assertThat(second.startMs to second.endMs).isEqualTo(5_000L to 10_000L)
        assertThat(first.trimStartMs to first.trimEndMs).isEqualTo(1_000L to 4_000L)
        assertThat(second.trimStartMs to second.trimEndMs).isEqualTo(4_000L to 9_000L)
        for (part in listOf(first, second)) {
            assertThat(part.pip).isEqualTo(before.pip)
            assertThat(part.rotation).isEqualTo(Rotation.R90)
            assertThat(part.fit).isEqualTo(Fit.FIT_BLUR)
            assertThat(part.volumeDb).isEqualTo(-6.0)
            assertThat(part.speed).isEqualTo(before.speed)
            assertThat(part.media).isEqualTo(before.media)
        }
        assertThat(first.animations).isEqualTo(Animations(start = Anim(AnimKind.FADE_IN)))
        assertThat(second.animations).isEqualTo(Animations(end = Anim(AnimKind.FADE_OUT)))
        // Lower for talk is the row's, so both parts keep it.
        assertThat(split.requireTrack(pipRow).lowerToDb).isEqualTo(-30.0)
        assertThat(split.requireTrack(pipRow).lowerWhenTalking).isTrue()
    }

    @Test
    fun `a music item splits at the cut in its file, the fade-in on the first part and the fade-out on the second`() {
        val p =
            base()
                .addRow(TrackType.AUDIO, AudioRole.MUSIC, id = musicRow)
                .addToTrack(musicRow, Fixtures.audio("m", 0, 20_000), 4_000, ids)
                .trimAudio(ClipId("m"), 2_000, 14_000)
                .setVolume(ClipId("m"), -3.0)
                .setAudioFades(ClipId("m"), 1_500, 2_500)
                .assertValid()
        val split = p.splitClip(ClipId("m"), 5_000, ClipId("m2")).assertValid()
        val first = split.audio("m")
        val second = split.audio("m2")
        assertThat(split.requireTrack(musicRow).clips.map { it.id.value }).containsExactly("m", "m2").inOrder()
        assertThat(first.startMs to first.endMs).isEqualTo(4_000L to 9_000L)
        assertThat(second.startMs to second.endMs).isEqualTo(9_000L to 16_000L)
        assertThat(first.trimStartMs to first.trimEndMs).isEqualTo(2_000L to 7_000L)
        assertThat(second.trimStartMs to second.trimEndMs).isEqualTo(7_000L to 14_000L)
        assertThat(first.fadeInMs to first.fadeOutMs).isEqualTo(1_500L to 0L)
        assertThat(second.fadeInMs to second.fadeOutMs).isEqualTo(0L to 2_500L)
        assertThat(listOf(first.volumeDb, second.volumeDb)).containsExactly(-3.0, -3.0)
        assertThat(listOf(first.media, second.media)).containsExactly(p.audio("m").media, p.audio("m").media)
        // A cut never falls inside a fade (a fade has no way to start part way up), so each plays as it did.
        assertThat(p.splitRange(ClipId("m"))).isEqualTo(1_500L..9_500L)
        assertThrows(IllegalArgumentException::class.java) { p.splitClip(ClipId("m"), 1_000, ClipId("m3")) }
        assertThrows(IllegalArgumentException::class.java) { p.splitClip(ClipId("m"), 10_000, ClipId("m3")) }
        assertThat(
            p
                .splitClip(ClipId("m"), 1_500, ClipId("m3"))
                .assertValid()
                .audio("m")
                .fadeInMs,
        ).isEqualTo(1_500)
    }

    @Test
    fun `a voice item keeps its voice, the file made for it and its spoken words on both parts`() {
        val clip = requireNotNull(recordingClip(ClipId("rec"), recording, startMs = 1_000, recordedMs = 8_000, videoEndMs = 30_000))
        val p =
            base()
                .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
                .addRecording(clip, voiceRow)
                .setVoiceOver(ClipId("rec"), VoiceOver(VoiceChoice.BRITISH_MALE, SpokenLanguage.ENGLISH, WordsSource.SPOKEN, words, made))
                .assertValid()
        val split = p.splitClip(ClipId("rec"), 2_500, ClipId("rec2")).assertValid()
        val first = split.audio("rec")
        val second = split.audio("rec2")
        assertThat(first.startMs to first.endMs).isEqualTo(1_000L to 3_500L)
        assertThat(second.startMs to second.endMs).isEqualTo(3_500L to 9_000L)
        assertThat(first.trimStartMs to first.trimEndMs).isEqualTo(0L to 2_500L)
        assertThat(second.trimStartMs to second.trimEndMs).isEqualTo(2_500L to 8_000L)
        for (part in listOf(first, second)) {
            assertThat(part.media).isEqualTo(recording)
            assertThat(part.playedMedia).isEqualTo(made)
            assertThat(part.voiceOver!!.voice).isEqualTo(VoiceChoice.BRITISH_MALE)
        }
        // Spoken words are at times in the recording, as with a trimmed item: a voice made again for either part says
        // each word where it was, so a word across the cut goes on in the other part.
        assertThat(first.voiceOver).isEqualTo(p.audio("rec").voiceOver)
        assertThat(second.voiceOver).isEqualTo(p.audio("rec").voiceOver)
        // Both parts still play the recording's file, so it is kept.
        assertThat(split.recordingsInUse()).containsExactly(recording.relPath, made.relPath)
    }

    @Test
    fun `a typed voice item's parts each keep the words heard in them, so a voice made again for one says only its own`() {
        val clip =
            requireNotNull(recordingClip(ClipId("typed"), made, startMs = 2_000, recordedMs = 7_000, videoEndMs = 30_000))
                .copy(voiceOver = VoiceOver(VoiceChoice.INDIAN_FEMALE, SpokenLanguage.ENGLISH, WordsSource.TYPED, words))
        val p = base().addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow).addRecording(clip, voiceRow).assertValid()
        val split = p.splitClip(ClipId("typed"), 4_000, ClipId("typed2")).assertValid()
        assertThat(
            split
                .audio("typed")
                .voiceOver!!
                .phrases
                .map { it.startMs },
        ).containsExactly(500L, 3_000L).inOrder()
        // The sentence at 3 s is still being said at the cut (4 s): it is heard in both parts, so both keep it.
        assertThat(
            split
                .audio("typed2")
                .voiceOver!!
                .phrases
                .map { it.startMs },
        ).containsExactly(3_000L, 6_000L).inOrder()
        assertThat(split.audio("typed2").voiceOver!!.source).isEqualTo(WordsSource.TYPED)
        assertThat(split.audio("typed2").startMs).isEqualTo(6_000)
        // One sentence across the cut is heard in both parts, so both keep it: Change voice on the second still has it.
        val one =
            requireNotNull(recordingClip(ClipId("one"), made, startMs = 2_000, recordedMs = 4_000, videoEndMs = 30_000))
                .copy(
                    voiceOver =
                        VoiceOver(
                            VoiceChoice.INDIAN_FEMALE,
                            SpokenLanguage.ENGLISH,
                            WordsSource.TYPED,
                            listOf(VoicePhrase(0, "Welcome")),
                        ),
                )
        val sentence = base().addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow).addRecording(one, voiceRow)
        val cutOne = sentence.splitClip(ClipId("one"), 1_500, ClipId("one2")).assertValid()
        assertThat(
            cutOne
                .audio("one")
                .voiceOver!!
                .phrases
                .map { it.text },
        ).containsExactly("Welcome")
        assertThat(
            cutOne
                .audio("one2")
                .voiceOver!!
                .phrases
                .map { it.text },
        ).containsExactly("Welcome")
        // Cut before the first word, the first part keeps that word, so it still has words to say in another voice.
        val early = p.splitClip(ClipId("typed"), 300, ClipId("typed4")).assertValid()
        assertThat(
            early
                .audio("typed")
                .voiceOver!!
                .phrases
                .map { it.startMs },
        ).containsExactly(500L)
        assertThat(
            early
                .audio("typed4")
                .voiceOver!!
                .phrases
                .map { it.startMs },
        ).containsExactly(500L, 3_000L, 6_000L).inOrder()
        // At a phrase's start the one before ends there, so it stays on the first part only.
        val atStart = p.splitClip(ClipId("typed"), 3_000, ClipId("typed3")).assertValid()
        assertThat(
            atStart
                .audio("typed")
                .voiceOver!!
                .phrases
                .map { it.startMs },
        ).containsExactly(500L)
        assertThat(
            atStart
                .audio("typed3")
                .voiceOver!!
                .phrases
                .map { it.startMs },
        ).containsExactly(3_000L, 6_000L).inOrder()
    }

    @Test
    fun `a caption on a picture-in-picture video covers both parts`() {
        val p =
            base()
                .addRow(TrackType.VISUAL, id = pipRow)
                .addToTrack(pipRow, Fixtures.video("pv", 6_000, PipPlacement.DEFAULT), 2_000, ids)
                .addCaptionFor(ClipId("pv"), "Dance")
                .assertValid()
        val split = p.splitClip(ClipId("pv"), 2_000, ClipId("pv2")).assertValid()
        val captions =
            split.tracks
                .flatMap { it.clips }
                .filterIsInstance<TextClip>()
                .filter { it.text == "Dance" }
        assertThat(captions.map { it.attachedTo!!.clip.value to (it.startMs to it.endMs) })
            .containsExactly("pv" to (2_000L to 4_000L), "pv2" to (4_000L to 8_000L))
    }

    @Test
    fun `a split is one undo step`() {
        val p =
            base()
                .addRow(TrackType.AUDIO, AudioRole.MUSIC, id = musicRow)
                .addToTrack(musicRow, Fixtures.audio("m", 0, 10_000), 0, ids)
        val editor = ProjectEditor(p, ids)
        assertThat(editor.edit { splitClip(ClipId("m"), 4_000, ClipId("m2")) }).isEqualTo(EditResult.Applied)
        assertThat(editor.project.clip(ClipId("m2"))).isNotNull()
        editor.undo()
        assertThat(editor.project).isEqualTo(p)
    }

    @Test
    fun `items too short, the preset's own sounds and repeating sounds have no cut`() {
        val p =
            Fixtures
                .legacyPresetProject(ids)
                .addToMain(listOf(Fixtures.photo("a", 20_000)), ids = ids)
                .addRow(TrackType.AUDIO, AudioRole.MUSIC, id = musicRow)
                .addToTrack(musicRow, Fixtures.audio("short", 0, 150), 1_000, ids)
                .addToTrack(musicRow, Fixtures.audio("ok", 0, 200), 5_000, ids)
                .assertValid()
        assertThat(p.splitRange(ClipId("short"))).isNull()
        assertThat(p.splitRange(ClipId("ok"))).isEqualTo(100L..100L)
        val frameMusic = p.byRole(PresetRole.FRAME_MUSIC).clips.single()
        val closing = p.byRole(PresetRole.CLOSING_MESSAGE).clips.single()
        assertThat(p.splitRange(frameMusic.id)).isNull()
        assertThat(p.splitRange(closing.id)).isNull()
        assertThat(p.splitRange(ClipId("a"))).isNull()
        assertThrows(IllegalArgumentException::class.java) { p.splitClip(closing.id, 1_000, ClipId("x")) }
        assertThrows(IllegalArgumentException::class.java) { p.splitClip(frameMusic.id, 1_000, ClipId("x")) }
        assertThrows(IllegalArgumentException::class.java) { p.splitClip(ClipId("short"), 75, ClipId("x")) }
        assertThrows(IllegalArgumentException::class.java) { p.splitClip(ClipId("ok"), 99, ClipId("x")) }
        // A sound that repeats (only the preset's frame music does) and one that follows the video never split, wherever it is.
        val repeating =
            p.copy(
                tracks =
                    p.tracks.map { t ->
                        t.copy(
                            clips =
                                t.clips.map {
                                    if (it.id ==
                                        ClipId("ok")
                                    ) {
                                        (it as AudioClip).copy(repeat = true)
                                    } else {
                                        it
                                    }
                                },
                        )
                    },
            )
        assertThat(repeating.splitRange(ClipId("ok"))).isNull()
        val anchored =
            p.copy(
                tracks =
                    p.tracks.map { t ->
                        t.copy(
                            clips =
                                t.clips.map {
                                    if (it.id ==
                                        ClipId("ok")
                                    ) {
                                        (it as AudioClip).copy(anchor = SpanAnchor.Ending)
                                    } else {
                                        it
                                    }
                                },
                        )
                    },
            )
        assertThat(anchored.splitRange(ClipId("ok"))).isNull()
    }

    @Test
    fun `a looped video and a slow one have the same limits as before on MAIN`() {
        val v = ClipId("v")
        val p = Fixtures.blankWith(Fixtures.video("v", 10_000), ids = ids)
        assertThat(p.splitRange(v)).isEqualTo(100L..9_900L)
        assertThat(p.setLoops(v, 2).splitRange(v)).isNull()
        assertThat(p.setSpeed(v, Speed.X0_25).splitRange(v)).isEqualTo(400L..39_600L)
        assertThat(p.trimVideo(v, 0, 150).splitRange(v)).isNull()
    }
}
