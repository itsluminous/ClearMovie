package com.itsluminous.clearmovie.ui.preset

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsluminous.clearmovie.data.preset.PresetParts
import com.itsluminous.clearmovie.data.preset.PresetStore
import com.itsluminous.clearmovie.data.settings.VoiceChangeSetting
import com.itsluminous.clearmovie.data.voice.VoiceSources
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.EndingKind
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.PresetParser
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.firstLanguage
import com.itsluminous.clearmovie.ui.editor.VoiceMenu
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** The ending a new preset has, as the create screen offers it. */
enum class EndingChoice(
    val kind: EndingKind?,
) {
    VOICE(EndingKind.AUDIO),
    VIDEO(EndingKind.VIDEO),
    NONE(null),
}

data class PresetCreateUi(
    val name: String = "",
    val intro: Boolean = true,
    val frame: Boolean = true,
    val ending: EndingChoice = EndingChoice.VOICE,
    val shape: CanvasShape = CanvasShape.LANDSCAPE,
    /** Keep copies of its files (cm-frame-area); off uses them where they are. */
    val copyFiles: Boolean = false,
    /** How new photos and videos fill the frame (cm-fit-type). */
    val fit: Fit = Fit.FILL_CROP,
    /** The default voice for new voice recordings (cm-voice-pick-sheet), null while not picked. */
    val draftVoice: VoiceChoice? = null,
    /** Its language, null while not picked. */
    val draftVoiceLanguage: SpokenLanguage? = null,
    /** False where the voice pack cannot run on this phone: its voices are not offered. */
    val voiceAvailable: Boolean = false,
    /** The phone's own offline voices (cm-voice-phone-tts), once listed. */
    val phoneVoices: List<VoiceChoice> = emptyList(),
    /** Settings' Change voice (cm-voice-toggle): off, the Default language and voice card is hidden. */
    val voiceChange: Boolean = false,
    val busy: Boolean = false,
    val failed: Boolean = false,
) {
    val canCreate: Boolean get() = !busy && PresetEditViewModel.isUsableName(name)

    /** The voices the Default language and voice card offers, as in the preset editor. */
    val voiceMenu: VoiceMenu get() = VoiceMenu(pack = if (voiceAvailable) VoiceChoice.PACK else emptyList(), others = phoneVoices)

    /** The default voice shown: No change until one is picked. */
    val voice: VoiceChoice get() = draftVoice ?: VoiceChoice.NONE

    /** The default language shown: English until one is picked. */
    val voiceLanguage: SpokenLanguage get() = draftVoiceLanguage ?: voice.firstLanguage()
}

/**
 * Making a new preset (cm-preset-manager): its name and which parts it has.
 * It starts with the caption style of the preset the app ships; Create
 * stores it and the editor opens on it, where its files and caption style
 * are chosen. The choices survive rotation and the system closing the app.
 */
@HiltViewModel
class PresetCreateViewModel
    @Inject
    constructor(
        private val savedState: SavedStateHandle,
        private val presetStore: PresetStore,
        voiceTools: VoiceTools,
        voiceChange: VoiceChangeSetting = VoiceChangeSetting.ON,
        /** The voice sources besides the pack (cm-voice-phone-tts). */
        private val voiceSources: VoiceSources = VoiceSources.NONE,
    ) : ViewModel() {
        private val uiState =
            MutableStateFlow(
                PresetCreateUi(
                    name = savedState[KEY_NAME] ?: "",
                    intro = savedState[KEY_INTRO] ?: true,
                    frame = savedState[KEY_FRAME] ?: true,
                    ending =
                        savedState.get<String>(KEY_ENDING)?.let { n -> EndingChoice.entries.firstOrNull { it.name == n } }
                            ?: EndingChoice.VOICE,
                    shape =
                        savedState.get<String>(KEY_SHAPE)?.let { n -> CanvasShape.entries.firstOrNull { it.name == n } }
                            ?: CanvasShape.LANDSCAPE,
                    copyFiles = savedState[KEY_COPY] ?: false,
                    fit = savedState.get<String>(KEY_FIT)?.let { n -> Fit.entries.firstOrNull { it.name == n } } ?: Fit.FILL_CROP,
                    draftVoice = VoiceChoice.fromId(savedState.get<String>(KEY_VOICE)),
                    draftVoiceLanguage = SpokenLanguage.fromId(savedState.get<String>(KEY_VOICE_LANGUAGE)),
                    // As in the preset editor: off where the processor has no engine, or it did not load.
                    voiceAvailable = voiceTools.supported && voiceTools.engineWorks != false,
                    // Read at launch; hidden while it is not known yet.
                    voiceChange = voiceChange.peek() == true,
                ),
            )
        val ui: StateFlow<PresetCreateUi> = uiState.asStateFlow()

        /** Whether the other sources' voices are listed, or being listed. */
        private var listing = false

        init {
            viewModelScope.launch {
                voiceChange.on.collect { on ->
                    uiState.update { it.copy(voiceChange = on) }
                    // The phone's engines are started only while Change voice is on, once.
                    if (on) listVoices()
                }
            }
        }

        /** Lists the other sources' voices (the phone's own), once, off the main thread. */
        private fun listVoices() {
            if (listing || voiceSources.list.isEmpty()) return
            listing = true
            viewModelScope.launch {
                val lists = withContext(Dispatchers.IO) { voiceSources.list.map { s -> runCatching { s.voices() }.getOrNull() } }
                uiState.update { it.copy(phoneVoices = lists.flatMap { l -> l.orEmpty() }) }
                // A source that could not list its voices now is asked again the next time Change voice is read.
                if (lists.any { it == null }) listing = false
            }
        }

        /** The voice new voice recordings start in (cm-voice-pick-sheet), with the language it was picked in. */
        fun setVoice(voice: VoiceChoice) {
            val ui = uiState.value
            if (!ui.voiceChange || !ui.voiceMenu.has(voice)) return
            // The same voice again, in the language shown, changes nothing.
            if (voice == ui.voice && ui.draftVoiceLanguage == null) return
            // The language it was picked in goes with it, so a voice that says both keeps the one shown; a voice
            // that does not say it (the list offers none) brings its own.
            val language = if (voice.speaks(ui.voiceLanguage)) ui.voiceLanguage else voice.firstLanguage()
            savedState[KEY_VOICE] = voice.id
            savedState[KEY_VOICE_LANGUAGE] = language.id
            uiState.update { it.copy(draftVoice = voice, draftVoiceLanguage = language) }
        }

        /** The language they start in; a voice that does not say it gives way to one that does. */
        fun setVoiceLanguage(language: SpokenLanguage) {
            val ui = uiState.value
            if (!ui.voiceChange) return
            val v = ui.voiceMenu.fallback(ui.voice, language)
            savedState[KEY_VOICE] = v.id
            savedState[KEY_VOICE_LANGUAGE] = language.id
            uiState.update { it.copy(draftVoice = v, draftVoiceLanguage = language) }
        }

        private val created = Channel<PresetId>(Channel.BUFFERED)

        /** The new preset's id, once it is stored. */
        val events: Flow<PresetId> = created.receiveAsFlow()

        fun setName(name: String) {
            val usable = name.filterNot { it == '\n' || it == '\r' }.take(PresetParser.MAX_DISPLAY_NAME)
            savedState[KEY_NAME] = usable
            uiState.update { it.copy(name = usable, failed = false) }
        }

        fun setIntro(on: Boolean) {
            savedState[KEY_INTRO] = on
            uiState.update { it.copy(intro = on) }
        }

        fun setFrame(on: Boolean) {
            savedState[KEY_FRAME] = on
            uiState.update { it.copy(frame = on) }
        }

        fun setEnding(choice: EndingChoice) {
            savedState[KEY_ENDING] = choice.name
            uiState.update { it.copy(ending = choice) }
        }

        fun setShape(shape: CanvasShape) {
            savedState[KEY_SHAPE] = shape.name
            uiState.update { it.copy(shape = shape) }
        }

        fun setCopyFiles(on: Boolean) {
            savedState[KEY_COPY] = on
            uiState.update { it.copy(copyFiles = on) }
        }

        fun setFit(fit: Fit) {
            savedState[KEY_FIT] = fit.name
            uiState.update { it.copy(fit = fit) }
        }

        fun create() {
            val ui = uiState.value
            if (!ui.canCreate) return
            uiState.update { it.copy(busy = true, failed = false) }
            viewModelScope.launch {
                val id =
                    presetStore.create(
                        ui.name,
                        PresetParts(
                            intro = ui.intro,
                            frame = ui.frame,
                            ending = ui.ending.kind,
                            shape = ui.shape,
                            copyFiles = ui.copyFiles,
                            fit = ui.fit,
                            voice = ui.draftVoice,
                            voiceLanguage = ui.draftVoiceLanguage,
                        ),
                    )
                if (id != null) created.send(id)
                uiState.update { it.copy(busy = false, failed = id == null) }
            }
        }

        private companion object {
            const val KEY_NAME = "name"
            const val KEY_INTRO = "intro"
            const val KEY_FRAME = "frame"
            const val KEY_ENDING = "ending"
            const val KEY_SHAPE = "shape"
            const val KEY_COPY = "copyFiles"
            const val KEY_FIT = "fit"
            const val KEY_VOICE = "voice"
            const val KEY_VOICE_LANGUAGE = "voiceLanguage"
        }
    }
