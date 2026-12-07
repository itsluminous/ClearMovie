package com.itsluminous.clearmovie.ui.editor.timeline

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.abs

/** "+" placement, handles and hit-testing on MAIN (ARCHITECTURE sections 11.5 and 11.6). */
class TimelineGeometryTest {
    // Intro 2 s, three items of 3 s, ending 2 s: 13 s.
    private val spans =
        listOf(
            SlotSpan("intro", 0, 2000, content = false),
            SlotSpan("a", 2000, 5000, content = true),
            SlotSpan("b", 5000, 8000, content = true),
            SlotSpan("c", 8000, 11_000, content = true),
            SlotSpan("end", 11_000, 13_000, content = false, ending = true),
        )

    private fun geometry(
        msPerDp: Double,
        selected: Int? = null,
        playheadMs: Double = 0.0,
        trimmable: Boolean = selected != null,
        scroll: Double = 0.0,
    ) = TimelineGeometry(
        spans = spans,
        zoom = ZoomState(msPerDp, scroll, fitAll = false),
        widthDp = 2000.0,
        rulerDp = 28.0,
        mainRowDp = 72.0,
        selected = selected,
        playheadMs = playheadMs,
        selectedTrimmable = trimmable,
    )

    @Test
    fun `nothing selected, no plus on the row itself and none between items`() {
        // cm-plus-position: MAIN's own "+" is in the column at its right end (RowEndPlus), not after its last item.
        for (scale in listOf(10.0, 100.0)) {
            assertThat(geometry(scale, playheadMs = 5000.0).plusPoints()).isEmpty()
        }
    }

    @Test
    fun `an empty MAIN, only the intro and ending, has its end plus after the intro`() {
        val g =
            TimelineGeometry(
                listOf(SlotSpan("intro", 0, 2000, content = false), SlotSpan("end", 2000, 4000, content = false, ending = true)),
                ZoomState(10.0, 0.0, false),
                2000.0,
                28.0,
                72.0,
                selected = null,
                playheadMs = 0.0,
                selectedTrimmable = false,
            )
        assertThat(g.plusPoints()).isEmpty()
        // The row's own "+" in the end column adds between the intro and the ending, wherever the cursor is
        // (on the ending it says "before this Ending", the same place).
        for (cursor in listOf(0L, 1000L, 2000L, 3000L, 4000L)) {
            val t = requireNotNull(RowEndPlus.main(g.spans, cursor))
            assertThat(t.anchorIndex + if (t.side == InsertSide.AFTER) 1 else 0).isEqualTo(1)
        }
    }

    @Test
    fun `selecting an item shows a plus on its two sides only, and moving the selection moves them`() {
        for (scale in listOf(10.0, 20.0)) {
            for (sel in listOf(1, 2)) {
                val plus = geometry(scale, selected = sel, playheadMs = -1e6).plusPoints()
                // Only those two: the row's own "+" in the end column hides on the selected item's row.
                assertThat(plus.map { it.anchorIndex to it.side }).containsExactly(sel to InsertSide.BEFORE, sel to InsertSide.AFTER)
            }
            val last = geometry(scale, selected = 3, playheadMs = -1e6).plusPoints()
            assertThat(last.map { it.anchorIndex to it.side }).containsExactly(3 to InsertSide.BEFORE, 3 to InsertSide.AFTER)
        }
    }

    @Test
    fun `plus and trim handle areas never meet, at the narrowest and widest zoom and at both ends of the view`() {
        // The narrowest (close-up, about 4 ms per dp) and widest (fit all of 13 s in 300 dp) scales,
        // with the first and the last item selected, at the start and the end of the view.
        val widest = 13_000 / 300.0
        for (scale in listOf(TimelineZoom.closeUpMsPerDp, 10.0, widest)) {
            for (sel in listOf(1, 3)) {
                for (scroll in listOf(0.0, 9000.0)) {
                    val g =
                        TimelineGeometry(
                            spans,
                            ZoomState(scale, scroll, false),
                            300.0,
                            28.0,
                            72.0,
                            selected = sel,
                            playheadMs = -1e6,
                            selectedTrimmable = true,
                        )
                    val (start, end) = g.handleHitAreas()!!
                    for (p in g.plusPoints()) {
                        val lo = p.xDp - TimelineGeometry.PLUS_HIT_DP / 2
                        val hi = p.xDp + TimelineGeometry.PLUS_HIT_DP / 2
                        assertThat(hi <= start.start || lo >= start.endInclusive).isTrue()
                        assertThat(hi <= end.start || lo >= end.endInclusive).isTrue()
                        // And a touch on either handle is the handle, never a "+".
                        assertThat(g.hitTest((start.start + start.endInclusive) / 2, g.mainCentre)).isEqualTo(HitTarget.TrimStart(sel))
                        assertThat(g.hitTest((end.start + end.endInclusive) / 2, g.mainCentre)).isEqualTo(HitTarget.TrimEnd(sel))
                    }
                }
            }
        }
    }

    @Test
    fun `on the selected item the plus moves off the trim handles, at least 12 dp clear`() {
        val g = geometry(10.0, selected = 2, playheadMs = -1e6)
        val (start, end) = g.handleHitAreas()!!
        val plus = g.plusPoints()
        val before = plus.single { it.boundary == 2 }
        val after = plus.single { it.boundary == 3 }
        assertThat(before.displaced).isTrue()
        assertThat(after.displaced).isTrue()
        val half = TimelineGeometry.PLUS_HIT_DP / 2
        // The plus hit areas end at least 12 dp before the handles' hit areas start.
        assertThat(start.start - (before.xDp + half)).isAtLeast(TimelineGeometry.HANDLE_GAP_DP - 1e-9)
        assertThat((after.xDp - half) - end.endInclusive).isAtLeast(TimelineGeometry.HANDLE_GAP_DP - 1e-9)
        // And they still insert right next to the selected item.
        assertThat(before.anchorIndex to before.side).isEqualTo(2 to InsertSide.BEFORE)
        assertThat(after.anchorIndex to after.side).isEqualTo(2 to InsertSide.AFTER)
    }

    @Test
    fun `no two plus hit areas ever overlap, at any zoom, and the selected item's win`() {
        for (scale in listOf(4.0, 10.0, 20.0, 40.0, 47.0, 60.0, 100.0, 300.0)) {
            for (sel in listOf(null, 1, 2, 3)) {
                val plus = geometry(scale, selected = sel, playheadMs = 5000.0).plusPoints()
                for (i in plus.indices) {
                    for (j in i + 1 until plus.size) {
                        assertThat(abs(plus[i].xDp - plus[j].xDp)).isAtLeast(TimelineGeometry.PLUS_HIT_DP)
                    }
                }
                if (sel != null) assertThat(plus.count { it.anchorIndex == sel && it.displaced }).isAtLeast(1)
            }
        }
    }

    @Test
    fun `a plus never sits on a trim handle hit area`() {
        for (scale in listOf(4.0, 10.0, 25.0, 50.0, 100.0)) {
            val g = geometry(scale, selected = 2, playheadMs = 5000.0)
            val (start, end) = g.handleHitAreas()!!
            for (p in g.plusPoints()) {
                val lo = p.xDp - TimelineGeometry.PLUS_HIT_DP / 2
                val hi = p.xDp + TimelineGeometry.PLUS_HIT_DP / 2
                assertThat(hi <= start.start || lo >= start.endInclusive).isTrue()
                assertThat(hi <= end.start || lo >= end.endInclusive).isTrue()
            }
        }
    }

    @Test
    fun `with a narrow neighbour, no plus lands on the selected item's handles`() {
        // Item 2 selected; item 3 is narrow (20 dp) and the playhead sits on the boundary after it,
        // 20 dp from item 2's end handle: that "+" would cover the handle, so it is not drawn.
        val narrow =
            listOf(
                SlotSpan("intro", 0, 2000, content = false),
                SlotSpan("a", 2000, 5000, content = true),
                SlotSpan("b", 5000, 8000, content = true),
                SlotSpan("c", 8000, 8200, content = true),
                SlotSpan("d", 8200, 11_000, content = true),
            )
        val g =
            TimelineGeometry(
                narrow,
                ZoomState(10.0, 0.0, false),
                2000.0,
                28.0,
                72.0,
                selected = 2,
                playheadMs = 8200.0,
                selectedTrimmable = true,
            )
        val handles = g.handleHitAreas()!!.toList()
        val half = TimelineGeometry.PLUS_HIT_DP / 2 + TimelineGeometry.HANDLE_GAP_DP
        for (p in g.plusPoints()) {
            for (h in handles) assertThat(p.xDp + half <= h.start + 1e-9 || p.xDp - half >= h.endInclusive - 1e-9).isTrue()
        }
        // The boundary after the narrow item (x 820) is 20 dp past the end handle: no "+" there.
        assertThat(g.plusPoints().map { it.boundary }).doesNotContain(4)
        assertThat(g.hitTest(795.0, g.mainCentre)).isEqualTo(HitTarget.TrimEnd(2))
    }

    @Test
    fun `the intro and ending have no handles, so their plus points stay on the boundary`() {
        val g = geometry(10.0, selected = 0, trimmable = false, playheadMs = -1e6)
        assertThat(g.handleHitAreas()).isNull()
        val after = g.plusPoints().single { it.boundary == 1 }
        assertThat(after.displaced).isFalse()
        assertThat(after.xDp).isEqualTo(200.0)
    }

    @Test
    fun `hit testing ranks plus, then handles, then items, then empty`() {
        val g = geometry(10.0, selected = 2, playheadMs = -1e6)
        val y = g.mainCentre
        assertThat(g.hitTest(10.0, 5.0)).isEqualTo(HitTarget.Ruler)
        // On the start handle of item 2 (x 500..512), and its outer part over item 1, which a tap selects.
        assertThat(g.hitTest(505.0, y)).isEqualTo(HitTarget.TrimStart(2))
        assertThat(g.hitTest(492.0, y)).isEqualTo(HitTarget.TrimStart(2, under = 1))
        assertThat(g.hitTest(795.0, y)).isEqualTo(HitTarget.TrimEnd(2))
        // The moved plus before item 2.
        val before = g.plusPoints().single { it.boundary == 2 }
        assertThat(g.hitTest(before.xDp, y)).isEqualTo(HitTarget.Plus(before))
        // The middle of an item.
        assertThat(g.hitTest(650.0, y)).isEqualTo(HitTarget.Clip(2))
        assertThat(g.hitTest(350.0, y)).isEqualTo(HitTarget.Clip(1))
        // Past the end of the video.
        assertThat(g.hitTest(1900.0, y)).isEqualTo(HitTarget.Empty)
    }

    @Test
    fun `a dragged item lands among the others by the x of its centre`() {
        val zoom = ZoomState(10.0, 0.0, fitAll = false)
        // Item 1 (centre 350) dragged right past the middle of item 2 (650): content index 1.
        assertThat(TimelineGeometry.dropIndex(spans, 1, 700.0, zoom)).isEqualTo(1)
        // Past item 3's middle (950): last.
        assertThat(TimelineGeometry.dropIndex(spans, 1, 1000.0, zoom)).isEqualTo(2)
        // Item 3 dragged to the far left: first.
        assertThat(TimelineGeometry.dropIndex(spans, 3, 0.0, zoom)).isEqualTo(0)
    }

    @Test
    fun `visible items follow the scroll`() {
        val g = geometry(10.0, scroll = 6000.0)
        assertThat(g.visible()).isEqualTo(2..4)
    }

    // cm-timeline-start-gap: only the playhead's dot is kept between the row icons and 0:00.
    private val noIntro =
        listOf(
            SlotSpan("a", 0, 3000, content = true),
            SlotSpan("b", 3000, 6000, content = true),
        )

    private fun firstSelected(scroll: Double) =
        TimelineGeometry(noIntro, ZoomState(10.0, scroll, fitAll = false), 600.0, 28.0, 72.0, 0, 0.0, selectedTrimmable = true)

    @Test
    fun `the start room is only the playhead dot, so 0 00 sits 6 dp from the row icons`() {
        assertThat(TimelineGeometry.START_ROOM_DP).isEqualTo(6.0)
        // The rows' own "+" still floats in the room after the end.
        assertThat(TimelineGeometry.END_ROOM_DP).isEqualTo(28.0)
    }

    @Test
    fun `a first item at 0 00 keeps a 48 dp start handle, all of it right of the row icons`() {
        val g = firstSelected(scroll = 0.0)
        val (start, _) = requireNotNull(g.handleHitAreas())
        assertThat(start.endInclusive - start.start).isWithin(1e-9).of(TimelineGeometry.HANDLE_HIT_DP)
        assertThat(start.start).isAtLeast(-TimelineGeometry.START_ROOM_DP - 1e-9)
        // It still covers the whole drawn handle.
        assertThat(start.start).isAtMost(0.0)
        assertThat(start.endInclusive).isAtLeast(TimelineGeometry.HANDLE_DP)
        // A touch on the room before 0:00 takes the handle.
        assertThat(g.hitTest(-5.0, 28.0 + 36.0)).isEqualTo(HitTarget.TrimStart(0))
        assertThat(g.hitTest(40.0, 28.0 + 36.0)).isEqualTo(HitTarget.TrimStart(0))
    }

    @Test
    fun `a start handle away from the edge keeps its usual area, and one off screen is never moved onto it`() {
        assertThat(TimelineGeometry.handleAreas(100.0, 400.0).first).isEqualTo(88.0..136.0)
        // Moved in by at most the 12 dp outside the item: a handle scrolled off the left stays off it.
        assertThat(TimelineGeometry.handleAreas(-100.0, 400.0).first).isEqualTo(-100.0..-52.0)
        assertThat(TimelineGeometry.handleAreas(-6.0, 400.0).first).isEqualTo(-6.0..42.0)
    }

    @Test
    fun `the first item's plus before it shows once the view moves past the start, clear of its handle`() {
        // At scroll 0 its "+" would be cut by the row icons, so it is not drawn (TimelineView then moves the view).
        assertThat(firstSelected(scroll = 0.0).plusPoints().map { it.side }).containsExactly(InsertSide.AFTER)
        // TimelineView's nudge: the item's edge goes this far in from the span's start.
        val room = TimelineGeometry.DISPLACE_DP + TimelineGeometry.PLUS_HIT_DP / 2 - TimelineGeometry.START_ROOM_DP
        val nudged = firstSelected(scroll = -room * 10.0)
        val before = nudged.plusPoints().first { it.side == InsertSide.BEFORE }
        assertThat(before.xDp - TimelineGeometry.PLUS_HIT_DP / 2).isAtLeast(-TimelineGeometry.START_ROOM_DP - 1e-9)
        val (start, _) = requireNotNull(nudged.handleHitAreas())
        assertThat(start.start - (before.xDp + TimelineGeometry.PLUS_HIT_DP / 2)).isAtLeast(TimelineGeometry.HANDLE_GAP_DP - 1e-9)
    }

    @Test
    fun `a short selected intro gets its plus after it once the view moves past the start`() {
        // A 2 s intro at 216 ms a dp (a long video at fit all on a small phone): 9.3 dp wide.
        val intro = listOf(SlotSpan("intro", 0, 2000, content = false), SlotSpan("a", 2000, 60_000, content = true))

        fun g(scroll: Double) = TimelineGeometry(intro, ZoomState(216.0, scroll, fitAll = false), 278.0, 28.0, 72.0, 0, 0.0, false)
        // Its end within half a "+" of the start: the "+" after it would be cut by the row icons, so it is left out...
        assertThat(g(0.0).plusPoints()).isEmpty()
        // ...until TimelineView moves the view so its end is that far in (the "+" then reaches just to the icons).
        val introEnd = TimelineGeometry.PLUS_HIT_DP / 2 - TimelineGeometry.START_ROOM_DP
        val nudged = g(-(introEnd - 2000 / 216.0) * 216.0).plusPoints()
        assertThat(nudged.map { it.side }).containsExactly(InsertSide.AFTER)
        assertThat(nudged.single().xDp - TimelineGeometry.PLUS_HIT_DP / 2).isWithin(1e-6).of(-TimelineGeometry.START_ROOM_DP)
    }

    @Test
    fun `a transition marker near 0 00 moves right so its 48 dp room is clear of the row icons`() {
        val clear = TimelineGeometry.MARKER_ROOM_DP / 2 - TimelineGeometry.START_ROOM_DP
        assertThat(TimelineGeometry.markerX(4.0)).isEqualTo(clear)
        assertThat(TimelineGeometry.markerX(-6.0)).isEqualTo(clear)
        // Away from the start, where its overlap is; scrolled off, it goes off with it (moved at most 24 dp).
        assertThat(TimelineGeometry.markerX(30.0)).isEqualTo(30.0)
        assertThat(TimelineGeometry.markerX(-30.0)).isEqualTo(-6.0)
        // A 3 s first photo with a 0.5 s crossfade into the next, at 100 ms a dp: the overlap's middle is at 27.5 dp, kept.
        val spans = listOf(SlotSpan("a", 0, 3000, content = true), SlotSpan("b", 2500, 6000, content = true))
        val g = TimelineGeometry(spans, ZoomState(100.0, 0.0, fitAll = false), 600.0, 28.0, 72.0, null, 0.0, false)
        assertThat(g.markers().single().xDp).isWithin(1e-9).of(27.5)
        // The same at 600 ms a dp: the middle at 4.6 dp, drawn at 18 dp. Drawn only: a tap there is a tap on what is
        // under it, here past both items (cm-animation-icon-tap), and one on the item is the item.
        val far = TimelineGeometry(spans, ZoomState(600.0, 0.0, fitAll = false), 600.0, 28.0, 72.0, null, 0.0, false)
        val m = far.markers().single()
        assertThat(m.xDp).isEqualTo(clear)
        assertThat(far.hitTest(m.xDp, far.markerCentre)).isEqualTo(HitTarget.Empty)
        assertThat(far.hitTest(2.0, far.markerCentre)).isEqualTo(HitTarget.Clip(0))
    }

    @Test
    fun `of two markers in the start zone, the one with its whole touch area clear of the icons stays`() {
        // Two junctions 14 dp apart near the start.
        val close =
            listOf(
                SlotSpan("a", 0, 1000, content = true),
                SlotSpan("b", 800, 1700, content = true),
                SlotSpan("c", 1500, 6000, content = true),
            )
        // At 50 ms a dp, scrolled to 1.4 s: middles at (900 - 1400) / 50 = -10 dp and (1600 - 1400) / 50 = 4 dp.
        val h = TimelineGeometry(close, ZoomState(50.0, 1400.0, fitAll = false), 600.0, 28.0, 72.0, null, 0.0, false)
        // Both map near 18 (14 and 18 dp): too close; the later one, whose 48 dp is all clear of the icons, stays.
        assertThat(TimelineGeometry.markerX(-10.0)).isWithin(1e-9).of(14.0)
        assertThat(h.markers().map { it.boundary }).containsExactly(2)
        assertThat(h.markers().single().xDp).isWithin(1e-9).of(18.0)
    }

    // ---------------------------------------------------------------- handles outside a narrow item (cm-handles-outside)

    /** 60 items of 3 s at 0.6 s a dp (a 3-minute video at fit all on a phone): each item 5 dp wide. */
    private val tiny = (0 until 60).map { SlotSpan("t$it", it * 3000L, (it + 1) * 3000L, content = true) }

    private fun tinyGeometry(
        sel: Int,
        scroll: Double = 0.0,
    ) = TimelineGeometry(tiny, ZoomState(600.0, scroll, fitAll = true), 330.0, 28.0, 72.0, sel, -1e6, selectedTrimmable = true)

    @Test
    fun `handles are half as wide as before, and stay inside an item wide enough to show between them`() {
        assertThat(TimelineGeometry.HANDLE_DP).isEqualTo(12.0)
        assertThat(TimelineGeometry.HANDLE_HIT_DP).isAtLeast(48.0)
        // 48 dp and wider: inside its edges.
        assertThat(TimelineGeometry.handleXs(100.0, 148.0)).isEqualTo(100.0 to 136.0)
        // Narrower: just outside them, touching its edges.
        assertThat(TimelineGeometry.handleXs(100.0, 147.0)).isEqualTo(88.0 to 147.0)
        assertThat(TimelineGeometry.handleXs(100.0, 105.0)).isEqualTo(88.0 to 105.0)
        // Under 1 dp (fit all on a 20-minute video): laid out 5 dp wide, so 3 dp of it shows between its 1 dp gaps.
        assertThat(TimelineGeometry.handleXs(100.0, 100.8)).isEqualTo(88.0 to 105.0)
        assertThat(TimelineGeometry.shownRight(100.0, 100.8)).isEqualTo(105.0)
        assertThat(TimelineGeometry.shownRight(100.0, 160.0)).isEqualTo(160.0)
        assertThat(TimelineGeometry.onSelection(104.0, 100.0, 100.8)).isTrue()
        assertThat(TimelineGeometry.onSelection(116.0, 100.0, 100.8)).isTrue()
        assertThat(TimelineGeometry.onSelection(118.0, 100.0, 100.8)).isFalse()
        // While its start is dragged, its shown right stays where it was when the drag began.
        assertThat(TimelineGeometry.handleXs(103.0, 103.8, outside = true, minRight = 105.0)).isEqualTo(91.0 to 105.0)
    }

    @Test
    fun `a tiny item at fit all has its handles outside it, each with a 48 dp touch area, the nearer edge winning`() {
        val g = tinyGeometry(sel = 30)
        val l = g.left(30)
        val r = g.right(30)
        assertThat(r - l).isWithin(1e-9).of(5.0)
        val (start, end) = requireNotNull(g.handleHitAreas())
        assertThat(start.endInclusive - start.start).isWithin(1e-9).of(TimelineGeometry.HANDLE_HIT_DP)
        assertThat(end.endInclusive - end.start).isWithin(1e-9).of(TimelineGeometry.HANDLE_HIT_DP)
        // Each covers its drawn handle, outside the item, and reaches outward past it.
        assertThat(start.start).isAtMost(l - TimelineGeometry.HANDLE_DP - 6.0)
        assertThat(end.endInclusive).isAtLeast(r + TimelineGeometry.HANDLE_DP + 6.0)
        // On the drawn handles (over the neighbours): only the handles, never the neighbour under them; on the item
        // itself, the nearer edge.
        assertThat(g.hitTest(l - 6.0, g.mainCentre)).isEqualTo(HitTarget.TrimStart(30))
        assertThat(g.hitTest(r + 6.0, g.mainCentre)).isEqualTo(HitTarget.TrimEnd(30))
        assertThat(g.hitTest(l + 1.0, g.mainCentre)).isEqualTo(HitTarget.TrimStart(30))
        assertThat(g.hitTest(r - 1.0, g.mainCentre)).isEqualTo(HitTarget.TrimEnd(30))
        // Past the drawn handle, still in its touch area: the handle, with the neighbour under it for a tap or a hold.
        assertThat(g.hitTest(l - 20.0, g.mainCentre)).isEqualTo(HitTarget.TrimStart(30, under = 26))
        assertThat(g.hitTest(r + 18.0, g.mainCentre)).isEqualTo(HitTarget.TrimEnd(30, under = 34))
        // Past the touch areas, before the "+" points: the neighbour itself.
        assertThat(g.hitTest(l - 30.0, g.mainCentre)).isEqualTo(HitTarget.Clip(24))
        assertThat(g.hitTest(r + 30.0, g.mainCentre)).isEqualTo(HitTarget.Clip(37))
    }

    @Test
    fun `a tiny item's plus points move further out, clear of its outside handles`() {
        val g = tinyGeometry(sel = 30)
        val (start, end) = requireNotNull(g.handleHitAreas())
        val plus = g.plusPoints()
        assertThat(plus.map { it.side }).containsExactly(InsertSide.BEFORE, InsertSide.AFTER).inOrder()
        val half = TimelineGeometry.PLUS_HIT_DP / 2
        assertThat(start.start - (plus[0].xDp + half)).isAtLeast(TimelineGeometry.HANDLE_GAP_DP - 1e-9)
        assertThat((plus[1].xDp - half) - end.endInclusive).isAtLeast(TimelineGeometry.HANDLE_GAP_DP - 1e-9)
        assertThat(TimelineGeometry.displace(5.0)).isWithin(1e-9).of(TimelineGeometry.DISPLACE_DP + TimelineGeometry.HANDLE_DP)
        assertThat(TimelineGeometry.displace(100.0)).isWithin(1e-9).of(TimelineGeometry.DISPLACE_DP)
        // And a touch on either is the "+", over whatever item is under it.
        assertThat(g.hitTest(plus[0].xDp, g.mainCentre)).isEqualTo(HitTarget.Plus(plus[0]))
    }

    @Test
    fun `the first item at 0 00 keeps its outside start handle off the item, and a full touch area right of the row icons`() {
        val g = tinyGeometry(sel = 0)
        val (sx, ex) = TimelineGeometry.handleXs(g.left(0), g.right(0))
        // Never over the item, even where the row icons hide part of it, until the view moves for its "+".
        assertThat(sx + TimelineGeometry.HANDLE_DP).isWithin(1e-9).of(g.left(0))
        assertThat(ex).isWithin(1e-9).of(g.right(0))
        val (start, _) = requireNotNull(g.handleHitAreas())
        assertThat(start.start).isWithin(1e-9).of(-TimelineGeometry.START_ROOM_DP)
        assertThat(start.endInclusive - start.start).isWithin(1e-9).of(TimelineGeometry.HANDLE_HIT_DP)
        // With the view moved for its "+" before it (TimelineView's nudge), the handle and its area are whole again.
        val room = TimelineGeometry.displace(5.0) + TimelineGeometry.PLUS_HIT_DP / 2 - TimelineGeometry.START_ROOM_DP
        val nudged = tinyGeometry(sel = 0, scroll = -room * 600.0)
        val (nudgedStart, _) = requireNotNull(nudged.handleHitAreas())
        assertThat(nudgedStart.start).isWithin(1e-9).of(nudged.left(0) - TimelineGeometry.HANDLE_DP - TimelineGeometry.HANDLE_REACH_DP)
        assertThat(nudged.plusPoints().map { it.side }).contains(InsertSide.BEFORE)
    }

    @Test
    fun `a trim keeps the handles on the side they began, unless inside ones would meet`() {
        // Began outside: still outside when dragged wide.
        assertThat(TimelineGeometry.outsideWhileTrimming(200.0, outsideAtStart = true)).isTrue()
        // Began inside: inside across the 48 dp line, outside only once two handles would meet.
        assertThat(TimelineGeometry.outsideWhileTrimming(30.0, outsideAtStart = false)).isFalse()
        assertThat(TimelineGeometry.outsideWhileTrimming(TimelineGeometry.INSIDE_MIN_DP - 0.5, outsideAtStart = false)).isTrue()
    }

    @Test
    fun `the last item's outside end handle fits in the room after the video's end`() {
        val g = tinyGeometry(sel = 59, scroll = 180_000.0 - 330 * 600.0)
        val (_, ex) = TimelineGeometry.handleXs(g.left(59), g.right(59))
        assertThat(g.right(59)).isWithin(1e-6).of(330.0)
        assertThat(ex + TimelineGeometry.HANDLE_DP).isAtMost(330.0 + TimelineGeometry.END_ROOM_DP)
    }

    @Test
    fun `a narrow selected intro is laid out wider, its plus after that, and a tap there is the intro`() {
        // A 2 s intro at 2 s a dp: 1 dp wide, laid out 5 dp wide with its outline round it.
        val spans = listOf(SlotSpan("intro", 0, 2000, content = false), SlotSpan("a", 2000, 600_000, content = true))
        val g =
            TimelineGeometry(spans, ZoomState(2000.0, -100_000.0, fitAll = false), 330.0, 28.0, 72.0, 0, -1e6, selectedTrimmable = false)
        val l = g.left(0)
        assertThat(g.width(0)).isWithin(1e-9).of(1.0)
        val after = g.plusPoints().single { it.side == InsertSide.AFTER }
        assertThat(after.xDp).isWithin(1e-9).of(l + TimelineGeometry.MIN_SHOWN_DP)
        // On the widened part, past its true end and away from the "+" on its edge: still the intro, not the photo after it.
        assertThat(g.hitTest(l + 3.0, g.mainTop + 5.0)).isEqualTo(HitTarget.Clip(0))
    }
}
