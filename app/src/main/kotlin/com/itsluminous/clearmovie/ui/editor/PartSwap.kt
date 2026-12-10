package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.SplitSide

/**
 * The two parts of Two pictures swapped by holding one and dragging it to the other side (cm-two-pictures-drag-swap),
 * pure so it is unit-tested. Rectangles and places are in canvas units (0..1 each way).
 *
 * A finger held still on either part, then moved, carries that part with it along the line between the two (across
 * for side by side, up and down for top and bottom). Once the finger is past that line, where it was when the finger
 * was held, by [BAND] of the picture's length, the two have swapped places, as Swap places does. Back past it by as
 * much, they are as they were. Between the two nothing changes, so a finger resting on the line does not swap them
 * back and forth. At half each, the line is the middle of the picture.
 */
internal object PartSwap {
    /**
     * A part held: [pair] is the Two pictures item as it was when the finger was held still at ([fromX], [fromY]),
     * [onItem] whether the finger is on that item's own part (else on the main row's photo or video), and [heldId] the
     * item whose picture is under the finger.
     */
    data class Hold(
        val pair: PipTouch.Target,
        val onItem: Boolean,
        val heldId: ClipId,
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
     * shows on top there. Null when no two share the picture, the finger is off them, the main row shows no photo or
     * video there (a touch there is not claimed, so it is never held), or a caption, a small picture in picture or a
     * frame is on top there (that one keeps the touch, as before). [minW] x [minH] is the least a box is held over, as
     * for [PlaceTouch.hit].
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
        val finger = if (hold.across) x else y
        // How far past the line the finger is, toward the side it did not start on, in parts of the picture's length.
        val past = (finger - hold.split.lineAt(room)) / length * (if (hold.startsFirst) 1.0 else -1.0)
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
     * How far the lifted card lags a finger that is at [at] (pixels) on its first move past the touch [slop] from
     * where it was held, [from]: the slop along the way it moved, so the card starts where the finger passed the slop
     * and does not jump. Added to the finger for the rest of the hold. None when it has not moved past the slop.
     */
    fun cardShift(
        from: Offset,
        at: Offset,
        slop: Float,
    ): Offset {
        val moved = at - from
        val length = moved.getDistance()
        if (!length.isFinite() || length <= slop || length <= 0f) return Offset.Zero
        return moved * (-slop / length)
    }

    /**
     * Where the lifted card is drawn (pixels), [lift] of the way lifted (1 held, 0 settled): [Card.picture] is the held
     * part's picture, [rect] scaled about its middle by one factor both ways, up to [maxScale] along the line it moves
     * on as far as [room] (the frame window) has room, and never smaller than its place. [Card.box] is what shows of it,
     * the card's edge: the picture inside [room] by [margin] across the line too, where it is cut rather than shrunk.
     * At [lift] 0 both are [rect] exactly.
     */
    fun card(
        rect: Rect,
        room: Rect,
        across: Boolean,
        lift: Float,
        margin: Float,
        maxScale: Float,
    ): Card {
        val l = lift.coerceIn(0f, 1f)
        val along = if (across) rect.width else rect.height
        val roomAlong = if (across) room.width else room.height
        val fit = if (along > 0f) (roomAlong - 2 * margin) / along else 1f
        val scale = 1f + (minOf(maxScale, fit).coerceAtLeast(1f) - 1f) * l
        val w = rect.width * scale
        val h = rect.height * scale
        val cx = rect.center.x
        val cy = rect.center.y
        val picture = Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        val inset = margin * l
        val inner = Rect(room.left + inset, room.top + inset, room.right - inset, room.bottom - inset)
        // Moved inside the window by the margin along the line, then cut to it across the line.
        val dx = if (across) shiftInto(picture.left, picture.right, inner.left, inner.right) else 0f
        val dy = if (across) 0f else shiftInto(picture.top, picture.bottom, inner.top, inner.bottom)
        val moved = picture.translate(dx, dy)
        val box =
            if (across) {
                Rect(moved.left, maxOf(moved.top, inner.top), moved.right, minOf(moved.bottom, inner.bottom))
            } else {
                Rect(maxOf(moved.left, inner.left), moved.top, minOf(moved.right, inner.right), moved.bottom)
            }
        return Card(moved, if (box.width > 0f && box.height > 0f) box else moved)
    }

    /** The lifted card: [picture] where the held part's picture is drawn, [box] the part of it that shows. */
    data class Card(
        val picture: Rect,
        val box: Rect,
    )

    /** How far to move [start]..[end] so it lies inside [lo]..[hi] (its middle on theirs when it is longer). */
    private fun shiftInto(
        start: Float,
        end: Float,
        lo: Float,
        hi: Float,
    ): Float =
        when {
            end - start > hi - lo -> (lo + hi) / 2 - (start + end) / 2
            start < lo -> lo - start
            end > hi -> hi - end
            else -> 0f
        }

    /**
     * How far past the line (in parts of the picture's length) the finger goes before the two swap, and back before
     * they swap back: on a phone held upright, about 16 dp across a side-by-side picture.
     */
    const val BAND = 0.04

    private fun NormRect.holds(
        x: Double,
        y: Double,
    ) = x >= this.x && x <= this.x + w && y >= this.y && y <= this.y + h
}
