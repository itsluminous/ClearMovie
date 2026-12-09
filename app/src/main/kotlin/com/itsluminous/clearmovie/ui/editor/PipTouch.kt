package com.itsluminous.clearmovie.ui.editor

import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Corner
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Preset
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.Spot
import com.itsluminous.clearmovie.domain.model.TrackType
import com.itsluminous.clearmovie.render.plan.pictureWindow
import kotlin.math.abs

/** The merge key of a picture-in-picture item's placement edits: a drag or pinch, or a visit to its Position panel. */
internal fun pipMergeKey(id: ClipId) = "pip_place:${id.value}"

/**
 * The rules for placing a picture in picture by touch on the preview
 * (cm-pip-touch), pure so they are unit-tested. Rectangles are in canvas
 * units (0..1 each way); a gesture's pan is in the same units.
 */
internal object PipTouch {
    /** A picture-in-picture item showing at a moment: its [rect] inside its [room] (the frame window), from [placement]. */
    data class Target(
        val clipId: ClipId,
        val placement: PipPlacement,
        val room: NormRect,
        val rect: NormRect,
    )

    /**
     * The picture-in-picture items showing at [ms] of [project], the one drawn
     * on top first, each where the preview and the export draw it on a canvas
     * [canvasAspect] wide per unit of height. A row drawn under the photos and
     * videos (Show at bottom) is hidden by them, so it offers nothing to touch.
     */
    fun targetsAt(
        project: Project,
        preset: Preset?,
        ms: Long,
        canvasAspect: Double = project.shape.aspect,
    ): List<Target> =
        project.stacking.drop(project.stacking.indexOf(project.main.id) + 1).reversed().flatMap { id ->
            val track = project.track(id)
            if (track == null || track.type != TrackType.VISUAL || !track.enabled) return@flatMap emptyList()
            track.clips.mapNotNull { clip ->
                if (clip !is MediaClip || ms < clip.startMs || ms >= clip.endMs) return@mapNotNull null
                val placement = clip.pip ?: PipPlacement.DEFAULT
                val room = pictureWindow(project, preset, clip.startMs, clip.endMs)
                Target(clip.id, placement, room, placement.rectIn(room, canvasAspect))
            }
        }

    /**
     * The target a touch at ([x], [y]) holds: the [preferred] one (the
     * selected item) when the touch is on it, else the top one under it. A
     * box narrower or shorter than [minW] x [minH] is held over that much,
     * centred on it, so every box is a 48 dp target.
     */
    fun hit(
        targets: List<Target>,
        x: Double,
        y: Double,
        minW: Double,
        minH: Double,
        preferred: ClipId? = null,
    ): Target? {
        fun on(t: Target): Boolean {
            val padX = ((minW - t.rect.w) / 2).coerceAtLeast(0.0)
            val padY = ((minH - t.rect.h) / 2).coerceAtLeast(0.0)
            return x >= t.rect.x - padX && x <= t.rect.x + t.rect.w + padX && y >= t.rect.y - padY && y <= t.rect.y + t.rect.h + padY
        }
        return targets.firstOrNull { it.clipId == preferred && on(it) } ?: targets.firstOrNull(::on)
    }

    /** Which centre lines a placement snapped to, for the guides the preview draws while dragging. */
    data class Snaps(
        val centreX: Boolean = false,
        val centreY: Boolean = false,
        val corner: Corner? = null,
    )

    /** Whether going from [old] to [new] reaches a middle line or a corner [old] was not on (the moment to tick). */
    fun reaches(
        old: Snaps,
        new: Snaps,
    ): Boolean = (new.centreX && !old.centreX) || (new.centreY && !old.centreY) || (new.corner != null && new.corner != old.corner)

    /**
     * Where [from] goes when a gesture has panned it by ([panX], [panY]) and
     * pinched it by [zoom]: its middle follows the fingers and its size is
     * [from]'s times [zoom] (within the size range), kept inside its room. A
     * box within [snapX] x [snapY] of a corner's place goes back into that
     * corner, and one within that of the room's middle line is centred on it;
     * a box in its corner that is only pinched stays in its corner.
     */
    fun transformed(
        from: Target,
        panX: Double,
        panY: Double,
        zoom: Double,
        canvasAspect: Double,
        snapX: Double,
        snapY: Double,
    ): Pair<PipPlacement, Snaps> {
        val scale = (from.placement.scale * zoom).coerceIn(PipPlacement.MIN_SCALE, PipPlacement.MAX_SCALE)
        val room = from.room
        val (w, h) = PipPlacement.sizeAt(scale, room, canvasAspect)
        if (from.placement.inCorner && abs(panX) <= snapX && abs(panY) <= snapY) {
            return from.placement.copy(scale = scale) to Snaps(corner = from.placement.corner)
        }
        val cx = from.rect.x + from.rect.w / 2 + panX
        val cy = from.rect.y + from.rect.h / 2 + panY
        val spot = Spot.of(NormRect(cx - w / 2, cy - h / 2, w, h), room)
        val placed = spot.place(room, w, h)
        for (corner in Corner.entries) {
            val c = PipPlacement.cornerRect(corner, room, w, h, canvasAspect)
            if (abs(placed.x - c.x) <= snapX && abs(placed.y - c.y) <= snapY) {
                return PipPlacement(corner, scale) to Snaps(corner = corner)
            }
        }
        val centreX = abs(placed.x + w / 2 - (room.x + room.w / 2)) <= snapX
        val centreY = abs(placed.y + h / 2 - (room.y + room.h / 2)) <= snapY
        val snapped = Spot(if (centreX) 0.5 else spot.x, if (centreY) 0.5 else spot.y)
        return PipPlacement(from.placement.corner, scale, snapped) to Snaps(centreX, centreY)
    }
}
