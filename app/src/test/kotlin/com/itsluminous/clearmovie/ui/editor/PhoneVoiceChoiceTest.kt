package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.voice.PackAddResult
import com.itsluminous.clearmovie.data.voice.SpokenVoice
import com.itsluminous.clearmovie.data.voice.VoiceFailure
import com.itsluminous.clearmovie.data.voice.VoiceSource
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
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
import com.itsluminous.clearmovie.domain.model.addRecording
import com.itsluminous.clearmovie.domain.model.addRow
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.recordingClip
import com.itsluminous.clearmovie.domain.model.validate
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.InputStream

/**
 * The phone's own voices in the editor's voice choice (cm-voice-phone-tts): offered beside the
 * pack's once Change voice is on, spoken by their own source, and needing nothing from the pack
 * for typed words and only its recognizer for spoken ones.
 */
class PhoneVoiceChoiceTest {
    private val recording = MediaRef.Copied(VoiceRecordingFiles.nameFor("abcd1234efgh5678"))
    private val made = MediaRef.Copied(VoiceRecordingFiles.nameFor("made1234made5678"))
    private val hindi1 = PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-hia-local")
    private val hindi2 = PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-hid-local")
    private val indianEnglish = PhoneVoice(PhoneLocale.INDIAN_ENGLISH, "com.google.android.tts", "en-in-x-ene-local")

    private val voicesFile = VoicePackFile("voices.zip", VoicePackFile.VOICES, 1, 1, 1, "a".repeat(64))
    private val engineFile = VoicePackFile("engine-x86_64.zip", VoicePackFile.ENGINE, 1, 1, 1, "b".repeat(64), "x86_64")
    private val speechFile = VoicePackFile("speech-english.zip", VoicePackFile.SPEECH_EN, 1, 1, 1, "c".repeat(64))

    /** The pack with nothing added: what it is asked for follows the store's rule for each voice. */
    private class EmptyPack(
        override val supported: Boolean = true,
        private val files: List<VoicePackFile>,
    ) : VoiceTools {
        val asked = mutableListOf<Pair<SpokenLanguage?, VoiceChoice?>>()
        var spoken = 0

        /** Every file added, so nothing is missing (and the engine is checked). */
        var complete = false
        var engineLoads = true

        override fun checkEngine() = engineLoads

        override val manifest = VoicePackManifest(VoicePackManifest.NAME, 1, files)
        override var engineWorks: Boolean? = true

        override fun missing(
            speech: SpokenLanguage?,
            voice: VoiceChoice?,
        ): List<VoicePackFile> {
            asked += speech to voice
            if (complete) return emptyList()
            val packVoice = voice?.usesPack ?: true
            if (!packVoice && speech == null) return emptyList()
            return files.filter {
                (it.part == VoicePackFile.VOICES && packVoice) || it.part == VoicePackFile.ENGINE ||
                    (it.part == VoicePackFile.SPEECH_EN && speech == SpokenLanguage.ENGLISH)
            }
        }

        override fun addPackFiles(
            sources: List<() -> InputStream?>,
            progress: (Float) -> Unit,
        ) = PackAddResult(emptyList(), 0)

        override fun packBytes() = 0L

        override fun removePack() = Unit

        override fun recognize(
            projectId: ProjectId,
            media: MediaRef.Copied,
            language: SpokenLanguage,
            progress: (Float) -> Unit,
        ): List<VoicePhrase> = error("the pack is not here")

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ): SpokenVoice {
            spoken++
            error("the pack is not here")
        }
    }

    /** The phone's voices, as a fake source. */
    private inner class FakePhone(
        private val list: List<VoiceChoice>,
    ) : VoiceSource {
        var listed = 0

        /** True while the engine cannot be listed (slow to start). */
        var unlisted = false
        var fails: Exception? = null
        val said = mutableListOf<Pair<VoiceChoice, List<VoicePhrase>>>()
        override val kind = VoiceChoice.Source.PHONE

        override fun voices(): List<VoiceChoice>? {
            listed++
            return if (unlisted) null else list
        }

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ): SpokenVoice {
            fails?.let { throw it }
            said += voice to phrases
            progress(0f)
            progress(1f)
            return SpokenVoice(made, phrases.mapIndexed { i, p -> p.copy(startMs = 50L + i * 1000) }, lengthMs ?: 2000, emptyList())
        }
    }

    private var project: Project =
        ProjectFactory
            .blank(ProjectId("p"))
            .addToMain(listOf(PhotoClip(ClipId("a"), MediaRef.Store("content://media/external/images/media/1"), 20_000)))
            .addRow(TrackType.AUDIO, AudioRole.VOICE, id = TrackId("voice"))
            .addRecording(requireNotNull(recordingClip(ClipId("rec"), recording, 1_000, 8_000, 20_000)), TrackId("voice"))
    private val notes = mutableListOf<VoiceNote>()
    private val inserted = mutableListOf<ClipId>()

    private fun controller(
        tools: VoiceTools,
        phone: VoiceSource,
        changeVoice: Boolean? = true,
    ) = VoiceChoiceController(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        tools,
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
        changeVoice = changeVoice,
        others = listOf(phone),
    )

    private fun waitFor(done: () -> Boolean) =
        runBlocking { withTimeout(10_000) { while (!synchronized(this@PhoneVoiceChoiceTest) { done() }) Thread.sleep(10) } }

    private val allFiles get() = listOf(voicesFile, engineFile, speechFile)

    @Test
    fun `the phone's voices are offered after the pack's, and only once Change voice is on`() {
        val phone = FakePhone(listOf(hindi1, hindi2, indianEnglish))
        val c = controller(EmptyPack(files = allFiles), phone, changeVoice = false)
        // Off: the phone's engines are not even started.
        assertThat(phone.listed).isEqualTo(0)
        assertThat(c.menu.value.others).isEmpty()
        c.choose(hindi1)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.setChangeVoice(true)
        assertThat(phone.listed).isEqualTo(1)
        assertThat(c.menu.value.all()).isEqualTo(listOf(VoiceChoice.NONE) + VoiceChoice.PACK + listOf(hindi1, hindi2, indianEnglish))
        assertThat(c.menu.value.forLanguage(SpokenLanguage.HINDI))
            .isEqualTo(listOf(VoiceChoice.NONE) + VoiceChoice.forLanguage(SpokenLanguage.HINDI).drop(1) + listOf(hindi1, hindi2))
        // Listed once per editor.
        c.setChangeVoice(false)
        c.setChangeVoice(true)
        assertThat(phone.listed).isEqualTo(1)
    }

    @Test
    fun `typed words in a phone voice are said by the phone, without the voice pack`() {
        val pack = EmptyPack(files = allFiles)
        val phone = FakePhone(listOf(hindi1, hindi2))
        val c = controller(pack, phone)
        c.speakIn(SpokenLanguage.HINDI)
        c.choose(hindi2)
        assertThat(c.choice.value).isEqualTo(hindi2)
        // No pack dialog: nothing in it is needed.
        assertThat(c.packAsk.value).isNull()
        assertThat(c.makeTyped(TrackId("voice"), 10_000, "स्वागत है। बैठिए।", hindi2, SpokenLanguage.HINDI)).isTrue()
        waitFor { inserted.isNotEmpty() }
        val item = project.clip(inserted.single()) as AudioClip
        assertThat(item.voiceOver?.voice).isEqualTo(hindi2)
        assertThat(item.voiceOver?.source).isEqualTo(WordsSource.TYPED)
        assertThat(item.media).isEqualTo(made)
        assertThat(phone.said.single().first).isEqualTo(hindi2)
        assertThat(pack.spoken).isEqualTo(0)
        assertThat(c.packAsk.value).isNull()
        assertThat(project.validate()).isEmpty()
    }

    @Test
    fun `spoken words in a phone voice ask the pack for its recognizer only`() {
        val pack = EmptyPack(files = allFiles)
        val c = controller(pack, FakePhone(listOf(indianEnglish)))
        c.choose(indianEnglish)
        assertThat(c.packAsk.value).isNull()
        assertThat(c.afterRecording(ClipId("rec"))).isFalse()
        val ask = requireNotNull(c.packAsk.value)
        assertThat(ask.files).containsExactly(engineFile, speechFile)
        assertThat(ask.voice).isEqualTo(indianEnglish)
        // Downloading, then settling, keeps asking for the same: never the voices file.
        c.dismissPack()
        // A pack voice still asks for its voices too (with the words file of the language in use, as before).
        c.choose(VoiceChoice.INDIAN_FEMALE)
        assertThat(c.packAsk.value?.files).containsExactly(voicesFile, engineFile, speechFile)
    }

    @Test
    fun `a phone voice speaks only its own language, and another language picks the phone's voice for it`() {
        val c = controller(EmptyPack(files = allFiles), FakePhone(listOf(hindi1, indianEnglish)))
        c.choose(indianEnglish)
        c.speakIn(SpokenLanguage.HINDI)
        assertThat(c.choice.value).isEqualTo(hindi1)
        c.speakIn(SpokenLanguage.ENGLISH)
        assertThat(c.choice.value).isEqualTo(indianEnglish)
        // The pack's voice keeps its gender in Hindi, as before.
        c.choose(VoiceChoice.BRITISH_MALE)
        c.speakIn(SpokenLanguage.HINDI)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_MALE)
    }

    @Test
    fun `where the pack cannot run the phone's voices are still offered and say typed words`() {
        val pack = EmptyPack(supported = false, files = allFiles)
        val phone = FakePhone(listOf(hindi1))
        val c = controller(pack, phone)
        assertThat(c.available).isFalse()
        assertThat(c.menu.value.pack).isEmpty()
        assertThat(c.menu.value.all()).containsExactly(VoiceChoice.NONE, hindi1).inOrder()
        c.choose(VoiceChoice.INDIAN_FEMALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.speakIn(SpokenLanguage.HINDI)
        c.choose(hindi1)
        assertThat(c.choice.value).isEqualTo(hindi1)
        assertThat(c.makeTyped(null, 0, "नमस्ते", hindi1, SpokenLanguage.HINDI)).isTrue()
        waitFor { inserted.isNotEmpty() }
        // Finding spoken words needs the pack, which cannot run here: said once, and the recording stays.
        assertThat(c.afterRecording(ClipId("rec"))).isFalse()
        assertThat(notes).containsExactly(VoiceNote.WORDS_NOT_ON_THIS_PHONE)
        assertThat((project.clip(ClipId("rec")) as AudioClip).voiceOver).isNull()
    }

    @Test
    fun `a saved or preset phone voice is chosen once listed, and only if this phone has it`() {
        val c = controller(EmptyPack(files = allFiles), FakePhone(listOf(hindi1)), changeVoice = null)
        // Not known yet: nothing is listed or chosen.
        c.restore(hindi1, SpokenLanguage.ENGLISH)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.setChangeVoice(true)
        assertThat(c.choice.value).isEqualTo(hindi1)
        // Its language goes with it.
        assertThat(c.language.value).isEqualTo(SpokenLanguage.HINDI)
        val other = controller(EmptyPack(files = allFiles), FakePhone(listOf(indianEnglish)))
        other.preselect(hindi1)
        assertThat(other.choice.value).isEqualTo(VoiceChoice.NONE)
        assertThat(other.language.value).isEqualTo(SpokenLanguage.ENGLISH)
    }

    @Test
    fun `the pack's engine failing keeps a phone voice chosen, drops the pack's voices, and says the phone's still work`() {
        val pack = EmptyPack(files = allFiles)
        val c = controller(pack, FakePhone(listOf(indianEnglish)))
        c.choose(indianEnglish)
        // The pack's files go in and its engine does not load on this phone.
        pack.complete = true
        pack.engineLoads = false
        c.addPackFiles(listOf({ null }))
        waitFor { notes.isNotEmpty() }
        assertThat(c.available).isFalse()
        assertThat(c.menu.value.pack).isEmpty()
        assertThat(c.choice.value).isEqualTo(indianEnglish)
        assertThat(notes).containsExactly(VoiceNote.PACK_NOT_ON_THIS_PHONE)
        // Without any other voice, the old note.
        notes.clear()
        val alone =
            controller(
                EmptyPack(files = allFiles).also {
                    it.complete = true
                    it.engineLoads = false
                },
                FakePhone(emptyList()),
            )
        alone.choose(VoiceChoice.BRITISH_MALE)
        alone.addPackFiles(listOf({ null }))
        waitFor { notes.isNotEmpty() }
        assertThat(notes).containsExactly(VoiceNote.NOT_ON_THIS_PHONE)
        assertThat(alone.choice.value).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `a phone voice the listing does not have is told as gone and never spoken, and a waiting voice is what is kept`() {
        val hindiGone = PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-gone-local")
        val phone = FakePhone(listOf(indianEnglish))
        val c = controller(EmptyPack(files = allFiles), phone)
        // A stored item's voice this phone no longer offers.
        c.makeVoice(ClipId("rec"), listOf(VoicePhrase(100, "नमस्ते")), hindiGone, SpokenLanguage.HINDI)
        assertThat(notes).containsExactly(VoiceNote.VOICE_GONE)
        assertThat(phone.said).isEmpty()
        assertThat(c.work.value).isNull()
        // While the voices are not listed yet, the voice waiting for them is what the screen keeps.
        val later = controller(EmptyPack(files = allFiles), FakePhone(listOf(hindi1)), changeVoice = null)
        later.restore(hindi1, null)
        assertThat(later.choice.value).isEqualTo(VoiceChoice.NONE)
        assertThat(later.restoring.value).isEqualTo(hindi1)
        later.setChangeVoice(true)
        assertThat(later.restoring.value).isNull()
        assertThat(later.choice.value).isEqualTo(hindi1)
        // A language picked while they are listed wins over the waiting voice.
        val picked = controller(EmptyPack(files = allFiles), FakePhone(listOf(hindi1)), changeVoice = null)
        picked.restore(hindi1, null)
        picked.speakIn(SpokenLanguage.ENGLISH)
        // What the screen keeps follows at once: the user's pick, not the old voice.
        assertThat(picked.restoring.value).isNull()
        picked.setChangeVoice(true)
        assertThat(picked.choice.value).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `voices that could not be listed are asked for again, and meanwhile a stored phone voice is left to its source`() {
        val phone = FakePhone(listOf(indianEnglish)).also { it.unlisted = true }
        val c = controller(EmptyPack(files = allFiles), phone)
        assertThat(phone.listed).isEqualTo(1)
        assertThat(c.menu.value.others).isEmpty()
        // A failure of the engine, not the voice: Try again, never "gone".
        phone.fails = IllegalStateException("engine still starting")
        assertThat(c.makeTyped(null, 0, "welcome", indianEnglish, SpokenLanguage.ENGLISH)).isTrue()
        waitFor { c.trouble.value != null }
        assertThat(notes).doesNotContain(VoiceNote.VOICE_GONE)
        // The next sheet lists again, and now the voice is there.
        phone.unlisted = false
        phone.fails = null
        c.refreshVoices()
        assertThat(phone.listed).isEqualTo(2)
        assertThat(c.menu.value.others).containsExactly(indianEnglish)
        c.refreshVoices()
        assertThat(phone.listed).isEqualTo(2)
    }

    @Test
    fun `a pack dialog kept with the screen asks again for the voice it was for`() {
        val c = controller(EmptyPack(files = allFiles), FakePhone(listOf(indianEnglish)))
        // Saved for a phone voice's spoken words: the recognizer, not the voices file.
        c.restorePackAsk(steps = false, speech = SpokenLanguage.ENGLISH, voice = indianEnglish)
        waitFor { c.packAsk.value != null }
        assertThat(c.packAsk.value?.files).containsExactly(engineFile, speechFile)
        assertThat(c.packAsk.value?.voice).isEqualTo(indianEnglish)
    }

    @Test
    fun `a phone voice that is gone says so, and a failure that may pass offers Try again`() {
        val phone = FakePhone(listOf(indianEnglish))
        val pack = EmptyPack(files = allFiles)
        val c = controller(pack, phone)
        c.choose(indianEnglish)
        notes.clear()
        phone.fails = VoiceFailure(VoiceFailure.Reason.NO_VOICE)
        c.makeTyped(null, 0, "welcome", indianEnglish, SpokenLanguage.ENGLISH)
        waitFor { VoiceNote.VOICE_GONE in notes }
        assertThat(c.trouble.value).isNull()
        // A failure that may pass offers Try again, as the pack's do.
        phone.fails = IllegalStateException("engine busy")
        c.makeTyped(null, 0, "welcome", indianEnglish, SpokenLanguage.ENGLISH)
        waitFor { c.trouble.value != null }
        // No source for a voice (a phone without the engine app): said as gone, nothing runs.
        val bare =
            VoiceChoiceController(
                CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                pack,
                ProjectId("p"),
                project = { project },
                edit = { true },
                onNote = { synchronized(this) { notes += it } },
                onCheckWords = {},
                onInserted = {},
            )
        notes.clear()
        assertThat(bare.makeTyped(null, 0, "welcome", indianEnglish, SpokenLanguage.ENGLISH)).isFalse()
        assertThat(notes).containsExactly(VoiceNote.VOICE_GONE)
    }

    @Test
    fun `the menu numbers a phone voice only among several of its locale, and falls back by source`() {
        val menu = VoiceMenu(pack = VoiceChoice.PACK, others = listOf(hindi1, hindi2, indianEnglish))
        assertThat(menu.number(hindi1)).isEqualTo(1)
        assertThat(menu.number(hindi2)).isEqualTo(2)
        assertThat(menu.number(indianEnglish)).isNull()
        assertThat(menu.number(PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-gone-local"))).isNull()
        assertThat(menu.has(hindi1)).isTrue()
        assertThat(menu.has(VoiceChoice.NONE)).isTrue()
        assertThat(VoiceMenu().has(VoiceChoice.INDIAN_FEMALE)).isFalse()
        assertThat(VoiceMenu().any).isFalse()
        assertThat(menu.forLanguage(SpokenLanguage.ENGLISH, allowNone = false).first()).isEqualTo(VoiceChoice.BRITISH_MALE)
        assertThat(menu.fallback(indianEnglish, SpokenLanguage.HINDI)).isEqualTo(hindi1)
        val noHindiPhone = VoiceMenu(pack = VoiceChoice.PACK, others = listOf(indianEnglish))
        assertThat(noHindiPhone.fallback(indianEnglish, SpokenLanguage.HINDI)).isEqualTo(VoiceChoice.INDIAN_FEMALE)
        val phoneOnly = VoiceMenu(others = listOf(indianEnglish))
        assertThat(phoneOnly.fallback(indianEnglish, SpokenLanguage.HINDI)).isEqualTo(VoiceChoice.NONE)
        assertThat(phoneOnly.fallback(hindi1, SpokenLanguage.ENGLISH)).isEqualTo(indianEnglish)
        // cm-voice-pick-sheet: a phone voice in a language the phone has none for never falls back to a Gemini voice,
        // which is made online; a Gemini voice the user picked stays one.
        val phoneAndGemini = VoiceMenu(others = listOf(indianEnglish) + com.itsluminous.clearmovie.domain.model.GeminiVoice.entries)
        assertThat(phoneAndGemini.fallback(indianEnglish, SpokenLanguage.HINDI)).isEqualTo(VoiceChoice.NONE)
        assertThat(phoneAndGemini.fallback(com.itsluminous.clearmovie.domain.model.GeminiVoice.MALE, SpokenLanguage.HINDI))
            .isEqualTo(com.itsluminous.clearmovie.domain.model.GeminiVoice.MALE)
    }
}
