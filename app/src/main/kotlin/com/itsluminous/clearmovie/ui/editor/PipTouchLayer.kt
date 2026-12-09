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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.Project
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
                hold.target = PipTouch.hit(targets, x, y, touchPx / w, touchPx / h, selected)
                return hold.target != null
            }

            override fun tap(at: Offset) {
                hold.target?.let { onSelect(it.clipId) }
                hold.target = null
            }

            override fun start(at: Offset) {
                val target = hold.target ?: return
                hold.applied = target.placement
                // Where it already sits counts as no snap: only a line or corner it reaches is felt.
                hold.snaps = PipTouch.transformed(target, 0.0, 0.0, 1.0, aspect, snapPx / w, snapPx / h).second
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
                val (next, snapped) = PipTouch.transformed(target, pan.x / w, pan.y / h, zoom.toDouble(), aspect, snapPx / w, snapPx / h)
                snaps = snapped
                // A light tick when the box settles on a middle line or into a corner, so the snap is felt as well as seen.
                if (PipTouch.reaches(hold.snaps, snapped)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                hold.snaps = snapped
                if (next == hold.applied) return true
                hold.applied = next
                if (callbacks.editMerged(pipMergeKey(target.clipId)) { setPip(target.clipId, next) }) return true
                // Refused because the item went away under the fingers: the gesture ends, rather than ask again on every
                // move. A change that only met where the video already is (no step made) carries on.
                return (project?.clip(target.clipId) as? MediaClip)?.pip != null
            }

            override fun end() {
                val target = hold.target
                hold.target = null
                hold.applied = null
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
        // The selected or held box, at the screen's edge, would start the system's Back swipe instead of a drag: it is
        // kept out of it, while paused. Every other place keeps the Back swipe.
        if (!playing || held != null) {
            targets.firstOrNull { it.clipId == (held ?: selected) }?.let { GestureExclusion(it.rect, touchPx) }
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

/** The gesture's target, the placement last applied and its snap, and the box's size, kept out of composition (they change on every move). */
private class Hold {
    var target: PipTouch.Target? = null
    var applied: PipPlacement? = null
    var snaps = PipTouch.Snaps()
    var size: IntSize = IntSize.Zero
}

private fun NormRect.near(
    px: Double,
    py: Double,
    reachX: Double,
    reachY: Double,
): Boolean = px >= x - reachX && px <= x + w + reachX && py >= y - reachY && py <= y + h + reachY

/** How close to a corner's place or the window's middle line a box snaps to it. */
private val SNAP = 12.dp
