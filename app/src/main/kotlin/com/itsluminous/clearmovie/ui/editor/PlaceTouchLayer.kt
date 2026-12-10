package com.itsluminous.clearmovie.ui.editor

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.domain.model.CaptionStyle
import com.itsluminous.clearmovie.domain.model.CaptionStyleOverride
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.FramePlace
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.PictureView
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.TextClip
import com.itsluminous.clearmovie.domain.model.setCaptionStyle
import com.itsluminous.clearmovie.domain.model.setFramePlace
import com.itsluminous.clearmovie.domain.model.setPip
import com.itsluminous.clearmovie.domain.model.setView
import com.itsluminous.clearmovie.ui.components.PlaceGestureCallbacks
import com.itsluminous.clearmovie.ui.components.RectDrag
import com.itsluminous.clearmovie.ui.components.RectGrip
import com.itsluminous.clearmovie.ui.components.ResizableRect
import com.itsluminous.clearmovie.ui.components.SelectionOutline
import com.itsluminous.clearmovie.ui.components.drawSelectionOutline
import com.itsluminous.clearmovie.ui.components.glowPaint
import com.itsluminous.clearmovie.ui.components.placeGestures
import com.itsluminous.clearmovie.ui.theme.LocalMediaColors

/** Test tag of the box round the preview that moves and resizes what it shows by touch (cm-pip-touch, cm-place-others). */
const val PIP_TOUCH_TAG = "editor_preview_pip_touch"

/**
 * What shows on the preview placed by touch (cm-pip-touch, cm-place-others):
 * the box that holds the preview and what is drawn over it ([content], a
 * caption's box among them). A finger on a caption, a picture in picture, a
 * frame's border or the photo or video in its picture area drags it, and two
 * fingers pinch it bigger or smaller (also when they come down astride a
 * small one), live, each gesture one undo step (or part of the Position
 * panel's visit while that is open for the item, [panelFor]); a tap on one
 * selects it. When things overlap, the touch holds the selected item when it
 * is on it, else the one drawn on top ([PlaceTouch.hit]). A gesture pauses
 * the video and selects the item it holds. What it moves stays inside the
 * picture: a picture in picture inside the frame window, a caption where a
 * drag of its box may take it, a frame inside the canvas, a photo or video
 * covering its picture area (or, fitted, inside it). Each snaps to its room's
 * middle lines (drawn while it is held), with a light tick of the phone. The
 * selected picture in picture, frame, photo or video has the selection
 * outline while the video is paused (a caption has its own box and handles,
 * which keep the touches they take: [content] sees a touch first). Without
 * [enabled] (or a [project]) it takes no touch and draws nothing, but
 * [content] stays where it is, so the preview is never made again when it is
 * switched. [captionWindow] is the window a caption is kept inside, as for
 * its box on the preview, and [pictureAspects] the photos' and videos' own shapes (width over height).
 *
 * Side by side (cm-split-screen), the line between the item and the main row's pictures shows with a grip while the
 * video is paused (or while it is held), and a drag of it gives one part more room; it comes before anything else a
 * touch could hold. A drag or pinch on the item's own part moves nothing (a tap selects it), and the main row's photo
 * or video is zoomed and moved in its own part.
 *
 * A finger held still on either part for the phone's touch-and-hold time lifts that part, which then follows the
 * finger along the line between the two, its own picture with it (cm-two-pictures-drag-swap). Once the finger is past
 * that line the two swap places, as Swap places does, with a light tick, and back past it they swap back. Once the
 * finger lifts, the lifted part settles into its place. The whole hold is one undo step, and none when the two end as
 * they began; a hold lifted without moving is a tap. A drag that moves before the hold time, a pinch (a second finger
 * on a hold that has not moved yet too), and a touch on the line work as before.
 */
@Composable
internal fun PlaceTouchLayer(
    project: Project?,
    preset: Preset?,
    playheadMs: Long,
    playing: Boolean,
    selected: ClipId?,
    panelFor: ClipId?,
    captionWindow: NormRect,
    /** Whether the selected item is on the main row: its Side by side partner's line then shows (cm-split-screen). */
    mainSelected: Boolean = false,
    pictureAspects: Map<MediaRef, Double>,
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

    fun targetsAt(ms: Long): List<PlaceTouch.Target> =
        if (active) PlaceTouch.targetsAt(project, preset, ms, aspect) { pictureAspects[it] } else emptyList()
    // While the video plays, only what the selected picture in picture needs is worked out on each tick (as before);
    // everything a touch can hold is worked out when a touch comes down. Paused, it is kept for the outline.
    val targets =
        remember(project, preset, if (playing) null else playheadMs, active, pictureAspects) {
            if (playing) emptyList() else targetsAt(playheadMs)
        }
    val playingPips =
        remember(project, preset, if (playing) playheadMs else null, active) {
            if (playing && active) {
                PipTouch.targetsAt(project, preset, playheadMs, aspect).map(PlaceTouch::Pip)
            } else {
                emptyList()
            }
        }
    val latestPlayhead by rememberUpdatedState(playheadMs)
    val latestPlaying by rememberUpdatedState(playing)
    val hold = remember { Hold() }
    var held by remember { mutableStateOf<ClipId?>(null) }
    var snaps by remember { mutableStateOf(PipTouch.Snaps()) }
    var captionSnapped by remember { mutableStateOf<NormRect?>(null) }
    var captionArea by remember { mutableStateOf<NormRect?>(null) }
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val renderer = rememberCaptionRenderer()
    val touchPx = with(density) { RectDrag.BODY_MIN.toPx() }
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val snapPx = with(density) { SNAP.toPx() }
    // Side by side (cm-split-screen): the line between the two pictures shows, with a grip, whenever the video is
    // paused and two share the picture (or while it is held), and only then can it be dragged. The top one's line.
    var lineHeld by remember { mutableStateOf<ClipId?>(null) }
    // A part of two pictures held to be swapped (cm-two-pictures-drag-swap): where it is drawn, lifted, and where it
    // settles once the finger lifts. Read in composition only by LiftedPart, which changes on every move; the layer
    // reads only whether one is lifted.
    val liftedState = remember { mutableStateOf<Lifted?>(null) }
    val isLifted by remember { derivedStateOf { liftedState.value != null } }
    val picture = rememberGraphicsLayer()
    val lineTarget =
        (targets + playingPips)
            .firstNotNullOfOrNull { (it as? PlaceTouch.Pip)?.pip?.takeIf { p -> p.split != null } }
            ?.takeIf { !playing || it.clipId == lineHeld }
    val canvasAspect = project?.shape?.aspect ?: 1.0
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

            /** Where a caption may go: as for its box on the preview (CaptionBoxOverlay). */
            private fun captionRooms(defaults: CaptionStyle): Pair<NormRect, NormRect> =
                CaptionPlaces.safeArea(captionWindow, defaults.box, canvasAspect) to
                    CaptionPlaces.safeArea(captionWindow, null, canvasAspect)

            override fun claim(at: Offset): Boolean {
                if (!active) return false
                // A part still settling from the last hold settles at once: the line shows, and can be held, again.
                if (liftedState.value?.settleTo != null) liftedState.value = null
                hold.line = false
                // The line between two pictures side by side (cm-split-screen) comes first: it sits on both.
                PipTouch.lineHit(listOfNotNull(lineTarget), at.x / w, at.y / h, touchPx / 2 / w, touchPx / 2 / h)?.let {
                    hold.target = PlaceTouch.Pip(it)
                    hold.tapTarget = null
                    hold.line = true
                    return true
                }
                val all = if (latestPlaying) targetsAt(latestPlayhead) else targets
                // A drag or pinch moves the selected item when it is under the fingers; a tap selects what is on top.
                hold.target = PlaceTouch.hit(all, at.x / w, at.y / h, touchPx / w, touchPx / h, selected)
                hold.tapTarget = PlaceTouch.hit(all, at.x / w, at.y / h, touchPx / w, touchPx / h)
                return hold.target != null
            }

            // Fingers astride a small picture in picture or caption, the first one on the photo or frame under it: the pinch
            // is the small one's, as a pinch astride a small box always was (cm-pip-touch). The line side by side, or a
            // small item the first finger already holds, keeps the touch.
            override fun second(middle: Offset) {
                val first = hold.target ?: return
                if (hold.line || first is PlaceTouch.Pip || first is PlaceTouch.Caption) return
                val all = if (latestPlaying) targetsAt(latestPlayhead) else targets
                val between = PlaceTouch.hit(all, middle.x / w, middle.y / h, touchPx / w, touchPx / h, selected)
                // An item side by side is not resized by hand: a pinch across its line stays the main photo's.
                if ((between is PlaceTouch.Pip || between is PlaceTouch.Caption) && !between.isSideBySide) {
                    hold.target = between
                    // A two-finger tap selects what is on top there, as a tap does.
                    hold.tapTarget = PlaceTouch.hit(all, middle.x / w, middle.y / h, touchPx / w, touchPx / h)
                }
            }

            override fun hold(at: Offset): Boolean {
                if (!active || hold.line) return false
                val all = if (latestPlaying) targetsAt(latestPlayhead) else targets
                val part = PartSwap.heldAt(all, at.x / w, at.y / h, touchPx / w, touchPx / h) ?: return false
                // Another item's panel is open (its Position, say): the touch stays that item's gesture, as before, so
                // the panel's Cancel still takes back its whole visit.
                if (panelFor != null && panelFor != part.pair.clipId) return false
                hold.swap = part
                hold.swapped = false
                hold.swapEdited = false
                hold.swapMoved = false
                // Lifted where it was held without moving, the touch is a tap: hold.tapTarget stays for it. A second
                // finger before it moves makes it a pinch of what the touch held before.
                hold.beforeHold = hold.target
                hold.target = null
                hold.cardShift = Offset.Zero
                // Paused at once: the part held is the one at this moment, so the video must not run on past it.
                onPause()
                if (panelFor != part.pair.clipId) callbacks.endMerge()
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                liftedState.value = Lifted(part.start, part.start, part.start, part.room, part.split)
                return true
            }

            override fun drag(at: Offset) {
                val part = hold.swap ?: return
                val pair = part.pair.clipId
                if (!hold.swapMoved) {
                    hold.swapMoved = true
                    hold.tapTarget = null
                    // The finger only starts to carry the part once it is past the touch slop: the card starts from
                    // there, with no jump.
                    val from = Offset((part.fromX * w).toFloat(), (part.fromY * h).toFloat())
                    val moved = at - from
                    val length = moved.getDistance()
                    hold.cardShift = if (length > touchSlop) moved * ((length - touchSlop) / length) - moved else Offset.Zero
                    // As a drag of the line: the item's or a main-row item's bar stays; else the held one is selected.
                    if (selected != pair && !mainSelected) onSelect(part.heldId)
                }
                val x = at.x / w
                val y = at.y / h
                val swapped = PartSwap.swappedAt(part, x, y, hold.swapped)
                if (swapped != hold.swapped) {
                    val next = Placed.Pip(pair, part.pair.placement.copy(sideBySide = part.layout(swapped)))
                    // Refused (the item went away under the finger): the parts stay as they are, with no tick.
                    if (callbacks.editMerged(next.key) { next.applyTo(this) } || project?.let { next.isIn(it) } == true) {
                        hold.swapped = swapped
                        hold.swapEdited = true
                        // A light tick as the two change places, as a threshold crossed is felt.
                        haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                    }
                }
                val card = PartSwap.lifted(part, (at.x + hold.cardShift.x) / w, (at.y + hold.cardShift.y) / h)
                liftedState.value = Lifted(card, part.start, part.partOf(part.layout(hold.swapped)), part.room, part.split)
            }

            override fun unhold() {
                // A second finger before the held one moved: a pinch, as before, and no part is lifted.
                val part = hold.swap
                hold.swap = null
                // The lifted part settles back into its place, as after a hold, rather than vanish.
                if (part != null) liftedState.value = liftedState.value?.copy(settleTo = part.start)
                hold.target = hold.beforeHold
                hold.beforeHold = null
            }

            override fun tap(at: Offset) {
                (hold.tapTarget ?: hold.target)?.let { onSelect(it.clipId) }
                hold.target = null
                hold.tapTarget = null
                hold.line = false
            }

            override fun start(at: Offset) {
                val target = hold.target ?: return
                // Side by side, the item's part is not moved or resized by hand: only its line is, and a touch on the
                // part only selects it.
                if (target.isSideBySide && !hold.line) return
                hold.tapTarget = null
                hold.applied = null
                hold.focus = at.x / w to at.y / h
                // Where it already sits counts as no snap: only a line, corner or middle it reaches is felt.
                if (hold.line) {
                    lineHeld = target.clipId
                    hold.middle = (target as PlaceTouch.Pip).pip.split?.share == SideBySide.DEFAULT_SHARE
                } else {
                    hold.snaps = moved(target, 0.0, 0.0, 1.0).second
                }
                held = target.clipId
                onPause()
                // A drag of the line keeps a main-row item (or this item) selected, so its bar stays.
                if (!hold.line || (selected != target.clipId && !mainSelected)) onSelect(target.clipId)
                // A run of edits left from before (its panel closed some other way) is not this gesture's.
                if (panelFor != target.clipId) callbacks.endMerge()
            }

            // A photo or video zooms about the middle of the fingers (it came down at the first finger, or the
            // middle of two that came down together).
            override fun pivot(at: Offset) {
                hold.focus = at.x / w to at.y / h
            }

            /** [target] panned and pinched, as the edit that puts it there, and the lines it snapped to. */
            private fun moved(
                target: PlaceTouch.Target,
                panX: Double,
                panY: Double,
                zoom: Double,
            ): Pair<Placed, PipTouch.Snaps> {
                val sx = snapPx / w
                val sy = snapPx / h
                return when (target) {
                    is PlaceTouch.Pip -> {
                        if (hold.line) {
                            val (split, middle) = PipTouch.movedLine(target.pip, panX, panY, sx, sy)
                            // A light tick when the line settles in the middle, half each, as a box's snap is felt.
                            if (middle && !hold.middle) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            hold.middle = middle
                            Placed.Pip(target.clipId, target.pip.placement.copy(sideBySide = split)) to PipTouch.Snaps()
                        } else {
                            val (next, snapped) = PipTouch.transformed(target.pip, panX, panY, zoom, aspect, sx, sy)
                            Placed.Pip(target.clipId, next) to snapped
                        }
                    }

                    is PlaceTouch.Frame -> {
                        val (next, snapped) = PlaceTouch.framed(target, panX, panY, zoom, sx, sy)
                        Placed.Frame(target.clipId, next) to snapped
                    }

                    is PlaceTouch.Picture -> {
                        val (fx, fy) = hold.focus ?: (target.shown.x + target.shown.w / 2 to target.shown.y + target.shown.h / 2)
                        val (next, snapped) = PlaceTouch.viewed(target, panX, panY, zoom, sx, sy, fx, fy)
                        Placed.Picture(target.clipId, next) to snapped
                    }

                    is PlaceTouch.Caption -> {
                        val (safe, inner) = captionRooms(target.defaults)
                        val (box, size, snapped) =
                            CaptionPlaces.pinched(target.style.box, target.style.sizePx, zoom, panX, panY, inner, safe, target.defaults.box)
                        hold.captionSnap = target.defaults.box.takeIf { snapped }
                        hold.captionArea = CaptionPlaces.dragBounds(box, RectGrip.BODY, inner, safe, target.defaults.box)
                        Placed.Caption(target.clipId, target.defaults, target.style.copy(box = box, sizePx = size)) to PipTouch.Snaps()
                    }
                }
            }

            override fun change(
                pan: Offset,
                zoom: Float,
            ): Boolean {
                val target = hold.target ?: return false
                // Side by side, a drag or pinch on the item's part moves nothing.
                if (target.isSideBySide && !hold.line) return false
                val (next, snapped) = moved(target, pan.x / w, pan.y / h, zoom.toDouble())
                snaps = snapped
                captionSnapped = hold.captionSnap
                captionArea = hold.captionArea
                // A light tick when the box settles on a middle line or into a corner, so the snap is felt as well as seen.
                if (PipTouch.reaches(hold.snaps, snapped)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                hold.snaps = snapped
                if (next == hold.applied) return true
                hold.applied = next
                if (callbacks.editMerged(next.key) { next.applyTo(this) }) return true
                // No step because the item is already there (another hand moved it): the gesture carries on. Refused (the
                // item went away under the fingers): it ends, rather than ask again on every move.
                return project?.let { next.isIn(it) } == true
            }

            override fun end() {
                hold.swap?.let { part ->
                    hold.swap = null
                    val pair = part.pair.clipId
                    // Swapped and swapped back: the step changes nothing, so it is taken back. Inside a visit to the
                    // item's panel the hold is part of that visit's step, which stays.
                    if (hold.swapEdited && !hold.swapped && panelFor != pair) {
                        callbacks.revertMerge(pipMergeKey(pair))
                    } else if (panelFor != pair) {
                        callbacks.endMerge()
                    }
                    liftedState.value = liftedState.value?.copy(settleTo = PartSwap.settled(part, hold.swapped))
                    return
                }
                val target = hold.target
                val applied = hold.applied
                hold.target = null
                hold.applied = null
                hold.line = false
                held = null
                lineHeld = null
                snaps = PipTouch.Snaps()
                captionSnapped = null
                captionArea = null
                hold.captionSnap = null
                hold.captionArea = null
                hold.focus = null
                if (target == null) return
                // A caption moved somewhere with more room (off the strip into the picture) holds its words again, as after
                // a drag of its box.
                val caption = (target as? PlaceTouch.Caption)
                val clip = caption?.let { project?.clip(it.clipId) as? TextClip }
                if (caption != null && clip != null && applied is Placed.Caption) {
                    val (safe, inner) = captionRooms(caption.defaults)
                    val b = applied.style.box
                    val bounds = CaptionPlaces.dragBounds(b, RectGrip.BOTTOM, inner, safe, caption.defaults.box)
                    val grown = CaptionPlaces.grown(b, renderer.boxHeightFor(clip.text, applied.style, b.w), bounds)
                    if (grown != b) {
                        val fitted = applied.copy(style = applied.style.copy(box = grown))
                        callbacks.editMerged(fitted.key) { fitted.applyTo(this) }
                    }
                }
                if (panelFor != target.clipId) callbacks.endMerge()
            }
        }
    val latest by rememberUpdatedState(gestures)
    Box(
        modifier
            .onSizeChanged { hold.size = it }
            .testTag(PIP_TOUCH_TAG)
            .placeGestures(hold = true) { latest },
    ) {
        // The preview, kept in [picture] as it is drawn while a part is lifted, so the lifted part can draw its own picture.
        Box(
            Modifier.fillMaxSize().drawWithContent {
                if (isLifted) {
                    picture.record { this@drawWithContent.drawContent() }
                    drawLayer(picture)
                } else {
                    drawContent()
                }
            },
        ) { content() }
        val outlined =
            targets
                .firstOrNull { it.clipId == (held ?: selected) && it !is PlaceTouch.Caption }
                ?.takeIf { (!playing || held != null) && !isLifted }
        if (outlined != null) {
            // Drawn as the selected item is on the timeline: an unbroken cream line with a glow (cm-selection-glow).
            ResizableRect(outlined.rect, enabled = false, selection = true) { _, _, _ -> }
        }
        val room = targets.firstOrNull { it.clipId == held }?.room
        if (room != null && (snaps.centreX || snaps.centreY)) SnapGuides(room, snaps)
        // While a caption is held: where it may go, and the preset's place when it sits there, as a drag of its box shows.
        if (captionArea != null || captionSnapped != null) CaptionGuides(captionArea, captionSnapped)
        lineTarget?.takeIf { !isLifted }?.let { t -> SplitLine(t.room, t.split!!) }
        if (isLifted) LiftedPart(liftedState, picture)
        // The selected or held picture in picture or caption, at the screen's edge, would start the system's Back swipe
        // instead of a drag: it is kept out of it while the video is paused (and a selected picture in picture while it
        // plays too; a drag pauses it, and the rest are worked out then). A frame or a photo fills most of the
        // preview, so keeping it out would take the Back swipe away there; it keeps it, as every other place does.
        // Side by side, only the line is dragged: the line that shows is kept out of it, not the item's part.
        (targets + playingPips)
            .firstOrNull { it.clipId == (held ?: selected) && (it is PlaceTouch.Pip || it is PlaceTouch.Caption) && !it.isSideBySide }
            ?.let { GestureExclusion(it.rect, touchPx) }
        lineTarget?.let { t -> GestureExclusion(lineBox(t.room, t.split!!), touchPx) }
    }
}

/**
 * One gesture's edit: where it puts the item it holds ([applyTo]), as one undo step per gesture under [key], the
 * Position panel's too.
 */
private sealed interface Placed {
    val key: String

    fun applyTo(project: Project): Project

    /** Whether [project] already has the item where this puts it. */
    fun isIn(project: Project): Boolean

    data class Pip(
        val id: ClipId,
        val pip: PipPlacement,
    ) : Placed {
        override val key get() = pipMergeKey(id)

        override fun applyTo(project: Project) = project.setPip(id, pip)

        override fun isIn(project: Project) = (project.clip(id) as? MediaClip)?.pip == pip
    }

    data class Frame(
        val id: ClipId,
        val place: FramePlace,
    ) : Placed {
        override val key get() = placeMergeKey(id)

        override fun applyTo(project: Project) = project.setFramePlace(id, place)

        override fun isIn(project: Project) = (project.clip(id) as? OverlayClip)?.place == place.takeUnless { it.isPlain }
    }

    data class Picture(
        val id: ClipId,
        val view: PictureView,
    ) : Placed {
        override val key get() = placeMergeKey(id)

        override fun applyTo(project: Project) = project.setView(id, view)

        override fun isIn(project: Project) = (project.clip(id) as? MediaClip)?.view == view.takeUnless { it.isPlain }
    }

    data class Caption(
        val id: ClipId,
        val defaults: CaptionStyle,
        val style: CaptionStyle,
    ) : Placed {
        override val key get() = captionBoxMergeKey(id)

        override fun applyTo(project: Project) = project.setCaptionStyle(id, CaptionStyleOverride.between(defaults, style))

        override fun isIn(project: Project) = (project.clip(id) as? TextClip)?.style?.resolve(defaults) == style
    }
}

/**
 * Where a held caption may go ([area], dashed) and the preset's own caption place while it sits there ([snapped]), as a
 * drag of its box draws them (CaptionBoxDrag).
 */
@Composable
private fun CaptionGuides(
    area: NormRect?,
    snapped: NormRect?,
) {
    Canvas(Modifier.fillMaxSize()) {
        fun NormRect.at() = Offset((x * size.width).toFloat(), (y * size.height).toFloat())

        fun NormRect.sized() =
            androidx.compose.ui.geometry
                .Size((w * size.width).toFloat(), (h * size.height).toFloat())
        if (area != null) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
            drawRect(Color.White.copy(alpha = 0.5f), area.at(), area.sized(), style = Stroke(1.dp.toPx(), pathEffect = dash))
        }
        if (snapped != null) drawRect(Color.White, snapped.at(), snapped.sized(), style = Stroke(2.dp.toPx()))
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

/** The middle lines of the room a held box snapped to (the frame window, or the canvas for a frame), dashed, white over a dark line so they show on any picture. */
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

/** The gesture's target, the edit last applied and its snap, and the box's size, kept out of composition (they change on every move). */
private class Hold {
    var target: PlaceTouch.Target? = null
    var applied: Placed? = null

    /** The preset's caption place, while the held caption sits on it, and where the held caption may go. */
    var captionSnap: NormRect? = null
    var captionArea: NormRect? = null

    /** What a tap selects: the item on top under the finger. */
    var tapTarget: PlaceTouch.Target? = null

    /** True when the touch holds a side-by-side item's line (cm-split-screen), and whether that line is at the middle now. */
    var line = false
    var middle = false

    /**
     * A part of two pictures held to be swapped (cm-two-pictures-drag-swap), whether the two are swapped now, and whether
     * the hold has made an edit.
     */
    var swap: PartSwap.Hold? = null
    var swapped = false
    var swapEdited = false

    /** Whether the held finger has moved since the hold, and what the touch held before it was held still. */
    var swapMoved = false
    var beforeHold: PlaceTouch.Target? = null

    /** How far the lifted card lags the finger: the touch slop it moved before it carried the part. */
    var cardShift = Offset.Zero

    /** Where the gesture started, in canvas units: a photo or video zooms about it. */
    var focus: Pair<Double, Double>? = null
    var snaps = PipTouch.Snaps()
    var size: IntSize = IntSize.Zero
}

/** Whether this is an item sharing the picture side by side (cm-split-screen): only its line moves by hand. */
private val PlaceTouch.Target.isSideBySide: Boolean get() = (this as? PlaceTouch.Pip)?.pip?.split != null

/** Where [split]'s line is in [room]: a box with no width (or height) along it. */
private fun lineBox(
    room: NormRect,
    split: SideBySide,
): NormRect {
    val at = split.lineAt(room)
    return if (split.side.across) NormRect(at, room.y, 0.0, room.h) else NormRect(room.x, at, room.w, 0.0)
}

/**
 * The line between a side-by-side item and the main row (cm-split-screen): white over a dark line, so it shows on any
 * picture, with a rounded grip at its middle that says it can be dragged. Drawing only: TalkBack sets the share with
 * the slider in the item's two-pictures panel.
 */
@Composable
private fun SplitLine(
    room: NormRect,
    split: SideBySide,
) {
    Canvas(Modifier.fillMaxSize().testTag(SPLIT_LINE_TAG)) { drawSplitLine(room, split, grip = true) }
}

/** [SplitLine]'s drawing: the line, and with [grip] the grip at its middle. */
private fun DrawScope.drawSplitLine(
    room: NormRect,
    split: SideBySide,
    grip: Boolean,
) {
    val box = lineBox(room, split)
    val start = Offset((box.x * size.width).toFloat(), (box.y * size.height).toFloat())
    val end = Offset(((box.x + box.w) * size.width).toFloat(), ((box.y + box.h) * size.height).toFloat())
    drawLine(Color.Black.copy(alpha = 0.5f), start, end, 4.dp.toPx())
    drawLine(Color.White, start, end, 2.dp.toPx())
    if (!grip) return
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

/** Test tag of the line between two pictures side by side, drawn while one is selected (cm-split-screen). */
const val SPLIT_LINE_TAG = "editor_preview_split_line"

/** The grip on that line: long along it, thin across it. */
private val GRIP_LENGTH = 40.dp
private val GRIP_THICKNESS = 10.dp

/** How close to a corner's place or the window's middle line a box snaps to it. */
private val SNAP = 12.dp

/**
 * A part of two pictures held to be swapped (cm-two-pictures-drag-swap): drawn at [rect]; [start] is where it was
 * held, [live] where its picture is drawn on the preview now (its own place, swapped or not), and [settleTo], once the
 * finger has lifted, where it settles.
 */
private data class Lifted(
    val rect: NormRect,
    val start: NormRect,
    val live: NormRect,
    val room: NormRect,
    /** The two as they were when the finger was held: the line the finger goes past to swap them. */
    val split: SideBySide,
    val settleTo: NormRect? = null,
)

/**
 * The held part, lifted: its own picture (from [picture], the preview as drawn), a little bigger than its place where
 * the frame window has room (else as big as fits, the same shape), moved with the finger and kept inside the window,
 * with a soft shadow under it and the selection outline round it. The place its picture is taken from is covered with a
 * plain dark grey, an empty slot, and the line to go past to swap the two is drawn. Once the finger lifts it slides
 * into its place and the lift goes, then it is taken away.
 */
@Composable
private fun LiftedPart(
    state: MutableState<Lifted?>,
    picture: GraphicsLayer,
) {
    val lifted = state.value ?: return
    val media = LocalMediaColors.current
    val density = LocalDensity.current
    val glow = remember(media, density) { glowPaint(media, with(density) { SelectionOutline.GLOW.toPx() }) }
    val shadow =
        remember(density) {
            Paint().apply {
                asFrameworkPaint().apply {
                    isAntiAlias = true
                    color = Color.Black.toArgb()
                    maskFilter = BlurMaskFilter(with(density) { LIFT_SHADOW.toPx() }, BlurMaskFilter.Blur.NORMAL)
                }
            }
        }
    val settle = remember { Animatable(0f) }
    // Where the part was when the finger lifted: it slides from there.
    val from = remember(lifted.settleTo) { lifted.rect }
    LaunchedEffect(lifted.settleTo) {
        if (lifted.settleTo == null) return@LaunchedEffect
        settle.snapTo(0f)
        settle.animateTo(1f, tween(SETTLE_MS))
        if (state.value?.settleTo == lifted.settleTo) state.value = null
    }
    val t = if (lifted.settleTo == null) 0f else settle.value
    val rect = lifted.settleTo?.let { lerp(from, it, t.toDouble()) } ?: lifted.rect
    // How lifted it is: fully while held, none once settled.
    val lift = 1f - t
    Canvas(Modifier.fillMaxSize().testTag(LIFTED_PART_TAG)) {
        val corner = CornerRadius(LIFT_CORNER.toPx())
        val live = lifted.live
        // The place its picture is taken from: an empty slot while it is held away from it.
        drawRect(
            VACATED.copy(alpha = VACATED.alpha * lift),
            Offset((live.x * size.width).toFloat(), (live.y * size.height).toFloat()),
            Size((live.w * size.width).toFloat(), (live.h * size.height).toFloat()),
        )
        // Where the finger goes past to swap the two: the line as it was when the finger was held, under the card and
        // without its grip, since it cannot be dragged now.
        if (lifted.settleTo == null) drawSplitLine(lifted.room, lifted.split, grip = false)
        // A little bigger while lifted, about its middle, as far as the frame window has room, and inside it by a margin
        // that keeps it off a frame's border drawn over the window's edge (it settles back to its place exactly).
        val room = lifted.room
        val margin = LIFT_MARGIN.toPx() * lift
        val roomL = (room.x * size.width).toFloat() + margin
        val roomT = (room.y * size.height).toFloat() + margin
        val roomR = ((room.x + room.w) * size.width).toFloat() - margin
        val roomB = ((room.y + room.h) * size.height).toFloat() - margin
        val rw = (rect.w * size.width).toFloat().coerceAtLeast(1f)
        val rh = (rect.h * size.height).toFloat().coerceAtLeast(1f)
        // One scale both ways, so the picture keeps its shape: a little bigger, or as big as fits inside the margin.
        val grow = minOf(1f + (LIFT_SCALE - 1f) * lift, (roomR - roomL) / rw, (roomB - roomT) / rh).coerceAtLeast(0.1f)
        val w = rw * grow
        val h = rh * grow
        val l = (((rect.x + rect.w / 2) * size.width).toFloat() - w / 2).coerceIn(roomL, maxOf(roomL, roomR - w))
        val top = (((rect.y + rect.h / 2) * size.height).toFloat() - h / 2).coerceIn(roomT, maxOf(roomT, roomB - h))
        drawIntoCanvas {
            val paint = shadow.asFrameworkPaint()
            paint.alpha = (SHADOW_ALPHA * lift * 255).toInt()
            val drop = LIFT_DROP.toPx() * lift
            it.nativeCanvas.drawRoundRect(l, top + drop, l + w, top + h + drop, corner.x, corner.y, paint)
        }
        // Its own picture, from where the preview draws it now, scaled into the lifted box.
        val shape = RoundRect(l, top, l + w, top + h, corner)
        clipPath(Path().apply { addRoundRect(shape) }) {
            // The live place and the card's own place have the same size (each part keeps its size when swapped).
            val sx = w / (live.w * size.width).toFloat().coerceAtLeast(1f)
            val sy = h / (live.h * size.height).toFloat().coerceAtLeast(1f)
            translate(l, top) {
                scale(sx, sy, Offset.Zero) {
                    translate(-(live.x * size.width).toFloat(), -(live.y * size.height).toFloat()) { drawLayer(picture) }
                }
            }
        }
        drawSelectionOutline(Offset(l, top), Size(w, h), corner.x, SelectionOutline.LINE.toPx(), media, glow)
    }
}

private fun lerp(
    a: NormRect,
    b: NormRect,
    t: Double,
) = NormRect(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.w + (b.w - a.w) * t, a.h + (b.h - a.h) * t)

/** Test tag of a held part of two pictures, lifted (cm-two-pictures-drag-swap). */
const val LIFTED_PART_TAG = "editor_preview_lifted_part"

/**
 * How a held part is lifted: this much bigger, at least this far inside the frame window, its shadow this far down,
 * this soft and this dark, its corners this round.
 */
private const val LIFT_SCALE = 1.04f
private val LIFT_MARGIN = 8.dp
private val LIFT_DROP = 8.dp
private val LIFT_SHADOW = 16.dp
private const val SHADOW_ALPHA = 0.6f
private val LIFT_CORNER = 8.dp

/** The empty slot a held part's picture is taken from: a plain dark grey that hides what is under it. */
private val VACATED = Color(0xFF303030)

/** How long a held part takes to settle into its place once the finger lifts. */
private const val SETTLE_MS = 200
