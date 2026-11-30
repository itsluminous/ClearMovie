package com.itsluminous.clearmovie.ui.settings

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.voice.PackDownloadState
import com.itsluminous.clearmovie.ui.components.sizeText

/** Test tag of Storage's Piper Hindi voices row (cm-voice-piper). */
const val SETTINGS_PIPER_TAG = "settings_piper"

/** Test tag of its Download. */
const val SETTINGS_PIPER_DOWNLOAD_TAG = "settings_piper_download"

/** Test tag of its Remove. */
const val SETTINGS_PIPER_REMOVE_TAG = "settings_piper_remove"

/** Test tag of its Licence, and of the licence it shows. */
const val SETTINGS_PIPER_LICENCE_TAG = "settings_piper_licence"
const val SETTINGS_PIPER_LICENCE_TEXT_TAG = "settings_piper_licence_text"

/** The licence and attribution of Piper's voices, in the app's assets. */
const val PIPER_LICENCE_ASSET = "licenses/CC-BY-NC-SA-4.0-piper-hindi.txt"

/** Test tags of the question its Download asks first, and of that question's Download. */
const val SETTINGS_PIPER_CONFIRM_TAG = "settings_piper_confirm"
const val SETTINGS_PIPER_CONFIRM_DOWNLOAD_TAG = "settings_piper_confirm_download"

/**
 * Storage's Piper Hindi voices row (cm-voice-piper), laid out as the Hindi rows are: what they
 * are, their licence (for non-commercial use only) and sizes, with Download, which asks
 * first with the voice pack's own notice for mobile data and room; the download's progress,
 * with Cancel; or that they are added and the room they take, with Remove. While another voice
 * pack download runs, or a part is being removed, it says so and offers nothing to tap.
 */
@Composable
internal fun PiperRow(
    offer: PiperOffer,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    /** False while Settings' Change voice is off (cm-voice-toggle): only Remove, nothing to download. */
    canDownload: Boolean = true,
    /** Another part of the pack is being removed now. */
    otherRemoving: Boolean = false,
    /** A Hindi row shows the download now as its own (one that also brings these voices): it alone offers Cancel. */
    otherClaims: Boolean = false,
) {
    val download = offer.download
    val mine = offer.mine && !otherClaims
    val running = offer.running && mine
    val busy = (offer.running && !mine) || otherRemoving
    var confirm by rememberSaveable { mutableStateOf(false) }
    var remove by rememberSaveable { mutableStateOf(false) }
    var licence by rememberSaveable { mutableStateOf(false) }
    // A download or a removal that starts closes the questions, so they never come back on their own.
    LaunchedEffect(offer.running, offer.removing) {
        if (offer.running || offer.removing) {
            confirm = false
            remove = false
        }
    }
    val offerText =
        stringResource(
            if (offer.withPack) R.string.settings_piper_offer_with_pack else R.string.settings_piper_offer,
            sizeText(offer.bytes),
            sizeText(offer.unpackedBytes),
        )
    val (value, status) =
        when {
            running -> stringResource(R.string.settings_value_downloading) to true
            offer.added -> sizeText(offer.onPhoneBytes) to false
            else -> stringResource(R.string.settings_piper_not_added) to true
        }
    StorageRow(
        label = stringResource(R.string.settings_piper_title),
        value = value,
        status = status,
        tag = SETTINGS_PIPER_TAG,
        supporting = {
            when {
                running -> DownloadProgress(download)
                offer.removing -> StorageNote(stringResource(R.string.settings_hindi_removing))
                offer.added && !canDownload -> StorageNote(stringResource(R.string.settings_piper_added_off))
                offer.added -> StorageNote(stringResource(R.string.settings_piper_added))
                else -> StorageNote(offerText)
            }
            if (mine && offer.files.isNotEmpty()) (download as? PackDownloadState.Failed)?.let { DownloadError(it) }
            // Another download runs: said; another part being removed: that row says so, this one only waits.
            if (offer.running && !mine) StorageNote(stringResource(R.string.settings_hindi_other_download))
        },
        actions =
            when {
                busy || offer.removing -> {
                    null
                }

                running -> {
                    { StorageAction(stringResource(R.string.action_cancel), onCancel) }
                }

                else -> {
                    {
                        // The attribution and full licence, which these voices' licence asks to be given with them.
                        StorageAction(stringResource(R.string.settings_piper_licence), { licence = true }, SETTINGS_PIPER_LICENCE_TAG)
                        if (offer.added) {
                            StorageAction(stringResource(R.string.action_remove), { remove = true }, SETTINGS_PIPER_REMOVE_TAG)
                        }
                        if (offer.files.isNotEmpty() && canDownload) {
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
                                SETTINGS_PIPER_DOWNLOAD_TAG,
                            )
                        }
                    }
                }
            },
    )
    if (confirm && canDownload && !offer.running && offer.files.isNotEmpty()) {
        HindiDownloadDialog(
            stringResource(R.string.settings_piper_download_title),
            offerText,
            offer.bytes,
            offer.room,
            onDownload = onDownload,
            onDismiss = { confirm = false },
            tag = SETTINGS_PIPER_CONFIRM_TAG,
            downloadTag = SETTINGS_PIPER_CONFIRM_DOWNLOAD_TAG,
        )
    }
    if (remove && !offer.running && !offer.removing && offer.added) {
        RemoveDialog(
            title = stringResource(R.string.settings_piper_remove_title),
            body = stringResource(R.string.settings_piper_remove_body, sizeText(offer.onPhoneBytes)),
            onRemove = onRemove,
            onDismiss = { remove = false },
        )
    }
    if (licence) PiperLicenceDialog(onDismiss = { licence = false })
}

/** The Piper voices' licence: their attribution and the CC BY-NC-SA 4.0 legal code, as the app carries them. */
@Composable
private fun PiperLicenceDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text =
        remember(context) {
            runCatching {
                context.assets
                    .open(PIPER_LICENCE_ASSET)
                    .bufferedReader()
                    .use { reflowed(it.readText()) }
            }.getOrDefault("")
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_piper_licence_title)) },
        text = {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.verticalScroll(rememberScrollState()).testTag(SETTINGS_PIPER_LICENCE_TEXT_TAG),
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_close)) }
        },
    )
}

/**
 * [text], a plain-text licence wrapped at about 72 letters, rewrapped for a dialog: the lines of a
 * paragraph are joined, so the screen wraps them; a list item (`- `, `* `, `a. `, `1. `, `(A) `)
 * and a heading line (`Section 1`, `====`, `#`, `Attribution:`) keep their own line.
 */
internal fun reflowed(text: String): String {
    val keeps = Regex("^(- |\\* |[a-z0-9]{1,3}\\. |\\([A-Za-z0-9]{1,4}\\) |Section \\d|=+$|#|[A-Z][A-Za-z ]+:$)")
    return text
        .replace("\r\n", "\n")
        .split(Regex("\n[ \t]*\n"))
        .joinToString("\n\n") { para ->
            val out = StringBuilder()
            for (line in para.lines()) {
                val t = line.trim()
                if (t.isEmpty()) continue
                when {
                    out.isEmpty() -> out.append(t)
                    keeps.containsMatchIn(t) -> out.append('\n').append(t)
                    else -> out.append(' ').append(t)
                }
            }
            out.toString()
        }.trim()
}
