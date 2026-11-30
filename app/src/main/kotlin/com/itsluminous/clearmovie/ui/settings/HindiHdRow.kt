package com.itsluminous.clearmovie.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.voice.PackDownloadError
import com.itsluminous.clearmovie.data.voice.PackDownloadState
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.ui.components.PackDownloadNotice
import com.itsluminous.clearmovie.ui.components.rememberNetwork
import com.itsluminous.clearmovie.ui.components.sizeText
import com.itsluminous.clearmovie.work.VoicePackNotifications

/** Test tag of Storage's Hindi HD Download (cm-hindi-voices). */
const val SETTINGS_HINDI_HD_DOWNLOAD_TAG = "settings_hindi_hd_download"

/** Test tag of the Hindi HD row. */
const val SETTINGS_HINDI_HD_TAG = "settings_hindi_hd"

/** Test tag of the dialog Download opens before Hindi HD downloads (cm-hindi-hd-choice). */
const val SETTINGS_HINDI_HD_CONFIRM_TAG = "settings_hindi_hd_confirm"

/** Test tag of the dialog's own Download. */
const val SETTINGS_HINDI_HD_CONFIRM_DOWNLOAD_TAG = "settings_hindi_hd_confirm_download"

/** Test tag of Hindi HD's Remove. */
const val SETTINGS_HINDI_HD_REMOVE_TAG = "settings_hindi_hd_remove"

/** Test tag of the standard Hindi row (cm-hindi-hd-choice). */
const val SETTINGS_STANDARD_HINDI_TAG = "settings_standard_hindi"

/** Test tag of standard Hindi's Download. */
const val SETTINGS_STANDARD_HINDI_DOWNLOAD_TAG = "settings_standard_hindi_download"

/** Test tag of standard Hindi's Remove. */
const val SETTINGS_STANDARD_HINDI_REMOVE_TAG = "settings_standard_hindi_remove"

/** Test tag of a Remove question's own Remove. */
const val SETTINGS_REMOVE_CONFIRM_TAG = "settings_remove_confirm"

/** Test tag of a Storage row's value, after the row's own tag. */
fun storageValueTag(row: String) = "${row}_value"

/**
 * One Storage row (cm-hindi-hd-choice): its label, its value at the end of the same
 * line so it stands apart (a size in titleMedium and the primary colour; a status,
 * [status], in titleMedium and onSurfaceVariant, so it never reads as an action),
 * then any supporting lines in the smaller, muted style of an M3 list item, and the
 * row's buttons under them at the end. Every Storage row is one of these.
 */
@Composable
internal fun StorageRow(
    label: String,
    value: String?,
    modifier: Modifier = Modifier,
    tag: String? = null,
    status: Boolean = false,
    supporting: @Composable () -> Unit = {},
    actions: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .let { if (tag != null) it.testTag(tag) else it },
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        // Read as one by TalkBack ("Preset files, 12 MB"); the buttons stay their own.
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (value != null) {
                Text(
                    value,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (status) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    modifier = if (tag != null) Modifier.testTag(storageValueTag(tag)) else Modifier,
                )
            }
        }
        supporting()
        if (actions != null) {
            // Moved out by a text button's own padding, so its label lines up with the value above it.
            val end = ButtonDefaults.TextButtonContentPadding.calculateEndPadding(LocalLayoutDirection.current)
            Row(Modifier.fillMaxWidth().offset(x = end), horizontalArrangement = Arrangement.End) { actions() }
        }
    }
}

/** A Storage row's supporting line: bodyMedium in onSurfaceVariant, or the error colour. */
@Composable
internal fun StorageNote(
    text: String,
    error: Boolean = false,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A Storage row's button: a text button with the 48 dp touch target. */
@Composable
internal fun StorageAction(
    text: String,
    onClick: () -> Unit,
    tag: String? = null,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).let { if (tag != null) it.testTag(tag) else it },
    ) { Text(text, maxLines = 1) }
}

/** A Remove question: [title], [body], and Remove or Cancel. */
@Composable
internal fun RemoveDialog(
    title: String,
    body: String,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onRemove()
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag(SETTINGS_REMOVE_CONFIRM_TAG),
            ) { Text(stringResource(R.string.action_remove)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** A Hindi or Piper row's download progress: what it is doing, and its bar. */
@Composable
internal fun DownloadProgress(download: PackDownloadState) {
    val progress = (download as? PackDownloadState.Running)?.progress
    StorageNote(
        when {
            progress?.checking == true -> {
                stringResource(R.string.pack_checking)
            }

            progress != null && progress.total > 0 -> {
                stringResource(
                    R.string.pack_progress,
                    sizeText(progress.done),
                    sizeText(progress.total),
                )
            }

            else -> {
                stringResource(R.string.pack_starting)
            }
        },
    )
    if (progress != null && progress.total > 0 && !progress.checking) {
        LinearProgressIndicator(
            { (progress.done.toFloat() / progress.total).coerceIn(0f, 1f) },
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
    }
}

/** Why the download for this row stopped, in the error colour. */
@Composable
internal fun DownloadError(failed: PackDownloadState.Failed) {
    StorageNote(
        if (failed.error == PackDownloadError.NO_SPACE && failed.missingBytes > 0) {
            stringResource(R.string.pack_error_space, sizeText(failed.missingBytes))
        } else {
            stringResource(VoicePackNotifications.errorText(failed.error))
        },
        error = true,
    )
}

/**
 * Storage's Hindi HD row (cm-hindi-voices, cm-hindi-hd-choice): what it is and its sizes,
 * with Download, which asks first with the voice pack's own notice for mobile data and
 * room; the download's progress, with Cancel; that it is added and the room it takes,
 * with Remove, which goes back to standard Hindi; or, on a phone without the memory for
 * it, that plainly. A phone with less than 8 GB is told it gets the lighter model. While
 * another voice pack download runs, it says so and offers nothing to tap.
 */
@Composable
internal fun HindiHdRow(
    offer: HindiHdOffer,
    onDownload: (HindiModel) -> Unit,
    onCancel: () -> Unit,
    onRemove: (HindiModel) -> Unit,
    /** False while Settings' Change voice is off (cm-voice-toggle): only Remove, nothing to download. */
    canDownload: Boolean = true,
    /** Another part of the pack is being removed (cm-voice-piper: Piper's voices): this row only waits. */
    otherBusy: Boolean = false,
) {
    val download = offer.download
    val mine = offer.downloadFor == offer.model && offer.model != HindiModel.SMALL
    val running = offer.running && mine
    val ownBusy = (offer.running && !mine) || offer.busyRemoving
    val busy = ownBusy || otherBusy
    var confirm by rememberSaveable { mutableStateOf(false) }
    var remove by rememberSaveable { mutableStateOf(false) }
    // A download or a removal that starts closes the questions, so they never come back on their own.
    LaunchedEffect(offer.running, offer.busyRemoving) {
        if (offer.running || offer.busyRemoving) {
            confirm = false
            remove = false
        }
    }
    val lightNote = if (offer.model == HindiModel.LIGHT) " " + stringResource(R.string.settings_hindi_hd_light_note) else ""
    val offerText =
        stringResource(
            when {
                offer.withPack -> R.string.settings_hindi_hd_offer_with_pack
                offer.withVoices -> R.string.settings_hindi_hd_offer
                else -> R.string.settings_hindi_hd_offer_no_voices
            },
            sizeText(offer.bytes),
            sizeText(offer.unpackedBytes),
        ) + lightNote
    // Hindi HD is here but not all of it: the most accurate model's rescoring files, or its two voices.
    val partialText =
        stringResource(
            when {
                offer.files.any { it.part == VoicePackFile.SPEECH_HI_HD_RESCORE } -> R.string.settings_hindi_hd_partial
                offer.withVoices -> R.string.settings_hindi_hd_partial_voices
                else -> R.string.settings_hindi_hd_partial_other
            },
            sizeText(offer.bytes),
        )
    val (value, status) =
        when {
            offer.model == HindiModel.SMALL -> stringResource(R.string.settings_value_unavailable) to true
            running -> stringResource(R.string.settings_value_downloading) to true
            offer.onPhone.hd -> sizeText(offer.onPhone.hdBytes) to false
            else -> stringResource(R.string.settings_value_not_added) to true
        }
    StorageRow(
        label = stringResource(R.string.settings_hindi_hd_title),
        value = value,
        status = status,
        tag = SETTINGS_HINDI_HD_TAG,
        supporting = {
            when {
                offer.model == HindiModel.SMALL -> StorageNote(stringResource(R.string.settings_hindi_hd_low_memory))
                running -> DownloadProgress(download)
                offer.files.isEmpty() || !canDownload -> StorageNote(stringResource(R.string.settings_hindi_hd_added) + lightNote)
                offer.onPhone.hd -> StorageNote(partialText)
                else -> StorageNote(offerText)
            }
            // Why its download stopped, while it still has files to fetch.
            if (mine && offer.files.isNotEmpty()) (download as? PackDownloadState.Failed)?.let { DownloadError(it) }
            if (offer.model != HindiModel.SMALL) BusyNote(offer, ownBusy, offer.model)
        },
        actions =
            when {
                offer.model == HindiModel.SMALL || busy -> {
                    null
                }

                running -> {
                    { StorageAction(stringResource(R.string.action_cancel), onCancel) }
                }

                else -> {
                    {
                        if (offer.onPhone.hd) {
                            StorageAction(
                                stringResource(R.string.action_remove),
                                { remove = true },
                                SETTINGS_HINDI_HD_REMOVE_TAG,
                            )
                        }
                        if (offer.files.isNotEmpty() && canDownload) {
                            StorageAction(
                                stringResource(
                                    if (mine && download is PackDownloadState.Failed) R.string.export_try_again else R.string.pack_download,
                                ),
                                { confirm = true },
                                SETTINGS_HINDI_HD_DOWNLOAD_TAG,
                            )
                        }
                    }
                }
            },
    )
    if (confirm && canDownload && !offer.running && offer.files.isNotEmpty()) {
        HindiDownloadDialog(
            stringResource(R.string.settings_hindi_hd_download_title),
            if (offer.onPhone.hd) partialText else offerText,
            offer.bytes,
            offer.room,
            onDownload = { onDownload(offer.model) },
            onDismiss = { confirm = false },
        )
    }
    if (remove && !offer.running && !offer.busyRemoving && offer.onPhone.hd) {
        RemoveDialog(
            title = stringResource(R.string.settings_hindi_hd_remove_title),
            body =
                stringResource(
                    if (offer.onPhone.standard) R.string.settings_hindi_hd_remove_body else R.string.settings_hindi_hd_remove_body_none,
                    sizeText(offer.onPhone.hdBytes),
                ),
            onRemove = { onRemove(offer.model) },
            onDismiss = { remove = false },
        )
    }
}

/** Why a Hindi row offers nothing to tap now: it is being removed, or another voice pack download runs. */
@Composable
private fun BusyNote(
    offer: HindiHdOffer,
    busy: Boolean,
    row: HindiModel,
) {
    if (!busy) return
    // "Removing" on the row being removed; the other row only waits, with nothing to tap.
    if (offer.busyRemoving) {
        if (row == offer.removing) StorageNote(stringResource(R.string.settings_hindi_removing))
    } else {
        StorageNote(stringResource(R.string.settings_hindi_other_download))
    }
}

/**
 * The question before Hindi HD or standard Hindi downloads from Settings (cm-hindi-hd-choice):
 * [text] (what it is and its sizes), that the internet is used only for it, and the voice
 * pack dialog's own notice for no room ([room]), no connection, mobile data or a metered
 * connection, with the [bytes] it downloads.
 */
@Composable
internal fun HindiDownloadDialog(
    title: String,
    text: String,
    bytes: Long,
    room: Long,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
    /** Test tags of the dialog and its Download (the Piper row has its own, cm-voice-piper). */
    tag: String = SETTINGS_HINDI_HD_CONFIRM_TAG,
    downloadTag: String = SETTINGS_HINDI_HD_CONFIRM_DOWNLOAD_TAG,
) {
    val network = rememberNetwork()
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text)
                Text(stringResource(R.string.pack_privacy))
                PackDownloadNotice(network, bytes, room, { sizeText(context, it) })
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDownload,
                modifier = Modifier.heightIn(min = 48.dp).testTag(downloadTag),
            ) { Text(stringResource(R.string.pack_download), maxLines = 1) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.media_access_not_now), maxLines = 1)
            }
        },
        modifier = Modifier.testTag(tag),
    )
}

/**
 * Storage's standard Hindi row (cm-hindi-hd-choice), on a phone that runs Hindi HD: the
 * room it takes and whether Hindi speech recognition uses it, with Remove once Hindi HD
 * is here instead; or, before it is added, what it is and its sizes, with Download (which
 * asks first, as Hindi HD's does), so a phone can go back from Hindi HD to it.
 */
@Composable
internal fun StandardHindiRow(
    offer: HindiHdOffer,
    onDownload: (HindiModel) -> Unit,
    onCancel: () -> Unit,
    onRemove: (HindiModel) -> Unit,
    /** Another part of the pack is being removed (cm-voice-piper: Piper's voices): this row only waits. */
    otherBusy: Boolean = false,
) {
    val download = offer.download
    val mine = offer.downloadFor == HindiModel.SMALL
    val running = offer.running && mine
    val ownBusy = (offer.running && !mine) || offer.busyRemoving
    val busy = ownBusy || otherBusy
    var confirm by rememberSaveable { mutableStateOf(false) }
    var remove by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(offer.running, offer.busyRemoving) {
        if (offer.running || offer.busyRemoving) {
            confirm = false
            remove = false
        }
    }
    val offerText =
        stringResource(
            when {
                offer.onPhone.hd -> R.string.settings_standard_hindi_offer_hd
                offer.standardFiles.any { it.part != VoicePackFile.SPEECH_HI } -> R.string.settings_standard_hindi_offer_with_pack
                else -> R.string.settings_standard_hindi_offer
            },
            sizeText(offer.standardBytes),
            sizeText(offer.standardUnpackedBytes),
        )
    val (value, status) =
        when {
            running -> stringResource(R.string.settings_value_downloading) to true
            offer.onPhone.standard -> sizeText(offer.onPhone.standardBytes) to false
            else -> stringResource(R.string.settings_value_not_added) to true
        }
    StorageRow(
        label = stringResource(R.string.settings_standard_hindi_title),
        value = value,
        status = status,
        tag = SETTINGS_STANDARD_HINDI_TAG,
        supporting = {
            when {
                running -> {
                    DownloadProgress(download)
                }

                offer.onPhone.standard -> {
                    StorageNote(
                        stringResource(
                            if (offer.onPhone.hd) R.string.settings_standard_hindi_unused else R.string.settings_standard_hindi_in_use,
                        ),
                    )
                }

                else -> {
                    StorageNote(offerText)
                }
            }
            if (mine && !offer.onPhone.standard) (download as? PackDownloadState.Failed)?.let { DownloadError(it) }
            BusyNote(offer, ownBusy, HindiModel.SMALL)
        },
        actions =
            when {
                busy -> {
                    null
                }

                running -> {
                    { StorageAction(stringResource(R.string.action_cancel), onCancel) }
                }

                offer.onPhone.standard && offer.onPhone.hd -> {
                    { StorageAction(stringResource(R.string.action_remove), { remove = true }, SETTINGS_STANDARD_HINDI_REMOVE_TAG) }
                }

                !offer.onPhone.standard && offer.standardFiles.isNotEmpty() -> {
                    {
                        StorageAction(
                            stringResource(
                                if (mine &&
                                    download is PackDownloadState.Failed
                                ) {
                                    R.string.export_try_again
                                } else {
                                    R.string.pack_download
                                },
                            ),
                            { confirm = true },
                            SETTINGS_STANDARD_HINDI_DOWNLOAD_TAG,
                        )
                    }
                }

                else -> {
                    null
                }
            },
    )
    if (confirm && !offer.running && offer.standardFiles.isNotEmpty()) {
        HindiDownloadDialog(
            stringResource(R.string.settings_standard_hindi_download_title),
            offerText,
            offer.standardBytes,
            offer.standardRoom,
            onDownload = { onDownload(HindiModel.SMALL) },
            onDismiss = { confirm = false },
        )
    }
    if (remove && !offer.running && !offer.busyRemoving && offer.onPhone.hd && offer.onPhone.standard) {
        RemoveDialog(
            title = stringResource(R.string.settings_standard_hindi_remove_title),
            body = stringResource(R.string.settings_standard_hindi_remove_body, sizeText(offer.onPhone.standardBytes)),
            onRemove = { onRemove(HindiModel.SMALL) },
            onDismiss = { remove = false },
        )
    }
}
