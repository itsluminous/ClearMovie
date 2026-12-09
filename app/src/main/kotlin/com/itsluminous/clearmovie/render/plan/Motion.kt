package com.itsluminous.clearmovie.render.plan

import com.itsluminous.clearmovie.domain.model.Anim
import com.itsluminous.clearmovie.domain.model.AnimKind
import com.itsluminous.clearmovie.domain.model.ArgbColor
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.TransitionKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Which side of a transition a picture is on. */
enum class TransitionRole { IN, OUT }

/**
 * One picture's part in a transition, in CLIP time: from [startUs] to
 * [endUs] of its own clip. [upper] is true when the picture is in the MAIN B
 * lane, which is drawn over lane A: the upper picture carries the mask or the
 * fade, the lower one only moves (ARCHITECTURE section 7.1).
 */
data class TransitionPart(
    val kind: TransitionKind,
    val startUs: Long,
    val endUs: Long,
    val role: TransitionRole,
    val upper: Boolean,
)

/**
 * What moves one picture over its clip (cm-effects): its START, END and
 * DURING animations and its part in the transitions into and out of it.
 * Movement is measured in [rect], the box the picture is drawn in (the frame
 * window, a picture-in-picture box, a caption box, or the whole canvas):
 * zooms are about its centre and slides travel its width or height. With
 * [clipToRect] (pictures in the frame window) nothing is drawn outside it.
 *
 * The export's shader ([com.itsluminous.clearmovie.render.media3.MotionEffect])
 * and the layered preview both draw [MotionMath.frameAt] of this, so they
 * cannot drift apart.
 */
data class PictureMotion(
    val clipDurationUs: Long,
    val rect: NormRect,
    val clipToRect: Boolean,
    val start: Anim? = null,
    val end: Anim? = null,
    val during: Anim? = null,
    val transitionIn: TransitionPart? = null,
    val transitionOut: TransitionPart? = null,
) {
    val isStill: Boolean get() = start == null && end == null && during == null && transitionIn == null && transitionOut == null
}

/** A region of the canvas that stays visible; the rest is cut away. Coordinates are canvas fractions, y down. */
sealed interface Mask {
    data object None : Mask

    /** Keeps what is past [edge] (x, or y when [vertical]) when [keepAfter], else what is before it. */
    data class Wipe(
        val vertical: Boolean,
        val edge: Float,
        val keepAfter: Boolean,
    ) : Mask

    /**
     * Keeps the inside (or the outside) of a circle at ([cx], [cy]). [radius]
     * is in canvas HEIGHTS, so the circle is round on any canvas.
     */
    data class Circle(
        val cx: Float,
        val cy: Float,
        val radius: Float,
        val inside: Boolean,
    ) : Mask
}

/**
 * How a picture is drawn at one moment: only the part [reveal] of its own
 * width from its left edge is kept; it is turned [turnY] degrees about an
 * upright line [hingeX] of its width from its centre (-0.5: its left edge,
 * a door's hinge) and [turnX] degrees about its level centre line, seen in
 * perspective ([MotionMath.turnMatrix]); scaled by [scale] about the centre
 * of its motion rect, then moved by ([dx], [dy]) canvas fractions; its
 * colour mixed [flash] of the way to white, then [tintAmount] of the way to
 * [tint]; its opacity times [alpha]; then cut to [mask] and, with
 * [clipRect], to that rect.
 */
data class MotionFrame(
    val scale: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val alpha: Float = 1f,
    val tint: ArgbColor = ArgbColor.BLACK,
    val tintAmount: Float = 0f,
    val mask: Mask = Mask.None,
    val clipRect: NormRect? = null,
    val turnY: Float = 0f,
    val turnX: Float = 0f,
    val reveal: Float = 1f,
    val flash: Float = 0f,
    val hingeX: Float = 0f,
) {
    /** Whether it is turned at all (a flat picture needs no perspective). */
    val isTurned: Boolean get() = turnY != 0f || turnX != 0f

    /**
     * Whether nothing of the picture shows: faded out, not revealed yet, or,
     * flat and with [clipRect], moved wholly out of it (a Repeat waiting out). The
     * preview still draws such a picture, faintly and at rest, so a video's
     * surface keeps taking frames.
     */
    fun hidesPicture(rect: NormRect): Boolean {
        if (alpha <= 0f || reveal <= 0f) return true
        // The bound below is for a flat picture: a turned one's near edge is drawn wider, so it is not judged.
        if (clipRect == null || isTurned) return false
        // Scaled about its centre and moved, the picture's edge is (1 + scale) / 2 of the rect away from the
        // rect's own edge when it just leaves it; a hair's tolerance for the float rounding of a slide's offset.
        val outX = kotlin.math.abs(dx) >= rect.w * (1 + scale) / 2 - HIDE_TOLERANCE
        val outY = kotlin.math.abs(dy) >= rect.h * (1 + scale) / 2 - HIDE_TOLERANCE
        return outX || outY
    }

    /**
     * The part of the motion rect that shows inside it (Ken Burns' crop),
     * in canvas fractions: the rect mapped back through the scale and move.
     */
    fun visibleCrop(rect: NormRect): NormRect {
        val cx = rect.x + rect.w / 2
        val cy = rect.y + rect.h / 2
        val w = rect.w / scale
        val h = rect.h / scale
        return NormRect(cx - dx / scale - w / 2, cy - dy / scale - h / 2, w, h)
    }

    companion object {
        val STILL = MotionFrame()

        /** A millionth of the canvas: far under a pixel, far over a Float's rounding of a slide. */
        private const val HIDE_TOLERANCE = 1e-6
    }
}

/**
 * The effect curves (ARCHITECTURE sections 7.1 and 11.10), pure, so the
 * export, the preview and the picker's tiles all draw the same thing and the
 * curves are tested on the JVM. The progress curves follow the ideas of
 * LibreCuts' preview (alpha for fades, a moving edge for wipes, a translate
 * for slides, a growing circle, scale and alpha for zoom), re-implemented.
 */
object MotionMath {
    /** Ken Burns zooms this much over the item (8%: slow enough for a 3 s photo). */
    const val KEN_BURNS_ZOOM = 0.08f

    /** The share of the room the zoom makes that Ken Burns pans across. */
    const val KEN_BURNS_PAN = 0.7f

    /** "Zoom in" (transition): the outgoing picture grows from 1 to 1.4 while it fades. */
    const val TRANSITION_ZOOM = 0.4f

    /** Start "Zoom in" and end "Zoom out" grow from, or shrink to, this size. */
    const val ANIM_ZOOM_FROM = 0.6f

    /** Pulse: a 4% breath every [PULSE_PERIOD_US]. */
    const val PULSE_AMOUNT = 0.04f
    const val PULSE_PERIOD_US = 1_200_000L

    /** Swivel turns on its left edge (a share of its width from its centre). */
    const val SWIVEL_HINGE = -0.5f

    /** Swivel and Flip in start edge-on, this many degrees from facing the viewer. */
    const val TURN_FROM = 90f

    /** The camera's distance for a turn, in lengths of the picture's longer side. */
    const val PERSPECTIVE = 2.5f

    /** A picture turned so far that it faces the viewer less than this (cosine) is too thin to draw. */
    const val EDGE_ON = 0.02f

    /** Punch in starts this much bigger and settles to its size. */
    const val PUNCH_FROM = 1.25f

    /** How far Fast slide and Punch in overshoot before they settle (the back-out curve's s). */
    const val FAST_SLIDE_BACK = 1f
    const val PUNCH_BACK = 1.70158f

    /** Smooth start and stop, symmetric, so the midpoint is exactly half way. */
    fun ease(p: Float): Float {
        val t = p.coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    private fun easeOut(p: Float): Float {
        val t = 1 - p.coerceIn(0f, 1f)
        return 1 - t * t * t
    }

    private fun easeIn(p: Float): Float {
        val t = p.coerceIn(0f, 1f)
        return t * t * t
    }

    /** Overshoots to about 110% before settling at 1 (Pop); a smaller [s] overshoots less (1: about 3.7%). */
    internal fun backOut(
        p: Float,
        s: Float = 1.70158f,
    ): Float {
        val t = p.coerceIn(0f, 1f) - 1
        return 1 + t * t * ((s + 1) * t + s)
    }

    /**
     * How far into a START animation [a] is at [clipUs] of a clip
     * [clipDurationUs] long: 0 before it, 1 once it is in. Played once, it
     * goes from 0 to 1 over its length. With Repeat it follows
     * [repeatProgress] over [repeatSpanUs] (the clip up to its END
     * animation or its transition out, so those always start from the
     * picture fully in).
     */
    fun startProgress(
        a: Anim,
        clipUs: Long,
        clipDurationUs: Long,
        tailUs: Long = 0,
    ): Float {
        val inUs = a.durationMs * US
        val r = a.repeat ?: return progress(clipUs, 0, inUs)
        return repeatProgress(clipUs, inUs, r.holdMs * US, repeatSpanUs(clipDurationUs, tailUs))
    }

    /** Where a repeating START animation has to be in for good: [tailUs] (the END animation or transition out) before the clip ends. */
    fun repeatSpanUs(
        clipDurationUs: Long,
        tailUs: Long,
    ): Long = (clipDurationUs - tailUs.coerceAtLeast(0)).coerceAtLeast(0)

    /**
     * A repeating START animation's progress at [clipUs] (cm-more-animations):
     * in over [inUs], a wait of [holdUs], back out over [inUs], a wait, in
     * again, and so on; every wait is [holdUs] exactly. As many rounds (out,
     * wait, in, wait) fit as leave a last wait in of at least [holdUs] before
     * [spanUs], and that last wait takes whatever is left over, so the span
     * always ends with the picture in, never part way through. A span too
     * short for one round plays in once, as without Repeat. Past [spanUs] it
     * stays in.
     */
    fun repeatProgress(
        clipUs: Long,
        inUs: Long,
        holdUs: Long,
        spanUs: Long,
    ): Float {
        // The same bounded numbers repeatRounds counts with, so the rounds and the cycle always agree.
        val i = inUs.coerceIn(0, MAX_REPEAT_US)
        val h = holdUs.coerceIn(0, MAX_REPEAT_US)
        if (i <= 0) return 1f
        val rounds = repeatRounds(i, h, spanUs)
        if (rounds == 0L || clipUs < i) return progress(clipUs, 0, i)
        if (clipUs >= spanUs) return 1f
        val round = 2 * h + 2 * i
        val t = clipUs - i
        val k = t / round
        if (k >= rounds) return 1f
        val r = t - k * round
        return when {
            r < h -> 1f
            r < h + i -> (1 - (r - h).toFloat() / i).coerceIn(0f, 1f)
            r < 2 * h + i -> 0f
            else -> ((r - 2 * h - i).toFloat() / i).coerceIn(0f, 1f)
        }
    }

    /**
     * How many rounds (back out, a wait, in again, a wait) a repeating
     * animation [inUs] long with waits of [holdUs] makes in [spanUs]: the
     * first way in and its wait, then each round, leaving the last wait at
     * least [holdUs]. 0 when none fit. The inputs are kept to sane bounds, so
     * a damaged value can never divide by zero or overflow.
     */
    fun repeatRounds(
        inUs: Long,
        holdUs: Long,
        spanUs: Long,
    ): Long {
        val i = inUs.coerceIn(0, MAX_REPEAT_US)
        val h = holdUs.coerceIn(0, MAX_REPEAT_US)
        val span = spanUs.coerceIn(0, Long.MAX_VALUE / 4)
        if (i <= 0) return 0
        val first = i + h
        if (span < first) return 0
        return (span - first) / (2 * i + 2 * h)
    }

    /** The shortest span in which a repeating animation [inUs] long with waits of [holdUs] comes in again once. */
    fun repeatMinimumUs(
        inUs: Long,
        holdUs: Long,
    ): Long = 3 * inUs.coerceIn(0, MAX_REPEAT_US) + 3 * holdUs.coerceIn(0, MAX_REPEAT_US)

    /** No animation or wait in a valid project comes near this; it only bounds a damaged one. */
    private const val MAX_REPEAT_US = 3_600_000_000L

    /** Falls and bounces twice before resting at 1 (Bounce). */
    internal fun bounceOut(p: Float): Float {
        val t = p.coerceIn(0f, 1f)
        val n = 7.5625f
        val d = 2.75f
        return when {
            t < 1 / d -> n * t * t
            t < 2 / d -> (t - 1.5f / d).let { n * it * it + 0.75f }
            t < 2.5 / d -> (t - 2.25f / d).let { n * it * it + 0.9375f }
            else -> (t - 2.625f / d).let { n * it * it + 0.984375f }
        }
    }

    private fun progress(
        clipUs: Long,
        fromUs: Long,
        toUs: Long,
    ): Float = if (toUs <= fromUs) (if (clipUs >= toUs) 1f else 0f) else ((clipUs - fromUs).toFloat() / (toUs - fromUs)).coerceIn(0f, 1f)

    /**
     * What a repeating START animation of [m] waits in for at the end of its
     * clip: its END animation or its transition out, whichever is longer.
     */
    fun repeatTailUs(m: PictureMotion): Long =
        maxOf(m.end?.let { it.durationMs * US } ?: 0, m.transitionOut?.let { m.clipDurationUs - it.startUs } ?: 0, 0)

    /** The same for an item [endAnimMs] and [overlapOutMs] (its END animation's length and its transition out's), as the editor sees it. */
    fun repeatTailUs(
        endAnimMs: Long,
        overlapOutMs: Long,
    ): Long = maxOf(endAnimMs, overlapOutMs, 0) * US

    /** The Ken Burns pan direction for [seed]: one of four diagonals. */
    fun panDirection(seed: Int): Pair<Float, Float> =
        when (Math.floorMod(seed, 4)) {
            0 -> 1f to 1f
            1 -> -1f to 1f
            2 -> 1f to -1f
            else -> -1f to -1f
        }

    /** The motion [m] at [clipUs] of its clip, on a canvas [aspect] wide per unit of height. */
    fun frameAt(
        m: PictureMotion,
        clipUs: Long,
        aspect: Double,
    ): MotionFrame {
        if (m.isStill) return MotionFrame(clipRect = m.rect.takeIf { m.clipToRect })
        val r = m.rect
        // How far a slide travels: across the rect when it is clipped to it, else until it is off the canvas.
        val leftOff = if (m.clipToRect) r.w.toFloat() else (r.x + r.w).toFloat()
        val rightOff = if (m.clipToRect) r.w.toFloat() else (1 - r.x).toFloat()
        val upOff = if (m.clipToRect) r.h.toFloat() else (r.y + r.h).toFloat()
        val downOff = if (m.clipToRect) r.h.toFloat() else (1 - r.y).toFloat()

        // The animations: scale sA about the centre, then move by (ax, ay).
        var sA = 1f
        var ax = 0f
        var ay = 0f
        var alpha = 1f
        m.during?.let { a ->
            val t = progress(clipUs, 0, m.clipDurationUs)
            when (a.kind) {
                AnimKind.KEN_BURNS_IN, AnimKind.KEN_BURNS_OUT -> {
                    val grow = if (a.kind == AnimKind.KEN_BURNS_IN) t else 1 - t
                    sA = 1 + KEN_BURNS_ZOOM * grow
                    val (px, py) = panDirection(a.seed)
                    // Never further than the zoom leaves room for, so the picture always covers its window.
                    val room = (sA - 1) / 2 * KEN_BURNS_PAN
                    val drift = 2 * t - 1
                    ax = px * room * r.w.toFloat() * drift
                    ay = py * room * r.h.toFloat() * drift
                }

                AnimKind.PULSE -> {
                    sA = 1 + PULSE_AMOUNT * sin(2 * PI * clipUs / PULSE_PERIOD_US).toFloat().let { (it + 1) / 2 }
                }

                else -> {
                    Unit
                }
            }
        }
        var turnY = 0f
        var turnX = 0f
        var hingeX = 0f
        var reveal = 1f
        var flash = 0f
        m.start?.let { a ->
            val p = startProgress(a, clipUs, m.clipDurationUs, repeatTailUs(m))
            when (a.kind) {
                AnimKind.FADE_IN -> {
                    alpha *= p
                }

                AnimKind.SLIDE_IN_L -> {
                    ax -= leftOff * (1 - easeOut(p))
                }

                AnimKind.SLIDE_IN_R -> {
                    ax += rightOff * (1 - easeOut(p))
                }

                AnimKind.SLIDE_IN_B -> {
                    ay += downOff * (1 - easeOut(p))
                }

                AnimKind.ZOOM_IN -> {
                    sA *= ANIM_ZOOM_FROM + (1 - ANIM_ZOOM_FROM) * easeOut(p)
                    alpha *= p
                }

                AnimKind.POP -> {
                    sA *= backOut(p)
                    alpha *= (p * 3).coerceAtMost(1f)
                }

                AnimKind.BOUNCE -> {
                    ay -= upOff * (1 - bounceOut(p))
                }

                AnimKind.SWIVEL -> {
                    // Swings in like a door on its left edge.
                    turnY = TURN_FROM * (1 - easeOut(p))
                    hingeX = SWIVEL_HINGE
                }

                AnimKind.FLIP_IN -> {
                    // Turned on its level line, its top edge nearer the viewer, it tips down flat to face them.
                    turnX = TURN_FROM * (1 - easeOut(p))
                }

                AnimKind.FAST_SLIDE -> {
                    ax -= leftOff * (1 - backOut(p, FAST_SLIDE_BACK))
                }

                AnimKind.PUNCH_IN -> {
                    // Settles with a small dip under its size, except in the frame window, where a dip would show its edge.
                    val k = if (m.clipToRect) easeOut(p) else backOut(p, PUNCH_BACK)
                    sA *= PUNCH_FROM - (PUNCH_FROM - 1) * k
                    alpha *= (p * 4).coerceAtMost(1f)
                }

                AnimKind.REVEAL -> {
                    reveal = ease(p)
                }

                AnimKind.FLASH -> {
                    // Comes in white in the first fifth, then the white clears to the picture.
                    alpha *= (p * 5).coerceAtMost(1f)
                    flash = (1 - p).let { it * it }
                }

                else -> {
                    Unit
                }
            }
        }
        m.end?.let { a ->
            val len = a.durationMs * US
            val p = progress(clipUs, m.clipDurationUs - len, m.clipDurationUs)
            when (a.kind) {
                AnimKind.FADE_OUT -> {
                    alpha *= 1 - p
                }

                AnimKind.SLIDE_OUT_L -> {
                    ax -= leftOff * easeIn(p)
                }

                AnimKind.SLIDE_OUT_R -> {
                    ax += rightOff * easeIn(p)
                }

                AnimKind.SLIDE_OUT_B -> {
                    ay += downOff * easeIn(p)
                }

                AnimKind.ZOOM_OUT -> {
                    sA *= 1 - (1 - ANIM_ZOOM_FROM) * easeIn(p)
                    alpha *= 1 - p
                }

                else -> {
                    Unit
                }
            }
        }

        // The transitions: scale sT about the centre and move (tx, ty), outside the animations.
        var sT = 1f
        var tx = 0f
        var ty = 0f
        var tint = ArgbColor.BLACK
        var tintAmount = 0f
        var mask: Mask = Mask.None
        for (part in listOfNotNull(m.transitionIn, m.transitionOut)) {
            val p = progress(clipUs, part.startUs, part.endUs)
            if (clipUs < part.startUs || clipUs > part.endUs) continue
            val e = ease(p)
            val incoming = part.role == TransitionRole.IN
            when (part.kind) {
                TransitionKind.NONE -> {
                    Unit
                }

                TransitionKind.CROSSFADE -> {
                    if (part.upper) alpha *= if (incoming) p else 1 - p
                }

                TransitionKind.FADE_BLACK, TransitionKind.FADE_WHITE -> {
                    tint = if (part.kind == TransitionKind.FADE_BLACK) ArgbColor.BLACK else ArgbColor.WHITE
                    // The outgoing picture turns to the colour in the first half, the incoming one comes out of it in the second.
                    tintAmount = if (incoming) (2 - 2 * p).coerceIn(0f, 1f) else (2 * p).coerceIn(0f, 1f)
                    if (part.upper) alpha *= if (incoming == (p >= 0.5f)) 1f else 0f
                }

                TransitionKind.WIPE_LEFT, TransitionKind.WIPE_RIGHT, TransitionKind.WIPE_UP, TransitionKind.WIPE_DOWN -> {
                    if (part.upper) mask = wipe(part.kind, r, e, incoming)
                }

                TransitionKind.SLIDE_LEFT -> {
                    tx += if (incoming) r.w.toFloat() * (1 - e) else -r.w.toFloat() * e
                }

                TransitionKind.SLIDE_RIGHT -> {
                    tx += if (incoming) -r.w.toFloat() * (1 - e) else r.w.toFloat() * e
                }

                TransitionKind.SLIDE_UP -> {
                    ty += if (incoming) r.h.toFloat() * (1 - e) else -r.h.toFloat() * e
                }

                TransitionKind.SLIDE_DOWN -> {
                    ty += if (incoming) -r.h.toFloat() * (1 - e) else r.h.toFloat() * e
                }

                TransitionKind.CIRCLE -> {
                    if (part.upper) {
                        val full = cornerDistance(r, aspect)
                        mask = Mask.Circle((r.x + r.w / 2).toFloat(), (r.y + r.h / 2).toFloat(), full * e, inside = incoming)
                    }
                }

                TransitionKind.ZOOM_IN -> {
                    if (!incoming) sT *= 1 + TRANSITION_ZOOM * p
                    if (part.upper) alpha *= if (incoming) p else 1 - p
                }
            }
        }
        // Turned edge-on, a picture is a line: nothing is drawn.
        val facing = abs(cos(Math.toRadians(turnY.toDouble())) * cos(Math.toRadians(turnX.toDouble()))).toFloat()
        if (facing < EDGE_ON) alpha = 0f
        return MotionFrame(
            scale = sT * sA,
            dx = tx + sT * ax,
            dy = ty + sT * ay,
            alpha = alpha.coerceIn(0f, 1f),
            tint = tint,
            tintAmount = tintAmount,
            mask = mask,
            clipRect = r.takeIf { m.clipToRect },
            turnY = turnY,
            turnX = turnX,
            reveal = reveal.coerceIn(0f, 1f),
            flash = flash.coerceIn(0f, 1f),
            // A hinge only means something while it is turned, so a picture at rest is MotionFrame.STILL.
            hingeX = if (turnY != 0f) hingeX else 0f,
        )
    }

    /**
     * The perspective turn of a picture [width] x [height] (in one unit, the
     * same across and down) turned [turnY] degrees about an upright line
     * [hingeX] of its width from its centre, then [turnX] degrees about its
     * level centre line, seen by a camera [PERSPECTIVE] times its longer side
     * away from the hinge: a 3 x 3 matrix, row by row, that takes a point
     * (u, v) of the flat picture, from its centre, to where it shows,
     * (m0 u + m1 v + m2, m3 u + m4 v + m5) / (m6 u + m7 v + m8). The camera
     * is far enough that no part of the picture ever passes behind it, so
     * the divisor stays positive.
     */
    fun turnMatrix(
        turnY: Float,
        turnX: Float,
        width: Double,
        height: Double,
        hingeX: Float = 0f,
    ): DoubleArray {
        val d = PERSPECTIVE * maxOf(width, height, 1e-6)
        val ry = Math.toRadians(turnY.toDouble())
        val rx = Math.toRadians(turnX.toDouble())
        val cy = cos(ry)
        val sy = sin(ry)
        val cx = cos(rx)
        val sx = sin(rx)
        // About the upright line: (u cy, v, u sy); then about the level one: y = v cx - z sx, z = v sx + z cx.
        val m = doubleArrayOf(cy, 0.0, 0.0, -sy * sx, cx, 0.0, sy * cx / d, sx / d, 1.0)
        val h = (hingeX.coerceIn(-0.5f, 0.5f) * width)
        if (h == 0.0) return m
        // About the hinge: moved there, turned, moved back.
        return multiply(multiply(translation(h, 0.0), m), translation(-h, 0.0))
    }

    /**
     * [f]'s turn on a box [width] x [height] pixels, about its centre, in the
     * box's own pixels (row by row, as [turnMatrix]): what the preview and the
     * picker's tiles draw with. Null when it is not turned.
     */
    fun turnOnBox(
        f: MotionFrame,
        width: Float,
        height: Float,
    ): DoubleArray? {
        if (!f.isTurned) return null
        val cx = width / 2.0
        val cy = height / 2.0
        val m = turnMatrix(f.turnY, f.turnX, width.toDouble(), height.toDouble(), f.hingeX)
        // T(c) * M * T(-c)
        return multiply(multiply(translation(cx, cy), m), translation(-cx, -cy))
    }

    /**
     * [f]'s turn undone on the canvas, for the export's shader: a 3 x 3
     * matrix, row by row, that takes a canvas point (fractions, y down) back
     * to the point of the flat picture that shows there, turned about the
     * centre of [rect] on a canvas [aspect] wide per unit of height. The
     * identity when it is not turned; null when it is edge-on, where nothing
     * is to be drawn.
     */
    fun turnBackOnCanvas(
        f: MotionFrame,
        rect: NormRect,
        aspect: Double,
    ): DoubleArray? {
        if (!f.isTurned) return IDENTITY.copyOf()
        val m = turnMatrix(f.turnY, f.turnX, rect.w * aspect, rect.h, f.hingeX)
        val back = invert(m) ?: return null
        val cx = rect.x + rect.w / 2
        val cy = rect.y + rect.h / 2
        // Canvas fractions to units from the centre: S * T(-c); and back: T(c) * S^-1.
        val toUnits = multiply(scaling(aspect), translation(-cx, -cy))
        val fromUnits = multiply(translation(cx, cy), scaling(1 / aspect))
        return multiply(multiply(fromUnits, back), toUnits)
    }

    /** Where 3 x 3 matrix [m] (row by row) takes the point ([x], [y]); null when it goes to infinity. */
    fun apply(
        m: DoubleArray,
        x: Double,
        y: Double,
    ): Pair<Double, Double>? {
        val w = m[6] * x + m[7] * y + m[8]
        if (abs(w) < 1e-12) return null
        return (m[0] * x + m[1] * y + m[2]) / w to (m[3] * x + m[4] * y + m[5]) / w
    }

    private val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)

    private fun translation(
        x: Double,
        y: Double,
    ) = doubleArrayOf(1.0, 0.0, x, 0.0, 1.0, y, 0.0, 0.0, 1.0)

    private fun scaling(x: Double) = doubleArrayOf(x, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)

    private fun multiply(
        a: DoubleArray,
        b: DoubleArray,
    ): DoubleArray =
        DoubleArray(9) { i ->
            val row = i / 3
            val col = i % 3
            a[row * 3] * b[col] + a[row * 3 + 1] * b[3 + col] + a[row * 3 + 2] * b[6 + col]
        }

    /** The inverse of 3 x 3 matrix [m] (row by row), or null when it has none. */
    internal fun invert(m: DoubleArray): DoubleArray? {
        val c00 = m[4] * m[8] - m[5] * m[7]
        val c01 = m[5] * m[6] - m[3] * m[8]
        val c02 = m[3] * m[7] - m[4] * m[6]
        val det = m[0] * c00 + m[1] * c01 + m[2] * c02
        if (abs(det) < 1e-12) return null
        val inv = 1 / det
        return doubleArrayOf(
            c00 * inv,
            (m[2] * m[7] - m[1] * m[8]) * inv,
            (m[1] * m[5] - m[2] * m[4]) * inv,
            c01 * inv,
            (m[0] * m[8] - m[2] * m[6]) * inv,
            (m[2] * m[3] - m[0] * m[5]) * inv,
            c02 * inv,
            (m[1] * m[6] - m[0] * m[7]) * inv,
            (m[0] * m[4] - m[1] * m[3]) * inv,
        )
    }

    /** The distance from the centre of [r] to a corner, in canvas heights. */
    fun cornerDistance(
        r: NormRect,
        aspect: Double,
    ): Float {
        val hw = r.w * aspect / 2
        val hh = r.h / 2
        return sqrt(hw * hw + hh * hh).toFloat()
    }

    /**
     * The wipe edge at eased progress [e]: the incoming picture shows on the
     * side the wipe comes from ("Wipe left" sweeps from the right edge to the
     * left one).
     */
    private fun wipe(
        kind: TransitionKind,
        r: NormRect,
        e: Float,
        incoming: Boolean,
    ): Mask.Wipe {
        val (vertical, edge, inAfter) =
            when (kind) {
                TransitionKind.WIPE_LEFT -> Triple(false, r.x + r.w * (1 - e), true)
                TransitionKind.WIPE_RIGHT -> Triple(false, r.x + r.w * e, false)
                TransitionKind.WIPE_UP -> Triple(true, r.y + r.h * (1 - e), true)
                else -> Triple(true, r.y + r.h * e, false)
            }
        return Mask.Wipe(vertical, edge.toFloat(), keepAfter = if (incoming) inAfter else !inAfter)
    }

    private const val US = 1000L
}
