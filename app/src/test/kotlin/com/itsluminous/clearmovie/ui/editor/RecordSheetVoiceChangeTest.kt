package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.voice.PackAddResult
import com.itsluminous.clearmovie.data.voice.SpokenVoice
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.addRecording
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.recordingClip
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import com.itsluminous.clearmovie.testing.ScreenSize
import com.itsluminous.clearmovie.ui.editor.timeline.EditAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InputStream

/**
 * The Record voice sheet and a voice item's bar with Settings' Change voice off and on
 * (cm-voice-toggle): off, the sheet has Record voice alone, with no voice to pick and no
 * typed words, and a voice item has no Change voice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class RecordSheetVoiceChangeTest {
    @get:Rule
    val compose = createComposeRule()

    private val voiceRow = TrackId("voice")
    private val recording = RECORDING

    private val project: Project =
        ProjectFactory
            .blank(ProjectId("p"), SequentialIds("e"))
            .addToMain(listOf(Fixtures.photo("p1", 8_000)))
            .addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
            .addRecording(requireNotNull(recordingClip(ClipId("rec"), recording, 1_000, 3_000, 8_000)), voiceRow)

    /** Tools where the pack is here and runs, so only the switch decides what shows. */
    private object Tools : VoiceTools {
        override val manifest =
            VoicePackManifest(VoicePackManifest.NAME, 1, listOf(VoicePackFile("voices.zip", VoicePackFile.VOICES, 1, 1, 1, "a".repeat(64))))
        override val supported = true
        override val engineWorks: Boolean? = true

        override fun missing(
            speech: SpokenLanguage?,
            voice: VoiceChoice?,
        ) = emptyList<VoicePackFile>()

        override fun addPackFiles(
            sources: List<() -> InputStream?>,
            progress: (Float) -> Unit,
        ) = PackAddResult(emptyList(), 0)

        override fun packBytes() = 1L

        override fun removePack() = Unit

        override fun recognize(
            projectId: ProjectId,
            media: MediaRef.Copied,
            language: SpokenLanguage,
            progress: (Float) -> Unit,
        ) = emptyList<VoicePhrase>()

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ) = SpokenVoice(RECORDING, phrases, lengthMs ?: 1000, emptyList())
    }

    private fun show(changeVoice: Boolean?): Pair<EditorHarness, VoiceChoiceController> {
        val h = EditorHarness(project, null)
        val c =
            VoiceChoiceController(
                CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                Tools,
                ProjectId("p"),
                project = { h.project },
                edit = { true },
                onNote = {},
                onCheckWords = {},
                onInserted = {},
                io = Dispatchers.Unconfined,
                changeVoice = changeVoice,
            )
        h.voices = c
        compose.setContent { h.At(ScreenSize.EXPANDED, 1f) }
        compose.waitForIdle()
        return h to c
    }

    private fun openSheet(h: EditorHarness) {
        compose.runOnIdle { h.state!!.panel = OpenPanel(Panel.INSERT, trackId = voiceRow, atMs = 0) }
        compose.waitForIdle()
    }

    private fun exists(tag: String) =
        compose
            .onAllNodes(
                androidx.compose.ui.test
                    .hasTestTag(tag),
            ).fetchSemanticsNodes()
            .isNotEmpty()

    @Test
    fun `off, the sheet offers Record voice alone`() {
        val (h, _) = show(changeVoice = false)
        openSheet(h)
        compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo()
        assertThat(exists(VOICE_CHOICE_TAG)).isFalse()
        assertThat(exists(VOICE_LANGUAGE_TAG)).isFalse()
        assertThat(exists(insertOptionTag(TYPE_WORDS_OPTION))).isFalse()
    }

    @Test
    fun `on, the sheet has the voice, then Type the words once a voice is chosen`() {
        val (h, c) = show(changeVoice = true)
        openSheet(h)
        compose.onNodeWithTag(VOICE_CHOICE_TAG).performScrollTo()
        assertThat(exists(insertOptionTag(TYPE_WORDS_OPTION))).isFalse()
        compose.runOnIdle { c.choose(VoiceChoice.BRITISH_MALE) }
        compose.waitForIdle()
        assertThat(exists(VOICE_LANGUAGE_TAG)).isTrue()
        compose.onNodeWithTag(insertOptionTag(TYPE_WORDS_OPTION)).performScrollTo()
        compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo()
    }

    @Test
    fun `not read yet, the sheet shows no voice until it is, then shows it when on`() {
        val (h, c) = show(changeVoice = null)
        openSheet(h)
        assertThat(exists(VOICE_CHOICE_TAG)).isFalse()
        compose.runOnIdle { c.setChangeVoice(true) }
        compose.waitForIdle()
        assertThat(exists(VOICE_CHOICE_TAG)).isTrue()
    }

    @Test
    fun `turned off while the sheet is open, the voice goes from it`() {
        val (h, c) = show(changeVoice = true)
        openSheet(h)
        compose.runOnIdle { c.choose(VoiceChoice.BRITISH_MALE) }
        compose.waitForIdle()
        assertThat(exists(insertOptionTag(TYPE_WORDS_OPTION))).isTrue()
        compose.runOnIdle { c.setChangeVoice(false) }
        compose.waitForIdle()
        assertThat(exists(VOICE_CHOICE_TAG)).isFalse()
        assertThat(exists(insertOptionTag(TYPE_WORDS_OPTION))).isFalse()
        compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo()
    }

    @Test
    fun `a voice item's bar has Change voice only while the switch is on`() {
        val on = timedBar(project, project.clip(ClipId("rec"))!!, changeVoice = true).map { it.action }
        val off = timedBar(project, project.clip(ClipId("rec"))!!, changeVoice = false).map { it.action }
        assertThat(on).contains(EditAction.CHANGE_VOICE)
        assertThat(off).doesNotContain(EditAction.CHANGE_VOICE)
        assertThat(off).containsExactlyElementsIn(on - EditAction.CHANGE_VOICE)
    }

    @Test
    fun `with the switch off, an open voice panel closes`() {
        val (h, c) = show(changeVoice = true)
        compose.runOnIdle {
            h.state!!.selected = ClipId("rec")
            h.state!!.panel = OpenPanel(Panel.VOICE, ClipId("rec"))
        }
        compose.waitForIdle()
        assertThat(h.state!!.panel?.panel).isEqualTo(Panel.VOICE)
        compose.runOnIdle { c.setChangeVoice(false) }
        compose.waitForIdle()
        assertThat(h.state!!.panel).isNull()
    }

    private companion object {
        val RECORDING = MediaRef.Copied(VoiceRecordingFiles.nameFor("abcd1234efgh5678"))
    }
}
