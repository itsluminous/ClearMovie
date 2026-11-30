package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.voice.PackAddResult
import com.itsluminous.clearmovie.data.voice.PiperVoiceSource
import com.itsluminous.clearmovie.data.voice.SpokenVoice
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PiperVoice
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
 * Piper's Hindi voices in the editor's voice choice (cm-voice-piper): offered with the pack's once
 * Change voice is on, for Hindi only, asking for their add-on and the engine as a pack voice asks
 * for its files, and spoken by the pack's tools.
 */
class PiperVoiceChoiceTest {
    private val made = MADE
    private val voicesFile = VoicePackFile("voices.zip", VoicePackFile.VOICES, 1, 1, 1, "a".repeat(64))
    private val engineFile = VoicePackFile("engine-x86_64.zip", VoicePackFile.ENGINE, 1, 1, 1, "b".repeat(64), "x86_64")
    private val hindiFile = VoicePackFile("speech-hindi.zip", VoicePackFile.SPEECH_HI, 1, 1, 1, "c".repeat(64))
    private val piperFile = VoicePackFile("voices-piper-hindi.zip", VoicePackFile.VOICES_PIPER_HI, 1, 1, 1, "d".repeat(64))

    /** The pack as the store's rules ask for its files: nothing added until [complete]. */
    private class Pack(
        files: List<VoicePackFile>,
    ) : VoiceTools {
        private val all = files
        var complete = false
        val spoken = mutableListOf<VoiceChoice>()
        override val manifest = VoicePackManifest(VoicePackManifest.NAME, 1, files)
        override val supported = true
        override var engineWorks: Boolean? = true
        var engineLoads = true

        override fun checkEngine() = engineLoads

        override fun missing(
            speech: SpokenLanguage?,
            voice: VoiceChoice?,
        ): List<VoicePackFile> {
            if (complete) return emptyList()
            val voices = voice?.usesPack ?: true
            val piper = voice?.needsPiper == true
            if (!voices && !piper && speech == null) return emptyList()
            return all.filter {
                (it.part == VoicePackFile.VOICES && voices) || it.part == VoicePackFile.ENGINE ||
                    (it.part == VoicePackFile.SPEECH_HI && speech == SpokenLanguage.HINDI) ||
                    (it.part == VoicePackFile.VOICES_PIPER_HI && piper)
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
        ): List<VoicePhrase> = error("not here")

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ): SpokenVoice {
            spoken += voice
            progress(1f)
            return SpokenVoice(MADE, phrases.mapIndexed { i, p -> p.copy(startMs = 50L + i * 1000) }, lengthMs ?: 2000, emptyList())
        }
    }

    private var project: Project =
        ProjectFactory
            .blank(ProjectId("p"))
            .addToMain(listOf(PhotoClip(ClipId("a"), MediaRef.Store("content://media/external/images/media/1"), 20_000)))
            .addRow(TrackType.AUDIO, AudioRole.VOICE, id = TrackId("voice"))
    private val notes = mutableListOf<VoiceNote>()
    private val inserted = mutableListOf<ClipId>()

    private fun controller(
        pack: Pack,
        changeVoice: Boolean? = true,
    ) = VoiceChoiceController(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        pack,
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
        others = listOf(PiperVoiceSource(pack)),
    )

    private fun waitFor(done: () -> Boolean) =
        runBlocking { withTimeout(10_000) { while (!synchronized(this@PiperVoiceChoiceTest) { done() }) Thread.sleep(10) } }

    private val files = listOf(voicesFile, engineFile, hindiFile, piperFile)

    @Test
    fun `Piper's voices follow the pack's, for Hindi only, and only once Change voice is on`() {
        val c = controller(Pack(files), changeVoice = false)
        assertThat(c.menu.value.others).isEmpty()
        c.choose(PiperVoice.HINDI_MALE)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        c.setChangeVoice(true)
        assertThat(c.menu.value.all()).isEqualTo(listOf(VoiceChoice.NONE) + VoiceChoice.PACK + PiperVoice.entries)
        assertThat(c.menu.value.forLanguage(SpokenLanguage.HINDI))
            .isEqualTo(VoiceChoice.forLanguage(SpokenLanguage.HINDI) + PiperVoice.entries)
        assertThat(c.menu.value.forLanguage(SpokenLanguage.ENGLISH)).containsNoneIn(PiperVoice.entries)
    }

    @Test
    fun `choosing a Piper voice asks for its add-on and the engine, never the pack's voices file`() {
        val c = controller(Pack(files))
        c.speakIn(SpokenLanguage.HINDI)
        c.choose(PiperVoice.HINDI_FEMALE)
        assertThat(c.choice.value).isEqualTo(PiperVoice.HINDI_FEMALE)
        val ask = requireNotNull(c.packAsk.value)
        // With the words file of the language in use, as for a pack voice, so one download is all most need.
        assertThat(ask.files).containsExactly(engineFile, hindiFile, piperFile)
        assertThat(ask.voice).isEqualTo(PiperVoice.HINDI_FEMALE)
        assertThat(ask.files).doesNotContain(voicesFile)
    }

    @Test
    fun `typed Hindi words in a Piper voice are said by the pack's tools once its files are here`() {
        val pack = Pack(files).apply { complete = true }
        val c = controller(pack)
        c.speakIn(SpokenLanguage.HINDI)
        c.choose(PiperVoice.HINDI_MALE)
        assertThat(c.packAsk.value).isNull()
        assertThat(c.makeTyped(TrackId("voice"), 10_000, "स्वागत है। बैठिए।", PiperVoice.HINDI_MALE, SpokenLanguage.HINDI)).isTrue()
        waitFor { inserted.isNotEmpty() }
        val item = project.clip(inserted.single()) as AudioClip
        assertThat(item.voiceOver?.voice).isEqualTo(PiperVoice.HINDI_MALE)
        assertThat(item.voiceOver?.source).isEqualTo(WordsSource.TYPED)
        assertThat(item.media).isEqualTo(made)
        assertThat(pack.spoken).containsExactly(PiperVoice.HINDI_MALE)
        assertThat(project.validate()).isEmpty()
        // English words are not offered to a Piper voice.
        assertThat(c.makeTyped(TrackId("voice"), 15_000, "Welcome", PiperVoice.HINDI_MALE, SpokenLanguage.ENGLISH)).isFalse()
    }

    @Test
    fun `English moves a Piper voice to the pack's Indian voice of the same gender`() {
        val c = controller(Pack(files).apply { complete = true })
        c.speakIn(SpokenLanguage.HINDI)
        c.choose(PiperVoice.HINDI_MALE)
        c.speakIn(SpokenLanguage.ENGLISH)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_MALE)
        c.speakIn(SpokenLanguage.HINDI)
        c.choose(PiperVoice.HINDI_FEMALE)
        c.speakIn(SpokenLanguage.ENGLISH)
        assertThat(c.choice.value).isEqualTo(VoiceChoice.INDIAN_FEMALE)
    }

    @Test
    fun `an engine that cannot run here takes Piper's voices away with the pack's`() {
        val pack = Pack(files)
        val c = controller(pack)
        c.speakIn(SpokenLanguage.HINDI)
        c.choose(PiperVoice.HINDI_FEMALE)
        pack.complete = true
        pack.engineLoads = false
        pack.engineWorks = false
        c.addPackFiles(listOf({ null }))
        waitFor {
            c.menu.value.others
                .isEmpty()
        }
        assertThat(c.choice.value).isEqualTo(VoiceChoice.NONE)
        assertThat(c.menu.value.voices).isEmpty()
    }

    private companion object {
        val MADE = MediaRef.Copied(VoiceRecordingFiles.nameFor("made1234made5678"))
    }
}
