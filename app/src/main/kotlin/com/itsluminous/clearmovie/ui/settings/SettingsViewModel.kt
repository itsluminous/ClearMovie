package com.itsluminous.clearmovie.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsluminous.clearmovie.data.files.StorageReport
import com.itsluminous.clearmovie.data.files.StorageUsage
import com.itsluminous.clearmovie.data.project.CrashLog
import com.itsluminous.clearmovie.data.settings.GeminiAccess
import com.itsluminous.clearmovie.data.settings.GeminiState
import com.itsluminous.clearmovie.data.settings.SettingsRepository
import com.itsluminous.clearmovie.data.settings.VoiceChangeSetting
import com.itsluminous.clearmovie.data.voice.GeminiSpeech
import com.itsluminous.clearmovie.data.voice.HindiOnPhone
import com.itsluminous.clearmovie.data.voice.PackDownloadState
import com.itsluminous.clearmovie.data.voice.PackDownloads
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.data.voice.fileNames
import com.itsluminous.clearmovie.domain.model.AppSettings
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Hindi speech recognition in Settings (cm-hindi-voices, cm-hindi-hd-choice): the Hindi
 * recognizer this phone's memory runs ([model]); Hindi HD's files still to download
 * ([files], with the base files it needs; empty: it is added) and standard Hindi's
 * ([standardFiles]; empty: added, or the phone has no choice); how many more bytes the
 * phone must free before each ([room], [standardRoom]; 0: it has room); the recognizers
 * already here; the voice pack download now, and the recognizer being removed, if any
 * ([HindiModel.SMALL] for standard Hindi, otherwise Hindi HD).
 */
data class HindiHdOffer(
    val model: HindiModel,
    val files: List<VoicePackFile>,
    val download: PackDownloadState = PackDownloadState.Idle,
    val onPhone: HindiOnPhone = HindiOnPhone(),
    val room: Long = 0,
    val standardFiles: List<VoicePackFile> = emptyList(),
    val standardRoom: Long = 0,
    val removing: HindiModel? = null,
    /** The names of Hindi HD's speech files and of standard Hindi's, to tell which row a download is for. */
    val hdNames: Set<String> = emptySet(),
    val standardNames: Set<String> = emptySet(),
) {
    val bytes: Long get() = files.sumOf { it.bytes }
    val unpackedBytes: Long get() = files.sumOf { it.unpackedBytes }
    val standardBytes: Long get() = standardFiles.sumOf { it.bytes }
    val standardUnpackedBytes: Long get() = standardFiles.sumOf { it.unpackedBytes }

    /** Whether the download includes the voice pack Hindi HD needs (the phone does not have it yet). */
    val withPack: Boolean get() = files.any { it.part !in VoicePackFile.HINDI_HD_PARTS }

    /** Whether a recognizer is being removed now. */
    val busyRemoving: Boolean get() = removing != null

    /** Whether a voice pack download is waiting or running now. */
    val running: Boolean get() = download is PackDownloadState.Waiting || download is PackDownloadState.Running

    /**
     * The row the download now (or the one that stopped) is for: [model] when it fetches Hindi HD's
     * speech files, [HindiModel.SMALL] for standard Hindi's, null for any other download, or none.
     */
    val downloadFor: HindiModel?
        get() {
            val names = download.fileNames
            return when {
                download == PackDownloadState.Waiting(SettingsViewModel.STARTING_HD) -> model
                download == PackDownloadState.Waiting(SettingsViewModel.STARTING_STANDARD) -> HindiModel.SMALL
                names.any { it in hdNames } -> model
                names.any { it in standardNames } -> HindiModel.SMALL
                else -> null
            }
        }
}

@HiltViewModel
class SettingsViewModel
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val storageUsage: StorageUsage,
        private val voiceTools: VoiceTools = VoiceTools.NONE,
        private val crashLog: CrashLog? = null,
        private val packDownloads: PackDownloads = PackDownloads.NONE,
        private val voiceChange: VoiceChangeSetting = VoiceChangeSetting.ON,
        private val geminiAccess: GeminiAccess = GeminiAccess.NONE,
    ) : ViewModel() {
        /** Gemini voices (cm-voice-gemini): on or off, and the saved key's last four characters; null until read. */
        val gemini: StateFlow<GeminiState?> get() = geminiAccess.state

        /** The user agreed to the notice: Gemini voices are on. */
        fun agreeGemini() {
            viewModelScope.launch { geminiAccess.agree() }
        }

        /** Gemini voices off: nothing is sent to Google again until the user agrees again. */
        fun turnOffGemini() {
            viewModelScope.launch { geminiAccess.turnOff() }
        }

        /** Saves [key] (sealed with an Android Keystore key); [done] is told how it went. */
        fun saveGeminiKey(
            key: String,
            done: (GeminiKeySave) -> Unit,
        ) {
            val trimmed = key.trim()
            if (!GeminiSpeech.validKey(trimmed)) return done(GeminiKeySave.NOT_A_KEY)
            viewModelScope.launch { done(if (geminiAccess.saveKey(trimmed)) GeminiKeySave.SAVED else GeminiKeySave.FAILED) }
        }

        /** Removes the saved Gemini key. */
        fun removeGeminiKey() {
            viewModelScope.launch { geminiAccess.removeKey() }
        }

        private val crashState = MutableStateFlow<CrashLog.Crash?>(null)

        /** The last crash, which About offers to share (cm-crash-after-media-pick); null when none is kept. */
        val crash: StateFlow<CrashLog.Crash?> = crashState.asStateFlow()

        private val packState = MutableStateFlow(0L)

        /** Bytes the voice pack takes on the phone (cm-voice-choice); 0 when it is not added. */
        val voicePackBytes: StateFlow<Long> = packState.asStateFlow()

        /** Removes the voice pack, stopping a download of it first. Voices already made stay in their videos. */
        fun removeVoicePack() {
            // Not while a Hindi Download checks its room or a Hindi recognizer is being removed: both work on the pack.
            if (requesting || removing != null) return
            viewModelScope.launch(Dispatchers.IO) {
                // A download still running, or still stopping, must not add its file back into the removed pack.
                packDownloads.cancelAndWait()
                voiceTools.removePack()
                packState.value = voiceTools.packBytes()
                hindiHdState.value = hindiHdOffer()
            }
        }

        private val hindiHdState = MutableStateFlow<HindiHdOffer?>(null)

        /** Hindi HD's row (cm-hindi-voices); null where the voice pack cannot run, or has no Hindi HD. */
        val hindiHd: StateFlow<HindiHdOffer?> = hindiHdState.asStateFlow()

        init {
            viewModelScope.launch {
                packDownloads.state.collect { state ->
                    // Idle right after Download is the worker not started yet: the row keeps showing it starting.
                    hindiHdState.update { o ->
                        if (o != null && starting(o.download) &&
                            state == PackDownloadState.Idle
                        ) {
                            o
                        } else {
                            o?.copy(download = state)
                        }
                    }
                    if (state is PackDownloadState.Done) refresh()
                }
            }
        }

        private fun starting(d: PackDownloadState) =
            d == PackDownloadState.Waiting(STARTING_HD) || d == PackDownloadState.Waiting(STARTING_STANDARD)

        private fun hindiHdOffer(): HindiHdOffer? {
            val manifest = voiceTools.manifest ?: return null
            if (!voiceTools.supported || manifest.files.none { it.part == VoicePackFile.SPEECH_HI_HD }) return null
            val now = packDownloads.state.value
            // A download just started from here stays shown as starting until the worker reports it.
            val before = hindiHdState.value?.download
            val download = if (before != null && starting(before) && now == PackDownloadState.Idle) before else now
            val files = voiceTools.hindiHdMissing()
            val standard = voiceTools.standardHindiMissing()

            fun names(parts: Set<String>) =
                manifest.files
                    .filter { it.part in parts }
                    .map { it.file }
                    .toSet()
            return HindiHdOffer(
                voiceTools.hindiModel,
                files,
                download,
                voiceTools.hindiOnPhone(),
                if (files.isEmpty()) 0L else voiceTools.roomNeeded(files),
                standard,
                if (standard.isEmpty()) 0L else voiceTools.roomNeeded(standard),
                removing = removing,
                hdNames = names(VoicePackFile.HINDI_HD_SPEECH_PARTS),
                standardNames = names(setOf(VoicePackFile.SPEECH_HI)),
            )
        }

        /**
         * Downloads, in the background (the voice pack download), what this phone still needs for Hindi HD
         * ([model] LIGHT or FULL) or for standard Hindi ([HindiModel.SMALL]), once Settings' question has been
         * answered (cm-hindi-hd-choice). Room is checked again first, off the main thread, as the user may have
         * freed some: without it, the row's question shows how much more to free, and nothing starts.
         */
        fun downloadHindi(model: HindiModel) {
            val offer = hindiHdState.value ?: return
            // One request at a time: a second tap while the room is checked must not start a second download.
            if (offer.running || offer.busyRemoving || removing != null || requesting) return
            val standard = model == HindiModel.SMALL
            val files = if (standard) offer.standardFiles else offer.files
            if (files.isEmpty()) return
            val id = if (standard) STARTING_STANDARD else STARTING_HD
            requesting = true
            viewModelScope.launch {
                val room =
                    try {
                        withContext(Dispatchers.IO) { runCatching { voiceTools.roomNeeded(files) }.getOrDefault(0L) }
                    } finally {
                        requesting = false
                    }
                if (room > 0) {
                    hindiHdState.update { if (standard) it?.copy(standardRoom = room) else it?.copy(room = room) }
                    return@launch
                }
                if (hindiHdState.value?.running == true || removing != null) return@launch
                // Shown at once; the worker's own state follows when it starts.
                hindiHdState.update { it?.copy(download = PackDownloadState.Waiting(id), room = 0, standardRoom = 0) }
                packDownloads.start(files)
                // A worker that never reports (another download already queued) must not leave the row starting.
                delay(STARTING_MS)
                hindiHdState.update { o ->
                    if (o?.download ==
                        PackDownloadState.Waiting(id)
                    ) {
                        o.copy(download = packDownloads.state.value)
                    } else {
                        o
                    }
                }
            }
        }

        /**
         * Removes one Hindi recognizer (cm-hindi-hd-choice): Hindi HD's ([model] LIGHT or FULL), which sends
         * Hindi speech recognition back to standard Hindi, or standard Hindi's ([HindiModel.SMALL]) once
         * Hindi HD is here. Never while a download runs or starts (it may be adding the same files), and one
         * removal at a time; the row says it is removing until it is done (it waits for words being found).
         */
        fun removeHindi(model: HindiModel) {
            val offer = hindiHdState.value ?: return
            val d = packDownloads.state.value
            if (offer.running || offer.busyRemoving || removing != null || requesting) return
            if (d is PackDownloadState.Waiting || d is PackDownloadState.Running) return
            removing = model
            hindiHdState.update { it?.copy(removing = model) }
            viewModelScope.launch {
                withContext(Dispatchers.IO) { runCatching { voiceTools.removeHindi(model) } }
                removing = null
                refresh()
            }
        }

        /** A Download whose room is being checked (main thread only). */
        private var requesting = false

        /** The removal under way: kept apart from the row, so measuring again meanwhile does not offer Remove twice. */
        @Volatile
        private var removing: HindiModel? = null

        /** Stops the voice pack download and removes what it had downloaded. */
        fun cancelDownload() {
            packDownloads.cancel()
            hindiHdState.update { it?.copy(download = PackDownloadState.Idle) }
        }

        private val storageState = MutableStateFlow<StorageReport?>(null)

        /** What the app keeps on the phone, for Settings -> Storage; null until measured. */
        val storage: StateFlow<StorageReport?> = storageState.asStateFlow()

        /** Measures the storage again (each time Settings shows). */
        fun refresh() {
            viewModelScope.launch {
                // The pack first: with Change voice off, Storage's voice pack and Hindi rows show only while it is here,
                // and so come in with the rest of Storage, not after it.
                packState.value = withContext(Dispatchers.IO) { runCatching { voiceTools.packBytes() }.getOrDefault(0L) }
                storageState.value = runCatching { storageUsage.report() }.getOrNull()
                val measured = withContext(Dispatchers.IO) { runCatching { hindiHdOffer() }.getOrNull() }
                // A Download tapped while this was measured stays shown as starting.
                hindiHdState.update { old ->
                    val keep = old != null && starting(old.download) && packDownloads.state.value == PackDownloadState.Idle
                    if (keep && measured != null) measured.copy(download = old!!.download) else measured
                }
                crashState.value = withContext(Dispatchers.IO) { crashLog?.last() }
            }
        }

        companion object {
            /** The downloads Settings started (Hindi HD's, standard Hindi's), before the worker reports them. */
            const val STARTING_HD = "settings_hindi_hd"
            const val STARTING_STANDARD = "settings_standard_hindi"
            private const val STARTING_MS = 20_000L
        }

        /** Null until the stored settings are read, so the screen never shows defaults first. */
        val settings: StateFlow<AppSettings?> =
            settingsRepository.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

        fun setThemeMode(mode: ThemeMode) {
            viewModelScope.launch { settingsRepository.setThemeMode(mode) }
        }

        fun setDynamicColor(enabled: Boolean) {
            viewModelScope.launch { settingsRepository.setDynamicColor(enabled) }
        }

        /** Settings' Change voice (cm-voice-toggle); null until read. */
        val voiceChangeOn: StateFlow<Boolean?> =
            voiceChange.on.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), voiceChange.peek())

        /** False where the voice pack cannot run on this phone: its Hindi rows offer no download (Change voice still works, cm-voice-phone-tts). */
        val voiceChangeSupported: Boolean get() = voiceTools.supported && voiceTools.engineWorks != false

        /**
         * Turning it off leaves the voice pack and its downloads alone: what is on the phone, or on its way,
         * stays in Storage, where Remove takes it (and stops a download first).
         */
        fun setVoiceChange(on: Boolean) {
            viewModelScope.launch { voiceChange.set(on) }
        }
    }
