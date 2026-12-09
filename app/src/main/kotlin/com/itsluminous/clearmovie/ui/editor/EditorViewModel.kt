package com.itsluminous.clearmovie.ui.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.itsluminous.clearmovie.data.media.IntakeItem
import com.itsluminous.clearmovie.data.media.MediaAccess
import com.itsluminous.clearmovie.data.media.MediaAccess.Companion.mediaRef
import com.itsluminous.clearmovie.data.media.MediaAccessState
import com.itsluminous.clearmovie.data.media.MediaFactsProbe
import com.itsluminous.clearmovie.data.media.MediaStatus
import com.itsluminous.clearmovie.data.media.Waveforms
import com.itsluminous.clearmovie.data.media.newMainItems
import com.itsluminous.clearmovie.data.preset.FrameSample
import com.itsluminous.clearmovie.data.preset.FrameStills
import com.itsluminous.clearmovie.data.preset.SlotStatus
import com.itsluminous.clearmovie.data.preset.SoundLoudness
import com.itsluminous.clearmovie.data.project.OpenResult
import com.itsluminous.clearmovie.data.project.ProjectMedia
import com.itsluminous.clearmovie.data.project.ProjectMediaSet
import com.itsluminous.clearmovie.data.project.ProjectRepository
import com.itsluminous.clearmovie.data.record.OtherAppRecorder
import com.itsluminous.clearmovie.data.record.OtherAppState
import com.itsluminous.clearmovie.data.record.OtherAppTarget
import com.itsluminous.clearmovie.data.record.VoiceRecordings
import com.itsluminous.clearmovie.data.settings.VoiceChangeSetting
import com.itsluminous.clearmovie.data.voice.PackDownloads
import com.itsluminous.clearmovie.data.voice.VoiceSources
import com.itsluminous.clearmovie.data.voice.VoiceTools
import com.itsluminous.clearmovie.domain.model.ArgbColor
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.CardClip
import com.itsluminous.clearmovie.domain.model.Clip
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.EditResult
import com.itsluminous.clearmovie.domain.model.EndingClip
import com.itsluminous.clearmovie.domain.model.EndingKind
import com.itsluminous.clearmovie.domain.model.FrameSpec
import com.itsluminous.clearmovie.domain.model.IntroClip
import com.itsluminous.clearmovie.domain.model.KeySpec
import com.itsluminous.clearmovie.domain.model.Limits
import com.itsluminous.clearmovie.domain.model.MainClip
import com.itsluminous.clearmovie.domain.model.MainSlot
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.PresetSlot
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.RandomIds
import com.itsluminous.clearmovie.domain.model.Side
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.Track
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePick
import com.itsluminous.clearmovie.domain.model.addFrameFrom
import com.itsluminous.clearmovie.domain.model.addRecordings
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.addToTrack
import com.itsluminous.clearmovie.domain.model.chooseShape
import com.itsluminous.clearmovie.domain.model.closingMessage
import com.itsluminous.clearmovie.domain.model.insertAt
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.domain.model.replaceFrame
import com.itsluminous.clearmovie.domain.model.replaceMainItem
import com.itsluminous.clearmovie.domain.model.replacePipItem
import com.itsluminous.clearmovie.domain.model.replacePresetPart
import com.itsluminous.clearmovie.domain.model.replaceSound
import com.itsluminous.clearmovie.domain.model.setShape
import com.itsluminous.clearmovie.domain.model.withEffectDefaultsFor
import com.itsluminous.clearmovie.domain.model.withFrameLoudness
import com.itsluminous.clearmovie.domain.model.withVideoSound
import com.itsluminous.clearmovie.domain.record.OtherAppTake
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.domain.waveform.Peaks
import com.itsluminous.clearmovie.render.media3.MediaResolver
import com.itsluminous.clearmovie.render.media3.SoundTracks
import com.itsluminous.clearmovie.render.plan.LoudnessTable
import com.itsluminous.clearmovie.render.plan.PreviewSchedule
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.render.plan.SoundPresence
import com.itsluminous.clearmovie.render.plan.Source
import com.itsluminous.clearmovie.render.plan.duckingMedia
import com.itsluminous.clearmovie.render.preview.LayeredPreviewEngine
import com.itsluminous.clearmovie.render.preview.StillLoader
import com.itsluminous.clearmovie.ui.frame.FRAME_LOOK_STILL_WIDTH
import com.itsluminous.clearmovie.ui.media.IntakeState
import com.itsluminous.clearmovie.ui.media.MediaIntake
import com.itsluminous.clearmovie.ui.navigation.Routes
import com.itsluminous.clearmovie.work.ExportsInProgress
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import javax.inject.Inject

/** What the editor shell shows. */
data class EditorUi(
    val project: Project? = null,
    val preset: Preset? = null,
    /** A preset file was moved or deleted: the editor offers the repair screen. */
    val presetNeedsRepair: Boolean = false,
    /** Clips whose photo or video can't be opened now. */
    val missing: Map<ClipId, MediaStatus> = emptyMap(),
    /**
     * Some of [missing] can't be opened only because the app may not see
     * every photo and video now: the editor says so and offers Allow all
     * photos (or Open Settings when Android won't ask again).
     */
    val noAccess: NoAccessNote? = null,
    /** The project could not be opened (gone, or unreadable). */
    val failed: Boolean = false,
    val schedule: PreviewSchedule? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /**
     * The frame videos (on frame rows) whose files have a sound track
     * (cm-frame-audio): only they offer Volume and Lower for talk.
     */
    val framesWithSound: Set<MediaRef> = emptySet(),
    /** Delete was confirmed and is under way (cm-delete-project): Export and the menu do nothing. */
    val deleting: Boolean = false,
    /**
     * The MAIN photos' and videos' own shapes, width over height as shown before the user turns them, once read
     * (cm-place-others): a drag on the preview moves the picture with the finger.
     */
    val pictureAspects: Map<MediaRef, Double> = emptyMap(),
) {
    /** MAIN in play order: intro, the user's items, ending. */
    val slots: List<MainSlot> get() = project?.mainLayout().orEmpty()

    val hasContent: Boolean get() = slots.any { it.clip is PhotoClip || it.clip is VideoClip || it.clip is CardClip }
}

/** How many items need full photo access to open again, and whether only Android Settings can give it. */
data class NoAccessNote(
    val count: Int,
    val openSettings: Boolean,
)

/**
 * The note for the items of [project] that [missing] marks [MediaStatus.NO_ACCESS] and that full access would
 * open again (MediaStore links to a photo or video, kept under full access), or null when there are none or
 * access is full already. Items no longer in [project] are not counted.
 */
internal fun noAccessNote(
    project: Project,
    missing: Map<ClipId, MediaStatus>,
    access: MediaAccessState?,
): NoAccessNote? {
    if (access == null || access.isFull) return null
    val count =
        missing.count { (id, status) ->
            val clip = project.clip(id)
            status == MediaStatus.NO_ACCESS && clip != null && clip !is AudioClip &&
                clip.mediaRef()?.let(MediaAccess::opensWithFullAccess) == true
        }
    return if (count == 0) null else NoAccessNote(count, openSettings = access == MediaAccessState.DeniedForGood)
}

sealed interface EditorEvent {
    data object Closed : EditorEvent

    /** Leaving failed because the latest edits could not be written (the phone is full). */
    data object NotSaved : EditorEvent

    /** New items went in; the first one is selected. */
    data class Inserted(
        val first: ClipId,
    ) : EditorEvent

    /** Some picked items could not be used. */
    data class Skipped(
        val count: Int,
    ) : EditorEvent

    /** The chosen file can't be used for what it was chosen for. */
    data class WrongFile(
        val wanted: WantedFile,
    ) : EditorEvent

    /** The copies did not fit on the phone. */
    data object OutOfSpace : EditorEvent

    /** An edit could not be made (an item too short for that speed, say). */
    data object CantDoThat : EditorEvent

    /** Something to say about a voice recording (cm-record-voice). */
    data class Recorded(
        val note: RecordingNote,
    ) : EditorEvent

    /** Something to say about a voice or the voice pack (cm-voice-choice). */
    data class Voice(
        val note: VoiceNote,
    ) : EditorEvent

    /** Something to say about a clip recorded from another app (cm-record-other-app); [ms] is how much of it plays, for CUT. */
    data class OtherApp(
        val note: OtherAppNote,
        val ms: Long,
    ) : EditorEvent

    /** A recording's words are being found, or were: its panel opens so they can be checked. */
    data class CheckWords(
        val clipId: ClipId,
    ) : EditorEvent
}

/**
 * What More options > Delete video asks the screen to show (cm-delete-project).
 * Apart from [EditorEvent], whose collector waits while a snackbar shows, so a
 * question never waits behind one.
 */
enum class DeletePrompt {
    /** Ask before deleting. */
    ASK,

    /** The video cannot be deleted now: it is being saved to the gallery. */
    BLOCKED,

    /** The video could not be deleted (the database could not be written); it stays open. */
    FAILED,
}

/** What a chosen file had to be. */
enum class WantedFile { PHOTO_OR_VIDEO, VIDEO, SOUND, MUSIC, OVERLAY }

/**
 * Why photos or videos are being taken in from the gallery. Kept in the
 * saved state with the links, so a process death during the copy takes them
 * in again for the same purpose.
 */
sealed interface IntakePurpose {
    /** "Add photos and videos": at the end, before the ending. */
    data object Add : IntakePurpose

    /** A "+": next to [anchor]. */
    data class Insert(
        val anchor: ClipId,
        val side: Side,
    ) : IntakePurpose

    /** "Replace" on a photo, video or card. */
    data class Replace(
        val clipId: ClipId,
    ) : IntakePurpose

    /** "Replace (this video only)" on the intro or the ending. */
    data class ReplacePart(
        val clipId: ClipId,
    ) : IntakePurpose

    /** "Replace" on music, a sound or a picture-in-picture photo or video, on a row other than MAIN (cm-music-access). */
    data class ReplaceTimed(
        val clipId: ClipId,
    ) : IntakePurpose

    /** "Add here" on a picture-in-picture, music, voice or frame row: at [atMs] on row [trackId]. */
    data class AddToRow(
        val trackId: TrackId,
        val atMs: Long,
    ) : IntakePurpose

    /** A frame row's "+" (cm-plus-position): a new frame from [atMs], taking over from frame [takeOver] if any. */
    data class FrameFrom(
        val trackId: TrackId,
        val atMs: Long,
        val takeOver: ClipId?,
    ) : IntakePurpose

    fun encode(): String =
        when (this) {
            Add -> "add"
            is Insert -> "insert:${side.name}:${anchor.value}"
            is Replace -> "replace:${clipId.value}"
            is ReplacePart -> "part:${clipId.value}"
            is ReplaceTimed -> "timed:${clipId.value}"
            is AddToRow -> "row:$atMs:${trackId.value}"
            is FrameFrom -> "frame:$atMs:${takeOver?.value.orEmpty()}:${trackId.value}"
        }

    companion object {
        fun decode(text: String): IntakePurpose? =
            runCatching {
                val parts = text.split(':', limit = 3)
                if (parts[0] == "frame") {
                    val f = text.split(':', limit = 4)
                    return@runCatching FrameFrom(
                        TrackId(f[3]),
                        f[1].toLong().coerceAtLeast(0),
                        f[2].takeIf { it.isNotEmpty() }?.let(::ClipId),
                    )
                }
                when (parts[0]) {
                    "add" -> Add
                    "insert" -> Insert(ClipId(parts[2]), Side.valueOf(parts[1]))
                    "replace" -> Replace(ClipId(parts[1]))
                    "part" -> ReplacePart(ClipId(parts[1]))
                    "timed" -> ReplaceTimed(ClipId(parts[1]))
                    "row" -> AddToRow(TrackId(parts[2]), parts[1].toLong().coerceAtLeast(0))
                    else -> null
                }
            }.getOrNull()
    }
}

/**
 * The editor: the open project, its layered preview, the edits made on the
 * timeline (each one an undo step, see [EditSession]) and the photos and
 * videos taken in from the gallery for "+", Replace and Add. It owns the
 * preview's players, so a rotation keeps playing and only the surfaces are
 * reattached; the playhead and whether it was playing are kept in the saved
 * state for a process death, as are links picked but not yet taken in.
 */
@OptIn(UnstableApi::class)
@HiltViewModel
class EditorViewModel
    @Inject
    constructor(
        private val savedState: SavedStateHandle,
        @param:ApplicationContext private val context: Context,
        private val repository: ProjectRepository,
        private val projectMedia: ProjectMedia,
        private val mediaAccess: MediaAccess,
        private val probe: MediaFactsProbe,
        private val recordings: VoiceRecordings,
        private val frameStills: FrameStills = FrameStills { _, _, _ -> null },
        private val soundLoudness: SoundLoudness = SoundLoudness { null },
        private val soundTracks: SoundTracks = SoundTracks { _, _, known -> known },
        private val voiceTools: VoiceTools = VoiceTools.NONE,
        private val exports: ExportsInProgress = ExportsInProgress { false },
        private val packDownloads: PackDownloads = PackDownloads.NONE,
        /** Settings' Change voice (cm-voice-toggle). */
        private val voiceChange: VoiceChangeSetting = VoiceChangeSetting.ON,
        /** The voice sources besides the pack (cm-voice-phone-tts). */
        private val voiceSources: VoiceSources = VoiceSources.NONE,
        /** Record from another app (cm-record-other-app); null in tests that do not use it. */
        private val otherApp: OtherAppRecorder? = null,
        /** The sound items' waveforms (cm-audio-waveform). */
        private val waveforms: Waveforms = Waveforms.NONE,
    ) : ViewModel() {
        val projectId: ProjectId = ProjectId(requireNotNull(savedState.get<String>(Routes.ARG_PROJECT)))

        private val uiState = MutableStateFlow(EditorUi())
        val ui: StateFlow<EditorUi> = uiState.asStateFlow()

        val engine = LayeredPreviewEngine(context, viewModelScope)
        val stills = StillLoader(context)

        /** The timeline's thumbnail strips: many small pictures. */
        private val strips = StillLoader(context, maxSide = STRIP_SIDE, cacheSize = STRIP_CACHE, keepCancelled = true)

        /**
         * The Trim and Split panels' small preview: a few pictures at the box's size, apart from the strips, so a
         * drag there never pushes the timeline's pictures out (cm-trim-panel-preview). One still being decoded
         * when the panel closes is kept, for the panel opened again.
         */
        private val panelStills = StillLoader(context, maxSide = PANEL_SIDE, keepCancelled = true)

        /**
         * The resolver of the media last loaded, for the waveforms, which wait for the first. Made before any init
         * block: the first load can run inside the constructor (an open project) and sets it.
         */
        private val loadedResolver = MutableStateFlow<MediaResolver?>(null)

        /** The waveforms already read for this video, by file, so an item scrolled back into view has its own at once. */
        private val waves = java.util.concurrent.ConcurrentHashMap<MediaRef, Peaks>()

        private val session = EditSession()

        /** Photos and videos being taken in for "+", Replace or Add. */
        val intake = MediaIntake(mediaAccess, viewModelScope)

        private val eventChannel = Channel<EditorEvent>(Channel.BUFFERED)
        val events: Flow<EditorEvent> = eventChannel.receiveAsFlow()

        private val deleteChannel = Channel<DeletePrompt>(Channel.BUFFERED)

        /** More options > Delete video's questions and answers (cm-delete-project). */
        val deletePrompts: Flow<DeletePrompt> = deleteChannel.receiveAsFlow()

        /** "Record voice" (cm-record-voice): lives here, so a rotation keeps recording. */
        private val voice =
            VoiceRecordingController(
                viewModelScope,
                engine,
                recordings,
                projectId,
                // All the items of one recording (cm-record-pauses) are one change, so one undo step.
                place = { clips, row -> edit { addRecordings(clips, row) } },
                onPlaced = { ids ->
                    // With a voice chosen, their words are found and shown to check (cm-voice-choice); the first one's
                    // panel opens at once, so the words being found show where the recording panel was (cm-voice-progress).
                    val finding = voices.afterRecording(ids)
                    val first = ids.first()
                    viewModelScope.launch { eventChannel.send(if (finding) EditorEvent.CheckWords(first) else EditorEvent.Inserted(first)) }
                },
                onNote = { note -> viewModelScope.launch { eventChannel.send(EditorEvent.Recorded(note)) } },
            )

        /** The recording in progress, or null. */
        val recording: StateFlow<RecordingUi?> = voice.state

        /** Record from another app (cm-record-other-app): its clips go on this video as each is stopped. */
        private val otherAppPlacement =
            otherApp?.let { recorder ->
                OtherAppPlacement(
                    viewModelScope,
                    projectId,
                    recorder.clips,
                    videoEndMs = { engine.schedule?.durationUs?.div(1000) },
                    // One clip, one change: one undo step.
                    place = { clip, row -> edit { addRecordings(listOf(clip), row) } },
                    onPlaced = { id -> viewModelScope.launch { eventChannel.send(EditorEvent.Inserted(id)) } },
                    onNote = { note, ms -> viewModelScope.launch { eventChannel.send(EditorEvent.OtherApp(note, ms)) } },
                    handled = recorder::placed,
                )
            }

        /**
         * Ends a Record from another app session for this video and waits (up to a few seconds) until its last clip
         * is saved and placed, so Back or Delete never loses it.
         */
        private suspend fun settleOtherApp() {
            val recorder = otherApp ?: return
            if (!recorder.targetsProject(projectId) && recorder.unplaced.value == 0) return
            if (recorder.targetsProject(projectId)) recorder.end()
            withTimeoutOrNull(OTHER_APP_SETTLE_MS) {
                combine(recorder.state, recorder.unplaced) { state, left -> state == OtherAppState.Off && left == 0 }.first { it }
            }
        }

        /**
         * After Android's screen-share question was answered Yes: starts the session with [start] and waits until it is
         * on. False (and said) when it did not start.
         */
        suspend fun startOtherApp(start: () -> Unit): Boolean {
            val recorder = otherApp ?: return false
            val ok =
                coroutineScope {
                    val first =
                        async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(OTHER_APP_START_MS) { recorder.starts.first() } }
                    start()
                    first.await() == true
                }
            if (!ok) {
                recorder.unprepare()
                eventChannel.send(EditorEvent.OtherApp(OtherAppNote.FAILED, 0))
            }
            return ok
        }

        /**
         * Record from another app from [atMs] onto voice row [row]: true when Android's screen-share question may be
         * shown now; false (and said) when there is no video left there, or a session is on already.
         */
        fun prepareOtherApp(
            row: TrackId?,
            atMs: Long,
        ): Boolean {
            val recorder = otherApp ?: return false
            if (recorder.active || voice.active) return false
            engine.pause()
            val endMs = engine.schedule?.durationUs?.div(1000) ?: return false
            val start = atMs.coerceIn(0, endMs)
            if (OtherAppTake.nextStart(start, start, endMs) == null) {
                viewModelScope.launch { eventChannel.send(EditorEvent.OtherApp(OtherAppNote.NO_ROOM, 0)) }
                return false
            }
            val target = OtherAppTarget(projectId, row, start)
            recorder.prepare(target)
            otherAppPlacement?.started(target)
            return true
        }

        /** The user said no to Android's screen-share question. */
        fun otherAppDeclined() {
            otherApp?.unprepare()
        }

        /** Whether a voice choice was saved with the screen (a rotation or a process death), before it is written again below. */
        private val voiceRestored = savedState.contains(KEY_VOICE)

        /** The voice choice (cm-voice-choice): the voice and language picked, the voice pack, and the voice jobs. */
        val voices =
            VoiceChoiceController(
                viewModelScope,
                voiceTools,
                projectId,
                project = { session.current },
                edit = { change -> edit(change = change) },
                onNote = { note -> viewModelScope.launch { eventChannel.send(EditorEvent.Voice(note)) } },
                onCheckWords = { id -> viewModelScope.launch { eventChannel.send(EditorEvent.CheckWords(id)) } },
                onInserted = { id -> viewModelScope.launch { eventChannel.send(EditorEvent.Inserted(id)) } },
                downloads = packDownloads,
                // Read at launch, so known by now; until it is, the sheet shows no voice.
                changeVoice = voiceChange.peek(),
                others = voiceSources.list,
                // The language and voice the user picks stay with the video (cm-voice-pick-sheet): not an undo step.
                onPicked = { pick -> keepVoicePick(pick) },
            ).also { c ->
                c.restore(
                    VoiceChoice.fromId(savedState.get<String>(KEY_VOICE)),
                    SpokenLanguage.fromId(savedState.get<String>(KEY_VOICE_LANGUAGE)),
                )
                // A voice still waiting for the phone's voices to be listed is what is kept meanwhile.
                viewModelScope.launch {
                    combine(c.choice, c.restoring) { chosen, waiting -> waiting ?: chosen }.collect {
                        savedState[KEY_VOICE] =
                            it.id
                    }
                }
                viewModelScope.launch { c.language.collect { savedState[KEY_VOICE_LANGUAGE] = it.id } }
                // The Hindi speech recognition picked in the dialog (cm-hindi-hd-choice), for this editor's next dialogs too.
                c.restoreHindiPick(HindiModel.entries.firstOrNull { it.name == savedState.get<String>(KEY_PACK_HINDI) })
                // The pack dialog survives the app being stopped while the user downloads.
                savedState
                    .get<Boolean>(
                        KEY_PACK_STEPS,
                    )?.let {
                        c.restorePackAsk(
                            it,
                            SpokenLanguage.fromId(savedState.get<String>(KEY_PACK_SPEECH)),
                            VoiceChoice.fromId(savedState.get<String>(KEY_PACK_VOICE)),
                        )
                    }
                viewModelScope.launch {
                    c.packAsk.collect {
                        savedState[KEY_PACK_STEPS] = it?.steps
                        savedState[KEY_PACK_SPEECH] = it?.speech?.id
                        savedState[KEY_PACK_VOICE] = it?.voice?.id
                    }
                }
                viewModelScope.launch { c.hindiPick.collect { savedState[KEY_PACK_HINDI] = it?.name } }
                // Settings opens over the editor: a change there reaches the sheet as soon as it is back.
                viewModelScope.launch { voiceChange.on.collect(c::setChangeVoice) }
            }

        /** Records a voice from [atMs] onto voice row [row] (or the first free one). The microphone permission is granted. */
        fun recordVoice(
            row: TrackId?,
            atMs: Long,
        ) = voice.start(row, atMs)

        /** Stop: what was recorded goes on the timeline. */
        fun stopRecording() = voice.stop()

        /** Pause voice (cm-record-pauses): the microphone stops, the video plays on. */
        fun pauseVoice() = voice.pauseVoice()

        /** Resume voice: a new voice item from where the video is then. */
        fun resumeVoice() = voice.resumeVoice()

        /** Pause both: the microphone and the video stop. */
        fun pauseBoth() = voice.pauseBoth()

        /** Resume after Pause both: the same voice item carries on, lined up. */
        fun resumeBoth() = voice.resume()

        /** Cancel: nothing is kept. */
        fun cancelRecording() = voice.cancel()

        /** The notes the editor shows once on arrival: items that could not be added, "We brought back your last video". */
        var arrivalNotes: ArrivalNotes? =
            if (savedState.get<Boolean>(KEY_NOTES_SHOWN) == true) {
                null
            } else {
                ArrivalNotes(
                    skipped = savedState.get<Int>(Routes.ARG_SKIPPED) ?: 0,
                    broughtBack = savedState.get<Boolean>(Routes.ARG_BROUGHT_BACK) ?: false,
                )
            }
            private set

        /** The notes are shown once: not again after a rotation (this view model lives on) or a process death. */
        fun notesShown() {
            arrivalNotes = null
            savedState[KEY_NOTES_SHOWN] = true
        }

        var resolver: MediaResolver? = null
            private set
        private var media: ProjectMediaSet? = null
        private var firstLoad = true

        /** The project the preview was last worked out for. */
        private var lastLoaded: Project? = null
        private var loadedFiles: Map<PresetSlot, File?>? = null
        private var access: MediaAccessState? = null

        /**
         * A frame's own sound (cm-frame-audio), by file: whether it has a sound track (a quick look, which
         * decides whether the frame offers Volume and Lower for talk), and its loudness once measured (which
         * decides whether its sound plays, and how loud). A measured loudness is also kept on the frame itself
         * ([OverlayClip.soundLufs]), so a frame is measured once, and the export reads the same value; this map
         * only covers an undo back to before it was kept. A file that could not be read is left out, so it is
         * looked at again. Declared before `init`, which may load the project at once.
         */
        private val frameHasSound = mutableMapOf<MediaRef, Boolean>()

        /** The preset's frame files that could not be read this visit: looked at again on [refresh] only. */
        private val presetSoundUnread = mutableSetOf<MediaRef>()

        /**
         * Whether each video that would lower music has a sound track, by file ([SoundTracks], the export's
         * own reading): one without lowers no music or frame sound. Unknown (not read yet, or unreadable) lowers
         * them as before; an unreadable file is not kept, so it is read again. Declared before `init`.
         */
        private var videoHasSound: Map<MediaRef, Boolean> = emptyMap()

        /** What the editor knows of each file's sound: its videos', and its frames' (cm-frame-item-controls). */
        private val soundPresence = SoundPresence { videoHasSound[it] ?: frameHasSound[it] }
        private val frameLoudness = mutableMapOf<MediaRef, Double>()

        /**
         * The photos and videos whose shape [lookAtPictures] has read, is reading, or could not read this visit
         * (cm-place-others); and how many times each slow one timed out. Declared before `init`.
         */
        private val pictureTried = mutableSetOf<MediaRef>()
        private val pictureTimeouts = mutableMapOf<MediaRef, Int>()
        private val pictureReading = mutableSetOf<MediaRef>()
        private var measuring: Job? = null

        /**
         * One load at a time: refresh() and the project's own updates never overlap. Declared
         * before `init`: the loader starts there and, when the project is already open, calls
         * load() before the constructor returns.
         */
        private val loading = Mutex()

        /** Where the preview plays from once it has the video just edited ([previewFrom]), or null; read by load(), so above `init`. */
        private var pendingPreviewUs: Long? = null
        private var previewFallback: Job? = null

        // Before the first init: its coroutine can reach suggestShape while the view model is still being made
        // (an open project is read without suspending), and these must exist by then.
        private val suggestion = MutableStateFlow<CanvasShape?>(null)

        /**
         * The shape the first-time question suggests (cm-aspect-ratio): the
         * one that suits the first photo or video, landscape until that is known.
         */
        val suggestedShape: StateFlow<CanvasShape?> = suggestion.asStateFlow()
        private var suggesting: Job? = null

        init {
            viewModelScope.launch {
                val opened = repository.open(projectId)
                if (opened !is OpenResult.Opened) {
                    uiState.update { it.copy(failed = true) }
                    return@launch
                }
                // Recordings an earlier visit took off the timeline go now: no undo can bring them back.
                val first = opened.project
                // A new recording starts in the preset's default voice, unless the screen kept the user's choice.
                // With Change voice off it is only kept, for the switch turned on over the editor (cm-voice-toggle).
                // The language and voice picked in this video before win over the preset's (cm-voice-pick-sheet).
                voices.keepPresetVoice(first.defaultVoice, first.defaultVoiceLanguage)
                voices.keepProjectPick(first.voicePick)
                if (!voiceRestored) {
                    first.voicePick?.let(voices::restorePick) ?: voices.preselect(first.defaultVoice, first.defaultVoiceLanguage)
                }
                launch(Dispatchers.IO) { runCatching { recordings.sweepUnused(first) } }
                repository.open
                    .filterNotNull()
                    .filter { it.id == projectId }
                    .distinctUntilChanged()
                    .collect {
                        session.adopt(it)
                        load(it)
                    }
            }
            // The playhead goes into the saved state, for a process death.
            viewModelScope.launch {
                while (isActive) {
                    delay(SAVE_POSITION_MS)
                    if (engine.schedule != null) {
                        savedState[KEY_POSITION] = engine.positionUs
                        // A recording is not brought back after a process death: neither is its playing.
                        savedState[KEY_PLAYING] = engine.isPlaying && !voice.active
                    }
                }
            }
        }

        /** Re-reads the preset files and the media: after the repair screen, or when access changed. */
        fun refresh(access: MediaAccessState) {
            this.access = access
            // A frame that looked silent may be readable now (access granted, a file put back): look again.
            frameHasSound.entries.removeAll { !it.value }
            presetSoundUnread.clear()
            // A photo or video whose shape could not be read may be readable now: look again (cm-place-others).
            pictureTried.retainAll(uiState.value.pictureAspects.keys + pictureReading)
            pictureTimeouts.clear()
            // A preset part may have been bound to another file (the repair screen): read it again.
            videoHasSound = videoHasSound.filterKeys { it !is MediaRef.Preset }
            // Links picked before a process death are taken in again, once.
            if (!resumed) {
                resumed = true
                val purpose = savedState.get<String>(KEY_INTAKE_PURPOSE)?.let(IntakePurpose::decode)
                val uris = savedState.get<ArrayList<String>>(KEY_INTAKE_URIS)
                if (purpose != null && uris != null && intake.state.value == IntakeState.Idle) {
                    intakePurpose = purpose
                    intake.start(projectId, uris.map { it.toUri() }, access)
                }
            }
            val project = uiState.value.project ?: return
            // A reload while a voice is recorded would restart the picture under it.
            if (voice.active) return
            viewModelScope.launch { load(project) }
        }

        private var resumed = false
        private var intakePurpose: IntakePurpose? = null

        init {
            viewModelScope.launch {
                intake.state.collect { state ->
                    when (state) {
                        is IntakeState.Done -> {
                            intake.consumed()
                            finishIntake(state.items)
                        }

                        IntakeState.Cancelled, IntakeState.AllowAllRequested -> {
                            intake.consumed()
                            clearIntake()
                        }

                        IntakeState.OutOfSpace -> {
                            intake.consumed()
                            clearIntake()
                            eventChannel.send(EditorEvent.OutOfSpace)
                        }

                        else -> {
                            Unit
                        }
                    }
                }
            }
        }

        /**
         * Applies [change] to the project as one undo step, or, with a
         * [mergeKey], as part of the step the last edit with that key made.
         * False when it was refused (nothing changes).
         */
        fun edit(
            mergeKey: String? = null,
            change: Project.() -> Project,
        ): Boolean {
            if (deleting) return false
            val result = session.edit(mergeKey, change)
            val applied = result == EditResult.Applied
            if (applied) session.current?.let(::write)
            // The bar only offers edits that apply; one that is refused all the same is said, never silent.
            if (result is EditResult.Refused) viewModelScope.launch { eventChannel.send(EditorEvent.CantDoThat) }
            publishHistory()
            return applied
        }

        /** Keeps the language and voice the user picked with the video, without an undo step (cm-voice-pick-sheet). */
        private fun keepVoicePick(pick: VoicePick) {
            if (deleting || session.current?.voicePick == pick) return
            session.settle { copy(voicePick = pick) }?.let(::write)
        }

        fun undo() {
            if (deleting) return
            session.undo()?.let(::write)
            publishHistory()
        }

        private fun suggestShape(project: Project) {
            if (!project.askShape || suggesting != null) return
            val first = project.mainClips.firstOrNull { it is PhotoClip || it is VideoClip } as? MediaClip
            suggesting =
                viewModelScope.launch {
                    // A provider that hangs costs only the suggestion: the question then starts on landscape.
                    val size =
                        first?.let {
                            withTimeoutOrNull(
                                SUGGEST_TIMEOUT_MS,
                            ) { probe.shownSize(projectId, it.media, isPhoto = it is PhotoClip) }
                        }
                    // A quarter turn the user gave the item counts too.
                    val shown = size?.let { (w, h) -> if (first.rotation.degrees % 180 != 0) h to w else w to h }
                    suggestion.value = shown?.let { (w, h) -> CanvasShape.suiting(w, h) } ?: CanvasShape.LANDSCAPE
                }
        }

        /** The first-time choice of shape for a video made without a preset: not an undo step, and never asked again. */
        fun chooseFirstShape(shape: CanvasShape) {
            session.settle { chooseShape(shape) }?.let(::write)
            publishHistory()
        }

        /** "Video shape": the video becomes [shape], as one undo step (cm-aspect-ratio). */
        fun changeShape(shape: CanvasShape): Boolean {
            val frameShape = uiState.value.project?.let { frameShapeOf(it, uiState.value.preset) }
            return edit { setShape(shape, frameShape) }
        }

        /** Ends a run of merged edits (the caption editor closed with Done). */
        fun endMerge() = session.endMerge()

        /** Ends the run of edits made with [mergeKey] only (a panel's visit, cm-pip-touch). */
        fun endMerge(mergeKey: String) = session.endMerge(mergeKey)

        /** Takes back the run of edits made with [mergeKey] (the caption editor's Cancel). */
        fun revertMerge(mergeKey: String): Boolean {
            val before = session.revertMerge(mergeKey)
            before?.let(::write)
            publishHistory()
            return before != null
        }

        fun redo() {
            if (deleting) return
            session.redo()?.let(::write)
            publishHistory()
        }

        /**
         * Writes [next] and shows it at once: the timeline must not wait for the
         * autosave round trip (an item just put in is selected straight away,
         * and a selection is dropped only when its item is really gone). The
         * preview's schedule follows when the repository hands the project back.
         */
        private fun write(next: Project) {
            // Being deleted: nothing may write it back.
            if (deleting) return
            uiState.update { it.copy(project = next) }
            // Refused only when the video is no longer open (Back in flight): say it was not kept.
            if (!repository.update { next }) viewModelScope.launch { eventChannel.send(EditorEvent.NotSaved) }
        }

        private fun publishHistory() {
            uiState.update { it.copy(canUndo = session.canUndo, canRedo = session.canRedo) }
            // A voice failure for an item an undo or a delete took away is no longer shown (cm-voice-progress).
            voices.forgetGone()
        }

        /** A text or colour card at a "+" (section 11.6), 3 s long. */
        fun insertCard(
            anchor: ClipId,
            side: Side,
            text: String?,
            color: ArgbColor,
        ) {
            val card = CardClip(RandomIds.clipId(), Limits.DEFAULT_CARD_MS, color, text)
            if (edit { insertAt(main.id, anchor, side, card).withEffectDefaultsFor(listOf(card.id)) }) {
                viewModelScope.launch { eventChannel.send(EditorEvent.Inserted(card.id)) }
            }
        }

        /** Takes in [uris] picked in the gallery for [purpose]. Nothing picked does nothing. */
        fun takeIn(
            purpose: IntakePurpose,
            uris: List<Uri>,
            access: MediaAccessState,
        ) {
            if (uris.isEmpty()) return
            intakePurpose = purpose
            savedState[KEY_INTAKE_PURPOSE] = purpose.encode()
            savedState[KEY_INTAKE_URIS] = ArrayList(uris.map { it.toString() })
            intake.start(projectId, uris, access)
        }

        private fun clearIntake() {
            intakePurpose = null
            savedState.remove<String>(KEY_INTAKE_PURPOSE)
            savedState.remove<ArrayList<String>>(KEY_INTAKE_URIS)
        }

        private suspend fun finishIntake(items: List<IntakeItem>) {
            val purpose = intakePurpose
            val project = session.current
            clearIntake()
            if (purpose == null || project == null) return
            val timedRow =
                when (purpose) {
                    is IntakePurpose.Insert -> project.trackOf(purpose.anchor)?.takeIf { it.type.isTimed }
                    is IntakePurpose.AddToRow -> project.track(purpose.trackId)
                    is IntakePurpose.FrameFrom -> project.track(purpose.trackId)
                    else -> null
                }
            when {
                purpose is IntakePurpose.ReplacePart -> {
                    replacePart(purpose.clipId, items.firstOrNull(), project)
                }

                purpose is IntakePurpose.ReplaceTimed -> {
                    replaceTimed(purpose.clipId, items.firstOrNull(), project)
                }

                timedRow != null -> {
                    placeOnRow(purpose, timedRow, items, project)
                }

                purpose is IntakePurpose.AddToRow || purpose is IntakePurpose.FrameFrom -> {
                    // The row went away while the files were being taken in.
                    Unit
                }

                else -> {
                    val made = newMainItems(projectId, items, project.photoDurationMs, project.defaultFit, probe)
                    if (made.skipped > 0) eventChannel.send(EditorEvent.Skipped(made.skipped))
                    val clips = made.clips
                    if (clips.isEmpty()) return
                    val applied =
                        when (purpose) {
                            IntakePurpose.Add -> {
                                edit { addToMain(clips).withEffectDefaultsFor(clips.map { it.id }) }
                            }

                            is IntakePurpose.Insert -> {
                                edit {
                                    var p = this
                                    var anchor = purpose.anchor
                                    var side = purpose.side
                                    for (c in clips) {
                                        p = p.insertAt(p.main.id, anchor, side, c)
                                        anchor = c.id
                                        side = Side.AFTER
                                    }
                                    p.withEffectDefaultsFor(clips.map { it.id })
                                }
                            }

                            is IntakePurpose.Replace -> {
                                edit { replaceMainItem(purpose.clipId, clips.first()) }
                            }
                        }
                    if (applied) {
                        val first = if (purpose is IntakePurpose.Replace) purpose.clipId else clips.first().id
                        eventChannel.send(EditorEvent.Inserted(first))
                    }
                }
            }
        }

        /**
         * Picked files going on a row other than MAIN (section 11.6): at a "+"
         * (before or after its item, in order) or by "Add here" (at the
         * playhead, then one after another). Where that is taken, the model
         * puts an item on the highest free row of its kind, or a new one. A
         * file that is not what the row holds is left out and said.
         */
        private suspend fun placeOnRow(
            purpose: IntakePurpose,
            row: Track,
            items: List<IntakeItem>,
            project: Project,
        ) {
            val (clips, skipped) = timedClips(row, items, project)
            if (clips.isEmpty()) {
                eventChannel.send(
                    if (row.type == TrackType.VISUAL) EditorEvent.Skipped(skipped) else EditorEvent.WrongFile(wantedFor(row)),
                )
                return
            }
            // A frame from a frame row's "+" takes one file: any more picked are left out, and said.
            val extra = if (purpose is IntakePurpose.FrameFrom) clips.size - 1 else 0
            if (skipped + extra > 0) eventChannel.send(EditorEvent.Skipped(skipped + extra))
            val applied =
                edit {
                    var p = this
                    when (purpose) {
                        is IntakePurpose.Insert -> {
                            // Before an item they go in backwards, each just before the last one placed, so they keep their order.
                            val ordered = if (purpose.side == Side.BEFORE) clips.reversed() else clips
                            var anchor = purpose.anchor
                            for (c in ordered) {
                                p = p.insertAt(requireNotNull(p.trackOf(anchor)).id, anchor, purpose.side, c)
                                anchor = c.id
                            }
                        }

                        is IntakePurpose.FrameFrom -> {
                            // One frame: the first picked (the others are said to be left out); the frame under the
                            // cursor, if any, hands over to it.
                            val frame = clips.first() as? OverlayClip
                            if (frame != null &&
                                row.type == TrackType.OVERLAY
                            ) {
                                p = p.addFrameFrom(row.id, frame, purpose.atMs, purpose.takeOver)
                            }
                        }

                        is IntakePurpose.AddToRow -> {
                            p = p.addToTrack(row.id, clips.first(), purpose.atMs)
                            var anchor = clips.first().id
                            for (c in clips.drop(1)) {
                                p = p.insertAt(requireNotNull(p.trackOf(anchor)).id, anchor, Side.AFTER, c)
                                anchor = c.id
                            }
                        }

                        else -> {
                            Unit
                        }
                    }
                    p
                }
            if (applied) {
                val first = if (purpose is IntakePurpose.Insert && purpose.side == Side.BEFORE) clips.last() else clips.first()
                eventChannel.send(EditorEvent.Inserted(first.id))
            }
        }

        private fun wantedFor(row: Track): WantedFile =
            when (row.type) {
                TrackType.OVERLAY -> WantedFile.OVERLAY
                TrackType.AUDIO -> WantedFile.MUSIC
                else -> WantedFile.PHOTO_OR_VIDEO
            }

        /** The items a row of [row]'s kind can hold from [items], and how many were left out. */
        private suspend fun timedClips(
            row: Track,
            items: List<IntakeItem>,
            project: Project,
        ): Pair<List<Clip>, Int> {
            if (row.type == TrackType.VISUAL) {
                val made = newMainItems(projectId, items, project.photoDurationMs, project.defaultFit, probe)
                val pips = made.clips.filterIsInstance<MediaClip>().map { it.withPip(PipPlacement.DEFAULT) }
                return pips to made.skipped + (made.clips.size - pips.size)
            }
            val out = mutableListOf<Clip>()
            for (item in items) {
                val ref = item.ref ?: continue
                val facts = probe.probe(projectId, ref, item.info?.mime) ?: continue
                val ms = facts.durationMs?.takeIf { it in Limits.MIN_CLIP_MS..Limits.MAX_MEDIA_MS } ?: continue
                out +=
                    when {
                        row.type == TrackType.AUDIO && facts.hasAudio -> {
                            AudioClip(RandomIds.clipId(), ref, startMs = 0, durationMs = ms, sourceDurationMs = ms)
                        }

                        row.type == TrackType.OVERLAY && facts.hasVideo && !facts.isImage -> {
                            OverlayClip(RandomIds.clipId(), ref, 0, ms, ms, key = overlayKey(), repeat = false)
                        }

                        else -> {
                            continue
                        }
                    }
            }
            return out to items.size - out.size
        }

        /** An extra overlay is keyed like the preset's frame, or by the usual green without a preset. */
        private fun overlayKey(): KeySpec =
            uiState.value.preset
                ?.frame
                ?.key ?: KeySpec(DEFAULT_KEY_GREEN, FrameSpec.DEFAULT_TOLERANCE, FrameSpec.DEFAULT_SOFTNESS)

        private suspend fun replacePart(
            clipId: ClipId,
            item: IntakeItem?,
            project: Project,
        ) {
            // The intro or a video ending on MAIN, or the closing message (a spoken ending, cm-ending-audio).
            val wantSound = project.closingMessage()?.id == clipId
            if (!wantSound && project.mainClips.none { it.id == clipId }) return
            val ref = item?.ref
            val facts = ref?.let { probe.probe(projectId, it, item.info?.mime) }
            val ms = facts?.durationMs
            val fits = facts != null && (if (wantSound) facts.hasAudio else facts.hasVideo)
            if (ref == null || !fits || ms == null || ms !in Limits.MIN_CLIP_MS..Limits.MAX_MEDIA_MS) {
                eventChannel.send(EditorEvent.WrongFile(if (wantSound) WantedFile.SOUND else WantedFile.VIDEO))
                return
            }
            edit { replacePresetPart(clipId, ref, ms) }
        }

        /**
         * Replace on music, a sound or a picture-in-picture photo or video (cm-music-access): the picked file takes
         * the item's place and keeps its settings ([replaceSound], [replacePipItem]). A file of the wrong kind is said.
         */
        private suspend fun replaceTimed(
            clipId: ClipId,
            item: IntakeItem?,
            project: Project,
        ) {
            val clip = project.clip(clipId) ?: return
            val ref = item?.ref
            if (clip is AudioClip) {
                val facts = ref?.let { probe.probe(projectId, it, item.info?.mime) }
                val ms = facts?.durationMs?.takeIf { facts.hasAudio && it in Limits.MIN_CLIP_MS..Limits.MAX_MEDIA_MS }
                if (ref == null || ms == null) {
                    eventChannel.send(EditorEvent.WrongFile(WantedFile.MUSIC))
                    return
                }
                if (edit { replaceSound(clipId, ref, ms) }) eventChannel.send(EditorEvent.Inserted(clipId))
                return
            }
            if (clip is OverlayClip) {
                // A frame takes another video (cm-frame-item-controls), keeping its settings ([replaceFrame]).
                val facts = ref?.let { probe.probe(projectId, it, item.info?.mime) }
                val ms = facts?.durationMs?.takeIf { facts.hasVideo && !facts.isImage && it in Limits.MIN_CLIP_MS..Limits.MAX_MEDIA_MS }
                if (ref == null || ms == null) {
                    eventChannel.send(EditorEvent.WrongFile(WantedFile.OVERLAY))
                    return
                }
                if (edit { replaceFrame(clipId, ref, ms) }) eventChannel.send(EditorEvent.Inserted(clipId))
                return
            }
            if (clip !is MediaClip) return
            val made = newMainItems(projectId, listOfNotNull(item), project.photoDurationMs, project.defaultFit, probe)
            val replacement = made.clips.firstOrNull() as? MediaClip
            if (replacement == null) {
                eventChannel.send(EditorEvent.WrongFile(WantedFile.PHOTO_OR_VIDEO))
                return
            }
            if (edit { replacePipItem(clipId, replacement) }) eventChannel.send(EditorEvent.Inserted(clipId))
        }

        /** What Play plays for the intro or the ending (a spoken one is the closing message): its file, or null when it can't be opened. */
        fun playable(clipId: ClipId): Uri? {
            val project = session.current ?: return null
            val ref =
                when (val clip = project.mainClips.firstOrNull { it.id == clipId }) {
                    is IntroClip -> clip.media
                    is EndingClip -> clip.media
                    else -> project.closingMessage()?.takeIf { it.id == clipId }?.media ?: return null
                }
            return runCatching { resolver?.resolve(ref) }.getOrNull()
        }

        /** A picture of frame [clip]'s video at [atUs] (cm-frame-area), decoded with its own colour matrix. */
        suspend fun frameStill(
            clip: OverlayClip,
            atUs: Long,
        ): FrameSample? {
            val uri = runCatching { resolver?.resolve(clip.media) }.getOrNull() ?: return null
            return frameStills.still(uri, atUs.coerceIn(0, clip.sourceDurationMs * 1000), FRAME_LOOK_STILL_WIDTH)
        }

        /** Whether [clipId] is a frame on a frame row: one just added asks for its look. */
        fun isFrame(clipId: ClipId): Boolean = session.current?.clip(clipId) is OverlayClip

        /** Whether Play for [clipId] plays sound only (a spoken ending: the closing message). */
        fun isSoundPart(clipId: ClipId): Boolean = session.current?.closingMessage()?.id == clipId

        /** [media]'s levels if already read (cm-audio-waveform); never waits. */
        fun cachedWaveform(media: MediaRef): Peaks? = waves[media]

        /**
         * [media]'s levels for its waveform (cm-audio-waveform), read from the phone's cache or worked out once,
         * off the main thread; null when the file can't be read.
         */
        suspend fun waveform(media: MediaRef): Peaks? {
            val r = loadedResolver.filterNotNull().first()
            // Not runCatching: a cancellation (the item scrolled away) must cancel, not read as a file that is gone.
            val uri =
                try {
                    withContext(Dispatchers.IO) { r.resolve(media) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Gone, refused, or a path that can't be resolved: no waveform, never a crash.
                    null
                }
            val peaks = uri?.let { waveforms.peaks(it) }
            if (peaks != null) waves[media] = peaks else waves.remove(media)
            return peaks
        }

        /** A picture for a thumbnail strip: [clip] at [sourceMs] of its file. */
        suspend fun stripFrame(
            clip: MainClip,
            sourceMs: Long,
        ): Bitmap? = frameOf(strips, clip, sourceMs)

        /** A picture for the Trim or Split panel's preview: [clip] at [sourceMs] of its file, at the box's size. */
        suspend fun panelFrame(
            clip: MainClip,
            sourceMs: Long,
        ): Bitmap? = frameOf(panelStills, clip, sourceMs)

        private suspend fun frameOf(
            loader: StillLoader,
            clip: MainClip,
            sourceMs: Long,
        ): Bitmap? {
            val r = resolver ?: return null
            val source =
                when (clip) {
                    is PhotoClip -> Source.Photo(clip.media)
                    is VideoClip -> Source.VideoFrame(clip.media, sourceMs * 1000)
                    is IntroClip -> Source.VideoFrame(clip.media, sourceMs * 1000)
                    is EndingClip -> Source.VideoFrame(clip.media, sourceMs * 1000)
                    else -> return null
                }
            return loader.load(source, r)
        }

        private suspend fun load(project: Project) = loading.withLock { loadNow(project) }

        /** The preset's loudness table, with the frames measured here. */
        private fun loudnessFor(set: ProjectMediaSet) = LoudnessTable { set.loudness.lufs(it) ?: frameLoudness[it] }

        /** Every frame, the preset's too: each plays its own sound (cm-frame-audio, cm-frame-item-controls). */
        private fun userFrames(project: Project): List<OverlayClip> =
            project.tracks
                .filter { it.type == TrackType.OVERLAY }
                .flatMap { it.clips.filterIsInstance<OverlayClip>() }

        /**
         * Looks, once per file, whether each video that would lower music has a sound track, and keeps the answer
         * on the user's videos (no undo step), so a video is looked at once. Videos added from the gallery have it
         * already; this covers older ones and the preset's intro and ending.
         */
        private suspend fun lookAtVideos(
            project: Project,
            set: ProjectMediaSet,
        ) {
            val refs = duckingMedia(project)
            if (refs.all { it in videoHasSound }) return
            videoHasSound =
                try {
                    soundTracks.read(refs, set.resolver, videoHasSound)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Unknown, so music is lowered as before; the load goes on.
                    videoHasSound
                }
            if (!voice.active) session.settle { withVideoSound(videoHasSound) }?.let(::write)
        }

        /**
         * Reads, in the background, the shape of each MAIN photo and video not read yet (cm-place-others), for the
         * preview's touch layer. One that is slow to read is asked again on the next load, up to [PICTURE_TRIES] times;
         * one that can't be read is asked again on [refresh] only (access changed, or the editor came back), so a
         * missing file is not opened again on every edit. Until it is read, a drag on it takes it to fill its window.
         */
        private fun lookAtPictures(project: Project) {
            val wanted =
                project.mainClips
                    .filter { it is PhotoClip || it is VideoClip }
                    .map { it as MediaClip }
                    .filter { it.media !in pictureTried }
                    .distinctBy { it.media }
            if (wanted.isEmpty()) return
            pictureTried += wanted.map { it.media }
            pictureReading += wanted.map { it.media }
            viewModelScope.launch {
                for (clip in wanted) {
                    val read =
                        withTimeoutOrNull(
                            SUGGEST_TIMEOUT_MS,
                        ) { listOf(probe.shownSize(projectId, clip.media, isPhoto = clip is PhotoClip)) }
                    // Read (or given up on): a refresh from now on may ask for it again.
                    pictureReading -= clip.media
                    if (read == null) {
                        // Slow this time: asked again on the next load, a few times.
                        val timeouts = (pictureTimeouts[clip.media] ?: 0) + 1
                        pictureTimeouts[clip.media] = timeouts
                        if (timeouts < PICTURE_TRIES) pictureTried -= clip.media
                        continue
                    }
                    // Not readable now: kept as tried until [refresh].
                    val (w, h) = read.single()?.takeIf { (w, h) -> w > 0 && h > 0 } ?: continue
                    uiState.update { it.copy(pictureAspects = it.pictureAspects + (clip.media to w.toDouble() / h)) }
                }
            }
        }

        /**
         * Looks, quickly, whether each frame's file has a sound track; and returns the frames that have one. The
         * preset's own frame file has sound when its loudness was measured as it was bound, else it is looked at
         * through the resolver, as the intro is (cm-frame-item-controls). An older project that keeps its frame music
         * row plays the preset frame's sound there, so the preset frame's own sound controls stay hidden.
         */
        private suspend fun framesWithSound(
            project: Project,
            set: ProjectMediaSet,
        ): Set<MediaRef> {
            val frames = userFrames(project)
            for (ref in frames.filter { it.soundLufs == null }.map { it.media }.distinct()) {
                if (ref in frameHasSound || ref in frameLoudness) continue
                if (ref is MediaRef.Preset) {
                    if (ref in presetSoundUnread) continue
                    // A read that fails is not kept as an answer: it is tried again on refresh.
                    val known = if (set.loudness.lufs(ref) != null) true else presetFrameHasSound(ref, set)
                    if (known == null) {
                        presetSoundUnread += ref
                        continue
                    }
                    frameHasSound[ref] = known
                    continue
                }
                probe.probe(projectId, ref, null)?.let { frameHasSound[ref] = it.hasAudio }
            }
            // The file an older project's frame music row still plays: its frame's own sound stays off.
            val musicFiles =
                project.tracks
                    .filter { it.presetRole == PresetRole.FRAME_MUSIC }
                    .flatMap { t -> t.clips.filterIsInstance<AudioClip>().map { it.media } }
                    .toSet()
            return frames
                .filter { it.soundLufs != null || it.media in frameLoudness || frameHasSound[it.media] == true }
                .mapTo(mutableSetOf()) { it.media }
                .apply { removeAll(musicFiles) }
        }

        /** Whether the preset's bound frame file has a sound track; null when it can't be read now. */
        private suspend fun presetFrameHasSound(
            ref: MediaRef,
            set: ProjectMediaSet,
        ): Boolean? =
            try {
                soundTracks.read(listOf(ref), set.resolver, emptyMap())[ref]
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }

        /**
         * Measures, off the main thread, the loudness of each frame with sound that has none yet, and keeps it
         * on the frame (no undo step): the save that follows shows the preview again with its sound. Frames
         * added while it runs are measured before it ends; one that takes too long, or can't be read, is left
         * for the next visit.
         */
        private fun measureFrames(set: ProjectMediaSet) {
            if (measuring?.isActive == true) return
            measuring =
                viewModelScope.launch {
                    val tried = mutableSetOf<MediaRef>()
                    while (true) {
                        val project = session.current ?: uiState.value.project ?: return@launch
                        val ref =
                            userFrames(project)
                                .firstOrNull {
                                    // The preset's own frame was measured when it was bound: never again here.
                                    it.soundLufs == null && it.media !in frameLoudness && it.media !in tried &&
                                        set.loudness.lufs(it.media) == null && frameHasSound[it.media] == true
                                }?.media ?: return@launch
                        tried += ref
                        val uri = runCatching { set.resolver.resolve(ref) }.getOrNull() ?: continue
                        val lufs = withTimeoutOrNull(MEASURE_TIMEOUT_MS) { soundLoudness.lufs(uri) } ?: continue
                        frameLoudness[ref] = lufs
                        // Kept on the frame, unless a voice is being recorded: a save then would restart the picture under it.
                        if (!voice.active) session.settle { withFrameLoudness(ref, lufs) }?.let(::write)
                    }
                }
        }

        private suspend fun loadNow(project: Project) {
            suggestShape(project)
            // Only captions changed (a word typed, a colour picked, the box dragged), or where a picture in
            // picture is (dragged, pinched, a corner or size chosen: cm-pip-touch): the files and the
            // media's state are as they were, so the new schedule is worked out straight away, without
            // looking anything up, and the players carry on.
            val cached = media
            val last = lastLoaded
            // (The same project again is a refresh, which must look the files up: never this way.)
            if (!firstLoad && cached != null && last != null && project != last && project.withoutDrawing() == last.withoutDrawing()) {
                val quick =
                    runCatching {
                        PreviewSchedule.of(
                            RenderPlanBuilder(cached.preset, loudnessFor(cached), soundPresence).build(project, shortSide = PREVIEW_HEIGHT),
                        )
                    }.getOrNull()
                if (quick != null && engine.updateDrawing(quick)) {
                    lastLoaded = project
                    uiState.update { it.copy(project = session.current ?: project, schedule = quick) }
                    // A picker asked to play the change (a caption's animation): play it now.
                    pendingPreviewUs?.let { at ->
                        pendingPreviewUs = null
                        previewFallback?.cancel()
                        engine.seekTo(at)
                        engine.play()
                    }
                    return
                }
            }
            lastLoaded = project
            val set = projectMedia.forProject(project)
            media = set
            resolver = set.resolver
            loadedResolver.value = set.resolver
            val withSound = framesWithSound(project, set)
            lookAtVideos(project, set)
            lookAtPictures(project)
            val table = loudnessFor(set)
            val schedule =
                runCatching {
                    PreviewSchedule.of(
                        RenderPlanBuilder(set.preset, table, soundPresence).build(project, shortSide = PREVIEW_HEIGHT),
                    )
                }.getOrNull()
            val missing = access?.let { mediaAccess.missing(project, it) }.orEmpty()
            measureFrames(set)
            uiState.update {
                it.copy(
                    framesWithSound = withSound,
                    // An edit made while the files were being looked up is newer than [project]: keep it.
                    project = session.current ?: project,
                    preset = set.preset,
                    presetNeedsRepair = set.presetStatus?.needsRepair?.isNotEmpty() == true,
                    missing = missing,
                    noAccess = noAccessNote(session.current ?: project, missing, access),
                    schedule = schedule,
                )
            }
            if (schedule == null) return
            // The same preview of the same files again (the screen came back): nothing to reload.
            // A repaired preset file is a change even though the plan is the same.
            val files = set.presetStatus?.slots?.mapValues { (_, s) -> (s as? SlotStatus.Ready)?.binding?.file }
            if (!firstLoad && schedule == engine.schedule && files == loadedFiles) return
            // Only captions or picture-in-picture places changed: the players carry on as they are.
            if (!firstLoad && files == loadedFiles && engine.updateDrawing(schedule)) return
            loadedFiles = files
            val start: Long
            val play: Boolean
            val asked = pendingPreviewUs
            if (asked != null && !firstLoad) {
                pendingPreviewUs = null
                previewFallback?.cancel()
                start = asked
                play = true
            } else if (firstLoad) {
                firstLoad = false
                start = savedState.get<Long>(KEY_POSITION) ?: 0L
                play = savedState.get<Boolean>(KEY_PLAYING) ?: false
            } else {
                start = engine.positionUs
                play = engine.isPlaying
            }
            engine.load(schedule, set.resolver, start, play)
        }

        fun togglePlay() {
            if (!voice.active) engine.togglePlay()
        }

        /**
         * Plays the preview from [us] as soon as it has the edit just made (a
         * transition or animation chosen in a picker), so the change shows
         * straight away. If the edit changed nothing the preview reloads, it
         * plays from there a moment later all the same.
         */
        fun previewFrom(us: Long) {
            pendingPreviewUs = us
            previewFallback?.cancel()
            previewFallback =
                viewModelScope.launch {
                    delay(PREVIEW_FALLBACK_MS)
                    pendingPreviewUs?.let { at ->
                        pendingPreviewUs = null
                        engine.seekTo(at)
                        engine.play()
                    }
                }
        }

        /** Pauses; a voice being recorded is stopped and kept (the app went to the background). */
        fun pause() {
            if (voice.active) voice.stop(interrupted = true) else engine.pause()
        }

        fun seekTo(us: Long) {
            if (!voice.active) engine.seekTo(us)
        }

        /** Drops any intake in flight and its saved links (the screen is leaving). */
        override fun onCleared() {
            // The editor is going: a session for this video ends (a clip being recorded is still saved).
            otherApp?.let { if (it.targetsProject(projectId)) it.end() }
            voices.close()
            voice.release()
            intake.cancel()
            engine.release()
        }

        /**
         * True from Delete's confirmation until the editor has left (or the
         * delete failed): no edit, undo, redo or intake may write the video
         * back, and Back does not save it.
         */
        @Volatile
        private var deleting = false

        /**
         * More options > Delete video (cm-delete-project): asks first
         * ([DeletePrompt.ASK]), unless this video is being saved to the
         * gallery, which must end first ([DeletePrompt.BLOCKED]).
         */
        fun askDelete() {
            if (voice.active || deleting || uiState.value.project == null) return
            if (voiceBusy()) return
            engine.pause()
            viewModelScope.launch {
                settleOtherApp()
                val busy = withContext(Dispatchers.IO) { exports.of(projectId) }
                deleteChannel.send(if (busy) DeletePrompt.BLOCKED else DeletePrompt.ASK)
            }
        }

        /**
         * Deletes this video after the user confirmed, then leaves the editor
         * ([EditorEvent.Closed]). Only the project goes: its row, its own
         * folder of copies and recordings, and link permissions no other
         * video uses ([ProjectRepository.delete]); the videos already saved
         * to the gallery, the photos and videos it used and its preset's
         * files stay. Not an undo step: the dialog says it can't be brought
         * back. An export of it still waiting or running blocks it
         * ([DeletePrompt.BLOCKED]), checked again here; one asked for after
         * that check is stopped once the video is gone. Nothing happens until
         * the video has been opened here (a question brought back after a
         * process death waits for that), so a late open can never bring it back.
         */
        fun deleteProject() {
            if (voice.active || deleting || uiState.value.project == null) return
            if (voiceBusy()) return
            setDeleting(true)
            engine.pause()
            viewModelScope.launch {
                // A clip being saved writes into the video's folder: it is finished first.
                settleOtherApp()
                if (withContext(Dispatchers.IO) { exports.of(projectId) }) {
                    setDeleting(false)
                    deleteChannel.send(DeletePrompt.BLOCKED)
                    return@launch
                }
                // A copy in flight writes into the project's folder: it stops, and cleans up, first.
                intake.cancelAndJoin()
                clearIntake()
                if (!repository.delete(projectId)) {
                    setDeleting(false)
                    deleteChannel.send(DeletePrompt.FAILED)
                    return@launch
                }
                withContext(Dispatchers.IO) { exports.cancel(projectId) }
                eventChannel.send(EditorEvent.Closed)
            }
        }

        /**
         * A voice being made (cm-voice-choice) writes its file into the
         * video's own folder, so Delete waits for it, and says so.
         */
        private fun voiceBusy(): Boolean {
            if (voices.work.value == null) return false
            viewModelScope.launch { eventChannel.send(EditorEvent.Voice(VoiceNote.BUSY)) }
            return true
        }

        private fun setDeleting(value: Boolean) {
            deleting = value
            uiState.update { it.copy(deleting = value) }
        }

        /** Back: writes the project and leaves the editor. */
        fun close() {
            if (deleting) return
            // Back while recording stops the recording first; the next Back leaves.
            if (voice.active) {
                voice.stop()
                return
            }
            engine.pause()
            viewModelScope.launch {
                // The last clip recorded from another app is saved and placed before the video is written.
                settleOtherApp()
                val last = session.current
                val closed = repository.close()
                if (closed && last != null) launch(Dispatchers.IO) { runCatching { recordings.sweepUnused(last) } }
                eventChannel.send(if (closed) EditorEvent.Closed else EditorEvent.NotSaved)
            }
        }

        data class ArrivalNotes(
            val skipped: Int,
            val broughtBack: Boolean,
        )

        companion object {
            /** The preview's plan height; only bitmaps depend on it, the players play the files as they are. */
            const val PREVIEW_HEIGHT = 720

            /** How long the first-time shape question waits for the first item's size. */
            const val SUGGEST_TIMEOUT_MS = 3_000L

            /** How many times a photo's or video's shape that is slow to read is asked for in one visit (cm-place-others). */
            const val PICTURE_TRIES = 3

            /** How long Back or Delete waits for a clip from another app to be saved and placed. */
            const val OTHER_APP_SETTLE_MS = 8_000L

            /** How long the editor waits for a session to start after Android's question. */
            const val OTHER_APP_START_MS = 10_000L

            /** Longer than measuring the longest frame takes (the meter reads at most 10 minutes of sound). */
            const val MEASURE_TIMEOUT_MS = 60_000L

            /** How long [previewFrom] waits for the edited video before it plays what it has. */
            const val PREVIEW_FALLBACK_MS = 1_500L
            const val STRIP_SIDE = 160
            const val STRIP_CACHE = 96

            /** The panels' preview box is at most 200 dp wide: 600 px at xxhdpi, 800 at xxxhdpi. */
            const val PANEL_SIDE = 800
            const val KEY_INTAKE_PURPOSE = "editor_intake_purpose"
            const val KEY_INTAKE_URIS = "editor_intake_uris"
            const val SAVE_POSITION_MS = 500L
            const val KEY_POSITION = "editor_position_us"
            const val KEY_PLAYING = "editor_playing"
            const val KEY_NOTES_SHOWN = "editor_notes_shown"
            const val KEY_VOICE = "editor_voice"
            const val KEY_VOICE_LANGUAGE = "editor_voice_language"
            const val KEY_PACK_STEPS = "editor_voice_pack_steps"
            const val KEY_PACK_SPEECH = "editor_voice_pack_speech"
            const val KEY_PACK_VOICE = "editor_voice_pack_voice"
            const val KEY_PACK_HINDI = "editor_voice_pack_hindi"

            /** The green an extra overlay's window is keyed by when there is no preset frame to copy. */
            val DEFAULT_KEY_GREEN = ArgbColor(0xFF00D922)
        }
    }

/**
 * The project without its caption rows and with every picture in picture, photo, video and frame at one place
 * (cm-pip-touch, cm-place-others): what the preview's players depend on. The preview draws captions and places
 * those itself.
 */
internal fun Project.withoutDrawing(): Project {
    val text = tracks.filter { it.type == TrackType.TEXT }.map { it.id }.toSet()
    val unplaced = tracks.filterNot { it.id in text }.map { it.unplaced() }
    return copy(tracks = unplaced, stacking = stacking.filterNot { it in text })
}

/**
 * A row with every item at one place: each picture in picture in its corner, each photo and video unzoomed and each
 * frame where it usually is (cm-place-others).
 */
private fun Track.unplaced(): Track =
    copy(
        clips =
            clips.map {
                when (it) {
                    is MediaClip -> it.withPip(it.pip?.let { PipPlacement.DEFAULT }).withView(null)
                    is OverlayClip -> it.copy(place = null)
                    else -> it
                }
            },
    )
