package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.record.OtherAppClip
import com.itsluminous.clearmovie.data.record.OtherAppTarget
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.EditResult
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.Fixtures.assertValid
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectEditor
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.addRecordings
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.recordingClip
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Clips recorded from another app going on the open video (cm-record-other-app), one undo step each. */
@OptIn(ExperimentalCoroutinesApi::class)
class OtherAppPlacementTest {
    private val ids = SequentialIds("p")
    private val me = ProjectId("me")
    private val voice = TrackId("voice1")

    private fun file(n: Int) = MediaRef.Copied(VoiceRecordingFiles.nameFor("clip${n}abcdefgh"))

    /** MAIN with one 20 s photo and a voice row. */
    private fun video(): Project =
        Fixtures
            .blankWith(Fixtures.photo("a", 20_000), ids = ids)
            .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voice)
            .assertValid()

    private class Harness(
        start: Project,
    ) {
        var project = start
        val steps = mutableListOf<Project>()
        val placed = mutableListOf<ClipId>()
        val notes = mutableListOf<Pair<OtherAppNote, Long>>()
        val channel = Channel<OtherAppClip>(Channel.UNLIMITED)
    }

    private fun kotlinx.coroutines.test.TestScope.harness(
        start: Project = video(),
        endMs: Long? = 20_000,
    ): Pair<Harness, OtherAppPlacement> {
        val h = Harness(start)
        val placement =
            OtherAppPlacement(
                this.backgroundScope,
                me,
                h.channel.receiveAsFlow(),
                videoEndMs = { endMs },
                place = { clip, row ->
                    h.steps += h.project
                    h.project = h.project.addRecordings(listOf(clip), row, ids).assertValid()
                    true
                },
                onPlaced = { h.placed += it },
                onNote = { n, ms -> h.notes += n to ms },
                ids = ids,
            )
        return h to placement
    }

    @Test
    fun `each clip goes on the row it was asked from, one after another, one change each`() =
        runTest(UnconfinedTestDispatcher()) {
            val (h, placement) = harness()
            val target = OtherAppTarget(me, voice, 3_000)
            placement.started(target)
            h.channel.send(OtherAppClip.Saved(target, file(1), 4_000))
            h.channel.send(OtherAppClip.Saved(target, file(2), 2_500))
            val clips =
                h.project
                    .requireTrack(voice)
                    .clips
                    .map { it as AudioClip }
            assertThat(clips.map { it.startMs }).containsExactly(3_000L, 7_000L).inOrder()
            assertThat(clips.map { it.durationMs }).containsExactly(4_000L, 2_500L).inOrder()
            assertThat(clips.map { it.media }).containsExactly(file(1), file(2)).inOrder()
            // One change per clip: undoing one leaves the other.
            assertThat(h.steps).hasSize(2)
            assertThat(h.steps[1].requireTrack(voice).clips).hasSize(1)
            assertThat(h.placed).hasSize(2)
            assertThat(h.notes).isEmpty()
        }

    @Test
    fun `a clip longer than the video left is cut there, the file keeps it all, and that is said`() =
        runTest(UnconfinedTestDispatcher()) {
            val (h, placement) = harness()
            val target = OtherAppTarget(me, voice, 15_000)
            placement.started(target)
            h.channel.send(OtherAppClip.Saved(target, file(1), 9_000))
            val clip =
                h.project
                    .requireTrack(voice)
                    .clips
                    .single() as AudioClip
            assertThat(clip.durationMs).isEqualTo(5_000)
            assertThat(clip.sourceDurationMs).isEqualTo(9_000)
            assertThat(h.notes).containsExactly(OtherAppNote.CUT to 5_000L)
        }

    @Test
    fun `once the video is used up the next clip goes back to the playhead, on another voice row`() =
        runTest(UnconfinedTestDispatcher()) {
            val (h, placement) = harness()
            val target = OtherAppTarget(me, voice, 2_000)
            placement.started(target)
            h.channel.send(OtherAppClip.Saved(target, file(1), 18_000))
            h.channel.send(OtherAppClip.Saved(target, file(2), 3_000))
            val voices = h.project.tracks.filter { it.audioRole == AudioRole.VOICE }
            assertThat(voices).hasSize(2)
            assertThat(voices.flatMap { it.clips }.map { it.startMs }).containsExactly(2_000L, 2_000L)
        }

    @Test
    fun `a clip that heard nothing, failed or was too short adds nothing and is said`() =
        runTest(UnconfinedTestDispatcher()) {
            val (h, placement) = harness()
            val target = OtherAppTarget(me, voice, 0)
            placement.started(target)
            h.channel.send(OtherAppClip.Silent(target))
            h.channel.send(OtherAppClip.Failed(target))
            h.channel.send(OtherAppClip.TooShort(target))
            assertThat(h.project.requireTrack(voice).clips).isEmpty()
            assertThat(h.steps).isEmpty()
            assertThat(h.notes.map { it.first })
                .containsExactly(OtherAppNote.SILENT, OtherAppNote.FAILED, OtherAppNote.TOO_SHORT)
                .inOrder()
        }

    @Test
    fun `another video's clip is left alone`() =
        runTest(UnconfinedTestDispatcher()) {
            val (h, _) = harness()
            h.channel.send(OtherAppClip.Saved(OtherAppTarget(ProjectId("other"), voice, 0), file(1), 4_000))
            assertThat(h.steps).isEmpty()
            assertThat(h.notes).isEmpty()
        }

    @Test
    fun `with no video left at all the clip is not added and that is said`() =
        runTest(UnconfinedTestDispatcher()) {
            val (h, placement) = harness()
            val target = OtherAppTarget(me, voice, 19_500)
            placement.started(target)
            h.channel.send(OtherAppClip.Saved(target, file(1), 4_000))
            assertThat(h.steps).isEmpty()
            assertThat(h.notes).containsExactly(OtherAppNote.NO_ROOM to 0L)
        }

    @Test
    fun `the edit applies through an editor session as one step`() {
        // The editor's own place lambda is `edit { addRecordings(listOf(clip), row) }`: one change.
        val editor = ProjectEditor(video())
        val clip = requireNotNull(recordingClip(ClipId("c"), file(1), 0, 2_000, 20_000))
        assertThat(editor.edit { addRecordings(listOf(clip), voice, it) }).isEqualTo(EditResult.Applied)
        assertThat(editor.project.requireTrack(voice).clips).hasSize(1)
        assertThat(editor.undo()).isTrue()
        assertThat(editor.project.requireTrack(voice).clips).isEmpty()
    }
}
