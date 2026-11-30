package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.addRecording
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.recordingClip
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Split on items off MAIN (cm-split-all-audio-video): a picture-in-picture
 * video, music and a voice item each have Split right after Trim, cut at the
 * playhead in one undo step, and a preset's own sound has none.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class SplitScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val ids = SequentialIds("k")
    private val voiceRow = TrackId("voice")
    private val recording = MediaRef.Copied(VoiceRecordingFiles.nameFor("abcd1234efgh5678"))

    private val project: Project =
        ProjectFactory
            .fromPreset(Fixtures.PROJECT_ID, Fixtures.preset, Fixtures.presetMedia, SequentialIds("e"))
            .addToMain(listOf(Fixtures.photo("p1", 20_000)))
            .addTimedClip(Fixtures.video("pv", 6000, pip = PipPlacement.DEFAULT).withStartMs(2_000), ids = ids)
            .addTimedClip(Fixtures.audio("m1", 8_000, 4000), AudioRole.MUSIC, ids)
            .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
            .addRecording(recordingClip(ClipId("rec"), recording, startMs = 1_000, recordedMs = 5_000, videoEndMs = 30_000)!!, voiceRow)

    private fun show(): EditorHarness {
        val h = EditorHarness(project, Fixtures.preset)
        compose.setContent { h.At(ScreenSize.COMPACT) }
        compose.waitForIdle()
        return h
    }

    private fun select(
        h: EditorHarness,
        id: ClipId,
    ) {
        compose.runOnIdle {
            h.state!!.selectedRow = null
            h.state!!.selected = id
        }
        compose.waitForIdle()
    }

    private fun barButton(action: EditAction) =
        compose.onNodeWithTag(barActionTag(action)).also {
            compose
                .onNode(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag(BAR_TAG)))
                .performScrollToNode(hasTestTag(barActionTag(action)))
        }

    /** The bar's buttons, left to right. */
    private fun barOrder(): List<String> {
        val tag = androidx.compose.ui.semantics.SemanticsProperties.TestTag
        return compose
            .onAllNodes(
                androidx.compose.ui.test.SemanticsMatcher("a bar button") { n ->
                    n.config.getOrElseNullable(tag) { null }?.startsWith("bar_action_") == true
                },
            ).fetchSemanticsNodes()
            .sortedBy { it.boundsInRoot.left }
            .map { it.config[tag] }
    }

    /** Split is the button right after Trim. */
    private fun assertSplitAfterTrim() {
        val order = barOrder()
        assertThat(order.indexOf(barActionTag(EditAction.SPLIT))).isEqualTo(order.indexOf(barActionTag(EditAction.TRIM)) + 1)
    }

    private fun left(action: EditAction) =
        compose
            .onNodeWithTag(barActionTag(action))
            .fetchSemanticsNode()
            .boundsInRoot.left

    @Test
    fun `a picture-in-picture video, music and a voice item split at the playhead, each in one undo step`() {
        val h = show()
        val cases = listOf(ClipId("pv") to 5_000L, ClipId("m1") to 9_500L, ClipId("rec") to 3_000L)
        for ((id, at) in cases) {
            val before = h.project
            val item = before.requireClip(id)
            val row = before.trackOf(id)!!.id
            h.playheadUs = at * 1000
            select(h, id)
            assertSplitAfterTrim()
            barButton(EditAction.SPLIT).assertIsEnabled().performClick()
            compose.waitForIdle()
            compose.onNodeWithTag(PANEL_DONE_TAG).performClick()
            compose.waitForIdle()
            val parts = h.project.requireTrack(row).clips
            assertThat(parts).hasSize(2)
            assertThat(parts.first().id).isEqualTo(id)
            assertThat(parts.first().startMs to parts.first().endMs).isEqualTo(item.startMs to at)
            assertThat(parts.last().startMs to parts.last().endMs).isEqualTo(at to item.endMs)
            when (item) {
                is VideoClip -> assertThat((parts.last() as VideoClip).trimStartMs).isEqualTo(at - item.startMs)
                is AudioClip -> assertThat((parts.last() as AudioClip).trimStartMs).isEqualTo(at - item.startMs)
                else -> error("unexpected $item")
            }
            // One undo step gives the one item back.
            compose.runOnIdle { h.actions.undo() }
            compose.waitForIdle()
            assertThat(h.project).isEqualTo(before)
        }
    }

    @Test
    fun `the cut starts at the playhead only where a cut can go, else in the item's middle, and opening never moves the playhead`() {
        val h = show()
        // At the item's start (where the playhead is after a split, or at 0:00), at its end, and outside it.
        for (playheadMs in listOf(8_000L, 12_000L, 20_000L)) {
            val before = h.project
            h.playheadUs = playheadMs * 1000
            select(h, ClipId("m1"))
            barButton(EditAction.SPLIT).performClick()
            compose.waitForIdle()
            assertThat(h.playheadUs).isEqualTo(playheadMs * 1000)
            compose.onNodeWithTag(PANEL_DONE_TAG).performClick()
            compose.waitForIdle()
            val parts = h.project.trackOf(ClipId("m1"))!!.clips
            assertThat(parts.map { it.startMs to it.endMs }).containsExactly(8_000L to 10_000L, 10_000L to 12_000L).inOrder()
            compose.runOnIdle { h.actions.undo() }
            compose.waitForIdle()
            assertThat(h.project).isEqualTo(before)
        }
    }

    @Test
    fun `the bar orders a video Trim, Split, Add caption, Rotate, Fill or fit, and the closing message has no Split`() {
        val h = show()
        select(h, ClipId("pv"))
        val order = listOf(EditAction.TRIM, EditAction.SPLIT, EditAction.ADD_CAPTION, EditAction.ROTATE, EditAction.FIT).map(::left)
        assertThat(order).isInStrictOrder()
        val closing =
            h.project.tracks
                .single { it.presetRole == PresetRole.CLOSING_MESSAGE }
                .clips
                .single()
        select(h, closing.id)
        compose.onNodeWithTag(barActionTag(EditAction.TRIM)).assertExists()
        compose.onNodeWithTag(barActionTag(EditAction.SPLIT)).assertDoesNotExist()
    }

    @Test
    fun `while words are found or a voice made, a voice item's Split is greyed, and music keeps it`() {
        val bar =
            listOf(
                com.itsluminous.clearmovie.ui.editor.timeline
                    .BarAction(EditAction.TRIM),
                com.itsluminous.clearmovie.ui.editor.timeline
                    .BarAction(EditAction.SPLIT),
            )

        fun split(
            work: VoiceWork?,
            voice: Boolean,
        ) = bar.splitOffWhileVoiceWork(work, voice).single { it.action == EditAction.SPLIT }.enabled
        val rec = ClipId("rec")
        assertThat(split(VoiceWork.Recognizing(rec), voice = true)).isFalse()
        assertThat(split(VoiceWork.Voicing(rec), voice = true)).isFalse()
        assertThat(split(VoiceWork.Voicing(null), voice = true)).isFalse()
        assertThat(split(VoiceWork.Stopping(VoiceWork.Recognizing(rec)), voice = true)).isFalse()
        assertThat(split(VoiceWork.AddingPack(0.5f), voice = true)).isTrue()
        assertThat(split(VoiceWork.Stopping(VoiceWork.AddingPack(0.5f)), voice = true)).isTrue()
        assertThat(split(null, voice = true)).isTrue()
        assertThat(split(VoiceWork.Recognizing(rec), voice = false)).isTrue()
        // Trim is never touched.
        assertThat(bar.splitOffWhileVoiceWork(VoiceWork.Recognizing(rec), true).single { it.action == EditAction.TRIM }.enabled).isTrue()
    }

    @Test
    fun `an item too short to cut keeps Split in its place, greyed out`() {
        val short = project.addTimedClip(Fixtures.audio("tiny", 15_000, 150), AudioRole.MUSIC, ids)
        val h = EditorHarness(short, Fixtures.preset)
        compose.setContent { h.At(ScreenSize.COMPACT) }
        compose.waitForIdle()
        select(h, ClipId("tiny"))
        assertSplitAfterTrim()
        compose.onNodeWithTag(barActionTag(EditAction.SPLIT)).assertIsNotEnabled()
    }
}
