package com.itsluminous.clearmovie.ui.editor.timeline

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Zoom maths (ARCHITECTURE section 11.7, ROADMAP cm-timeline: "the focal time stays within 1 dp; clamps; re-clamping on width change"). */
class TimelineZoomTest {
    private val total = 60_000L
    private val width = 300.0

    @Test
    fun `fit all spans the whole video, and a very short one is capped at 40 percent per second`() {
        assertThat(TimelineZoom.fitAllMsPerDp(total, width)).isWithin(1e-9).of(200.0)
        // 2 s in 300 dp would make one second 150 dp (50%): capped so it is 120 dp (40%).
        assertThat(1000 / TimelineZoom.fitAllMsPerDp(2_000, width)).isWithin(1e-9).of(120.0)
    }

    @Test
    fun `the time under the focal point stays within 1 dp through a pinch`() {
        var z = TimelineZoom.fitAll(total, width)
        val focus = 120.0
        val before = z.timeAt(focus)
        // Ten small pinch steps in, then five out, as a real pinch arrives frame by frame.
        repeat(10) { z = TimelineZoom.zoomAround(z, 1.15, focus, total, width) }
        assertThat(z.xOf(before)).isWithin(1.0).of(focus)
        repeat(5) { z = TimelineZoom.zoomAround(z, 1 / 1.1, focus, total, width) }
        assertThat(z.xOf(before)).isWithin(1.0).of(focus)
    }

    @Test
    fun `equal pinches change the scale by equal ratios`() {
        val z0 = TimelineZoom.fitAll(total, width)
        val z1 = TimelineZoom.zoomAround(z0, 1.5, 100.0, total, width)
        val z2 = TimelineZoom.zoomAround(z1, 1.5, 100.0, total, width)
        assertThat(z0.msPerDp / z1.msPerDp).isWithin(1e-9).of(z1.msPerDp / z2.msPerDp)
    }

    @Test
    fun `the scale is clamped between fit all and a close-up of 1 s per 240 dp`() {
        var z = TimelineZoom.fitAll(total, width)
        repeat(60) { z = TimelineZoom.zoomAround(z, 2.0, 150.0, total, width) }
        assertThat(1000 / z.msPerDp).isWithin(1e-6).of(240.0)
        repeat(60) { z = TimelineZoom.zoomAround(z, 0.5, 150.0, total, width) }
        assertThat(z.fitAll).isTrue()
        assertThat(z.msPerDp).isWithin(1e-9).of(TimelineZoom.fitAllMsPerDp(total, width))
        assertThat(z.scrollMs).isEqualTo(0.0)
    }

    @Test
    fun `a zoom never scrolls past either end of the video`() {
        val zoomed = TimelineZoom.zoomAround(TimelineZoom.fitAll(total, width), 8.0, 299.0, total, width)
        assertThat(zoomed.scrollMs + width * zoomed.msPerDp).isAtMost(total + 1e-6)
        val atStart = TimelineZoom.zoomAround(TimelineZoom.fitAll(total, width), 8.0, 0.0, total, width)
        assertThat(atStart.scrollMs).isEqualTo(0.0)
    }

    @Test
    fun `scrolling stays within the video`() {
        val z = TimelineZoom.zoomAround(TimelineZoom.fitAll(total, width), 4.0, 0.0, total, width)
        assertThat(TimelineZoom.scrollBy(z, -1000.0, total, width).scrollMs).isEqualTo(0.0)
        val far = TimelineZoom.scrollBy(z, 1e9, total, width)
        assertThat(far.scrollMs).isWithin(1e-6).of(TimelineZoom.maxScrollMs(z.msPerDp, total, width))
    }

    @Test
    fun `fit all stays fit all on a new width, and any other zoom is re-clamped`() {
        val fitted = TimelineZoom.fitAll(total, width)
        val wider = TimelineZoom.reclamp(fitted, total, 700.0)
        assertThat(wider.fitAll).isTrue()
        assertThat(wider.msPerDp).isWithin(1e-9).of(total / 700.0)

        val close = TimelineZoom.zoomAround(fitted, 10.0, 150.0, total, width)
        val rotated = TimelineZoom.reclamp(close, total, 700.0)
        assertThat(rotated.fitAll).isFalse()
        assertThat(rotated.msPerDp).isWithin(1e-9).of(close.msPerDp)
        assertThat(rotated.scrollMs).isAtMost(TimelineZoom.maxScrollMs(rotated.msPerDp, total, 700.0))
        // A zoom wider than the new fit all becomes fit all.
        val shorter = TimelineZoom.reclamp(close.copy(msPerDp = 500.0), 10_000, width)
        assertThat(shorter.fitAll).isTrue()
    }

    @Test
    fun `the buttons zoom by 1_5 around the playhead`() {
        val z = TimelineZoom.fitAll(total, width)
        val playhead = 30_000.0
        val x = z.xOf(playhead)
        val inZ = TimelineZoom.zoomButton(z, zoomIn = true, playheadMs = playhead, totalMs = total, widthDp = width)
        assertThat(z.msPerDp / inZ.msPerDp).isWithin(1e-9).of(1.5)
        assertThat(inZ.xOf(playhead)).isWithin(1.0).of(x)
        val back = TimelineZoom.zoomButton(inZ, zoomIn = false, playheadMs = playhead, totalMs = total, widthDp = width)
        assertThat(back.fitAll).isTrue()
    }

    @Test
    fun `ruler labels are at least 64 dp apart, from 0_5 s up to whole minutes`() {
        assertThat(TimelineZoom.tickMs(TimelineZoom.closeUpMsPerDp)).isEqualTo(500)
        assertThat(TimelineZoom.tickMs(10.0)).isEqualTo(1000)
        assertThat(TimelineZoom.tickMs(50.0)).isEqualTo(5000)
        assertThat(TimelineZoom.tickMs(200.0)).isEqualTo(30_000)
        assertThat(TimelineZoom.tickMs(900.0)).isEqualTo(60_000)
        assertThat(TimelineZoom.tickMs(2000.0)).isEqualTo(180_000)
        for (scale in listOf(3.0, 7.0, 20.0, 77.0, 333.0, 1500.0)) {
            assertThat(TimelineZoom.tickMs(scale) / scale).isAtLeast(TimelineZoom.MIN_TICK_DP - 1e-6)
        }
    }

    @Test
    fun `ruler labels spread out as the text grows`() {
        assertThat(TimelineZoom.tickMs(10.0, fontScale = 1f)).isEqualTo(1000)
        // At twice the text size, 1 s at 10 ms per dp (100 dp) is too close for labels 128 dp wide.
        assertThat(TimelineZoom.tickMs(10.0, fontScale = 2f)).isEqualTo(5000)
        assertThat(TimelineZoom.tickMs(10.0, fontScale = 0.85f)).isEqualTo(1000)
    }

    @Test
    fun `reveal brings the playhead back on screen while playing`() {
        val z = TimelineZoom.zoomAround(TimelineZoom.fitAll(total, width), 6.0, 0.0, total, width)
        val off = 40_000.0
        assertThat(z.xOf(off)).isGreaterThan(width)
        val revealed = TimelineZoom.reveal(z, off, total, width)
        assertThat(revealed.xOf(off)).isWithin(1.0).of(width * 0.25)
        assertThat(TimelineZoom.reveal(revealed, off, total, width)).isEqualTo(revealed)
    }

    @Test
    fun `a view moved past the start for a plus walks back from there when scrolled, never jumping`() {
        // 30 s on 300 dp at 50 ms a dp, moved 66 dp past the start.
        val nudged = TimelineZoom.nudgePastEnds(ZoomState(50.0, 0.0, fitAll = false), -66.0, 66.0, 30_000, 300.0)
        assertThat(nudged.scrollMs).isWithin(1e-9).of(-3300.0)
        // A small scroll later moves it by that much, not straight to the start.
        assertThat(TimelineZoom.scrollBy(nudged, 10.0, 30_000, 300.0).scrollMs).isWithin(1e-9).of(-2800.0)
        // Earlier than where it is: it stays (never further past the start by hand).
        assertThat(TimelineZoom.scrollBy(nudged, -10.0, 30_000, 300.0).scrollMs).isWithin(1e-9).of(-3300.0)
        // Within the video, as before.
        assertThat(TimelineZoom.scrollBy(ZoomState(50.0, 1000.0, false), -100.0, 30_000, 300.0).scrollMs).isEqualTo(0.0)
    }

    @Test
    fun `a long video zooms in only as far as the whole video fits in MAX_SPAN_DP`() {
        val long = 20 * 60_000L
        var z = TimelineZoom.fitAll(long, width)
        repeat(60) { z = TimelineZoom.zoomAround(z, 2.0, 150.0, long, width) }
        assertThat(long / z.msPerDp).isWithin(1e-6).of(TimelineZoom.MAX_SPAN_DP)
        // A short video still reaches the 240 dp a second close-up.
        assertThat(TimelineZoom.minMsPerDp(total, width)).isEqualTo(TimelineZoom.closeUpMsPerDp)
        // And the cap never asks for a scale beyond fit all, even on an absurdly wide timeline.
        assertThat(TimelineZoom.minMsPerDp(long, 1e9)).isAtMost(TimelineZoom.fitAllMsPerDp(long, 1e9))
    }

    @Test
    fun `the layout zoom fits the current length, whatever zoom was stored before it`() {
        val long = 20 * 60_000L
        // Fit all of an empty video, as stored while the editor had no project yet.
        val stale = TimelineZoom.fitAll(0L, width)
        assertThat(TimelineZoom.forLayout(stale, long, width).msPerDp).isWithin(1e-9).of(TimelineZoom.fitAllMsPerDp(long, width))
        // A zoomed-in scale below the narrowest allowed is raised to it, and the scroll is kept for the clamp to settle.
        val tooClose = ZoomState(TimelineZoom.closeUpMsPerDp / 4, 5_000.0, fitAll = false)
        val laid = TimelineZoom.forLayout(tooClose, long, width)
        assertThat(laid.msPerDp).isWithin(1e-9).of(TimelineZoom.minMsPerDp(long, width))
        assertThat(laid.scrollMs).isEqualTo(5_000.0)
        // A valid zoom is used as it is.
        val fine = ZoomState(1_000.0, 2_000.0, fitAll = false)
        assertThat(TimelineZoom.forLayout(fine, long, width)).isSameInstanceAs(fine)
    }

    @Test
    fun `the opening zoom shows a long video at 32 dp a second from 0_00, not squeezed to fit`() {
        // A 5-minute video with four 3 s photos (cm-timeline-default-zoom): at fit all each photo was 3 dp.
        val long = 5 * 60_000L + 4 * 3_000L
        val z = TimelineZoom.opening(long, width)
        assertThat(1000 / z.msPerDp).isWithin(1e-9).of(TimelineZoom.OPENING_DP_PER_SECOND)
        assertThat(z.scrollMs).isEqualTo(0.0)
        assertThat(z.fitAll).isFalse()
        assertThat(z.opening).isTrue()
        // A photo of the default length is one whole 96 dp thumbnail (72 dp tall, 4:3).
        assertThat(3_000 / z.msPerDp).isWithin(1e-9).of(96.0)
        assertThat(1000 / TimelineZoom.fitAllMsPerDp(long, width) * 3).isLessThan(4.0)
        // The same scale on any width: a wider window just shows more of the video.
        assertThat(TimelineZoom.opening(long, 900.0).msPerDp).isWithin(1e-9).of(z.msPerDp)
    }

    @Test
    fun `a video that fits at the opening scale opens at fit all`() {
        // 9 s at 32 dp a second is 288 dp: it fits 300 dp, so it is fit all (stretched like Fit all, as before).
        val short = 9_000L
        val z = TimelineZoom.opening(short, width)
        assertThat(z.fitAll).isTrue()
        assertThat(z.opening).isTrue()
        assertThat(z.msPerDp).isWithin(1e-9).of(TimelineZoom.fitAllMsPerDp(short, width))
        assertThat(z.scrollMs).isEqualTo(0.0)
        // One second more than fits is no longer fit all, and is at the opening scale.
        val justOver = TimelineZoom.opening(10_000L, width)
        assertThat(justOver.fitAll).isFalse()
        assertThat(justOver.msPerDp).isWithin(1e-9).of(TimelineZoom.openingScaleMsPerDp)
        // An empty video (the editor before its project arrives) is fit all of nothing.
        assertThat(TimelineZoom.opening(0L, width).fitAll).isTrue()
    }

    @Test
    fun `a very long video opens no closer than MAX_SPAN_DP allows`() {
        val hour = 60 * 60_000L
        val z = TimelineZoom.opening(hour, width)
        assertThat(hour / z.msPerDp).isWithin(1e-6).of(TimelineZoom.MAX_SPAN_DP)
        assertThat(z.fitAll).isFalse()
    }

    @Test
    fun `the opening zoom is worked out again for a new length or width until the user zooms`() {
        // Opened while the project was still empty, then a long video arrives: the opening scale, not fit all.
        val empty = TimelineZoom.reclamp(TimelineZoom.opening(0L, width), 0L, width)
        val long = 5 * 60_000L
        val arrived = TimelineZoom.reclamp(empty, long, width)
        assertThat(arrived.opening).isTrue()
        assertThat(arrived.msPerDp).isWithin(1e-9).of(TimelineZoom.openingScaleMsPerDp)
        // The layout in the frame it arrives already uses that scale.
        assertThat(TimelineZoom.forLayout(empty, long, width).msPerDp).isWithin(1e-9).of(TimelineZoom.openingScaleMsPerDp)
        // A scroll along the video is kept (clamped) through an edit or a rotation.
        val scrolled = TimelineZoom.scrollBy(arrived, 2_000.0, long, width)
        assertThat(scrolled.opening).isTrue()
        val edited = TimelineZoom.reclamp(scrolled, long - 30_000, 600.0)
        assertThat(edited.opening).isTrue()
        assertThat(edited.scrollMs).isWithin(1e-6).of(scrolled.scrollMs)
        assertThat(TimelineZoom.forLayout(scrolled, long, width)).isSameInstanceAs(scrolled)
        // A zoom (pinch or button) is the user's own: no longer the opening zoom, kept on the next edit.
        val zoomedIn = TimelineZoom.zoomButton(arrived, zoomIn = true, playheadMs = 0.0, totalMs = long, widthDp = width)
        assertThat(zoomedIn.opening).isFalse()
        assertThat(TimelineZoom.reclamp(zoomedIn, long + 60_000, width).msPerDp).isWithin(1e-9).of(zoomedIn.msPerDp)
        // Zoom out still reaches fit all, and Fit all is not the opening zoom either.
        var out = arrived
        repeat(20) { out = TimelineZoom.zoomButton(out, zoomIn = false, playheadMs = 0.0, totalMs = long, widthDp = width) }
        assertThat(out.fitAll).isTrue()
        assertThat(out.opening).isFalse()
        assertThat(TimelineZoom.fitAll(long, width).opening).isFalse()
    }

    @Test
    fun `a pinch that changes nothing keeps the opening zoom, and a stored scroll is clamped to a new length`() {
        // A short video opens at fit all; a pinch out there (or one of exactly no change) changes nothing.
        val short = 9_000L
        val opened = TimelineZoom.opening(short, width)
        assertThat(TimelineZoom.zoomAround(opened, 1.0, 100.0, short, width).opening).isTrue()
        val pinchedOut = TimelineZoom.zoomAround(opened, 0.5, 100.0, short, width)
        assertThat(pinchedOut.opening).isTrue()
        // So a long video added next still opens out at the normal scale.
        assertThat(TimelineZoom.reclamp(pinchedOut, 5 * 60_000L, width).msPerDp).isWithin(1e-9).of(TimelineZoom.openingScaleMsPerDp)
        // A pinch that does change the scale is the user's own.
        val long = 5 * 60_000L
        assertThat(TimelineZoom.zoomAround(TimelineZoom.opening(long, width), 1.2, 100.0, long, width).opening).isFalse()
        // Scrolled to 4:50 of a long video, then the video is cut to 9 s: the layout zoom is fit all from 0:00 at
        // once, not the old scroll past the new end.
        val far = TimelineZoom.opening(long, width, 290_000.0)
        assertThat(far.scrollMs).isGreaterThan(200_000.0)
        val laid = TimelineZoom.forLayout(far, short, width)
        assertThat(laid.fitAll).isTrue()
        assertThat(laid.scrollMs).isEqualTo(0.0)
    }

    /** At 50 ms a dp from 10 s, 300 dp across: the time span shows 10 s to 25 s, with 6 dp before it and 28 dp after. */
    private val scrolled = ZoomState(msPerDp = 50.0, scrollMs = 10_000.0, fitAll = false)

    private fun side(
        playheadMs: Double,
        state: ZoomState = scrolled,
        following: Boolean = false,
    ) = TimelineZoom.playheadSide(state, playheadMs, width, startRoomDp = 6.0, endRoomDp = 28.0, following = following)

    @Test
    fun `the playhead's side is before the view when it is left of it, after when right, and none while it shows`() {
        // Well left and well right of the view.
        assertThat(side(0.0)).isEqualTo(PlayheadSide.BEFORE)
        assertThat(side(50_000.0)).isEqualTo(PlayheadSide.AFTER)
        // In the time span, and at both of its ends.
        assertThat(side(17_000.0)).isNull()
        assertThat(side(10_000.0)).isNull()
        assertThat(side(25_000.0)).isNull()
    }

    @Test
    fun `the playhead still shows in the room beside the row icons and under the rows' own plus, and not one dp past it`() {
        // 6 dp before the span (300 ms) is the room beside the row icons: the line is drawn there, whole.
        assertThat(side(10_000.0 - 6 * 50)).isNull()
        assertThat(side(10_000.0 - 7 * 50)).isEqualTo(PlayheadSide.BEFORE)
        // 28 dp after it (1.4 s) is the room under the rows' own "+": the line shows there too, on the ruler.
        assertThat(side(25_000.0 + 28 * 50)).isNull()
        assertThat(side(25_000.0 + 29 * 50)).isEqualTo(PlayheadSide.AFTER)
    }

    @Test
    fun `no side while the view follows the playhead, which brings it back by the next frame`() {
        // Playing, the page turns when the playhead nears the right edge: the frame before it does is never an arrow.
        assertThat(side(50_000.0, following = true)).isNull()
        assertThat(side(0.0, following = true)).isNull()
        // The view it turns to shows the playhead, so there is no arrow after it either.
        val turned = TimelineZoom.reveal(scrolled, 50_000.0, total, width)
        assertThat(side(50_000.0, turned)).isNull()
    }

    @Test
    fun `fit all always shows the playhead, at every zoom it shows once revealed, and a view past the start counts it`() {
        val fit = TimelineZoom.fitAll(total, width)
        for (t in listOf(0.0, 1.0, 30_000.0, total.toDouble())) assertThat(side(t, fit)).isNull()
        // From fit all to the closest zoom, the playhead at the video's end and start: off one side, then shown once revealed.
        var z = fit
        repeat(12) {
            z = TimelineZoom.zoomAround(z, 1.5, 0.0, total, width)
            assertThat(side(total.toDouble(), z)).isAnyOf(PlayheadSide.AFTER, null)
            assertThat(side(total.toDouble(), TimelineZoom.reveal(z, total.toDouble(), total, width))).isNull()
            val atEnd = z.copy(scrollMs = TimelineZoom.maxScrollMs(z.msPerDp, total, width))
            assertThat(side(0.0, atEnd)).isAnyOf(PlayheadSide.BEFORE, null)
            assertThat(side(0.0, TimelineZoom.reveal(atEnd, 0.0, total, width))).isNull()
        }
        assertThat(side(total.toDouble(), z)).isEqualTo(PlayheadSide.AFTER)
        // A view moved past the video's start for a selected first item's "+": 0:00 is in view, so no arrow.
        val pastStart = TimelineZoom.nudgePastEnds(z, -40.0, 48.0, total, width)
        assertThat(pastStart.scrollMs).isLessThan(0.0)
        assertThat(side(0.0, pastStart)).isNull()
    }

    // ---------------------------------------------------------------- Spread all (cm-spread-all)

    @Test
    fun `Spread all shows after Fit all is pressed, and not when the widest scale was reached any other way`() {
        // 60 s in 300 dp: wider than the timeline at the opening scale (32 dp a second shows about 9 s).
        val pressed = TimelineZoom.fitAll(total, width, pressed = true)
        assertThat(TimelineZoom.canSpread(pressed, total, width)).isTrue()
        // Fit all kept for a new width or length (a rotation, an edit) is still the user's Fit all.
        val wider = width + 100
        assertThat(TimelineZoom.canSpread(TimelineZoom.reclamp(pressed, total + 9_000, wider), total + 9_000, wider)).isTrue()
        assertThat(TimelineZoom.canSpread(TimelineZoom.forLayout(pressed, total, width), total, width)).isTrue()
        // The widest scale by pinching or by Zoom out, or the fit all a short video opens with: Fit all, greyed.
        val pinchedOut = TimelineZoom.zoomAround(TimelineZoom.opening(total, width), 0.01, 100.0, total, width)
        assertThat(pinchedOut.fitAll).isTrue()
        assertThat(TimelineZoom.canSpread(pinchedOut, total, width)).isFalse()
        assertThat(TimelineZoom.canSpread(TimelineZoom.fitAll(total, width), total, width)).isFalse()
    }

    @Test
    fun `Spread all is worked out at the zoom laid out now, not one a frame behind a new length or width`() {
        // Fit all stored for 60 s; the video is now 90 s (photos added), and reclamp has not stored the new zoom yet.
        val stored = TimelineZoom.fitAll(total, width, pressed = true)
        assertThat(TimelineZoom.canSpread(stored, 90_000, width)).isTrue()
        assertThat(TimelineZoom.canSpread(stored, total, width - 60)).isTrue()
        // A selected item's "+" moved the view a little past an end (the scale stays the widest): still Spread all,
        // which then does what it says, as Fit all would do nothing there.
        val nudged = TimelineZoom.nudgePastEnds(stored, -20.0, 30.0, total, width)
        assertThat(nudged.fitAll).isFalse()
        assertThat(TimelineZoom.canSpread(nudged, total, width)).isTrue()
    }

    @Test
    fun `a video that already fits at the opening zoom never shows Spread all, as it would change nothing`() {
        // 8 s fits 300 dp at 32 dp a second: the opening zoom is fit all, so Fit all and Spread all would look alike.
        val short = 8_000L
        assertThat(TimelineZoom.opening(short, width).fitAll).isTrue()
        assertThat(TimelineZoom.canSpread(TimelineZoom.fitAll(short, width, pressed = true), short, width)).isFalse()
        // A video made short enough after Fit all (items deleted) loses it too.
        val pressed = TimelineZoom.fitAll(total, width, pressed = true)
        assertThat(TimelineZoom.canSpread(TimelineZoom.reclamp(pressed, short, width), short, width)).isFalse()
    }

    @Test
    fun `any zoom that changes the scale turns Spread all back into Fit all, and one that changes nothing does not`() {
        val pressed = TimelineZoom.fitAll(total, width, pressed = true)
        val zoomedIn = TimelineZoom.zoomButton(pressed, zoomIn = true, playheadMs = 10_000.0, totalMs = total, widthDp = width)
        assertThat(zoomedIn.fitAllPressed).isFalse()
        assertThat(TimelineZoom.canSpread(zoomedIn, total, width)).isFalse()
        // Zooming back out to the widest by hand: still Fit all (greyed), not Spread all.
        val back = TimelineZoom.zoomButton(zoomedIn, zoomIn = false, playheadMs = 10_000.0, totalMs = total, widthDp = width)
        assertThat(back.fitAll).isTrue()
        assertThat(TimelineZoom.canSpread(back, total, width)).isFalse()
        // A pinch in, even a small one, is a zoom.
        assertThat(TimelineZoom.zoomAround(pressed, 1.01, 150.0, total, width).fitAllPressed).isFalse()
        // Two fingers resting on the rows move the scale by a hair: still the widest, still Spread all.
        assertThat(TimelineZoom.canSpread(TimelineZoom.zoomAround(pressed, 1.00005, 150.0, total, width), total, width)).isTrue()
        // A pinch out at the widest, which the clamp turns into no change, leaves it as it was.
        val noChange = TimelineZoom.zoomAround(pressed, 0.5, 150.0, total, width)
        assertThat(TimelineZoom.same(noChange.msPerDp, pressed.msPerDp)).isTrue()
        assertThat(TimelineZoom.canSpread(noChange, total, width)).isTrue()
        // Following the playhead while playing, or a scroll, is not a zoom.
        assertThat(TimelineZoom.canSpread(TimelineZoom.reveal(pressed, 59_000.0, total, width), total, width)).isTrue()
        assertThat(TimelineZoom.canSpread(TimelineZoom.scrollBy(pressed, 40.0, total, width), total, width)).isTrue()
    }

    @Test
    fun `Spread all goes back to the opening zoom, with the playhead where it was on screen`() {
        val pressed = TimelineZoom.fitAll(total, width, pressed = true)
        val opening = TimelineZoom.opening(total, width)
        for (playhead in listOf(0.0, 12_000.0, 30_000.0, 47_500.0, 60_000.0)) {
            val spread = TimelineZoom.spread(pressed, playhead, total, width)
            // The opening zoom, the one a new video opens with: its scale, and it stays the opening zoom.
            assertThat(spread.msPerDp).isWithin(1e-9).of(opening.msPerDp)
            assertThat(spread.opening).isTrue()
            assertThat(spread.fitAll).isFalse()
            assertThat(spread.fitAllPressed).isFalse()
            assertThat(TimelineZoom.canSpread(spread, total, width)).isFalse()
            // The playhead is in view, at the same x as at Fit all (within the video's ends).
            assertThat(spread.xOf(playhead)).isWithin(1e-6).of(pressed.xOf(playhead))
            assertThat(spread.scrollMs).isAtLeast(0.0)
            assertThat(spread.scrollMs).isAtMost(TimelineZoom.maxScrollMs(spread.msPerDp, total, width) + 1e-6)
        }
        // From the start, it is exactly the zoom a new video opens with.
        assertThat(TimelineZoom.spread(pressed, 0.0, total, width)).isEqualTo(opening)
        // A playhead near an edge comes in to the same margin the view keeps while following it.
        val nearStart = TimelineZoom.spread(pressed, 2_000.0, total, width)
        assertThat(pressed.xOf(2_000.0)).isLessThan(TimelineZoom.PLAYHEAD_MARGIN_DP)
        assertThat(nearStart.xOf(2_000.0)).isWithin(1e-6).of(TimelineZoom.PLAYHEAD_MARGIN_DP)
        // A playhead off the view (a view moved past an end for a "+") is brought to the middle.
        val moved = pressed.copy(scrollMs = -9_000.0, fitAll = false)
        val spread = TimelineZoom.spread(moved, 59_000.0, total, width)
        assertThat(spread.xOf(59_000.0)).isAtLeast(0.0)
        assertThat(spread.xOf(59_000.0)).isAtMost(width)
    }
}
