package com.itsluminous.clearmovie.ui.editor.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** The arrow on the ruler that shows which way the playhead is, while it is scrolled out of view. */
const val TIMELINE_PLAYHEAD_HINT_TAG = "timeline_playhead_hint"

/** Which way the arrow points, for tests. Never read aloud. */
val PlayheadSideKey = SemanticsPropertyKey<PlayheadSide>("PlayheadSide")
var SemanticsPropertyReceiver.playheadSide by PlayheadSideKey

/**
 * Where the arrow goes on the ruler, in dp from the left of the box the
 * playhead is drawn in (the time span and its room either side), and which
 * ruler labels give way to it. Pure, so it is tested on the JVM.
 */
object PlayheadHintPlace {
    /** The arrow's box at its edge of the ruler, on the 8 dp grid: the arrow, and 8 dp before the labels' room. */
    const val BOX_DP = 32.0

    /** The arrow: the timeline's one icon size, at the edge. */
    const val ICON_DP = 24.0

    /** The chevron in it: 7 dp wide and 14 dp tall, centred, so its ink stays about 8 dp in from the screen's edge. */
    const val CHEVRON_WIDTH_DP = 7.0
    const val CHEVRON_HEIGHT_DP = 14.0

    /** A heavier stroke than the outlined icons (2 dp), so the arrow is seen at arm's length without a box round it. */
    const val STROKE_DP = 3.0

    /** The room kept between the arrow's box and a ruler label beside it. */
    const val LABEL_GAP_DP = 4.0

    /**
     * Whether a ruler label from [startDp] to [startDp] + [widthDp] gives way
     * to the arrow on [side] in a box [boxWidthDp] wide: a label the arrow would
     * cover even in part is left out whole, never shown cut in half.
     */
    fun hidesLabel(
        side: PlayheadSide?,
        startDp: Double,
        widthDp: Double,
        boxWidthDp: Double,
    ): Boolean =
        when (side) {
            null -> false
            PlayheadSide.BEFORE -> startDp < BOX_DP + LABEL_GAP_DP
            PlayheadSide.AFTER -> startDp + widthDp > boxWidthDp - BOX_DP - LABEL_GAP_DP
        }
}

/**
 * While the playhead is scrolled out of view ([side] not null), a bold
 * chevron in its colour sits at that edge of the ruler, at the height of its
 * dot, pointing out of the screen: the playhead is that way
 * (cm-playhead-offscreen-hint). No circle or box round it, and no dot like
 * the playhead's, so it reads neither as a button nor as a place on the
 * ruler. It is drawn only: the timeline's one touch handler places every
 * touch by where it lands, so a tap here moves the playhead to this time as a
 * tap anywhere on the ruler does, and nothing under the arrow loses a tap.
 * TalkBack hears the playhead's time from the ruler, so the arrow is not a
 * stop of its own. In a right-to-left layout it is at the start edge and
 * points that way, as the playhead's own offset is mirrored.
 */
@Composable
internal fun PlayheadHint(
    side: PlayheadSide?,
    metrics: RowMetrics,
) {
    if (side == null) return
    val before = side == PlayheadSide.BEFORE
    val color = MaterialTheme.colorScheme.primary
    val edge = if (before) Alignment.CenterStart else Alignment.CenterEnd
    Box(Modifier.padding(start = metrics.headerDp.dp).fillMaxWidth().height(metrics.rulerDp.dp)) {
        Box(
            Modifier
                .align(edge)
                .width(PlayheadHintPlace.BOX_DP.dp)
                .fillMaxHeight()
                .testTag(TIMELINE_PLAYHEAD_HINT_TAG)
                .clearAndSetSemantics { playheadSide = side },
        ) {
            Canvas(Modifier.align(edge).size(PlayheadHintPlace.ICON_DP.dp)) {
                // Pointing out of the screen: left for the start edge, mirrored in a right-to-left layout.
                val left = before == (layoutDirection == LayoutDirection.Ltr)
                val w = PlayheadHintPlace.CHEVRON_WIDTH_DP.dp.toPx()
                val h = PlayheadHintPlace.CHEVRON_HEIGHT_DP.dp.toPx()
                val c = Offset(size.width / 2, size.height / 2)
                val tip = if (left) c.x - w / 2 else c.x + w / 2
                val back = if (left) c.x + w / 2 else c.x - w / 2
                val chevron =
                    Path().apply {
                        moveTo(back, c.y - h / 2)
                        lineTo(tip, c.y)
                        lineTo(back, c.y + h / 2)
                    }
                drawPath(
                    chevron,
                    color,
                    style = Stroke(PlayheadHintPlace.STROKE_DP.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}
