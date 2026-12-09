package com.itsluminous.clearmovie.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.setPip
import com.itsluminous.clearmovie.ui.components.PlaceGestureCallbacks
import com.itsluminous.clearmovie.ui.components.RectDrag
import com.itsluminous.clearmovie.ui.components.ResizableRect
import com.itsluminous.clearmovie.ui.components.placeGestures

/** Test tag of the box round the preview that moves and resizes a picture in picture by touch. */
const val PIP_TOUCH_TAG = "editor_preview_pip_touch"

/**
 * Picture in picture placed by touch on the preview (cm-pip-touch): the box
 * that holds the preview and what is drawn over it ([content], a caption's
 * box among them). A finger on a picture-in-picture item showing at the
 * playhead drags it and two fingers pinch it bigger or smaller (also when
 * they come down astride a small one), live, each gesture one undo step (or
 * part of the Position panel's visit while that is open for the item,
 * [panelFor]); a tap on one selects it. A gesture pauses the video and
 * selects the item it holds. The box stays inside the frame window, snaps to
 * the window's middle lines (drawn while it is held) and back into a corner,
 * with a light tick of the phone each time it snaps. The selected item has
 * the selection outline while the video is paused. A touch anywhere else,
 * and one on [avoid] (the selected caption's box, which has its own
 * handles), is left to [content]. Without [enabled] (or a [project]) it
 * takes no touch and draws nothing, but [content] stays where it is, so the
 * preview is never made again when it is switched.
 */
@Composable
internal fun PipTouchLayer(
    project: Project?,
    preset: Preset?,
    playheadMs: Long,
    playing: Boolean,
    selected: ClipId?,
    panelFor: ClipId?,
    avoid: NormRect?,
    /** Whether the selected item is on the main row: its Side by side partner's line then shows (cm-split-screen). */
    mainSelected: Boolean = false,
    callbacks: EditorCallbacks,
    onSelect: (ClipId) -> Unit,
    onPause: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val active = enabled && project != null
    // The preview's own canvas shape (its plan is made at PREVIEW_HEIGHT), so a box is held where it is drawn.
    val aspect = project?.shape?.size(EditorViewModel.PREVIEW_HEIGHT)?.let { (w, h) -> w.toDouble() / h } ?: 1.0
    val targets =
        remember(project, preset, playheadMs, active) {
            if (active && project != null) PipTouch.targetsAt(project, preset, playheadMs, aspect) else emptyList()
        }
    val hold = remember { Hold() }
    var held by remember { mutableStateOf<ClipId?>(null) }
    var snaps by remember { mutableStateOf(PipTouch.Snaps()) }
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val touchPx = with(density) { RectDrag.BODY_MIN.toPx() }
    val reachPx = with(density) { RectDrag.REACH.toPx() }
    val snapPx = with(density) { SNAP.toPx() }
    val lineLabel = stringResource(R.string.side_by_side_line)
    val gestures =
        object : PlaceGestureCallbacks {
            private val w get() =
                hold.size.width
                    .coerceAtLeast(1)
                    .toDouble()
            private val h get() =
                hold.size.height
                    .coerceAtLeast(1)
                    .toDouble()

            override fun claim(at: Offset): Boolean {
                if (!active) return false
                val x = at.x / w
                val y = at.y / h
                if (avoid != null && avoid.near(x, y, reachPx / w, reachPx / h)) return false
                // The line between two pictures side by side (cm-split-screen) comes first: it sits on both.
                PipTouch.lineHit(targets, x, y, touchPx / 2 / w, touchPx / 2 / h, selected)?.let {
                    hold.target = it
                    hold.line = true
                    return true
                }
                hold.line = false
                hold.target = PipTouch.hit(targets, x, y, touchPx / w, touchPx / h, selected)
                return hold.target != null
            }

            override fun tap(at: Offset) {
                hold.target?.let { onSelect(it.clipId) }
                hold.target = null
                hold.line = false
            }

            override fun start(at: Offset) {
                val target = hold.target ?: return
                // Side by side, its part is not moved or resized by hand: only its line is, and a touch on the part
                // only selects it.
                if (target.split != null && !hold.line) return
                hold.applied = target.placement
                // Where it already sits counts as no snap: only a line, corner or middle it reaches is felt.
                if (target.split == null) {
                    hold.snaps = PipTouch.transformed(target, 0.0, 0.0, 1.0, aspect, snapPx / w, snapPx / h).second
                } else {
                    hold.middle = target.split?.share == SideBySide.DEFAULT_SHARE
                }
                held = target.clipId
                onPause()
                onSelect(target.clipId)
                // A run of edits left from before (its panel closed some other way) is not this gesture's.
                if (panelFor != target.clipId) callbacks.endMerge()
            }

            override fun change(
                pan: Offset,
                zoom: Float,
            ): Boolean {
                val target = hold.target ?: return false
                val next =
                    if (target.split != null) {
                        if (!hold.line) return false
                        val (split, middle) = PipTouch.movedLine(target, pan.x / w, pan.y / h, snapPx / w, snapPx / h)
                        // A light tick when the line settles in the middle, half each, as a box's snap is felt.
                        if (middle && !hold.middle) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        hold.middle = middle
                        target.placement.copy(sideBySide = split)
                    } else {
                        val (placed, snapped) =
                            PipTouch.transformed(target, pan.x / w, pan.y / h, zoom.toDouble(), aspect, snapPx / w, snapPx / h)
                        snaps = snapped
                        // A light tick when the box settles on a middle line or into a corner, so the snap is felt as well as seen.
                        if (PipTouch.reaches(hold.snaps, snapped)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        hold.snaps = snapped
                        placed
                    }
                if (next == hold.applied) return true
                hold.applied = next
                if (callbacks.editMerged(pipMergeKey(target.clipId)) { setPip(target.clipId, next) }) return true
                // No step because the item is already there (another hand moved it): the gesture carries on. Refused (the
                // item went away under the fingers): it ends, rather than ask again on every move.
                return (project?.clip(target.clipId) as? MediaClip)?.pip == next
            }

            override fun end() {
                val target = hold.target
                hold.target = null
                hold.applied = null
                hold.line = false
                held = null
                snaps = PipTouch.Snaps()
                if (target != null && panelFor != target.clipId) callbacks.endMerge()
            }
        }
    val latest by rememberUpdatedState(gestures)
    Box(
        modifier
            .onSizeChanged { hold.size = it }
            .testTag(PIP_TOUCH_TAG)
            .placeGestures { latest },
    ) {
        content()
        val outlined = targets.firstOrNull { it.clipId == (held ?: selected) }?.takeIf { !playing || held != null }
        if (outlined != null) {
            // Drawn as the selected item is on the timeline: an unbroken cream line with a glow (cm-selection-glow).
            ResizableRect(outlined.rect, enabled = false, selection = true) { _, _, _ -> }
        }
        val room = targets.firstOrNull { it.clipId == held }?.room
        if (room != null && (snaps.centreX || snaps.centreY)) SnapGuides(room, snaps)
        // Side by side (cm-split-screen), the line between the two has a grip to drag while either is selected, or the
        // Split screen panel is open for it, with the video paused (or the line held).
        targets
            .firstOrNull { t ->
                t.split != null &&
                    (t.clipId == held || (!playing && (t.clipId == selected || t.clipId == panelFor || mainSelected)))
            }?.let { t -> SplitLine(t.room, t.split!!, lineLabel) }
        // The selected or held box, at the screen's edge, would start the system's Back swipe instead of a drag (playing
        // too, since a drag pauses): it is kept out of it. Every other place keeps the Back swipe. Side by side, only
        // its line is dragged, so only the line is kept out of it.
        targets.firstOrNull { it.clipId == (held ?: selected) }?.let { t ->
            GestureExclusion(t.split?.let { lineBox(t.room, it) } ?: t.rect, touchPx)
        }
    }
}

/** Keeps [rect] (at least [minPx] each way) out of the system's edge gestures. */
@Composable
private fun GestureExclusion(
    rect: NormRect,
    minPx: Float,
) {
    Box(
        Modifier.fillMaxSize().systemGestureExclusion { coordinates ->
            val w = coordinates.size.width
            val h = coordinates.size.height
            val padX = ((minPx - rect.w * w) / 2).coerceAtLeast(0.0)
            val padY = ((minPx - rect.h * h) / 2).coerceAtLeast(0.0)
            Rect(
                (rect.x * w - padX).toFloat(),
                (rect.y * h - padY).toFloat(),
                ((rect.x + rect.w) * w + padX).toFloat(),
                ((rect.y + rect.h) * h + padY).toFloat(),
            )
        },
    )
}

/** The frame window's middle lines a held box snapped to, dashed, white over a dark line so they show on any picture. */
@Composable
private fun SnapGuides(
    room: NormRect,
    snaps: PipTouch.Snaps,
) {
    Canvas(Modifier.fillMaxSize()) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        val left = (room.x * size.width).toFloat()
        val top = (room.y * size.height).toFloat()
        val right = ((room.x + room.w) * size.width).toFloat()
        val bottom = ((room.y + room.h) * size.height).toFloat()
        for ((colour, width) in listOf(Color.Black.copy(alpha = 0.5f) to 3.dp.toPx(), Color.White to 1.dp.toPx())) {
            if (snaps.centreX) {
                val x = (left + right) / 2
                drawLine(colour, Offset(x, top), Offset(x, bottom), width, pathEffect = dash)
            }
            if (snaps.centreY) {
                val y = (top + bottom) / 2
                drawLine(colour, Offset(left, y), Offset(right, y), width, pathEffect = dash)
            }
        }
    }
}

/**
 * The gesture's target, the placement last applied and its snap, and the box's size, kept out of composition (they
 * change on every move). [line] is true when the touch holds a side-by-side item's line (cm-split-screen), and
 * [middle] whether that line is at the middle now.
 */
private class Hold {
    var target: PipTouch.Target? = null
    var applied: PipPlacement? = null
    var snaps = PipTouch.Snaps()
    var line = false
    var middle = false
    var size: IntSize = IntSize.Zero
}

/** Where [split]'s line is in [room]: a box with no width (or height) along it. */
private fun lineBox(
    room: NormRect,
    split: SideBySide,
): NormRect {
    val at = split.lineAt(room)
    return if (split.side.across) NormRect(at, room.y, 0.0, room.h) else NormRect(room.x, at, room.w, 0.0)
}

/**
 * The line between a side-by-side item and the main row (cm-split-screen), drawn while the item is selected: white over
 * a dark line, so it shows on any picture, with a rounded grip at its middle that says it can be dragged. TalkBack hears
 * it as [label]; its size is set in the panel, which has a slider.
 */
@Composable
private fun SplitLine(
    room: NormRect,
    split: SideBySide,
    label: String,
) {
    Canvas(
        Modifier
            .fillMaxSize()
            .testTag(SPLIT_LINE_TAG)
            .semantics { contentDescription = label },
    ) {
        val box = lineBox(room, split)
        val start = Offset((box.x * size.width).toFloat(), (box.y * size.height).toFloat())
        val end = Offset(((box.x + box.w) * size.width).toFloat(), ((box.y + box.h) * size.height).toFloat())
        drawLine(Color.Black.copy(alpha = 0.5f), start, end, 3.dp.toPx())
        drawLine(Color.White, start, end, 1.dp.toPx())
        val middle = (start + end) / 2f
        val long = GRIP_LENGTH.toPx()
        val thick = GRIP_THICKNESS.toPx()
        val gripSize = if (split.side.across) Size(thick, long) else Size(long, thick)
        val topLeft = middle - Offset(gripSize.width / 2, gripSize.height / 2)
        val outline = 1.dp.toPx()
        drawRoundRect(
            Color.Black.copy(alpha = 0.5f),
            topLeft - Offset(outline, outline),
            Size(gripSize.width + 2 * outline, gripSize.height + 2 * outline),
            CornerRadius(thick / 2 + outline),
        )
        drawRoundRect(Color.White, topLeft, gripSize, CornerRadius(thick / 2))
    }
}

/** Test tag of the line between two pictures side by side, drawn while one is selected (cm-split-screen). */
const val SPLIT_LINE_TAG = "editor_preview_split_line"

/** The grip on that line: long along it, thin across it. */
private val GRIP_LENGTH = 32.dp
private val GRIP_THICKNESS = 8.dp

private fun NormRect.near(
    px: Double,
    py: Double,
    reachX: Double,
    reachY: Double,
): Boolean = px >= x - reachX && px <= x + w + reachX && py >= y - reachY && py <= y + h + reachY

/** How close to a corner's place or the window's middle line a box snaps to it. */
private val SNAP = 12.dp
