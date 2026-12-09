package com.itsluminous.clearmovie.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Which side of the frame window a picture-in-picture item shown [SideBySide] takes (cm-split-screen). */
@Serializable
enum class SplitSide {
    @SerialName("left")
    LEFT,

    @SerialName("right")
    RIGHT,

    @SerialName("top")
    TOP,

    @SerialName("bottom")
    BOTTOM,
    ;

    /** Side by side (a line from top to bottom between the two), rather than one above the other. */
    val across: Boolean get() = this == LEFT || this == RIGHT

    /** The side the photos and videos on the main row take. */
    val opposite: SplitSide
        get() =
            when (this) {
                LEFT -> RIGHT
                RIGHT -> LEFT
                TOP -> BOTTOM
                BOTTOM -> TOP
            }
}

/**
 * A picture-in-picture item that shares the frame window with the photos and
 * videos on the main row (cm-split-screen): it takes [side] of the window,
 * [share] of its width (or height, top and bottom), and whatever plays on the
 * main row takes the rest, for as long as the item plays. Each fills its part,
 * cropped round its middle. The line between them is where the two parts meet.
 * Items on a row that shares the picture ([Track.sharesPicture]) always have
 * one; a small picture in picture never does.
 */
@Serializable
data class SideBySide(
    val side: SplitSide = SplitSide.RIGHT,
    val share: Double = DEFAULT_SHARE,
) {
    /** The share is a number in [MIN_SHARE]..[MAX_SHARE]. */
    val isValid: Boolean get() = share.isFinite() && share in MIN_SHARE..MAX_SHARE

    /** The item's own part of [room] (the frame window), in canvas units. */
    fun ownRect(room: NormRect): NormRect = part(room, side, share)

    /** The part of [room] the main row's photos and videos take. */
    fun otherRect(room: NormRect): NormRect = part(room, side.opposite, 1.0 - share)

    /** Where the line between the two parts is in [room]: a canvas x when [SplitSide.across], else a canvas y. */
    fun lineAt(room: NormRect): Double =
        when (side) {
            SplitSide.LEFT -> room.x + room.w * share
            SplitSide.RIGHT -> room.x + room.w * (1.0 - share)
            SplitSide.TOP -> room.y + room.h * share
            SplitSide.BOTTOM -> room.y + room.h * (1.0 - share)
        }

    /** This with its line moved to [line] (a canvas x or y, as [lineAt]) in [room], its share kept in range. */
    fun withLineAt(
        room: NormRect,
        line: Double,
    ): SideBySide {
        val length = if (side.across) room.w else room.h
        val start = if (side.across) room.x else room.y
        if (length <= 0.0 || !line.isFinite()) return this
        val before = (line - start) / length
        val mine = if (side == SplitSide.LEFT || side == SplitSide.TOP) before else 1.0 - before
        return copy(share = clampShare(mine))
    }

    /** This laid out side by side ([across]) or one above the other, keeping which comes first and its share. */
    fun laidOut(across: Boolean): SideBySide {
        if (side.across == across) return this
        val first = side == SplitSide.LEFT || side == SplitSide.TOP
        val next = if (across) (if (first) SplitSide.LEFT else SplitSide.RIGHT) else (if (first) SplitSide.TOP else SplitSide.BOTTOM)
        return copy(side = next)
    }

    /** The two parts swapped: this on the other side, each keeping its size. */
    fun swapped(): SideBySide = copy(side = side.opposite)

    companion object {
        const val DEFAULT_SHARE = 0.5
        const val MIN_SHARE = 0.2
        const val MAX_SHARE = 0.8

        /** [share] kept in range and rounded to a whole percent, as the panel shows it. */
        fun clampShare(share: Double): Double =
            (Math.round(share.coerceIn(MIN_SHARE, MAX_SHARE) * 100) / 100.0).coerceIn(MIN_SHARE, MAX_SHARE)

        /**
         * How a photo or video starts sharing the picture (cm-split-screen): half each, beside the main row's on the
         * right on a landscape or square video ([canvasAspect] at least 1), and under them on an upright one.
         */
        fun forShape(canvasAspect: Double): SideBySide = SideBySide(if (canvasAspect >= 1.0) SplitSide.RIGHT else SplitSide.BOTTOM)

        private fun part(
            room: NormRect,
            side: SplitSide,
            share: Double,
        ): NormRect {
            val w = room.w * share
            val h = room.h * share
            return when (side) {
                SplitSide.LEFT -> NormRect(room.x, room.y, w, room.h)
                SplitSide.RIGHT -> NormRect(room.x + room.w - w, room.y, w, room.h)
                SplitSide.TOP -> NormRect(room.x, room.y, room.w, h)
                SplitSide.BOTTOM -> NormRect(room.x, room.y + room.h - h, room.w, h)
            }
        }
    }
}

/**
 * The Two pictures row item that main-row item [clipId] shares the picture with (cm-split-screen): of the items on
 * rows switched on that share the picture and play for at least [MIN_SHARED_MS] of its time, the one playing at
 * [atMs] when there is one, drawn on top first; else the first in time. Null when it shares the picture with none.
 */
fun Project.sideBySideWith(
    clipId: ClipId,
    atMs: Long,
): MediaClip? {
    val slot = mainLayout().firstOrNull { it.clip.id == clipId } ?: return null
    val start = slot.startMs
    val end = slot.startMs + slot.durationMs
    val items =
        stackingTopFirst
            .mapNotNull { track(it) }
            .filter { it.sharesPicture && it.enabled }
            .flatMap { t -> t.clips.filterIsInstance<MediaClip>() }
            .filter { minOf(end, it.endMs) - maxOf(start, it.startMs) >= MIN_SHARED_MS }
    return items.firstOrNull { atMs >= it.startMs && atMs < it.endMs && atMs >= start && atMs < end } ?: items.minByOrNull { it.startMs }
}

/** A main-row item that shares the picture for less than this offers no Two pictures (cm-split-screen). */
const val MIN_SHARED_MS = 100L
