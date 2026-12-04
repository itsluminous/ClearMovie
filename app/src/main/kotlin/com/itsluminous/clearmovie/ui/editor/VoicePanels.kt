package com.itsluminous.clearmovie.ui.editor

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.voice.PackDownloadError
import com.itsluminous.clearmovie.data.voice.PackDownloadState
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.BuiltInVoice
import com.itsluminous.clearmovie.domain.model.GeminiVoice
import com.itsluminous.clearmovie.domain.model.Limits
import com.itsluminous.clearmovie.domain.model.PhoneLocale
import com.itsluminous.clearmovie.domain.model.PhoneVoice
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.WordsSource
import com.itsluminous.clearmovie.domain.voice.HindiModel
import com.itsluminous.clearmovie.domain.voice.VoicePackFile
import com.itsluminous.clearmovie.domain.voice.VoicePackManifest
import com.itsluminous.clearmovie.ui.components.AutoSizeLabel
import com.itsluminous.clearmovie.ui.components.MAX_LABEL_LINES
import com.itsluminous.clearmovie.ui.components.MIN_LABEL_FONT_SIZE
import com.itsluminous.clearmovie.ui.components.PackDownloadNotice
import com.itsluminous.clearmovie.ui.components.durationText
import com.itsluminous.clearmovie.ui.components.rememberNetwork
import com.itsluminous.clearmovie.ui.components.sizeText
import com.itsluminous.clearmovie.work.VoicePackNotifications

// The voice choice (cm-voice-choice): the voice sheet Record voice opens (cm-voice-pick-sheet), the voice item's
// panel, typed words, and the voice pack dialog.

const val VOICE_CHOICE_TAG = "voice_choice"
const val VOICE_LANGUAGE_TAG = "voice_language"
const val VOICE_MAKE_TAG = "voice_make"
const val VOICE_TYPED_TAG = "voice_typed_text"
const val VOICE_PACK_DIALOG_TAG = "voice_pack_dialog"
const val VOICE_PACK_DOWNLOAD_TAG = "voice_pack_download"
const val VOICE_PACK_ADD_TAG = "voice_pack_add"
const val VOICE_PACK_PROGRESS_TAG = "voice_pack_progress"
const val VOICE_PACK_HIDE_TAG = "voice_pack_hide"
const val VOICE_PACK_CANCEL_TAG = "voice_pack_cancel"
const val VOICE_PACK_BROWSER_TAG = "voice_pack_browser"
const val VOICE_PACK_WARNING_TAG = "voice_pack_warning"
const val TYPE_WORDS_OPTION = "type_words"
const val VOICE_PICK_CONTINUE_TAG = "voice_pick_continue"

/** A voice's name, as the menu shows it (a phone voice without its number, [voiceLabel]). */
fun VoiceChoice.labelRes(): Int =
    when (this) {
        is BuiltInVoice -> {
            when (this) {
                BuiltInVoice.NONE -> R.string.voice_none
                BuiltInVoice.BRITISH_MALE -> R.string.voice_british_male
                BuiltInVoice.BRITISH_FEMALE -> R.string.voice_british_female
                BuiltInVoice.INDIAN_MALE -> R.string.voice_indian_male
                BuiltInVoice.INDIAN_FEMALE -> R.string.voice_indian_female
                BuiltInVoice.AMERICAN_MALE -> R.string.voice_american_male
                BuiltInVoice.AMERICAN_FEMALE -> R.string.voice_american_female
            }
        }

        is GeminiVoice -> {
            when (this) {
                GeminiVoice.MALE -> R.string.voice_gemini_male
                GeminiVoice.FEMALE -> R.string.voice_gemini_female
                GeminiVoice.MALE_2 -> R.string.voice_gemini_male_2
                GeminiVoice.FEMALE_2 -> R.string.voice_gemini_female_2
            }
        }

        is PhoneVoice -> {
            when (locale) {
                PhoneLocale.HINDI -> R.string.voice_phone_hindi
                PhoneLocale.INDIAN_ENGLISH -> R.string.voice_phone_indian_english
                PhoneLocale.BRITISH_ENGLISH -> R.string.voice_phone_british_english
                PhoneLocale.AMERICAN_ENGLISH -> R.string.voice_phone_american_english
            }
        }
    }

/**
 * The group [voice] starts in [options] (cm-voice-phone-tts): the voice pack's first voice and the
 * phone's first, named only when the menu has both, so a novice sees where each comes from.
 */
@Composable
private fun voiceGroup(
    voice: VoiceChoice,
    options: List<VoiceChoice>,
    menu: VoiceMenu,
): String? {
    // Headers only when the menu has voices of both groups.
    if (menu.voices
            .mapNotNull { it.source.groupRes() }
            .distinct()
            .size < 2
    ) {
        return null
    }
    val group = voice.source.groupRes() ?: return null
    return if (options.firstOrNull { it.source.groupRes() == group } == voice) stringResource(group) else null
}

/**
 * The menu group a voice of this source is listed in: the voice pack's own, the phone's, or Google
 * Gemini's (cm-voice-gemini, made online).
 */
private fun VoiceChoice.Source.groupRes(): Int? =
    when (this) {
        VoiceChoice.Source.PACK -> R.string.voice_group_pack
        VoiceChoice.Source.PHONE -> R.string.voice_group_phone
        VoiceChoice.Source.GEMINI -> R.string.voice_group_gemini
        VoiceChoice.Source.NONE -> null
    }

/**
 * A voice's name in [menu] (cm-voice-phone-tts): a phone voice is named by its language and region,
 * with a number when the phone has more than one of them ("Phone voice, Hindi 2"), since engines do
 * not say whether a voice is male or female.
 */
@Composable
fun voiceLabel(
    voice: VoiceChoice,
    menu: VoiceMenu,
): String {
    val base = stringResource(voice.labelRes())
    val n = (voice as? PhoneVoice)?.let(menu::number) ?: return base
    return stringResource(R.string.voice_numbered, base, n)
}

private fun SpokenLanguage.labelRes(): Int =
    when (this) {
        SpokenLanguage.ENGLISH -> R.string.voice_language_english
        SpokenLanguage.HINDI -> R.string.voice_language_hindi
    }

/**
 * A Material exposed dropdown: a read-only field that opens a menu of [options]. A long value or
 * item first shrinks to fit (to 10 sp), then takes a second line ([AutoSizeLabel]). [group] names
 * the group an option starts (shown above it as a header, after a divider), or null.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Dropdown(
    label: String,
    value: T,
    options: List<T>,
    name: @Composable (T) -> String,
    tag: String,
    onPick: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    supporting: String? = null,
    group: @Composable (T) -> String? = { null },
) {
    var open by remember { mutableStateOf(false) }
    val shown = name(value)
    ExposedDropdownMenuBox(expanded = open && enabled, onExpandedChange = { if (enabled) open = it }, modifier = modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // The value's room: the field less its 16dp start padding, the trailing icon's 48dp and the 4dp beside it.
            val style = fittedStyle(shown, LocalTextStyle.current, maxWidth - 16.dp - 48.dp - 4.dp)
            OutlinedTextField(
                value = shown,
                onValueChange = {},
                readOnly = true,
                enabled = enabled,
                singleLine = style.fit == FieldFit.FITS,
                maxLines = MAX_LABEL_LINES,
                textStyle = style.style,
                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingText = supporting?.let { { Text(it) } },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled).testTag(tag),
            )
        }
        ExposedDropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, o ->
                group(o)?.let { g ->
                    if (i > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(
                        g,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            Modifier
                                .padding(ExposedDropdownMenuDefaults.ItemContentPadding)
                                .padding(vertical = 8.dp)
                                .semantics { heading() },
                    )
                }
                DropdownMenuItem(
                    text = { AutoSizeLabel(name(o), Modifier.fillMaxWidth()) },
                    onClick = {
                        open = false
                        onPick(o)
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                    modifier = Modifier.testTag("${tag}_${o.toString().lowercase()}"),
                )
            }
        }
    }
}

/** How a dropdown's value is drawn: at [style]'s size when it fits on one line ([fit] [FITS]), else smaller. */
private class FieldFit(
    val style: TextStyle,
    val fit: Int,
) {
    companion object {
        const val FITS = 0
        const val SHRUNK = 1
    }
}

/**
 * [text] in [style] if it fits [width] on one line; else the largest size, in half points down to
 * [MIN_LABEL_FONT_SIZE], at which it does; else that smallest size, on up to two lines.
 */
@Composable
private fun fittedStyle(
    text: String,
    style: TextStyle,
    width: Dp,
): FieldFit {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(text, style, width, density) {
        // Two pixels in hand, as the labels keep: the field's paddings round either way.
        val px = (with(density) { width.roundToPx() } - 2).coerceAtLeast(1)

        fun fits(s: TextStyle) =
            measurer.measure(text, s, maxLines = 1, constraints = Constraints(maxWidth = px)).let { !it.hasVisualOverflow }
        if (!style.fontSize.isSp || fits(style)) return@remember FieldFit(style, FieldFit.FITS)
        var size = style.fontSize.value
        while (size - 0.5f >= MIN_LABEL_FONT_SIZE.value) {
            size -= 0.5f
            val s = style.copy(fontSize = size.sp, lineHeight = (size * 1.25f).sp)
            if (fits(s)) return@remember FieldFit(s, FieldFit.SHRUNK)
        }
        FieldFit(style.copy(fontSize = MIN_LABEL_FONT_SIZE, lineHeight = (MIN_LABEL_FONT_SIZE.value * 1.25f).sp), FieldFit.SHRUNK)
    }
}

/**
 * "Language" and, under it, "Voice in the video" (the voices listed are those that say the language),
 * one above the other (cm-voice-pick-sheet: the language first). The language shows whenever there is
 * a voice to choose.
 */
@Composable
internal fun VoiceFields(
    voice: VoiceChoice,
    language: SpokenLanguage,
    menu: VoiceMenu,
    onVoice: (VoiceChoice) -> Unit,
    onLanguage: (SpokenLanguage) -> Unit,
    allowNone: Boolean = true,
    /** For a recording (the voice sheet, or a recorded item): where its words cannot be found, that is said. */
    forRecording: Boolean = true,
    voiceTag: String = VOICE_CHOICE_TAG,
    languageTag: String = VOICE_LANGUAGE_TAG,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Always while there is a voice to choose, so a language whose voices are all elsewhere can be left again.
        if (menu.any) {
            Dropdown(
                label = stringResource(R.string.voice_language_label),
                value = language,
                options = SpokenLanguage.entries,
                name = { stringResource(it.labelRes()) },
                tag = languageTag,
                onPick = onLanguage,
            )
        }
        val options = menu.forLanguage(language, allowNone)
        Dropdown(
            label = stringResource(R.string.voice_in_video),
            value = voice,
            options = options,
            name = { voiceLabel(it, menu) },
            tag = voiceTag,
            onPick = onVoice,
            enabled = menu.any,
            supporting =
                when {
                    !menu.any -> stringResource(R.string.voice_not_on_phone)

                    // Typed words with no voice picked yet (only voices made online are offered): say what is missing,
                    // or that no voice here says the language.
                    !allowNone && voice == VoiceChoice.NONE && options.isNotEmpty() -> stringResource(R.string.voice_choose_one)

                    !allowNone && options.isEmpty() -> stringResource(R.string.voice_none_for_language)

                    // A phone voice where the pack cannot run: typed words only, said before a recording is made.
                    forRecording && !voice.usesPack && menu.pack.isEmpty() -> stringResource(R.string.voice_words_not_on_phone)

                    // Gemini's voices are made online (cm-voice-gemini): said beside them, every time.
                    voice.source == VoiceChoice.Source.GEMINI -> stringResource(R.string.voice_gemini_note)

                    else -> null
                },
            group = { voiceGroup(it, options, menu) },
        )
    }
}

/**
 * The voice sheet (cm-voice-pick-sheet): Record voice on a voice row, with Change voice on, first
 * asks the language and then the voice the recording is said in (No change keeps it as recorded),
 * then Continue opens the recording panel. What is picked is kept with the video, so the next
 * recording starts there. A voice job running holds Continue back, as the row's sheet did, unless
 * No change is picked: a recording kept as recorded needs no engine.
 */
@Composable
internal fun VoicePickPanel(
    open: OpenPanel,
    playheadMs: Long,
    voices: VoiceChoiceController,
    onRecord: (Long) -> Unit,
    onCancel: () -> Unit,
) {
    val voice by voices.choice.collectAsState()
    val language by voices.language.collectAsState()
    val menu by voices.menu.collectAsState()
    val work by voices.work.collectAsState()
    LaunchedEffect(Unit) { voices.refreshVoices() }
    val at = open.atMs ?: playheadMs
    val ready = work == null || voice == VoiceChoice.NONE
    PanelTitle(stringResource(R.string.record_voice), onDone = null, onCancel = onCancel)
    // Each pick is kept with the video as it is made, as the voice row's sheet kept it before.
    VoiceFields(voice, language, menu, voices::choose, voices::speakIn)
    Text(
        if (ready) stringResource(R.string.record_voice_body, durationText(at * 1000)) else stringResource(R.string.voice_wait_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
    Button(
        onClick = {
            voices.takeShownChoice()
            onRecord(at)
        },
        enabled = ready,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .heightIn(min = 48.dp)
                .testTag(VOICE_PICK_CONTINUE_TAG),
    ) { Text(stringResource(R.string.action_continue), maxLines = 1) }
}

/** The panel of a voice item: its voice, the words it says (to check or type), and Make voice. */
@Composable
internal fun VoiceItemPanel(
    clip: AudioClip,
    voices: VoiceChoiceController,
    onDone: () -> Unit,
) {
    val over = clip.voiceOver
    val typed = over?.source == WordsSource.TYPED
    var language by rememberSaveable(clip.id.value) { mutableStateOf(over?.language ?: voices.language.value) }
    // The item's voice. Words waiting for a voice offer the one they were found for, a new item the sheet's;
    // an item set to "My recording" shows that.
    val menu by voices.menu.collectAsState()
    var voice by rememberSaveable(clip.id.value, stateSaver = VoiceSaver) {
        mutableStateOf(
            when {
                over == null -> voices.menu.value.fallback(voices.choice.value, language)
                over.voice != VoiceChoice.NONE -> over.voice
                else -> voices.pendingVoice(clip.id)?.let { voices.menu.value.fallback(it, language) } ?: VoiceChoice.NONE
            },
        )
    }
    val available by voices.availability.collectAsState()
    val phrases =
        remember(clip.id.value, over?.phrases) { mutableStateListOf<String>().apply { addAll(over?.phrases.orEmpty().map { it.text }) } }
    val work by voices.work.collectAsState()
    val busy = work != null
    // Once this item's voice is made, the panel closes and the timeline shows again; if it could not be made, the
    // panel stays with its words (a note says why).
    var voicing by rememberSaveable(clip.id.value) { mutableStateOf(false) }
    val played = clip.voiceOver?.generated ?: clip.media
    var playedBefore by rememberSaveable(clip.id.value) { mutableStateOf<String?>(null) }
    LaunchedEffect(work, played) {
        val mine = (work as? VoiceWork.Voicing)?.clipId == clip.id
        if (mine && !voicing) {
            voicing = true
            playedBefore = played.toString()
        } else if (voicing && work == null) {
            voicing = false
            if (played.toString() != playedBefore) onDone()
        }
    }
    PanelTitle(stringResource(R.string.voice_panel_title), onDone = null, onCancel = onDone)
    VoiceFields(
        voice,
        language,
        menu,
        onVoice = {
            voice = it
            // The words are here: only the voices and engine are needed (nothing for a phone voice).
            if (it != VoiceChoice.NONE) voices.askForPack(if (phrases.isEmpty()) language else null, it)
        },
        onLanguage = {
            language = it
            voice = menu.fallback(voice, it)
        },
        allowNone = !typed,
        forRecording = !typed,
    )
    LaunchedEffect(Unit) { voices.refreshVoices() }
    if (voice != VoiceChoice.NONE || phrases.isNotEmpty()) {
        Text(
            stringResource(R.string.voice_accuracy_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        over?.phrases.orEmpty().forEachIndexed { i, p ->
            if (i < phrases.size) {
                OutlinedTextField(
                    value = phrases[i],
                    onValueChange = { phrases[i] = it.take(Limits.MAX_TEXT_LENGTH) },
                    label = { Text(stringResource(R.string.voice_phrase_label, durationText(p.startMs * 1000)), maxLines = 1) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("voice_phrase_$i"),
                )
            }
        }
    }
    VoiceStatusLine(voices, clip.id)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!typed) {
            OutlinedButton(
                onClick = { voices.recognize(clip.id, language, voice) },
                enabled = !busy && available,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.voice_find_words), maxLines = 2) }
        }
        Button(
            onClick = {
                val texts = over?.phrases.orEmpty().mapIndexed { i, p -> VoicePhrase(p.startMs, phrases.getOrElse(i) { p.text }) }
                voices.makeVoice(clip.id, texts, voice, language)
                if (voice == VoiceChoice.NONE) onDone()
            },
            enabled = !busy && (voice == VoiceChoice.NONE || phrases.any { it.isNotBlank() }),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(VOICE_MAKE_TAG),
        ) { Text(stringResource(if (voice == VoiceChoice.NONE) R.string.voice_use_recording else R.string.voice_make), maxLines = 2) }
    }
}

/** Keeps a voice item panel's voice with the screen by its id (cm-voice-phone-tts: a phone voice is not an enum). */
private val VoiceSaver = Saver<VoiceChoice, String>(save = { it.id }, restore = { VoiceChoice.fromId(it) ?: VoiceChoice.NONE })

/** Type the words: what the voice should say, said as a new item from the sheet's time. */
@Composable
internal fun TypeWordsPanel(
    open: OpenPanel,
    playheadMs: Long,
    voices: VoiceChoiceController,
    onDone: () -> Unit,
) {
    val chosen by voices.choice.collectAsState()
    val chosenLanguage by voices.language.collectAsState()
    val menu by voices.menu.collectAsState()
    // Typed words need a voice: the one picked, else the first made on the phone. A voice made online (Gemini) is
    // never picked for the user: with only those offered, none is, and Make voice waits for a pick.
    val typedVoice =
        chosen.takeIf { it != VoiceChoice.NONE && it.speaks(chosenLanguage) }
            ?: menu.forLanguage(chosenLanguage, allowNone = false).firstOrNull { it.source != VoiceChoice.Source.GEMINI }
            ?: VoiceChoice.NONE
    var text by rememberSaveable { mutableStateOf("") }
    val work by voices.work.collectAsState()
    val at = open.atMs ?: playheadMs
    // When the typed words go on the timeline the editor closes the panel (its Inserted event); stopped, or not
    // said, the panel stays with the words (cm-voice-progress).
    PanelTitle(stringResource(R.string.voice_type_words), onDone = null, onCancel = onDone)
    VoiceFields(
        typedVoice,
        chosenLanguage,
        menu,
        onVoice = voices::choose,
        onLanguage = voices::speakIn,
        allowNone = false,
        forRecording = false,
    )
    OutlinedTextField(
        value = text,
        onValueChange = { text = it.take(TYPED_MAX) },
        label = { Text(stringResource(R.string.voice_typed_hint), maxLines = 1) },
        supportingText = { Text(stringResource(R.string.voice_typed_from, durationText(at * 1000))) },
        minLines = 2,
        enabled = work == null,
        modifier = Modifier.fillMaxWidth().testTag(VOICE_TYPED_TAG),
    )
    VoiceStatusLine(voices, null)
    Button(
        onClick = { voices.makeTyped(open.trackId, at, text, typedVoice, chosenLanguage) },
        enabled = work == null && text.isNotBlank() && menu.has(typedVoice) && typedVoice != VoiceChoice.NONE,
        modifier =
            Modifier
                .fillMaxWidth()
                // The panel's own 8dp is under it: no more, so Make voice shows whole at a larger display size too.
                .padding(top = 8.dp)
                .heightIn(min = 48.dp)
                .testTag(VOICE_MAKE_TAG),
    ) { Text(stringResource(R.string.voice_make)) }
}

/** Making a voice, or, while Google's limit is waited out (cm-gemini-rate-limit), the seconds left. */
@Composable
private fun voicingText(work: VoiceWork.Voicing): String =
    if (work.waitS != null) voiceWorkText(work) else stringResource(R.string.voice_working_voice)

/** What the engine is doing, with its progress. */
@Composable
private fun WorkLine(work: VoiceWork?) {
    if (work == null) return
    val (text, done) =
        when (work) {
            is VoiceWork.Recognizing -> stringResource(R.string.voice_working_words) to work.done
            is VoiceWork.Voicing -> voicingText(work) to work.done.takeIf { work.waitS == null }
            is VoiceWork.AddingPack -> stringResource(R.string.pack_adding) to work.done
            is VoiceWork.Stopping -> stringResource(R.string.voice_stopping) to null
        }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        if (done == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ done }, Modifier.fillMaxWidth())
    }
}

/**
 * The voice pack dialog (cm-voice-pack-download): what it is, how big, and
 * Download, which downloads it in the app; then its progress (Hide keeps it
 * going in the background, Cancel stops it), or why it stopped, with Try
 * again. "Download in the browser instead" keeps the older way: the steps,
 * the files' links, and Add the downloaded files. Its state lives in
 * [voices], so it is as it was after a rotation or a trip to the browser.
 */
@Composable
internal fun VoicePackDialog(voices: VoiceChoiceController) {
    val ask by voices.packAsk.collectAsState()
    val work by voices.work.collectAsState()
    val download by voices.download.collectAsState()
    val context = LocalContext.current
    // Registered whether or not the dialog shows, so files picked just before the app was stopped still arrive.
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            val resolver = context.contentResolver
            voices.addPackFiles(uris.map { uri -> { resolver.openInputStream(uri) } })
        }
    val current = ask ?: return
    val network = rememberNetwork()
    val downloadBytes = current.files.sumOf { it.bytes }
    val unpacked = current.files.sumOf { it.unpackedBytes }

    fun size(b: Long) = sizeText(context, b)

    fun open(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // No browser: the steps still name the page, so it can be opened elsewhere.
        }
    }
    val running = download is PackDownloadState.Waiting || download is PackDownloadState.Running
    val failed = download as? PackDownloadState.Failed
    val mode =
        when {
            running -> PackMode.PROGRESS
            current.steps -> PackMode.STEPS
            failed != null -> PackMode.ERROR
            else -> PackMode.CONFIRM
        }
    AlertDialog(
        // Outside the dialog: while it downloads, the dialog hides and the download goes on.
        onDismissRequest = {
            when {
                running -> voices.hidePack()
                work == null -> voices.dismissPack()
            }
        },
        title = {
            Text(
                stringResource(
                    when (mode) {
                        PackMode.CONFIRM -> R.string.pack_title
                        PackMode.PROGRESS -> R.string.pack_downloading_title
                        PackMode.ERROR -> R.string.pack_failed_title
                        PackMode.STEPS -> R.string.pack_steps_title
                    },
                ),
            )
        },
        text = {
            // Scrolls on a short screen, or with large text: the Hindi choice makes the dialog taller.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (mode) {
                    PackMode.CONFIRM -> {
                        Text(stringResource(packBody(current.files), size(downloadBytes), size(unpacked)))
                        if (current.hindi != null) HindiChoice(current, ::size, voices::chooseHindi)
                        Text(stringResource(R.string.pack_privacy))
                        PackDownloadNotice(network, downloadBytes, current.room, ::size, Modifier.testTag(VOICE_PACK_WARNING_TAG))
                        BrowserInstead {
                            open(VoicePackManifest.folderUrl(voices.folderOf(current.files.first())))
                            voices.useBrowser()
                        }
                    }

                    PackMode.PROGRESS -> {
                        val progress = (download as? PackDownloadState.Running)?.progress
                        val line =
                            when {
                                progress?.checking == true -> {
                                    stringResource(R.string.pack_checking)
                                }

                                progress != null && progress.total > 0 -> {
                                    stringResource(
                                        R.string.pack_progress,
                                        size(progress.done),
                                        size(progress.total),
                                    )
                                }

                                !network.connected -> {
                                    stringResource(R.string.pack_waiting)
                                }

                                else -> {
                                    stringResource(R.string.pack_starting)
                                }
                            }
                        if (progress != null && progress.total > 0 && !progress.checking) {
                            LinearProgressIndicator(
                                { (progress.done.toFloat() / progress.total).coerceIn(0f, 1f) },
                                Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag(VOICE_PACK_PROGRESS_TAG),
                            )
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag(VOICE_PACK_PROGRESS_TAG))
                        }
                        Text(line)
                        Text(stringResource(R.string.pack_keep_editing), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    PackMode.ERROR -> {
                        // The other Hindi stays to choose: standard Hindi may fit where Hindi HD did not.
                        if (current.hindi != null) HindiChoice(current, ::size, voices::chooseHindi)
                        val error = failed?.error ?: PackDownloadError.FAILED
                        val missing = (failed?.missingBytes?.takeIf { it > 0 } ?: current.room).takeIf { it > 0 }
                        Text(
                            if (error == PackDownloadError.NO_SPACE) {
                                missing?.let { stringResource(R.string.pack_error_space, size(it)) }
                                    ?: stringResource(R.string.pack_no_space)
                            } else {
                                stringResource(VoicePackNotifications.errorText(error))
                            },
                        )
                        BrowserInstead {
                            open(VoicePackManifest.folderUrl(voices.folderOf(current.files.first())))
                            voices.useBrowser()
                        }
                    }

                    PackMode.STEPS -> {
                        Text(stringResource(R.string.pack_steps_body))
                        // A split zip (Hindi HD) is listed piece by piece: each is a file of its own on the page.
                        current.files.forEach { f ->
                            val pieces = f.pieces.ifEmpty { null }
                            f.downloads.forEachIndexed { i, name ->
                                TextButton(
                                    onClick = { open(VoicePackManifest.downloadUrl(voices.folderOf(f), name)) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.pack_file_line, name, size(pieces?.get(i)?.bytes ?: f.bytes)),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        current.files.map { voices.folderOf(it) }.distinct().forEach {
                            Text(VoicePackManifest.folderUrl(it), style = MaterialTheme.typography.bodySmall)
                        }
                        WorkLine(work)
                    }
                }
            }
        },
        confirmButton = {
            when (mode) {
                PackMode.CONFIRM, PackMode.ERROR -> {
                    TextButton(
                        onClick = voices::downloadPack,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(VOICE_PACK_DOWNLOAD_TAG),
                    ) { AutoSizeLabel(stringResource(if (mode == PackMode.ERROR) R.string.export_try_again else R.string.pack_download)) }
                }

                PackMode.PROGRESS -> {
                    TextButton(onClick = voices::hidePack, modifier = Modifier.heightIn(min = 48.dp).testTag(VOICE_PACK_HIDE_TAG)) {
                        AutoSizeLabel(stringResource(R.string.export_hide))
                    }
                }

                PackMode.STEPS -> {
                    TextButton(
                        onClick = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                        enabled = work == null,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(VOICE_PACK_ADD_TAG),
                    ) { AutoSizeLabel(stringResource(R.string.pack_add_files)) }
                }
            }
        },
        dismissButton = {
            if (mode == PackMode.PROGRESS) {
                TextButton(onClick = voices::cancelDownload, modifier = Modifier.heightIn(min = 48.dp).testTag(VOICE_PACK_CANCEL_TAG)) {
                    AutoSizeLabel(stringResource(R.string.action_cancel))
                }
            } else {
                TextButton(onClick = voices::dismissPack, enabled = work == null, modifier = Modifier.heightIn(min = 48.dp)) {
                    AutoSizeLabel(stringResource(R.string.media_access_not_now))
                }
            }
        },
        modifier = Modifier.testTag(VOICE_PACK_DIALOG_TAG),
    )
}

private enum class PackMode { CONFIRM, PROGRESS, ERROR, STEPS }

/**
 * What the pack dialog says it downloads: the voice pack while its voices file is among [files], or
 * when only the engine is missing. Without the voices file (they are here, or another source's
 * voice is used), the files only find a recording's words (speech recognition, with the engine when
 * it is missing too, such as Hindi HD alone), and the dialog says so, naming the language when there
 * is one, beside the same size.
 */
@StringRes
internal fun packBody(files: List<VoicePackFile>): Int {
    val speech = files.map { it.part }.filter { it != VoicePackFile.ENGINE }
    val hindi = VoicePackFile.HINDI_HD_SPEECH_PARTS + VoicePackFile.SPEECH_HI
    return when {
        speech.isEmpty() || VoicePackFile.VOICES in speech -> R.string.pack_body
        speech.all { it in hindi } -> R.string.pack_body_hindi_words
        speech.all { it == VoicePackFile.SPEECH_EN } -> R.string.pack_body_english_words
        else -> R.string.pack_body_words
    }
}

/** Test tag of the pack dialog's choice of [model] for Hindi speech recognition (cm-hindi-hd-choice). */
fun hindiOptionTag(model: HindiModel) = "voice_pack_hindi_${model.name.lowercase()}"

/**
 * The pack dialog's choice of Hindi speech recognition (cm-hindi-hd-choice), on a phone that
 * runs Hindi HD: Hindi HD (with the two extra Indian voices, when they are not here yet) or
 * standard Hindi, each with what it adds to the download, and the recommended one marked.
 * One radio row each; the whole row is the target.
 */
@Composable
private fun HindiChoice(
    ask: PackAsk,
    size: (Long) -> String,
    onChoose: (HindiModel) -> Unit,
) {
    Text(
        stringResource(R.string.pack_hindi_choice_title),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 8.dp),
    )
    Column(Modifier.selectableGroup()) {
        ask.hindiOptions.forEach { option ->
            val selected = option.model == ask.hindi
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(selected = selected, onClick = { onChoose(option.model) }, role = Role.RadioButton)
                    .padding(vertical = 8.dp)
                    .testTag(hindiOptionTag(option.model)),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                RadioButton(selected = selected, onClick = null)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(if (option.model == HindiModel.SMALL) R.string.pack_hindi_standard else R.string.pack_hindi_hd),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (option.model == ask.hindiRecommended) {
                            Text(
                                stringResource(R.string.pack_hindi_recommended),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                        }
                    }
                    Text(
                        stringResource(
                            when {
                                option.model == HindiModel.SMALL -> R.string.pack_hindi_standard_body
                                option.model == HindiModel.FULL -> R.string.pack_hindi_hd_full_plain
                                else -> R.string.pack_hindi_hd_light_plain
                            },
                            size(option.bytes),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** The older way, kept as a fallback: download the files in the browser and add them. */
@Composable
private fun BrowserInstead(onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        // Lined up with the text above it; a little room at the end, so a Hindi mark past the last letter is not cut.
        contentPadding = PaddingValues(start = 0.dp, end = 8.dp),
        modifier = Modifier.heightIn(min = 48.dp).testTag(VOICE_PACK_BROWSER_TAG),
    ) {
        AutoSizeLabel(stringResource(R.string.pack_use_browser))
    }
}

private const val TYPED_MAX = 4000
