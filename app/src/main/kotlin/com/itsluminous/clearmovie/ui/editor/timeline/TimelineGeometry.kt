package com.itsluminous.clearmovie.ui.editor.timeline

import kotlin.math.abs

/** One MAIN item as the timeline lays it out. [content] is false for the intro and the ending; [ending] is true for the ending. */
data class SlotSpan(
    val key: String,
    val startMs: Long,
    val endMs: Long,
    val content: Boolean,
    val ending: Boolean = false,
) {
    /** The intro: not content and not the ending. */
    val intro: Boolean get() = !content && !ending
}

/** Which side of an item a "+" inserts on (mirrors the model's `Side`). */
enum class InsertSide { BEFORE, AFTER }

/**
 * A "+" insert point. [anchorIndex] and [side] say where the new item goes;
 * [xDp] is its centre on the time span. [boundary] is the boundary index
 * (0 before the first item, n after the last).
 */
data class PlusPoint(
    val boundary: Int,
    val anchorIndex: Int,
    val side: InsertSide,
    val xDp: Double,
    /** True when the point was moved off the selected item's trim handle. */
    val displaced: Boolean,
    /**
     * True when it sits on the row's top edge, above a transition marker
     * (ARCHITECTURE section 11.6), rather than on the row's centre line.
     */
    val top: Boolean = false,
)

/**
 * A transition marker (ARCHITECTURE section 11.10): a bow tie on the row's
 * centre line, in the middle of the overlap between item [leadIndex] and the
 * next one. Drawn only (cm-animation-icon-tap): a tap on it is a tap on the
 * item under it, and the bar's Transition opens the transition.
 */
data class MarkerPoint(
    val boundary: Int,
    val leadIndex: Int,
    val xDp: Double,
)

/** What a touch landed on, in priority order (ARCHITECTURE section 11.5). */
sealed interface HitTarget {
    data class Plus(
        val point: PlusPoint,
    ) : HitTarget

    /**
     * A trim handle of the selected item [index]. [under] is the neighbouring
     * item the touch also landed on (a handle's touch area reaches past the
     * item's edge): a tap there selects that item, a drag trims (cm-handles-outside).
     */
    data class TrimStart(
        val index: Int,
        val under: Int? = null,
    ) : HitTarget

    /** As [TrimStart], for the end handle. */
    data class TrimEnd(
        val index: Int,
        val under: Int? = null,
    ) : HitTarget

    /** The ruler, or the playhead's handle on it: scrubs. */
    data object Ruler : HitTarget

    data class Clip(
        val index: Int,
    ) : HitTarget

    /** Anywhere else on the rows: scrolls. */
    data object Empty : HitTarget
}

/**
 * The MAIN row's geometry at one zoom (ARCHITECTURE sections 11.5 and 11.6),
 * in dp on the time span: x 0 is the left edge of the visible span, y 0 the
 * top of the ruler. It decides where the clips, the trim handles and the "+"
 * points go, and what a touch hits. Pure, so the rules are tested on the JVM:
 *
 * - One "+" on each side of the selected item only (see [plusPoints]); the
 *   row's own "+" floats at its right edge ([RowEndPlus], [endPlusX]).
 *   Never before the intro or after the ending.
 * - On the selected item the trim handles take its inner edges, or sit just
 *   outside them on an item too narrow to show between them ([handleXs]), so
 *   its "+" points move outside it, [HANDLE_GAP_DP] clear of the handles' hit area.
 * - No two "+" hit areas overlap, and none overlaps a trim handle's.
 * - A junction with a transition has a marker in the middle of the overlap,
 *   on the row's centre line ([markerCentre]). It is drawn only: a touch on it is a touch
 *   on what is under it, and the bar's Transition opens it. It keeps
 *   [MARKER_ROOM_DP] around it clear, as when it took taps, so the row looks
 *   the same: its "+" moves up to the row's top edge (ARCHITECTURE section
 *   11.6), its touch area above the mark, and a "+" that would come within
 *   that room moves up the same way. A marker gives way to the selected
 *   item's trim handles, to an earlier marker closer than its room and, with
 *   nothing selected, to the row's own "+" floating at the right edge
 *   ([endPlusX]) when the two would meet.
 */
class TimelineGeometry(
    val spans: List<SlotSpan>,
    val zoom: ZoomState,
    val widthDp: Double,
    val rulerDp: Double,
    val mainRowDp: Double,
    val selected: Int?,
    val playheadMs: Double,
    /** Whether the selected item has trim handles (a video, photo or card; not the intro or ending). */
    val selectedTrimmable: Boolean,
) {
    val mainTop: Double get() = rulerDp
    val mainBottom: Double get() = rulerDp + mainRowDp
    val mainCentre: Double get() = rulerDp + mainRowDp / 2

    fun left(i: Int): Double = zoom.xOf(spans[i].startMs.toDouble())

    fun right(i: Int): Double = zoom.xOf(spans[i].endMs.toDouble())

    fun width(i: Int): Double = right(i) - left(i)

    /** Indices of items at least partly on screen. */
    fun visible(): IntRange {
        val first = spans.indexOfFirst { zoom.xOf(it.endMs.toDouble()) >= -OFFSCREEN_DP }
        if (first < 0) return IntRange.EMPTY
        val last = spans.indexOfLast { zoom.xOf(it.startMs.toDouble()) <= widthDp + OFFSCREEN_DP }
        return if (last < first) IntRange.EMPTY else first..last
    }

    private fun insertAllowed(b: Int): Boolean = spans.isNotEmpty() && insertAllowed(spans, b)

    /** Whether items b - 1 and b overlap (a transition joins them). */
    private fun overlaps(b: Int): Boolean = b in 1 until spans.size && spans[b - 1].endMs > spans[b].startMs

    /** The transition markers to draw (worked out once: the geometry never changes). */
    fun markers(): List<MarkerPoint> = markerCache

    private val markerCache: List<MarkerPoint> by lazy { computeMarkers() }

    private fun computeMarkers(): List<MarkerPoint> {
        val handles = handleHitAreas()?.toList().orEmpty()
        val kept = mutableListOf<MarkerPoint>()
        for (b in 1 until spans.size) {
            if (!overlaps(b)) continue
            val x = markerX((left(b) + right(b - 1)) / 2)
            val clear =
                handles.all { h ->
                    x + MARKER_ROOM_DP / 2 + HANDLE_GAP_DP <= h.start ||
                        x - MARKER_ROOM_DP / 2 - HANDLE_GAP_DP >= h.endInclusive
                }
            if (!clear) continue
            // Nothing selected, MAIN's own "+" floats at the right edge on the row's middle: a marker whose room
            // would reach it is left out (the bar's Transition opens it), so the two never share a spot.
            if (selected == null && x + MARKER_ROOM_DP / 2 > endPlusX(widthDp) - PLUS_HIT_DP / 2 - EPS) continue
            // Too close to the one before: the one with more of its room clear of the row icons stays (only the
            // last kept can be that close: markers only move right, and those kept are a room apart).
            val clash = kept.lastOrNull()?.takeIf { abs(it.xDp - x) < MARKER_ROOM_DP }
            if (clash != null) {
                if (onSpan(x) <= onSpan(clash.xDp) + EPS) continue
                kept.removeAt(kept.lastIndex)
            }
            kept += MarkerPoint(b, b - 1, x)
        }
        return kept
    }

    /** How much of a marker's room at [x] is clear of the row icons (left of -[START_ROOM_DP]). */
    private fun onSpan(x: Double): Double = x + MARKER_ROOM_DP / 2 - maxOf(x - MARKER_ROOM_DP / 2, -START_ROOM_DP)

    /** The centre of [p]'s hit area, in the geometry's y. */
    fun plusCentreY(p: PlusPoint): Double = if (p.top) mainTop else mainCentre

    /**
     * Where a marker is drawn: on the row's centre line, clear of the items' length chips at their bottom edge, and
     * never under a lifted "+" touch area (which reaches [PLUS_HIT_DP] / 2 down), so a tap on the mark is never a "+".
     */
    val markerCentre: Double get() = maxOf(mainCentre, mainTop + PLUS_HIT_DP / 2 + MARKER_DP / 2)

    /**
     * The "+" points to draw (the owner's rule, replacing cm-timeline's):
     * - on the selected item only, one on each side, placed beyond its trim
     *   handles so neither touch area overlaps a handle's;
     * - none between unselected items, and none at the end of the row: the
     *   row's own "+" floats at its right edge (cm-plus-position,
     *   [RowEndPlus]), and is hidden while an item on this row is selected.
     * A "+" whose hit area would touch a transition marker's room moves up to
     * the row's top edge at the same x (section 11.6). A side "+" past the end of
     * the view is left out: selecting moves the view so it shows (TimelineView),
     * and the item's menu has Add before and Add after.
     */
    fun plusPoints(): List<PlusPoint> {
        val markers = markers()
        if (spans.isEmpty()) return emptyList()
        val sel = selected?.takeIf { it in spans.indices }
        val out = mutableListOf<PlusPoint>()
        val half = PLUS_HIT_DP / 2

        fun onScreen(x: Double) = x - half >= -START_ROOM_DP - EPS && x + half <= widthDp + END_ROOM_DP + EPS
        if (sel != null) {
            val outward = if (selectedTrimmable) displace(width(sel)) else 0.0
            val before = left(sel) - outward
            val after = shownRight(left(sel), right(sel)) + outward
            if (insertAllowed(sel) && onScreen(before)) out += PlusPoint(sel, sel, InsertSide.BEFORE, before, displaced = selectedTrimmable)
            if (insertAllowed(sel + 1) &&
                onScreen(after)
            ) {
                out += PlusPoint(sel + 1, sel, InsertSide.AFTER, after, displaced = selectedTrimmable)
            }
        }
        // Never on a transition marker: a "+" that would touch one goes up to the row's top edge.
        return out
            .map { p -> if (markers.any { abs(it.xDp - p.xDp) < (PLUS_HIT_DP + MARKER_ROOM_DP) / 2 }) p.copy(top = true) else p }
            .sortedBy { it.boundary }
    }

    /** The trim handles' hit areas (x ranges) on the selected item, or null. */
    fun handleHitAreas(): Pair<ClosedFloatingPointRange<Double>, ClosedFloatingPointRange<Double>>? {
        val sel = selected?.takeIf { it in spans.indices && selectedTrimmable } ?: return null
        return handleAreas(left(sel), right(sel))
    }

    /** What a touch at ([x], [y]) hits. */
    fun hitTest(
        x: Double,
        y: Double,
    ): HitTarget {
        // The "+" points come first, over whatever is under them (a lifted "+" reaches above the row). The transition
        // markers are drawn only (cm-animation-icon-tap): a touch on one is a touch on what is under it.
        // A "+" left on an item's edge (beside a selected intro or ending, which have no handles). Over a narrow
        // item (under two "+" wide) it takes only taps on its circle, so that item can still be selected;
        // everywhere else it has its full 48 dp.
        val under = spans.indices.firstOrNull { x >= left(it) && x < right(it) }
        val plus =
            plusPoints()
                .filter {
                    val narrow = under != null && !it.displaced && !it.top && width(under) < 2 * PLUS_HIT_DP
                    val reach = if (narrow) PLUS_CORE_DP else PLUS_HIT_DP / 2
                    abs(it.xDp - x) <= reach && abs(y - plusCentreY(it)) <= PLUS_HIT_DP / 2
                }.minByOrNull { abs(it.xDp - x) }
        if (plus != null) return HitTarget.Plus(plus)
        if (y < mainTop) return HitTarget.Ruler
        val onMain = y in mainTop..mainBottom
        if (onMain) {
            // The part of a narrow selected item laid out past its time's end (MIN_SHOWN_DP) is that item.
            val sel = selected?.takeIf { it in spans.indices }
            val onShownSelected = sel != null && x >= right(sel) && x < shownRight(left(sel), right(sel))
            handleHitAreas()?.let { (start, end) ->
                val inStart = x in start
                val inEnd = x in end
                val sel = selected!!
                // Past the selected item and its drawn handles, on a neighbour: a tap or a hold there is that
                // neighbour's (TimelineView). On the drawn handles, outside the item too, it is only the handle.
                val under =
                    if (onSelection(x, left(sel), right(sel))) {
                        null
                    } else {
                        spans.indices.firstOrNull { it != sel && x >= left(it) && x < right(it) }
                    }
                if (inStart && inEnd) {
                    return if (abs(x - left(sel)) <= abs(x - right(sel))) HitTarget.TrimStart(sel, under) else HitTarget.TrimEnd(sel, under)
                }
                if (inStart) return HitTarget.TrimStart(sel, under)
                if (inEnd) return HitTarget.TrimEnd(sel, under)
            }
            if (onShownSelected) return HitTarget.Clip(sel!!)
            val i = spans.indices.firstOrNull { x >= left(it) && x < right(it) }
            if (i != null) return HitTarget.Clip(i)
        }
        return HitTarget.Empty
    }

    companion object {
        const val PLUS_DP = 24.0
        const val PLUS_HIT_DP = 48.0

        /**
         * A trim handle's drawn width (cm-handles-outside: half the 24 dp it
         * was, so more of the item shows). Its touch area stays
         * [HANDLE_HIT_DP] wide.
         */
        const val HANDLE_DP = 12.0

        /**
         * An item narrower than this has its trim handles drawn just outside
         * its edges, and its selection outline round it, so the whole item
         * stays in sight (cm-handles-outside): inside, the two handles would
         * leave it under 24 dp between them, and at fit all on a long video an
         * item is a few dp wide. Every row and every kind of item, with or
         * without handles.
         */
        const val OUTSIDE_BELOW_DP = 48.0

        /**
         * A transition marker's drawn size: a small status mark on the items (18 dp, its bow tie 14 dp, the
         * size of the item's own type icon), smaller than a "+" (24 dp) so it never reads as a button.
         */
        const val MARKER_DP = 18.0

        /** The room a transition marker keeps clear around it: the 48 dp it had when it took taps, so the row looks the same. */
        const val MARKER_ROOM_DP = 48.0

        /** How far a lifted "+" hit area reaches above the row (half of it: it is centred on the top edge). */
        const val ABOVE_ROW_DP = PLUS_HIT_DP / 2
        const val HANDLE_HIT_DP = 48.0

        /** The clear space between a moved "+" hit area and a trim handle's. */
        const val HANDLE_GAP_DP = 12.0

        /**
         * How far a touch area reaches past the outer side of its drawn handle: past the item's edge for a handle
         * inside it, past the handle for one outside it. The rest of its [HANDLE_HIT_DP] reaches inward.
         */
        const val HANDLE_REACH_DP = 12.0

        /**
         * How far a "+" moves off the edge of a selected item whose handles are inside it: the handle's touch
         * area past its edge, the gap, half a "+" hit. See [displace] for one whose handles are outside.
         */
        const val DISPLACE_DP = HANDLE_REACH_DP + HANDLE_GAP_DP + PLUS_HIT_DP / 2

        /** Whether an item [widthDp] wide shows its handles and outline outside it ([OUTSIDE_BELOW_DP]). */
        fun outside(widthDp: Double): Boolean = widthDp < OUTSIDE_BELOW_DP

        /**
         * The narrowest a selected item drawn with the outline round it is laid out: at fit all on a very long video
         * a photo can be under 1 dp, which its 1 dp side gaps would leave with nothing to show. So 3 dp of it shows.
         */
        const val MIN_SHOWN_DP = 5.0

        /**
         * The right edge a selected item from [leftDp] to [rightDp] is laid out to: its own, or [MIN_SHOWN_DP] from its
         * left when it is narrower, while its outline is drawn round it ([outside]).
         */
        fun shownRight(
            leftDp: Double,
            rightDp: Double,
        ): Double = if (outside(rightDp - leftDp)) maxOf(rightDp, leftDp + MIN_SHOWN_DP) else rightDp

        /** Narrower than this, an item's two handles drawn inside it (and their 1 dp gaps) would meet. */
        const val INSIDE_MIN_DP = 2 * HANDLE_DP + 2

        /**
         * Whether an item [widthDp] wide shows its handles outside it while one is dragged: as it did when the trim
         * began, or once they went outside during it ([outsideAtStart]: TimelineView keeps that until the trim
         * ends), so the handles do not jump to the other side of the edge under the finger at [OUTSIDE_BELOW_DP],
         * unless they began inside and the item got too narrow for them ([INSIDE_MIN_DP]).
         */
        fun outsideWhileTrimming(
            widthDp: Double,
            outsideAtStart: Boolean,
        ): Boolean = outsideAtStart || widthDp < INSIDE_MIN_DP

        /**
         * How far a "+" moves off the edge of a selected item [widthDp] wide that has handles: [DISPLACE_DP], and
         * a handle's width more when its handles are outside it, so the "+" stays as clear of them.
         */
        fun displace(widthDp: Double): Double = DISPLACE_DP + if (outside(widthDp)) HANDLE_DP else 0.0

        private const val OFFSCREEN_DP = 64.0

        /**
         * The room between the row icons and the video's start (TimelineView's
         * START_PAD_DP): the playhead's dot, 6 dp each side of its line, so it
         * sits whole beside the icons. A "+" may reach this far before the
         * span; nothing else is kept clear here (cm-timeline-start-gap).
         */
        const val START_ROOM_DP = 6.0

        /**
         * Where a marker whose overlap's middle is at [midDp] is drawn: there,
         * or moved right (by at most half its room, so one scrolled off is
         * never pulled back) until its 48 dp room is clear of the row icons,
         * as [handleAreas] does for a trim handle's touch area.
         */
        fun markerX(midDp: Double): Double = midDp + (MARKER_ROOM_DP / 2 - START_ROOM_DP - midDp).coerceIn(0.0, MARKER_ROOM_DP / 2)

        /** How far past the end of the time span a "+" may sit: the room under the rows' own "+" (TimelineView's END_PAD_DP). */
        const val END_ROOM_DP = 28.0

        /**
         * Where an item from [leftDp] to [rightDp] has its two trim handles drawn: the left x of each,
         * [HANDLE_DP] wide. Inside its edges, or with [outside] (by default, on an item narrower than
         * [OUTSIDE_BELOW_DP]) just outside them, never over the item, which is laid out to at least [minRight]
         * ([MIN_SHOWN_DP] from its left; while its start is dragged, where its shown right was when the drag
         * began, so that edge stays put): at the very start of the video an outside start handle reaches under
         * the row icons, which hide part of it, until TimelineView moves the view for the item's "+".
         */
        fun handleXs(
            leftDp: Double,
            rightDp: Double,
            outside: Boolean = outside(rightDp - leftDp),
            minRight: Double = leftDp + MIN_SHOWN_DP,
        ): Pair<Double, Double> = if (outside) leftDp - HANDLE_DP to maxOf(rightDp, minRight) else leftDp to rightDp - HANDLE_DP

        /**
         * Whether [x] is on the selected item from [leftDp] to [rightDp] or on one of its drawn handles
         * ([handleXs]): there a touch is only the handle's or the item's, never a neighbour's under it.
         */
        fun onSelection(
            x: Double,
            leftDp: Double,
            rightDp: Double,
        ): Boolean {
            val (s, e) = handleXs(leftDp, rightDp)
            return x >= minOf(s, leftDp) && x < maxOf(e + HANDLE_DP, rightDp)
        }

        /**
         * The two handles' [HANDLE_HIT_DP] touch areas (start, end) of an item from [leftDp] to [rightDp]: each
         * reaches [HANDLE_REACH_DP] past the outer side of its drawn handle ([handleXs]) and the rest of its
         * 48 dp inward, over the handle and the item, as the 24 dp handles' did. A start area that would reach
         * past [START_ROOM_DP] onto the row icons, which take every touch left of the span, is moved in, but
         * never so far that it leaves out part of the drawn handle that shows (the row icons hide what is left
         * of that line), so a first item's handle keeps its full 48 dp at the very start of the video, and one
         * scrolled off is never moved onto the screen. Where the two overlap (a narrow item), the nearer edge wins.
         */
        fun handleAreas(
            leftDp: Double,
            rightDp: Double,
        ): Pair<ClosedFloatingPointRange<Double>, ClosedFloatingPointRange<Double>> {
            val (s, e) = handleXs(leftDp, rightDp)
            val shown = if (s + HANDLE_DP > -START_ROOM_DP) maxOf(s, -START_ROOM_DP) else s
            val startLo = maxOf(s - HANDLE_REACH_DP, minOf(-START_ROOM_DP, shown))
            val endHi = e + HANDLE_DP + HANDLE_REACH_DP
            return startLo..(startLo + HANDLE_HIT_DP) to (endHi - HANDLE_HIT_DP)..endHi
        }

        /**
         * The centre of every row's own "+" (cm-plus-position), on the time
         * span of [widthDp]: it floats over the row, its 48 dp touch area
         * flush with the timeline's right edge, so it is in the same place on
         * every row whatever the scroll and zoom, and items run on under it.
         */
        fun endPlusX(widthDp: Double): Double = widthDp + END_ROOM_DP - PLUS_HIT_DP / 2

        /** Over a narrow item, how close to a "+" on its edge a tap must be: its drawn circle. */
        const val PLUS_CORE_DP = 12.0

        private const val EPS = 1e-6

        /**
         * Whether something may go in at boundary [b] of [spans] (0 before
         * the first item): anywhere but before the intro or after the ending,
         * as the model allows (a lone intro still takes items after it).
         */
        fun insertAllowed(
            spans: List<SlotSpan>,
            b: Int,
        ): Boolean {
            if (b !in 0..spans.size) return false
            val before = spans.getOrNull(b - 1)
            val after = spans.getOrNull(b)
            if (before == null && after?.intro == true) return false
            if (after == null && before?.ending == true) return false
            return true
        }

        /**
         * Where a dragged content item lands: its content index among the
         * other content items, from the x of its centre. [spans] are the
         * items as they were before the drag.
         */
        fun dropIndex(
            spans: List<SlotSpan>,
            dragged: Int,
            centreXDp: Double,
            zoom: ZoomState,
        ): Int {
            val others = spans.indices.filter { it != dragged && spans[it].content }
            return others.count { i ->
                val mid = (spans[i].startMs + spans[i].endMs) / 2.0
                zoom.xOf(mid) < centreXDp
            }
        }
    }
}
