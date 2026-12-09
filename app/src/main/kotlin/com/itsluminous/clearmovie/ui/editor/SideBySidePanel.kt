package com.itsluminous.clearmovie.ui.editor

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.SplitSide
import com.itsluminous.clearmovie.domain.model.setPip
import kotlin.math.roundToInt

/** Test tags of the Side by side panel (cm-split-screen). */
const val SIDE_SMALL_TAG = "side_by_side_small"
const val SIDE_SHARE_TAG = "side_by_side_share"

fun sideTag(side: SplitSide) = "side_by_side_${side.name.lowercase()}"

/**
 * Where a picture-in-picture item shows against the main row (cm-split-screen): as a small picture, or sharing the
 * picture on the left, the right, the top or the bottom, and how much of it it takes. Each choice shows at once on the
 * preview, where the line between the two can also be dragged; the panel follows that too, since it reads the item as
 * it is now. The whole visit is one undo step, with the step Side by side made when it opened: Done keeps it, Cancel
 * takes it back.
 */
@Composable
internal fun SideBySidePanel(
    clip: MediaClip,
    canvasAspect: Double,
    callbacks: EditorCallbacks,
    close: () -> Unit,
) {
    val pip = clip.pip ?: PipPlacement.DEFAULT
    val split = pip.sideBySide
    val key = pipMergeKey(clip.id)

    fun place(next: PipPlacement) {
        if (next != pip) callbacks.editMerged(key) { setPip(clip.id, next) }
    }
    PanelTitle(
        stringResource(R.string.side_by_side_title),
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
        stringResource(R.string.side_by_side_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp),
    )
    val start = split ?: SideBySide.startingFrom(pip, canvasAspect)
    for ((side, label) in listOf(
        SplitSide.LEFT to R.string.side_by_side_left,
        SplitSide.RIGHT to R.string.side_by_side_right,
        SplitSide.TOP to R.string.side_by_side_top,
        SplitSide.BOTTOM to R.string.side_by_side_bottom,
    )) {
        // The icons fill the right half or the bottom one: mirrored, they show the left and the top.
        val flip =
            Modifier.graphicsLayer {
                scaleX = if (side == SplitSide.LEFT) -1f else 1f
                scaleY = if (side == SplitSide.TOP) -1f else 1f
            }
        Choice(
            stringResource(label),
            null,
            split?.side == side,
            if (side.across) R.drawable.ic_side_by_side else R.drawable.ic_top_and_bottom,
            sideTag(side),
            iconModifier = flip,
        ) {
            place(pip.copy(sideBySide = start.copy(side = side)))
        }
    }
    Choice(
        stringResource(R.string.side_by_side_small),
        stringResource(R.string.side_by_side_small_body),
        split == null,
        R.drawable.ic_picture_in_picture,
        SIDE_SMALL_TAG,
    ) {
        place(pip.copy(sideBySide = null))
    }
    if (split != null) {
        val percent = (split.share * 100).toFloat()
        val shown = stringResource(R.string.side_by_side_share, percent.roundToInt())
        Text(shown, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        Slider(
            value = percent,
            onValueChange = { place(pip.copy(sideBySide = split.copy(share = SideBySide.clampShare(((it / 5).roundToInt() * 5) / 100.0)))) },
            valueRange = (SideBySide.MIN_SHARE * 100).toFloat()..(SideBySide.MAX_SHARE * 100).toFloat(),
            modifier =
                Modifier.fillMaxWidth().testTag(SIDE_SHARE_TAG).semantics {
                    contentDescription = shown
                    stateDescription = shown
                },
        )
    }
}
