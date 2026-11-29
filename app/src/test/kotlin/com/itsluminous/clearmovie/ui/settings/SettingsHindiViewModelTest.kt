package com.itsluminous.clearmovie.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.db.ClearMovieDatabase
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.files.StorageUsage
import com.itsluminous.clearmovie.data.settings.SettingsRepository
import com.itsluminous.clearmovie.data.voice.HindiOnPhone
import com.itsluminous.clearmovie.data.voice.PackAddResult
import com.itsluminous.clearmovie.data.voice.PackDownloadState
import com.itsluminous.clearmovie.data.voice.PackDownloads
import com.itsluminous.clearmovie.data.voice.PackProgress
import com.itsluminous.clearmovie.data.voice.SpokenVoice
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.AppSettings
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import com.itsluminous.clearmovie.testing.fileDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors

/** Settings' Hindi rows behind the screen (cm-hindi-hd-choice): which files each Download takes, room, and Remove's guards. */
@RunWith(RobolectricTestRunner::class)
class SettingsHindiViewModelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private lateinit var db: ClearMovieDatabase

    private fun f(
        name: String,
        part: String,
        bytes: Long,
    ) = VoicePackFile(name, part, bytes, bytes * 2, 1, "a".repeat(64), if (part == VoicePackFile.ENGINE) "x86_64" else null)

    private val voices = f("voices.zip", VoicePackFile.VOICES, 90)
    private val engine = f("engine-x86_64.zip", VoicePackFile.ENGINE, 10)
    private val standard = f("speech-hindi.zip", VoicePackFile.SPEECH_HI, 44)
    private val hd = f("speech-hindi-hd.zip", VoicePackFile.SPEECH_HI_HD, 350)
    private val rescore = f("speech-hindi-hd-rescore.zip", VoicePackFile.SPEECH_HI_HD_RESCORE, 1200)

    private inner class Tools : VoiceTools {
        override val manifest = VoicePackManifest(VoicePackManifest.NAME, 1, listOf(voices, engine, standard, hd, rescore))
        override val supported = true
        override val hindiModel = HindiModel.FULL
        var hdMissing = listOf(hd, rescore)
        var standardMissing = listOf(standard)
        var onPhone = HindiOnPhone()
        var free = Long.MAX_VALUE / 4
        val removed = mutableListOf<HindiModel>()

        /** Held while the room is checked, when set: a test taps again meanwhile. */
        var roomGate: java.util.concurrent.CountDownLatch? = null

        override fun roomNeeded(files: List<VoicePackFile>): Long {
            roomGate?.await(10, java.util.concurrent.TimeUnit.SECONDS)
            return super.roomNeeded(files)
        }

        override fun missing(
            speech: SpokenLanguage?,
            voice: VoiceChoice?,
        ) = emptyList<VoicePackFile>()

        override fun hindiHdMissing() = hdMissing

        override fun standardHindiMissing() = standardMissing

        override fun hindiOnPhone() = onPhone

        override fun removeHindi(model: HindiModel) {
            removed += model
            onPhone = if (model == HindiModel.SMALL) onPhone.copy(standardBytes = 0) else onPhone.copy(hdBytes = 0)
        }

        override fun freeBytes() = free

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

        var cancelled = 0

        override fun cancel() {
            cancelled++
            state.value = PackDownloadState.Idle
        }

        override suspend fun cancelAndWait() = Unit
    }

    private object Settings : SettingsRepository {
        override val settings: Flow<AppSettings> = flowOf(AppSettings())
        override val mediaAccessAsked: Flow<Boolean> = flowOf(true)

        override suspend fun setMediaAccessAsked() = Unit

        override suspend fun setThemeMode(mode: ThemeMode) = Unit

        override suspend fun setDynamicColor(enabled: Boolean) = Unit
    }

    private val tools = Tools()
    private val downloads = Downloads()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        db = fileDatabase(context, File(tmp.root, "db"))
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
        main.close()
    }

    private fun viewModel() =
        SettingsViewModel(
            Settings,
            StorageUsage(db, AppFiles(File(tmp.root, "files"), File(tmp.root, "cache"))),
            tools,
            packDownloads = downloads,
        ).also { it.refresh() }

    /** Waits for [read] to give a value: the view model works on its own threads, slower while the whole suite runs. */
    private fun <T> eventually(read: () -> T?): T {
        repeat(750) {
            read()?.let { return it }
            Thread.sleep(20)
        }
        error("never came")
    }

    private fun offer(vm: SettingsViewModel) = eventually { vm.hindiHd.value }

    @Test
    fun `the offer lists Hindi HD's and standard Hindi's files, and the names that tell a download's row`() {
        val o = offer(viewModel())
        assertThat(o.files).containsExactly(hd, rescore)
        assertThat(o.standardFiles).containsExactly(standard)
        assertThat(o.hdNames).containsExactly(hd.file, rescore.file)
        assertThat(o.standardNames).containsExactly(standard.file)
        assertThat(o.copy(download = PackDownloadState.Running("w", PackProgress(1, 2), setOf("voices.zip", hd.file))).downloadFor)
            .isEqualTo(HindiModel.FULL)
        assertThat(o.copy(download = PackDownloadState.Running("w", PackProgress(1, 2), setOf(standard.file))).downloadFor)
            .isEqualTo(HindiModel.SMALL)
        assertThat(o.copy(download = PackDownloadState.Running("w", PackProgress(1, 2), setOf("speech-english.zip"))).downloadFor).isNull()
        // Hindi HD's voices file alone: Hindi HD's row once its speech is here (finishing it), no row before.
        val voicesOnly = PackDownloadState.Running("w", PackProgress(1, 2), setOf("voices-hindi-hd.zip"))
        assertThat(o.copy(download = voicesOnly, hdVoicesNames = setOf("voices-hindi-hd.zip")).downloadFor).isNull()
        assertThat(
            o.copy(download = voicesOnly, hdVoicesNames = setOf("voices-hindi-hd.zip"), onPhone = HindiOnPhone(hdBytes = 1)).downloadFor,
        ).isEqualTo(HindiModel.FULL)
    }

    @Test
    fun `Download without the room says how much to free and starts nothing, and with it starts that row's files`() {
        val vm = viewModel()
        assertThat(offer(vm).room).isEqualTo(0)
        // The room is checked again on the tap: the phone filled up since Settings opened.
        tools.free = 0
        vm.downloadHindi(HindiModel.FULL)
        val room =
            eventually {
                vm.hindiHd.value
                    ?.room
                    ?.takeIf { it > 0 }
            }
        assertThat(room).isEqualTo(tools.roomNeeded(listOf(hd, rescore)))
        assertThat(downloads.started).isEmpty()
        tools.free = Long.MAX_VALUE / 4
        vm.downloadHindi(HindiModel.SMALL)
        eventually { downloads.started.singleOrNull() }
        assertThat(downloads.started.single()).containsExactly(standard)
        // Shown as starting on standard Hindi's row until the worker reports it.
        assertThat(eventually { vm.hindiHd.value?.downloadFor }).isEqualTo(HindiModel.SMALL)
        // A second Download while it starts is ignored.
        vm.downloadHindi(HindiModel.FULL)
        Thread.sleep(200)
        assertThat(downloads.started).hasSize(1)
    }

    @Test
    fun `a second Download while the room is checked starts nothing more`() {
        val vm = viewModel()
        offer(vm)
        val gate = java.util.concurrent.CountDownLatch(1)
        tools.roomGate = gate
        vm.downloadHindi(HindiModel.FULL)
        vm.downloadHindi(HindiModel.FULL)
        vm.downloadHindi(HindiModel.SMALL)
        // A removal asked for meanwhile waits too.
        vm.removeHindi(HindiModel.FULL)
        gate.countDown()
        eventually { downloads.started.singleOrNull() }
        Thread.sleep(300)
        assertThat(downloads.started).hasSize(1)
        assertThat(downloads.started.single()).containsExactly(hd, rescore)
        assertThat(tools.removed).isEmpty()
        assertThat(vm.hindiHd.value!!.room).isEqualTo(0)
    }

    @Test
    fun `Remove waits for no download, takes the one recognizer away and measures again`() {
        tools.onPhone = HindiOnPhone(hdBytes = 3_000, standardBytes = 82)
        tools.hdMissing = emptyList()
        tools.standardMissing = emptyList()
        val vm = viewModel()
        offer(vm)
        downloads.state.value = PackDownloadState.Running("w", PackProgress(1, 2), setOf("speech-english.zip"))
        eventually { vm.hindiHd.value?.takeIf { it.running } }
        vm.removeHindi(HindiModel.FULL)
        Thread.sleep(200)
        assertThat(tools.removed).isEmpty()
        downloads.state.value = PackDownloadState.Idle
        eventually { vm.hindiHd.value?.takeIf { !it.running } }
        vm.removeHindi(HindiModel.FULL)
        eventually { vm.hindiHd.value?.takeIf { !it.onPhone.hd } }
        assertThat(tools.removed).containsExactly(HindiModel.FULL)
        assertThat(vm.hindiHd.value!!.removing).isNull()
        assertThat(
            vm.hindiHd.value!!
                .onPhone.standard,
        ).isTrue()
    }

    @Test
    fun `nothing is offered where the voice pack has no Hindi HD`() {
        val plain =
            object : VoiceTools by tools {
                override val manifest = VoicePackManifest(VoicePackManifest.NAME, 1, listOf(voices, engine, standard))
            }
        val vm =
            SettingsViewModel(
                Settings,
                StorageUsage(db, AppFiles(File(tmp.root, "f2"), File(tmp.root, "c2"))),
                plain,
                packDownloads = downloads,
            )
        vm.refresh()
        // Measured (the storage report comes first, then the Hindi rows), and still nothing to show.
        eventually { vm.storage.value }
        Thread.sleep(300)
        assertThat(vm.hindiHd.value).isNull()
    }

    @Test
    fun `turning Change voice off leaves a download under way alone, so nothing downloaded is lost`() {
        val vm = viewModel()
        offer(vm)
        downloads.state.value = PackDownloadState.Running("w", PackProgress(1, 10), setOf(hd.file))
        vm.setVoiceChange(false)
        assertThat(downloads.cancelled).isEqualTo(0)
        assertThat(downloads.state.value).isInstanceOf(PackDownloadState.Running::class.java)
    }
}
