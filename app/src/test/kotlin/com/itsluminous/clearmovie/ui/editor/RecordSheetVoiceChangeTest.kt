package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.voice.PackAddResult
import com.itsluminous.clearmovie.data.voice.SpokenVoice
import com.itsluminous.clearmovie.data.voice.VoiceSource
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fixtures
import com.itsluminous.clearmovie.domain.model.GeminiVoice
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
import com.itsluminous.clearmovie.domain.model.VoicePick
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
 * A voice row's sheet, the voice sheet and a voice item's bar with Settings' Change voice off
 * and on (cm-voice-toggle, cm-voice-pick-sheet): the row's sheet never has a voice to pick;
 * off, Record voice records at once, with no typed words, and a voice item has no Change voice;
 * on, Record voice first opens the voice sheet, language then voice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1300dp-h1300dp-xxhdpi")
class RecordSheetVoiceChangeTest {
    @get:Rule
    val compose = createComposeRule()

    private val voiceRow = TrackId("voice")

    /** What the controller gave the editor to keep with the video (cm-voice-pick-sheet). */
    private val kept = mutableListOf<VoicePick>()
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

    private fun show(
        changeVoice: Boolean?,
        tools: VoiceTools = Tools,
        others: List<VoiceSource> = emptyList(),
        io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Unconfined,
    ): Pair<EditorHarness, VoiceChoiceController> {
        val h = EditorHarness(project, null)
        val c =
            VoiceChoiceController(
                CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                tools,
                ProjectId("p"),
                project = { h.project },
                edit = { true },
                onNote = {},
                onCheckWords = {},
                onInserted = {},
                io = io,
                changeVoice = changeVoice,
                others = others,
                onPicked = { kept += it },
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

    private fun top(tag: String) =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .boundsInRoot.top

    @Test
    fun `off, the sheet offers what it adds with no voice, and Record voice records at once`() {
        val (h, _) = show(changeVoice = false)
        openSheet(h)
        compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo()
        assertThat(exists(VOICE_CHOICE_TAG)).isFalse()
        assertThat(exists(VOICE_LANGUAGE_TAG)).isFalse()
        assertThat(exists(insertOptionTag(TYPE_WORDS_OPTION))).isFalse()
        compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performClick()
        compose.waitForIdle()
        assertThat(h.calls).contains("recordVoice:voice:0")
        assertThat(h.state!!.panel).isNull()
    }

    @Test
    fun `on, the sheet has no voice fields, and Record voice asks language then voice before recording`() {
        val (h, c) = show(changeVoice = true)
        openSheet(h)
        // The sheet: only its four choices (cm-voice-pick-sheet).
        assertThat(exists(VOICE_CHOICE_TAG)).isFalse()
        assertThat(exists(VOICE_LANGUAGE_TAG)).isFalse()
        compose.onNodeWithTag(insertOptionTag(TYPE_WORDS_OPTION)).performScrollTo()
        compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(h.state!!.panel?.panel).isEqualTo(Panel.VOICE_PICK)
        assertThat(h.calls.none { it.startsWith("recordVoice") }).isTrue()
        // Language first, then the voice.
        assertThat(top(VOICE_LANGUAGE_TAG)).isLessThan(top(VOICE_CHOICE_TAG))
        compose.runOnIdle { c.speakIn(SpokenLanguage.HINDI) }
        compose.onNodeWithTag(VOICE_CHOICE_TAG).performClick()
        compose.waitForIdle()
        // Only the voices that say Hindi are offered.
        assertThat(exists("${VOICE_CHOICE_TAG}_indian_female")).isTrue()
        assertThat(exists("${VOICE_CHOICE_TAG}_british_male")).isFalse()
        compose.onNodeWithTag("${VOICE_CHOICE_TAG}_indian_female").performClick()
        compose.waitForIdle()
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_FEMALE)
        compose.onNodeWithTag(VOICE_PICK_CONTINUE_TAG).performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(h.calls).contains("recordVoice:voice:0")
        assertThat(h.state!!.panel).isNull()
    }

    @Test
    fun `the voice sheet's Cancel records nothing, and a pick made in it is kept as it was made`() {
        val (h, c) = show(changeVoice = true)
        compose.runOnIdle { h.state!!.panel = OpenPanel(Panel.VOICE_PICK, trackId = voiceRow, atMs = 2_000) }
        compose.waitForIdle()
        compose.onNodeWithTag(VOICE_LANGUAGE_TAG).performClick()
        compose.onNodeWithTag("${VOICE_LANGUAGE_TAG}_hindi").performClick()
        compose.waitForIdle()
        assertThat(c.language.value).isEqualTo(SpokenLanguage.HINDI)
        compose
            .onNodeWithText(
                ApplicationProvider.getApplicationContext<android.content.Context>().getString(R.string.action_cancel),
            ).performClick()
        compose.waitForIdle()
        assertThat(h.state!!.panel).isNull()
        assertThat(h.calls.none { it.startsWith("recordVoice") }).isTrue()
        assertThat(kept).containsExactly(VoicePick(VoiceChoice.NONE, SpokenLanguage.HINDI))
        assertThat(c.language.value).isEqualTo(SpokenLanguage.HINDI)
    }

    @Test
    fun `Continue records in the voice it shows while a saved one is still listed, and keeps the video's pick as it was`() {
        val slow = java.util.concurrent.CountDownLatch(1)
        val hindi =
            com.itsluminous.clearmovie.domain.model.PhoneVoice(
                com.itsluminous.clearmovie.domain.model.PhoneLocale.HINDI,
                "com.google.android.tts",
                "hi-in-x-hia-local",
            )
        val phone =
            object : VoiceSource {
                override val kind = VoiceChoice.Source.PHONE

                override fun voices(): List<VoiceChoice> {
                    slow.await()
                    return listOf(hindi)
                }

                override fun speak(
                    projectId: ProjectId,
                    phrases: List<VoicePhrase>,
                    voice: VoiceChoice,
                    language: SpokenLanguage,
                    lengthMs: Long?,
                    progress: (Float) -> Unit,
                ): SpokenVoice = error("not in this test")
            }
        val (h, c) = show(changeVoice = true, others = listOf(phone), io = Dispatchers.IO)
        // The video's own pick is a phone voice, still being listed: the sheet shows No change meanwhile.
        compose.runOnIdle { c.restorePick(VoicePick(hindi, SpokenLanguage.HINDI)) }
        compose.runOnIdle { h.state!!.panel = OpenPanel(Panel.VOICE_PICK, trackId = voiceRow, atMs = 0) }
        compose.waitForIdle()
        assertThat(c.restoring.value).isEqualTo(hindi)
        compose.onNodeWithTag(VOICE_PICK_CONTINUE_TAG).performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(h.calls).contains("recordVoice:voice:0")
        // Only the user's own picks change what the video keeps.
        assertThat(kept).isEmpty()
        slow.countDown()
        compose.waitUntil(5_000) {
            c.menu.value.others
                .isNotEmpty()
        }
        compose.waitForIdle()
        // The listing ends: what was shown, and used, stays.
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `not read yet, the sheet has no typed words until it is, then has them when on`() {
        val (h, c) = show(changeVoice = null)
        openSheet(h)
        assertThat(exists(insertOptionTag(TYPE_WORDS_OPTION))).isFalse()
        compose.runOnIdle { c.setChangeVoice(true) }
        compose.waitForIdle()
        assertThat(exists(insertOptionTag(TYPE_WORDS_OPTION))).isTrue()
        assertThat(exists(VOICE_CHOICE_TAG)).isFalse()
    }

    @Test
    fun `turned off while the sheet is open, the typed words go from it`() {
        val (h, c) = show(changeVoice = true)
        openSheet(h)
        assertThat(exists(insertOptionTag(TYPE_WORDS_OPTION))).isTrue()
        compose.runOnIdle { c.setChangeVoice(false) }
        compose.waitForIdle()
        assertThat(exists(insertOptionTag(TYPE_WORDS_OPTION))).isFalse()
        compose.onNodeWithTag(insertOptionTag(RECORD_OPTION)).performScrollTo()
    }

    @Test
    fun `turned off while the voice sheet is open, it closes`() {
        val (h, c) = show(changeVoice = true)
        compose.runOnIdle { h.state!!.panel = OpenPanel(Panel.VOICE_PICK, trackId = voiceRow, atMs = 0) }
        compose.waitForIdle()
        assertThat(exists(VOICE_PICK_CONTINUE_TAG)).isTrue()
        compose.runOnIdle { c.setChangeVoice(false) }
        compose.waitForIdle()
        assertThat(h.state!!.panel).isNull()
    }

    @Test
    fun `typed words never start in a Gemini voice the user did not pick`() {
        // Only Gemini's voices are offered (the pack cannot run, no phone voice): none is picked for the user.
        val gemini =
            object : VoiceSource {
                override val kind = VoiceChoice.Source.GEMINI

                override fun voices(): List<VoiceChoice> = GeminiVoice.entries

                override fun speak(
                    projectId: ProjectId,
                    phrases: List<VoicePhrase>,
                    voice: VoiceChoice,
                    language: SpokenLanguage,
                    lengthMs: Long?,
                    progress: (Float) -> Unit,
                ): SpokenVoice = error("not in this test")
            }
        val (h, c) = show(changeVoice = true, tools = VoiceTools.NONE, others = listOf(gemini))
        compose.waitUntil(5_000) {
            c.menu.value.others
                .isNotEmpty()
        }
        compose.runOnIdle { h.state!!.panel = OpenPanel(Panel.VOICE_TYPE, trackId = voiceRow, atMs = 0) }
        compose.waitForIdle()
        compose.onNodeWithTag(VOICE_TYPED_TAG).performTextInput("Swagat hai")
        compose.waitForIdle()
        compose.onNodeWithTag(VOICE_MAKE_TAG).assertIsNotEnabled()
        compose
            .onNodeWithText(ApplicationProvider.getApplicationContext<android.content.Context>().getString(R.string.voice_choose_one))
            .assertExists()
        // Picked, it is used.
        compose.runOnIdle { c.choose(GeminiVoice.FEMALE) }
        compose.waitForIdle()
        compose.onNodeWithTag(VOICE_MAKE_TAG).assertIsEnabled()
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
