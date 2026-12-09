package com.itsluminous.clearmovie.ui.editor

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
import com.itsluminous.clearmovie.domain.model.setPip
import kotlin.math.roundToInt

/** Test tags of the Split screen panel (cm-split-screen). */
const val SIDE_ACROSS_TAG = "side_by_side_across"
const val SIDE_STACKED_TAG = "side_by_side_stacked"
const val SIDE_SWAP_TAG = "side_by_side_swap"
const val SIDE_SHARE_TAG = "side_by_side_share"

/**
 * How a Side by side row's item and the main row's photos and videos share the picture (cm-split-screen): next to
 * each other or one above the other, which comes first (Swap places), and how much of it the item takes. Opened from
 * either item's bar, it changes the Side by side row's item. Each choice shows at once on the preview, where the line
 * between the two can also be dragged; the panel follows that too, since it reads the item as it is now. The whole
 * visit is one undo step: Done keeps it, Cancel takes it back.
 */
@Composable
internal fun SideBySidePanel(
    clip: MediaClip,
    canvasAspect: Double,
    callbacks: EditorCallbacks,
    close: () -> Unit,
) {
    val pip = clip.pip ?: PipPlacement.DEFAULT
    val split = pip.sideBySide ?: SideBySide.forShape(canvasAspect)
    val key = pipMergeKey(clip.id)

    fun place(next: SideBySide) {
        if (next != pip.sideBySide) callbacks.editMerged(key) { setPip(clip.id, pip.copy(sideBySide = next)) }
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
    Choice(
        stringResource(R.string.side_by_side_across),
        stringResource(R.string.side_by_side_across_body),
        split.side.across,
        R.drawable.ic_side_by_side,
        SIDE_ACROSS_TAG,
    ) {
        place(split.laidOut(across = true))
    }
    Choice(
        stringResource(R.string.side_by_side_stacked),
        stringResource(R.string.side_by_side_stacked_body),
        !split.side.across,
        R.drawable.ic_top_and_bottom,
        SIDE_STACKED_TAG,
    ) {
        place(split.laidOut(across = false))
    }
    Choice(
        stringResource(R.string.side_by_side_swap),
        null,
        null,
        if (split.side.across) R.drawable.ic_swap_horiz else R.drawable.ic_swap_vert,
        SIDE_SWAP_TAG,
    ) {
        place(split.swapped())
    }
    val percent = (split.share * 100).toFloat()
    val shown = stringResource(R.string.side_by_side_share, percent.roundToInt())
    Text(shown, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
    Slider(
        value = percent,
        onValueChange = { place(split.copy(share = SideBySide.clampShare(((it / 5).roundToInt() * 5) / 100.0))) },
        valueRange = (SideBySide.MIN_SHARE * 100).toFloat()..(SideBySide.MAX_SHARE * 100).toFloat(),
        modifier =
            Modifier.fillMaxWidth().testTag(SIDE_SHARE_TAG).semantics {
                contentDescription = shown
                stateDescription = shown
            },
    )
}
