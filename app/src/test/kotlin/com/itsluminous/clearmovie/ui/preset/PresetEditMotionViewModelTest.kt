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
import com.itsluminous.clearmovie.data.voice.SpokenVoice
import com.itsluminous.clearmovie.data.voice.VoiceSource
import com.itsluminous.clearmovie.data.voice.VoiceSources
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.AnimKind
import com.itsluminous.clearmovie.domain.model.PhoneLocale
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.Transition
import com.itsluminous.clearmovie.domain.model.TransitionKind
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.testing.FakeMediaProvider
import com.itsluminous.clearmovie.testing.FakeOtherAppProvider
import com.itsluminous.clearmovie.testing.fileDatabase
import com.itsluminous.clearmovie.ui.navigation.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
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
 * cm-preset-motion-defaults (Robolectric): the preset editor's view model over
 * a real preset store. The default animation and transition are a draft that
 * survives the system closing the app, and Save stores them. So is the
 * default voice (cm-preset-voice-default), which is off where the voice
 * pack cannot run.
 */
@RunWith(RobolectricTestRunner::class)
class PresetEditMotionViewModelTest {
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

    private fun viewModel(
        state: SavedStateHandle,
        voices: VoiceTools = VOICES,
        sources: VoiceSources = VoiceSources.NONE,
        change: VoiceChangeSetting = VoiceChangeSetting.ON,
    ): PresetEditViewModel {
        val vm = runBlocking(main) { PresetEditViewModel(state, store, { _, _, _ -> null }, voices, change, sources) }
        await(vm) { it.preset != null }
        return vm
    }

    private fun await(
        vm: PresetEditViewModel,
        done: (PresetEditUi) -> Boolean,
    ): PresetEditUi =
        runBlocking {
            withTimeout(10_000) {
                while (!done(vm.ui.value)) delay(10)
                vm.ui.value
            }
        }

    private fun made(): PresetId =
        runBlocking {
            requireNotNull(store.create("Shaadi", PresetParts(intro = false, frame = false, ending = null)))
        }

    @Test
    fun `the default animation and transition are a draft that survives the app being closed, and Save stores them`() {
        val id = made()
        val state = SavedStateHandle(mapOf(Routes.ARG_PRESET to id.value))
        val vm = viewModel(state)
        // A new preset starts with the template's.
        assertThat(vm.ui.value.photoAnimation).isEqualTo(AnimKind.KEN_BURNS_IN)
        assertThat(vm.ui.value.transition).isEqualTo(Transition(TransitionKind.CROSSFADE, 600))
        runBlocking(main) {
            vm.setPhotoAnimation(AnimKind.KEN_BURNS_OUT)
            // Not a photo animation all through: refused, the draft stays.
            vm.setPhotoAnimation(AnimKind.FADE_IN)
            vm.setTransition(TransitionKind.NONE)
            vm.setTransition(TransitionKind.WIPE_LEFT)
        }
        assertThat(vm.ui.value.photoAnimation).isEqualTo(AnimKind.KEN_BURNS_OUT)
        assertThat(vm.ui.value.transition).isEqualTo(Transition(TransitionKind.WIPE_LEFT, 600))
        // The system closes the app: a new view model on the same saved state has the draft.
        val again = viewModel(state)
        assertThat(again.ui.value.photoAnimation).isEqualTo(AnimKind.KEN_BURNS_OUT)
        assertThat(again.ui.value.transition).isEqualTo(Transition(TransitionKind.WIPE_LEFT, 600))
        // Still only a draft.
        assertThat(runBlocking { store.definition(id) }!!.preset.effects.photoDuring).isEqualTo(AnimKind.KEN_BURNS_IN)
        runBlocking(main) { again.save("Shaadi", "") }
        await(again) { it.draftEffects == null && !it.busy }
        val saved = runBlocking { store.definition(id) }!!.preset.effects
        assertThat(saved.photoDuring).isEqualTo(AnimKind.KEN_BURNS_OUT)
        assertThat(saved.mainTransition).isEqualTo(Transition(TransitionKind.WIPE_LEFT, 600))
        // The caption animation was not touched.
        assertThat(saved.textStart).isEqualTo(AnimKind.FADE_IN)
    }

    @Test
    fun `reverting the effects puts the draft back and leaves the caption draft alone`() {
        val vm = viewModel(SavedStateHandle(mapOf(Routes.ARG_PRESET to made().value)))
        runBlocking(main) {
            vm.setWords("Swagat")
            vm.setTransition(TransitionKind.CIRCLE)
            vm.revertEffects(null)
        }
        assertThat(vm.ui.value.transition).isEqualTo(Transition(TransitionKind.CROSSFADE, 600))
        assertThat(vm.ui.value.draftEffects).isNull()
        assertThat(vm.ui.value.draftWords).isEqualTo("Swagat")
    }

    @Test
    fun `the default voice is a draft that survives the app being closed, and Save stores it`() {
        val id = made()
        val state = SavedStateHandle(mapOf(Routes.ARG_PRESET to id.value))
        val vm = viewModel(state)
        // A new preset starts with No change.
        assertThat(vm.ui.value.voice).isEqualTo(VoiceChoice.NONE)
        assertThat(vm.ui.value.voiceAvailable).isTrue()
        runBlocking(main) { vm.setVoice(VoiceChoice.INDIAN_FEMALE) }
        assertThat(vm.ui.value.voice).isEqualTo(VoiceChoice.INDIAN_FEMALE)
        val again = viewModel(state)
        assertThat(again.ui.value.voice).isEqualTo(VoiceChoice.INDIAN_FEMALE)
        assertThat(runBlocking { store.definition(id) }!!.preset.voice).isEqualTo(VoiceChoice.NONE)
        runBlocking(main) { again.save("Shaadi", "") }
        await(again) { it.draftVoice == null && !it.busy }
        val saved = runBlocking { store.definition(id) }!!.preset
        assertThat(saved.voice).isEqualTo(VoiceChoice.INDIAN_FEMALE)
        // The rest of the preset is as it was.
        assertThat(saved.effects.photoDuring).isEqualTo(AnimKind.KEN_BURNS_IN)
        // Back to No change, and saved again (the screen reads the preset again when it shows).
        runBlocking(main) { again.refresh() }
        await(again) { it.preset?.voice == VoiceChoice.INDIAN_FEMALE }
        runBlocking(main) { again.setVoice(VoiceChoice.NONE) }
        assertThat(PresetEditViewModel.changedPreset(saved, again.ui.value, "Shaadi", "")?.voice).isEqualTo(VoiceChoice.NONE)
        runBlocking(main) { again.save("Shaadi", "") }
        await(again) { it.draftVoice == null && !it.busy }
        assertThat(runBlocking { store.definition(id) }!!.preset.voice).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `the default language comes first, filters the voice, survives the app being closed, and Save stores both`() {
        // cm-voice-pick-sheet.
        val id = made()
        val state = SavedStateHandle(mapOf(Routes.ARG_PRESET to id.value))
        val vm = viewModel(state)
        // A preset from before it shows English with No change.
        assertThat(vm.ui.value.voiceLanguage).isEqualTo(SpokenLanguage.ENGLISH)
        runBlocking(main) { vm.setVoice(VoiceChoice.BRITISH_MALE) }
        // Hindi: a voice that does not say it gives way to the Indian one of the same gender.
        runBlocking(main) { vm.setVoiceLanguage(SpokenLanguage.HINDI) }
        assertThat(vm.ui.value.voice).isEqualTo(VoiceChoice.INDIAN_MALE)
        assertThat(vm.ui.value.voiceLanguage).isEqualTo(SpokenLanguage.HINDI)
        val again = viewModel(state)
        assertThat(again.ui.value.voiceLanguage).isEqualTo(SpokenLanguage.HINDI)
        assertThat(again.ui.value.voice).isEqualTo(VoiceChoice.INDIAN_MALE)
        runBlocking(main) { again.save("Shaadi", "") }
        await(again) { it.draftVoice == null && !it.busy }
        val saved = runBlocking { store.definition(id) }!!.preset
        assertThat(saved.voice).isEqualTo(VoiceChoice.INDIAN_MALE)
        assertThat(saved.voiceLanguage).isEqualTo(SpokenLanguage.HINDI)
        // An Indian voice says English too: picking it in Hindi keeps Hindi.
        runBlocking(main) { again.refresh() }
        await(again) { it.preset?.voiceLanguage == SpokenLanguage.HINDI }
        assertThat(again.ui.value.voiceLanguage).isEqualTo(SpokenLanguage.HINDI)
        // With Change voice off the language cannot be changed.
        val off = viewModel(SavedStateHandle(mapOf(Routes.ARG_PRESET to id.value)), change = OFF)
        runBlocking(main) { off.setVoiceLanguage(SpokenLanguage.ENGLISH) }
        assertThat(off.ui.value.draftVoiceLanguage).isNull()
    }

    @Test
    fun `choosing the voice it already has changes nothing to save`() {
        val vm = viewModel(SavedStateHandle(mapOf(Routes.ARG_PRESET to made().value)))
        runBlocking(main) { vm.setVoice(VoiceChoice.NONE) }
        val preset = vm.ui.value.preset!!
        assertThat(PresetEditViewModel.changedPreset(preset, vm.ui.value, "Shaadi", "")).isNull()
    }

    @Test
    fun `where the voice pack cannot run the default voice is off and cannot be changed`() {
        val vm = viewModel(SavedStateHandle(mapOf(Routes.ARG_PRESET to made().value)), VoiceTools.NONE)
        assertThat(vm.ui.value.voiceAvailable).isFalse()
        runBlocking(main) { vm.setVoice(VoiceChoice.BRITISH_MALE) }
        assertThat(vm.ui.value.draftVoice).isNull()
        assertThat(vm.ui.value.voice).isEqualTo(VoiceChoice.NONE)
    }

    @Test
    fun `the phone's own voices are offered as a default too, also where the pack cannot run, and kept`() {
        // cm-voice-phone-tts.
        val hindi = PhoneVoice(PhoneLocale.HINDI, "com.google.android.tts", "hi-in-x-hia-local")
        var listed = 0
        val phone =
            object : VoiceSource {
                override val kind = VoiceChoice.Source.PHONE

                override fun voices(): List<VoiceChoice>? {
                    listed++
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
        val id = made()
        val state = SavedStateHandle(mapOf(Routes.ARG_PRESET to id.value))
        val vm = viewModel(state, VoiceTools.NONE, VoiceSources(listOf(phone)))
        await(vm) { it.phoneVoices.isNotEmpty() }
        assertThat(
            vm.ui.value.voiceMenu
                .all(),
        ).containsExactly(VoiceChoice.NONE, hindi).inOrder()
        runBlocking(main) { vm.setVoice(VoiceChoice.BRITISH_MALE) }
        assertThat(vm.ui.value.draftVoice).isNull()
        runBlocking(main) { vm.setVoice(hindi) }
        assertThat(vm.ui.value.voice).isEqualTo(hindi)
        // Kept with the screen by its id.
        val again = viewModel(state, VoiceTools.NONE, VoiceSources(listOf(phone)))
        assertThat(again.ui.value.voice).isEqualTo(hindi)
        runBlocking(main) { again.save("Shaadi", "") }
        await(again) { it.draftVoice == null && !it.busy }
        assertThat(runBlocking { store.definition(id) }!!.preset.voice).isEqualTo(hindi)
        // Change voice off: the phone's engines are not started.
        val before = listed
        val off = viewModel(SavedStateHandle(mapOf(Routes.ARG_PRESET to made().value)), VOICES, VoiceSources(listOf(phone)), OFF)
        Thread.sleep(200)
        assertThat(listed).isEqualTo(before)
        assertThat(off.ui.value.phoneVoices).isEmpty()
    }

    private companion object {
        /** Settings' Change voice, off. */
        val OFF: VoiceChangeSetting =
            object : VoiceChangeSetting {
                override val on = kotlinx.coroutines.flow.flowOf(false)

                override fun peek() = false

                override suspend fun set(on: Boolean) = Unit
            }

        /** Voices that can run (the pack's files need not be there: the choice never asks for them). */
        val VOICES: VoiceTools =
            object : VoiceTools by VoiceTools.NONE {
                override val supported = true
            }
    }
}
