package com.itsluminous.clearmovie.ui.editor.timeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The timeline's zoom and horizontal scroll (ARCHITECTURE section 11.7).
 * [msPerDp] is the scale; [scrollMs] is the time at the left edge of the
 * time span. [fitAll] stays set while the user has asked for the whole video
 * on screen, so a rotation or a longer video keeps it fitted. [opening] is set
 * while the zoom is still the one the editor opened with
 * ([TimelineZoom.opening]): until the user zooms, a new length or width works
 * it out again, so photos added to a video, or a long video added to an empty
 * one, are shown at that normal scale rather than squeezed to fit.
 * [fitAllPressed] is set by the Fit all button and kept until the user zooms
 * (cm-spread-all): while it is set and the whole video is on screen, the
 * button's place holds Spread all ([TimelineZoom.canSpread]).
 */
data class ZoomState(
    val msPerDp: Double,
    val scrollMs: Double = 0.0,
    val fitAll: Boolean = true,
    val opening: Boolean = false,
    val fitAllPressed: Boolean = false,
) {
    /** The x (dp, from the left of the time span) of [timeMs]. */
    fun xOf(timeMs: Double): Double = (timeMs - scrollMs) / msPerDp

    /** The time under [xDp]. */
    fun timeAt(xDp: Double): Double = scrollMs + xDp * msPerDp
}

/**
 * Which way the playhead is from the view, when it is scrolled out of it
 * (cm-playhead-offscreen-hint): [BEFORE] is earlier in the video (the left
 * edge; the start edge in a right-to-left layout), [AFTER] later.
 */
enum class PlayheadSide { BEFORE, AFTER }

/**
 * Zoom maths, pure so it is tested on the JVM. Widths are of the time span
 * only (the row headers and edge padding are left out by the caller).
 *
 * - **Fit all** (the widest scale): the whole video across the width, but
 *   never so stretched that one second spans more than 40% of it (a very
 *   short video).
 * - **Opening** (the zoom the editor opens with): one second spans
 *   [OPENING_DP_PER_SECOND], so a photo of the default length is one whole
 *   picture wide and a long video does not squeeze the photos around it;
 *   the view starts at 0:00 and scrolls for the rest. A video that fits the
 *   width at that scale is shown at fit all instead (the widest scale).
 * - **Close-up** (the narrowest): one second spans 240 dp, unless that would
 *   make the whole video wider than [MAX_SPAN_DP] (a video of more than about
 *   2 minutes): then the whole video at [MAX_SPAN_DP] is as close as it goes.
 * - Zooming multiplies the scale, so equal pinches change it by equal ratios.
 * - A zoom keeps the time under the focal point where it is, unless that
 *   would scroll past either end of the video.
 */
object TimelineZoom {
    const val CLOSE_UP_DP_PER_SECOND = 240.0

    /**
     * The opening scale: 32 dp a second. A photo of the default 3 s
     * (Project.DEFAULT_PHOTO_MS) is 96 dp, one whole picture on the MAIN row
     * (its pictures are 4:3 of the strip's height: about 85 dp on the 72 dp
     * row, 75 dp on the slimmer row of a phone held sideways, more with larger
     * text; ThumbPlan.cells rounds to the nearest whole picture), and a phone
     * held upright shows about 10 s.
     */
    const val OPENING_DP_PER_SECOND = 32.0

    /**
     * The widest the whole video is ever laid out, in dp. Compose cannot
     * measure a box wider than 262,143 px, and each MAIN item is laid out at
     * its full width (its pictures need it; the other rows lay out only their
     * part on screen). A trim pulls a tile out by up to a screen's width more.
     * 30,000 dp leaves room for that up to 8 px per dp, beyond the densest
     * phones even with a large display size or a small smallest width set in
     * developer options. At 240 dp a second a video of more than 2 minutes is
     * wider than that; zooming in all the way on a 7-minute video crashed a
     * 450 dpi phone (cm-crash-after-media-pick).
     */
    const val MAX_SPAN_DP = 30_000.0
    const val SHORT_VIDEO_MAX_SECOND_FRACTION = 0.4

    /** The Zoom in and Zoom out buttons change the scale by this much, around the playhead. */
    const val BUTTON_FACTOR = 1.5

    /** Ruler label spacing (ms), the first one that leaves labels at least [MIN_TICK_DP] apart. */
    val TICKS_MS = longArrayOf(500, 1000, 5000, 10_000, 30_000, 60_000)
    const val MIN_TICK_DP = 64.0

    private const val EPSILON = 1e-6

    /** How far in from an edge of the view the playhead is kept when the view moves to show it ([reveal], [spread]). */
    const val PLAYHEAD_MARGIN_DP = 24.0

    /** How near the widest scale counts as at it, for the bar's buttons (EditorScreen's atWidest uses the same). */
    const val WIDEST_TOLERANCE = 1e-4

    val closeUpMsPerDp: Double get() = 1000.0 / CLOSE_UP_DP_PER_SECOND

    val openingScaleMsPerDp: Double get() = 1000.0 / OPENING_DP_PER_SECOND

    /** The scale that fits [totalMs] into [widthDp]. */
    fun fitAllMsPerDp(
        totalMs: Long,
        widthDp: Double,
    ): Double {
        val w = max(widthDp, 1.0)
        val fit = totalMs.coerceAtLeast(0) / w
        val shortCap = 1000.0 / (SHORT_VIDEO_MAX_SECOND_FRACTION * w)
        return max(fit, shortCap)
    }

    /** The narrowest scale allowed: close-up, or fit all when that is narrower still, never wider than [MAX_SPAN_DP]. */
    fun minMsPerDp(
        totalMs: Long,
        widthDp: Double,
    ): Double {
        val fit = fitAllMsPerDp(totalMs, widthDp)
        return min(fit, max(min(closeUpMsPerDp, fit), totalMs.coerceAtLeast(0) / MAX_SPAN_DP))
    }

    fun clampScale(
        msPerDp: Double,
        totalMs: Long,
        widthDp: Double,
    ): Double = msPerDp.coerceIn(minMsPerDp(totalMs, widthDp), fitAllMsPerDp(totalMs, widthDp))

    /** The furthest the time span can be scrolled: the video's end at the right edge. */
    fun maxScrollMs(
        msPerDp: Double,
        totalMs: Long,
        widthDp: Double,
    ): Double = max(0.0, totalMs - widthDp * msPerDp)

    /** The whole video on screen; [pressed] when the Fit all button asked for it ([ZoomState.fitAllPressed]). */
    fun fitAll(
        totalMs: Long,
        widthDp: Double,
        pressed: Boolean = false,
    ): ZoomState = ZoomState(fitAllMsPerDp(totalMs, widthDp), 0.0, fitAll = true, fitAllPressed = pressed)

    /**
     * Whether the Fit all button's place shows Spread all (cm-spread-all): Fit all was pressed, nothing has zoomed
     * since, the timeline is still at its widest scale (the whole video across it, or moved a little past an end for a
     * selected item's "+", where Fit all is greyed), and the opening zoom ([opening]) would show it wider. A video that
     * already fits at the opening zoom has nothing to spread, so it never shows there.
     */
    fun canSpread(
        state: ZoomState,
        totalMs: Long,
        widthDp: Double,
    ): Boolean {
        if (!state.fitAllPressed) return false
        // The zoom as the timeline lays it out now: a stored one can be a frame behind a new length or width.
        val laid = forLayout(state, totalMs, widthDp)
        return laid.msPerDp >= fitAllMsPerDp(totalMs, widthDp) * (1 - WIDEST_TOLERANCE) && !opening(totalMs, widthDp).fitAll
    }

    /**
     * Spread all (cm-spread-all): back to the zoom a new video opens with ([opening]), the playhead kept where it is
     * on screen, at least [PLAYHEAD_MARGIN_DP] in from either edge where the video's ends allow (or brought to the
     * middle when it is off it).
     */
    fun spread(
        state: ZoomState,
        playheadMs: Double,
        totalMs: Long,
        widthDp: Double,
    ): ZoomState {
        val scale = opening(totalMs, widthDp).msPerDp
        val x = state.xOf(playheadMs)
        val margin = min(PLAYHEAD_MARGIN_DP, widthDp / 4)
        val focusX = if (x in 0.0..widthDp) x.coerceIn(margin, widthDp - margin) else widthDp / 2
        return opening(totalMs, widthDp, playheadMs - focusX * scale)
    }

    /**
     * The zoom the editor opens with: [OPENING_DP_PER_SECOND] from 0:00, or fit
     * all when the whole video fits at that scale, and never closer than
     * [minMsPerDp] (a video of more than about 15 minutes). It stays the
     * opening zoom (worked out again for a new length or width) until the user
     * zooms.
     */
    fun opening(
        totalMs: Long,
        widthDp: Double,
        scrollMs: Double = 0.0,
    ): ZoomState {
        val scale = clampScale(openingScaleMsPerDp, totalMs, widthDp)
        val fitted = scale >= fitAllMsPerDp(totalMs, widthDp) * (1 - EPSILON)
        val scroll = if (fitted) 0.0 else scrollMs.coerceIn(0.0, maxScrollMs(scale, totalMs, widthDp))
        return ZoomState(scale, scroll, fitAll = fitted, opening = true)
    }

    /**
     * Zooms by [factor] (above 1 zooms in) around [focusXDp], the x of the
     * focal point from the left of the time span.
     */
    fun zoomAround(
        state: ZoomState,
        factor: Double,
        focusXDp: Double,
        totalMs: Long,
        widthDp: Double,
    ): ZoomState {
        require(factor > 0 && factor.isFinite()) { "factor must be positive" }
        val focusTime = state.timeAt(focusXDp)
        val scale = clampScale(state.msPerDp / factor, totalMs, widthDp)
        val scroll = (focusTime - focusXDp * scale).coerceIn(0.0, maxScrollMs(scale, totalMs, widthDp))
        val fitted = scale >= fitAllMsPerDp(totalMs, widthDp) * (1 - EPSILON)
        // A pinch the clamp turns into no change (a pinch out at fit all, in at the closest) is not the user's own
        // zoom: the opening zoom stays the opening zoom, so a long video added next is not squeezed.
        val kept = state.opening && same(scale, state.msPerDp)
        // The same for Fit all pressed: only a zoom that leaves the widest scale turns Spread all back into Fit all, by the
        // same tolerance the bar uses (two fingers resting on the rows move the scale by a hair, and Fit all is greyed then).
        val pressed = state.fitAllPressed && scale >= fitAllMsPerDp(totalMs, widthDp) * (1 - WIDEST_TOLERANCE)
        return ZoomState(scale, if (fitted) 0.0 else scroll, fitAll = fitted, opening = kept, fitAllPressed = pressed)
    }

    /** Zoom in or out by [BUTTON_FACTOR] around [playheadMs] (kept where it is on screen, or brought to the middle if it is off it). */
    fun zoomButton(
        state: ZoomState,
        zoomIn: Boolean,
        playheadMs: Double,
        totalMs: Long,
        widthDp: Double,
    ): ZoomState {
        val x = state.xOf(playheadMs)
        val focusX = if (x in 0.0..widthDp) x else widthDp / 2
        val anchored = if (x in 0.0..widthDp) state else state.copy(scrollMs = playheadMs - focusX * state.msPerDp)
        return zoomAround(anchored, if (zoomIn) BUTTON_FACTOR else 1 / BUTTON_FACTOR, focusX, totalMs, widthDp)
    }

    /**
     * Scrolls by [dxDp] (positive moves later in the video), within the video. A view moved past an end for a
     * selected item's "+" ([nudgePastEnds]) walks back from there, rather than jumping to the end at the first move.
     */
    fun scrollBy(
        state: ZoomState,
        dxDp: Double,
        totalMs: Long,
        widthDp: Double,
    ): ZoomState {
        val end = maxScrollMs(state.msPerDp, totalMs, widthDp)
        val scroll = (state.scrollMs + dxDp * state.msPerDp).coerceIn(min(0.0, state.scrollMs), max(end, state.scrollMs))
        return state.copy(scrollMs = scroll)
    }

    /**
     * Scrolls by [dxDp] for a selected item's "+" buttons, allowed up to
     * [roomDp] past the video's start and [endRoomDp] past its end. Leaves fit
     * all (the scale stays); the next scroll by hand comes back within the video.
     */
    fun nudgePastEnds(
        state: ZoomState,
        dxDp: Double,
        roomDp: Double,
        totalMs: Long,
        widthDp: Double,
        endRoomDp: Double = roomDp,
    ): ZoomState {
        val extra = roomDp.coerceAtLeast(0.0) * state.msPerDp
        val endExtra = endRoomDp.coerceAtLeast(0.0) * state.msPerDp
        val scroll = (state.scrollMs + dxDp * state.msPerDp).coerceIn(-extra, maxScrollMs(state.msPerDp, totalMs, widthDp) + endExtra)
        return state.copy(scrollMs = scroll, fitAll = false)
    }

    /** Scrolls so that [timeMs] is on screen, at [atFraction] of the width when it has to move. */
    fun reveal(
        state: ZoomState,
        timeMs: Double,
        totalMs: Long,
        widthDp: Double,
        marginDp: Double = PLAYHEAD_MARGIN_DP,
        atFraction: Double = 0.25,
    ): ZoomState {
        val x = state.xOf(timeMs)
        if (x >= marginDp && x <= widthDp - marginDp) return state
        val scroll = (timeMs - widthDp * atFraction * state.msPerDp).coerceIn(0.0, maxScrollMs(state.msPerDp, totalMs, widthDp))
        return state.copy(scrollMs = scroll)
    }

    /**
     * The zoom to lay the timeline out with now: [state]'s scale fitted to this
     * [totalMs] and [widthDp], its scroll as it is. A stored zoom can be from
     * before the video's length or the width changed (the frames before the
     * project loads keep fit all of an empty video), and the timeline is laid
     * out in that frame, before [reclamp] can store the new zoom.
     */
    fun forLayout(
        state: ZoomState,
        totalMs: Long,
        widthDp: Double,
    ): ZoomState {
        if (state.opening) {
            // The same scale: as it is (a view moved past an end for a "+" included). A new one: its scroll clamped
            // to the new length, so a frame never draws past the video's end (a long video just deleted).
            val opened = opening(totalMs, widthDp, state.scrollMs)
            return if (opened.msPerDp == state.msPerDp) state else opened
        }
        if (state.fitAll) return fitAll(totalMs, widthDp, state.fitAllPressed).copy(scrollMs = state.scrollMs)
        val scale = clampScale(state.msPerDp, totalMs, widthDp)
        return if (scale == state.msPerDp) state else state.copy(msPerDp = scale)
    }

    /**
     * The same zoom for a new width or a new video length (a rotation, an
     * edit): the opening zoom is worked out again (its scroll kept where it
     * can be), fit all stays fit all, any other scale and scroll are clamped.
     */
    fun reclamp(
        state: ZoomState,
        totalMs: Long,
        widthDp: Double,
    ): ZoomState {
        if (state.opening) return opening(totalMs, widthDp, state.scrollMs)
        if (state.fitAll) return fitAll(totalMs, widthDp, state.fitAllPressed)
        val scale = clampScale(state.msPerDp, totalMs, widthDp)
        val fitted = scale >= fitAllMsPerDp(totalMs, widthDp) * (1 - EPSILON)
        if (fitted) return fitAll(totalMs, widthDp, state.fitAllPressed)
        return ZoomState(scale, state.scrollMs.coerceIn(0.0, maxScrollMs(scale, totalMs, widthDp)), fitAll = false)
    }

    /**
     * Which side of the view the playhead is on when it is out of it, or null while it shows (or while [following]:
     * playing, the view follows it, and a hint drawn for the one frame before the view turns its page would flicker).
     * The playhead shows while its line is anywhere from [startRoomDp] before the time span's left (the room beside the
     * row icons) to [endRoomDp] after its right (the room under the rows' own "+"), the box it is drawn in.
     */
    fun playheadSide(
        state: ZoomState,
        playheadMs: Double,
        widthDp: Double,
        startRoomDp: Double,
        endRoomDp: Double,
        following: Boolean = false,
    ): PlayheadSide? {
        if (following) return null
        val x = state.xOf(playheadMs)
        return when {
            x < -startRoomDp - EPSILON -> PlayheadSide.BEFORE
            x > widthDp + endRoomDp + EPSILON -> PlayheadSide.AFTER
            else -> null
        }
    }

    /** Ruler label spacing for [msPerDp]: labels at least [MIN_TICK_DP] apart, times the font scale. */
    fun tickMs(
        msPerDp: Double,
        fontScale: Float = 1f,
    ): Long {
        // Labels grow with the text, so their spacing does too.
        val minDp = MIN_TICK_DP * fontScale.coerceAtLeast(1f)
        for (t in TICKS_MS) if (t / msPerDp >= minDp - EPSILON) return t
        // Beyond a minute between labels: whole multiples of a minute.
        val minutes =
            kotlin.math
                .ceil(minDp * msPerDp / 60_000.0)
                .toLong()
                .coerceAtLeast(1)
        return minutes * 60_000
    }

    /** Whether two scales are the same zoom, for tests and for skipping no-op updates. */
    fun same(
        a: Double,
        b: Double,
    ): Boolean = abs(a - b) <= EPSILON * max(abs(a), abs(b))
}
