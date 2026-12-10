package com.itsluminous.clearmovie.ui.editor

import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.SplitSide

/**
 * The two parts of Two pictures swapped by holding one and dragging it to the other side (cm-two-pictures-drag-swap),
 * pure so it is unit-tested. Rectangles and places are in canvas units (0..1 each way).
 *
 * A finger held still on either part, then moved, carries that part with it along the line between the two (across
 * for side by side, up and down for top and bottom). Once the part's middle, moved with the finger, is past the
 * middle of the picture by [BAND] of its length, toward the other side, the two have swapped places, as Swap places
 * does; back past the middle by as much, they are as they were. Between the two, nothing changes, so a finger that
 * rests on the middle does not swap them back and forth.
 */
internal object PartSwap {
    /**
     * A part held: [pair] is the Two pictures item as it was when the finger was held still at ([fromX], [fromY]),
     * [onItem] whether the finger is on that item's own part (else on the main row's), and [heldId] the item whose
     * picture is under the finger (null when the main row shows no photo or video there).
     */
    data class Hold(
        val pair: PipTouch.Target,
        val onItem: Boolean,
        val heldId: ClipId?,
        val fromX: Double,
        val fromY: Double,
    ) {
        val split: SideBySide = requireNotNull(pair.split) { "Not two pictures" }
        val room: NormRect get() = pair.room
        val across: Boolean get() = split.side.across

        /** Where the held part was when the finger was held still. */
        val start: NormRect get() = partOf(split)

        /** Whether the held part started first: on the left, or at the top. */
        val startsFirst: Boolean
            get() {
                val side = if (onItem) split.side else split.side.opposite
                return side == SplitSide.LEFT || side == SplitSide.TOP
            }

        /** The held part's place when the two share the picture as [layout] says. */
        fun partOf(layout: SideBySide): NormRect = if (onItem) layout.ownRect(room) else layout.otherRect(room)

        /** The Two pictures item's layout, swapped or not. */
        fun layout(swapped: Boolean): SideBySide = if (swapped) split.swapped() else split
    }

    /**
     * What a finger held still at ([x], [y]) holds of [targets] (as [PlaceTouch.targetsAt] gives them, top first):
     * a part of the Two pictures pair on top, when that part, the item's or the main row's photo or video, is what
     * shows on top there. Null when no two share the picture, the finger is off them, or a caption, a small picture
     * in picture or a frame is on top there (that one keeps the touch, as before). [minW] x [minH] is the least a box
     * is held over, as for [PlaceTouch.hit].
     */
    fun heldAt(
        targets: List<PlaceTouch.Target>,
        x: Double,
        y: Double,
        minW: Double,
        minH: Double,
    ): Hold? {
        val pair = targets.firstNotNullOfOrNull { (it as? PlaceTouch.Pip)?.pip?.takeIf { p -> p.split != null } } ?: return null
        val split = pair.split!!
        val own = split.ownRect(pair.room)
        val other = split.otherRect(pair.room)
        val onItem = own.holds(x, y)
        if (!onItem && !other.holds(x, y)) return null
        val top = PlaceTouch.hit(targets, x, y, minW, minH)
        val heldId =
            when {
                top is PlaceTouch.Pip && top.clipId == pair.clipId -> pair.clipId
                top is PlaceTouch.Picture -> top.clipId
                top == null && !onItem -> null
                else -> return null
            }
        // The item's part is the item's: a photo under it, which only shows in the other part, is not what is held.
        if (onItem != (heldId == pair.clipId)) return null
        return Hold(pair, onItem, heldId, x, y)
    }

    /**
     * Whether [hold]'s two parts have swapped places with the finger at ([x], [y]), when they [were] swapped or not
     * at its last place: see [PartSwap].
     */
    fun swappedAt(
        hold: Hold,
        x: Double,
        y: Double,
        were: Boolean,
    ): Boolean {
        val room = hold.room
        val length = if (hold.across) room.w else room.h
        if (length <= 0.0 || !x.isFinite() || !y.isFinite()) return were
        val start = hold.start
        val middle =
            if (hold.across) start.x + start.w / 2 + (x - hold.fromX) else start.y + start.h / 2 + (y - hold.fromY)
        val roomMiddle = if (hold.across) room.x + room.w / 2 else room.y + room.h / 2
        // How far past the picture's middle the part is, toward the side it did not start on, in parts of its length.
        val past = (middle - roomMiddle) / length * (if (hold.startsFirst) 1.0 else -1.0)
        return when {
            past > BAND -> true
            past < -BAND -> false
            else -> were
        }
    }

    /** Where [hold]'s part is drawn, lifted, with the finger at ([x], [y]): moved with it along the line, inside the picture. */
    fun lifted(
        hold: Hold,
        x: Double,
        y: Double,
    ): NormRect {
        val start = hold.start
        val room = hold.room
        return if (hold.across) {
            val dx = if (x.isFinite()) x - hold.fromX else 0.0
            start.copy(x = (start.x + dx).coerceIn(room.x, maxOf(room.x, room.x + room.w - start.w)))
        } else {
            val dy = if (y.isFinite()) y - hold.fromY else 0.0
            start.copy(y = (start.y + dy).coerceIn(room.y, maxOf(room.y, room.y + room.h - start.h)))
        }
    }

    /** Where [hold]'s part settles once the finger lifts: its own place, swapped or not. */
    fun settled(
        hold: Hold,
        swapped: Boolean,
    ): NormRect = hold.partOf(hold.layout(swapped))

    /**
     * How far past the picture's middle (in parts of its length) the held part's middle goes before the two swap, and
     * back before they swap back. Less than half the smallest part (10%), so even the biggest part can get there.
     */
    const val BAND = 0.04

    private fun NormRect.holds(
        x: Double,
        y: Double,
    ) = x >= this.x && x <= this.x + w && y >= this.y && y <= this.y + h
}
