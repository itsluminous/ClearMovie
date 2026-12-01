package com.itsluminous.clearmovie.ui.editor

import com.itsluminous.clearmovie.data.voice.GeminiSpeech
import com.itsluminous.clearmovie.data.voice.PackAddResult
import com.itsluminous.clearmovie.data.voice.PackDownloadError
import com.itsluminous.clearmovie.data.voice.PackDownloadState
import com.itsluminous.clearmovie.data.voice.PackDownloads
import com.itsluminous.clearmovie.data.voice.VoiceFailure
import com.itsluminous.clearmovie.data.voice.VoiceSource
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.data.voice.VoiceWaits
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoiceOver
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.VoicePick
import com.itsluminous.clearmovie.domain.model.WordsSource
import com.itsluminous.clearmovie.domain.model.addRecording
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.domain.model.recordingClip
import com.itsluminous.clearmovie.domain.model.setTypedVoice
import com.itsluminous.clearmovie.domain.model.setVoiceOver
import com.itsluminous.clearmovie.domain.model.useOwnVoice
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.domain.voice.Phrases
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * What the voice engine is doing (cm-voice-choice), shown while it runs
 * (cm-voice-progress). A [done] of null is a step that reports no progress
 * (loading the engine, reading the recording); then it goes from 0 to 1.
 */
sealed interface VoiceWork {
    /** The item the work is for (null: typed words for a new item, or the voice pack). */
    val clipId: ClipId? get() = null

    /** Finding the words of recording [clipId]. */
    data class Recognizing(
        override val clipId: ClipId,
        val done: Float? = null,
    ) : VoiceWork

    /**
     * Speaking the words of [clipId] (null: typed words for a new item); [waitS] while it sits out
     * Google's limit first (cm-gemini-rate-limit), the seconds left, and [waitAsked] when Google said how long.
     */
    data class Voicing(
        override val clipId: ClipId?,
        val done: Float? = null,
        val waitS: Int? = null,
        val waitAsked: Boolean = false,
    ) : VoiceWork

    /** Taking in voice pack files, [done] from 0 to 1. */
    data class AddingPack(
        val done: Float,
    ) : VoiceWork

    /** Stop was asked for: [of] ends at the engine's next step, and its result is not put in. */
    data class Stopping(
        val of: VoiceWork,
    ) : VoiceWork {
        override val clipId: ClipId? get() = of.clipId
    }
}

/** How a voice job ended, told once for TalkBack (cm-voice-progress); an end said by a note has none. */
enum class VoiceOutcome { WORDS_FOUND, VOICE_MADE, STOPPED, FAILED }

/**
 * A voice job that failed where trying again may work (cm-voice-progress):
 * finding the words of [clipId] ([finding]), or making its voice ([clipId]
 * null: typed words). Shown until Try again, its close, or the next job.
 */
data class VoiceTrouble(
    val clipId: ClipId?,
    val finding: Boolean,
    /**
     * Why it failed, when the message can say more than "try again" (cm-voice-gemini: no key, a key
     * Google refused, a rate or daily limit, no connection, too slow, words Google will not say).
     */
    val why: VoiceFailure.Reason? = null,
    /** When a used-up daily limit resets ([why] [VoiceFailure.Reason.GEMINI_QUOTA], cm-gemini-rate-limit), in ms since 1970. */
    val resetsAtMs: Long? = null,
)

/** Something the editor says once about voices. */
enum class VoiceNote {
    NO_WORDS,
    FAILED,
    NOT_ON_THIS_PHONE,
    CHANGED_MEANWHILE,
    PACK_ADDED,
    PACK_STILL_MISSING,
    PACK_WRONG_FILE,
    PACK_NO_SPACE,
    BUSY,
    SOME_CUT,
    TOO_LONG,

    /** The phone voice chosen is not on this phone, or no longer works offline (cm-voice-phone-tts). */
    VOICE_GONE,

    /** A phone voice was chosen for a recording, but the pack that finds its words cannot run on this phone. */
    WORDS_NOT_ON_THIS_PHONE,

    /** The voice pack's engine cannot run here, but other voices (the phone's own) still can. */
    PACK_NOT_ON_THIS_PHONE,

    /** Gemini voices were turned off in Settings while a Gemini voice was being made (cm-voice-gemini). */
    GEMINI_OFF,
}

/** What a voice sheet found when it opened (cm-voice-pick-sheet): the voice and language by id, kept with the screen. */
data class VoiceSnapshot(
    val voice: String,
    val language: String,
    val preselected: Boolean,
    val picked: Boolean,
)

/**
 * The voice pack dialog: the files to download, whether the browser steps to
 * add them show instead of the app's own download, and what they are for:
 * voicing words only ([speech] null), or also finding the words of speech in
 * [speech]. [room] is how many more bytes the phone must free first (0: it
 * has room).
 */
data class PackAsk(
    val files: List<VoicePackFile>,
    val steps: Boolean = false,
    val speech: SpokenLanguage? = null,
    val room: Long = 0,
    /**
     * The Hindi speech recognition the files bring, when the dialog lets the user choose it
     * (cm-hindi-hd-choice: a phone that runs Hindi HD, getting Hindi words for the first time);
     * null when there is nothing to choose.
     */
    val hindi: HindiModel? = null,
    /** What there is to choose between, Hindi HD first; empty when [hindi] is null. */
    val hindiOptions: List<HindiOption> = emptyList(),
    /**
     * The option the dialog recommends, and picks until the user does: Hindi HD, unless the phone
     * has not got the room for it and has the room for standard Hindi. Null when [hindi] is.
     */
    val hindiRecommended: HindiModel? = null,
    /** The voice the files are for (cm-voice-phone-tts: another source's voice needs no voices file); null: the sheet's. */
    val voice: VoiceChoice? = null,
)

/**
 * One Hindi speech recognition the pack dialog offers (cm-hindi-hd-choice): the bytes it adds to
 * the files every option downloads.
 */
data class HindiOption(
    val model: HindiModel,
    val bytes: Long,
)

/**
 * The voice choice of the editor (cm-voice-choice): the voice and language
 * picked in a voice row's sheet, the voice pack dialog, and the jobs that
 * find a recording's words and speak them in another voice. Each job runs off
 * the main thread and puts its result in as one undo step, only if what the
 * result depends on (the item's file, its length and its words) is still as
 * it was; otherwise its file is left for the sweep. Lives in the editor's
 * view model, so a rotation keeps it.
 */
class VoiceChoiceController(
    private val scope: CoroutineScope,
    private val tools: VoiceTools,
    private val projectId: ProjectId,
    private val project: () -> Project?,
    private val edit: (Project.() -> Project) -> Boolean,
    private val onNote: (VoiceNote) -> Unit,
    private val onCheckWords: (ClipId) -> Unit,
    private val onInserted: (ClipId) -> Unit,
    /** The app's own download of the voice pack (cm-voice-pack-download). */
    private val downloads: PackDownloads = PackDownloads.NONE,
    /** Where the engine runs (tests use their own). */
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Settings' Change voice as first known: null until the editor has read it ([setChangeVoice]). */
    changeVoice: Boolean? = true,
    /** The voice sources besides the pack (cm-voice-phone-tts: the phone's own voices), in menu order. */
    private val others: List<VoiceSource> = emptyList(),
    /** The time now, in ms since 1970: when a used-up Gemini day resets is told from it (tests set it). */
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * The user picked a language or voice (cm-voice-pick-sheet): what the choice is now, for the editor to keep with
     * the project. Not called for a choice the editor starts with (saved, the project's, or the preset's).
     */
    private val onPicked: (VoicePick) -> Unit = {},
) {
    private val changeVoiceState = MutableStateFlow(changeVoice)

    /**
     * Settings' Change voice (cm-voice-toggle); null until read. Off, the sheet offers no voice and
     * no typed words, every recording is kept as recorded, and the voice pack is never asked for;
     * voice items already made in another voice still play as made.
     */
    val changeVoice: StateFlow<Boolean?> = changeVoiceState.asStateFlow()

    /** Change voice is off: only the user's own voice (a choice saved with the screen is dropped). */
    private val voicesOff: Boolean get() = changeVoiceState.value == false

    /**
     * Change voice is known to be on. Anything that needs the pack waits for it, so while the setting is
     * still being read nothing runs or is offered that the sheet, which shows no voice yet, does not show.
     */
    private val voicesOn: Boolean get() = changeVoiceState.value == true

    /** A stop that turning Change voice off asked for: not told as the user's own Stop. */
    private var quietStop = false

    private val choiceState = MutableStateFlow(VoiceChoice.NONE)
    val choice: StateFlow<VoiceChoice> = choiceState.asStateFlow()

    private val languageState = MutableStateFlow(SpokenLanguage.ENGLISH)
    val language: StateFlow<SpokenLanguage> = languageState.asStateFlow()

    private val workState = MutableStateFlow<VoiceWork?>(null)
    val work: StateFlow<VoiceWork?> = workState.asStateFlow()

    private val troubleState = MutableStateFlow<VoiceTrouble?>(null)

    /** The last job's failure, while it may be tried again (cm-voice-progress). */
    val trouble: StateFlow<VoiceTrouble?> = troubleState.asStateFlow()

    /** Runs the failed job again. */
    private var again: (() -> Unit)? = null

    /** The job finding words or making a voice, while it runs. */
    @Volatile
    private var job: Job? = null

    private val outcomeFlow = Channel<VoiceOutcome>(Channel.BUFFERED)

    /** Each job's end, given out once: kept for the next screen while none listens (a rotation). */
    val outcomes: Flow<VoiceOutcome> = outcomeFlow.receiveAsFlow()

    /** What the screen last told TalkBack was running; here, so a rotation does not say it again. */
    internal var announced: String? = null

    private val askState = MutableStateFlow<PackAsk?>(null)
    val packAsk: StateFlow<PackAsk?> = askState.asStateFlow()

    private val availableState = MutableStateFlow(tools.supported && tools.engineWorks != false)

    /**
     * False where the voice pack cannot run (its processor has no engine, or the engine did not load): its voices
     * are not offered, and no words can be found. Other sources' voices may still be ([menu]).
     */
    val availability: StateFlow<Boolean> = availableState.asStateFlow()
    val available: Boolean get() = availableState.value

    private val menuState = MutableStateFlow(VoiceMenu(pack = if (available) tools.voices() else emptyList()))

    /** The voices to offer (cm-voice-phone-tts): the pack's where it runs, then the other sources' once listed. */
    val menu: StateFlow<VoiceMenu> = menuState.asStateFlow()

    /** A change came while the voices were being listed: they are listed again once that ends. */
    private var relistAfter = false

    /** The sources whose voices changed since the last listing began (cm-voice-gemini). */
    private val changedKinds = mutableSetOf<VoiceChoice.Source>()

    /** The user picked a voice (No change too) in this editor: a preset's voice coming back does not override it. */
    private var picked = false

    /** Whether the other sources' voices were listed (they are, once Change voice is known to be on). */
    private var listed = others.isEmpty()
    private var listing = false

    private val waitingState = MutableStateFlow<Pair<VoiceChoice, Boolean>?>(null)

    /** Another source's voice to choose once the voices are listed (saved with the screen, or the preset's), and whether it is the preset's. */
    private var waiting: Pair<VoiceChoice, Boolean>?
        get() = waitingState.value
        set(v) {
            waitingState.value = v
        }

    /** The voice the sheet starts at once the voices are listed: what to keep with the screen meanwhile. */
    val restoring: StateFlow<VoiceChoice?> = waitingState.map { it?.first }.stateIn(scope, SharingStarted.Eagerly, null)

    private fun refreshMenu() {
        menuState.value = menuState.value.copy(pack = if (available) tools.voices() else emptyList())
    }

    /**
     * Lists the other sources' voices, once, off the main thread (the phone's engines are started
     * for it), and then chooses a voice that waited for them if it is there. A source that could
     * not list its voices now leaves the listing open: the next sheet or panel asks again, and
     * meanwhile its voices are left to the source to check as it speaks.
     */
    private fun listOthers() {
        if (listed || listing || !voicesOn) return
        listing = true
        // What this listing answers: a change that comes while it runs is the next listing's.
        val changed = changedKinds.toSet()
        changedKinds.clear()
        scope.launch {
            val lists = withContext(io) { others.map { s -> runCatching { s.voices() }.getOrNull() } }
            menuState.value = menuState.value.copy(others = lists.flatMap { it.orEmpty() })
            listing = false
            // A voice of a source that said its voices changed (Gemini voices turned off, or the key removed), and is
            // no longer offered, is not kept as the choice. Other sources' choices stay to be checked as they speak.
            val chosen = choiceState.value
            val listedNow = others.zip(lists).filter { (_, l) -> l != null }.map { it.first.kind }
            if (chosen.source in changed && chosen.source in listedNow && chosen !in menuState.value.others) {
                choiceState.value = VoiceChoice.NONE
                preselected = false
            }
            // Offered again over the editor: the preset's default starts the choice, as a new visit would.
            val kept = presetVoice
            if (kept != null && !picked && kept.source in changed && choiceState.value == VoiceChoice.NONE &&
                kept in menuState.value.others
            ) {
                SpokenLanguage.entries.firstOrNull { it == languageState.value && kept.speaks(it) }
                    ?: SpokenLanguage.entries.firstOrNull(kept::speaks)?.also { languageState.value = it }
                choiceState.value = kept
                preselected = true
            }
            if (relistAfter) {
                relistAfter = false
                listed = others.isEmpty()
                listOthers()
                return@launch
            }
            if (lists.any { it == null }) return@launch
            listed = true
            val (voice, preset) = waiting ?: return@launch
            waiting = null
            // Only while the user has not picked a voice or language meanwhile.
            if (voicesOn && choiceState.value == VoiceChoice.NONE) applyVoice(voice, preset)
        }
    }

    /**
     * Starts the choice at [voice] (a saved or preset voice, not one picked now), if it is offered: a pack
     * voice where the pack runs, in the sheet's language; another source's voice once listed, with its
     * own language. [preset]: it is the preset's default ([preselect]).
     */
    private fun applyVoice(
        voice: VoiceChoice,
        preset: Boolean,
    ) {
        when (voice.source) {
            VoiceChoice.Source.NONE -> {
                return
            }

            VoiceChoice.Source.PACK -> {
                if (!available) return
                choiceState.value = voice.forLanguage(languageState.value)
            }

            else -> {
                if (!listed) {
                    waiting = voice to preset
                    return
                }
                if (voice !in menuState.value.others) return
                // The language it was picked in (cm-voice-pick-sheet), else the first it speaks.
                if (!voice.speaks(languageState.value)) {
                    SpokenLanguage.entries.firstOrNull(voice::speaks)?.let { languageState.value = it }
                }
                choiceState.value = voice
            }
        }
        if (preset) preselected = true
    }

    /**
     * Whether [voice] may be spoken here: the pack's voices always (their files are asked for), another
     * source's only once listed and among its voices (a stored id from an older engine, or another
     * phone, is not), or before the listing ends (the source checks the voice itself as it speaks).
     */
    private fun offered(voice: VoiceChoice): Boolean = voice.usesPack || !listed || voice in menuState.value.others

    /** The source that speaks [voice], or null when none here does. */
    private fun sourceOf(voice: VoiceChoice): VoiceSource? =
        if (voice.source ==
            tools.kind
        ) {
            tools
        } else {
            others.firstOrNull { it.kind == voice.source }
        }

    /** The voice a recording's words were found for, until a voice is made from them (kept only while the editor is open). */
    private val pending = mutableMapOf<ClipId, VoiceChoice>()

    /** The voice to offer for item [clipId] whose words wait for a voice: the one they were found for. */
    fun pendingVoice(clipId: ClipId): VoiceChoice? = pending[clipId]

    /** True while the choice is the preset's default voice ([preselect]), not one the user picked. */
    private var preselected = false

    private val downloadState = MutableStateFlow<PackDownloadState>(PackDownloadState.Idle)

    /**
     * The voice pack download as the dialog shows it (cm-voice-pack-download): one running or waiting
     * now, or the end of one this editor started or saw running. An older download's end is not shown.
     */
    val download: StateFlow<PackDownloadState> = downloadState.asStateFlow()

    /** The download this editor follows, and the dialog it answers. */
    private var watched: String? = null
    private var downloadFor: PackAsk? = null

    init {
        scope.launch { downloads.state.collect(::onDownload) }
        // A source whose voices change while the editor is open (cm-voice-gemini: turned on or off, or its key
        // saved or removed, in Settings over the editor) is listed again.
        others.forEach { source -> scope.launch { source.changes.collect { relist(source.kind) } } }
        listOthers()
    }

    /**
     * Lists the other sources' voices again (cm-voice-gemini). A voice chosen that is no longer offered
     * goes back to No change; a job already running ends on its own (Gemini's checks before each phrase).
     */
    private fun relist(kind: VoiceChoice.Source) {
        changedKinds += kind
        if (listing) {
            relistAfter = true
            return
        }
        listed = others.isEmpty()
        listOthers()
    }

    /** The editor closed: a "not enough room" file kept for Try again goes, since no one can try again now. */
    fun close() {
        leaveFailure()
    }

    /**
     * Leaving a "not enough room" error: the verified file kept for Try again is removed, so a phone short of
     * room does not keep it. A part kept after a dropped connection stays, so Download carries on from it.
     */
    private fun leaveFailure() {
        val failed = downloadState.value as? PackDownloadState.Failed ?: return
        watched = null
        downloadState.value = PackDownloadState.Idle
        if (failed.error == PackDownloadError.NO_SPACE) downloads.cancel()
    }

    private fun onDownload(state: PackDownloadState) {
        when (state) {
            is PackDownloadState.Waiting, is PackDownloadState.Running -> {
                watched = (state as? PackDownloadState.Waiting)?.id ?: (state as PackDownloadState.Running).id
                downloadState.value = state
            }

            is PackDownloadState.Failed -> {
                downloadState.value = if (state.id == watched) state else PackDownloadState.Idle
            }

            is PackDownloadState.Done -> {
                val mine = state.id == watched
                watched = null
                downloadState.value = PackDownloadState.Idle
                if (mine && voicesOn) {
                    // The dialog showing now (it may ask for more, such as the other language's words), else the one it answered.
                    val want = askState.value ?: downloadFor
                    downloadFor = null
                    scope.launch { settle(want, null) }
                }
            }

            PackDownloadState.Idle -> {
                watched = null
                downloadState.value = PackDownloadState.Idle
            }
        }
    }

    /**
     * Download: the app downloads the dialog's files itself, in the background, and adds each one once
     * it matches the app's own manifest. The dialog then shows its progress.
     */
    fun downloadPack() {
        val current = askState.value ?: return
        if (!available || current.files.isEmpty()) return
        // Room is checked again on each tap: the user may have freed some since the dialog opened. With a
        // Hindi choice, the files are those of the Hindi shown picked, whatever the room now recommends.
        val base = if (current.hindi != null) ask(current.speech, shown = current.hindi, voice = current.voice) else current
        val ask = base.copy(steps = false, room = roomFor(base.files))
        if (ask.room > 0) {
            leaveFailure()
            watched = null
            downloadState.value = PackDownloadState.Idle
            askState.value = ask
            return
        }
        downloadFor = ask
        askState.value = downloadFor
        // Shown at once; the worker's own state follows.
        downloadState.value = PackDownloadState.Waiting(PENDING)
        watched = PENDING
        // The other Hindi's own files, downloaded in part before, are not needed now (cm-hindi-hd-choice).
        val dropped =
            current.hindiOptions.filter { it.model != ask.hindi }.flatMap { o ->
                askFiles(
                    current.speech,
                    o.model,
                    current.voice ?: choiceState.value,
                )
            } -
                ask.files.toSet()
        if (dropped.isNotEmpty()) scope.launch(io) { tools.clearDownloadsOf(dropped) }
        downloads.start(ask.files)
    }

    /** Cancel: the download stops, what it downloaded is removed, and the dialog closes. */
    fun cancelDownload() {
        downloads.cancel()
        watched = null
        downloadFor = null
        downloadState.value = PackDownloadState.Idle
        dismissPack()
    }

    /** Hide: the dialog closes and the download goes on; "Voice pack added" shows when it is done. */
    fun hidePack() {
        askState.value = null
    }

    /** The folder under `voice-packs/` that [f] is downloaded from (`v1`, `hindi-hd-v1`). */
    fun folderOf(f: VoicePackFile): String = tools.manifest?.folderOf(f) ?: "v1"

    /** The best Hindi recognizer this phone runs (cm-hindi-voices): the dialog says when it is the lighter one. */
    val hindiModel get() = tools.hindiModel

    private val hindiPickState = MutableStateFlow<HindiModel?>(null)

    /**
     * The Hindi speech recognition the user picked in the dialog (cm-hindi-hd-choice); null until they
     * pick one. Kept for the next dialogs of this editor, and saved with the screen.
     */
    val hindiPick: StateFlow<HindiModel?> = hindiPickState.asStateFlow()

    /**
     * Picks the Hindi speech recognition to download; the dialog's files and sizes follow at once.
     * Ignored while a download runs. After a download stopped, the dialog leaves its error for the
     * new pick. What was downloaded of the other pick's files stays, so picking it again carries on
     * from there; it goes once a download of this pick starts.
     */
    fun chooseHindi(model: HindiModel) {
        val current = askState.value ?: return
        if (current.hindi == null || current.hindi == model || current.hindiOptions.none { it.model == model }) return
        val d = downloadState.value
        if (d is PackDownloadState.Waiting || d is PackDownloadState.Running) return
        hindiPickState.value = model
        leaveFailure()
        askState.value = ask(current.speech, current.steps, voice = current.voice)
    }

    /** The browser fallback: the steps to download the files from GitHub's page and add them. */
    fun useBrowser() {
        leaveFailure()
        showSteps()
    }

    /**
     * The files the dialog offers: what is missing for [speech] (null: voicing only), together with the
     * words file of the language in use, so the first download is the only one most people need.
     */
    private fun askFiles(
        speech: SpokenLanguage?,
        hindi: HindiModel = HindiModel.chosen(tools.hindiModel, hindiPickState.value),
        voice: VoiceChoice = choiceState.value,
    ): List<VoicePackFile> {
        val manifest = tools.manifest ?: return emptyList()
        val wanted = (tools.missingFor(speech, voice, hindi) + tools.missingFor(speech ?: languageState.value, voice, hindi)).toSet()
        return manifest.files.filter { it in wanted }
    }

    /**
     * The dialog for [speech]: its files, with the Hindi speech recognition the user picked (by
     * default the recommended one) and the choice itself when the files differ by it, and the room
     * they need (cm-hindi-hd-choice).
     */
    private fun ask(
        speech: SpokenLanguage?,
        steps: Boolean = false,
        /** The Hindi the dialog shows picked, which wins over a recommendation worked out again. */
        shown: HindiModel? = null,
        /** The voice the files are for (null: the sheet's). */
        voice: VoiceChoice? = null,
    ): PackAsk {
        val choices = HindiModel.choices(tools.hindiModel)
        val options = choices.associateWith { askFiles(speech, it, voice ?: choiceState.value) }
        val common = options.values.reduce { a, b -> a.intersect(b.toSet()).toList() }.toSet()
        if (options.values.none { it.any { f -> f !in common } }) {
            val files = options.getValue(choices.first())
            return PackAsk(files, steps, speech, roomFor(files), voice = voice)
        }
        val rooms = options.mapValues { (_, f) -> roomFor(f) }
        // Hindi HD, unless only standard Hindi fits on the phone now.
        val recommended =
            if (rooms.getValue(choices.first()) > 0 &&
                rooms.getValue(HindiModel.SMALL) == 0L
            ) {
                HindiModel.SMALL
            } else {
                choices.first()
            }
        val chosen = (shown ?: hindiPickState.value)?.let { HindiModel.chosen(tools.hindiModel, it) } ?: recommended
        return PackAsk(
            options.getValue(chosen),
            steps,
            speech,
            rooms.getValue(chosen),
            hindi = chosen,
            hindiOptions =
                options.map { (m, f) ->
                    val extra = f.filter { it !in common }
                    HindiOption(m, extra.sumOf { it.bytes })
                },
            hindiRecommended = recommended,
            voice = voice,
        )
    }

    /** How many more bytes the phone must free before [files] can be downloaded and added (0: none). */
    private fun roomFor(files: List<VoicePackFile>): Long = tools.roomNeeded(files)

    /**
     * The choice for the next recording or typed words. Choosing a voice without the pack asks for it first.
     * [keep]: kept with the video at once; the voice sheet and Type the words keep theirs only on Continue
     * or Make voice ([keepShown]), and Cancel puts the choice back ([revert]).
     */
    fun choose(
        voice: VoiceChoice,
        keep: Boolean = true,
    ) {
        // Only a voice the menu offers: the pack's where it runs, another source's once listed.
        if (!voicesOn || !menuState.value.has(voice)) return
        preselected = false
        picked = true
        waiting = null
        val v = menuState.value.fallback(voice, languageState.value)
        choiceState.value = v
        if (keep) notePick()
        // The voices and engine; the speech file for the language is asked for when a recording's words are found.
        // A phone voice needs nothing from the pack for typed words.
        if (v != VoiceChoice.NONE) askForPack(null, v)
    }

    /** The language and voice the project keeps (cm-voice-pick-sheet): its own pick, while it has one. */
    private var projectPick: VoicePick? = null

    /** The user's pick, kept with the project. */
    private fun notePick() {
        val pick = VoicePick(choiceState.value, languageState.value)
        projectPick = pick
        onPicked(pick)
    }

    fun speakIn(
        language: SpokenLanguage,
        keep: Boolean = true,
    ) {
        // The user's own pick: a voice still waiting for the listing no longer overrides it.
        waiting = null
        preselected = false
        picked = true
        languageState.value = language
        choiceState.value = menuState.value.fallback(choiceState.value, language)
        // Kept with the project only while there is a voice to pick (cm-voice-pick-sheet).
        if (keep && voicesOn) notePick()
    }

    /**
     * Starts the choice at the preset's default voice (cm-preset-voice-default), when the editor opens
     * a video with no choice saved with the screen. Unlike [choose] it never asks for the voice pack:
     * a recording made without the pack is kept as it is, and the pack dialog shows once its words
     * are to be found ([afterRecording]). Closing that dialog without the pack sets the choice back to
     * No change, so later recordings are not asked about a voice the user never picked. Ignored where
     * the voice pack cannot run (only No change is offered there), and for No change.
     */
    fun preselect(
        voice: VoiceChoice?,
        /** The preset's language for it (cm-voice-pick-sheet); null: the voice's own, as before. */
        language: SpokenLanguage? = null,
    ) {
        keepPresetVoice(voice, language)
        language?.let { languageState.value = it }
        if (voice == null || voice == VoiceChoice.NONE) return
        if (voicesOff) return
        applyVoice(voice, preset = true)
    }

    /**
     * Starts the choice at the language and voice the project keeps (cm-voice-pick-sheet), when the editor opens a
     * video with no choice saved with the screen: the user's own pick, so it wins over the preset's default and is
     * not set back when the pack is declined. With Change voice off it is only kept, for the switch turned on over
     * the editor.
     */
    fun restorePick(pick: VoicePick) {
        keepProjectPick(pick)
        picked = true
        languageState.value = pick.language
        if (voicesOff) return
        applyVoice(pick.voice, preset = false)
    }

    /**
     * Keeps the project's own pick without choosing it (as [keepPresetVoice] does for the preset's): turning
     * Change voice on over the editor starts the sheet at it, also when a choice saved with the screen won over it.
     */
    fun keepProjectPick(pick: VoicePick?) {
        if (pick != null) projectPick = pick
    }

    /**
     * Continue in the voice sheet, or Make voice in Type the words (cm-voice-pick-sheet): what the sheet shows is
     * kept with the video and used, so a saved voice still waiting for the phone's voices to be listed no longer
     * takes over while it records, and a voice coming back to the menu does not replace it.
     */
    fun keepShown(
        /** The voice shown, when it is not the choice itself (Type the words falls back to one it offers). */
        shown: VoiceChoice? = null,
    ) {
        waiting = null
        picked = true
        if (shown != null && shown != VoiceChoice.NONE && menuState.value.has(shown)) choiceState.value = shown
        if (voicesOn) notePick()
    }

    /** The choice as a voice sheet found it, to put back on Cancel ([revert]). */
    fun snapshot(): VoiceSnapshot = VoiceSnapshot(choiceState.value.id, languageState.value.id, preselected, picked)

    /** Cancel in the voice sheet or Type the words: the choice goes back to what [snapshot] saw, and nothing is kept. */
    fun revert(snapshot: VoiceSnapshot) {
        val voice = VoiceChoice.fromId(snapshot.voice) ?: return
        val language = SpokenLanguage.fromId(snapshot.language) ?: return
        if (voicesOff || !menuState.value.has(voice)) return
        languageState.value = language
        choiceState.value = voice
        preselected = snapshot.preselected
        picked = snapshot.picked
    }

    /** The preset's default voice this editor was opened with ([preselect]), while it has not been dropped. */
    private var presetVoice: VoiceChoice? = null

    /** The preset's language for [presetVoice] (cm-voice-pick-sheet), or null. */
    private var presetLanguage: SpokenLanguage? = null

    /**
     * Keeps the preset's default voice without choosing it: turning Change voice on over the editor starts
     * the sheet at it (as a new visit would), also when a choice saved with the screen won over it.
     */
    fun keepPresetVoice(
        voice: VoiceChoice?,
        language: SpokenLanguage? = null,
    ) {
        if (voice != null && voice != VoiceChoice.NONE) presetVoice = voice
        if (language != null) presetLanguage = language
    }

    /** A voice sheet or panel opened: lists the other sources' voices if that has not worked yet. */
    fun refreshVoices() = listOthers()

    /** Restores the choice saved with the screen. */
    fun restore(
        voice: VoiceChoice?,
        language: SpokenLanguage?,
    ) {
        language?.let { languageState.value = it }
        if (voice != null && !voicesOff) applyVoice(voice, preset = false)
    }

    /**
     * Settings' Change voice, read (and again when it changes, as Settings opens over the editor).
     * Turned off: the choice goes back to No change, the pack dialog closes, words being found or a
     * voice being made stop, putting nothing in, and a failed job's Try again goes (it needs the pack).
     * Turned on again: the sheet starts at the preset's default voice, as a new visit to the editor
     * would, else at No change.
     */
    fun setChangeVoice(on: Boolean) {
        val was = changeVoiceState.value
        changeVoiceState.value = on
        if (on) {
            listOthers()
            // The project's own pick first (cm-voice-pick-sheet), else the preset's default.
            if (was == false && choiceState.value == VoiceChoice.NONE) {
                projectPick?.let(::restorePick) ?: preselect(presetVoice, presetLanguage)
            }
            return
        }
        waiting = null
        askState.value = null
        // A download this editor started goes on (Storage keeps it removable), but is no longer its to report.
        downloadFor = null
        watched = null
        leaveFailure()
        preselected = false
        choiceState.value = VoiceChoice.NONE
        checkNext.clear()
        checking = null
        dismissTrouble()
        if (workState.value is VoiceWork.Recognizing || workState.value is VoiceWork.Voicing) quietStop = true
        stop()
    }

    /**
     * Shows the pack dialog when files are missing to voice words in [voice] (and, with [speech], to find
     * them); true when nothing is. Another source's voice (cm-voice-phone-tts) needs nothing for typed
     * words, and only the engine and recognizer to find spoken ones.
     */
    fun askForPack(
        speech: SpokenLanguage?,
        voice: VoiceChoice = choiceState.value,
    ): Boolean {
        // Change voice off, or not read yet: nothing that needs the pack runs, and it is never offered.
        if (!voicesOn) return false
        if (!voice.usesPack && speech == null) return true
        val manifest = tools.manifest
        if (!available || manifest == null) {
            // Another source's voice says typed words here, but the words of a recording cannot be found.
            if (!voice.usesPack) {
                onNote(VoiceNote.WORDS_NOT_ON_THIS_PHONE)
            } else if (tools.supported && manifest != null) {
                onNote(VoiceNote.NOT_ON_THIS_PHONE)
            }
            return false
        }
        if (tools.missing(speech, voice).isEmpty()) return true
        askState.value = ask(speech, voice = voice)
        return false
    }

    /** Brings back the Hindi speech recognition picked in this editor, saved with the screen (cm-hindi-hd-choice). */
    fun restoreHindiPick(hindi: HindiModel?) {
        if (hindi != null) hindiPickState.value = hindi
    }

    /** Brings back the pack dialog saved with the screen (the app may be stopped while the user downloads); the Hindi pick first ([restoreHindiPick]). */
    fun restorePackAsk(
        steps: Boolean,
        speech: SpokenLanguage?,
        /** The voice the dialog was for (null: the sheet's). */
        voice: VoiceChoice? = null,
    ) {
        if (tools.manifest == null || !available || voicesOff) return
        scope.launch {
            val v = voice ?: choiceState.value
            val restored = withContext(io) { if (tools.missing(speech, v).isEmpty()) null else ask(speech, steps, voice = voice) }
            if (restored != null && restored.files.isNotEmpty() && voicesOn) askState.value = restored
        }
    }

    fun showSteps() {
        askState.value = askState.value?.copy(steps = true)
    }

    fun dismissPack() {
        askState.value = null
        leaveFailure()
        // The preset's voice, declined with its pack: the next recordings play as recorded, without asking again.
        if (preselected) {
            preselected = false
            presetVoice = null
            choiceState.value = VoiceChoice.NONE
        }
    }

    /** Takes in the files the user chose after downloading them, then checks the engine runs on this phone. */
    fun addPackFiles(sources: List<() -> InputStream?>) {
        if (sources.isEmpty()) return
        if (workState.value != null) return onNote(VoiceNote.BUSY)
        val want = askState.value
        workState.value = VoiceWork.AddingPack(0f)
        scope.launch {
            val result: PackAddResult =
                withContext(io) {
                    runCatching { tools.addPackFiles(sources) { workState.value = VoiceWork.AddingPack(it) } }
                        .getOrElse { PackAddResult(emptyList(), sources.size) }
                }
            settle(want, result)
        }
    }

    /**
     * After pack files went in, from the user's files ([result]) or the app's own download (null): checks
     * the engine runs on this phone, says what happened, and keeps the dialog for what is still missing.
     */
    private suspend fun settle(
        want: PackAsk?,
        result: PackAddResult?,
    ) {
        val voice = want?.voice ?: choiceState.value
        val missing = withContext(io) { tools.missing(want?.speech, voice) }
        // Told now, not after the first voice, when the engine cannot run here.
        val works = if (missing.isEmpty() || tools.missing(null).isEmpty()) withContext(io) { tools.checkEngine() } else true
        // Only the pack's own work: a download ending while words are found must not blank their status (cm-voice-progress).
        workState.update { if (it is VoiceWork.AddingPack) null else it }
        if (!works) return engineFailed()
        when {
            result?.outOfSpace == true -> {
                onNote(VoiceNote.PACK_NO_SPACE)
            }

            missing.isEmpty() -> {
                askState.value = null
                onNote(VoiceNote.PACK_ADDED)
            }

            result != null && result.added.isEmpty() && result.rejected > 0 -> {
                onNote(VoiceNote.PACK_WRONG_FILE)
            }

            else -> {
                onNote(VoiceNote.PACK_STILL_MISSING)
            }
        }
        if (missing.isNotEmpty() && want != null && voicesOn) {
            askState.value = withContext(io) { ask(want.speech, steps = result != null, voice = want.voice) }
        }
    }

    /**
     * A recording just went on the timeline: with a voice chosen, its words are found and shown to
     * check. True when they are being found now (its panel can open at once, to show that).
     */
    fun afterRecording(clipId: ClipId): Boolean = afterRecording(listOf(clipId))

    /**
     * The items of one recording just went on the timeline, in the order they were said (Pause voice
     * makes several, cm-record-pauses): with a voice chosen, the words of all of them are found in one
     * job ([recognizeAll]) and each waits for that voice. True when they are being found now (the
     * first item's panel can open at once, to show that).
     */
    fun afterRecording(clipIds: List<ClipId>): Boolean {
        val voice = choiceState.value
        val first = clipIds.firstOrNull() ?: return false
        if (voice == VoiceChoice.NONE || !voicesOn) return false
        checkNext.clear()
        checking = null
        clipIds.forEach { pending[it] = voice }
        if (clipIds.size == 1) recognize(first, languageState.value, voice) else recognizeAll(clipIds, languageState.value, voice)
        return (workState.value as? VoiceWork.Recognizing)?.clipId == first
    }

    /** The other items of the last recording (cm-record-pauses) whose words are checked next, in the order said. */
    private val checkNext = ArrayDeque<ClipId>()

    /** The item of that recording whose panel was opened to check its words; its voice made, the next one's opens. */
    private var checking: ClipId? = null

    /**
     * Finds the words of the items of one recording (cm-record-pauses) in one job, in the order they
     * were said. They go in together (one undo step) as words waiting for a voice, the first item's
     * panel opens to check them, and once its voice is made the next item's opens ([showNext]).
     */
    private fun recognizeAll(
        clipIds: List<ClipId>,
        language: SpokenLanguage,
        /** The voice the words are for: what the pack dialog asks for besides the recognizer. */
        voice: VoiceChoice,
    ) {
        val clips = clipIds.mapNotNull { id -> audio(id)?.takeIf { it.media is MediaRef.Copied } }
        val first = clips.firstOrNull()?.id ?: return
        if (workState.value != null) return onNote(VoiceNote.BUSY)
        if (!askForPack(language, voice)) return
        launchJob(
            VoiceWork.Recognizing(first),
            VoiceTrouble(first, finding = true),
            retry = { recognizeAll(clipIds, language, voice) },
            body = { show ->
                clips.mapIndexed { i, clip ->
                    tools.recognize(projectId, clip.media as MediaRef.Copied, language) { f ->
                        // One bar for them all; before the engine reports, the items done so far.
                        val done = if (f.isNaN()) (if (i == 0) null else i.toFloat() / clips.size) else (i + f) / clips.size
                        show(VoiceWork.Recognizing(first, done))
                    }
                }
            },
        ) { found ->
            // Only the items unchanged meanwhile take their words.
            val fresh =
                clips.zip(found).filter { (clip, _) ->
                    audio(clip.id).let { it != null && it.media == clip.media && it.voiceOver == clip.voiceOver }
                }
            if (fresh.isEmpty()) return@launchJob onNote(VoiceNote.CHANGED_MEANWHILE)
            if (fresh.all { it.second.isEmpty() }) onNote(VoiceNote.NO_WORDS)
            val ok =
                edit {
                    fresh.fold(this) { p, (clip, words) ->
                        p.setVoiceOver(clip.id, VoiceOver(VoiceChoice.NONE, language, WordsSource.SPOKEN, words))
                    }
                }
            if (ok) {
                if (fresh.any { it.second.isNotEmpty() }) outcomeFlow.trySend(VoiceOutcome.WORDS_FOUND)
                // The items with words are checked in turn, from the first; with none, the first opens to say so.
                val worded = fresh.filter { it.second.isNotEmpty() }.map { it.first.id }
                val first = worded.firstOrNull() ?: fresh.first().first.id
                checkNext.clear()
                checkNext.addAll(worded.drop(1))
                checking = first
                onCheckWords(first)
            } else {
                onNote(VoiceNote.FAILED)
            }
        }
    }

    /**
     * The voice of [done] was made: when it was the item of a recording being checked in turn, the
     * next item of it with words waiting for a voice opens to check (cm-record-pauses).
     */
    private fun showNext(done: ClipId) {
        checkNext.remove(done)
        if (done != checking) return
        checking = null
        while (checkNext.isNotEmpty()) {
            val next = checkNext.removeFirst()
            val clip = audio(next) ?: continue
            if (pending[next] == null || clip.voiceOver?.phrases.isNullOrEmpty()) continue
            checking = next
            onCheckWords(next)
            return
        }
    }

    /**
     * Stops the job finding words or making a voice (cm-voice-progress). The engine stops at its next
     * step (the next quarter second of sound, or the next phrase); until then the work shows as
     * [VoiceWork.Stopping]. Nothing it made is put in. The pack being added is not stopped.
     */
    fun stop() {
        val now = workState.value
        if (now !is VoiceWork.Recognizing && now !is VoiceWork.Voicing) return
        workState.value = VoiceWork.Stopping(now)
        job?.cancel()
    }

    /** Try again, after [trouble]. */
    fun tryAgain() {
        val run = again ?: return
        if (workState.value != null) return onNote(VoiceNote.BUSY)
        val item = troubleState.value?.clipId
        dismissTrouble()
        // Its item went away (an undo): there is nothing to try again for.
        if (item != null && audio(item) == null) return onNote(VoiceNote.CHANGED_MEANWHILE)
        run()
    }

    /** Forgets a failure whose item is no longer in the video (an undo or a delete). */
    fun forgetGone() {
        val item = troubleState.value?.clipId ?: return
        if (audio(item) == null) dismissTrouble()
    }

    /** Closes [trouble] without trying again. */
    fun dismissTrouble() {
        troubleState.value = null
        again = null
    }

    /**
     * Runs one job off the main thread as [start] (cm-voice-progress): [body] reports its progress
     * as the work to show, and can be stopped ([stop]) whenever it does. The work clears when the
     * job ends, however it ends; then, unless it was stopped, its result goes to [onDone], and a
     * failure to [failed] ([retry] runs it again).
     */
    private fun <T> launchJob(
        start: VoiceWork,
        trouble: VoiceTrouble,
        retry: () -> Unit,
        body: ((VoiceWork) -> Unit) -> T,
        onDone: (T) -> Unit,
    ) {
        dismissTrouble()
        workState.value = start
        var gone = false
        job =
            scope.launch {
                val result =
                    try {
                        withContext(worker) {
                            val context = coroutineContext
                            runCatching {
                                body { shown ->
                                    // The item went away meanwhile (an undo): nothing to put it in, so it ends here.
                                    val item = start.clipId
                                    if (item != null && audio(item) == null) {
                                        gone = true
                                        context.job.cancel()
                                    }
                                    // Stop takes effect here, between the engine's steps.
                                    context.ensureActive()
                                    workState.update { if (it is VoiceWork.Stopping) it else shown }
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        // Stopped by the user, or its item went away; the editor closing tells no one.
                        if (gone) {
                            onNote(VoiceNote.CHANGED_MEANWHILE)
                        } else if (workState.value is VoiceWork.Stopping && !quietStop) {
                            outcomeFlow.trySend(VoiceOutcome.STOPPED)
                        }
                        throw e
                    } finally {
                        // Stopped, failed or done: never left looking busy.
                        job = null
                        workState.value = null
                        quietStop = false
                    }
                result.onSuccess(onDone).onFailure { failed(it, trouble, retry) }
            }
    }

    /**
     * Finds the words of recording [clipId] in [language]. They go in (one undo
     * step) as words waiting for a voice: the item plays its recording until
     * Make voice, so it never plays an old voice that says other words. Its
     * panel then opens to check them.
     */
    fun recognize(
        clipId: ClipId,
        language: SpokenLanguage,
        /** The voice the words are for: what the pack dialog asks for besides the recognizer. */
        voice: VoiceChoice = choiceState.value,
    ) {
        val clip = audio(clipId) ?: return
        val media = clip.media as? MediaRef.Copied ?: return
        if (workState.value != null) return onNote(VoiceNote.BUSY)
        if (!askForPack(language, voice)) return
        clip.voiceOver
            ?.voice
            ?.takeIf { it != VoiceChoice.NONE }
            ?.let { pending[clipId] = it }
        launchJob(
            VoiceWork.Recognizing(clipId),
            VoiceTrouble(clipId, finding = true),
            retry = { recognize(clipId, language, voice) },
            body = { show ->
                tools.recognize(projectId, media, language) { show(VoiceWork.Recognizing(clipId, it.takeUnless(Float::isNaN))) }
            },
        ) { found ->
            val now = audio(clipId)
            if (now == null || now.media != media || now.voiceOver != clip.voiceOver) {
                return@launchJob onNote(VoiceNote.CHANGED_MEANWHILE)
            }
            if (found.isEmpty()) onNote(VoiceNote.NO_WORDS)
            val ok = edit { setVoiceOver(clipId, VoiceOver(VoiceChoice.NONE, language, WordsSource.SPOKEN, found)) }
            if (ok) {
                // No words: the note says so, once.
                if (found.isNotEmpty()) outcomeFlow.trySend(VoiceOutcome.WORDS_FOUND)
                onCheckWords(clipId)
            } else {
                onNote(VoiceNote.FAILED)
            }
        }
    }

    /** Speaks [phrases] of item [clipId] in [voice] (No change: the recording plays again). One undo step. */
    fun makeVoice(
        clipId: ClipId,
        phrases: List<VoicePhrase>,
        voice: VoiceChoice,
        language: SpokenLanguage,
    ) {
        val clip = audio(clipId) ?: return
        val words = phrases.map { it.copy(text = Phrases.clip(it.text)) }.filter { it.text.isNotEmpty() }
        val typed = clip.voiceOver?.source == WordsSource.TYPED
        if (voice == VoiceChoice.NONE) {
            if (!typed) {
                pending.remove(clipId)
                val kept =
                    edit {
                        val over = clip.voiceOver?.copy(phrases = words, language = language, voice = VoiceChoice.NONE, generated = null)
                        (if (over != null) setVoiceOver(clipId, over) else this).useOwnVoice(clipId)
                    }
                // Kept as recorded: the next item of its recording opens to check, as after a voice made.
                if (kept) showNext(clipId)
            }
            return
        }
        if (workState.value != null) return onNote(VoiceNote.BUSY)
        val source = sourceOf(voice)?.takeIf { offered(voice) } ?: return onNote(VoiceNote.VOICE_GONE)
        if (!askForPack(null, voice)) return
        if (words.isEmpty()) return onNote(VoiceNote.NO_WORDS)
        launchJob(
            VoiceWork.Voicing(clipId),
            VoiceTrouble(clipId, finding = false),
            retry = { makeVoice(clipId, phrases, voice, language) },
            body = { show ->
                source.speak(projectId, words, voice, language, if (typed) null else clip.sourceDurationMs, voicing(clipId, show))
            },
        ) { v ->
            // Only if what the voice was made from is still there; a move, a volume or a fade change does not matter.
            val now = audio(clipId)
            if (now == null || now.media != clip.media || now.sourceDurationMs != clip.sourceDurationMs ||
                now.voiceOver != clip.voiceOver
            ) {
                return@launchJob onNote(VoiceNote.CHANGED_MEANWHILE)
            }
            if (v.cut.isNotEmpty()) onNote(VoiceNote.SOME_CUT)
            val ok =
                if (typed) {
                    edit { setTypedVoice(clipId, v.media, v.lengthMs, VoiceOver(voice, language, WordsSource.TYPED, v.phrases)) }
                } else {
                    edit { setVoiceOver(clipId, VoiceOver(voice, language, WordsSource.SPOKEN, v.phrases, v.media)) }
                }
            if (ok) {
                pending.remove(clipId)
                outcomeFlow.trySend(VoiceOutcome.VOICE_MADE)
                showNext(clipId)
            } else {
                onNote(VoiceNote.FAILED)
            }
        }
    }

    /** Typed words spoken in [voice] as a new item on voice row [trackId] (or the first free one) at [atMs]. */
    fun makeTyped(
        trackId: TrackId?,
        atMs: Long,
        text: String,
        voice: VoiceChoice,
        language: SpokenLanguage,
    ): Boolean {
        if (voice == VoiceChoice.NONE || !voice.speaks(language)) return false
        val phrases = Phrases.fromTyped(text)
        if (phrases.isEmpty()) {
            onNote(VoiceNote.NO_WORDS)
            return false
        }
        if (workState.value != null) {
            onNote(VoiceNote.BUSY)
            return false
        }
        val source = sourceOf(voice)?.takeIf { offered(voice) }
        if (source == null) {
            onNote(VoiceNote.VOICE_GONE)
            return false
        }
        if (!askForPack(null, voice)) return false
        launchJob(
            VoiceWork.Voicing(null),
            VoiceTrouble(null, finding = false),
            retry = { makeTyped(trackId, atMs, text, voice, language) },
            body = { show ->
                source.speak(projectId, phrases, voice, language, null, voicing(null, show))
            },
        ) { v ->
            val end = project()?.mainLayout()?.lastOrNull()?.endMs ?: 0L
            val id = RandomIds.clipId()
            val clip =
                recordingClip(id, v.media, atMs, v.lengthMs, end)
                    ?.copy(voiceOver = VoiceOver(voice, language, WordsSource.TYPED, v.phrases))
                    ?: return@launchJob onNote(VoiceNote.FAILED)
            if (edit { addRecording(clip, trackId) }) {
                outcomeFlow.trySend(VoiceOutcome.VOICE_MADE)
                onInserted(id)
            } else {
                onNote(VoiceNote.FAILED)
            }
        }
        return true
    }

    /**
     * The progress of making [clipId]'s voice, as [show]n work: how far it is, and the seconds left
     * while a source waits out a limit (cm-gemini-rate-limit), keeping how far it was meanwhile.
     */
    private fun voicing(
        clipId: ClipId?,
        show: (VoiceWork) -> Unit,
    ): VoiceWaits =
        object : VoiceWaits {
            private var done: Float? = null

            override fun invoke(p: Float) {
                done = p.takeUnless(Float::isNaN)
                show(VoiceWork.Voicing(clipId, done))
            }

            override fun waiting(
                seconds: Int,
                asked: Boolean,
            ) = show(VoiceWork.Voicing(clipId, done, seconds.coerceAtLeast(1), asked))
        }

    /** The pack's engine cannot run on this phone: a pack voice chosen goes, and only the other sources' voices stay. */
    private fun engineFailed() {
        askState.value = null
        availableState.value = false
        refreshMenu()
        if (choiceState.value.usesPack) choiceState.value = VoiceChoice.NONE
        // Before the other sources are listed it is not known whether they have voices; then their own note is the true one.
        onNote(if (listed && menuState.value.others.isEmpty()) VoiceNote.NOT_ON_THIS_PHONE else VoiceNote.PACK_NOT_ON_THIS_PHONE)
    }

    /** A job failed: said once, or, where trying again may work, kept as [trouble] with Try again. */
    private fun failed(
        e: Throwable,
        trouble: VoiceTrouble,
        retry: () -> Unit,
    ) {
        // A stop never gets here (its cancelled job ends in launchJob): a CancellationException here came from the
        // engine itself, a failure like any other.
        when ((e as? VoiceFailure)?.reason) {
            VoiceFailure.Reason.NO_ENGINE -> {
                engineFailed()
            }

            VoiceFailure.Reason.NO_WORDS -> {
                onNote(VoiceNote.NO_WORDS)
            }

            VoiceFailure.Reason.TOO_LONG -> {
                onNote(VoiceNote.TOO_LONG)
            }

            VoiceFailure.Reason.NO_PACK -> {
                onNote(VoiceNote.PACK_STILL_MISSING)
            }

            VoiceFailure.Reason.NO_VOICE -> {
                onNote(VoiceNote.VOICE_GONE)
            }

            // Gemini voices were turned off in Settings meanwhile (cm-voice-gemini): nothing more is sent, and
            // there is nothing to try again until they are on.
            VoiceFailure.Reason.GEMINI_OFF -> {
                onNote(VoiceNote.GEMINI_OFF)
            }

            VoiceFailure.Reason.GEMINI_NO_KEY, VoiceFailure.Reason.GEMINI_BAD_KEY, VoiceFailure.Reason.GEMINI_BUSY,
            VoiceFailure.Reason.GEMINI_QUOTA, VoiceFailure.Reason.GEMINI_CREDIT, VoiceFailure.Reason.GEMINI_REFUSED,
            VoiceFailure.Reason.OFFLINE, VoiceFailure.Reason.TIMED_OUT,
            -> {
                again = retry
                val why = (e as VoiceFailure).reason
                val resets = if (why == VoiceFailure.Reason.GEMINI_QUOTA) GeminiSpeech.dailyResetMs(clock()) else null
                troubleState.value = trouble.copy(why = why, resetsAtMs = resets)
                outcomeFlow.trySend(VoiceOutcome.FAILED)
            }

            else -> {
                again = retry
                troubleState.value = trouble
                outcomeFlow.trySend(VoiceOutcome.FAILED)
            }
        }
    }

    private fun audio(id: ClipId): AudioClip? = project()?.clip(id) as? AudioClip

    private companion object {
        /** The download just asked for, before WorkManager names it. */
        const val PENDING = "pending"
    }
}
