package com.itsluminous.clearmovie.ui.editor

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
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

/** Test tags of the Two pictures panel (cm-split-screen). */
const val SIDE_ACROSS_TAG = "side_by_side_across"
const val SIDE_STACKED_TAG = "side_by_side_stacked"
const val SIDE_SWAP_TAG = "side_by_side_swap"
const val SIDE_SHARE_TAG = "side_by_side_share"

/**
 * How a Two pictures row's item and the main row's photos and videos share the picture (cm-split-screen): next to
 * each other or one above the other, which comes first (Swap places), and how much of it the item takes. Opened from
 * either item's bar, it changes the Two pictures row's item. Each choice shows at once on the preview, where the line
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
    // An action, not a third layout: a button of its own under the two choices.
    OutlinedButton(
        onClick = { place(split.swapped()) },
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .heightIn(min = 48.dp)
                .testTag(SIDE_SWAP_TAG),
    ) {
        Icon(
            painterResource(if (split.side.across) R.drawable.ic_swap_horiz else R.drawable.ic_swap_vert),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.side_by_side_swap))
    }
    // Each part by where it is on the picture: the left (or top) one first, then the other.
    val percent = (split.share * 100).toFloat()
    val mine = percent.roundToInt()
    val firstIsMine = split.side == SplitSide.LEFT || split.side == SplitSide.TOP
    val (firstName, secondName) =
        if (split.side.across) {
            R.string.side_by_side_left to R.string.side_by_side_right
        } else {
            R.string.side_by_side_top to
                R.string.side_by_side_bottom
        }
    val shown =
        stringResource(
            R.string.side_by_side_share,
            stringResource(firstName),
            if (firstIsMine) mine else 100 - mine,
            stringResource(secondName),
            if (firstIsMine) 100 - mine else mine,
        )
    Text(shown, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 16.dp))
    // The slider's value is the left (or top) part's share, so its thumb moves the way the line does.
    Slider(
        value = if (firstIsMine) percent else 100f - percent,
        onValueChange = {
            val first = ((it / 5).roundToInt() * 5) / 100.0
            place(split.copy(share = SideBySide.clampShare(if (firstIsMine) first else 1.0 - first)))
        },
        valueRange = (SideBySide.MIN_SHARE * 100).toFloat()..(SideBySide.MAX_SHARE * 100).toFloat(),
        modifier =
            Modifier.fillMaxWidth().testTag(SIDE_SHARE_TAG).semantics { stateDescription = shown },
    )
}
