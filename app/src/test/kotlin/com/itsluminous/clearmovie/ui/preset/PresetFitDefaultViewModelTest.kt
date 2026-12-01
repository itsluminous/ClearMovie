package com.itsluminous.clearmovie.ui.preset

import android.content.Context
import android.provider.MediaStore
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.db.ClearMovieDatabase
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.media.MediaCopier
import com.itsluminous.clearmovie.data.media.MediaStoreGateway
import com.itsluminous.clearmovie.data.preset.PresetParts
import com.itsluminous.clearmovie.data.preset.PresetStore
import com.itsluminous.clearmovie.data.preset.PresetStoreTest
import com.itsluminous.clearmovie.data.settings.VoiceChangeSetting
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.testing.FakeMediaProvider
import com.itsluminous.clearmovie.testing.FakeOtherAppProvider
import com.itsluminous.clearmovie.testing.fileDatabase
import com.itsluminous.clearmovie.ui.navigation.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.Executors

/**
 * cm-fit-type (Robolectric): a preset's default fit on the new-preset and the
 * preset editor screens' view models, over a real preset store. It starts at
 * Fill, is a draft that survives the system closing the app, and Create or
 * Save stores it; a video made from the preset copies it.
 */
@RunWith(RobolectricTestRunner::class)
class PresetFitDefaultViewModelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private lateinit var db: ClearMovieDatabase
    private lateinit var store: PresetStore

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        Robolectric.setupContentProvider(FakeOtherAppProvider::class.java, PresetStoreTest.DOCS)
        db = fileDatabase(context, File(tmp.root, "db"))
        var n = 0
        store =
            PresetStore(
                assets = context.assets,
                resolver = context.contentResolver,
                gateway = MediaStoreGateway(context),
                db = db,
                files = AppFiles(File(tmp.root, "files"), File(tmp.root, "cache")),
                copier = MediaCopier(Dispatchers.IO, bufferBytes = 4096),
                probe = PresetStoreTest.FakeProbe(),
                freeBytes = { 10_000_000_000L },
                dispatcher = Dispatchers.IO,
                randomToken = { "tok" + (++n).toString().padStart(5, '0') },
            )
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
        main.close()
    }

    private fun <T> await(
        read: () -> T,
        done: (T) -> Boolean,
    ): T =
        runBlocking {
            withTimeout(10_000) {
                while (!done(read())) delay(10)
                read()
            }
        }

    private fun editor(state: SavedStateHandle): PresetEditViewModel {
        val vm = runBlocking(main) { PresetEditViewModel(state, store, { _, _, _ -> null }, NO_VOICES) }
        await({ vm.ui.value }) { it.preset != null }
        return vm
    }

    /**
     * cm-voice-toggle: Edit preset follows Settings' Change voice, and with it off a default voice cannot
     * be chosen (the card is hidden; the call is ignored), so the preset keeps the voice it has.
     */
    @Test
    fun `the default voice follows Settings' Change voice, and cannot change while it is off`() {
        val id = runBlocking { requireNotNull(store.create("Shaadi", PresetParts(intro = false, frame = false, ending = null))) }
        val switch = kotlinx.coroutines.flow.MutableStateFlow(false)
        val setting =
            object : com.itsluminous.clearmovie.data.settings.VoiceChangeSetting {
                override val on: kotlinx.coroutines.flow.Flow<Boolean> = switch

                override fun peek(): Boolean = switch.value

                override suspend fun set(on: Boolean) {
                    switch.value = on
                }
            }
        val voices =
            object : VoiceTools by VoiceTools.NONE {
                override val supported = true
                override val engineWorks: Boolean? = true
            }
        val state = SavedStateHandle(mapOf(Routes.ARG_PRESET to id.value))
        val vm = runBlocking(main) { PresetEditViewModel(state, store, { _, _, _ -> null }, voices, setting) }
        await({ vm.ui.value }) { it.preset != null }
        assertThat(vm.ui.value.voiceChange).isFalse()
        runBlocking(main) { vm.setVoice(com.itsluminous.clearmovie.domain.model.VoiceChoice.BRITISH_MALE) }
        assertThat(vm.ui.value.draftVoice).isNull()
        switch.value = true
        await({ vm.ui.value }) { it.voiceChange }
        runBlocking(main) { vm.setVoice(com.itsluminous.clearmovie.domain.model.VoiceChoice.BRITISH_MALE) }
        assertThat(vm.ui.value.draftVoice).isEqualTo(com.itsluminous.clearmovie.domain.model.VoiceChoice.BRITISH_MALE)
    }

    private fun stored(id: PresetId): Fit = runBlocking { requireNotNull(store.definition(id)).preset.defaultFit }

    @Test
    fun `a new preset starts at Fill, keeps the chosen fit across the app being closed, and Create stores it`() {
        val state = SavedStateHandle()
        val vm = runBlocking(main) { PresetCreateViewModel(state, store, VoiceTools.NONE) }
        assertThat(vm.ui.value.fit).isEqualTo(Fit.FILL_CROP)
        runBlocking(main) {
            vm.setName("Shaadi")
            vm.setFrame(false)
            vm.setIntro(false)
            vm.setFit(Fit.FIT_BLUR)
        }
        // The system closes the app: a new view model on the same saved state has the choice.
        val again = runBlocking(main) { PresetCreateViewModel(state, store, VoiceTools.NONE) }
        assertThat(again.ui.value.fit).isEqualTo(Fit.FIT_BLUR)
        runBlocking(main) { again.create() }
        val id = runBlocking { withTimeout(10_000) { again.events.first() } }
        assertThat(stored(id)).isEqualTo(Fit.FIT_BLUR)
        // A video made from it starts new photos and videos with it.
        val preset = runBlocking { requireNotNull(store.definition(id)).preset }
        assertThat(ProjectFactory.fromPreset(ProjectId("v"), preset, runBlocking { store.presetMedia(id) }).defaultFit)
            .isEqualTo(Fit.FIT_BLUR)
    }

    @Test
    fun `a new preset can start with a default language and voice, kept across the app being closed, and Create stores them`() {
        // cm-voice-pick-sheet.
        val voices =
            object : VoiceTools by VoiceTools.NONE {
                override val supported = true
                override val engineWorks: Boolean? = true
            }
        val state = SavedStateHandle()
        val vm = runBlocking(main) { PresetCreateViewModel(state, store, voices) }
        assertThat(vm.ui.value.voiceChange).isTrue()
        assertThat(vm.ui.value.voice).isEqualTo(com.itsluminous.clearmovie.domain.model.VoiceChoice.NONE)
        assertThat(vm.ui.value.voiceLanguage).isEqualTo(com.itsluminous.clearmovie.domain.model.SpokenLanguage.ENGLISH)
        runBlocking(main) {
            vm.setName("Shaadi")
            vm.setFrame(false)
            vm.setIntro(false)
            vm.setVoiceLanguage(com.itsluminous.clearmovie.domain.model.SpokenLanguage.HINDI)
            vm.setVoice(com.itsluminous.clearmovie.domain.model.VoiceChoice.INDIAN_FEMALE)
        }
        val again = runBlocking(main) { PresetCreateViewModel(state, store, voices) }
        assertThat(again.ui.value.voice).isEqualTo(com.itsluminous.clearmovie.domain.model.VoiceChoice.INDIAN_FEMALE)
        assertThat(again.ui.value.voiceLanguage).isEqualTo(com.itsluminous.clearmovie.domain.model.SpokenLanguage.HINDI)
        runBlocking(main) { again.create() }
        val id = runBlocking { withTimeout(10_000) { again.events.first() } }
        val preset = runBlocking { requireNotNull(store.definition(id)).preset }
        assertThat(preset.voice).isEqualTo(com.itsluminous.clearmovie.domain.model.VoiceChoice.INDIAN_FEMALE)
        assertThat(preset.voiceLanguage).isEqualTo(com.itsluminous.clearmovie.domain.model.SpokenLanguage.HINDI)
        // A video made from it starts its voice sheet there.
        val project = ProjectFactory.fromPreset(ProjectId("v"), preset, runBlocking { store.presetMedia(id) })
        assertThat(project.defaultVoiceLanguage).isEqualTo(com.itsluminous.clearmovie.domain.model.SpokenLanguage.HINDI)
    }

    private val voicesOff =
        object : VoiceChangeSetting {
            override val on = kotlinx.coroutines.flow.flowOf(false)

            override fun peek() = false

            override suspend fun set(on: Boolean) = Unit
        }

    @Test
    fun `a new preset made without picking a voice keeps the template's, and with Change voice off none can be picked`() {
        val vm = runBlocking(main) { PresetCreateViewModel(SavedStateHandle(), store, VoiceTools.NONE, voicesOff) }
        runBlocking(main) { vm.setVoice(com.itsluminous.clearmovie.domain.model.VoiceChoice.NONE) }
        runBlocking(main) { vm.setVoiceLanguage(com.itsluminous.clearmovie.domain.model.SpokenLanguage.HINDI) }
        assertThat(vm.ui.value.draftVoice).isNull()
        assertThat(vm.ui.value.draftVoiceLanguage).isNull()
        val id = runBlocking { requireNotNull(store.create("Shaadi", PresetParts(intro = false, frame = false, ending = null))) }
        val preset = runBlocking { requireNotNull(store.definition(id)).preset }
        assertThat(preset.voice).isEqualTo(com.itsluminous.clearmovie.domain.model.VoiceChoice.NONE)
        assertThat(preset.voiceLanguage).isNull()
    }

    @Test
    fun `a preset made without choosing keeps Fill, as every preset before it`() {
        val id = runBlocking { requireNotNull(store.create("Shaadi", PresetParts(intro = false, frame = false, ending = null))) }
        assertThat(stored(id)).isEqualTo(Fit.FILL_CROP)
    }

    @Test
    fun `the editor's default fit is a draft that survives the app being closed, and Save stores it`() {
        val id = runBlocking { requireNotNull(store.create("Shaadi", PresetParts(intro = false, frame = false, ending = null))) }
        val state = SavedStateHandle(mapOf(Routes.ARG_PRESET to id.value))
        val vm = editor(state)
        assertThat(vm.ui.value.fit).isEqualTo(Fit.FILL_CROP)
        runBlocking(main) { vm.setFit(Fit.FIT_BARS) }
        assertThat(vm.ui.value.fit).isEqualTo(Fit.FIT_BARS)
        // A changed fit is a change: leaving asks first, and Save has something to store.
        assertThat(PresetEditViewModel.changedPreset(vm.ui.value.preset!!, vm.ui.value, "Shaadi", "")?.defaultFit)
            .isEqualTo(Fit.FIT_BARS)
        val again = editor(state)
        assertThat(again.ui.value.fit).isEqualTo(Fit.FIT_BARS)
        // Still only a draft.
        assertThat(stored(id)).isEqualTo(Fit.FILL_CROP)
        runBlocking(main) { again.save("Shaadi", "") }
        await({ again.ui.value }) { it.draftFit == null && !it.busy }
        assertThat(stored(id)).isEqualTo(Fit.FIT_BARS)
        // Choosing the fit it already has changes nothing.
        val third = editor(SavedStateHandle(mapOf(Routes.ARG_PRESET to id.value)))
        runBlocking(main) { third.setFit(Fit.FIT_BARS) }
        assertThat(PresetEditViewModel.changedPreset(third.ui.value.preset!!, third.ui.value, "Shaadi", "")).isNull()
    }

    private companion object {
        val NO_VOICES: VoiceTools = VoiceTools.NONE
    }
}
