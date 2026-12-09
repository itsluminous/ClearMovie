package com.itsluminous.clearmovie.ui.share

import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.itsluminous.clearmovie.data.media.CaptureOrder
import com.itsluminous.clearmovie.data.media.CaptureTimeReader
import com.itsluminous.clearmovie.data.media.IntakeItem
import com.itsluminous.clearmovie.data.media.MediaAccess
import com.itsluminous.clearmovie.data.media.MediaAccessState
import com.itsluminous.clearmovie.data.media.MediaFactsProbe
import com.itsluminous.clearmovie.data.media.PendingShare
import com.itsluminous.clearmovie.data.media.ShareLinks
import com.itsluminous.clearmovie.data.media.ShareProbe
import com.itsluminous.clearmovie.data.media.ShareTypes
import com.itsluminous.clearmovie.data.media.SharedLinks
import com.itsluminous.clearmovie.data.media.newMainItems
import com.itsluminous.clearmovie.data.media.newSoundItems
import com.itsluminous.clearmovie.data.project.CrashLog
import com.itsluminous.clearmovie.data.project.LaunchDecision
import com.itsluminous.clearmovie.data.project.OpenResult
import com.itsluminous.clearmovie.data.project.ProjectRepository
import com.itsluminous.clearmovie.data.project.ShareAdd
import com.itsluminous.clearmovie.data.project.ShareChoice
import com.itsluminous.clearmovie.data.project.ShareDrafts
import com.itsluminous.clearmovie.data.project.sharedSounds
import com.itsluminous.clearmovie.data.settings.SettingsRepository
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.appendSounds
import com.itsluminous.clearmovie.domain.model.soundsStartAfterEnd
import com.itsluminous.clearmovie.domain.model.withEffectDefaultsFor
import com.itsluminous.clearmovie.ui.media.IntakeState
import com.itsluminous.clearmovie.ui.media.MediaIntake
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Named

/** What could not be added from a share, said once in plain words. */
data class ShareNotes(
    /** Not photos, videos or sounds (a PDF, text). */
    val notMedia: Int = 0,
    /** Links that could not be opened: the grant is gone, the file was deleted, or it is not a link the app reads. */
    val unreadable: Int = 0,
    /** Left out past [ShareLinks.MAX_ITEMS]. */
    val overLimit: Int = 0,
) {
    val any: Boolean get() = notMedia + unreadable + overLimit > 0

    operator fun plus(other: ShareNotes) = ShareNotes(notMedia + other.notMedia, unreadable + other.unreadable, overLimit + other.overLimit)

    fun toArray() = intArrayOf(notMedia, unreadable, overLimit)

    companion object {
        fun of(array: IntArray?): ShareNotes? = array?.takeIf { it.size == 3 }?.let { ShareNotes(it[0], it[1], it[2]) }
    }
}

/** Where the share flow is (ARCHITECTURE R3, section 11.12). */
sealed interface ShareState {
    data object Idle : ShareState

    /**
     * A share arrived while a video is open: add the [count] items to it, or
     * start a new video. [toWaitingShare]: the video is an earlier share still
     * on its preset pick, not one open in the editor.
     */
    data class Asking(
        val count: Int,
        val target: ProjectId,
        val toWaitingShare: Boolean = false,
        /** The share has sounds as well, so it is said in words that fit them too (cm-share-into-movie). */
        val withSounds: Boolean = false,
    ) : ShareState

    /**
     * The share has [sounds] sounds (and [visuals] photos and videos):
     * which row should the sounds go on, Music or Voice? Asked once per
     * share, before where it goes (cm-share-into-movie).
     */
    data class AskingRow(
        val sounds: Int,
        val visuals: Int,
    ) : ShareState

    /** Waiting for the go-ahead: the one-time photo access explainer, for a new video. [target] null means a new video. */
    data class Waiting(
        val count: Int,
        val target: ProjectId?,
    ) : ShareState

    /** Checking, resolving and copying; the copy dialogs follow [ShareViewModel.intake]. */
    data class Preparing(
        val count: Int,
        val target: ProjectId?,
        /** Sorting the share before its first question (cm-share-into-movie): nothing is being added yet. */
        val sorting: Boolean = false,
    ) : ShareState

    /** More than [ShareViewModel.MANY_ITEMS] items: how long the video gets, with Continue and Cancel. */
    data class ManyItems(
        val count: Int,
        val minutes: Int,
    ) : ShareState

    /**
     * The new video's draft holds [items] photos and videos, and [music]
     * and [voice] sounds on those rows; the preset pick shows, with My
     * videos to add them to instead.
     */
    data class Ready(
        val draft: ProjectId,
        val items: Int,
        val notes: ShareNotes,
        val choosing: Boolean = false,
        val music: Int = 0,
        val voice: Int = 0,
    ) : ShareState {
        val sounds: Int get() = music + voice
    }

    /**
     * [added] photos and videos, and [music] and [voice] sounds, went onto a
     * video; [notes] say what could not. [afterEnd]: a sound starts at or
     * after the video's end, so it is not heard until the video is longer.
     */
    data class Added(
        val added: Int,
        val notes: ShareNotes,
        val music: Int = 0,
        val voice: Int = 0,
        val afterEnd: Boolean = false,
    ) : ShareState

    /** Nothing in the share could be used. */
    data class Nothing(
        val notes: ShareNotes,
    ) : ShareState

    /**
     * It stopped, for [reason]. Nothing was added (with [FailReason.CHOICE_NOT_SAVED], [FailReason.VIDEO_GONE] and
     * [FailReason.ADD_NOT_SAVED] the items wait on the pick).
     */
    data class Failed(
        val reason: FailReason,
    ) : ShareState
}

/** Why a share stopped; each has its own message. */
enum class FailReason {
    /** The phone filled up during a copy. */
    OUT_OF_SPACE,

    /** The video could not be written: the phone is full. */
    PHONE_FULL,

    /** The video open in the editor could not be written before a new one was started (the phone is full). */
    OPEN_NOT_SAVED,

    /** The copy question's Choose fewer: a share cannot choose, so it says how. */
    CHOOSE_FEWER,

    /** The chosen preset could not be saved onto the draft (phone full); the items stay on the pick. */
    CHOICE_NOT_SAVED,

    /** The video chosen to add to could not be opened (deleted, or damaged); the items stay on the pick. */
    VIDEO_GONE,

    /** The items could not be written into the video chosen to add to (phone full); they stay on the pick. */
    ADD_NOT_SAVED,

    /** Anything else (the open video could not be read, for example). */
    OTHER,
}

/** Where the app must go for the share. */
sealed interface ShareNav {
    /** The share's preset pick. */
    data object ToPick : ShareNav

    data class ToEditor(
        val projectId: ProjectId,
    ) : ShareNav

    /** A preset file must be set up or repaired first; then the editor. */
    data class ToSetup(
        val presetId: PresetId,
        val draft: ProjectId,
    ) : ShareNav

    /** The new video was dropped: back Home. */
    data object Home : ShareNav

    /** Under partial access the user chose Allow all photos: ask, then call [ShareViewModel.retry]. */
    data object AskForAccess : ShareNav
}

/**
 * The share flow, one per activity, so it lives across screens and
 * rotations (ARCHITECTURE R3, section 11.12).
 *
 * A share is read from its intent ([receive]) and routed: when a video is
 * open in the editor, or an earlier share is waiting on its preset pick, the
 * user is asked whether to add to it or start a new video. The items are
 * taken in at once with [MediaIntake] (resolve, the copy budget, copy, while
 * the share's grants last), ordered by capture time ([CaptureOrder]), and put
 * on the MAIN row of a new draft ([ShareDrafts]) or of the open video. The
 * draft is written before the preset pick shows. Where the flow is, the
 * draft's id and the notes are kept in the saved state, and the links in
 * [PendingShare], so a process death resumes the share instead of losing it.
 *
 * Sounds (cm-share-into-movie): a share with music or a voice recording in
 * it first asks once which row they go on, Music or Voice
 * ([ShareState.AskingRow]), before it asks or shows where the share goes.
 * They go on that row of the draft or the open video, after the last sound
 * of that kind (`appendSounds`). The preset pick also lists My videos
 * ([chooseVideo]): the draft's items then go at the end of that video
 * instead, and the draft is dropped.
 */
@HiltViewModel
class ShareViewModel
    @Inject
    constructor(
        private val savedState: SavedStateHandle,
        private val repository: ProjectRepository,
        mediaAccess: MediaAccess,
        private val probe: MediaFactsProbe,
        private val captureTimes: CaptureTimeReader,
        private val shareProbe: ShareProbe,
        private val drafts: ShareDrafts,
        private val pending: PendingShare,
        private val settings: SettingsRepository,
        @param:Named(IO_DISPATCHER) private val io: CoroutineDispatcher,
        /** After a crash, no video counts as in the editor (cm-crash-after-media-pick), even if its session stayed. */
        private val crashes: CrashLog? = null,
    ) : ViewModel() {
        private val stateFlow = MutableStateFlow<ShareState>(ShareState.Idle)
        val state: StateFlow<ShareState> = stateFlow.asStateFlow()

        private val pickFlow = MutableStateFlow<ShareState.Ready?>(null)

        /**
         * What the share's preset pick shows: the share whose items are
         * ready, also while a later share asks about it, adds to it or says
         * something over it. Null while a new video's items are taken in.
         */
        val pick: StateFlow<ShareState.Ready?> = pickFlow.asStateFlow()

        val intake = MediaIntake(mediaAccess, viewModelScope)

        private val navChannel = Channel<ShareNav>(Channel.BUFFERED)
        val nav: Flow<ShareNav> = navChannel.receiveAsFlow()

        // The share being handled. Kept in the saved state by [show], except the links ([pending]).
        private var links: List<Uri> = emptyList()
        private var notes = ShareNotes()

        /** The open video the items go to; null for a new video. */
        private var target: ProjectId? = null

        /** The new video's draft (or, when adding to a waiting share, that share's draft, which is also [target]). */
        private var draft: ProjectId? = null
            set(value) {
                field = value
                draftFlow.value = value
            }

        private val draftFlow = MutableStateFlow<ProjectId?>(null)

        /** The share's own draft, while there is one: My videos on the pick leaves it out. */
        val shareDraft: StateFlow<ProjectId?> = draftFlow.asStateFlow()

        /** Which row this share's sounds go on, once asked ([chooseSoundRow]); null before, or with no sounds. */
        private var soundRole: AudioRole? = null

        /** After the row question: [PHASE_ASKING] (add to the open video or a waiting share, or not) or the intake. */
        private var rowThen: String? = null

        /** How many of the share's links are sounds, and how many photos and videos, once classified. */
        private var soundCount = 0
        private var visualCount = 0

        private val soundsFlow = MutableStateFlow(false)

        /** The share being taken in has sounds: the pick's header says so while it gets them ready. */
        val withSounds: StateFlow<Boolean> = soundsFlow.asStateFlow()

        /** A share to sort again once the restore is done: its video, and whether that is a waiting share's draft. */
        private var sortAfterRestore: Pair<ProjectId, Boolean>? = null

        /** Counts shares routed and settled, so a cancelled share's sorting never writes the next one's state. */
        private var shareSeq = 0

        /** The notes before the links were classified, so classifying again (after a process death) never counts twice. */
        private var baseNotes = ShareNotes()

        /** The earlier share waiting on its preset pick when this one arrived: shown again if this one is dropped. */
        private var waitingShare: ShareState.Ready? = null

        /** The share's preset pick is on screen (a new video), so dropping it goes Home. */
        private var onPick = false

        private var manyConfirmed = false
        private var usable: List<Uri>? = null
        private var lastAccess: MediaAccessState = MediaAccessState.NotAsked
        private var job: Job? = null

        /** Shares in the order they arrived; each is routed once the one before has settled. */
        private val incoming = Channel<SharedLinks>(Channel.UNLIMITED)

        /** The copy question's Choose fewer was tapped: the cancel that follows says how to share fewer. */
        private var choseFewer = false

        /** MIME types read while classifying, reused by the length estimate. */
        private val types = HashMap<Uri, String?>()

        /** Authorities whose provider did not answer in time during this share: their other links are not asked again. */
        private val silentAuthorities = HashSet<String>()

        /** The video the editor shows right now (told by the navigation), or null when another screen shows. */
        private var editorOnScreen: ProjectId? = null

        /** Counts writes of the links file, so a clear queued by [settle] never wipes a later share's links. */
        @Volatile private var fileSeq = 0

        /**
         * Calls into the sharing app's provider. It can be any app, and one
         * that hangs must never hang the share: each call has a time limit,
         * and at most [PROVIDER_THREADS] threads can be stuck in such calls.
         */
        private val providerScope = CoroutineScope(SupervisorJob() + io.limitedParallelism(PROVIDER_THREADS))

        /** The links file is written and read in order, off the main thread. */
        private val fileIo = io.limitedParallelism(1)

        private val restoredState = MutableStateFlow(false)

        /** False until a share from before a process death is back in place: until then Idle means nothing yet. */
        val restoredFlow: StateFlow<Boolean> = restoredState.asStateFlow()

        /** Whether the app has asked for photo access before; null until read. */
        val askedBefore: StateFlow<Boolean?> =
            settings.mediaAccessAsked
                .map<Boolean, Boolean?> { it }
                .stateIn(viewModelScope, SharingStarted.Eagerly, null)

        private val restored: Job =
            viewModelScope.launch {
                try {
                    restore()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A database failure while coming back: the share is dropped rather than the app.
                    settle()
                } finally {
                    restoredState.value = true
                }
            }

        init {
            viewModelScope.launch {
                intake.state.collect { s ->
                    when (s) {
                        is IntakeState.Done -> {
                            intake.consumed()
                            commit(s.items)
                        }

                        // Cancel on the copy dialog, or Choose fewer; a cancel of our own has already moved on.
                        IntakeState.Cancelled -> {
                            intake.consumed()
                            if (stateFlow.value is ShareState.Preparing) {
                                if (choseFewer) fail(FailReason.CHOOSE_FEWER) else cancel()
                            }
                            choseFewer = false
                        }

                        IntakeState.OutOfSpace -> {
                            intake.consumed()
                            fail(FailReason.OUT_OF_SPACE)
                        }

                        IntakeState.AllowAllRequested -> {
                            intake.consumed()
                            navChannel.send(ShareNav.AskForAccess)
                        }

                        else -> {
                            Unit
                        }
                    }
                }
            }
            // One share at a time, in the order they came: the next waits until this one is settled.
            viewModelScope.launch {
                restored.join()
                // A share a process death stopped while it was sorted: sorted again, unless it was cancelled meanwhile.
                sortAfterRestore?.let { (into, toWaiting) ->
                    sortAfterRestore = null
                    val s = stateFlow.value
                    if (s is ShareState.Preparing && s.sorting) {
                        try {
                            sortThenAsk(into, toWaiting)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            target = null
                            show(ShareState.Failed(FailReason.OTHER))
                        }
                    }
                }
                for (shared in incoming) {
                    stateFlow.first { !busy(it) }
                    try {
                        route(shared)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // A database or file failure while routing: say so, keep the flow alive for the next share.
                        target = null
                        show(ShareState.Failed(FailReason.OTHER))
                    }
                }
            }
        }

        override fun onCleared() {
            providerScope.cancel()
        }

        /**
         * A share from [intent] (`onCreate` with no saved state, or
         * `onNewIntent`). Anything that is not a share, and a share Android
         * replays from Recents (its grants are long gone), is ignored.
         */
        fun receive(intent: Intent?) {
            if (intent == null || !ShareLinks.isShare(intent)) return
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
            val shared = ShareLinks.readSafely(intent) ?: return
            incoming.trySend(shared)
        }

        /** A share [ShareActivity] read and handed on through `ShareHandoff`. */
        fun receive(shared: SharedLinks) {
            incoming.trySend(shared)
        }

        /** The navigation's current screen: [projectId] when it is the editor showing that video, else null. */
        fun screenShown(projectId: ProjectId?) {
            editorOnScreen = projectId
            if (projectId != null) editorShown(projectId)
        }

        /** A share is being handled; a waiting share's pick (not while a preset is being applied) is not. */
        private fun busy(state: ShareState): Boolean = !(state is ShareState.Idle || (state is ShareState.Ready && !state.choosing))

        private suspend fun route(shared: SharedLinks) {
            val first = ShareNotes(unreadable = shared.refused, overLimit = shared.overLimit)
            val waiting = stateFlow.value as? ShareState.Ready
            if (shared.isEmpty) {
                // Nothing to take in: say so where the user is, and change nothing.
                waitingShare = waiting
                notes = first
                show(ShareState.Nothing(first))
                return
            }
            // The video in the editor: the one on screen, else the one the session names (the app in the
            // background, or starting); a review or photo-step draft is neither (cm-flow D5).
            val inEditor =
                editorOnScreen ?: (runCatching { repository.launchDecision(crashes) }.getOrNull() as? LaunchDecision.ReopenEditor)?.id
            val open: ProjectId? = waiting?.draft ?: inEditor
            links = shared.uris
            notes = first
            baseNotes = first
            saveNotes()
            fileSeq++
            withContext(fileIo) { pending.save(links) }
            manyConfirmed = false
            savedState[KEY_MANY_CONFIRMED] = false
            usable = null
            types.clear()
            silentAuthorities.clear()
            soundRole = null
            rowThen = null
            soundCount = 0
            visualCount = 0
            soundsFlow.value = false
            savedState[KEY_SOUND_COUNTS] = null
            waitingShare = waiting
            if (open != null) {
                target = open
                draft = waiting?.draft
                sortThenAsk(open, toWaitingShare = waiting != null)
            } else {
                if (editorOnScreen == null) dropEmptyLauncherDraft()
                startNew()
            }
        }

        /**
         * Sorts the share's links, then asks its first question about the
         * video [open] (cm-share-into-movie): which row for its sounds, else
         * add or start new. Asking the sharing app's provider takes a moment:
         * meanwhile it says so, with Cancel, and a waiting share's pick waits.
         * A share cancelled meanwhile changes nothing; after a process death
         * in this step the app sorts again and asks the same way.
         */
        private suspend fun sortThenAsk(
            open: ProjectId,
            toWaitingShare: Boolean,
        ) {
            val seq = ++shareSeq
            show(ShareState.Preparing(links.size, open, sorting = true))
            val sorted = sortLinks(links)
            // Cancel came meanwhile: this share is over, and nothing of it is kept.
            if (seq != shareSeq || stateFlow.value !is ShareState.Preparing || links.isEmpty()) return
            val kept = keep(sorted).also { usable = it }
            if (needsRow(kept)) {
                rowThen = PHASE_ASKING
                show(ShareState.AskingRow(soundCount, visualCount))
            } else {
                show(ShareState.Asking(links.size, open, toWaitingShare = toWaitingShare, withSounds = soundCount > 0))
            }
        }

        /**
         * A share arriving on the review or photo screen of a video started
         * from the launcher takes over; that video, with none of his photos
         * or videos in it yet, is not kept (as Back from the photo screen
         * does not keep an empty blank video).
         */
        private suspend fun dropEmptyLauncherDraft() {
            val left = repository.open.value ?: return
            if (left.name == null && left.userItems() == 0) withContext(io) { repository.delete(left.id) }
        }

        /** "Add to this video". */
        fun addToOpen() {
            val asking = stateFlow.value as? ShareState.Asking ?: return
            target = asking.target
            show(ShareState.Waiting(links.size, asking.target))
        }

        /**
         * "Start a new video": the open video stays as it is, saved in My
         * videos. The editor's video is closed first (written, and out of the
         * session), so a later share or a restart never takes it for open.
         * A waiting share's draft also stays in My videos with its items.
         */
        fun startNewVideo() {
            val asking = stateFlow.value as? ShareState.Asking ?: return
            viewModelScope.launch {
                if (!asking.toWaitingShare && !repository.close()) {
                    target = null
                    show(ShareState.Failed(FailReason.OPEN_NOT_SAVED))
                    return@launch
                }
                startNew()
            }
        }

        private suspend fun startNew() {
            target = null
            draft = null
            waitingShare = null
            onPick = true
            show(ShareState.Waiting(links.size, target = null))
            navChannel.send(ShareNav.ToPick)
        }

        /** The photo access question is settled (explained and asked, or Not now): take the items in with [access]. */
        fun begin(access: MediaAccessState) {
            val waiting = stateFlow.value as? ShareState.Waiting ?: return
            lastAccess = access
            show(ShareState.Preparing(waiting.count, waiting.target))
            job =
                viewModelScope.launch {
                    val kept = usable ?: classify().also { usable = it }
                    if (kept.isEmpty()) {
                        finishWithNothing()
                        return@launch
                    }
                    if (needsRow(kept)) {
                        rowThen = PHASE_TAKING_IN
                        show(ShareState.AskingRow(soundCount, visualCount))
                        return@launch
                    }
                    if (kept.size > MANY_ITEMS && !manyConfirmed) {
                        show(ShareState.ManyItems(kept.size, minutes(kept)))
                        return@launch
                    }
                    val project = projectForIntake() ?: return@launch
                    intake.start(project, kept, access)
                }
        }

        /** Continue, after the many-items notice. */
        fun continueMany() {
            val many = stateFlow.value as? ShareState.ManyItems ?: return
            manyConfirmed = true
            savedState[KEY_MANY_CONFIRMED] = true
            show(ShareState.Waiting(many.count, target))
            begin(lastAccess)
        }

        /**
         * The row question's answer: the share's sounds go on a [role] row
         * (Music or Voice). Then the share goes on: to its add-or-start-new
         * question when a video is open, else to the intake.
         */
        fun chooseSoundRow(role: AudioRole) {
            if (stateFlow.value !is ShareState.AskingRow) return
            soundRole = role
            val into = target
            if (rowThen == PHASE_ASKING && into != null) {
                show(ShareState.Asking(links.size, into, toWaitingShare = waitingShare?.draft == into, withSounds = true))
            } else {
                show(ShareState.Waiting(links.size, target))
            }
        }

        /**
         * One of My videos was chosen on the share's pick: the draft's photos
         * and videos go at its end and its sounds after the last sound of
         * their kind ([ShareDrafts.addTo]), the draft is dropped, and that
         * video opens with a word on what was added. When it cannot be done,
         * the items stay on the pick and it says why.
         */
        fun chooseVideo(id: ProjectId) {
            val ready = stateFlow.value as? ShareState.Ready ?: return
            if (ready.choosing || id == ready.draft) return
            show(ready.copy(choosing = true))
            viewModelScope.launch {
                when (val result = drafts.addTo(ready.draft, id)) {
                    is ShareAdd.Added -> {
                        draft = null
                        waitingShare = null
                        target = id
                        show(ShareState.Added(ready.items, ready.notes, ready.music, ready.voice, result.soundsAfterEnd))
                        navChannel.send(ShareNav.ToEditor(id))
                    }

                    ShareAdd.DraftGone -> {
                        // The draft itself went (deleted from My videos elsewhere): nothing is left to add.
                        draft = null
                        show(ShareState.Failed(FailReason.OTHER))
                    }

                    ShareAdd.TargetGone -> {
                        waitingShare = ready
                        show(ShareState.Failed(FailReason.VIDEO_GONE))
                    }

                    ShareAdd.NotSaved -> {
                        waitingShare = ready
                        show(ShareState.Failed(FailReason.ADD_NOT_SAVED))
                    }

                    ShareAdd.Failed -> {
                        // Said as for a video that cannot be opened: choose another, and the items are still here.
                        waitingShare = ready
                        show(ShareState.Failed(FailReason.VIDEO_GONE))
                    }
                }
            }
        }

        /** The copy question's Choose fewer (or the no-space message's only button). */
        fun chooseFewer() {
            choseFewer = true
            intake.chooseFewer()
        }

        /** Takes the items in again with the new [access], after Allow all photos. */
        fun retry(access: MediaAccessState) {
            if (stateFlow.value !is ShareState.Preparing) return
            show(ShareState.Waiting(links.size, target))
            begin(access)
        }

        fun markAsked() {
            viewModelScope.launch { settings.setMediaAccessAsked() }
        }

        /**
         * Cancel, Back, Choose fewer, or the Asking question dismissed: the
         * share is dropped. A new video's draft goes with its copies; an
         * open video keeps everything it had (an intake's own copies are
         * removed by [MediaIntake]); an earlier share's pick shows again.
         */
        fun cancel() {
            // While the items go onto the timeline (the copies are done) Cancel waits: they would land in a video just dropped.
            // So it does while a preset is applied or the items go into one of My videos: the draft is still in use.
            val now = stateFlow.value
            if (now is ShareState.Idle || committing || (now is ShareState.Ready && now.choosing)) return
            job?.cancel()
            intake.cancel()
            val drop = if (target == null) draft else null
            val goHome = onPick && target == null && waitingShare == null
            settle()
            viewModelScope.launch {
                drop?.let { withContext(io) { drafts.discard(it) } }
                if (goHome) navChannel.send(ShareNav.Home)
            }
        }

        /** A message that ends the flow (added, nothing usable, failed) was read. */
        fun dismiss() {
            val s = stateFlow.value
            if (s !is ShareState.Added && s !is ShareState.Nothing && s !is ShareState.Failed) return
            val goHome = onPick && target == null && waitingShare == null
            settle()
            if (goHome) viewModelScope.launch { navChannel.send(ShareNav.Home) }
        }

        /** A preset, or null for Start without a preset, was chosen on the share's preset pick. */
        fun choose(preset: PresetId?) {
            val ready = stateFlow.value as? ShareState.Ready ?: return
            if (ready.choosing) return
            show(ready.copy(choosing = true))
            viewModelScope.launch {
                val result = drafts.choose(ready.draft, preset)
                // Stays "choosing" (busy) until the editor shows it, so a share queued behind never sees a free pick in between.
                if (result !is ShareChoice.Ready) {
                    (stateFlow.value as? ShareState.Ready)?.takeIf { it.draft == ready.draft }?.let { show(it.copy(choosing = false)) }
                }
                when (result) {
                    is ShareChoice.Ready -> {
                        navChannel.send(ShareNav.ToEditor(result.projectId))
                    }

                    ShareChoice.NeedsSetup -> {
                        if (preset != null) navChannel.send(ShareNav.ToSetup(preset, ready.draft))
                    }

                    ShareChoice.Gone -> {
                        draft = null
                        show(ShareState.Failed(FailReason.OTHER))
                    }

                    ShareChoice.NotSaved -> {
                        // The draft and its items stay: the same choice can be tried again once there is space.
                        waitingShare = ready
                        show(ShareState.Failed(FailReason.CHOICE_NOT_SAVED))
                    }
                }
            }
        }

        /** The editor shows [projectId]: a share whose video it is, is done. */
        fun editorShown(projectId: ProjectId) {
            val s = stateFlow.value
            if (s is ShareState.Ready && s.draft == projectId) {
                waitingShare = null
                settle()
            }
        }

        /**
         * The links worth taking in: not clearly another kind of file (counted
         * as not media), and from a provider that answers at all (one that
         * does not answer in time is counted as could not be opened).
         */
        private suspend fun classify(): List<Uri> = keep(sortLinks(links))

        /** What the providers said about a share's links: the types of those kept, and how many were not media or did not answer. */
        private class Sorted(
            val kept: List<Uri>,
            val types: Map<Uri, String?>,
            val other: Int,
            val silent: Int,
        )

        /**
         * Asks the providers about [uris], changing nothing of the share's own
         * state (a cancelled share may still be sorting). The one exception is
         * the providers that did not answer in time ([silentAuthorities]): that
         * is about the provider, not the share, and the next share starts with
         * none.
         */
        private suspend fun sortLinks(uris: List<Uri>): Sorted {
            val kept = mutableListOf<Uri>()
            val found = HashMap<Uri, String?>()
            var other = 0
            var silent = 0
            for (uri in uris) {
                currentCoroutineContext().ensureActive()
                val answer = askFor(uri) { shareProbe.typeOf(uri) }
                when {
                    answer === NoAnswer -> {
                        silent++
                    }

                    ShareTypes.kindOf(answer as String?) == ShareTypes.Kind.OTHER -> {
                        other++
                    }

                    else -> {
                        found[uri] = answer
                        kept += uri
                    }
                }
            }
            return Sorted(kept, found, other, silent)
        }

        /** Takes [sorted] as the share's own: its types, notes and sound counts. */
        private fun keep(sorted: Sorted): List<Uri> {
            val kept = sorted.kept
            types.putAll(sorted.types)
            val other = sorted.other
            val silent = sorted.silent
            // From the notes the share came with, so classifying again after a process death never counts twice.
            notes = baseNotes + ShareNotes(notMedia = other, unreadable = silent)
            saveNotes()
            soundCount = kept.count(::isSound)
            visualCount = kept.size - soundCount
            soundsFlow.value = soundCount > 0
            savedState[KEY_SOUND_COUNTS] = intArrayOf(soundCount, visualCount)
            return kept
        }

        /** Whether the provider calls [uri] a sound (cm-share-into-movie). */
        private fun isSound(uri: Uri): Boolean = ShareTypes.kindOf(types[uri]) == ShareTypes.Kind.SOUND

        /**
         * [item] is one of the share's sounds: by the provider's type, as the
         * row question counted it; with no usable type there, by the type its
         * file was read with, else by its contents (sound and no picture).
         * Such a sound, found only now, goes on the row chosen for the others,
         * or the Music row when none was asked.
         */
        private suspend fun isSound(
            project: ProjectId,
            item: IntakeItem,
        ): Boolean {
            val byProvider = ShareTypes.kindOf(types[item.source])
            if (byProvider != ShareTypes.Kind.UNKNOWN) return byProvider == ShareTypes.Kind.SOUND
            val byFile = ShareTypes.kindOf(item.info?.mime)
            if (byFile != ShareTypes.Kind.UNKNOWN) return byFile == ShareTypes.Kind.SOUND
            val ref = item.ref ?: return false
            val facts = probe.probe(project, ref, item.info?.mime) ?: return false
            return facts.hasAudio && !facts.hasVideo && !facts.isImage
        }

        /** The row question is still to be asked: [kept] has sounds and no row was chosen for them yet. */
        private fun needsRow(kept: List<Uri>): Boolean = soundRole == null && kept.any(::isSound)

        /**
         * [block] on a provider thread, or [NoAnswer] when it does not return
         * within [PROVIDER_TIMEOUT_MS]. A call that hangs is left behind on
         * its thread (a call into another process cannot be stopped); the
         * share goes on without it.
         */
        private suspend fun ask(block: () -> Any?): Any? {
            // A provider that throws is a provider that did not answer: never an exception in this flow.
            val call = providerScope.async { runCatching(block) }
            val result = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) { call.await() } ?: return NoAnswer.also { call.cancel() }
            return result.getOrElse { NoAnswer }
        }

        /**
         * [ask] about [uri]; once one link of a provider has not answered in
         * time, its other links are not asked (each would cost the time limit
         * again, and fill the provider threads), and count as not answered.
         */
        private suspend fun askFor(
            uri: Uri,
            block: () -> Any?,
        ): Any? {
            val authority = uri.authority.orEmpty()
            if (authority in silentAuthorities) return NoAnswer
            val answer = ask(block)
            if (answer === NoAnswer) silentAuthorities += authority
            return answer
        }

        private object NoAnswer

        /**
         * About how many minutes [items] add: photos at the video's photo
         * length, videos at the length their provider gives (MediaStore does)
         * without opening the files, else a photo's length.
         */
        private suspend fun minutes(items: List<Uri>): Int {
            val photoMs =
                target?.let { id ->
                    repository.open.value
                        ?.takeIf { it.id == id }
                        ?.photoDurationMs
                } ?: Project.DEFAULT_PHOTO_MS
            var total = 0L
            // Sounds play over the photos and videos: they add no length.
            for (uri in items.filterNot(::isSound)) {
                currentCoroutineContext().ensureActive()
                val video = types[uri].orEmpty().startsWith("video/")
                total += if (video) (askFor(uri) { shareProbe.durationMs(uri) } as? Long ?: photoMs) else photoMs
            }
            return ((total + MINUTE_MS / 2) / MINUTE_MS).toInt().coerceAtLeast(1)
        }

        /** The project the intake copies into: the open video, or a new draft written now. */
        private suspend fun projectForIntake(): ProjectId? {
            val into = target
            if (into != null) {
                if (repository.open.value?.id != into) {
                    when (repository.open(into, inEditor = into != draft)) {
                        is OpenResult.Opened -> Unit
                        OpenResult.NotSaved -> return null.also { fail(FailReason.PHONE_FULL) }
                        else -> return null.also { fail(FailReason.OTHER) }
                    }
                }
                return into
            }
            draft?.let { stale ->
                // A draft from before a process death that never got its items: started again, without its half-made copies.
                withContext(io) { drafts.discard(stale) }
                draft = null
            }
            // Written whole even when Cancel comes in the middle, then thrown away if it did, so no empty draft is left behind.
            val made = withContext(NonCancellable) { drafts.create() }
            if (!currentCoroutineContext().isActive) {
                made?.let { withContext(NonCancellable + io) { drafts.discard(it) } }
                return null
            }
            if (made == null) {
                fail(FailReason.PHONE_FULL)
                return null
            }
            draft = made
            savedState[KEY_DRAFT] = made.value
            return made
        }

        private var committing = false

        private suspend fun commit(items: List<IntakeItem>) {
            if (stateFlow.value !is ShareState.Preparing) return
            committing = true
            try {
                putOnTimeline(items)
            } finally {
                committing = false
            }
        }

        private suspend fun putOnTimeline(items: List<IntakeItem>) {
            val project = target ?: draft ?: return
            val times = items.map { item -> askTime(project, item) }
            val ordered = CaptureOrder.order(items.indices.toList()) { times[it] }.map { items[it] }
            val open =
                repository.open.value?.takeIf { it.id == project }
                    ?: (repository.open(project, inEditor = false) as? OpenResult.Opened)?.project
            if (open == null) {
                fail(FailReason.OTHER)
                return
            }
            // Photos and videos on MAIN; sounds on the row chosen for them (Music, should a sound come with no question).
            val sorted = ordered.map { it to isSound(project, it) }
            val soundItems = sorted.filter { it.second }.map { it.first }
            val visualItems = sorted.filterNot { it.second }.map { it.first }
            val made = newMainItems(project, visualItems, open.photoDurationMs, open.defaultFit, probe)
            val role = soundRole ?: AudioRole.MUSIC
            val sounds = newSoundItems(project, soundItems, probe)
            val none = made.clips.isEmpty() && sounds.clips.isEmpty()
            val added =
                none ||
                    repository.update {
                        // Effect defaults first: a transition into the first item moves where a first sound starts.
                        it.addToMain(made.clips).withEffectDefaultsFor(made.clips.map { c -> c.id }).appendSounds(sounds.clips, role)
                    }
            val written = repository.flush()
            notes = notes.copy(unreadable = notes.unreadable + made.skipped + sounds.skipped)
            if (!added || !written) {
                fail(if (added) FailReason.PHONE_FULL else FailReason.OTHER)
                return
            }
            withContext(fileIo) { pending.clear() }
            val now = repository.open.value?.takeIf { it.id == project }
            val total = now?.userItems() ?: made.clips.size
            when {
                none -> {
                    // Nothing could be used (for an open video too: never "0 were added").
                    finishWithNothing()
                }

                target == null || target == draft -> {
                    // A new video, or more items for the share still on its preset pick.
                    waitingShare = null
                    val held = now?.sharedSounds().orEmpty()
                    show(
                        ShareState.Ready(
                            project,
                            total,
                            notes,
                            music = held[AudioRole.MUSIC].orEmpty().size,
                            voice = held[AudioRole.VOICE].orEmpty().size,
                        ),
                    )
                    saveNotes()
                }

                else -> {
                    val count = sounds.clips.size
                    show(
                        ShareState.Added(
                            made.clips.size,
                            notes,
                            music = if (role == AudioRole.MUSIC) count else 0,
                            voice = if (role == AudioRole.VOICE) count else 0,
                            afterEnd = now != null && now.soundsStartAfterEnd(sounds.clips.map { it.id }),
                        ),
                    )
                    navChannel.send(ShareNav.ToEditor(project))
                }
            }
        }

        /** [item]'s capture time, within the provider time limit (a link to a provider that hangs has no time). */
        private suspend fun askTime(
            project: ProjectId,
            item: IntakeItem,
        ): Long? {
            val ref = item.ref
            val authority =
                (ref as? MediaRef.Store)
                    ?.uri
                    ?.toUri()
                    ?.authority
                    .orEmpty()
            if (authority.isNotEmpty() && authority in silentAuthorities) return null
            val call = providerScope.async { runCatching { captureTimes.takenAt(project, item) } }
            val result = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) { call.await() }
            if (result == null) {
                call.cancel()
                if (authority.isNotEmpty()) silentAuthorities += authority
                return null
            }
            return result.getOrNull()
        }

        private suspend fun finishWithNothing() {
            withContext(fileIo) { pending.clear() }
            if (target == null) draft?.let { withContext(io) { drafts.discard(it) } }
            if (target == null) draft = null
            show(ShareState.Nothing(notes))
        }

        private suspend fun fail(reason: FailReason) {
            withContext(fileIo) { pending.clear() }
            if (target == null) draft?.let { withContext(io) { drafts.discard(it) } }
            if (target == null) draft = null
            show(ShareState.Failed(reason))
        }

        /** Ends this share: the earlier share's pick shows again if there was one, else nothing is going on. */
        private fun settle() {
            shareSeq++
            val back = waitingShare
            val seq = fileSeq
            viewModelScope.launch(fileIo) { if (fileSeq == seq) pending.clear() }
            links = emptyList()
            notes = back?.notes ?: ShareNotes()
            target = null
            draft = back?.draft
            waitingShare = null
            usable = null
            manyConfirmed = false
            soundRole = null
            rowThen = null
            soundCount = 0
            visualCount = 0
            soundsFlow.value = false
            savedState[KEY_SOUND_COUNTS] = null
            if (back == null) onPick = false
            job = null
            show(back?.copy(choosing = false) ?: ShareState.Idle)
            if (back != null) saveNotes()
        }

        private fun show(state: ShareState) {
            stateFlow.value = state
            pickFlow.value = state as? ShareState.Ready ?: waitingShare
            val behind = waitingShare
            savedState[KEY_PHASE] =
                when (state) {
                    // A message over a waiting share's pick: after a process death the pick comes back (the message does not).
                    is ShareState.Added, is ShareState.Nothing, is ShareState.Failed -> if (behind != null) PHASE_READY else null

                    ShareState.Idle -> null

                    is ShareState.Asking -> PHASE_ASKING

                    is ShareState.AskingRow -> PHASE_ASKING_ROW

                    // Sorted before its first question: after a process death, sorted again, then that question.
                    is ShareState.Preparing -> if (state.sorting) PHASE_SORTING else PHASE_TAKING_IN

                    is ShareState.Waiting, is ShareState.ManyItems -> PHASE_TAKING_IN

                    is ShareState.Ready -> PHASE_READY
                }
            savedState[KEY_TARGET] = target?.value
            val message = state is ShareState.Added || state is ShareState.Nothing || state is ShareState.Failed
            savedState[KEY_DRAFT] =
                (state as? ShareState.Ready)?.draft?.value ?: (if (message) behind?.draft?.value else null) ?: draft?.value
            savedState[KEY_WAITING_DRAFT] = waitingShare?.draft?.value
            savedState[KEY_WAITING_NOTES] = waitingShare?.notes?.let { intArrayOf(it.notMedia, it.unreadable, it.overLimit) }
            savedState[KEY_ON_PICK] = onPick
            savedState[KEY_SOUND_ROLE] = soundRole?.name
            savedState[KEY_ROW_THEN] = rowThen
        }

        private fun saveNotes() {
            savedState[KEY_NOTES] = notes.toArray()
            savedState[KEY_BASE_NOTES] = baseNotes.toArray()
        }

        /** After a process death: back to where the share was. A share half taken in is taken in again from its links. */
        private suspend fun restore() {
            val phase = savedState.get<String>(KEY_PHASE)
            if (phase == null) {
                // A fresh start: links left by an earlier process that never got anywhere are dropped.
                withContext(fileIo) { pending.clear() }
                return
            }
            target = savedState.get<String>(KEY_TARGET)?.let(::idOrNull)
            draft = savedState.get<String>(KEY_DRAFT)?.let(::idOrNull)
            onPick = savedState.get<Boolean>(KEY_ON_PICK) ?: false
            notes =
                savedState.get<IntArray>(KEY_NOTES)?.takeIf { it.size == NOTE_FIELDS }?.let { ShareNotes(it[0], it[1], it[2]) }
                    ?: ShareNotes()
            manyConfirmed = savedState.get<Boolean>(KEY_MANY_CONFIRMED) ?: false
            baseNotes = ShareNotes.of(savedState.get<IntArray>(KEY_BASE_NOTES)) ?: notes
            soundRole = savedState.get<String>(KEY_SOUND_ROLE)?.let { name -> AudioRole.entries.firstOrNull { it.name == name } }
            rowThen = savedState.get<String>(KEY_ROW_THEN)
            savedState.get<IntArray>(KEY_SOUND_COUNTS)?.takeIf { it.size == 2 }?.let {
                soundCount = it[0]
                visualCount = it[1]
            }
            soundsFlow.value = soundCount > 0
            val waitingNotes =
                savedState
                    .get<IntArray>(
                        KEY_WAITING_NOTES,
                    )?.takeIf { it.size == NOTE_FIELDS }
                    ?.let { ShareNotes(it[0], it[1], it[2]) }
            waitingShare = savedState.get<String>(KEY_WAITING_DRAFT)?.let(::idOrNull)?.let { readyOf(it, waitingNotes ?: ShareNotes()) }
            links = withContext(fileIo) { pending.load() }
            when (phase) {
                PHASE_READY -> {
                    val ready = draft?.let { id -> if (id == waitingShare?.draft) waitingShare else readyOf(id, notes) }
                    waitingShare = null
                    if (ready != null) show(ready) else settle()
                }

                PHASE_ASKING -> {
                    val into = target
                    if (into != null &&
                        links.isNotEmpty()
                    ) {
                        show(ShareState.Asking(links.size, into, toWaitingShare = into == draft, withSounds = soundCount > 0))
                    } else {
                        settle()
                    }
                }

                PHASE_SORTING -> {
                    // Sorted again once the share is back in place (below), so Cancel works at once meanwhile.
                    val into = target
                    if (into != null && links.isNotEmpty()) {
                        show(ShareState.Preparing(links.size, into, sorting = true))
                        sortAfterRestore = into to (into == draft)
                    } else {
                        settle()
                    }
                }

                PHASE_ASKING_ROW -> {
                    if (links.isNotEmpty() && soundCount > 0) show(ShareState.AskingRow(soundCount, visualCount)) else settle()
                }

                else -> {
                    if (links.isEmpty()) settle() else show(ShareState.Waiting(links.size, target))
                }
            }
        }

        private suspend fun readyOf(
            id: ProjectId,
            notes: ShareNotes,
        ): ShareState.Ready? {
            val project = (repository.open(id, inEditor = false) as? OpenResult.Opened)?.project ?: return null
            val held = project.sharedSounds()
            return ShareState.Ready(
                id,
                project.userItems(),
                notes,
                music = held[AudioRole.MUSIC].orEmpty().size,
                voice = held[AudioRole.VOICE].orEmpty().size,
            )
        }

        private fun idOrNull(value: String): ProjectId? = runCatching { ProjectId(value) }.getOrNull()

        private fun Project.userItems(): Int = mainClips.count { it is PhotoClip || it is VideoClip }

        companion object {
            /** More items than the Photo Picker allows at once (review F25): the length notice shows first. */
            const val MANY_ITEMS = 100

            const val IO_DISPATCHER = "share_io"
            private const val MINUTE_MS = 60_000L
            private const val NOTE_FIELDS = 3

            /** How long a sharing app's provider has to answer one question. */
            const val PROVIDER_TIMEOUT_MS = 5_000L
            private const val PROVIDER_THREADS = 4

            const val KEY_PHASE = "share_phase"
            const val KEY_TARGET = "share_target"
            const val KEY_DRAFT = "share_draft"
            const val KEY_WAITING_DRAFT = "share_waiting_draft"
            const val KEY_ON_PICK = "share_on_pick"
            const val KEY_NOTES = "share_notes"
            const val KEY_WAITING_NOTES = "share_waiting_notes"
            const val KEY_MANY_CONFIRMED = "share_many_confirmed"
            const val KEY_SOUND_ROLE = "share_sound_role"
            const val KEY_ROW_THEN = "share_row_then"
            const val KEY_SOUND_COUNTS = "share_sound_counts"
            const val KEY_BASE_NOTES = "share_base_notes"
            const val PHASE_ASKING = "asking"
            const val PHASE_ASKING_ROW = "asking_row"
            const val PHASE_SORTING = "sorting"
            const val PHASE_TAKING_IN = "taking_in"
            const val PHASE_READY = "ready"
        }
    }
