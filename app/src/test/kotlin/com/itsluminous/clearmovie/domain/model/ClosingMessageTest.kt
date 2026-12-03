package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Fixtures.assertValid
import com.itsluminous.clearmovie.domain.model.Fixtures.byRole
import com.itsluminous.clearmovie.domain.model.Fixtures.trackOfType
import com.itsluminous.clearmovie.domain.model.Fixtures.withFrameMusicRow
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The closing message (cm-ending-audio): a preset's spoken ending is a voice item on its own voice row, pinned to the
 * end of the video over the last photos and videos, and never a held frame on MAIN.
 */
class ClosingMessageTest {
    private val ids = SequentialIds("cm")

    /** The preset project (intro 6.5 s, spoken ending 6 s) with a 3 s photo, a 4 s video and a 3 s photo. */
    private val base =
        Fixtures
            .presetProject()
            .addToMain(listOf(Fixtures.photo("a"), Fixtures.video("b", 4000), Fixtures.photo("c")), ids = ids)
            .assertValid()

    private val Project.closing: AudioClip get() = requireNotNull(closingMessage())

    /** The closing message ends with the video and plays all its 6 s, unless the video is shorter. */
    private fun Project.assertPinned(lengthMs: Long = 6000): Project {
        assertValid()
        val c = closing
        assertThat(c.endMs).isEqualTo(totalDurationMs())
        assertThat(c.durationMs).isEqualTo(minOf(lengthMs, totalDurationMs()))
        assertThat(c.startMs).isEqualTo(totalDurationMs() - c.durationMs)
        assertThat(c.detachedStartOffsetMs to c.detachedEndOffsetMs).isEqualTo(null to null)
        assertThat(mainClips.none { it is EndingClip }).isTrue()
        return this
    }

    @Test
    fun `a spoken ending is a voice item over the last items, adding no time to the video`() {
        val main = base.mainClips
        assertThat(main.map { it.id.value }.drop(1)).containsExactly("a", "b", "c").inOrder()
        // Intro 6.5 s and 10 s of photos and videos: 16.5 s, the ending's 6 s inside it.
        assertThat(base.totalDurationMs()).isEqualTo(16_500)
        val row = base.byRole(PresetRole.CLOSING_MESSAGE)
        assertThat(row.type).isEqualTo(TrackType.AUDIO)
        assertThat(row.audioRole).isEqualTo(AudioRole.VOICE)
        assertThat(row.clips).containsExactly(base.closing)
        assertThat(base.closing.startMs to base.closing.endMs).isEqualTo(10_500L to 16_500L)
        assertThat(base.closing.media).isEqualTo(MediaRef.Preset(PresetSlot.ENDING))
        base.assertPinned()
        // Nothing leads into it: the last photo has no transition to give it.
        assertThat(main.last().transitionToNext).isNull()
        // The frame and its music run to the video's end, under the closing message.
        assertThat(
            base
                .byRole(PresetRole.FRAME)
                .clips
                .single()
                .endMs,
        ).isEqualTo(16_500)
        // The frame plays its own sound: there is no frame music row (cm-frame-item-controls).
        assertThat(base.tracks.none { it.presetRole == PresetRole.FRAME_MUSIC }).isTrue()
        // A video ending stays on MAIN, after the last item, with no closing message.
        val video = Fixtures.videoEndingProject()
        assertThat(video.mainClips.last()).isInstanceOf(EndingClip::class.java)
        assertThat(video.closingMessage()).isNull()
    }

    @Test
    fun `it moves with the video's end when items are added, removed, trimmed, reordered or change speed`() {
        val added = base.addToMain(listOf(Fixtures.photo("d", 5000)), ids = ids).assertPinned()
        assertThat(added.closing.endMs).isEqualTo(21_500)
        val inserted = base.insertAt(base.main.id, ClipId("a"), Side.AFTER, Fixtures.photo("e", 2000), ids).assertPinned()
        assertThat(inserted.closing.endMs).isEqualTo(18_500)
        val removed = base.deleteClip(ClipId("c")).assertPinned()
        assertThat(removed.closing.endMs).isEqualTo(13_500)
        val trimmed = base.trimVideo(ClipId("b"), 1000, 3000).assertPinned()
        assertThat(trimmed.closing.endMs).isEqualTo(14_500)
        val reordered = base.moveMainClip(ClipId("c"), 0).assertPinned()
        assertThat(reordered.closing).isEqualTo(base.closing)
        val faster = base.setSpeed(ClipId("b"), Speed.X2).assertPinned()
        assertThat(faster.closing.endMs).isEqualTo(14_500)
        val slower = base.setSpeed(ClipId("b"), Speed.X0_5).assertPinned()
        assertThat(slower.closing.endMs).isEqualTo(20_500)
        val looped = base.setLoops(ClipId("b"), 2).assertPinned()
        assertThat(looped.closing.endMs).isEqualTo(20_500)
        val longerPhoto = base.setPhotoDuration(ClipId("c"), 7000).assertPinned()
        assertThat(longerPhoto.closing.endMs).isEqualTo(20_500)
        val split = base.splitClip(ClipId("b"), 2000, ClipId("b2")).assertPinned()
        assertThat(split.closing).isEqualTo(base.closing)
        val duplicated = base.duplicateClip(ClipId("a"), ClipId("a2")).assertPinned()
        assertThat(duplicated.closing.endMs).isEqualTo(19_500)
        val replaced = base.replaceMainItem(ClipId("c"), Fixtures.video("v", 8000)).assertPinned()
        assertThat(replaced.closing.endMs).isEqualTo(21_500)
        val crossfaded = base.applyTransitionToAll(Transition(TransitionKind.CROSSFADE, 500)).assertPinned()
        assertThat(crossfaded.closing.endMs).isEqualTo(16_500 - 3 * 500)
        val noIntro = base.deleteClip(base.mainClips.first().id).assertPinned()
        assertThat(noIntro.closing.endMs).isEqualTo(10_000)
    }

    @Test
    fun `in a video shorter than it, it starts with the video and is cut at its end, and comes back whole`() {
        // Only the intro: 6.5 s, longer than the 6 s speech.
        val introOnly = Fixtures.presetProject().assertPinned()
        assertThat(introOnly.closing.startMs to introOnly.closing.endMs).isEqualTo(500L to 6500L)
        // No intro and one 4 s photo: the speech starts at 0 and is cut at 4 s, its file kept whole.
        val short =
            Fixtures
                .presetProject()
                .addToMain(listOf(Fixtures.photo("only", 4000)), ids = ids)
                .let { it.deleteClip(it.mainClips.first().id) }
                .assertPinned()
        assertThat(short.closing.startMs to short.closing.durationMs).isEqualTo(0L to 4000L)
        assertThat(short.closing.trimStartMs to short.closing.trimEndMs).isEqualTo(0L to 6000L)
        // An empty video: there, but no time long.
        val empty = short.deleteClip(ClipId("only")).assertPinned()
        assertThat(empty.closing.durationMs).isEqualTo(0)
        // Longer again: all of it is back.
        val back = empty.addToMain(listOf(Fixtures.photo("again", 9000)), ids = ids).assertPinned()
        assertThat(back.closing.startMs to back.closing.endMs).isEqualTo(3000L to 9000L)
        // Its fades shrink to fit what is left of it, as the frame music's do when the video gets shorter.
        val faded = base.setAudioFades(base.closing.id, 2000, 2000)
        val cut =
            faded
                .deleteClip(base.mainClips.first().id)
                .deleteClip(ClipId("b"))
                .deleteClip(ClipId("c"))
                .assertPinned()
        assertThat(cut.closing.fadeInMs + cut.closing.fadeOutMs).isAtMost(cut.closing.durationMs)
    }

    @Test
    fun `it is never moved, nudged, resized or taken to another row, and Trim keeps it at the end`() {
        val p = base.addRow(TrackType.AUDIO, AudioRole.VOICE, id = TrackId("mine"))
        val id = p.closing.id
        assertThrows(IllegalArgumentException::class.java) { p.moveClip(id, 0, ids = ids) }
        assertThrows(IllegalArgumentException::class.java) { p.moveClip(id, p.closing.startMs, TrackId("mine"), ids) }
        assertThrows(IllegalArgumentException::class.java) { p.moveClipToNewRow(id, ids) }
        assertThrows(IllegalArgumentException::class.java) { p.nudgeClip(id, 500) }
        assertThat(p.nudgedStart(id, -500)).isNull()
        assertThat(p.nudgedStart(id, 500)).isNull()
        // No handles: the timeline offers none, and a resize is refused.
        assertThat(p.resizeRange(id)).isNull()
        assertThat(p.resizeRanges(p.byRole(PresetRole.CLOSING_MESSAGE))).isEmpty()
        assertThrows(IllegalArgumentException::class.java) { p.resizeClip(id, ResizeEdge.START, 12_000) }
        // Trim plays less of it, still ending with the video.
        val trimmed = p.trimAudio(id, 2000, 6000).assertPinned(lengthMs = 4000)
        assertThat(trimmed.closing.startMs).isEqualTo(12_500)
        assertThat(trimmed.closing.trimStartMs).isEqualTo(2000)
        // Volume and fades are its own, and it keeps them wherever the end goes.
        val louder = p.setVolume(id, 3.0).setAudioFades(id, 300, 800).addToMain(listOf(Fixtures.photo("z")), ids = ids)
        louder.assertPinned()
        assertThat(louder.closing.volumeDb).isEqualTo(3.0)
        assertThat(louder.closing.fadeInMs to louder.closing.fadeOutMs).isEqualTo(300L to 800L)
    }

    @Test
    fun `Skip takes it and its row out, Replace plays another sound, and the user's voice goes on another row`() {
        val skipped = base.deleteClip(base.closing.id).assertValid()
        assertThat(skipped.closingMessage()).isNull()
        assertThat(skipped.tracks.none { it.presetRole == PresetRole.CLOSING_MESSAGE }).isTrue()
        assertThat(skipped.totalDurationMs()).isEqualTo(base.totalDurationMs())
        val mine = MediaRef.Copied("thanks.m4a")
        val replaced = base.replacePresetPart(base.closing.id, mine, 3000).assertPinned(lengthMs = 3000)
        assertThat(replaced.closing.media).isEqualTo(mine)
        assertThat(replaced.closing.sourceDurationMs).isEqualTo(3000)
        assertThrows(
            IllegalArgumentException::class.java,
        ) { base.replacePresetPart(base.closing.id, MediaRef.Preset(PresetSlot.ENDING), 3000) }
        // A recording at the same time goes on a voice row of its own.
        val voice = Fixtures.audio("rec", 12_000, 2000)
        val recorded = base.addToTrack(base.byRole(PresetRole.CLOSING_MESSAGE).id, voice, 12_000, ids).assertPinned()
        val landed = recorded.trackOf(ClipId("rec"))!!
        assertThat(landed.presetRole).isNull()
        assertThat(landed.audioRole).isEqualTo(AudioRole.VOICE)
    }

    @Test
    fun `the editor's undo steps keep it pinned`() {
        val editor = ProjectEditor(base, ids)
        assertThat(editor.edit { addToMain(listOf(Fixtures.photo("d", 5000)), ids = ids) }).isEqualTo(EditResult.Applied)
        editor.project.assertPinned()
        assertThat(editor.edit { moveClip(closing.id, 0, ids = ids) }).isNotEqualTo(EditResult.Applied)
        assertThat(editor.undo()).isTrue()
        assertThat(editor.project).isEqualTo(base)
    }

    @Test
    fun `validation refuses a spoken ending on MAIN, a closing message off the end, and one with a dragged side`() {
        val main = base.main
        val held = EndingClip(ClipId("held"), 6000, EndingKind.AUDIO)
        val onMain = base.withTrackClips(main.id, main.clips + held)
        assertThat(onMain.validate().map { it.rule }).contains(Violation.Rule.CLIP_KIND)
        val row = base.byRole(PresetRole.CLOSING_MESSAGE)
        val early = base.withTrackClips(row.id, listOf(base.closing.copy(startMs = 0)))
        assertThat(early.validate().map { it.rule }).contains(Violation.Rule.ANCHOR)
        val dragged = base.withTrackClips(row.id, listOf(base.closing.copy(detachedStartOffsetMs = 500)))
        assertThat(dragged.validate().map { it.rule }).contains(Violation.Rule.ANCHOR)
        // Normalising puts it back.
        assertThat(early.normalized()).isEqualTo(base)
        assertThat(dragged.normalized()).isEqualTo(base)
    }

    // ---------------------------------------------------------------- reading a project stored before schema 10

    /** [p] as 0.0.7 and earlier stored it: the spoken ending also held the last frame on MAIN, under the speech. */
    private fun legacy(
        p: Project,
        closing: (AudioClip, Long) -> AudioClip = { c, start -> c.copy(startMs = start) },
        more: (Project) -> Project = { it },
    ): String {
        val text = ProjectCodec().encode(legacyProject(p, closing, more))
        return text.replace("\"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION}", "\"schemaVersion\": 8")
    }

    /** The project [legacy] stores: with its frame's sound as a frame music row too, as 0.0.7 had it (cm-frame-item-controls). */
    private fun legacyProject(
        project: Project,
        closing: (AudioClip, Long) -> AudioClip = { c, start -> c.copy(startMs = start) },
        more: (Project) -> Project = { it },
    ): Project {
        val p = if (project.tracks.any { it.presetRole == PresetRole.FRAME }) project.withFrameMusicRow() else project
        val total = p.totalDurationMs()
        val held = EndingClip(ClipId("held"), p.closing.sourceDurationMs, EndingKind.AUDIO)
        val lastTransition = Transition(TransitionKind.CROSSFADE, 600)
        val main = p.main.clips.dropLast(1) + (p.main.clips.last() as MainClip).withTransition(lastTransition) + held
        val endingStart = total - lastTransition.durationMs
        val tracks =
            p.tracks.map { t ->
                when {
                    t.type == TrackType.MAIN -> {
                        t.copy(clips = main)
                    }

                    t.presetRole == PresetRole.CLOSING_MESSAGE -> {
                        t.copy(clips = t.clips.map { closing(it as AudioClip, endingStart) })
                    }

                    else -> {
                        t
                    }
                }
            }
        return more(p.copy(tracks = tracks))
    }

    private fun read(text: String): ProjectDecodeResult.Ok {
        val result = ProjectCodec().decode(text)
        assertThat(result).isInstanceOf(ProjectDecodeResult.Ok::class.java)
        return result as ProjectDecodeResult.Ok
    }

    @Test
    fun `a 0_0_7 project's held ending leaves MAIN and its speech ends with the video, flagged to be saved back`() {
        val edited = base.setVolume(base.closing.id, -4.0).setAudioFades(base.closing.id, 200, 400)
        val stored = legacy(edited)
        assertThat(stored).contains("\"kind\": \"audio\"")
        val result = read(stored)
        assertThat(result.fromVersion).isEqualTo(8)
        assertThat(result.repaired).isTrue()
        val p = result.project.assertPinned()
        // The user's edits are kept: the speech's level and fades, and every item on MAIN in its place.
        assertThat(p).isEqualTo(edited)
        assertThat(p.mainClips.map { it.id.value }.drop(1)).containsExactly("a", "b", "c").inOrder()
        // The transition into the held frame went with it.
        assertThat(p.mainClips.last().transitionToNext).isNull()
        // Saved back, it reads as it is, with nothing more to repair.
        val saved = ProjectCodec().encode(p)
        assertThat(saved).doesNotContain("\"kind\": \"audio\"")
        assertThat(read(saved).repaired).isFalse()
        assertThat(read(saved).project).isEqualTo(p)
    }

    @Test
    fun `a 0_0_7 closing message that was dragged, trimmed or freed is pinned again, keeping its trim`() {
        val edited = base.trimAudio(base.closing.id, 1000, 5000)
        // Dragged: a side kept as a distance from the held frame's edge.
        val dragged =
            read(
                legacy(edited, closing = {
                    c,
                    start,
                    ->
                    c.copy(startMs = start + 500, durationMs = 3500, detachedStartOffsetMs = 500)
                }),
            )
        dragged.project.assertPinned(lengthMs = 4000)
        assertThat(dragged.project).isEqualTo(edited)
        // Moved by hand, it had lost its anchor: it is the closing message all the same.
        val freed = read(legacy(edited, closing = { c, _ -> c.copy(startMs = 2000, anchor = null) }))
        freed.project.assertPinned(lengthMs = 4000)
        assertThat(freed.project).isEqualTo(edited)
    }

    @Test
    fun `a 0_0_7 item the user put over the held frame moves with the closing message, unless it would overlap`() {
        val end = base.totalDurationMs()
        // The held frame took 6 s less the 0.6 s crossfade into it.
        val heldMs = 6000 - 600
        val text = base.trackOfType(TrackType.TEXT)
        val earlier = TextClip(ClipId("earlier"), end - 5000, 4000, "Lovely")
        val thanks = TextClip(ClipId("thanks"), end + 1000, 3000, "Thank you")
        val voiceRow = TrackId("voices")
        val said = Fixtures.audio("said", end + 500, 2000)
        val pip = Fixtures.photo("pip", 2000, PipPlacement.DEFAULT).withStartMs(end + 200)
        val pipRow = TrackId("pips")
        val stored =
            legacy(base, more = { old ->
                old
                    .copy(
                        tracks =
                            old.tracks.map { if (it.id == text.id) it.copy(clips = listOf(earlier, thanks)) else it } +
                                Track(voiceRow, TrackType.AUDIO, clips = listOf(said), audioRole = AudioRole.VOICE) +
                                Track(pipRow, TrackType.VISUAL, clips = listOf(pip)),
                        stacking = old.stacking + pipRow,
                    )
            })
        val p = read(stored).project.assertPinned()
        // The voice and the picture in picture were wholly over the held frame: they keep their place before the end.
        assertThat(p.requireClip(ClipId("said")).startMs).isEqualTo(end + 500 - heldMs)
        assertThat(p.requireClip(ClipId("pip")).startMs).isEqualTo(end + 200 - heldMs)
        assertThat(p.trackOf(ClipId("said"))!!.id).isEqualTo(voiceRow)
        // Moved, "Thank you" would cover "Lovely": that row keeps its items where they were.
        assertThat(p.requireClip(ClipId("thanks")).startMs).isEqualTo(end + 1000)
        assertThat(p.requireClip(ClipId("earlier")).startMs).isEqualTo(end - 5000)
    }

    @Test
    fun `a 0_0_7 item over the held frame keeps its place against a trimmed speech, from the frame's first moment`() {
        val end = base.totalDurationMs()
        // The speech trimmed to 4 s: it started where the held frame did (0.6 s before the end, under the crossfade)
        // and now starts 4 s before the end, so items over it move 3.4 s earlier.
        val trimmed = base.trimAudio(base.closing.id, 1000, 5000)
        val atFrameStart = TextClip(ClipId("first"), end - 600, 1500, "Thank you")
        val later = Fixtures.audio("later", end + 1000, 1000)
        val stored =
            legacy(trimmed, more = { old ->
                val text = old.trackOfType(TrackType.TEXT)
                old.copy(
                    tracks =
                        old.tracks.map { if (it.id == text.id) it.copy(clips = listOf(atFrameStart)) else it } +
                            Track(TrackId("voices"), TrackType.AUDIO, clips = listOf(later), audioRole = AudioRole.VOICE),
                )
            })
        val p = read(stored).project.assertPinned(lengthMs = 4000)
        assertThat(p.closing.startMs).isEqualTo(end - 4000)
        assertThat(p.requireClip(ClipId("first")).startMs).isEqualTo(end - 600 - 3400)
        assertThat(p.requireClip(ClipId("later")).startMs).isEqualTo(end + 1000 - 3400)
    }

    @Test
    fun `a 0_0_7 file the move would make unreadable is read without moving anything`() {
        val end = base.totalDurationMs()
        // A picture in picture over the held frame with its own caption, and a caption where the move would put that one.
        val pip = Fixtures.photo("pip", 2000, PipPlacement.DEFAULT).withStartMs(end + 200)
        val pipRow = TrackId("pips")
        val lovely = TextClip(ClipId("lovely"), end - 5500, 3000, "Lovely")
        val onPip = TextClip(ClipId("onpip"), end + 200, 2000, "Dadi", attachedTo = CaptionAttachment(ClipId("pip")))
        val add = { old: Project ->
            val text = old.trackOfType(TrackType.TEXT)
            old.copy(
                tracks =
                    old.tracks.map { if (it.id == text.id) it.copy(clips = listOf(lovely, onPip)) else it } +
                        Track(pipRow, TrackType.VISUAL, clips = listOf(pip)),
                stacking = old.stacking + pipRow,
            )
        }
        // The move is tried first: the picture moves, its caption follows it onto "Lovely", and that is refused.
        val tried = legacyProject(base, more = add).withSpokenEndingPinned(moveTail = true)
        assertThat(tried.requireClip(ClipId("pip")).startMs).isEqualTo(end + 200 - 5400)
        assertThat(tried.normalized(relocate = false).validate().map { it.rule }).contains(Violation.Rule.OVERLAP)
        val result = read(legacy(base, more = add))
        val p = result.project.assertPinned()
        assertThat(result.repaired).isTrue()
        // Moved 5.4 s, the picture's caption would cover "Lovely": so nothing moves, and the video still opens.
        assertThat(p.requireClip(ClipId("pip")).startMs).isEqualTo(end + 200)
        assertThat(p.requireClip(ClipId("onpip")).startMs).isEqualTo(end + 200)
        assertThat(p.requireClip(ClipId("lovely")).startMs).isEqualTo(end - 5500)
    }

    @Test
    fun `with a 0_0_7 speech dragged earlier than the held frame, items over the frame move by the frame's time`() {
        val end = base.totalDurationMs()
        val short = base.trimAudio(base.closing.id, 0, 2000)
        val later = Fixtures.audio("later", end + 1000, 1000)
        val stored =
            legacy(
                short,
                // Its start dragged 3 s before the held frame's: now it starts later than it did.
                closing = { c, start -> c.copy(startMs = start - 3000, detachedStartOffsetMs = -3000) },
                more = { old ->
                    old.copy(
                        tracks =
                            old.tracks + Track(TrackId("voices"), TrackType.AUDIO, clips = listOf(later), audioRole = AudioRole.VOICE),
                    )
                },
            )
        val p = read(stored).project.assertPinned(lengthMs = 2000)
        assertThat(p.requireClip(ClipId("later")).startMs).isEqualTo(end + 1000 - (6000 - 600))
    }

    @Test
    fun `it is never split`() {
        val refused = assertThrows(IllegalArgumentException::class.java) { base.splitClip(base.closing.id, 2000, ClipId("half")) }
        assertThat(refused).hasMessageThat().contains("closing message")
    }

    @Test
    fun `a 0_0_7 held ending whose speech was deleted leaves MAIN too, and a video ending is read as it was`() {
        val noSpeech = base.deleteClip(base.closing.id)
        val held = EndingClip(ClipId("held"), 6000, EndingKind.AUDIO)
        // As 0.0.7 stored them, with a frame music row (cm-frame-item-controls), which reading moves onto the frame.
        val olderNoSpeech = noSpeech.withFrameMusicRow()
        val stored =
            ProjectCodec()
                .encode(olderNoSpeech.withTrackClips(olderNoSpeech.main.id, olderNoSpeech.main.clips + held))
                .replace("\"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION}", "\"schemaVersion\": 9")
        val result = read(stored)
        assertThat(result.repaired).isTrue()
        assertThat(result.project).isEqualTo(noSpeech)
        // A video ending is MAIN's last item before and after.
        val video = Fixtures.videoEndingProject().addToMain(listOf(Fixtures.photo("a")), ids = ids)
        val old =
            ProjectCodec()
                .encode(
                    video.withFrameMusicRow(),
                ).replace("\"schemaVersion\": ${ProjectMigrations.CURRENT_VERSION}", "\"schemaVersion\": 9")
        val readVideo = read(old)
        // Its frame music row moved onto the frame, so it is saved back; MAIN is as it was.
        assertThat(readVideo.repaired).isTrue()
        assertThat(readVideo.project).isEqualTo(video)
        // The conversion changes nothing it does not need to.
        assertThat(base.withSpokenEndingPinned()).isSameInstanceAs(base)
        assertThat(video.withSpokenEndingPinned()).isSameInstanceAs(video)
    }

    @Test
    fun `a schema 10 file with a spoken ending on MAIN is refused, not quietly rewritten`() {
        val held = EndingClip(ClipId("held"), 6000, EndingKind.AUDIO)
        val bad = ProjectCodec().encode(base.withTrackClips(base.main.id, base.main.clips + held))
        val result = ProjectCodec().decode(bad)
        assertThat(result).isInstanceOf(ProjectDecodeResult.Failed::class.java)
        assertThat((result as ProjectDecodeResult.Failed).reason).isEqualTo(ProjectDecodeResult.Reason.INVALID)
    }
}
