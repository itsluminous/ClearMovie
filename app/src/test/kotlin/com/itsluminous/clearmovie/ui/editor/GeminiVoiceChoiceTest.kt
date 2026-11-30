package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.data.settings.GeminiAccess
import com.itsluminous.clearmovie.data.settings.GeminiState
import com.itsluminous.clearmovie.data.voice.GeminiSpeech
import com.itsluminous.clearmovie.data.voice.GeminiVoiceSource
import com.itsluminous.clearmovie.data.voice.SpokenVoice
import com.itsluminous.clearmovie.data.voice.VoiceFailure
import com.itsluminous.clearmovie.data.voice.VoiceSource
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.GeminiVoice
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhoneLocale
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.WordsSource
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Gemini's voices in the editor's voice choice (cm-voice-gemini): offered once Gemini voices are on
 * with a key saved, listed again as that changes over the editor, typed words need nothing from the
 * voice pack, and each failure keeps its reason for a plain message and Try again.
 */
class GeminiVoiceChoiceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val made = MediaRef.Copied(VoiceRecordingFiles.nameFor("made1234made5678"))

    private class FakeAccess(
        state: GeminiState,
    ) : GeminiAccess {
        val flow = MutableStateFlow<GeminiState?>(state)
        override val state: StateFlow<GeminiState?> = flow

        override fun key(): String? = if (flow.value?.ready == true) "test-not-a-real-key-0123456789abcdefgh" else null

        override suspend fun agree() = Unit

        override suspend fun turnOff() = Unit

        override suspend fun saveKey(key: String) = true

        override suspend fun removeKey() = Unit
    }

    /** Gemini's real source for its list and changes; what it makes is faked (the file needs the phone's encoder). */
    private inner class FakeGemini(
        access: GeminiAccess,
    ) : VoiceSource {
        private val real =
            GeminiVoiceSource(access, {
                GeminiSpeech { error("no request in this test") }
            }, VoiceRecordings(AppFiles(tmp.newFolder(), tmp.newFolder()), { error("") }, { false }))
        var fails: VoiceFailure? = null
        val said = mutableListOf<VoiceChoice>()
        override val kind = VoiceChoice.Source.GEMINI
        override val changes get() = real.changes

        override fun voices() = real.voices()

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ): SpokenVoice {
            fails?.let { throw it }
            said += voice
            progress(0f)
            progress(1f)
            return SpokenVoice(made, phrases.mapIndexed { i, p -> p.copy(startMs = 50L + i * 1000) }, 2000, emptyList())
        }
    }

    private var project: Project =
        ProjectFactory
            .blank(ProjectId("p"))
            .addToMain(listOf(PhotoClip(ClipId("a"), MediaRef.Store("content://media/external/images/media/1"), 20_000)))
            .addRow(TrackType.AUDIO, AudioRole.VOICE, id = TrackId("voice"))
    private val notes = mutableListOf<VoiceNote>()
    private val inserted = mutableListOf<ClipId>()

    /** The phone's own voices, as a fake source whose list does not change. */
    private class FakePhone(
        val voice: VoiceChoice,
    ) : VoiceSource {
        override val kind = VoiceChoice.Source.PHONE

        override fun voices() = listOf(voice)

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ): SpokenVoice = error("not spoken in this test")
    }

    private fun controller(vararg sources: VoiceSource) =
        VoiceChoiceController(
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            VoiceTools.NONE,
            ProjectId("p"),
            project = { project },
            edit = { change ->
                synchronized(this) { project = project.change() }
                true
            },
            onNote = { synchronized(this) { notes += it } },
            onCheckWords = {},
            onInserted = { synchronized(this) { inserted += it } },
            worker = Dispatchers.Unconfined,
            io = Dispatchers.Unconfined,
            changeVoice = true,
            others = sources.toList(),
        )

    private fun waitFor(done: () -> Boolean) =
        runBlocking { withTimeout(10_000) { while (!synchronized(this@GeminiVoiceChoiceTest) { done() }) Thread.sleep(10) } }

    @Test
    fun `Gemini voices are offered only once on with a key, and listed again as that changes`() {
        val access = FakeAccess(GeminiState())
        val c = controller(FakeGemini(access))
        assertThat(c.menu.value.others).isEmpty()
        c.choose(GeminiVoice.MALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        // Turned on with a key in Settings over the editor: listed again at once.
        access.flow.value = GeminiState(on = true, keyEnd = "WXYZ")
        waitFor {
            c.menu.value.others
                .isNotEmpty()
        }
        assertThat(c.menu.value.others).isEqualTo(GeminiVoice.entries)
        assertThat(c.menu.value.forLanguage(SpokenLanguage.HINDI)).containsAtLeastElementsIn(GeminiVoice.entries)
        c.choose(GeminiVoice.FEMALE)
        assertThat(c.choice.value).isEqualTo(GeminiVoice.FEMALE)
        // Another language keeps it: Gemini's voices say both.
        c.speakIn(SpokenLanguage.HINDI)
        assertThat(c.choice.value).isEqualTo(GeminiVoice.FEMALE)
        // Turned off: no longer offered, and the choice goes back to No change.
        access.flow.value = GeminiState(on = false, keyEnd = "WXYZ")
        waitFor {
            c.menu.value.others
                .isEmpty()
        }
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `Gemini voices turned off over the editor keep a phone voice chosen, and turned on again bring back the preset's`() {
        val phone = PhoneVoice(PhoneLocale.INDIAN_ENGLISH, "com.google.android.tts", "en-in-x-ene-local")
        val access = FakeAccess(GeminiState(on = true, keyEnd = "WXYZ"))
        val c = controller(FakePhone(phone), FakeGemini(access))
        waitFor { c.menu.value.others.size == 1 + GeminiVoice.entries.size }
        c.choose(phone)
        access.flow.value = GeminiState(on = false, keyEnd = "WXYZ")
        waitFor { c.menu.value.others == listOf(phone) }
        // Only the source that changed loses its voice: the phone's stays chosen.
        assertThat(c.choice.value).isEqualTo(phone)
        // A preset whose default is a Gemini voice, opened while they are off: No change for now, then its voice
        // once they are turned on with a key over the editor.
        val later = controller(FakePhone(phone), FakeGemini(access))
        later.preselect(GeminiVoice.FEMALE)
        waitFor { later.menu.value.others == listOf(phone) }
        assertThat(later.choice.value).isEqualTo(VoiceChoice.NONE)
        access.flow.value = GeminiState(on = true, keyEnd = "WXYZ")
        waitFor { later.choice.value == GeminiVoice.FEMALE }
        // No change picked by the user is kept when they come back again.
        later.choose(VoiceChoice.NONE)
        access.flow.value = GeminiState(on = false, keyEnd = "WXYZ")
        waitFor { later.menu.value.others == listOf(phone) }
        access.flow.value = GeminiState(on = true, keyEnd = "WXYZ")
        waitFor { later.menu.value.others.size == 1 + GeminiVoice.entries.size }
        assertThat(later.choice.value).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `typed words in a Gemini voice need nothing from the voice pack`() {
        val gemini = FakeGemini(FakeAccess(GeminiState(on = true, keyEnd = "WXYZ")))
        val c = controller(gemini)
        waitFor {
            c.menu.value.others
                .isNotEmpty()
        }
        c.choose(GeminiVoice.MALE_2)
        assertThat(c.packAsk.value).isNull()
        assertThat(c.makeTyped(TrackId("voice"), 2_000, "Welcome. Please sit.", GeminiVoice.MALE_2, SpokenLanguage.ENGLISH)).isTrue()
        waitFor { inserted.isNotEmpty() }
        val item = project.clip(inserted.single()) as AudioClip
        assertThat(item.voiceOver?.voice).isEqualTo(GeminiVoice.MALE_2)
        assertThat(item.voiceOver?.source).isEqualTo(WordsSource.TYPED)
        assertThat(gemini.said).containsExactly(GeminiVoice.MALE_2)
        assertThat(c.packAsk.value).isNull()
    }

    @Test
    fun `each failure keeps its reason for its message, with Try again`() {
        val gemini = FakeGemini(FakeAccess(GeminiState(on = true, keyEnd = "WXYZ")))
        val c = controller(gemini)
        waitFor {
            c.menu.value.others
                .isNotEmpty()
        }
        val expected =
            mapOf(
                VoiceFailure.Reason.GEMINI_NO_KEY to R.string.voice_gemini_no_key,
                VoiceFailure.Reason.GEMINI_BAD_KEY to R.string.voice_gemini_bad_key,
                VoiceFailure.Reason.GEMINI_BUSY to R.string.voice_gemini_busy,
                VoiceFailure.Reason.GEMINI_QUOTA to R.string.voice_gemini_quota,
                VoiceFailure.Reason.GEMINI_CREDIT to R.string.voice_gemini_credit,
                VoiceFailure.Reason.GEMINI_REFUSED to R.string.voice_gemini_refused,
                VoiceFailure.Reason.OFFLINE to R.string.voice_gemini_offline,
                VoiceFailure.Reason.TIMED_OUT to R.string.voice_gemini_timed_out,
            )
        for ((reason, text) in expected) {
            gemini.fails = VoiceFailure(reason)
            assertThat(c.makeTyped(TrackId("voice"), 2_000, "Welcome.", GeminiVoice.MALE, SpokenLanguage.ENGLISH)).isTrue()
            waitFor { c.trouble.value != null }
            val trouble = requireNotNull(c.trouble.value)
            assertThat(trouble.why).isEqualTo(reason)
            assertThat(trouble.textRes()).isEqualTo(text)
            // A used-up day says when it resets: the next midnight Pacific time (cm-gemini-rate-limit).
            assertThat(trouble.resetsAtMs != null).isEqualTo(reason == VoiceFailure.Reason.GEMINI_QUOTA)
            // Try again runs it again; this time it works.
            gemini.fails = null
            c.tryAgain()
            waitFor { c.trouble.value == null && c.work.value == null }
        }
        assertThat(inserted).hasSize(expected.size)
        // An unexplained failure says the voice could not be made, as before.
        assertThat(VoiceTrouble(null, finding = false).textRes()).isEqualTo(R.string.voice_failed)
        assertThat(VoiceTrouble(null, finding = true).textRes()).isEqualTo(R.string.voice_words_failed)
    }

    @Test
    fun `turned off while a voice is made, it is told once, with nothing to try again`() {
        val gemini = FakeGemini(FakeAccess(GeminiState(on = true, keyEnd = "WXYZ")))
        val c = controller(gemini)
        waitFor {
            c.menu.value.others
                .isNotEmpty()
        }
        gemini.fails = VoiceFailure(VoiceFailure.Reason.GEMINI_OFF)
        c.makeTyped(TrackId("voice"), 2_000, "Welcome.", GeminiVoice.MALE, SpokenLanguage.ENGLISH)
        waitFor { notes.isNotEmpty() }
        assertThat(notes).containsExactly(VoiceNote.GEMINI_OFF)
        assertThat(c.trouble.value).isNull()
    }
}
