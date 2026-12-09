package com.itsluminous.clearmovie.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.Clip
import com.itsluminous.clearmovie.domain.model.FramePlace
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.PictureView
import com.itsluminous.clearmovie.domain.model.Spot
import com.itsluminous.clearmovie.domain.model.setFramePlace
import com.itsluminous.clearmovie.domain.model.setView
import com.itsluminous.clearmovie.ui.components.AutoSizeLabel
import com.itsluminous.clearmovie.ui.components.rememberLabelLines
import kotlin.math.abs
import kotlin.math.roundToInt

/** Test tag of a place choice in the Position panel of a frame, photo or video: [axis] "x" or "y", [at] 0, 1 or 2. */
fun placeChoiceTag(
    axis: String,
    at: Int,
) = "place_choice_${axis}_$at"

/** Test tag of the Position panel's size (a frame) or zoom (a photo or video) slider. */
const val PLACE_SIZE_TAG = "place_size"

/** Test tag of the Position panel's Back to normal. */
const val PLACE_RESET_TAG = "place_reset"

/**
 * Position for a frame, or for a photo or video on MAIN (cm-place-others): the same as dragging and pinching it on
 * the preview, for anyone who would rather tap. Its size (a frame: 30% to its full size) or zoom (a photo or video:
 * 100% to 400%), where it sits across (left, middle, right) and up and down (top, middle, bottom), and Back to
 * normal. Each choice shows at once on the preview, where the item can also be dragged and pinched; the panel follows
 * those too, since it reads the item as it is now. The whole visit is one undo step: Done keeps it, Cancel takes it
 * back. A place is shown chosen only while the item is exactly there.
 */
@Composable
internal fun PlacePanel(
    clip: Clip,
    callbacks: EditorCallbacks,
    close: () -> Unit,
    room: Pair<Boolean, Boolean> = true to true,
) {
    val frame = clip as? OverlayClip
    val picture = clip as? MediaClip
    if (frame == null && picture == null) return
    val key = placeMergeKey(clip.id)
    val place = frame?.place ?: FramePlace()
    val view = picture?.view ?: PictureView.PLAIN
    val spot = if (frame != null) place.spot else view.spot
    // Which ways it can move at its size now: a choice that would move nothing is not offered (shown greyed).
    val (roomX, roomY) = room

    fun at(next: Spot) {
        if (frame != null) {
            val wanted = place.copy(spot = next)
            if (wanted != place) callbacks.editMerged(key) { setFramePlace(clip.id, wanted) }
        } else {
            val wanted = view.copy(spot = next)
            if (wanted != view) callbacks.editMerged(key) { setView(clip.id, wanted) }
        }
    }
    PanelTitle(
        stringResource(if (frame != null) R.string.pip_title else R.string.place_picture_title),
        onDone = {
            callbacks.endMerge()
            close()
        },
        onCancel = {
            callbacks.revertMerge(key)
            close()
        },
    )
    Text(
        stringResource(if (frame != null) R.string.place_frame_hint else R.string.place_picture_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp),
    )
    if (frame != null) {
        val percent = (place.scale * 100).toFloat()
        val shown = stringResource(R.string.pip_size, percent.roundToInt())
        PlaceSlider(shown, percent, (FramePlace.MIN_SCALE * 100).toFloat()..(FramePlace.MAX_SCALE * 100).toFloat()) {
            val wanted = place.copy(scale = (it / 100.0).coerceIn(FramePlace.MIN_SCALE, FramePlace.MAX_SCALE))
            if (wanted != place) callbacks.editMerged(key) { setFramePlace(clip.id, wanted) }
        }
    } else {
        val percent = (view.zoom * 100).toFloat()
        val shown = stringResource(R.string.place_zoom, percent.roundToInt())
        PlaceSlider(shown, percent, (PictureView.MIN_ZOOM * 100).toFloat()..(PictureView.MAX_ZOOM * 100).toFloat()) {
            val wanted = view.copy(zoom = (it / 100.0).coerceIn(PictureView.MIN_ZOOM, PictureView.MAX_ZOOM))
            if (wanted != view) callbacks.editMerged(key) { setView(clip.id, wanted) }
        }
    }
    PlaceRow(
        stringResource(R.string.place_across),
        listOf(R.string.place_left, R.string.caption_place_middle, R.string.place_right),
        spot.x,
        "x",
        roomX,
    ) { at(spot.copy(x = it)) }
    PlaceRow(
        stringResource(R.string.place_up_down),
        listOf(R.string.caption_place_top, R.string.caption_place_middle, R.string.caption_place_bottom),
        spot.y,
        "y",
        roomY,
    ) { at(spot.copy(y = it)) }
    Spacer(Modifier.height(8.dp))
    val plain = if (frame != null) frame.place == null else picture?.view == null
    OutlinedButton(
        onClick = {
            callbacks.editMerged(key) { if (frame != null) setFramePlace(clip.id, null) else setView(clip.id, null) }
        },
        enabled = !plain,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(PLACE_RESET_TAG),
    ) { Text(stringResource(R.string.place_reset)) }
    Spacer(Modifier.height(8.dp))
}

/**
 * One way to place it: its [title], then three choices for 0, the middle and 1 of [value]; the one it is at is chosen.
 * Without [room] (it can't move that way at its size) the choices are greyed out and none is shown chosen.
 */
@Composable
private fun PlaceRow(
    title: String,
    labels: List<Int>,
    value: Double,
    axis: String,
    room: Boolean,
    onPick: (Double) -> Unit,
) {
    Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp))
    val names = labels.map { stringResource(it) }
    val style = MaterialTheme.typography.titleMedium
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // A third of the row less the gaps and the chip's own padding: every chip as tall as the tallest label needs.
        val lines = rememberLabelLines(names, style, (maxWidth - 16.dp) / 3 - CHIP_PADDING, LocalDensity.current)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            names.forEachIndexed { i, name ->
                val target = i / 2.0
                FilterChip(
                    selected = room && abs(value - target) < CHOSEN,
                    onClick = { onPick(target) },
                    enabled = room,
                    label = {
                        // Shrinks to fit a third of the width (large text on a narrow phone) instead of being cut.
                        AutoSizeLabel(name, style = style, textAlign = TextAlign.Center, lines = lines, modifier = Modifier.fillMaxWidth())
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(placeChoiceTag(axis, i)),
                )
            }
        }
    }
}

/** A chip's label padding, both sides together (Material 3's FilterChip: 8 dp each side). */
private val CHIP_PADDING = 16.dp

/** A size or zoom slider in steps of 5%, labelled with its value. */
@Composable
private fun PlaceSlider(
    shown: String,
    percent: Float,
    range: ClosedFloatingPointRange<Float>,
    onPercent: (Float) -> Unit,
) {
    Text(shown, style = MaterialTheme.typography.bodyLarge)
    Slider(
        value = percent.coerceIn(range),
        onValueChange = { onPercent(((it / 5).roundToInt() * 5).toFloat().coerceIn(range)) },
        valueRange = range,
        modifier =
            Modifier.fillMaxWidth().testTag(PLACE_SIZE_TAG).semantics {
                contentDescription = shown
                stateDescription = shown
            },
    )
}

/** How near a place is to a choice for that choice to show as chosen. */
private const val CHOSEN = 1e-6
