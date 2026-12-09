package com.itsluminous.clearmovie.ui.home

import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.data.project.ProjectSummary
import com.itsluminous.clearmovie.domain.model.PresetId
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.ui.components.AutoSizeLabel
import com.itsluminous.clearmovie.ui.components.labelHeight
import com.itsluminous.clearmovie.ui.layout.AdaptiveScreen
import com.itsluminous.clearmovie.ui.preset.presetName

/** Test tag of Home's "?", which opens the help. */
const val HOME_HELP_TAG = "home_help"

/** Test tag of the home screen's scrolling grid. */
const val HOME_LIST_TAG = "home_list"

private val MIN_CARD_WIDTH = 340.dp

/**
 * What the share variant of the preset pick says at the top (cm-share):
 * "Getting your photos and videos ready" until [ready], then "N photos and
 * videos are ready", and a line for each kind of item that was left out.
 * With sounds (cm-share-into-movie): [withSounds] while they are got
 * ready, then a line for the [music] and the [voice] sounds and the row each
 * is on ("N sounds are ready" on top when nothing else was shared).
 */
data class ShareHeader(
    val ready: Boolean,
    val items: Int,
    val notMedia: Int = 0,
    val unreadable: Int = 0,
    val overLimit: Int = 0,
    val limit: Int = 0,
    val music: Int = 0,
    val voice: Int = 0,
    val withSounds: Boolean = false,
)

/** Test tag of the share header. */
const val SHARE_HEADER_TAG = "share_header"

/**
 * Home and preset pick (ARCHITECTURE section 11.1): "Make a new video", then
 * a card per preset (with "N files missing, tap to fix" when a file is
 * gone), Start without a preset and New preset; with no presets yet, New
 * preset comes first (cm-home-presets). Then "My videos". Every card is a
 * [HomeCard], a video's size (cm-home-preset-size); every card under "Make
 * a new video" is one height (that of the tallest), so none stands out.
 * One column on a phone held upright, two or three on wider windows.
 * Stateless.
 *
 * With [share] it is the share variant (section 11.12): the shared items'
 * header above the presets, a Cancel button instead of Settings and no New
 * preset; the cards wait until the items are ready. With no presets it
 * offers Start without a preset alone. Under them, [videos] (My videos
 * without the share's own draft) come under "Or add them to one of your
 * videos" (cm-share-into-movie), and none of the heading shows without one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    presets: List<PresetCard>?,
    videos: List<ProjectSummary>,
    busy: Boolean,
    onPreset: (PresetId) -> Unit,
    onStartBlank: () -> Unit,
    onVideo: (ProjectId) -> Unit,
    onOpenSettings: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    share: ShareHeader? = null,
    onCancelShare: () -> Unit = {},
    onEditPreset: ((PresetId) -> Unit)? = null,
    onNewPreset: (() -> Unit)? = null,
    onOpenHelp: (() -> Unit)? = null,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                navigationIcon = {
                    if (share != null) {
                        IconButton(onClick = onCancelShare) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.action_cancel))
                        }
                    }
                },
                actions = {
                    // The help's "?" left of Settings (cm-tut-in-app-help); neither in the share's pick.
                    if (share == null && onOpenHelp != null) {
                        IconButton(onClick = onOpenHelp, modifier = Modifier.testTag(HOME_HELP_TAG)) {
                            Icon(
                                painter = painterResource(R.drawable.ic_help),
                                contentDescription = stringResource(R.string.action_help),
                            )
                        }
                    }
                    if (share == null) {
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings),
                                contentDescription = stringResource(R.string.action_settings),
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        AdaptiveScreen(Modifier.fillMaxSize().padding(padding)) { window ->
            // Wide windows get more columns, but never so narrow that a card's words are squeezed onto many lines.
            val columns = (maxWidth / MIN_CARD_WIDTH).toInt().coerceIn(1, window.columns)
            val enabled = !busy && share?.ready != false
            val newPreset = onNewPreset?.takeIf { share == null }
            val edit = onEditPreset?.takeIf { share == null }
            val noPresets = presets?.isEmpty() == true
            // Every card shown under the heading, in the order shown: with no presets, New preset first.
            val cards =
                buildList {
                    presets.orEmpty().forEach {
                        add(
                            CardWords(
                                presetName(it.preset),
                                presetLine(it.state),
                                trailing = edit != null,
                            ),
                        )
                    }
                    val blank =
                        CardWords(stringResource(R.string.home_start_blank), stringResource(R.string.home_start_blank_body), label = true)
                    val new =
                        newPreset?.let {
                            CardWords(
                                stringResource(R.string.preset_new),
                                stringResource(R.string.preset_new_body),
                                label = true,
                            )
                        }
                    if (noPresets && new != null) add(new)
                    add(blank)
                    if (!noPresets && new != null) add(new)
                }
            val cardHeight = rememberCardHeight(cards, maxWidth, columns)
            Column(Modifier.fillMaxSize()) {
                // Busy, the shared items not ready, or the presets still being read.
                if (busy || share?.ready == false || presets == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = rememberLazyGridState(),
                    contentPadding = PaddingValues(LIST_PADDING),
                    horizontalArrangement = Arrangement.spacedBy(LIST_GAP),
                    verticalArrangement = Arrangement.spacedBy(LIST_GAP),
                    modifier = Modifier.fillMaxSize().testTag(HOME_LIST_TAG),
                ) {
                    if (share != null) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "share") { ShareHeaderView(share) }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        // Choosing a preset for shared items, unless there is none to choose.
                        Heading(stringResource(if (share != null && !noPresets) R.string.share_choose_preset else R.string.home_new_video))
                    }
                    // The cards wait for the presets (the moving bar says they are being read), as their order depends on them.
                    if (presets != null) {
                        val newPresetCard: () -> Unit = {
                            if (newPreset != null) {
                                item(key = "new-preset") {
                                    ActionCard(
                                        title = stringResource(R.string.preset_new),
                                        body = stringResource(R.string.preset_new_body),
                                        icon = R.drawable.ic_add,
                                        enabled = !busy,
                                        minHeight = cardHeight,
                                        tag = NEW_PRESET_TAG,
                                        onClick = newPreset,
                                    )
                                }
                            }
                        }
                        if (noPresets) newPresetCard()
                        items(presets, key = { "preset-" + it.preset.id.value }) { card ->
                            // Editing is offered from the launcher's pick only, never while choosing a preset for shared items.
                            PresetCardView(
                                card,
                                enabled = enabled,
                                minHeight = cardHeight,
                                onClick = { onPreset(card.preset.id) },
                                onEdit = edit?.let { { it(card.preset.id) } },
                            )
                        }
                        item(key = "blank") { BlankCard(enabled = enabled, minHeight = cardHeight, onClick = onStartBlank) }
                        if (!noPresets) newPresetCard()
                    }
                    if (share != null) {
                        // Adding the shared items to one of My videos instead (cm-share-into-movie), newest first.
                        if (videos.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "share-videos") {
                                Heading(stringResource(R.string.share_add_to_video), Modifier.padding(top = 8.dp))
                            }
                            items(videos, key = { "video-" + it.id.value }) { video ->
                                VideoCard(video, enabled = enabled, onClick = { onVideo(video.id) })
                            }
                        }
                        return@LazyVerticalGrid
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Heading(stringResource(R.string.home_my_videos), Modifier.padding(top = 8.dp))
                    }
                    if (videos.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                stringResource(R.string.home_empty_title),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(videos, key = { "video-" + it.id.value }) { video ->
                        VideoCard(video, enabled = !busy, onClick = { onVideo(video.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareHeaderView(header: ShareHeader) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag(SHARE_HEADER_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        val soundsOnly = header.ready && header.items == 0 && header.music + header.voice > 0
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(
                        when {
                            // The icon of the row the sounds go on, as the row question showed it.
                            soundsOnly && header.music == 0 -> R.drawable.ic_record_voice

                            soundsOnly -> R.drawable.ic_music_note

                            else -> R.drawable.ic_photo_library
                        },
                    ),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(32.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    when {
                        soundsOnly -> {
                            pluralStringResource(
                                R.plurals.share_ready_sounds,
                                header.music + header.voice,
                                header.music + header.voice,
                            )
                        }

                        header.ready -> {
                            pluralStringResource(R.plurals.share_ready, header.items, header.items)
                        }

                        header.withSounds -> {
                            stringResource(R.string.share_getting_ready_all)
                        }

                        else -> {
                            stringResource(R.string.share_getting_ready)
                        }
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.semantics { heading() },
                )
            }
            val note = MaterialTheme.typography.bodyLarge
            val color = MaterialTheme.colorScheme.onPrimaryContainer
            // Where the sounds will go: nothing is in a video yet.
            if (header.ready && header.music > 0) {
                Text(pluralStringResource(R.plurals.share_ready_music, header.music, header.music), style = note, color = color)
            }
            if (header.ready && header.voice > 0) {
                Text(pluralStringResource(R.plurals.share_ready_voice, header.voice, header.voice), style = note, color = color)
            }
            // Only sounds: a video made from them has no length until photos or videos are added (cm-share-into-movie).
            if (soundsOnly) Text(stringResource(R.string.share_sounds_only_note), style = note, color = color)
            if (header.notMedia > 0) {
                Text(pluralStringResource(R.plurals.share_skipped_not_media, header.notMedia, header.notMedia), style = note, color = color)
            }
            if (header.unreadable > 0) {
                Text(
                    pluralStringResource(R.plurals.share_skipped_unreadable, header.unreadable, header.unreadable),
                    style = note,
                    color = color,
                )
            }
            if (header.overLimit > 0) {
                Text(
                    pluralStringResource(R.plurals.share_skipped_over_limit, header.overLimit, header.overLimit, header.limit),
                    style = note,
                    color = color,
                )
            }
        }
    }
}

@Composable
private fun Heading(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
private fun PresetCardView(
    card: PresetCard,
    enabled: Boolean,
    minHeight: Dp,
    onClick: () -> Unit,
    onEdit: (() -> Unit)?,
) {
    val name = presetName(card.preset)
    val warn = card.state is PresetCard.State.Missing
    HomeCard(
        onClick = onClick,
        enabled = enabled,
        minHeight = minHeight,
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        leading = {
            when {
                // A file is missing: the warning takes the picture's place, so the line under the name keeps its room.
                warn -> LeadingIcon(R.drawable.ic_warning, tint = MaterialTheme.colorScheme.error)

                card.thumbnail != null -> Thumb(card.thumbnail.asImageBitmap())

                // No files yet, so no picture: a picture's place.
                else -> LeadingIcon(R.drawable.ic_image)
            }
        },
        title = { NameText(name) },
        supporting = {
            SupportingText(
                presetLine(card.state),
                if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer,
            )
        },
        trailing =
            onEdit?.let {
                {
                    IconButton(onClick = it, enabled = enabled, modifier = Modifier.testTag(presetEditTag(card.preset.id))) {
                        Icon(
                            painterResource(R.drawable.ic_edit),
                            contentDescription = stringResource(R.string.preset_edit_for, name),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            },
    )
}

/** The line under a preset's name: ready, needs setup, or how many files are missing. */
@Composable
private fun presetLine(state: PresetCard.State): String =
    when (state) {
        PresetCard.State.Ready -> stringResource(R.string.home_preset_ready)
        PresetCard.State.NeedsSetup -> stringResource(R.string.home_preset_needs_setup)
        is PresetCard.State.Missing -> pluralStringResource(R.plurals.home_preset_missing, state.count, state.count)
    }

@Composable
private fun BlankCard(
    enabled: Boolean,
    minHeight: Dp,
    onClick: () -> Unit,
) {
    ActionCard(
        title = stringResource(R.string.home_start_blank),
        body = stringResource(R.string.home_start_blank_body),
        icon = R.drawable.ic_photo_library,
        enabled = enabled,
        minHeight = minHeight,
        tag = BLANK_TAG,
        onClick = onClick,
    )
}

/** A card with an icon instead of a picture: Start without a preset, New preset. */
@Composable
private fun ActionCard(
    title: String,
    body: String,
    icon: Int,
    enabled: Boolean,
    minHeight: Dp,
    tag: String,
    onClick: () -> Unit,
) {
    HomeCard(
        onClick = onClick,
        enabled = enabled,
        minHeight = minHeight,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.testTag(tag),
        leading = { LeadingIcon(icon) },
        // The app's own words: drawn smaller before they take a second line, as a label is.
        title = { AutoSizeLabel(title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium) },
        supporting = { SupportingText(body, MaterialTheme.colorScheme.onSurfaceVariant) },
    )
}

@Composable
private fun VideoCard(
    video: ProjectSummary,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val date = remember(video.updatedAt) { DateUtils.formatDateTime(context, video.updatedAt, DateUtils.FORMAT_SHOW_DATE) }
    HomeCard(
        onClick = onClick,
        enabled = enabled,
        minHeight = CARD_MIN_HEIGHT,
        containerColor = null,
        leading = { MovieIcon() },
        title = { NameText(video.name ?: stringResource(R.string.home_video_draft, date)) },
        supporting = { SupportingText(stringResource(R.string.home_video_edited, date), MaterialTheme.colorScheme.onSurfaceVariant) },
    )
}

/**
 * One card on Home (cm-home-preset-size): a preset, Start without a
 * preset, New preset and a video are all this card, so they are one size:
 * a 40 dp picture or icon, then the name in titleMedium (it wraps when it
 * must, and is never cut) over a line of bodyMedium (it shrinks first), at least
 * [CARD_MIN_HEIGHT] tall, and [minHeight] when the cards it sits with need
 * more. A [trailing] button (a preset's Edit) sits in the card's end
 * padding, so its icon ends as far from the edge as the words do
 * elsewhere. [containerColor] null keeps the card's default colour.
 */
@Composable
private fun HomeCard(
    onClick: () -> Unit,
    enabled: Boolean,
    minHeight: Dp,
    containerColor: Color?,
    leading: @Composable () -> Unit,
    title: @Composable () -> Unit,
    supporting: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
        colors = containerColor?.let { CardDefaults.cardColors(containerColor = it) } ?: CardDefaults.cardColors(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = maxOf(minHeight, CARD_MIN_HEIGHT))
                .padding(start = CARD_PADDING, end = if (trailing != null) TRAILING_END_PADDING else CARD_PADDING)
                .padding(vertical = CARD_PADDING),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(LEADING_SIZE), contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(LEADING_GAP))
            Column(Modifier.weight(1f)) {
                title()
                supporting()
            }
            trailing?.invoke()
        }
    }
}

/** A preset's or a video's name: the user's own words, so it wraps when it must rather than shrinking, and is never cut. */
@Composable
private fun NameText(name: String) {
    Text(name, style = MaterialTheme.typography.titleMedium)
}

/**
 * The line under a card's name, in the app's own words (Ready, Changed on a date, what a card does): as a
 * label, it is drawn smaller before it takes a second line, so a card stays a video card's height wherever it can.
 */
@Composable
private fun SupportingText(
    text: String,
    color: Color,
) {
    AutoSizeLabel(text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = color)
}

/** A 24 dp icon in the card's 40 dp picture slot, as big on screen as a video card's film. */
@Composable
private fun LeadingIcon(
    icon: Int,
    tint: Color = MaterialTheme.colorScheme.primary,
) {
    Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(ICON_SIZE))
}

/** A video card's film. Its drawing has room around it (it is the app icon's), so it fills the whole 40 dp slot. */
@Composable
private fun MovieIcon() {
    Icon(
        painterResource(R.drawable.ic_movie),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(LEADING_SIZE),
    )
}

/** The words of one card under "Make a new video", for working out their one height. */
private data class CardWords(
    val title: String,
    val body: String,
    /** The title is the app's own words, drawn with [AutoSizeLabel]; a name, drawn as it is, otherwise. */
    val label: Boolean = false,
    /** The card has an Edit button beside its words. */
    val trailing: Boolean = false,
)

/**
 * The one height of the cards under "Make a new video", [columns] to a row
 * in a list [listWidth] wide: [CARD_MIN_HEIGHT], a video card's, unless one
 * card's words need more (large text, a long name, a long line in Hindi),
 * and then that card's, so none stands out.
 */
@Composable
private fun rememberCardHeight(
    cards: List<CardWords>,
    listWidth: Dp,
    columns: Int,
): Dp {
    val measurer = rememberTextMeasurer()
    val title = MaterialTheme.typography.titleMedium
    val body = MaterialTheme.typography.bodyMedium
    val density = LocalDensity.current
    return remember(cards, listWidth, columns, title, body, density) {
        with(density) {
            // In whole pixels, as the grid and each padding round them: the grid shares out what is left after its
            // padding and gaps, giving the pixels left over to its first cells, so this floor is the narrowest cell;
            // then each card's paddings round on their own.
            val gridPx = listWidth.roundToPx() - LIST_PADDING.roundToPx() * 2 - LIST_GAP.roundToPx() * (columns - 1)
            val cellPx = gridPx / columns
            cards
                .maxOfOrNull { c ->
                    val endPx = if (c.trailing) EDIT_BUTTON.roundToPx() + TRAILING_END_PADDING.roundToPx() else CARD_PADDING.roundToPx()
                    val wordsPx =
                        (cellPx - CARD_PADDING.roundToPx() - LEADING_SIZE.roundToPx() - LEADING_GAP.roundToPx() - endPx)
                            .coerceAtLeast(
                                1,
                            )
                    val titleHeight =
                        if (c.label) {
                            labelHeight(measurer, c.title, title, wordsPx)
                        } else {
                            measurer.measure(c.title, title, constraints = Constraints.fixedWidth(wordsPx)).size.height
                        }
                    val bodyHeight = labelHeight(measurer, c.body, body, wordsPx)
                    val wordsHeight = (titleHeight + bodyHeight).toDp()
                    CARD_PADDING * 2 + maxOf(wordsHeight, LEADING_SIZE, if (c.trailing) EDIT_BUTTON else 0.dp)
                }?.coerceAtLeast(CARD_MIN_HEIGHT) ?: CARD_MIN_HEIGHT
        }
    }
}

/** Every Home card is at least this tall: a video card with a one-line name. */
private val CARD_MIN_HEIGHT = 80.dp
private val CARD_PADDING = 16.dp

/** The end padding beside a 48 dp Edit button: its 24 dp icon then ends 16 dp from the card's edge, as the words do. */
private val TRAILING_END_PADDING = 4.dp
private val LEADING_SIZE = 40.dp
private val LEADING_GAP = 16.dp
private val ICON_SIZE = 24.dp

/** The list's padding and the gap between its cards. */
private val LIST_PADDING = 16.dp
private val LIST_GAP = 16.dp

/** The room a preset card's Edit button takes beside its name. */
private val EDIT_BUTTON = 48.dp

/** Test tag of the New preset card. */
const val NEW_PRESET_TAG = "new_preset"

/** Test tag of a preset card's Edit button. */
fun presetEditTag(id: PresetId) = "preset_edit_${id.value}"

/** Test tag of the Start without a preset card. */
const val BLANK_TAG = "start_blank"

/** A preset's picture, as big as a video card's film: a frame from its intro (or frame), cropped to the slot. */
@Composable
private fun Thumb(picture: ImageBitmap) {
    Image(
        picture,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(LEADING_SIZE).clip(RoundedCornerShape(8.dp)),
    )
}
