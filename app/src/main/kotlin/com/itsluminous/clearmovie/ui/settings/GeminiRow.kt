package com.itsluminous.clearmovie.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.settings.GeminiState
import com.itsluminous.clearmovie.ui.components.AutoSizeLabel

/** Test tags of Settings' Gemini voices (cm-voice-gemini). */
const val SETTINGS_GEMINI_TAG = "settings_gemini"
const val SETTINGS_GEMINI_NOTICE_TAG = "settings_gemini_notice"
const val SETTINGS_GEMINI_AGREE_TAG = "settings_gemini_agree"
const val SETTINGS_GEMINI_KEY_FIELD_TAG = "settings_gemini_key_field"
const val SETTINGS_GEMINI_KEY_SAVE_TAG = "settings_gemini_key_save"
const val SETTINGS_GEMINI_KEY_TAG = "settings_gemini_key"
const val SETTINGS_GEMINI_KEY_REMOVE_TAG = "settings_gemini_key_remove"
const val SETTINGS_GEMINI_GET_KEY_TAG = "settings_gemini_get_key"

/** Where a Gemini API key is made, in Google AI Studio; opened in the phone's browser, never by the app itself. */
const val GEMINI_KEY_PAGE_URL = "https://aistudio.google.com/apikey"

/** What saving a key came to, for the line under the field. */
enum class GeminiKeySave { SAVED, NOT_A_KEY, FAILED }

/**
 * Settings' Gemini voices (cm-voice-gemini), under Change voice: a switch that turns them on only
 * once the user agrees to the notice (their words go to Google; on the free tier people at Google
 * may read them and Google may use them to improve its products; Google's terms are for people of
 * 18 or older), and their own key, typed in once, kept sealed and shown back only by its last four
 * characters, with Remove. Turning on needs Change voice on; turning off and Remove work always.
 */
@Composable
internal fun GeminiRows(
    state: GeminiState,
    voiceChangeOn: Boolean,
    onAgree: () -> Unit,
    onTurnOff: () -> Unit,
    onSaveKey: (String, (GeminiKeySave) -> Unit) -> Unit,
    onRemoveKey: () -> Unit,
) {
    var notice by rememberSaveable { mutableStateOf(false) }
    GeminiSwitchRow(
        checked = state.on,
        enabled = voiceChangeOn || state.on,
        summary =
            stringResource(
                when {
                    // With Change voice off nothing more can be set up here, only turned off.
                    !voiceChangeOn && (!state.on || state.keyEnd == null) -> R.string.settings_gemini_summary_off

                    state.on && state.keyEnd == null -> R.string.settings_gemini_summary_need_key

                    else -> R.string.settings_gemini_summary
                },
            ),
        onChange = { on -> if (on) notice = true else onTurnOff() },
    )
    // A key is added only while it can be used; with Change voice off, Gemini voices can only be turned off.
    if (state.on && state.keyEnd == null && voiceChangeOn) KeyEntry(onSaveKey)
    state.keyEnd?.let { end -> SavedKey(end, onRemoveKey) }
    if (notice) {
        GeminiNotice(
            onAgree = {
                notice = false
                onAgree()
            },
            onDismiss = { notice = false },
        )
    }
}

@Composable
private fun GeminiSwitchRow(
    checked: Boolean,
    enabled: Boolean,
    summary: String,
    onChange: (Boolean) -> Unit,
) {
    SwitchRow(
        title = stringResource(R.string.settings_gemini_title),
        summary = summary,
        checked = checked,
        enabled = enabled,
        onCheckedChange = onChange,
        modifier = Modifier.testTag(SETTINGS_GEMINI_TAG),
    )
}

/**
 * The key's field: masked as it is typed, with no suggestions, and never kept with the screen (a
 * rotation clears it, so no copy of it goes into the saved state). Save checks only that it can be
 * a key; Google checks it on the first voice made.
 */
@Composable
private fun KeyEntry(onSaveKey: (String, (GeminiKeySave) -> Unit) -> Unit) {
    var key by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<GeminiKeySave?>(null) }
    val context = LocalContext.current
    val save = {
        onSaveKey(key) { r ->
            result = r
            if (r == GeminiKeySave.SAVED) key = ""
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = key,
            onValueChange = {
                key = it.filterNot(Char::isWhitespace).take(KEY_MAX)
                result = null
            },
            label = { Text(stringResource(R.string.settings_gemini_key_label), maxLines = 1) },
            singleLine = true,
            isError = result == GeminiKeySave.NOT_A_KEY || result == GeminiKeySave.FAILED,
            supportingText = {
                Text(
                    stringResource(
                        when (result) {
                            GeminiKeySave.NOT_A_KEY -> R.string.settings_gemini_key_not_a_key
                            GeminiKeySave.FAILED -> R.string.settings_gemini_key_failed
                            else -> R.string.settings_gemini_key_help
                        },
                    ),
                )
            },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
            keyboardActions = KeyboardActions(onDone = { if (key.isNotEmpty()) save() }),
            // Not offered to autofill: a password manager would keep (and sync) its own copy of the key. Best effort: a
            // password manager that reads the screen through accessibility may not honour it.
            modifier =
                Modifier
                    .fillMaxWidth()
                    .semantics { contentDataType = ContentDataType.None }
                    .testTag(SETTINGS_GEMINI_KEY_FIELD_TAG),
        )
        // The two share the row evenly, at one height.
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = { openKeyPage(context) },
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = 48.dp)
                        .testTag(SETTINGS_GEMINI_GET_KEY_TAG),
            ) { AutoSizeLabel(stringResource(R.string.settings_gemini_get_key)) }
            FilledTonalButton(
                onClick = save,
                enabled = key.isNotEmpty(),
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = 48.dp)
                        .testTag(SETTINGS_GEMINI_KEY_SAVE_TAG),
            ) { AutoSizeLabel(stringResource(R.string.settings_gemini_key_save)) }
        }
    }
}

/** The saved key, by its last four characters only, with Remove (asked first). */
@Composable
private fun SavedKey(
    end: String,
    onRemoveKey: () -> Unit,
) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    StorageRow(
        stringResource(R.string.settings_gemini_key_saved),
        stringResource(R.string.settings_gemini_key_end, end),
        tag = SETTINGS_GEMINI_KEY_TAG,
        status = true,
        actions = {
            StorageAction(stringResource(R.string.settings_gemini_key_remove), { confirm = true }, SETTINGS_GEMINI_KEY_REMOVE_TAG)
        },
    )
    if (confirm) {
        RemoveDialog(
            title = stringResource(R.string.settings_gemini_key_remove_title),
            body = stringResource(R.string.settings_gemini_key_remove_body),
            onRemove = onRemoveKey,
            onDismiss = { confirm = false },
        )
    }
}

/**
 * The notice before Gemini voices are turned on: what is sent, to whom, and what Google may do with
 * it, in plain words. Nothing is sent unless the user taps Agree; Cancel leaves them off.
 */
@Composable
internal fun GeminiNotice(
    onAgree: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(SETTINGS_GEMINI_NOTICE_TAG),
        title = { Text(stringResource(R.string.settings_gemini_notice_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    R.string.settings_gemini_notice_sent,
                    R.string.settings_gemini_notice_free_tier,
                    R.string.settings_gemini_notice_age,
                    R.string.settings_gemini_notice_key,
                    R.string.settings_gemini_notice_account,
                    R.string.settings_gemini_notice_off,
                ).forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onAgree,
                modifier = Modifier.heightIn(min = 48.dp).testTag(SETTINGS_GEMINI_AGREE_TAG),
            ) { Text(stringResource(R.string.settings_gemini_agree), maxLines = 1) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.action_cancel), maxLines = 1) }
        },
    )
}

/** Opens Google AI Studio's key page in the phone's browser, or says the phone has no app for web pages. */
private fun openKeyPage(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, GEMINI_KEY_PAGE_URL.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(R.string.settings_no_browser), Toast.LENGTH_LONG).show()
    }
}

/** At most this many characters are taken into the key's field. */
private const val KEY_MAX = 256
