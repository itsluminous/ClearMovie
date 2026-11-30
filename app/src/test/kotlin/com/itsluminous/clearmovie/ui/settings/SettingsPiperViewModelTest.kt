package com.itsluminous.clearmovie.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.db.ClearMovieDatabase
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.files.StorageUsage
import com.itsluminous.clearmovie.data.settings.SettingsRepository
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

/** Settings' Piper row behind the screen (cm-voice-piper): its files, Download and Remove, and the guards it shares with the Hindi rows. */
@RunWith(RobolectricTestRunner::class)
class SettingsPiperViewModelTest {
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
    private val piper = f("voices-piper-hindi.zip", VoicePackFile.VOICES_PIPER_HI, 27)

    private inner class Tools : VoiceTools {
        override val manifest = VoicePackManifest(VoicePackManifest.NAME, 1, listOf(voices, engine, standard, hd, piper))
        override val supported = true
        override var engineWorks: Boolean? = null
        override val hindiModel = HindiModel.LIGHT
        var piperMissing = listOf(engine, piper)
        var piperBytes = 0L
        var removedPiper = 0
        var free = Long.MAX_VALUE / 4

        override fun piperMissing() = piperMissing

        override fun piperBytes() = piperBytes

        override fun removePiper() {
            removedPiper++
            piperBytes = 0
            piperMissing = listOf(piper)
        }

        override fun hindiHdMissing() = listOf(hd)

        override fun standardHindiMissing() = listOf(standard)

        override fun freeBytes() = free

        override fun missing(
            speech: SpokenLanguage?,
            voice: VoiceChoice?,
        ) = emptyList<VoicePackFile>()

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

        override fun cancel() {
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

    private fun <T> eventually(read: () -> T?): T {
        repeat(750) {
            read()?.let { return it }
            Thread.sleep(20)
        }
        error("never came")
    }

    private fun offer(vm: SettingsViewModel) = eventually { vm.piper.value }

    @Test
    fun `the row lists the voices' file with the engine they need, and tells its own download`() {
        val o = offer(viewModel())
        assertThat(o.files).containsExactly(engine, piper)
        assertThat(o.withPack).isTrue()
        assertThat(o.added).isFalse()
        assertThat(o.names).containsExactly(piper.file)
        assertThat(o.copy(download = PackDownloadState.Running("w", PackProgress(1, 2), setOf(engine.file, piper.file))).mine).isTrue()
        assertThat(o.copy(download = PackDownloadState.Running("w", PackProgress(1, 2), setOf(standard.file))).mine).isFalse()
        assertThat(o.copy(download = PackDownloadState.Waiting(SettingsViewModel.STARTING_PIPER)).mine).isTrue()
        assertThat(o.copy(download = PackDownloadState.Waiting(SettingsViewModel.STARTING_HD)).mine).isFalse()
    }

    @Test
    fun `Download starts the row's files, shows every row starting, and nothing else starts meanwhile`() {
        val vm = viewModel()
        offer(vm)
        eventually { vm.hindiHd.value }
        vm.downloadPiper()
        eventually { downloads.started.singleOrNull() }
        assertThat(downloads.started.single()).containsExactly(engine, piper)
        // Every row shows it starting, so the Hindi rows offer nothing to tap until the worker reports it.
        assertThat(eventually { vm.piper.value?.takeIf { it.running } }.mine).isTrue()
        val hindi = eventually { vm.hindiHd.value?.takeIf { it.running } }
        assertThat(hindi.downloadFor).isNull()
        vm.downloadHindi(HindiModel.SMALL)
        vm.downloadPiper()
        vm.removePiper()
        vm.removeHindi(HindiModel.SMALL)
        Thread.sleep(300)
        assertThat(downloads.started).hasSize(1)
        assertThat(tools.removedPiper).isEqualTo(0)
    }

    @Test
    fun `a Hindi download shows on the Piper row as another's, and Piper's Download waits for it`() {
        val vm = viewModel()
        offer(vm)
        eventually { vm.hindiHd.value }
        vm.downloadHindi(HindiModel.SMALL)
        eventually { downloads.started.singleOrNull() }
        val o = eventually { vm.piper.value?.takeIf { it.running } }
        assertThat(o.mine).isFalse()
        vm.downloadPiper()
        Thread.sleep(300)
        assertThat(downloads.started).hasSize(1)
    }

    @Test
    fun `Download without the room says how much to free and starts nothing`() {
        val vm = viewModel()
        offer(vm)
        tools.free = 0
        vm.downloadPiper()
        val room =
            eventually {
                vm.piper.value
                    ?.room
                    ?.takeIf { it > 0 }
            }
        assertThat(room).isEqualTo(tools.roomNeeded(listOf(engine, piper)))
        assertThat(downloads.started).isEmpty()
    }

    @Test
    fun `Remove waits for no download, takes the voices away and measures again`() {
        tools.piperBytes = 54
        tools.piperMissing = emptyList()
        val vm = viewModel()
        assertThat(offer(vm).added).isTrue()
        downloads.state.value = PackDownloadState.Running("w", PackProgress(1, 2), setOf(standard.file))
        eventually { vm.piper.value?.takeIf { it.running } }
        vm.removePiper()
        Thread.sleep(200)
        assertThat(tools.removedPiper).isEqualTo(0)
        downloads.state.value = PackDownloadState.Idle
        eventually { vm.piper.value?.takeIf { !it.running } }
        vm.removePiper()
        eventually { vm.piper.value?.takeIf { !it.added } }
        assertThat(tools.removedPiper).isEqualTo(1)
        assertThat(vm.piper.value!!.removing).isFalse()
    }

    @Test
    fun `no row where the engine does not load and the voices are not here, nor where the pack has none`() {
        tools.engineWorks = false
        val vm = viewModel()
        eventually { vm.storage.value }
        Thread.sleep(300)
        assertThat(vm.piper.value).isNull()
        // Here, they stay removable.
        tools.piperBytes = 54
        vm.refresh()
        assertThat(eventually { vm.piper.value }.added).isTrue()
        val plain =
            object : VoiceTools by tools {
                override val manifest = VoicePackManifest(VoicePackManifest.NAME, 1, listOf(voices, engine, standard))
            }
        val vm2 = SettingsViewModel(Settings, StorageUsage(db, AppFiles(File(tmp.root, "f2"), File(tmp.root, "c2"))), plain)
        vm2.refresh()
        eventually { vm2.storage.value }
        Thread.sleep(300)
        assertThat(vm2.piper.value).isNull()
    }
}
