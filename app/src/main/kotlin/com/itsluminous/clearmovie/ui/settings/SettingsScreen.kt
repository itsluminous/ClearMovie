package com.itsluminous.clearmovie.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itsluminous.clearmovie.BuildConfig
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.files.StorageReport
import com.itsluminous.clearmovie.data.settings.GeminiState
import com.itsluminous.clearmovie.domain.model.AppSettings
import com.itsluminous.clearmovie.domain.model.ThemeMode
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.ui.components.sizeText
import com.itsluminous.clearmovie.ui.theme.isDynamicColorSupported

/** Settings wired to its view model and to the per-app language. */
@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val loaded by viewModel.settings.collectAsStateWithLifecycle()
    val storage by viewModel.storage.collectAsStateWithLifecycle()
    val voicePack by viewModel.voicePackBytes.collectAsStateWithLifecycle()
    val hindiHd by viewModel.hindiHd.collectAsStateWithLifecycle()
    val piper by viewModel.piper.collectAsStateWithLifecycle()
    val crash by viewModel.crash.collectAsStateWithLifecycle()
    val voiceChange by viewModel.voiceChangeOn.collectAsStateWithLifecycle()
    val gemini by viewModel.gemini.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    val settings = loaded ?: return
    val context = LocalContext.current
    val languages = remember(context) { AppLanguage.options(context) }
    // Held as state, not only re-read on recreation: choosing "Phone language"
    // while the phone already speaks the chosen language changes nothing on
    // screen, so the activity is not recreated and the radio must move itself.
    var selectedLanguage by remember(languages) { mutableStateOf(AppLanguage.selectedTag(languages.map { it.tag })) }
    SettingsScreen(
        settings = settings,
        dynamicColorSupported = isDynamicColorSupported,
        languages = languages,
        selectedLanguageTag = selectedLanguage,
        versionName = BuildConfig.VERSION_NAME,
        onBack = onBack,
        onThemeModeSelected = viewModel::setThemeMode,
        onDynamicColorChanged = viewModel::setDynamicColor,
        onLanguageSelected = { tag ->
            selectedLanguage = tag
            AppLanguage.select(tag)
        },
        storage = storage,
        onOpenProjectPage = { openProjectPage(context) },
        voicePackBytes = voicePack,
        onRemoveVoicePack = viewModel::removeVoicePack,
        hindiHd = hindiHd,
        onDownloadHindi = viewModel::downloadHindi,
        onCancelDownload = viewModel::cancelDownload,
        onRemoveHindi = viewModel::removeHindi,
        piper = piper,
        onDownloadPiper = viewModel::downloadPiper,
        onRemovePiper = viewModel::removePiper,
        crashAtMs = crash?.atMs,
        onShareCrash = { crash?.let { shareCrash(context, it.text) } },
        voiceChange = voiceChange,
        voiceChangeSupported = viewModel.voiceChangeSupported,
        onVoiceChange = viewModel::setVoiceChange,
        gemini = gemini,
        onGeminiAgree = viewModel::agreeGemini,
        onGeminiOff = viewModel::turnOffGemini,
        onGeminiSaveKey = viewModel::saveGeminiKey,
        onGeminiRemoveKey = viewModel::removeGeminiKey,
    )
}

/** Test tag of About's Share crash details. */
const val SETTINGS_CRASH_TAG = "settings_share_crash"

/**
 * Shares the last crash's text (cm-crash-after-media-pick) through the app the user picks: ClearMovie has no
 * internet permission, so this is the only way a crash reaches anyone, and only when the user sends it.
 */
internal fun shareCrash(
    context: Context,
    text: String,
) {
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.settings_crash_subject))
            .putExtra(Intent.EXTRA_TEXT, text)
    // The system's share sheet is always there; should a phone have none, the row just does nothing.
    try {
        context.startActivity(Intent.createChooser(send, context.getString(R.string.settings_crash_share)))
    } catch (e: ActivityNotFoundException) {
        Unit
    }
}

/** ClearMovie's page on GitHub, which About's version opens (cm-home-presets). */
const val PROJECT_PAGE_URL = "https://github.com/itsluminous/ClearMovie"

/** Test tag of Storage's Preset files row. */
const val SETTINGS_STORAGE_PRESETS_TAG = "settings_storage_presets"

/** Test tag of Storage's Remove voice pack. */
const val SETTINGS_REMOVE_PACK_TAG = "settings_remove_voice_pack"

/** Test tag of the Change voice switch row (cm-voice-toggle). */
const val SETTINGS_VOICE_CHANGE_TAG = "settings_voice_change"

/** Test tag of About's version row. */
const val SETTINGS_VERSION_TAG = "settings_version"

/**
 * The intent that opens [PROJECT_PAGE_URL] in the phone's browser: a fixed
 * address, to an app that opens web links, so ClearMovie itself does not go
 * online for it (it uses the internet only for the voice pack download and,
 * once the user turns them on, Gemini voices).
 */
fun projectPageIntent(): Intent = Intent(Intent.ACTION_VIEW, PROJECT_PAGE_URL.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)

/** Opens [projectPageIntent], or says the phone has no app for web pages. */
internal fun openProjectPage(context: Context) {
    try {
        context.startActivity(projectPageIntent())
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(R.string.settings_no_browser), Toast.LENGTH_LONG).show()
    }
}

/** Test tag of the scrolling settings column. */
const val SETTINGS_LIST_TAG = "settings_list"

/**
 * Settings: Theme, Colours from wallpaper, Language, Voice (Change voice,
 * cm-voice-toggle, and Gemini voices with the user's own key, cm-voice-gemini), Storage and About, whose version opens ClearMovie's page
 * on GitHub. Presets are made and edited from Home (cm-home-presets). With
 * Change voice off, Storage shows the voice pack, Hindi HD and standard
 * Hindi only for what is on the phone, to remove it, with nothing to
 * download. Stateless.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    dynamicColorSupported: Boolean,
    languages: List<LanguageOption>,
    selectedLanguageTag: String?,
    versionName: String,
    onBack: () -> Unit,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onDynamicColorChanged: (Boolean) -> Unit,
    onLanguageSelected: (String?) -> Unit,
    storage: StorageReport? = null,
    onOpenProjectPage: () -> Unit = {},
    voicePackBytes: Long = 0L,
    onRemoveVoicePack: () -> Unit = {},
    hindiHd: HindiHdOffer? = null,
    onDownloadHindi: (HindiModel) -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onRemoveHindi: (HindiModel) -> Unit = {},
    /** The Piper Hindi voices' row (cm-voice-piper); null where the pack cannot run or has none. */
    piper: PiperOffer? = null,
    onDownloadPiper: () -> Unit = {},
    onRemovePiper: () -> Unit = {},
    /** When ClearMovie last crashed, if a crash is kept: About then offers to share it. */
    crashAtMs: Long? = null,
    onShareCrash: () -> Unit = {},
    /** Settings' Change voice; null until read (the row waits for it). */
    voiceChange: Boolean? = true,
    voiceChangeSupported: Boolean = true,
    onVoiceChange: (Boolean) -> Unit = {},
    /** Gemini voices (cm-voice-gemini); null until read (its rows wait for it). */
    gemini: GeminiState? = null,
    onGeminiAgree: () -> Unit = {},
    onGeminiOff: () -> Unit = {},
    onGeminiSaveKey: (String, (GeminiKeySave) -> Unit) -> Unit = { _, _ -> },
    onGeminiRemoveKey: () -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier =
                    Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxWidth()
                        .testTag(SETTINGS_LIST_TAG)
                        .verticalScroll(rememberScrollState()),
            ) {
                SectionHeader(stringResource(R.string.settings_section_theme))
                Column(Modifier.selectableGroup()) {
                    ThemeMode.entries.forEach { mode ->
                        RadioRow(
                            label = stringResource(mode.labelRes()),
                            selected = settings.themeMode == mode,
                            onClick = { onThemeModeSelected(mode) },
                        )
                    }
                }
                SwitchRow(
                    title = stringResource(R.string.settings_dynamic_color),
                    summary =
                        stringResource(
                            if (dynamicColorSupported) {
                                R.string.settings_dynamic_color_summary
                            } else {
                                R.string.settings_dynamic_color_unavailable
                            },
                        ),
                    checked = dynamicColorSupported && settings.dynamicColor,
                    enabled = dynamicColorSupported,
                    onCheckedChange = onDynamicColorChanged,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))

                SectionHeader(stringResource(R.string.settings_section_language))
                Column(Modifier.selectableGroup()) {
                    RadioRow(
                        label = stringResource(R.string.language_system),
                        selected = selectedLanguageTag == null,
                        onClick = { onLanguageSelected(null) },
                    )
                    languages.forEach { language ->
                        RadioRow(
                            label = language.nativeName,
                            selected = selectedLanguageTag == language.tag,
                            onClick = { onLanguageSelected(language.tag) },
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))

                if (voiceChange != null) {
                    SectionHeader(stringResource(R.string.settings_section_voice))
                    // Also where the voice pack cannot run (cm-voice-phone-tts): the phone's own voices may, and the
                    // switch hides them too. The pack's own rows below still follow whether it runs.
                    SwitchRow(
                        title = stringResource(R.string.settings_voice_change),
                        summary = stringResource(R.string.settings_voice_change_summary),
                        checked = voiceChange,
                        enabled = true,
                        onCheckedChange = onVoiceChange,
                        modifier = Modifier.testTag(SETTINGS_VOICE_CHANGE_TAG),
                    )
                    // Gemini voices (cm-voice-gemini): shown with Change voice on, and whenever they are on or a key is
                    // saved, so they can always be turned off and the key removed.
                    gemini?.let { g ->
                        if (voiceChange || g.on || g.keyEnd != null) {
                            GeminiRows(g, voiceChange, onGeminiAgree, onGeminiOff, onGeminiSaveKey, onGeminiRemoveKey)
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                }

                if (storage != null) {
                    SectionHeader(stringResource(R.string.settings_section_storage))
                    StorageRow(
                        stringResource(R.string.settings_storage_presets),
                        sizeText(storage.presetBytes),
                        tag = SETTINGS_STORAGE_PRESETS_TAG,
                    )
                    StorageRow(stringResource(R.string.settings_storage_copied), sizeText(storage.projects.sumOf { it.copiedBytes }))
                    StorageRow(
                        stringResource(R.string.settings_storage_cache),
                        sizeText(storage.cacheBytes),
                        supporting = { StorageNote(stringResource(R.string.settings_storage_cache_note)) },
                    )
                    if (voicePackBytes > 0) {
                        var confirm by rememberSaveable { mutableStateOf(false) }
                        // Its size counts the Hindi speech recognition the rows below list on their own.
                        val hindiListed =
                            hindiHd != null && hindiHd.model != HindiModel.SMALL && (hindiHd.onPhone.hd || hindiHd.onPhone.standard)
                        StorageRow(
                            stringResource(R.string.settings_storage_voice_pack),
                            sizeText(voicePackBytes),
                            supporting = {
                                // Piper's voices (cm-voice-piper) are counted in it too, once they are here.
                                val piperListed = piper?.added == true
                                when {
                                    hindiListed && piperListed -> R.string.settings_storage_voice_pack_includes_all
                                    hindiListed -> R.string.settings_storage_voice_pack_includes
                                    piperListed -> R.string.settings_storage_voice_pack_includes_piper
                                    else -> null
                                }?.let { StorageNote(stringResource(it)) }
                            },
                            // Not while Piper's voices are being removed (cm-voice-piper): the pack is busy.
                            actions =
                                if (piper?.removing == true) {
                                    null
                                } else {
                                    {
                                        StorageAction(
                                            stringResource(R.string.settings_remove_voice_pack),
                                            { confirm = true },
                                            SETTINGS_REMOVE_PACK_TAG,
                                        )
                                    }
                                },
                        )
                        if (confirm) {
                            RemoveDialog(
                                title = stringResource(R.string.settings_remove_voice_pack_title),
                                body = stringResource(R.string.settings_remove_voice_pack_body, sizeText(voicePackBytes)),
                                onRemove = onRemoveVoicePack,
                                onDismiss = { confirm = false },
                            )
                        }
                    }
                    // Change voice off: nothing more to download, so a Hindi row shows only for Hindi that is on the
                    // phone, to remove it, as the voice pack's own row above does; with no pack here, neither shows.
                    val voicesOn = voiceChangeSupported && voiceChange == true
                    hindiHd?.let { offer ->
                        if (voicesOn ||
                            offer.onPhone.hd
                        ) {
                            HindiHdRow(
                                offer,
                                onDownloadHindi,
                                onCancelDownload,
                                onRemoveHindi,
                                canDownload = voicesOn,
                                otherBusy = piper?.removing == true,
                            )
                        }
                        // Where the phone runs Hindi HD, standard Hindi is the other choice (cm-hindi-hd-choice).
                        if (offer.model != HindiModel.SMALL && (voicesOn || offer.onPhone.standard)) {
                            StandardHindiRow(offer, onDownloadHindi, onCancelDownload, onRemoveHindi, otherBusy = piper?.removing == true)
                        }
                    }
                    // Piper's Hindi voices (cm-voice-piper), by the same rule: with Change voice off, only while here.
                    piper?.let { offer ->
                        if (voicesOn || offer.added) {
                            PiperRow(
                                offer,
                                onDownloadPiper,
                                onCancelDownload,
                                onRemovePiper,
                                canDownload = voicesOn,
                                otherRemoving = hindiHd?.busyRemoving == true,
                                otherClaims = hindiHd?.downloadFor != null,
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                }

                SectionHeader(stringResource(R.string.settings_section_about))
                crashAtMs?.let { CrashRow(it, onShareCrash) }
                VersionRow(versionName, onOpenProjectPage)
                Spacer(Modifier.heightIn(min = 16.dp))
            }
        }
    }
}

private fun ThemeMode.labelRes(): Int =
    when (this) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    }

/** Share crash details, with when ClearMovie closed; the whole row shares. */
@Composable
private fun CrashRow(
    atMs: Long,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val at =
        remember(atMs, context) {
            DateUtils.formatDateTime(
                context,
                atMs,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
            )
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(SETTINGS_CRASH_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = stringResource(R.string.settings_crash_share), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(R.string.settings_crash_line, at),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_share),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The version, with a line saying it opens ClearMovie on GitHub; the whole row is the link. */
@Composable
private fun VersionRow(
    versionName: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(SETTINGS_VERSION_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = stringResource(R.string.settings_version, versionName), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(R.string.settings_version_link),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_open_in_new),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/** A full-width radio row: the whole row is the touch target (at least 56 dp tall). */
@Composable
private fun RadioRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(16.dp))
        Text(text = label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun SwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
