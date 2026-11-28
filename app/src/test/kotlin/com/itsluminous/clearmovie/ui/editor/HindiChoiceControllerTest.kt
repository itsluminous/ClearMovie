package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.voice.PackAddResult
import com.itsluminous.clearmovie.data.voice.PackDownloadState
import com.itsluminous.clearmovie.data.voice.PackDownloads
import com.itsluminous.clearmovie.data.voice.PackProgress
import com.itsluminous.clearmovie.data.voice.SpokenVoice
import com.itsluminous.clearmovie.data.voice.VoicePackStore
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream

/**
 * The pack dialog's choice of Hindi speech recognition (cm-hindi-hd-choice), over a
 * real [VoicePackStore] for each memory tier: Hindi HD or standard Hindi where the
 * phone runs Hindi HD, nothing to choose where it does not.
 */
class HindiChoiceControllerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun f(
        name: String,
        part: String,
        bytes: Long,
        abi: String? = null,
    ) = VoicePackFile(name, part, bytes, bytes * 2, 1, "a".repeat(64), abi)

    private val voices = f("voices.zip", VoicePackFile.VOICES, 90)
    private val engine = f("engine-x86_64.zip", VoicePackFile.ENGINE, 10, "x86_64")
    private val english = f("speech-english.zip", VoicePackFile.SPEECH_EN, 40)
    private val standard = f("speech-hindi.zip", VoicePackFile.SPEECH_HI, 44)
    private val hdVoices = f("voices-hindi-hd.zip", VoicePackFile.VOICES_HI_HD, 4)
    private val hd = f("speech-hindi-hd.zip", VoicePackFile.SPEECH_HI_HD, 350)
    private val rescore = f("speech-hindi-hd-rescore.zip", VoicePackFile.SPEECH_HI_HD_RESCORE, 1200)
    private val manifest =
        VoicePackManifest(VoicePackManifest.NAME, 1, listOf(voices, english, standard, engine)) +
            VoicePackManifest(VoicePackManifest.NAME, 1, listOf(hdVoices, hd, rescore), folder = "hindi-hd-v1")

    private fun listed(f: VoicePackFile) = manifest.files.first { it.file == f.file }

    /** The app's tools over a real store, without the engine. */
    private class StoreTools(
        val store: VoicePackStore,
        var free: Long = Long.MAX_VALUE / 4,
    ) : VoiceTools {
        override val manifest = store.manifest
        override val supported = true
        override val hindiModel = store.hindiModel

        override fun missing(
            speech: SpokenLanguage?,
            voice: VoiceChoice?,
        ) = store.missing(speech, voice)

        override fun missingFor(
            speech: SpokenLanguage?,
            voice: VoiceChoice?,
            hindi: HindiModel,
        ) = store.missing(speech, voice, hindi)

        override fun hindiHdMissing() = store.hindiHdMissing()

        override fun hindiOnPhone() = store.hindiOnPhone()

        override fun downloadFile(f: VoicePackFile): File = store.downloadFile(f)

        override fun pieceFile(name: String): File = store.pieceFile(name)

        override fun piecePart(name: String): File = store.piecePart(name)

        override fun clearDownloadsOf(files: List<VoicePackFile>) = store.clearDownloadsOf(files)

        override fun freeBytes() = free

        override fun checkEngine() = true

        override fun addPackFiles(
            sources: List<() -> InputStream?>,
            progress: (Float) -> Unit,
        ) = PackAddResult(emptyList(), 0)

        override fun packBytes() = 0L

        override fun removePack() = store.remove()

        override fun recognize(
            projectId: ProjectId,
            media: MediaRef.Copied,
            language: SpokenLanguage,
            progress: (Float) -> Unit,
        ): List<VoicePhrase> = emptyList()

        override fun speak(
            projectId: ProjectId,
            phrases: List<VoicePhrase>,
            voice: VoiceChoice,
            language: SpokenLanguage,
            lengthMs: Long?,
            progress: (Float) -> Unit,
        ): SpokenVoice = error("unused")
    }

    private class Downloads : PackDownloads {
        override val state = MutableStateFlow<PackDownloadState>(PackDownloadState.Idle)
        val started = mutableListOf<List<VoicePackFile>>()

        override fun start(files: List<VoicePackFile>) {
            started += files
        }

        override fun cancel() = Unit

        override suspend fun cancelAndWait() = Unit
    }

    private var tier = 0

    private fun tools(
        model: HindiModel,
        free: Long = Long.MAX_VALUE / 4,
    ) = StoreTools(VoicePackStore(tmp.newFolder("tier-${tier++}"), manifest, "x86_64", model) { free }, free)

    private fun controller(
        model: HindiModel,
        downloads: PackDownloads = Downloads(),
        tools: StoreTools = tools(model),
    ) = VoiceChoiceController(
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        tools,
        ProjectId("p"),
        project = { ProjectFactory.blank(ProjectId("p")) },
        edit = { true },
        onNote = {},
        onCheckWords = {},
        onInserted = {},
        downloads = downloads,
        worker = Dispatchers.Unconfined,
        io = Dispatchers.Unconfined,
    )

    /** The dialog for a new voice with Hindi words, on a phone whose memory runs [model]. */
    private fun hindiAsk(
        model: HindiModel,
        downloads: PackDownloads = Downloads(),
        tools: StoreTools = tools(model),
    ): VoiceChoiceController =
        controller(model, downloads, tools).apply {
            speakIn(SpokenLanguage.HINDI)
            choose(VoiceChoice.INDIAN_MALE)
        }

    @Test
    fun `an 8 GB phone chooses between Hindi HD, recommended and picked, and standard Hindi, each with its size`() {
        val c = hindiAsk(HindiModel.FULL)
        val ask = c.packAsk.value!!
        assertThat(ask.hindi).isEqualTo(HindiModel.FULL)
        assertThat(ask.hindiOptions)
            .containsExactly(HindiOption(HindiModel.FULL, 4L + 350 + 1200, withVoices = true), HindiOption(HindiModel.SMALL, 44))
            .inOrder()
        assertThat(ask.files).containsExactly(listed(voices), listed(engine), listed(hdVoices), listed(hd), listed(rescore))
        assertThat(ask.hindiRecommended).isEqualTo(HindiModel.FULL)
    }

    @Test
    fun `a 4 GB phone chooses between the lighter Hindi HD and standard Hindi`() {
        val ask = hindiAsk(HindiModel.LIGHT).packAsk.value!!
        assertThat(ask.hindi).isEqualTo(HindiModel.LIGHT)
        assertThat(
            ask.hindiOptions,
        ).containsExactly(HindiOption(HindiModel.LIGHT, 354, withVoices = true), HindiOption(HindiModel.SMALL, 44)).inOrder()
        assertThat(ask.files).doesNotContain(listed(rescore))
    }

    @Test
    fun `a phone that runs only standard Hindi is offered no Hindi HD at all`() {
        val ask = hindiAsk(HindiModel.SMALL).packAsk.value!!
        assertThat(ask.hindi).isNull()
        assertThat(ask.hindiOptions).isEmpty()
        assertThat(ask.files).containsExactly(listed(voices), listed(standard), listed(engine)).inOrder()
        assertThat(ask.hindiRecommended).isNull()
    }

    @Test
    fun `English words alone have nothing to choose`() {
        val c = controller(HindiModel.FULL)
        c.choose(VoiceChoice.BRITISH_FEMALE)
        val ask = c.packAsk.value!!
        assertThat(ask.hindi).isNull()
        assertThat(ask.files).containsExactly(listed(voices), listed(english), listed(engine)).inOrder()
        // A pick for a dialog without the choice changes nothing.
        c.chooseHindi(HindiModel.SMALL)
        assertThat(c.packAsk.value).isEqualTo(ask)
    }

    @Test
    fun `picking standard Hindi downloads only its files, and the pick holds for the next dialog`() {
        val downloads = Downloads()
        val c = hindiAsk(HindiModel.FULL, downloads)
        c.chooseHindi(HindiModel.SMALL)
        val ask = c.packAsk.value!!
        assertThat(ask.hindi).isEqualTo(HindiModel.SMALL)
        assertThat(ask.files).containsExactly(listed(voices), listed(standard), listed(engine)).inOrder()
        assertThat(c.hindiPick.value).isEqualTo(HindiModel.SMALL)
        // Hindi HD, picked again: its files come back.
        c.chooseHindi(HindiModel.FULL)
        assertThat(c.packAsk.value!!.files).contains(listed(hd))
        c.chooseHindi(HindiModel.SMALL)
        c.downloadPack()
        assertThat(downloads.started.single()).containsExactly(listed(voices), listed(standard), listed(engine)).inOrder()
        // While it downloads, the pick cannot change under it.
        downloads.state.value = PackDownloadState.Running("w1", PackProgress(1, 10))
        c.chooseHindi(HindiModel.FULL)
        assertThat(c.packAsk.value!!.hindi).isEqualTo(HindiModel.SMALL)
        c.cancelDownload()
        downloads.state.value = PackDownloadState.Idle
        // Not now, then the dialog again: standard Hindi is still the one picked.
        c.choose(VoiceChoice.INDIAN_FEMALE)
        assertThat(c.packAsk.value!!.hindi).isEqualTo(HindiModel.SMALL)
    }

    @Test
    fun `a model the phone does not run is not taken as a pick`() {
        val c = hindiAsk(HindiModel.LIGHT)
        c.chooseHindi(HindiModel.FULL)
        assertThat(c.packAsk.value!!.hindi).isEqualTo(HindiModel.LIGHT)
        assertThat(c.packAsk.value!!.files).doesNotContain(listed(rescore))
    }

    @Test
    fun `a dialog brought back after the app was stopped keeps its pick and its steps`() {
        val c = controller(HindiModel.FULL)
        c.speakIn(SpokenLanguage.HINDI)
        c.restoreHindiPick(HindiModel.SMALL)
        c.restorePackAsk(steps = true, speech = SpokenLanguage.HINDI)
        val ask = c.packAsk.value!!
        assertThat(ask.steps).isTrue()
        assertThat(ask.hindi).isEqualTo(HindiModel.SMALL)
        assertThat(ask.files).containsExactly(listed(voices), listed(standard), listed(engine)).inOrder()
        // Saved before the choice existed: the recommended one.
        val older = controller(HindiModel.FULL)
        older.restorePackAsk(steps = false, speech = SpokenLanguage.HINDI)
        assertThat(older.packAsk.value!!.hindi).isEqualTo(HindiModel.FULL)
    }

    @Test
    fun `without the room for Hindi HD but with it for standard Hindi, standard Hindi is recommended and picked`() {
        // Standard Hindi's files need 2 x (90 + 10 + 44) unpacked, the largest zip again and the spare room;
        // Hindi HD's need far more.
        val free = 2 * (90L + 10 + 44) + 90 + VoicePackStore.SPARE_BYTES
        val c = hindiAsk(HindiModel.FULL, tools = tools(HindiModel.FULL, free))
        val ask = c.packAsk.value!!
        assertThat(ask.hindiRecommended).isEqualTo(HindiModel.SMALL)
        assertThat(ask.hindi).isEqualTo(HindiModel.SMALL)
        assertThat(ask.room).isEqualTo(0)
        // Hindi HD can still be picked, and then says how much to free.
        c.chooseHindi(HindiModel.FULL)
        assertThat(c.packAsk.value!!.hindi).isEqualTo(HindiModel.FULL)
        assertThat(c.packAsk.value!!.room).isGreaterThan(0)
        // Both options say whether they bring the two extra Indian voices.
        assertThat(ask.hindiOptions.map { it.withVoices }).containsExactly(true, false).inOrder()
    }

    @Test
    fun `after a download stopped, picking the other Hindi leaves the error and keeps what was downloaded until the other one downloads`() {
        val downloads = Downloads()
        val t = tools(HindiModel.FULL)
        val c = hindiAsk(HindiModel.FULL, downloads, t)
        c.downloadPack()
        downloads.state.value = PackDownloadState.Waiting("w1")
        // Parts of the voices file and of Hindi HD's model were downloaded before the connection dropped.
        val voicesPart =
            t.store
                .downloadFile(listed(voices))
                .apply { parentFile?.mkdirs() }
                .also { it.writeText("v") }
        val hdPart = t.store.downloadFile(listed(hd)).also { it.writeText("hd") }
        downloads.state.value = PackDownloadState.Failed("w1", com.itsluminous.clearmovie.data.voice.PackDownloadError.NETWORK)
        assertThat(c.download.value).isInstanceOf(PackDownloadState.Failed::class.java)
        c.chooseHindi(HindiModel.SMALL)
        assertThat(c.download.value).isEqualTo(PackDownloadState.Idle)
        assertThat(c.packAsk.value!!.hindi).isEqualTo(HindiModel.SMALL)
        assertThat(c.packAsk.value!!.files).containsExactly(listed(voices), listed(standard), listed(engine)).inOrder()
        // Only looking: picking Hindi HD again would carry on from its part.
        assertThat(hdPart.exists()).isTrue()
        // Standard Hindi downloads: Hindi HD's part goes, the shared voices file's part stays to carry on from.
        c.downloadPack()
        assertThat(downloads.started.last()).containsExactly(listed(voices), listed(standard), listed(engine)).inOrder()
        assertThat(hdPart.exists()).isFalse()
        assertThat(voicesPart.exists()).isTrue()
    }

    @Test
    fun `Download takes the Hindi shown picked, even when the room now would recommend the other`() {
        val downloads = Downloads()
        val t = tools(HindiModel.FULL, 2 * (90L + 10 + 44) + 90 + VoicePackStore.SPARE_BYTES)
        val c = hindiAsk(HindiModel.FULL, downloads, t)
        assertThat(c.packAsk.value!!.hindi).isEqualTo(HindiModel.SMALL)
        // Room freed meanwhile: Hindi HD would now fit, but the dialog showed standard Hindi picked.
        t.free = Long.MAX_VALUE / 4
        c.downloadPack()
        assertThat(downloads.started.single()).containsExactly(listed(voices), listed(standard), listed(engine)).inOrder()
        // And the other way: Hindi HD shown, the phone fills up: it says how much to free, and downloads nothing else.
        val d2 = Downloads()
        val t2 = tools(HindiModel.FULL)
        val c2 = hindiAsk(HindiModel.FULL, d2, t2)
        assertThat(c2.packAsk.value!!.hindi).isEqualTo(HindiModel.FULL)
        t2.free = 0
        c2.downloadPack()
        assertThat(d2.started).isEmpty()
        assertThat(c2.packAsk.value!!.hindi).isEqualTo(HindiModel.FULL)
        assertThat(c2.packAsk.value!!.room).isGreaterThan(0)
    }

    @Test
    fun `the pick saved with the screen is the one for the next dialogs`() {
        val c = controller(HindiModel.LIGHT)
        c.restoreHindiPick(HindiModel.SMALL)
        c.speakIn(SpokenLanguage.HINDI)
        c.choose(VoiceChoice.INDIAN_MALE)
        assertThat(c.packAsk.value!!.hindi).isEqualTo(HindiModel.SMALL)
        // Not picked: nothing is saved, so the recommended one stays a default.
        assertThat(controller(HindiModel.LIGHT).hindiPick.value).isNull()
    }
}
