package com.itsluminous.clearmovie.render.plan

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.Anim
import com.itsluminous.clearmovie.domain.model.AnimKind
import com.itsluminous.clearmovie.domain.model.AnimRepeat
import com.itsluminous.clearmovie.domain.model.AnimSlot
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.TransitionKind
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * cm-more-animations: Swivel and the TV news animations (Fast slide, Punch
 * in, Reveal, Flip in, Flash) at known timestamps, the perspective turn the
 * export's shader and the preview share, and the Repeat timeline (in, wait,
 * back out, wait, in again, ending on a wait in).
 */
class NewAnimationsMathTest {
    private val aspect = 16.0 / 9.0
    private val window = NormRect(0.0094, 0.0222, 0.9813, 0.7741)
    private val inMs = 600L
    private val inUs = inMs * 1000

    private fun start(
        kind: AnimKind,
        t: Long,
        clipUs: Long = 3_000_000,
        repeat: AnimRepeat? = null,
        rect: NormRect = window,
        clip: Boolean = true,
    ) = MotionMath.frameAt(PictureMotion(clipUs, rect, clip, start = Anim(kind, inMs, repeat = repeat)), t, aspect)

    @Test
    fun `every new animation is a start one, for every item that takes animations`() {
        for (k in listOf(AnimKind.SWIVEL, AnimKind.FAST_SLIDE, AnimKind.PUNCH_IN, AnimKind.REVEAL, AnimKind.FLIP_IN, AnimKind.FLASH)) {
            assertThat(k.slots).containsExactly(AnimSlot.START)
            assertThat(k.textOnly).isFalse()
            assertThat(k.photoOnly).isFalse()
        }
    }

    @Test
    fun `every new animation ends exactly at rest, with nothing left over`() {
        for (k in listOf(AnimKind.SWIVEL, AnimKind.FAST_SLIDE, AnimKind.PUNCH_IN, AnimKind.REVEAL, AnimKind.FLIP_IN, AnimKind.FLASH)) {
            val f = start(k, inUs)
            assertWithMessage("$k at its end").that(f.copy(clipRect = null)).isEqualTo(MotionFrame.STILL)
            assertWithMessage("$k later").that(start(k, 2 * inUs).copy(clipRect = null)).isEqualTo(MotionFrame.STILL)
        }
    }

    @Test
    fun `swivel turns about the upright line from edge-on to facing, easing out`() {
        val first = start(AnimKind.SWIVEL, 0)
        assertThat(first.turnY).isEqualTo(90f)
        assertThat(first.turnX).isEqualTo(0f)
        // Edge-on, it is a line: nothing is drawn.
        assertThat(first.alpha).isEqualTo(0f)
        // Ease out: 1 - (1 - 0.5)^3 = 0.875 of the way at half time, so 90 * 0.125 = 11.25 degrees left.
        assertThat(start(AnimKind.SWIVEL, inUs / 2).turnY).isWithin(1e-4f).of(11.25f)
        assertThat(start(AnimKind.SWIVEL, inUs / 2).alpha).isEqualTo(1f)
        // A tenth in: 1 - 0.9^3 = 0.271, so 65.61 degrees.
        assertThat(start(AnimKind.SWIVEL, inUs / 10).turnY).isWithin(1e-3f).of(65.61f)
    }

    @Test
    fun `flip in turns about the level line, its top edge nearer the viewer`() {
        assertThat(start(AnimKind.FLIP_IN, 0).turnX).isEqualTo(90f)
        assertThat(start(AnimKind.FLIP_IN, inUs / 2).turnX).isWithin(1e-4f).of(11.25f)
        assertThat(start(AnimKind.FLIP_IN, inUs / 2).turnY).isEqualTo(0f)
        // Its top edge is nearer the viewer than its bottom: drawn wider.
        val m = MotionMath.turnMatrix(0f, 45f, 1.0, 1.0)
        val (tl, _) = MotionMath.apply(m, -0.5, -0.5)!!
        val (bl, _) = MotionMath.apply(m, -0.5, 0.5)!!
        assertThat(abs(tl)).isGreaterThan(abs(bl))
    }

    @Test
    fun `the turn matrix is a camera in front, the near edge grows, the far one shrinks, the centre stays`() {
        val m = MotionMath.turnMatrix(40f, 0f, 2.0, 1.0)
        assertThat(MotionMath.apply(m, 0.0, 0.0)).isEqualTo(0.0 to 0.0)
        val d = MotionMath.PERSPECTIVE * 2.0
        val a = Math.toRadians(40.0)
        // The right edge goes away (z = u sin a): seen at u cos a / (1 + u sin a / d), its height shrinking by the same.
        val (xr, yr) = MotionMath.apply(m, 1.0, 0.5)!!
        val w = 1 + sin(a) / d
        assertThat(xr).isWithin(1e-9).of(cos(a) / w)
        assertThat(yr).isWithin(1e-9).of(0.5 / w)
        val (xl, yl) = MotionMath.apply(m, -1.0, 0.5)!!
        assertThat(xl).isWithin(1e-9).of(-cos(a) / (1 - sin(a) / d))
        assertThat(yl).isGreaterThan(0.5)
        // Even edge-on, no point of the picture passes behind the camera.
        val edge = MotionMath.turnMatrix(90f, 0f, 2.0, 1.0)
        for (u in listOf(-1.0, 1.0)) {
            for (v in listOf(-0.5, 0.5)) {
                assertThat(edge[6] * u + edge[7] * v + edge[8]).isGreaterThan(0.0)
            }
        }
    }

    @Test
    fun `the shader's undo of the turn takes each corner the turn moved back to where it was`() {
        val f = start(AnimKind.FLIP_IN, inUs / 4)
        assertThat(f.isTurned).isTrue()
        val back = MotionMath.turnBackOnCanvas(f, window, aspect)!!
        val forward = MotionMath.turnMatrix(f.turnY, f.turnX, window.w * aspect, window.h, f.hingeX)
        val cx = window.x + window.w / 2
        val cy = window.y + window.h / 2
        for ((px, py) in listOf(window.x to window.y, window.x + window.w to window.y + window.h, cx to cy, 0.3 to 0.6)) {
            // Forward on the canvas: to units from the centre, turned, back to fractions.
            val (u, v) = MotionMath.apply(forward, (px - cx) * aspect, py - cy)!!
            val shown = cx + u / aspect to cy + v
            val (qx, qy) = MotionMath.apply(back, shown.first, shown.second)!!
            assertThat(qx).isWithin(1e-9).of(px)
            assertThat(qy).isWithin(1e-9).of(py)
        }
        // Not turned: the identity.
        assertThat(MotionMath.turnBackOnCanvas(MotionFrame.STILL, window, aspect)!!.toList())
            .containsExactly(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
            .inOrder()
    }

    @Test
    fun `the preview's turn on a box is the same turn, about the box's centre`() {
        val f = start(AnimKind.SWIVEL, inUs / 4)
        val box = MotionMath.turnOnBox(f, 320f, 180f)!!
        val unit = MotionMath.turnMatrix(f.turnY, f.turnX, 320.0, 180.0, f.hingeX)
        val (x, y) = MotionMath.apply(box, 320.0, 0.0)!!
        val (u, v) = MotionMath.apply(unit, 160.0, -90.0)!!
        assertThat(x).isWithin(1e-6).of(160 + u)
        assertThat(y).isWithin(1e-6).of(90 + v)
        assertThat(MotionMath.turnOnBox(MotionFrame.STILL, 320f, 180f)).isNull()
    }

    @Test
    fun `fast slide comes in from the left past its place and settles back`() {
        val r = window
        assertThat(start(AnimKind.FAST_SLIDE, 0).dx).isWithin(1e-6f).of(-r.w.toFloat())
        // Back-out with s = 1 peaks above 1 (about 3.7% past) at t = 2/3 of the way, then settles.
        val peak = start(AnimKind.FAST_SLIDE, inUs * 2 / 3).dx
        assertThat(peak).isGreaterThan(0f)
        assertThat(peak / r.w.toFloat()).isWithin(0.005f).of(0.037f)
        assertThat(start(AnimKind.FAST_SLIDE, inUs).dx).isEqualTo(0f)
        // Unclipped (a caption), it starts off the canvas to its left.
        val caption = NormRect(0.1, 0.8, 0.5, 0.1)
        assertThat(start(AnimKind.FAST_SLIDE, 0, rect = caption, clip = false).dx).isWithin(1e-6f).of(-0.6f)
    }

    @Test
    fun `punch in starts big, dips under its size and settles, appearing quickly`() {
        assertThat(start(AnimKind.PUNCH_IN, 0).scale).isWithin(1e-6f).of(1.25f)
        assertThat(start(AnimKind.PUNCH_IN, 0).alpha).isEqualTo(0f)
        assertThat(start(AnimKind.PUNCH_IN, inUs / 4).alpha).isEqualTo(1f)
        // A caption (not clipped to a window) dips; see the next test for the frame window.
        val caption = NormRect(0.1, 0.8, 0.5, 0.1)
        val scales = (0..60).map { start(AnimKind.PUNCH_IN, inUs * it / 60, rect = caption, clip = false).scale }
        assertThat(scales.min()).isLessThan(1f)
        assertThat(scales.min()).isGreaterThan(0.95f)
        assertThat(scales.last()).isEqualTo(1f)
    }

    @Test
    fun `reveal opens from the left edge, half way at half time`() {
        assertThat(start(AnimKind.REVEAL, 0).reveal).isEqualTo(0f)
        assertThat(start(AnimKind.REVEAL, inUs / 2).reveal).isWithin(1e-6f).of(0.5f)
        assertThat(start(AnimKind.REVEAL, inUs).reveal).isEqualTo(1f)
        // Nothing moves or fades.
        val mid = start(AnimKind.REVEAL, inUs / 2)
        assertThat(mid.scale to mid.alpha).isEqualTo(1f to 1f)
    }

    @Test
    fun `flash comes in white, then the white clears`() {
        assertThat(start(AnimKind.FLASH, 0).alpha).isEqualTo(0f)
        assertThat(start(AnimKind.FLASH, inUs / 5).alpha).isEqualTo(1f)
        assertThat(start(AnimKind.FLASH, inUs / 5).flash).isWithin(1e-6f).of(0.64f)
        assertThat(start(AnimKind.FLASH, inUs / 2).flash).isWithin(1e-6f).of(0.25f)
        assertThat(start(AnimKind.FLASH, inUs).flash).isEqualTo(0f)
    }

    // ---- Repeat

    private val hold = 2_000_000L

    @Test
    fun `repeat goes in, waits its exact wait, back out, waits, in again, and the last wait takes what is left`() {
        // 600 ms in, 2 s waits, on a 10.4 s item: in 0-0.6, wait to 2.6, out to 3.2, wait to 5.2, in to 5.8, then the last
        // wait in to the end (4.6 s). A second round would need 5.8 + 2 + 0.6 + 2 + 0.6 + 2 = 13 s.
        val span = 10_400_000L
        assertThat(MotionMath.repeatRounds(inUs, hold, span)).isEqualTo(1)

        fun p(t: Long) = MotionMath.repeatProgress(t, inUs, hold, span)
        assertThat(p(0)).isEqualTo(0f)
        assertThat(p(inUs / 2)).isWithin(1e-6f).of(0.5f)
        assertThat(p(inUs)).isEqualTo(1f)
        // The wait in: exactly 2 s.
        assertThat(p(2_599_999)).isEqualTo(1f)
        // Going back out: half way, then out.
        assertThat(p(2_900_000)).isWithin(1e-6f).of(0.5f)
        assertThat(p(3_200_000)).isEqualTo(0f)
        // The wait out: exactly 2 s, then in again.
        assertThat(p(5_199_999)).isEqualTo(0f)
        assertThat(p(5_500_000)).isWithin(1e-6f).of(0.5f)
        // The last wait is in, to the very end and past it.
        assertThat(p(5_800_000)).isEqualTo(1f)
        assertThat(p(span - 1)).isEqualTo(1f)
        assertThat(p(span)).isEqualTo(1f)
        assertThat(p(span + 5_000_000)).isEqualTo(1f)
    }

    @Test
    fun `repeat makes as many rounds as fit, every wait exactly its length, and always ends in`() {
        for (span in listOf(2_600_000L, 7_799_999L, 7_800_000L, 9_000_000L, 13_000_000L, 31_234_567L, 120_000_000L)) {
            val rounds = MotionMath.repeatRounds(inUs, hold, span)
            // The last wait in (after every round) is at least a wait long, and one more round would not leave one.
            val lastWait = span - (inUs + hold + rounds * (2 * inUs + 2 * hold)) + hold
            if (rounds > 0) assertWithMessage("span $span, last wait").that(lastWait).isAtLeast(hold)
            assertWithMessage("span $span, one more").that(lastWait - (2 * inUs + 2 * hold)).isLessThan(hold)
            // Sampled every 10 ms, it never jumps by more than one step's worth, and each wait is exactly the hold.
            var last = 0f
            var t = 0L
            var still = 0L
            val stills = mutableListOf<Long>()
            while (t <= span) {
                val v = MotionMath.repeatProgress(t, inUs, hold, span)
                assertWithMessage("span $span at $t").that(abs(v - last)).isAtMost(10_000f / inUs + 1e-4f)
                if (v == last && (v == 0f || v == 1f)) {
                    still += 10_000
                } else if (still > 0) {
                    stills += still
                    still = 0
                }
                last = v
                t += 10_000
            }
            // Every wait but the last one is the hold, within one sample.
            for (w in stills.drop(1)) assertWithMessage("span $span, a wait").that(abs(w - hold)).isAtMost(20_000L)
            assertWithMessage("span $span ends in").that(MotionMath.repeatProgress(span, inUs, hold, span)).isEqualTo(1f)
            assertWithMessage("span $span just before its end").that(MotionMath.repeatProgress(span - 1, inUs, hold, span)).isEqualTo(1f)
        }
        // 7.8 s is exactly in, a wait and one round with its last wait: 3 x (0.6 + 2) s, the panel's minimum.
        assertThat(MotionMath.repeatRounds(inUs, hold, 7_800_000)).isEqualTo(1)
        assertThat(MotionMath.repeatRounds(inUs, hold, 7_799_999)).isEqualTo(0)
        assertThat(MotionMath.repeatMinimumUs(inUs, hold)).isEqualTo(7_800_000)
    }

    @Test
    fun `damaged repeat numbers never divide by zero, overflow or loop`() {
        assertThat(MotionMath.repeatRounds(0, hold, 10_000_000)).isEqualTo(0)
        assertThat(MotionMath.repeatRounds(-5, -5, Long.MAX_VALUE)).isEqualTo(0)
        assertThat(MotionMath.repeatRounds(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE)).isAtLeast(0)
        assertThat(
            MotionMath.repeatProgress(Long.MAX_VALUE / 2, inUs, 0, Long.MAX_VALUE),
        ).isIn(
            com.google.common.collect.Range
                .closed(0f, 1f),
        )
        assertThat(MotionMath.repeatProgress(5, 0, hold, 10)).isEqualTo(1f)
        assertThat(MotionMath.repeatSpanUs(1_000, 5_000)).isEqualTo(0)
    }

    @Test
    fun `an item too short for one round plays in once, exactly as without repeat`() {
        val short = 2_000_000L
        val once = (0..40).map { start(AnimKind.SWIVEL, short * it / 40, clipUs = short) }
        val repeated = (0..40).map { start(AnimKind.SWIVEL, short * it / 40, clipUs = short, repeat = AnimRepeat(2000)) }
        assertThat(repeated).isEqualTo(once)
        // Shorter than the animation itself, too.
        val tiny = 400_000L
        assertThat(start(AnimKind.FLASH, 200_000, clipUs = tiny, repeat = AnimRepeat()))
            .isEqualTo(start(AnimKind.FLASH, 200_000, clipUs = tiny))
    }

    @Test
    fun `repeat off plays exactly as before, whatever the item's length`() {
        for (k in listOf(AnimKind.FADE_IN, AnimKind.SLIDE_IN_L, AnimKind.ZOOM_IN, AnimKind.POP, AnimKind.SWIVEL)) {
            for (t in listOf(0L, inUs / 3, inUs, 5_000_000L, 9_999_999L)) {
                val a = Anim(k, inMs)
                assertThat(MotionMath.startProgress(a, t, 10_000_000L)).isEqualTo(
                    if (t >= inUs) 1f else t.toFloat() / inUs,
                )
            }
        }
    }

    @Test
    fun `a repeating animation is in for the end animation and the transition out`() {
        val clipUs = 12_000_000L
        val withEnd =
            PictureMotion(
                clipUs,
                window,
                true,
                start = Anim(AnimKind.FADE_IN, inMs, repeat = AnimRepeat(2000)),
                end = Anim(AnimKind.FADE_OUT, 1000),
            )
        // The repeat spans 11 s; from then on the start is in, and only the fade out acts.
        for (t in listOf(11_000_000L, 11_500_000L, 11_999_000L)) {
            val f = MotionMath.frameAt(withEnd, t, aspect)
            assertThat(f.alpha).isWithin(1e-3f).of(1 - (t - 11_000_000L) / 1_000_000f)
        }
        val withOut =
            PictureMotion(
                clipUs,
                window,
                true,
                start = Anim(AnimKind.SWIVEL, inMs, repeat = AnimRepeat(2000)),
                transitionOut = TransitionPart(TransitionKind.CROSSFADE, 11_200_000, clipUs, TransitionRole.OUT, upper = false),
            )
        assertThat(MotionMath.repeatTailUs(withOut)).isEqualTo(800_000)
        assertThat(MotionMath.repeatTailUs(1000, 800)).isEqualTo(1_000_000)
        for (t in listOf(11_200_000L, 11_600_000L, 11_999_000L)) {
            assertThat(MotionMath.frameAt(withOut, t, aspect).turnY).isEqualTo(0f)
        }
        // And before that it did repeat: somewhere it was turned again after first coming in.
        val turnedLater = (inUs + 100_000 until 11_200_000L step 50_000).any { MotionMath.frameAt(withOut, it, aspect).turnY > 1f }
        assertThat(turnedLater).isTrue()
    }

    @Test
    fun `punch in never dips under its size in the frame window, where the window's edge would show`() {
        val clipped = (0..60).map { start(AnimKind.PUNCH_IN, inUs * it / 60).scale }
        assertThat(clipped.min()).isAtLeast(1f)
        val caption = NormRect(0.1, 0.8, 0.5, 0.1)
        val free = (0..60).map { start(AnimKind.PUNCH_IN, inUs * it / 60, rect = caption, clip = false).scale }
        assertThat(free.min()).isLessThan(1f)
    }

    @Test
    fun `swivel swings on its left edge, which stays where it is, while flip in turns about its middle`() {
        val f = start(AnimKind.SWIVEL, inUs / 4)
        assertThat(f.hingeX).isEqualTo(-0.5f)
        val m = MotionMath.turnMatrix(f.turnY, 0f, 2.0, 1.0, f.hingeX)
        for (v in listOf(-0.5, 0.0, 0.5)) {
            val (x, y) = MotionMath.apply(m, -1.0, v)!!
            assertThat(x).isWithin(1e-9).of(-1.0)
            assertThat(y).isWithin(1e-9).of(v)
        }
        // The far edge goes away: nearer the hinge, and shorter.
        val (xr, yr) = MotionMath.apply(m, 1.0, 0.5)!!
        assertThat(xr).isLessThan(1.0)
        assertThat(yr).isLessThan(0.5)
        assertThat(start(AnimKind.FLIP_IN, inUs / 4).hingeX).isEqualTo(0f)
        // The shader's undo takes the turned corners back, about the hinge too.
        val back = MotionMath.turnBackOnCanvas(f, window, aspect)!!
        val cx = window.x + window.w / 2
        val cy = window.y + window.h / 2
        val forward = MotionMath.turnMatrix(f.turnY, f.turnX, window.w * aspect, window.h, f.hingeX)
        for ((px, py) in listOf(window.x to window.y, window.x + window.w to window.y + window.h, 0.3 to 0.6)) {
            val (u, v) = MotionMath.apply(forward, (px - cx) * aspect, py - cy)!!
            val (qx, qy) = MotionMath.apply(back, cx + u / aspect, cy + v)!!
            assertThat(qx).isWithin(1e-9).of(px)
            assertThat(qy).isWithin(1e-9).of(py)
        }
    }

    @Test
    fun `edge-on, the turn cannot be undone and nothing is drawn`() {
        val edge = MotionFrame(turnY = 90f, alpha = 1f)
        assertThat(MotionMath.turnBackOnCanvas(edge, window, aspect)).isNull()
        assertThat(start(AnimKind.SWIVEL, 0).alpha).isEqualTo(0f)
    }

    @Test
    fun `a slide waiting out in an awkward window is hidden, and a picture partly in its window is not`() {
        // 0.7 as a Float is a hair under 0.7: the slide's offset must still count as wholly out.
        val r = NormRect(0.15, 0.1, 0.7, 0.7)
        val clipUs = 12_000_000L
        val waitOut =
            MotionMath.frameAt(
                PictureMotion(clipUs, r, true, start = Anim(AnimKind.SLIDE_IN_L, inMs, repeat = AnimRepeat(2000))),
                3_800_000,
                aspect,
            )
        assertThat(waitOut.dx).isWithin(1e-6f).of(-0.7f)
        assertThat(waitOut.hidesPicture(r)).isTrue()
        // Shrunk to 0.7 and slid 0.8 of the window: its far edge is still 0.05 inside.
        val partly = MotionFrame(scale = 0.7f, dx = 0.8f * 0.7f, clipRect = r)
        assertThat(partly.hidesPicture(r)).isFalse()
        // Pop starts near nothing: a sliver of it is still a picture, not hidden.
        val pop = MotionFrame(scale = 0.05f, dx = 0.3f, clipRect = r)
        assertThat(pop.hidesPicture(r)).isFalse()
        val gone = MotionFrame(scale = 0.05f, dx = 0.37f, clipRect = r)
        assertThat(gone.hidesPicture(r)).isTrue()
    }

    @Test
    fun `hidden is judged on each axis against its own side, at any scale, and never for a turned picture`() {
        // A wide, short window: up and down use its height, not its width.
        val r = NormRect(0.1, 0.3, 0.7, 0.4)
        assertThat(MotionFrame(dy = 0.4f, clipRect = r).hidesPicture(r)).isTrue()
        assertThat(MotionFrame(dy = 0.39f, clipRect = r).hidesPicture(r)).isFalse()
        assertThat(MotionFrame(dx = 0.69f, clipRect = r).hidesPicture(r)).isFalse()
        // Bigger than its window, it needs to go further: (1 + 1.08) / 2 of it.
        assertThat(MotionFrame(scale = 1.08f, dx = 0.72f, clipRect = r).hidesPicture(r)).isFalse()
        assertThat(MotionFrame(scale = 1.08f, dx = 0.73f, clipRect = r).hidesPicture(r)).isTrue()
        // Turned, its near edge is drawn wider than flat, so a move alone never counts as hidden.
        assertThat(MotionFrame(turnX = 30f, dy = 0.45f, clipRect = r).hidesPicture(r)).isFalse()
    }

    @Test
    fun `a picture a repeat hides is known to be hidden, so the preview keeps its video drawn`() {
        val r = NormRect(0.1, 0.1, 0.8, 0.8)
        assertThat(MotionFrame(alpha = 0f).hidesPicture(r)).isTrue()
        assertThat(MotionFrame(reveal = 0f).hidesPicture(r)).isTrue()
        assertThat(MotionFrame(dx = -0.8f, clipRect = r).hidesPicture(r)).isTrue()
        assertThat(MotionFrame(dx = -0.5f, clipRect = r).hidesPicture(r)).isFalse()
        assertThat(MotionFrame(dx = -0.9f).hidesPicture(r)).isFalse()
        assertThat(MotionFrame.STILL.hidesPicture(r)).isFalse()
        // A repeating Swivel waiting out hides it, for the whole wait.
        val clipUs = 10_400_000L
        val waitOut = start(AnimKind.SWIVEL, 4_000_000, clipUs = clipUs, repeat = AnimRepeat(2000))
        assertThat(waitOut.hidesPicture(window)).isTrue()
    }
}
