package com.itsluminous.clearmovie.domain.model

import kotlinx.serialization.Serializable

/**
 * Where a box sits inside the room it may move in (cm-pip-touch): [x] and
 * [y] are its share of the room left beside it each way, 0 at the left (or
 * top) edge, 1 at the right (or bottom) edge and 0.5 in the middle. A box
 * placed this way is inside its room at any size and in any shape of room,
 * so it keeps its place when the frame's picture area or the video's shape
 * changes, and a size change keeps the edge it sits against.
 *
 * Picture in picture is placed this way once it is dragged off its corner.
 * The follow-ons that place captions, frames, photos and videos by touch can
 * use it too: a position is a [Spot] and a size, never pixels.
 */
@Serializable
data class Spot(
    val x: Double,
    val y: Double,
) {
    /** Both shares are numbers in 0..1. */
    val isValid: Boolean get() = x.isFinite() && y.isFinite() && x in 0.0..1.0 && y in 0.0..1.0

    /** A box [w] x [h] (canvas units) at this spot inside [room]; a box larger than its room is centred on it. */
    fun place(
        room: NormRect,
        w: Double,
        h: Double,
    ): NormRect = NormRect(room.x + share(room.w - w, x), room.y + share(room.h - h, y), w, h)

    companion object {
        /** In the middle of its room. */
        val CENTRE = Spot(0.5, 0.5)

        /** Where [box] sits in [room], as a [Spot]: kept in 0..1, so a box past an edge is taken back to it. */
        fun of(
            box: NormRect,
            room: NormRect,
        ): Spot = Spot(shareOf(box.x - room.x, room.w - box.w), shareOf(box.y - room.y, room.h - box.h))

        private fun share(
            left: Double,
            at: Double,
        ): Double = if (left <= 0.0) left / 2 else left * at

        private fun shareOf(
            offset: Double,
            left: Double,
        ): Double = if (left <= ROOM_EPSILON) 0.5 else (offset / left).coerceIn(0.0, 1.0)

        /** Less room than this (canvas units) is none: the box fills its room that way. */
        private const val ROOM_EPSILON = 1e-9
    }
}
