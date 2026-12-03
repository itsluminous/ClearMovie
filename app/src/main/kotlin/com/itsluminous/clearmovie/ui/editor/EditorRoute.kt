package com.itsluminous.clearmovie.ui.editor

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.media.MediaAccessState
import com.itsluminous.clearmovie.data.preset.FrameSample
import com.itsluminous.clearmovie.data.voice.PackDownloadWatchers
import com.itsluminous.clearmovie.domain.model.ArgbColor
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.EndingClip
import com.itsluminous.clearmovie.domain.model.EndingKind
import com.itsluminous.clearmovie.domain.model.IntroClip
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.Side
import com.itsluminous.clearmovie.domain.model.TrackId
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.closingMessage
import com.itsluminous.clearmovie.domain.waveform.Peaks
import com.itsluminous.clearmovie.ui.components.KeepScreenOnWhile
import com.itsluminous.clearmovie.ui.components.PlayFileDialog
import com.itsluminous.clearmovie.ui.editor.timeline.InsertSide
import com.itsluminous.clearmovie.ui.editor.timeline.LocalWaveforms
import com.itsluminous.clearmovie.ui.editor.timeline.WaveformSource
import com.itsluminous.clearmovie.ui.editor.timeline.itemName
import com.itsluminous.clearmovie.ui.export.ExportBlock
import com.itsluminous.clearmovie.ui.export.ExportFlow
import com.itsluminous.clearmovie.ui.media.MediaIntakeDialogs
import com.itsluminous.clearmovie.ui.media.rememberMediaAccessController
import com.itsluminous.clearmovie.ui.preset.presetName
import kotlinx.coroutines.flow.first

/**
 * The editor wired to its view model, the layered preview and the gallery:
 * "+" and Add open the system photo picker for several items, Replace for
 * one (a video only for the intro, a sound file for a spoken ending), and
 * what comes back is taken in by the view model with the copy questions
 * shown here. The picker's answer arrives even after a rotation, and is
 * taken in once.
 */
@OptIn(UnstableApi::class)
@Composable
fun EditorRoute(
    onClosed: () -> Unit,
    onFixPreset: (PresetId) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenHelp: () -> Unit = {},
    atTop: Boolean = true,
    viewModel: EditorViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val preview by viewModel.engine.state.collectAsStateWithLifecycle()
    val intake by viewModel.intake.state.collectAsStateWithLifecycle()
    val recording by viewModel.recording.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val screen = rememberEditorScreenState()
    var exportInfo by rememberSaveable { mutableStateOf(false) }
    var shapeDialog by rememberSaveable { mutableStateOf(false) }
    var notSaved by rememberSaveable { mutableStateOf(false) }
    var outOfSpace by rememberSaveable { mutableStateOf(false) }
    var askingDelete by rememberSaveable { mutableStateOf(false) }
    var deleteBlocked by rememberSaveable { mutableStateOf(false) }
    var playingPart by rememberSaveable { mutableStateOf<String?>(null) }
    // Where the picker's answer goes; saved, as the answer can arrive after a rotation.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val resources = LocalResources.current
    // An open video means photo access was asked about already (or given in Settings): when Android won't show its
    // question, the state reads "refused for good" at once, so Allow all photos never taps into nothing.
    val access = rememberMediaAccessController(askedBefore = true, onAsked = {})

    fun taken(uris: List<Uri>) {
        val purpose = pending?.let(IntakePurpose::decode)
        pending = null
        if (purpose != null) viewModel.takeIn(purpose, uris, access.state)
    }
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { taken(it) }
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { taken(listOfNotNull(it)) }
    val pickSound = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { taken(listOfNotNull(it)) }

    fun pick(
        purpose: IntakePurpose,
        launch: () -> Unit,
    ) {
        viewModel.pause()
        pending = purpose.encode()
        if (runCatching(launch).isFailure) {
            pending = null
            screen.panel = null
        }
    }

    // Music, voice and overlay videos come from Files: several at once, as photos and videos do from the gallery.
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { taken(it) }

    /** Opens what a row of [type] takes things from: the gallery, or Files for sounds and overlay videos. */
    fun pickFor(
        type: TrackType?,
        purpose: IntakePurpose,
    ) = pick(purpose) {
        when (type) {
            TrackType.AUDIO -> pickFiles.launch(arrayOf("audio/*"))
            TrackType.OVERLAY -> pickFiles.launch(arrayOf("video/*"))
            else -> pickMany.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel) {
        viewModel.events.collect {
            when (it) {
                EditorEvent.Closed -> {
                    onClosed()
                }

                EditorEvent.NotSaved -> {
                    notSaved = true
                }

                is EditorEvent.Inserted -> {
                    screen.selectedRow = null
                    screen.selected = it.first
                    // A frame just added asks once which colour to remove and where photos go (cm-frame-area).
                    screen.panel = if (viewModel.isFrame(it.first)) OpenPanel(Panel.FRAME_COLOUR, it.first) else null
                }

                is EditorEvent.Skipped -> {
                    snackbar.showSnackbar(resources.getQuantityString(R.plurals.pick_skipped, it.count, it.count))
                }

                is EditorEvent.WrongFile -> {
                    snackbar.showSnackbar(
                        resources.getString(
                            when (it.wanted) {
                                WantedFile.PHOTO_OR_VIDEO -> R.string.editor_wrong_photo_video
                                WantedFile.VIDEO -> R.string.editor_wrong_video
                                WantedFile.SOUND -> R.string.editor_wrong_sound
                                WantedFile.MUSIC -> R.string.editor_wrong_music
                                WantedFile.OVERLAY -> R.string.editor_wrong_overlay
                            },
                        ),
                    )
                }

                EditorEvent.OutOfSpace -> {
                    outOfSpace = true
                }

                EditorEvent.CantDoThat -> {
                    snackbar.showSnackbar(resources.getString(R.string.editor_cant_do_that))
                }

                is EditorEvent.CheckWords -> {
                    screen.selectedRow = null
                    screen.selected = it.clipId
                    screen.panel = OpenPanel(Panel.VOICE, it.clipId)
                }

                is EditorEvent.Voice -> {
                    snackbar.showSnackbar(
                        resources.getString(
                            when (it.note) {
                                VoiceNote.NO_WORDS -> R.string.voice_no_words
                                VoiceNote.FAILED -> R.string.voice_failed
                                VoiceNote.NOT_ON_THIS_PHONE -> R.string.voice_not_on_phone
                                VoiceNote.CHANGED_MEANWHILE -> R.string.voice_changed
                                VoiceNote.PACK_ADDED -> R.string.pack_added
                                VoiceNote.PACK_STILL_MISSING -> R.string.pack_still_missing
                                VoiceNote.PACK_WRONG_FILE -> R.string.pack_wrong_file
                                VoiceNote.PACK_NO_SPACE -> R.string.pack_no_space
                                VoiceNote.BUSY -> R.string.voice_busy
                                VoiceNote.SOME_CUT -> R.string.voice_some_cut
                                VoiceNote.TOO_LONG -> R.string.voice_too_long
                                VoiceNote.VOICE_GONE -> R.string.voice_gone
                                VoiceNote.WORDS_NOT_ON_THIS_PHONE -> R.string.voice_words_not_on_phone
                                VoiceNote.PACK_NOT_ON_THIS_PHONE -> R.string.voice_pack_not_on_phone
                                VoiceNote.GEMINI_OFF -> R.string.voice_gemini_off
                            },
                        ),
                    )
                }

                is EditorEvent.OtherApp -> {
                    val text =
                        when (it.note) {
                            OtherAppNote.SILENT -> {
                                resources.getString(R.string.other_app_silent)
                            }

                            OtherAppNote.FAILED -> {
                                resources.getString(R.string.other_app_failed)
                            }

                            OtherAppNote.TOO_SHORT -> {
                                resources.getString(R.string.record_too_short)
                            }

                            OtherAppNote.NO_ROOM -> {
                                resources.getString(R.string.other_app_no_room)
                            }

                            OtherAppNote.CUT -> {
                                resources.getString(
                                    R.string.other_app_cut,
                                    (it.ms + 500).let { ms ->
                                        resources.getString(
                                            R.string.duration_minutes_seconds,
                                            ms / 60_000,
                                            (ms / 1000) % 60,
                                        )
                                    },
                                )
                            }
                        }
                    // Said once ClearMovie is on screen again: a clip stopped in the other app is told on the return.
                    lifecycle.currentStateFlow.first { state -> state.isAtLeast(Lifecycle.State.RESUMED) }
                    snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
                }

                is EditorEvent.Recorded -> {
                    snackbar.showSnackbar(
                        resources.getString(
                            when (it.note) {
                                RecordingNote.KEPT_AFTER_INTERRUPTION -> R.string.record_kept
                                RecordingNote.TOO_SHORT -> R.string.record_too_short
                                RecordingNote.NO_MICROPHONE -> R.string.record_no_mic
                                RecordingNote.FAILED -> R.string.record_failed
                                RecordingNote.NO_ROOM -> R.string.record_no_room
                            },
                        ),
                    )
                }
            }
        }
    }
    // Delete video's questions have their own collector, so none waits behind a snackbar.
    LaunchedEffect(viewModel) {
        viewModel.deletePrompts.collect {
            when (it) {
                DeletePrompt.ASK -> {
                    askingDelete = true
                }

                DeletePrompt.BLOCKED -> {
                    askingDelete = false
                    deleteBlocked = true
                }

                DeletePrompt.FAILED -> {
                    snackbar.showSnackbar(resources.getString(R.string.editor_delete_failed))
                }
            }
        }
    }
    LaunchedEffect(viewModel) {
        val notes = viewModel.arrivalNotes ?: return@LaunchedEffect
        viewModel.notesShown()
        if (notes.broughtBack) snackbar.showSnackbar(resources.getString(R.string.editor_brought_back))
        if (notes.skipped > 0) snackbar.showSnackbar(resources.getQuantityString(R.plurals.pick_skipped, notes.skipped, notes.skipped))
    }
    // A part the preview could not open: said once per new count, never silently left out.
    LaunchedEffect(preview.unavailable) {
        if (preview.unavailable > 0) snackbar.showSnackbar(resources.getString(R.string.editor_part_unavailable))
    }
    // Back from the repair screen or Android Settings: look at the files and access again.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh(access.state) }
    // Android's answer to Allow all photos can arrive after the resume, with the old access: look again then.
    LaunchedEffect(access.answers) { if (access.answers > 0) viewModel.refresh(access.state) }
    // Going to the background pauses; a rotation (the activity is recreated) does not.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (context.findActivity()?.isChangingConfigurations != true) viewModel.pause()
    }
    // Only while the editor is the screen on top: in the moment Settings (or the repair screen) is
    // sliding in over it, Back belongs to that screen, and closing the video then would go Home.
    BackHandler(enabled = atTop && screen.panel == null, onBack = viewModel::close)
    BackHandler(enabled = atTop && screen.panel != null) { screen.panel = null }
    // While a voice is recorded, Back is Stop: what was said is kept (cm-record-voice).
    BackHandler(enabled = recording != null, onBack = viewModel::stopRecording)
    // The screen stays on while the preview plays (not while the system holds it back, as when another app takes
    // the sound for a moment), and through a whole recording, its countdown too, so a long commentary is never cut
    // off by the screen going dark (cm-keep-screen-on). Paused, it may go dark.
    // Read without the lifecycle (unlike `preview` and `recording`): the pause or the stopped recording made by going
    // to the background reaches them while the app is away, so on the return nothing that was holds the screen for
    // a frame (reviews R2-F3, R5-F1).
    val live by viewModel.engine.state.collectAsState()
    val recordingNow by viewModel.recording.collectAsState()
    KeepScreenOnWhile((live.playing && !live.suppressed) || recordingNow != null)
    val askToRecord = rememberRecordVoice { row, atMs -> viewModel.recordVoice(row, atMs) }
    val latestAskToRecord by rememberUpdatedState(askToRecord)
    val askToRecordOtherApp = rememberRecordOtherApp(viewModel::prepareOtherApp, viewModel::otherAppDeclined, viewModel::startOtherApp)
    val latestAskToRecordOtherApp by rememberUpdatedState(askToRecordOtherApp)

    if (ui.failed) {
        CannotOpen(onBack = onClosed)
        return
    }
    VoicePackDialog(viewModel.voices)
    // While the editor is on screen it reports the voice pack download's end itself (not the notification).
    DisposableEffect(Unit) {
        PackDownloadWatchers.count.incrementAndGet()
        onDispose { PackDownloadWatchers.count.decrementAndGet() }
    }
    val title = ui.project?.name ?: ui.preset?.let { presetName(it) } ?: stringResource(R.string.editor_title_new)
    val latestOnOpenSettings by rememberUpdatedState(onOpenSettings)
    val latestOnOpenHelp by rememberUpdatedState(onOpenHelp)
    val actions =
        remember(viewModel) {
            object : EditorActions {
                override val voices: VoiceChoiceController get() = viewModel.voices

                override fun back() = viewModel.close()

                override fun export() {
                    if (viewModel.ui.value.deleting) return
                    viewModel.pause()
                    exportInfo = true
                }

                override fun togglePlay() = viewModel.togglePlay()

                override fun pause() = viewModel.pause()

                override fun openShape() {
                    viewModel.pause()
                    shapeDialog = true
                }

                override fun openSettings() {
                    viewModel.pause()
                    latestOnOpenSettings()
                }

                override fun openHelp() {
                    viewModel.pause()
                    latestOnOpenHelp()
                }

                override fun deleteVideo() = viewModel.askDelete()

                override fun allowAllPhotos() {
                    if (access.state == MediaAccessState.DeniedForGood) access.openSettings() else access.request()
                }

                override fun fixPreset() {
                    viewModel.ui.value.project
                        ?.presetId
                        ?.let(onFixPreset)
                }

                override fun edit(change: Project.() -> Project): Boolean = viewModel.edit(change = change)

                override fun editMerged(
                    mergeKey: String,
                    change: Project.() -> Project,
                ): Boolean = viewModel.edit(mergeKey, change)

                override fun endMerge() = viewModel.endMerge()

                override fun revertMerge(mergeKey: String): Boolean = viewModel.revertMerge(mergeKey)

                override fun undo() = viewModel.undo()

                override fun redo() = viewModel.redo()

                override fun seek(ms: Long) = viewModel.seekTo(ms * 1000)

                override fun previewFrom(ms: Long) = viewModel.previewFrom(ms * 1000)

                override fun pickForInsert(
                    anchor: ClipId,
                    side: InsertSide,
                ) = pickFor(
                    viewModel.ui.value.project
                        ?.trackOf(anchor)
                        ?.type,
                    IntakePurpose.Insert(anchor, if (side == InsertSide.BEFORE) Side.BEFORE else Side.AFTER),
                )

                override fun pickForRow(
                    trackId: TrackId,
                    atMs: Long,
                ) = pickFor(
                    viewModel.ui.value.project
                        ?.track(trackId)
                        ?.type,
                    IntakePurpose.AddToRow(trackId, atMs),
                )

                override fun pickFrameFrom(
                    trackId: TrackId,
                    atMs: Long,
                    takeOver: ClipId?,
                ) = pickFor(TrackType.OVERLAY, IntakePurpose.FrameFrom(trackId, atMs, takeOver))

                override fun pickForReplace(clipId: ClipId) {
                    val project = viewModel.ui.value.project ?: return
                    if (project.closingMessage()?.id == clipId) {
                        // A spoken ending (cm-ending-audio): another sound, for this video only.
                        pick(IntakePurpose.ReplacePart(clipId)) { pickSound.launch(arrayOf("audio/*")) }
                        return
                    }
                    val timed = project.clip(clipId).takeIf { project.mainClips.none { it.id == clipId } }
                    when (timed) {
                        // Music or a sound (cm-music-access): another sound file, keeping the item's settings.
                        is AudioClip -> {
                            return pick(IntakePurpose.ReplaceTimed(clipId)) { pickSound.launch(arrayOf("audio/*")) }
                        }

                        // A picture-in-picture photo or video: another photo or video, in the same place.
                        is MediaClip -> {
                            return pick(IntakePurpose.ReplaceTimed(clipId)) {
                                pickOne.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            }
                        }

                        // A frame (cm-frame-item-controls): another video, keeping the frame's settings.
                        // From Files, as a frame is added.
                        is OverlayClip -> {
                            return pick(IntakePurpose.ReplaceTimed(clipId)) { pickSound.launch(arrayOf("video/*")) }
                        }

                        else -> {
                            Unit
                        }
                    }
                    val clip = project.mainClips.firstOrNull { it.id == clipId } ?: return
                    when {
                        clip is IntroClip || clip is EndingClip -> {
                            pick(IntakePurpose.ReplacePart(clipId)) {
                                pickOne.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            }
                        }

                        else -> {
                            pick(IntakePurpose.Replace(clipId)) {
                                pickOne.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            }
                        }
                    }
                }

                override fun pickToAdd() =
                    pick(IntakePurpose.Add) {
                        pickMany.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    }

                override fun insertCard(
                    anchor: ClipId,
                    side: InsertSide,
                    text: String?,
                    color: ArgbColor,
                ) = viewModel.insertCard(anchor, if (side == InsertSide.BEFORE) Side.BEFORE else Side.AFTER, text, color)

                override fun playPart(clipId: ClipId) {
                    viewModel.pause()
                    playingPart = clipId.value
                }

                override fun recordVoice(
                    trackId: TrackId,
                    atMs: Long,
                ) {
                    viewModel.pause()
                    latestAskToRecord(trackId, atMs)
                }

                override fun recordOtherApp(
                    trackId: TrackId,
                    atMs: Long,
                ) {
                    viewModel.pause()
                    latestAskToRecordOtherApp(trackId, atMs)
                }

                override fun presetFrameArea(): NormRect? =
                    viewModel.ui.value.preset
                        ?.frame
                        ?.contentRect

                override suspend fun frameStill(
                    clip: OverlayClip,
                    atUs: Long,
                ): FrameSample? = viewModel.frameStill(clip, atUs)
            }
        }
    // The sound items' waveforms (cm-audio-waveform), read through the view model, which knows where each file is.
    val waves =
        remember(viewModel) {
            object : WaveformSource {
                override fun cached(media: MediaRef): Peaks? = viewModel.cachedWaveform(media)

                override suspend fun load(media: MediaRef): Peaks? = viewModel.waveform(media)
            }
        }
    // The shape the preview and its caption images are drawn for (cm-aspect-ratio).
    CompositionLocalProvider(LocalCanvasShape provides (ui.project?.shape ?: CanvasShape.LANDSCAPE), LocalWaveforms provides waves) {
        EditorScreen(
            ui = ui,
            title = title,
            playhead = PlayheadUi(preview.positionUs, preview.durationUs, preview.playing),
            preview = { modifier ->
                val schedule = ui.schedule
                if (schedule != null) {
                    LayeredPreview(viewModel.engine, schedule, preview, viewModel.stills, viewModel.resolver, modifier)
                }
            },
            thumbnail = viewModel::stripFrame,
            actions = actions,
            state = screen,
            snackbar = snackbar,
            recording =
                recording?.let { now ->
                    { m ->
                        RecordingPanel(
                            now,
                            RecordingActions(
                                onStop = viewModel::stopRecording,
                                onCancel = viewModel::cancelRecording,
                                onPauseVoice = viewModel::pauseVoice,
                                onResumeVoice = viewModel::resumeVoice,
                                onPauseBoth = viewModel::pauseBoth,
                                onResume = viewModel::resumeBoth,
                            ),
                            modifier = m,
                        )
                    }
                },
        )
    }
    val project = ui.project
    if (project?.askShape == true) {
        val suggested by viewModel.suggestedShape.collectAsStateWithLifecycle()
        FirstShapeDialog(suggested, onChoose = viewModel::chooseFirstShape)
    } else if (shapeDialog && project != null) {
        ChangeShapeDialog(
            current = project.shape,
            frameShape = frameShapeOf(project, ui.preset),
            frameOn = project.tracks.any { it.presetRole == PresetRole.FRAME && it.enabled },
            onChange = {
                shapeDialog = false
                viewModel.changeShape(it)
            },
            onDismiss = { shapeDialog = false },
        )
    }
    MediaIntakeDialogs(
        state = intake,
        onCopyAnyway = viewModel.intake::copyAnyway,
        onChooseFewer = viewModel.intake::chooseFewer,
        // Allow all photos: Android's own question; the items are then chosen again with full access.
        onAllowAll = {
            viewModel.intake.chooseFewer()
            access.request()
        },
        onCancel = viewModel.intake::cancel,
    )
    playingPart?.let { id ->
        val clipId = runCatching { ClipId(id) }.getOrNull()
        val uri = clipId?.let(viewModel::playable)
        val clip = clipId?.let { c -> ui.project?.mainClips?.firstOrNull { it.id == c } }
        // The closing message (a spoken ending) is on its voice row, named as the ending is (cm-ending-audio).
        val closing = clipId?.let { c -> ui.project?.closingMessage()?.takeIf { it.id == c } }
        val name = clip?.let(::itemName) ?: closing?.let { R.string.preset_slot_ending }
        if (uri == null || name == null) {
            playingPart = null
        } else {
            PlayFileDialog(uri, stringResource(name), audioOnly = viewModel.isSoundPart(clipId), onClose = { playingPart = null })
        }
    }
    if (exportInfo) {
        ExportFlow(title = title, blocked = exportBlock(ui), onDismiss = { exportInfo = false })
    }
    if (notSaved) {
        AlertDialog(
            onDismissRequest = { notSaved = false },
            title = { Text(stringResource(R.string.copy_no_space_title)) },
            text = { Text(stringResource(R.string.editor_not_saved)) },
            confirmButton = { TextButton(onClick = { notSaved = false }) { Text(stringResource(R.string.action_ok)) } },
        )
    }
    // Brought back after a process death, the question waits until the video is open again.
    if (askingDelete && ui.project != null && !ui.deleting) {
        DeleteVideoDialog(
            onDelete = {
                askingDelete = false
                viewModel.deleteProject()
            },
            onDismiss = { askingDelete = false },
        )
    }
    if (deleteBlocked) DeleteBlockedDialog(onDismiss = { deleteBlocked = false })
    if (outOfSpace) {
        AlertDialog(
            onDismissRequest = { outOfSpace = false },
            title = { Text(stringResource(R.string.copy_no_space_title)) },
            text = { Text(stringResource(R.string.pick_out_of_space)) },
            confirmButton = { TextButton(onClick = { outOfSpace = false }) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}

/**
 * The shape the video's preset frame is made for, while the video has the
 * preset's own frame file; else null (no frame, or one replaced for this
 * video only, whose shape the preset does not know).
 */
internal fun frameShapeOf(
    project: Project,
    preset: Preset?,
): CanvasShape? {
    if (preset?.frame == null) return null
    val frame =
        project.tracks
            .firstOrNull { it.presetRole == PresetRole.FRAME }
            ?.clips
            ?.firstOrNull() as? OverlayClip
    return preset.shape.takeIf { frame?.media is MediaRef.Preset }
}

/**
 * What the editor already knows stops an export: nothing to save, a missing preset file, a missing photo or video,
 * or only music or sounds that can't be opened (their message names them; the closing message counts as media).
 */
internal fun exportBlock(ui: EditorUi): ExportBlock? =
    when {
        !ui.hasContent -> ExportBlock.NOTHING
        ui.presetNeedsRepair -> ExportBlock.PRESET_BROKEN
        ui.missing.isEmpty() -> null
        ui.noAccess != null -> ExportBlock.NO_ACCESS
        ui.missing.keys.all { ui.project?.isPlainSound(it) == true } -> ExportBlock.MISSING_SOUND
        else -> ExportBlock.MISSING_MEDIA
    }

/** Music or a sound on its own row: an [AudioClip] other than the closing message. */
private fun Project.isPlainSound(id: ClipId): Boolean = clip(id) is AudioClip && closingMessage()?.id != id

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

/** The video could not be opened (gone, damaged, or from a newer app): say so, with a way back. */
@Composable
private fun CannotOpen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_warning),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(64.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.editor_cannot_open_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.editor_cannot_open_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onBack, modifier = Modifier.heightIn(min = 56.dp)) { Text(stringResource(R.string.action_back)) }
        }
    }
}
