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

    companion object {
        const val DEFAULT_SHARE = 0.5
        const val MIN_SHARE = 0.2
        const val MAX_SHARE = 0.8

        /** [share] kept in range and rounded to a whole percent, as the panel shows it. */
        fun clampShare(share: Double): Double = (Math.round(share.coerceIn(MIN_SHARE, MAX_SHARE) * 100) / 100.0).coerceIn(MIN_SHARE, MAX_SHARE)

        /**
         * How a picture in picture at [pip] starts sharing the picture: half each, side by side on a
         * landscape or square video ([canvasAspect] at least 1) and one above the other on an upright one,
         * on the side it is nearer to (its corner's, or where it was dragged).
         */
        fun startingFrom(
            pip: PipPlacement,
            canvasAspect: Double,
        ): SideBySide {
            val across = canvasAspect >= 1.0
            val left = pip.spot?.let { it.x < 0.5 } ?: (pip.corner == Corner.TOP_LEFT || pip.corner == Corner.BOTTOM_LEFT)
            val top = pip.spot?.let { it.y < 0.5 } ?: (pip.corner == Corner.TOP_LEFT || pip.corner == Corner.TOP_RIGHT)
            val side =
                when {
                    across && left -> SplitSide.LEFT
                    across -> SplitSide.RIGHT
                    top -> SplitSide.TOP
                    else -> SplitSide.BOTTOM
                }
            return SideBySide(side)
        }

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
