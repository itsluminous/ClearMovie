package com.itsluminous.clearmovie.ui.editor

import com.itsluminous.clearmovie.domain.model.CaptionStyle
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.FramePlace
import com.itsluminous.clearmovie.domain.model.MainSlot
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PictureView
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.PresetRole
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.Rotation
import com.itsluminous.clearmovie.domain.model.Spot
import com.itsluminous.clearmovie.domain.model.TextClip
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.mainLayout
import com.itsluminous.clearmovie.domain.model.totalDurationMs
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.render.plan.SideBySideSpan
import com.itsluminous.clearmovie.render.plan.frameAreaOnCanvas
import com.itsluminous.clearmovie.render.plan.frameBox
import com.itsluminous.clearmovie.render.plan.frameRect
import com.itsluminous.clearmovie.render.plan.pictureWindow
import com.itsluminous.clearmovie.render.plan.placedFrameRect
import com.itsluminous.clearmovie.render.plan.sideBySideSpans
import com.itsluminous.clearmovie.render.plan.spanAt
import com.itsluminous.clearmovie.render.plan.spansOver
import kotlin.math.abs

/** The merge key of a frame's or a MAIN photo's or video's place edits (cm-place-others): a drag or pinch, or a Position visit. */
internal fun placeMergeKey(id: ClipId) = "place:${id.value}"

/**
 * What a touch on the preview can hold besides a picture in picture
 * (cm-place-others), and the rules for moving and resizing each, pure so
 * they are unit-tested. Rectangles are in canvas units (0..1 each way); a
 * gesture's pan is in the same units.
 */
internal object PlaceTouch {
    /** Something on the preview a touch can hold: [rect] is where it shows (and its outline while selected). */
    sealed interface Target {
        val clipId: ClipId
        val rect: NormRect

        /** Where its guides are drawn: the room it moves in. */
        val room: NormRect
    }

    /** A picture in picture: [pip] as [PipTouch] places it. */
    data class Pip(
        val pip: PipTouch.Target,
    ) : Target {
        override val clipId get() = pip.clipId
        override val rect get() = pip.rect
        override val room get() = pip.room
    }

    /** A caption, drawn with [style] (its own over the video's defaults). */
    data class Caption(
        override val clipId: ClipId,
        val style: CaptionStyle,
        val defaults: CaptionStyle,
    ) : Target {
        override val rect get() = style.box
        override val room get() = NormRect.FULL
    }

    /**
     * A frame, drawn at [rect] (at [usual] before it was placed), its picture area at [area] on the canvas (null: it
     * has none of its own, as a frame added and never set up).
     */
    data class Frame(
        override val clipId: ClipId,
        val usual: NormRect,
        val place: FramePlace?,
        override val rect: NormRect,
        val area: NormRect?,
    ) : Target {
        override val room get() = NormRect.FULL
    }

    /**
     * A photo or video on MAIN, in its picture area [window]: its fill or fit makes it [fitW] x [fitH], and [view]
     * zooms and moves it there.
     */
    data class Picture(
        override val clipId: ClipId,
        val window: NormRect,
        val fitW: Double,
        val fitH: Double,
        val view: PictureView,
    ) : Target {
        override val rect get() = window
        override val room get() = window

        /** Where the picture itself lands now. */
        val shown: NormRect get() = view.rectIn(window, fitW, fitH)
    }

    /**
     * What shows at [ms] of [project] that a touch can hold, the one drawn on top first, each where the preview and
     * the export draw it on a canvas [canvasAspect] wide per unit of height: captions, pictures in picture, frames,
     * and the photo or video on MAIN. A row that is switched off, or one drawn under the photos and videos, offers
     * nothing. [pictureAspect] is a photo's or video's own shape (width over height, as shown before
     * the user turns it), or null while it is not known (it is then taken to fill its window).
     */
    fun targetsAt(
        project: Project,
        preset: Preset?,
        ms: Long,
        canvasAspect: Double = project.shape.aspect,
        pictureAspect: (MediaRef) -> Double? = { null },
    ): List<Target> {
        // PipTouch keeps only what shows: a row under the photos and videos is hidden by them, but for an item side by
        // side (cm-split-screen), which they leave its part of the picture to.
        val pips = PipTouch.targetsAt(project, preset, ms, canvasAspect).associateBy { it.clipId }
        val main = project.stacking.indexOf(project.main.id).coerceAtLeast(0)
        return project.stacking.withIndex().reversed().flatMap { (at, id) ->
            val track = project.track(id)
            when {
                track == null || !track.enabled -> {
                    emptyList()
                }

                // A row drawn under the photos and videos (Show at bottom) is hidden by them.
                at < main -> {
                    if (track.type == TrackType.VISUAL) track.clips.mapNotNull { pips[it.id]?.let(::Pip) } else emptyList()
                }

                id == project.main.id -> {
                    listOfNotNull(mainTarget(project, preset, ms, canvasAspect, pictureAspect))
                }

                track.type == TrackType.TEXT -> {
                    track.clips.filterIsInstance<TextClip>().filter { ms >= it.startMs && ms < it.endMs }.map {
                        Caption(it.id, it.style.resolve(project.captionDefaults), project.captionDefaults)
                    }
                }

                track.type == TrackType.VISUAL -> {
                    track.clips.mapNotNull { pips[it.id]?.let(::Pip) }
                }

                track.type == TrackType.OVERLAY -> {
                    track.clips.filterIsInstance<OverlayClip>().filter { ms >= it.startMs && ms < it.endMs }.mapNotNull {
                        frameTarget(project, preset, track.presetRole == PresetRole.FRAME, it)
                    }
                }

                else -> {
                    emptyList()
                }
            }
        }
    }

    private fun frameTarget(
        project: Project,
        preset: Preset?,
        isPreset: Boolean,
        clip: OverlayClip,
    ): Frame? {
        val aspect = project.shape.aspect
        val box = if (isPreset) frameBox(project, preset) else NormRect.FULL
        val ownArea = if (isPreset) clip.area ?: preset?.frame?.contentRect ?: return null else clip.area
        val usual = frameRect(box, clip.rotation, aspect)
        val area = ownArea?.let { frameAreaOnCanvas(it, box, clip.rotation, aspect, clip.place) }
        return Frame(clip.id, usual, clip.place, placedFrameRect(box, clip.rotation, aspect, clip.place), area)
    }

    private fun mainTarget(
        project: Project,
        preset: Preset?,
        ms: Long,
        canvasAspect: Double,
        pictureAspect: (MediaRef) -> Double?,
    ): Picture? {
        val slot = project.mainLayout().lastOrNull { it.startMs <= ms && ms < it.endMs } ?: return null
        val clip = slot.clip as? MediaClip ?: return null
        if (clip !is PhotoClip && clip !is VideoClip) return null
        // While an item side by side plays (cm-split-screen), the photo or video fills its own part of the window,
        // cropped, and is zoomed and moved there, as the export draws it: the same pieces, slivers and all.
        val us = ms * RenderPlanBuilder.US
        val (copies, spans) = mainCopies(project, preset, slot)
        val shared = copies.firstOrNull { (from, until) -> us in from until until }?.let { (from, until) -> spanAt(from, until, spans, us) }
        return pictureIn(project, preset, slot, shared, canvasAspect, pictureAspect)
    }

    /**
     * Photo or video [slot]'s clip as a target in its whole window ([shared] null) or in its part of a side-by-side
     * stretch, cropped to fill it.
     */
    private fun pictureIn(
        project: Project,
        preset: Preset?,
        slot: MainSlot,
        shared: SideBySideSpan?,
        canvasAspect: Double,
        pictureAspect: (MediaRef) -> Double?,
    ): Picture {
        val clip = slot.clip as MediaClip
        val window = shared?.mainRect ?: pictureWindow(project, preset, slot.startMs, slot.endMs)
        val fit = if (shared != null) Fit.FILL_CROP else clip.fit
        val own = pictureAspect(clip.media)?.takeIf { it > 0.0 && it.isFinite() }
        val turned = clip.rotation == Rotation.R90 || clip.rotation == Rotation.R270
        // Not known yet: taken to fill its window exactly, so a drag does nothing until it is (a pinch still zooms).
        val (w, h) = own?.let { PictureView.fitted(fit, if (turned) 1.0 / it else it, window, canvasAspect) } ?: (window.w to window.h)
        return Picture(clip.id, window, w, h, clip.view ?: PictureView.PLAIN)
    }

    /**
     * The copies of photo or video [slot] the export draws (one per pass of a looped video): from and until, in us of
     * the video, and the stretches side by side it may share (cm-split-screen).
     */
    private fun mainCopies(
        project: Project,
        preset: Preset?,
        slot: MainSlot,
    ): Pair<List<Pair<Long, Long>>, List<SideBySideSpan>> {
        val spans =
            sideBySideSpans(project, project.totalDurationMs() * RenderPlanBuilder.US) {
                pictureWindow(project, preset, it.startMs, it.endMs)
            }
        val durUs = slot.durationMs * RenderPlanBuilder.US
        val copies = (slot.clip as? VideoClip)?.let { RenderPlanBuilder.evenSplit(durUs, it.loops) } ?: listOf(0L to durUs)
        return copies.map { (offset, length) -> (slot.startMs * RenderPlanBuilder.US + offset).let { it to it + length } } to spans
    }

    /**
     * Every target photo or video [slot] is held as over its time: in its whole window and in each part of the window it
     * shares (cm-split-screen), so the Position panel offers a move that one of them has room for.
     */
    internal fun picturesOver(
        project: Project,
        preset: Preset?,
        slot: MainSlot,
        canvasAspect: Double,
        pictureAspect: (MediaRef) -> Double?,
    ): List<Picture> {
        val (copies, spans) = mainCopies(project, preset, slot)
        return copies
            .flatMap { (from, until) -> spansOver(from, until, spans) }
            .distinct()
            .map { pictureIn(project, preset, slot, it, canvasAspect, pictureAspect) }
    }

    /**
     * The target a touch at ([x], [y]) holds: the [preferred] one (the selected item) when the touch is on it, else
     * the top one under it; a caption or a picture in picture drawn over the preferred one, when the touch is on it, is
     * held before it. A drag or pinch asks with the selected item as [preferred], so it moves what is selected; a tap
     * asks with none, so it selects what is on top and every item stays reachable. A box narrower or shorter than [minW] x [minH] is held over that much, centred on it, so
     * every box is a 48 dp target. A frame is held by its border, outside its picture area, where it shows (through its
     * picture area the photo or video under it shows, and is held); one with no picture area of its own is held only
     * while selected, since what shows through it is the picture under it.
     */
    fun hit(
        targets: List<Target>,
        x: Double,
        y: Double,
        minW: Double,
        minH: Double,
        preferred: ClipId? = null,
    ): Target? {
        fun on(r: NormRect): Boolean {
            val padX = ((minW - r.w) / 2).coerceAtLeast(0.0)
            val padY = ((minH - r.h) / 2).coerceAtLeast(0.0)
            return x >= r.x - padX && x <= r.x + r.w + padX && y >= r.y - padY && y <= r.y + r.h + padY
        }

        fun inside(r: NormRect) = x > r.x && x < r.x + r.w && y > r.y && y < r.y + r.h

        fun holds(t: Target): Boolean =
            when (t) {
                is Frame -> on(t.rect) && (t.clipId == preferred || (t.area != null && !inside(t.area)))
                is Picture -> inside(t.window) || (t.clipId == preferred && on(t.window))
                else -> on(t.rect)
            }
        val chosen = targets.indexOfFirst { it.clipId == preferred && holds(it) }
        if (chosen < 0) return targets.firstOrNull(::holds)
        // A selected frame or photo covers most of the picture: a caption or a picture in picture drawn over it, which
        // the finger is plainly on, is still held (and so stays reachable).
        val small = targets.take(chosen).firstOrNull { (it is Caption || it is Pip) && holds(it) }
        return small ?: targets[chosen]
    }

    /**
     * Where frame [from] goes when a gesture has panned it by ([panX], [panY]) and pinched it by [zoom]: its middle
     * follows the fingers and its size is [from]'s times [zoom] (within the size range, and back to its full size within
     * [FULL_SNAP] of it), inside the canvas. Within [snapX] x [snapY] of the canvas's middle line it is centred on it.
     */
    fun framed(
        from: Frame,
        panX: Double,
        panY: Double,
        zoom: Double,
        snapX: Double,
        snapY: Double,
    ): Pair<FramePlace, PipTouch.Snaps> {
        val start = from.place ?: FramePlace.of(from.rect, from.usual)
        var scale = (start.scale * zoom).coerceIn(FramePlace.MIN_SCALE, FramePlace.MAX_SCALE)
        if (scale >= FramePlace.MAX_SCALE - FULL_SNAP) scale = FramePlace.MAX_SCALE
        val w = from.usual.w * scale
        val h = from.usual.h * scale
        val cx = from.rect.x + from.rect.w / 2 + panX
        val cy = from.rect.y + from.rect.h / 2 + panY
        val spot = Spot.of(NormRect(cx - w / 2, cy - h / 2, w, h), NormRect.FULL)
        val placed = spot.place(NormRect.FULL, w, h)
        // Only where it can move that way: a frame as wide as the canvas is always on the middle line.
        val centreX = w < 1.0 - EDGE && abs(placed.x + w / 2 - 0.5) <= snapX
        val centreY = h < 1.0 - EDGE && abs(placed.y + h / 2 - 0.5) <= snapY
        return FramePlace(scale, Spot(if (centreX) 0.5 else spot.x, if (centreY) 0.5 else spot.y)) to PipTouch.Snaps(centreX, centreY)
    }

    /**
     * How photo or video [from] is shown when a gesture has panned it by ([panX], [panY]) and pinched it by [zoom]: its
     * zoom times [zoom] (within the zoom range, and back to none within [FULL_SNAP] of it) about where the fingers came
     * down, then moved with them, and never so far that its window shows past its edge (a fitted one stays inside its window). Within
     * [snapX] x [snapY] of the window's middle line it is centred on it.
     */
    fun viewed(
        from: Picture,
        panX: Double,
        panY: Double,
        zoom: Double,
        snapX: Double,
        snapY: Double,
        focusX: Double = from.shown.let { it.x + it.w / 2 },
        focusY: Double = from.shown.let { it.y + it.h / 2 },
    ): Pair<PictureView, PipTouch.Snaps> {
        var z = (from.view.zoom * zoom).coerceIn(PictureView.MIN_ZOOM, PictureView.MAX_ZOOM)
        if (z <= PictureView.MIN_ZOOM + FULL_SNAP) z = PictureView.MIN_ZOOM
        val shown = from.shown
        val w = from.fitW * z
        val h = from.fitH * z
        // Zoomed about where the fingers came down ([focusX], [focusY]), so what is under them stays under them.
        val k = z / from.view.zoom
        val cx = focusX + (shown.x + shown.w / 2 - focusX) * k + panX
        val cy = focusY + (shown.y + shown.h / 2 - focusY) * k + panY
        val view = PictureView.of(NormRect(cx - w / 2, cy - h / 2, w, h), from.window, z)
        val placed = view.rectIn(from.window, from.fitW, from.fitH)
        val window = from.window
        // Only where it can move that way: a picture as wide as its window is always on the middle line.
        val roomX = abs(w - window.w) > EDGE
        val roomY = abs(h - window.h) > EDGE
        val centreX = roomX && abs(placed.x + w / 2 - (window.x + window.w / 2)) <= snapX
        val centreY = roomY && abs(placed.y + h / 2 - (window.y + window.h / 2)) <= snapY

        // A way it cannot move here keeps its place: the one view also serves the picture's other window (its whole
        // window, or its part of it side by side, cm-split-screen), where that way may have room.
        fun spot(
            centre: Boolean,
            room: Boolean,
            moved: Double,
            was: Double,
        ) = if (centre) {
            0.5
        } else if (room) {
            moved
        } else {
            was
        }
        return view.copy(
            spot = Spot(spot(centreX, roomX, view.spot.x, from.view.spot.x), spot(centreY, roomY, view.spot.y, from.view.spot.y)),
        ) to
            PipTouch.Snaps(centreX, centreY)
    }

    /** A size within this share of the full size (or of no zoom) goes back to it, so either is easy to get back to. */
    const val FULL_SNAP = 0.03

    /** Less room than this (canvas units) is none. */
    private const val EDGE = 1e-6
}

/**
 * Which ways frame or MAIN photo or video [id] of [project] can move at its size now, across and up and down, where the
 * preview's touch layer holds it (at the middle of its time), for the Position panel: so it offers only the moves there
 * is room for. A frame can move a way it is smaller than the canvas; a photo or video a way it is bigger or smaller
 * than its window. Both ways when it shows nowhere then.
 */
internal fun placeRoomOf(
    project: Project,
    preset: Preset?,
    id: ClipId,
    pictureAspects: Map<MediaRef, Double>,
): Pair<Boolean, Boolean> {
    val clip = project.clip(id) ?: return true to true
    val slot = project.mainLayout().firstOrNull { it.clip.id == id }
    val at = slot?.let { it.startMs + it.durationMs / 2 } ?: (clip.startMs + clip.durationMs / 2)
    val aspect = project.shape.size(EditorViewModel.PREVIEW_HEIGHT).let { (w, h) -> w.toDouble() / h }
    return when (val t = PlaceTouch.targetsAt(project, preset, at, aspect) { pictureAspects[it] }.firstOrNull { it.clipId == id }) {
        is PlaceTouch.Frame -> {
            (t.rect.w < 1.0 - ROOM) to (t.rect.h < 1.0 - ROOM)
        }

        // In its whole window and in every part it shares side by side (cm-split-screen): a move any of them has room for.
        is PlaceTouch.Picture -> {
            val all = slot?.let { PlaceTouch.picturesOver(project, preset, it, aspect) { m -> pictureAspects[m] } } ?: listOf(t)
            all.any { abs(it.shown.w - it.window.w) > ROOM } to all.any { abs(it.shown.h - it.window.h) > ROOM }
        }

        else -> {
            true to true
        }
    }
}

/** Less room than this (canvas units) is none. */
private const val ROOM = 1e-6
