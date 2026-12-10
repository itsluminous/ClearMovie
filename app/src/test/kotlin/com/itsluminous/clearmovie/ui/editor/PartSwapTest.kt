package com.itsluminous.clearmovie.ui.editor

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.CaptionStyle
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PictureView
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.SideBySide
import com.itsluminous.clearmovie.domain.model.SplitSide
import org.junit.Test

/**
 * The two parts of Two pictures swapped by holding one and sliding it across (cm-two-pictures-drag-swap): which part a
 * held finger takes, when the two swap and swap back, where the lifted part is drawn, and where it settles.
 */
class PartSwapTest {
    private val item = ClipId("side")
    private val main = ClipId("main")

    /** A frame window that is not the whole canvas, so every rule is checked against the window, not the canvas. */
    private val room = NormRect(0.1, 0.2, 0.8, 0.6)

    private fun pair(split: SideBySide) = PipTouch.Target(item, PipPlacement.DEFAULT.copy(sideBySide = split), room, split.ownRect(room))

    private fun targets(split: SideBySide): List<PlaceTouch.Target> {
        val other = split.otherRect(room)
        return listOf(PlaceTouch.Pip(pair(split)), PlaceTouch.Picture(main, other, other.w, other.h, PictureView.PLAIN))
    }

    private fun middleOf(r: NormRect) = r.x + r.w / 2 to r.y + r.h / 2

    private fun held(
        split: SideBySide,
        onItem: Boolean,
    ): PartSwap.Hold {
        val (x, y) = middleOf(if (onItem) split.ownRect(room) else split.otherRect(room))
        return requireNotNull(PartSwap.heldAt(targets(split), x, y, 0.01, 0.01))
    }

    /** The room's middle along the line, and a point [by] of its length past it (toward right or bottom). */
    private fun along(
        across: Boolean,
        by: Double,
    ): Double = if (across) room.x + room.w * (0.5 + by) else room.y + room.h * (0.5 + by)

    @Test
    fun `a finger held on either part takes that part, and off them or on a caption over them it takes nothing`() {
        val split = SideBySide(SplitSide.RIGHT, 0.5)
        val onItem = held(split, onItem = true)
        assertThat(onItem.onItem).isTrue()
        assertThat(onItem.heldId).isEqualTo(item)
        assertThat(onItem.start).isEqualTo(split.ownRect(room))
        val onMain = held(split, onItem = false)
        assertThat(onMain.onItem).isFalse()
        assertThat(onMain.heldId).isEqualTo(main)
        assertThat(onMain.start).isEqualTo(split.otherRect(room))
        // Outside the frame window (on a frame's border): nothing to swap.
        assertThat(PartSwap.heldAt(targets(split), 0.05, 0.5, 0.01, 0.01)).isNull()
        // A caption on top there keeps the touch.
        val caption = PlaceTouch.Caption(ClipId("c"), CaptionStyle(box = NormRect(0.6, 0.4, 0.2, 0.1)), CaptionStyle())
        assertThat(PartSwap.heldAt(listOf(caption) + targets(split), 0.7, 0.45, 0.01, 0.01)).isNull()
        // No two pictures at this moment: nothing.
        assertThat(PartSwap.heldAt(targets(split).drop(1), 0.3, 0.5, 0.01, 0.01)).isNull()
        // The main row with no photo or video there still has its part to hold.
        val bare = PartSwap.heldAt(targets(split).take(1), 0.3, 0.5, 0.01, 0.01)
        assertThat(bare?.onItem).isFalse()
        assertThat(bare?.heldId).isNull()
    }

    @Test
    fun `side by side, the left part slid right swaps past the middle and swaps back when slid back`() {
        // The item on the right, so the main row's part is on the left: hold it and slide it right.
        val h = held(SideBySide(SplitSide.RIGHT, 0.5), onItem = false)
        assertThat(h.startsFirst).isTrue()
        val y = h.fromY

        // Its middle starts at a quarter of the room: the finger moves with it.
        fun fingerFor(partMiddle: Double) = h.fromX + (partMiddle - (h.start.x + h.start.w / 2))
        assertThat(PartSwap.swappedAt(h, fingerFor(along(true, 0.0)), y, were = false)).isFalse()
        assertThat(PartSwap.swappedAt(h, fingerFor(along(true, PartSwap.BAND / 2)), y, were = false)).isFalse()
        assertThat(PartSwap.swappedAt(h, fingerFor(along(true, PartSwap.BAND * 1.5)), y, were = false)).isTrue()
        // Resting on the middle keeps what it was, either way: no swapping back and forth.
        assertThat(PartSwap.swappedAt(h, fingerFor(along(true, 0.0)), y, were = true)).isTrue()
        assertThat(PartSwap.swappedAt(h, fingerFor(along(true, -PartSwap.BAND / 2)), y, were = true)).isTrue()
        assertThat(PartSwap.swappedAt(h, fingerFor(along(true, -PartSwap.BAND * 1.5)), y, were = true)).isFalse()
        // An up-and-down move does not count side by side.
        assertThat(PartSwap.swappedAt(h, h.fromX, y + 0.5, were = false)).isFalse()
        assertThat(h.layout(true)).isEqualTo(SideBySide(SplitSide.LEFT, 0.5))
        assertThat(h.layout(false)).isEqualTo(SideBySide(SplitSide.RIGHT, 0.5))
    }

    @Test
    fun `side by side, the right part slid left swaps the same way, to the same result as Swap places`() {
        val split = SideBySide(SplitSide.RIGHT, 0.5)
        val h = held(split, onItem = true)
        assertThat(h.startsFirst).isFalse()
        // Its middle at three quarters: a finger moved half the room to the left takes it to a quarter.
        assertThat(PartSwap.swappedAt(h, h.fromX - room.w * 0.2, h.fromY, were = false)).isFalse()
        assertThat(PartSwap.swappedAt(h, h.fromX - room.w * 0.3, h.fromY, were = false)).isTrue()
        assertThat(h.layout(true)).isEqualTo(split.swapped())
        assertThat(PartSwap.swappedAt(h, h.fromX - room.w * 0.2, h.fromY, were = true)).isFalse()
    }

    @Test
    fun `top and bottom, the top part slid down swaps past the middle, and back up swaps back`() {
        val split = SideBySide(SplitSide.BOTTOM, 0.5)
        val h = held(split, onItem = false)
        assertThat(h.across).isFalse()
        assertThat(h.startsFirst).isTrue()
        assertThat(PartSwap.swappedAt(h, h.fromX, h.fromY + room.h * 0.2, were = false)).isFalse()
        assertThat(PartSwap.swappedAt(h, h.fromX, h.fromY + room.h * 0.3, were = false)).isTrue()
        // A sideways move does not count top and bottom.
        assertThat(PartSwap.swappedAt(h, h.fromX + 0.5, h.fromY, were = false)).isFalse()
        assertThat(PartSwap.swappedAt(h, h.fromX, h.fromY + room.h * 0.2, were = true)).isFalse()
        assertThat(h.layout(true)).isEqualTo(SideBySide(SplitSide.TOP, 0.5))
        // And the bottom part slid up.
        val bottom = held(split, onItem = true)
        assertThat(PartSwap.swappedAt(bottom, bottom.fromX, bottom.fromY - room.h * 0.3, were = false)).isTrue()
    }

    @Test
    fun `parts of different sizes swap when the held one's middle passes the picture's middle, wherever it was held`() {
        // The item takes 80% on the left: its middle is at 40% of the room, so a short slide right swaps it.
        val big = SideBySide(SplitSide.LEFT, 0.8)
        val h = held(big, onItem = true)
        // Held near its right end, already past the room's middle: a hold alone swaps nothing.
        val nearEnd = PartSwap.Hold(pair(big), onItem = true, heldId = item, fromX = room.x + room.w * 0.75, fromY = h.fromY)
        assertThat(PartSwap.swappedAt(nearEnd, nearEnd.fromX, nearEnd.fromY, were = false)).isFalse()
        assertThat(PartSwap.swappedAt(nearEnd, nearEnd.fromX + room.w * 0.05, nearEnd.fromY, were = false)).isFalse()
        assertThat(PartSwap.swappedAt(nearEnd, nearEnd.fromX + room.w * 0.15, nearEnd.fromY, were = false)).isTrue()
        // The main row's 20% on the right has to come most of the way: its middle is at 90%.
        val small = held(big, onItem = false)
        assertThat(PartSwap.swappedAt(small, small.fromX - room.w * 0.4, small.fromY, were = false)).isFalse()
        assertThat(PartSwap.swappedAt(small, small.fromX - room.w * 0.5, small.fromY, were = false)).isTrue()
        // Each keeps its size, as Swap places does.
        assertThat(h.layout(true)).isEqualTo(SideBySide(SplitSide.RIGHT, 0.8))
    }

    @Test
    fun `the lifted part follows the finger along the line, stays inside the picture, and settles in its place`() {
        val split = SideBySide(SplitSide.RIGHT, 0.5)
        val h = held(split, onItem = false)
        val moved = PartSwap.lifted(h, h.fromX + 0.1, h.fromY + 0.3)
        assertThat(moved.x).isWithin(1e-9).of(h.start.x + 0.1)
        assertThat(moved.y).isEqualTo(h.start.y)
        assertThat(moved.w).isEqualTo(h.start.w)
        // Far past the edge: no further than the window's own edge.
        assertThat(PartSwap.lifted(h, h.fromX + 5.0, h.fromY).let { it.x + it.w }).isWithin(1e-9).of(room.x + room.w)
        assertThat(PartSwap.lifted(h, h.fromX - 5.0, h.fromY).x).isWithin(1e-9).of(room.x)
        assertThat(PartSwap.lifted(h, Double.NaN, h.fromY)).isEqualTo(h.start)
        // It settles where it is now: in the other part once swapped, back in its own if not.
        assertThat(PartSwap.settled(h, swapped = true)).isEqualTo(split.swapped().otherRect(room))
        assertThat(PartSwap.settled(h, swapped = false)).isEqualTo(h.start)
        val top = held(SideBySide(SplitSide.BOTTOM, 0.5), onItem = true)
        assertThat(PartSwap.lifted(top, top.fromX + 0.3, top.fromY - 0.1).let { it.x to it.y })
            .isEqualTo(top.start.x to top.start.y - 0.1)
    }

    @Test
    fun `a window with no length or a finger off the numbers changes nothing`() {
        val flat = NormRect(0.1, 0.2, 0.0, 0.6)
        val split = SideBySide(SplitSide.RIGHT, 0.5)
        val h = PartSwap.Hold(PipTouch.Target(item, PipPlacement.DEFAULT.copy(sideBySide = split), flat, flat), true, item, 0.1, 0.5)
        assertThat(PartSwap.swappedAt(h, 0.9, 0.5, were = false)).isFalse()
        assertThat(PartSwap.swappedAt(h, 0.9, 0.5, were = true)).isTrue()
        val ok = held(split, onItem = true)
        assertThat(PartSwap.swappedAt(ok, Double.POSITIVE_INFINITY, ok.fromY, were = false)).isFalse()
    }
}
