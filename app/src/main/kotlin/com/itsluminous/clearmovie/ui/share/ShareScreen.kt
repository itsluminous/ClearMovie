package com.itsluminous.clearmovie.ui.share

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.media.MediaAccessState
import com.itsluminous.clearmovie.data.media.ShareLinks
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.ui.components.WorkDialog
import com.itsluminous.clearmovie.ui.editor.Choice
import com.itsluminous.clearmovie.ui.home.HomeScreen
import com.itsluminous.clearmovie.ui.home.HomeViewModel
import com.itsluminous.clearmovie.ui.home.ShareHeader
import com.itsluminous.clearmovie.ui.media.IntakeState
import com.itsluminous.clearmovie.ui.media.MediaAccessExplainer
import com.itsluminous.clearmovie.ui.media.MediaIntakeDialogs
import com.itsluminous.clearmovie.ui.media.rememberMediaAccessController

/**
 * The share's preset pick (ARCHITECTURE R3, section 11.12): the preset
 * cards and Start without a preset, under a header with the shared items,
 * while they are taken in and once they are ready, then My videos to add
 * them to instead (cm-share-into-movie). The first time ever, the photo
 * access explainer comes first, so the items can be kept as links instead
 * of copies. Back or Cancel drops the share.
 */
@Composable
fun ShareRoute(
    share: ShareViewModel,
    onIdle: () -> Unit,
    home: HomeViewModel = hiltViewModel(),
) {
    val state by share.state.collectAsStateWithLifecycle()
    val restored by share.restoredFlow.collectAsStateWithLifecycle()
    val presets by home.presets.collectAsStateWithLifecycle()
    val videos by home.videos.collectAsStateWithLifecycle()
    val ownDraft by share.shareDraft.collectAsStateWithLifecycle()
    val withSounds by share.withSounds.collectAsStateWithLifecycle()
    val asked by share.askedBefore.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LifecycleResumeEffect(home) {
        home.refresh()
        onPauseOrDispose {}
    }
    // No share here (one restored after a process death that could not come back): Home. Never while leaving for the editor.
    LaunchedEffect(state, restored) {
        if (restored && state == ShareState.Idle && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) onIdle()
    }
    val askedBefore = asked ?: return
    val access = rememberMediaAccessController(askedBefore = askedBefore, onAsked = share::markAsked)
    var notNow by rememberSaveable { mutableStateOf(false) }
    // His items are ready: Back or the X asks before they are thrown away.
    var confirmDrop by rememberSaveable { mutableStateOf(false) }
    val leave = {
        val now = state
        when {
            // A preset is being applied, or the items are going into one of My videos: Back and the X wait.
            now is ShareState.Ready && now.choosing -> Unit

            share.pick.value != null && now is ShareState.Ready -> confirmDrop = true

            else -> share.cancel()
        }
    }
    val waiting = state as? ShareState.Waiting
    val explain = waiting != null && waiting.target == null && access.state == MediaAccessState.NotAsked && !notNow
    LaunchedEffect(waiting, explain, access.state) {
        if (waiting != null && waiting.target == null && !explain) share.begin(access.state)
    }
    if (explain) {
        // Back on the photo access question means Not now, never "throw the share away".
        BackHandler { notNow = true }
        MediaAccessExplainer(
            state = access.state,
            onContinue = access::request,
            onNotNow = { notNow = true },
            onOpenSettings = access::openSettings,
        )
        return
    }
    val ready = share.pick.collectAsStateWithLifecycle().value
    val header =
        ShareHeader(
            ready = ready != null,
            items = ready?.items ?: 0,
            notMedia = ready?.notes?.notMedia ?: 0,
            unreadable = ready?.notes?.unreadable ?: 0,
            overLimit = ready?.notes?.overLimit ?: 0,
            limit = ShareLinks.MAX_ITEMS,
            music = ready?.music ?: 0,
            voice = ready?.voice ?: 0,
            withSounds = withSounds,
        )
    BackHandler(onBack = leave)
    val count = (ready?.items ?: 0) + (ready?.sounds ?: 0)
    if (confirmDrop && state is ShareState.Ready) {
        DropShareDialog(count, withSounds = (ready?.sounds ?: 0) > 0, onKeep = { confirmDrop = false }, onDrop = {
            confirmDrop = false
            share.cancel()
        })
    }
    // My videos, newest first, without the share's own draft (it holds the shared items until they go somewhere).
    val others = videos.filter { it.id != ownDraft && it.id != ready?.draft }
    HomeScreen(
        presets = presets,
        videos = others,
        // The cards wait while a preset is applied, or while a later share asks or adds over this pick.
        busy = ready != null && (state !is ShareState.Ready || ready.choosing),
        onPreset = { share.choose(it) },
        onStartBlank = { share.choose(null) },
        onVideo = { share.chooseVideo(it) },
        onOpenSettings = {},
        share = header,
        onCancelShare = leave,
    )
}

/** "Throw away these N photos and videos?" (items, with sounds among them), with Keep them (the default) and Throw away. */
@Composable
fun DropShareDialog(
    count: Int,
    onKeep: () -> Unit,
    onDrop: () -> Unit,
    withSounds: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = {
            Text(
                pluralStringResource(if (withSounds) R.plurals.share_drop_title_items else R.plurals.share_drop_title, count, count),
            )
        },
        text = { Text(stringResource(R.string.share_drop_body)) },
        confirmButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.share_drop_keep)) } },
        dismissButton = { TextButton(onClick = onDrop) { Text(stringResource(R.string.share_drop_confirm)) } },
    )
}

/**
 * The share's questions and messages, over whatever screen shows (the
 * editor, for a share added to the open video): add or start new, the
 * many-items notice, the copy dialogs, and what was added or left out.
 */
@Composable
fun ShareDialogs(
    share: ShareViewModel,
    onNav: (ShareNav) -> Unit,
) {
    val state by share.state.collectAsStateWithLifecycle()
    val intake by share.intake.state.collectAsStateWithLifecycle()
    // Adding to the open video needs no explainer: the items go in with the access there is.
    val access = rememberMediaAccessController(askedBefore = true, onAsked = share::markAsked)
    // The access answer count when Allow all photos asked; -1 when not waiting for one.
    var retryAfterAccess by rememberSaveable { mutableIntStateOf(-1) }
    val waiting = state as? ShareState.Waiting
    LaunchedEffect(waiting) {
        if (waiting?.target != null) share.begin(access.state)
    }
    LaunchedEffect(share) {
        share.nav.collect {
            if (it == ShareNav.AskForAccess) {
                retryAfterAccess = access.answers
                access.request()
            } else {
                onNav(it)
            }
        }
    }
    // Android answered the Allow all photos question: take the items in again with the access it left.
    LaunchedEffect(access.answers, retryAfterAccess) {
        if (retryAfterAccess >= 0 && access.answers != retryAfterAccess) {
            retryAfterAccess = -1
            share.retry(access.state)
        }
    }
    MediaIntakeDialogs(
        state = intake,
        onCopyAnyway = share.intake::copyAnyway,
        onChooseFewer = share::chooseFewer,
        onAllowAll = share.intake::allowAll,
        onCancel = share.intake::cancel,
    )
    when (val s = state) {
        is ShareState.Asking -> {
            // Three plain choices, one per line; a tap beside the dialog does nothing, Back is Cancel.
            AlertDialog(
                onDismissRequest = share::cancel,
                properties = DialogProperties(dismissOnClickOutside = false),
                title = { Text(stringResource(if (s.toWaitingShare) R.string.share_add_waiting_title else R.string.share_add_title)) },
                text = {
                    val body =
                        when {
                            s.toWaitingShare && s.withSounds -> R.plurals.share_add_waiting_body_items
                            s.toWaitingShare -> R.plurals.share_add_waiting_body
                            s.withSounds -> R.plurals.share_add_body_items
                            else -> R.plurals.share_add_body
                        }
                    Text(pluralStringResource(body, s.count, s.count))
                },
                confirmButton = {
                    Column(horizontalAlignment = Alignment.End) {
                        TextButton(onClick = share::addToOpen) {
                            Text(stringResource(if (s.toWaitingShare) R.string.share_together else R.string.share_add_here))
                        }
                        TextButton(onClick = share::startNewVideo) {
                            Text(stringResource(if (s.toWaitingShare) R.string.share_separate else R.string.share_start_new))
                        }
                        TextButton(onClick = share::cancel) { Text(stringResource(R.string.action_cancel)) }
                    }
                },
            )
        }

        is ShareState.AskingRow -> {
            SoundRowDialog(s, onRow = share::chooseSoundRow, onCancel = share::cancel)
        }

        // Adding to the open video: say it is happening, with Cancel, until the copy dialogs or the result take over.
        is ShareState.Preparing -> {
            val quiet = intake is IntakeState.Idle || intake is IntakeState.Planning || intake is IntakeState.Done
            // While a share is sorted before its first question nothing is being added yet: it says it is getting ready.
            val words = if (s.sorting) R.string.share_getting_ready_all else R.string.pick_adding
            if (s.target != null && quiet) WorkDialog(stringResource(words), null, share::cancel)
        }

        is ShareState.ManyItems -> {
            AlertDialog(
                onDismissRequest = share::cancel,
                properties = DialogProperties(dismissOnClickOutside = false),
                title = { Text(stringResource(R.string.share_many_title)) },
                text = { Text(pluralStringResource(R.plurals.share_many_body, s.minutes, s.minutes)) },
                confirmButton = { TextButton(onClick = share::continueMany) { Text(stringResource(R.string.share_continue)) } },
                dismissButton = { TextButton(onClick = share::cancel) { Text(stringResource(R.string.action_cancel)) } },
            )
        }

        // Always said, so items added to a video he was not looking at never arrive unnoticed.
        is ShareState.Added -> {
            Message(
                title = stringResource(R.string.share_added_title),
                lines = addedLines(s) + noteLines(s.notes),
                onOk = share::dismiss,
            )
        }

        is ShareState.Nothing -> {
            // The first line says why; the notes below give the counts.
            val n = s.notes
            val why =
                when {
                    n.notMedia + n.unreadable + n.overLimit == 0 -> stringResource(R.string.share_nothing_empty)
                    n.notMedia > 0 && n.unreadable == 0 -> stringResource(R.string.share_nothing_body)
                    else -> null
                }
            Message(
                title = stringResource(R.string.share_nothing_title),
                lines = listOfNotNull(why) + noteLines(n),
                onOk = share::dismiss,
            )
        }

        is ShareState.Failed -> {
            val (title, body) =
                when (s.reason) {
                    FailReason.OUT_OF_SPACE -> R.string.copy_no_space_title to R.string.pick_out_of_space
                    FailReason.PHONE_FULL -> R.string.copy_no_space_title to R.string.share_not_saved
                    FailReason.OPEN_NOT_SAVED -> R.string.copy_no_space_title to R.string.share_open_not_saved
                    FailReason.CHOICE_NOT_SAVED -> R.string.copy_no_space_title to R.string.share_choice_not_saved
                    FailReason.VIDEO_GONE -> R.string.share_failed_title to R.string.share_video_gone
                    FailReason.ADD_NOT_SAVED -> R.string.copy_no_space_title to R.string.share_add_not_saved
                    FailReason.CHOOSE_FEWER -> R.string.share_failed_title to R.string.share_choose_fewer_body
                    FailReason.OTHER -> R.string.share_failed_title to R.string.share_failed_body
                }
            Message(title = stringResource(title), lines = listOf(stringResource(body)), onOk = share::dismiss)
        }

        else -> {
            Unit
        }
    }
}

/** What went onto the video: its photos and videos, its sounds and their row, and a word when a sound is past the end. */
@Composable
private fun addedLines(added: ShareState.Added): List<String> =
    buildList {
        if (added.added > 0 || added.music + added.voice == 0) {
            add(pluralStringResource(R.plurals.share_added_body, added.added, added.added))
        }
        if (added.music > 0) add(pluralStringResource(R.plurals.share_sounds_music, added.music, added.music))
        if (added.voice > 0) add(pluralStringResource(R.plurals.share_sounds_voice, added.voice, added.voice))
        if (added.afterEnd) add(stringResource(R.string.share_sound_after_end))
    }

/** Test tag of the row question's Music choice. */
const val SHARE_ROW_MUSIC_TAG = "share_row_music"

/** Test tag of the row question's Voice choice. */
const val SHARE_ROW_VOICE_TAG = "share_row_voice"

/**
 * "Where should the sound go?" (cm-share-into-movie): Music or Voice, each
 * with its row's icon and what the row is for, as Add a row shows them, and
 * Cancel. A tap beside the dialog does nothing; Back is Cancel.
 */
@Composable
internal fun SoundRowDialog(
    asking: ShareState.AskingRow,
    onRow: (AudioRole) -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(pluralStringResource(R.plurals.share_row_title, asking.sounds, asking.sounds)) },
        text = {
            Column {
                // Said first, so the choice below is only about the sounds.
                if (asking.visuals > 0) {
                    Text(
                        stringResource(R.string.share_row_visuals),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                Choice(
                    stringResource(R.string.timeline_row_music),
                    stringResource(R.string.add_row_music_body),
                    null,
                    R.drawable.ic_music_note,
                    SHARE_ROW_MUSIC_TAG,
                ) { onRow(AudioRole.MUSIC) }
                Choice(
                    stringResource(R.string.timeline_row_voice),
                    stringResource(R.string.add_row_voice_body),
                    null,
                    R.drawable.ic_record_voice,
                    SHARE_ROW_VOICE_TAG,
                ) { onRow(AudioRole.VOICE) }
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun noteLines(notes: ShareNotes): List<String> =
    buildList {
        if (notes.notMedia > 0) add(pluralStringResource(R.plurals.share_skipped_not_media, notes.notMedia, notes.notMedia))
        if (notes.unreadable > 0) add(pluralStringResource(R.plurals.share_skipped_unreadable, notes.unreadable, notes.unreadable))
        if (notes.overLimit > 0) {
            add(pluralStringResource(R.plurals.share_skipped_over_limit, notes.overLimit, notes.overLimit, ShareLinks.MAX_ITEMS))
        }
    }

@Composable
private fun Message(
    title: String,
    lines: List<String>,
    onOk: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onOk,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                lines.forEach { Text(it) }
            }
        },
        confirmButton = { TextButton(onClick = onOk) { Text(stringResource(R.string.action_ok)) } },
    )
}
