package com.itsluminous.clearmovie.data.voice

import android.util.Log
import com.itsluminous.clearmovie.data.files.AppFiles
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PiperVoice
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.voice.HeardWord
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.domain.voice.Phonemizer
import com.itsluminous.clearmovie.domain.voice.Phrases
import com.itsluminous.clearmovie.domain.voice.PiperPhonemes
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import com.itsluminous.clearmovie.domain.voice.roomToDownload
import java.io.File
import java.io.InputStream

/** A voice made for a voice item: its file, its phrases with their times, and its length. */
data class SpokenVoice(
    val media: MediaRef.Copied,
    val phrases: List<VoicePhrase>,
    val lengthMs: Long,
    /** Words not in the dictionary, read by rule (names): the user may want to check them. */
    val byRule: List<String>,
    /** The phrases (by index) that still ran into the next one at the fastest speed, so their end was cut. */
    val cut: List<Int> = emptyList(),
)

/** Why a voice could not be made; [retryAfterMs] is how long the server asked to wait first, if it said. */
class VoiceFailure(
    val reason: Reason,
    val retryAfterMs: Long? = null,
) : Exception(reason.name) {
    enum class Reason {
        NO_PACK,
        NO_ENGINE,
        NO_WORDS,
        TOO_LONG,
        FAILED,

        /** The phone voice chosen is not on this phone, or no longer works offline (cm-voice-phone-tts). */
        NO_VOICE,

        /** Gemini voices (cm-voice-gemini): no key is saved in Settings. */
        GEMINI_NO_KEY,

        /** Google did not accept the key (or what is saved cannot be a key). */
        GEMINI_BAD_KEY,

        /** Google is busy, or the key's per-minute limit was reached: worth trying again in a minute. */
        GEMINI_BUSY,

        /** The key's daily limit (or its paid credit) is used up. */
        GEMINI_QUOTA,

        /** Google would not say these words (its safety or content rules). */
        GEMINI_REFUSED,

        /** Gemini voices were turned off in Settings (the user's agreement withdrawn) while the voice was made. */
        GEMINI_OFF,

        /** Google could not be reached: no connection, or one that dropped. */
        OFFLINE,

        /** Google took too long to answer. */
        TIMED_OUT,
    }
}

/**
 * Speech to words and words to a voice (cm-voice-choice), for the editor.
 * Everything runs on the phone; nothing is sent anywhere. The internet is
 * used only to download the voice pack itself ([PackDownloader]); Gemini's
 * voices, the one source made online, are [GeminiVoiceSource]'s. Call off
 * the main thread.
 */
interface VoiceTools : VoiceSource {
    /** The voice pack's voices (cm-voice-phone-tts: it is one [VoiceSource] of several). */
    override val kind: VoiceChoice.Source get() = VoiceChoice.Source.PACK

    /** The pack's voices, where the phone can run it (offered whether or not the pack is added yet). */
    override fun voices(): List<VoiceChoice> = if (supported && engineWorks != false) VoiceChoice.PACK else emptyList()

    /** The pack this version of the app takes, or null when it has none. */
    val manifest: VoicePackManifest?

    /** Whether the phone can run the voice pack at all (its processor type has an engine). */
    val supported: Boolean

    /** Whether the pack's engine loaded on this phone: null until it was tried (after the pack was added). */
    val engineWorks: Boolean? get() = null

    /** Loads the pack's engine now; false when this phone cannot run it. */
    fun checkEngine(): Boolean = engineWorks != false

    /** The pack files still to add to voice words (in [voice], when it needs Hindi HD), and to recognize speech in [speech]. */
    fun missing(
        speech: SpokenLanguage?,
        voice: VoiceChoice? = null,
    ): List<VoicePackFile>

    /** The best Hindi recognizer this phone's memory runs (cm-hindi-voices). */
    val hindiModel: HindiModel get() = HindiModel.SMALL

    /** Hindi HD's files this phone runs and does not have yet, with the base files it needs (empty: none, or it cannot run it). */
    fun hindiHdMissing(): List<VoicePackFile> = emptyList()

    /**
     * [missing], with Hindi speech recognized by [hindi] (cm-hindi-hd-choice: the one the user
     * picked, never more than the phone runs) when no Hindi recognizer is here yet. Tools without
     * Hindi HD have nothing to choose between, so they give [missing].
     */
    fun missingFor(
        speech: SpokenLanguage?,
        voice: VoiceChoice?,
        hindi: HindiModel,
    ): List<VoicePackFile> = missing(speech, voice)

    /** The Hindi recognizers on the phone and the room each takes (cm-hindi-hd-choice). */
    fun hindiOnPhone(): HindiOnPhone = HindiOnPhone()

    /** Removes one Hindi recognizer: standard Hindi for [HindiModel.SMALL], otherwise Hindi HD's (its two extra voices stay). */
    fun removeHindi(model: HindiModel) = Unit

    /** Standard Hindi's files, with the base files, still to add on a phone that runs Hindi HD (empty: here, or no choice). */
    fun standardHindiMissing(): List<VoicePackFile> = emptyList()

    /** Removes what was downloaded of [files] only, leaving the other files' downloads to carry on from. */
    fun clearDownloadsOf(files: List<VoicePackFile>) = Unit

    /** Piper's Hindi voices (cm-voice-piper), with the engine they need, still to add (empty: here, or none). */
    fun piperMissing(): List<VoicePackFile> = emptyList()

    /** The room Piper's Hindi voices take on the phone; 0 when they are not here. */
    fun piperBytes(): Long = 0

    /** Removes Piper's Hindi voices; the rest of the pack stays. */
    fun removePiper() = Unit

    /**
     * How many more bytes the phone must free before [files] can be downloaded and added (0: none):
     * what they need unpacked, less what is already downloaded of them (pieces still downloading
     * included, as the download itself counts them) and the free room.
     */
    fun roomNeeded(files: List<VoicePackFile>): Long {
        val partial =
            files.sumOf { f ->
                val onDisk =
                    if (f.pieces.isEmpty()) {
                        listOfNotNull(downloadFile(f))
                    } else {
                        f.pieces.flatMap { listOfNotNull(pieceFile(it.file), piecePart(it.file)) }
                    }
                onDisk.sumOf { if (it.isFile) it.length() else 0L }
            }
        return (roomToDownload(files, VoicePackStore.SPARE_BYTES) - partial - freeBytes()).coerceAtLeast(0)
    }

    /** Every pack file this phone takes that is not added yet: what a download may add. */
    fun notAdded(): List<VoicePackFile> = (missing(SpokenLanguage.ENGLISH) + missing(SpokenLanguage.HINDI)).distinct()

    fun addPackFiles(
        sources: List<() -> InputStream?>,
        progress: (Float) -> Unit,
    ): PackAddResult

    /** Where a download of pack file [f] goes until it is added (cm-voice-pack-download); null without a pack. */
    fun downloadFile(f: VoicePackFile): File? = null

    /** Where piece [name] of a split zip is kept, once checked, until its zip is added; null without a pack. */
    fun pieceFile(name: String): File? = null

    /** Where piece [name] is downloaded to until it is checked; null without a pack. */
    fun piecePart(name: String): File? = null

    /** Whether [file] is piece [index] of [f] as the app's manifest lists it; a match moves to [pieceFile], one that is not is deleted. */
    fun checkPiece(
        f: VoicePackFile,
        index: Int,
        file: File,
    ): Boolean = false

    /**
     * Takes in [files], a finished download of [f] (the zip, or its pieces in order), if each SHA-256
     * matches the app's own manifest. Nothing is added once [stopped] (Cancel, or Settings' Remove meanwhile).
     */
    fun addDownloaded(
        f: VoicePackFile,
        files: List<File>,
        stopped: () -> Boolean = { false },
    ): PackAddResult = PackAddResult(emptyList(), 1)

    /** Removes stopped downloads. */
    fun clearDownloads() = Unit

    /** Free bytes where the pack goes. */
    fun freeBytes(): Long = Long.MAX_VALUE

    fun packBytes(): Long

    fun removePack()

    /**
     * The words of recording [media] in project [projectId], in [language], as phrases. [progress]
     * gets the share of the recording heard, from 0 once the engine is ready to 1, and NaN between
     * the steps of getting ready (no figure yet); it may throw to stop the job there.
     */
    fun recognize(
        projectId: ProjectId,
        media: MediaRef.Copied,
        language: SpokenLanguage,
        progress: (Float) -> Unit = {},
    ): List<VoicePhrase>

    /** One of the pack's voices, or Piper's (cm-voice-piper: an add-on of the pack), speaking [phrases] ([VoiceSource.speak]). */
    override fun speak(
        projectId: ProjectId,
        phrases: List<VoicePhrase>,
        voice: VoiceChoice,
        language: SpokenLanguage,
        lengthMs: Long?,
        progress: (Float) -> Unit,
    ): SpokenVoice

    companion object {
        /** No voice pack (tests, and a build without one). */
        val NONE =
            object : VoiceTools {
                override val manifest: VoicePackManifest? = null
                override val supported = false

                override fun missing(
                    speech: SpokenLanguage?,
                    voice: VoiceChoice?,
                ) = emptyList<VoicePackFile>()

                override fun addPackFiles(
                    sources: List<() -> InputStream?>,
                    progress: (Float) -> Unit,
                ) = PackAddResult(emptyList(), sources.size)

                override fun packBytes() = 0L

                override fun removePack() = Unit

                override fun recognize(
                    projectId: ProjectId,
                    media: MediaRef.Copied,
                    language: SpokenLanguage,
                    progress: (Float) -> Unit,
                ): List<VoicePhrase> = throw VoiceFailure(VoiceFailure.Reason.NO_ENGINE)

                override fun speak(
                    projectId: ProjectId,
                    phrases: List<VoicePhrase>,
                    voice: VoiceChoice,
                    language: SpokenLanguage,
                    lengthMs: Long?,
                    progress: (Float) -> Unit,
                ): SpokenVoice = throw VoiceFailure(VoiceFailure.Reason.NO_ENGINE)
            }
    }
}

/** [VoiceTools] with the voice pack on the phone. */
class PackVoiceTools(
    private val store: VoicePackStore,
    private val files: AppFiles,
    private val recordings: VoiceRecordings,
) : VoiceTools {
    private val engine = VoiceEngine(store)

    override val manifest: VoicePackManifest get() = store.manifest
    override val supported: Boolean get() = store.supported
    override val engineWorks: Boolean? get() = engine.works

    /** The pack's English dictionary, read once per process (about 190 000 words). */
    @Volatile
    private var lexiconCache: Map<String, String>? = null

    private fun lexicon(): Map<String, String> = lexiconCache ?: VoiceEngine.lexicon(store.ttsDir).also { lexiconCache = it }

    override fun missing(
        speech: SpokenLanguage?,
        voice: VoiceChoice?,
    ) = store.missing(speech, voice)

    override val hindiModel: HindiModel get() = store.hindiModel

    override fun hindiHdMissing() = store.hindiHdMissing()

    override fun missingFor(
        speech: SpokenLanguage?,
        voice: VoiceChoice?,
        hindi: HindiModel,
    ) = store.missing(speech, voice, hindi)

    override fun hindiOnPhone() = store.hindiOnPhone()

    // Under the same lock as recognizing and adding: words are never found with a model being removed,
    // and a download that stopped never adds a file back into it.
    override fun removeHindi(model: HindiModel) = synchronized(this) { store.removeHindi(model) }

    override fun standardHindiMissing() = store.standardHindiMissing()

    override fun clearDownloadsOf(files: List<VoicePackFile>) = synchronized(this) { store.clearDownloadsOf(files) }

    override fun piperMissing() = synchronized(this) { store.piperMissing() }

    override fun piperBytes() = synchronized(this) { store.piperBytes() }

    // Under the same lock as speaking: a Piper voice is never spoken from files being removed.
    override fun removePiper() = synchronized(this) { store.removePiper() }

    override fun notAdded() = if (store.supported) store.manifest.files.filter { store.fits(it) && !store.isAdded(it) } else emptyList()

    override fun addPackFiles(
        sources: List<() -> InputStream?>,
        progress: (Float) -> Unit,
    ) = synchronized(this) {
        lexiconCache = null
        store.add(sources, progress)
    }

    override fun downloadFile(f: VoicePackFile): File = store.downloadFile(f)

    override fun pieceFile(name: String): File = store.pieceFile(name)

    override fun piecePart(name: String): File = store.piecePart(name)

    override fun checkPiece(
        f: VoicePackFile,
        index: Int,
        file: File,
    ) = store.checkPiece(f, index, file)

    // Under the same lock as removePack, and checked for the stop inside it: a Remove that waited for the
    // download to stop never has a file added back after it.
    override fun addDownloaded(
        f: VoicePackFile,
        files: List<File>,
        stopped: () -> Boolean,
    ) = synchronized(this) {
        if (stopped()) return@synchronized PackAddResult(emptyList(), 0)
        lexiconCache = null
        store.addDownloaded(f, files)
    }

    override fun clearDownloads() = store.clearDownloads()

    override fun freeBytes() = store.freeBytes()

    override fun packBytes() = store.bytesOnDisk()

    override fun removePack() =
        synchronized(this) {
            store.remove()
            lexiconCache = null
        }

    override fun checkEngine(): Boolean = synchronized(this) { store.engineAdded() && engine.load() }

    override fun recognize(
        projectId: ProjectId,
        media: MediaRef.Copied,
        language: SpokenLanguage,
        progress: (Float) -> Unit,
    ): List<VoicePhrase> =
        synchronized(this) {
            val t = Steps()
            // Finding words needs the engine and the language's recognizer, never the voices file.
            if (store.missing(language, voices = false).isNotEmpty()) throw VoiceFailure(VoiceFailure.Reason.NO_PACK)
            if (!engine.load()) throw VoiceFailure(VoiceFailure.Reason.NO_ENGINE)
            val engineMs = t.lap()
            progress(Float.NaN)
            val pcm =
                AudioPcm.decode(files.copiedFile(projectId, media), ASR_RATE, MAX_MS) ?: throw VoiceFailure(VoiceFailure.Reason.TOO_LONG)
            val decodeMs = t.lap()
            progress(Float.NaN)
            var modelMs = 0L
            val words: List<HeardWord> =
                engine.recognize(pcm, ASR_RATE, language, progress) { modelMs = it }.filterNot { it.text in UNKNOWN_WORDS }
            val heardMs = t.lap() - modelMs
            // Only the times and the length, never the words or how many (cm-voice-progress).
            Log.i(
                TAG,
                "Words found in ${t.totalMs} ms: engine $engineMs, decode $decodeMs, recognizer $modelMs, " +
                    "hearing $heardMs; ${pcm.size * 1000L / ASR_RATE} ms of sound",
            )
            Phrases.fromWords(words)
        }

    override fun speak(
        projectId: ProjectId,
        phrases: List<VoicePhrase>,
        voice: VoiceChoice,
        language: SpokenLanguage,
        lengthMs: Long?,
        progress: (Float) -> Unit,
    ): SpokenVoice =
        synchronized(this) {
            if (voice is PiperVoice) return@synchronized speakPiper(projectId, phrases, voice, language, lengthMs, progress)
            require(voice.source == VoiceChoice.Source.PACK && voice.speaks(language)) { "That voice can't say these words" }
            val said = phrases.filter { it.text.isNotBlank() }
            if (said.isEmpty()) throw VoiceFailure(VoiceFailure.Reason.NO_WORDS)
            val t = Steps()
            if (store.missing(null, voice).isNotEmpty()) throw VoiceFailure(VoiceFailure.Reason.NO_PACK)
            // Hindi HD's voices are only in its voices file; the pack's own has nothing at their places.
            if (voice.needsHd && !store.hdVoicesReady()) throw VoiceFailure(VoiceFailure.Reason.NO_PACK)
            if (!engine.load()) throw VoiceFailure(VoiceFailure.Reason.NO_ENGINE)
            if ((lengthMs ?: 0) > MAX_MS) throw VoiceFailure(VoiceFailure.Reason.TOO_LONG)
            val engineMs = t.lap()
            progress(Float.NaN)
            // English words in Hindi (Hinglish) text use the dictionary too.
            val lexicon = lexicon()
            val phonemizer = Phonemizer({ lexicon[it] }, VoiceEngine.tokens(store.ttsDir))
            val byRule = mutableListOf<String>()
            val dictionaryMs = t.lap()
            progress(Float.NaN)
            var voicesMs = 0L
            // The voices are released before the file is made (Kokoro alone grows to about 800 MB).
            val spoken =
                engine.speaker().use { speaker ->
                    voicesMs = t.lap()
                    progress(0f)
                    val ph =
                        said.map {
                            val r = if (language == SpokenLanguage.HINDI) phonemizer.hindi(it.text) else phonemizer.english(it.text)
                            byRule += r.byRule
                            r.phonemes
                        }
                    val phrases =
                        object : PhraseVoice {
                            override val rate: Int = speaker.rate

                            override fun say(
                                index: Int,
                                speed: Float,
                            ) = speaker.speakLong(ph[index], voice.speaker, speed)
                        }
                    SpokenVoices.say(said, lengthMs, phrases, progress)
                }
            val phrasesMs = t.lap()
            val result = SpokenVoices.write(projectId, said, lengthMs, spoken, recordings, byRule, progress)
            Log.i(
                TAG,
                "Voice made in ${t.totalMs} ms: engine $engineMs, dictionary $dictionaryMs, voices $voicesMs, " +
                    "phrases $phrasesMs, file ${t.lap()}; ${result.lengthMs} ms long",
            )
            result
        }

    /**
     * [phrases] in one of Piper's Hindi voices (cm-voice-piper), under the pack's lock: the app's own
     * Hindi phonemes (English words in them through the pack's dictionary when its voices file is
     * here, else read by rule), each phrase fitted and written as the pack's voices are.
     */
    private fun speakPiper(
        projectId: ProjectId,
        phrases: List<VoicePhrase>,
        voice: PiperVoice,
        language: SpokenLanguage,
        lengthMs: Long?,
        progress: (Float) -> Unit,
    ): SpokenVoice {
        require(voice.speaks(language)) { "That voice can't say these words" }
        val said = phrases.filter { it.text.isNotBlank() }
        if (said.isEmpty()) throw VoiceFailure(VoiceFailure.Reason.NO_WORDS)
        val t = Steps()
        if (store.missing(null, voice).isNotEmpty()) throw VoiceFailure(VoiceFailure.Reason.NO_PACK)
        if (!engine.load()) throw VoiceFailure(VoiceFailure.Reason.NO_ENGINE)
        if ((lengthMs ?: 0) > MAX_MS) throw VoiceFailure(VoiceFailure.Reason.TOO_LONG)
        val engineMs = t.lap()
        progress(Float.NaN)
        val lexicon = if (store.voicesAdded()) lexicon() else emptyMap()
        // Piper's own symbols (cm-voice-piper): espeak IPA, with its affricates and dental mark.
        val phonemizer = Phonemizer({ lexicon[it] }, VoiceEngine.tokens(store.piperDir), PiperPhonemes::forEngine)
        val byRule = mutableListOf<String>()
        val ph =
            said.map {
                val r = phonemizer.hindi(it.text)
                byRule += r.byRule
                r.phonemes
            }
        val dictionaryMs = t.lap()
        progress(Float.NaN)
        var modelMs = 0L
        val spoken =
            engine.piper(voice.model).use { speaker ->
                modelMs = t.lap()
                progress(0f)
                val phraseVoice =
                    object : PhraseVoice {
                        override val rate: Int = speaker.rate

                        override fun say(
                            index: Int,
                            speed: Float,
                        ) = speaker.speak(ph[index], speed)
                    }
                SpokenVoices.say(said, lengthMs, phraseVoice, progress)
            }
        val phrasesMs = t.lap()
        val result = SpokenVoices.write(projectId, said, lengthMs, spoken, recordings, byRule, progress)
        // Only the times and the length, never the words (cm-voice-progress).
        Log.i(
            TAG,
            "Piper voice made in ${t.totalMs} ms: engine $engineMs, phonemes $dictionaryMs, model $modelMs, " +
                "phrases $phrasesMs, file ${t.lap()}; ${result.lengthMs} ms long",
        )
        return result
    }

    /** How long each step of a job took, for the log. */
    private class Steps {
        private val start = System.nanoTime()
        private var last = start

        /** Milliseconds since the last lap (or the start). */
        fun lap(): Long {
            val now = System.nanoTime()
            return ((now - last) / 1_000_000).also { last = now }
        }

        val totalMs: Long get() = (System.nanoTime() - start) / 1_000_000
    }

    companion object {
        private const val TAG = "VoiceTools"
        const val ASR_RATE = 16_000

        /** The longest voice item the engine takes (memory grows with length). */
        const val MAX_MS = 10L * 60 * 1000

        /** What Vosk writes for a sound it could not make a word of. */
        private val UNKNOWN_WORDS = setOf("[unk]", "<unk>")
    }
}
