package com.itsluminous.clearmovie.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The shape a picture in picture is cut to (cm-pip-shapes): today's
 * rectangle, a circle, or a soft cloud. The picture fills its box (by its
 * Fill or fit), and the shape cuts the box; its white border follows the
 * shape.
 */
@Serializable
enum class PipShape {
    @SerialName("rectangle")
    RECTANGLE,

    @SerialName("circle")
    CIRCLE,

    @SerialName("cloud")
    CLOUD,
}

/** Which way a rectangle picture in picture is held (cm-pip-shapes), whatever the video's own shape. */
@Serializable
enum class PipOrientation {
    @SerialName("landscape")
    LANDSCAPE,

    @SerialName("portrait")
    PORTRAIT,
}

/**
 * The edge of a shaped picture in picture (cm-pip-shapes), in pixels of its
 * box (origin top-left, y down): a closed run of lines and circle arcs from
 * ([startX], [startY]). The preview clips to it and the export masks with
 * it, both from this one outline, so they cut the same edge; the border is
 * the outline widened by the border's width.
 */
data class PipOutline(
    val startX: Double,
    val startY: Double,
    val pieces: List<Piece>,
) {
    /** One piece of the outline, from where the last one ended. */
    sealed interface Piece {
        /** A straight line to ([x], [y]). */
        data class Line(
            val x: Double,
            val y: Double,
        ) : Piece

        /**
         * Part of the circle at ([cx], [cy]) of radius [r], from [startDeg] for [sweepDeg] (degrees, y down,
         * so a positive sweep turns clockwise on the screen, as Android's and Compose's `arcTo` take it).
         */
        data class Arc(
            val cx: Double,
            val cy: Double,
            val r: Double,
            val startDeg: Double,
            val sweepDeg: Double,
        ) : Piece
    }

    /** The outline as points, every arc cut into steps of at most [stepDeg] degrees (for tests and hit checks). */
    fun points(stepDeg: Double = 2.0): List<Pair<Double, Double>> {
        val out = mutableListOf(startX to startY)
        for (piece in pieces) {
            when (piece) {
                is Piece.Line -> {
                    out += piece.x to piece.y
                }

                is Piece.Arc -> {
                    val steps = max(1, ceil(kotlin.math.abs(piece.sweepDeg) / stepDeg).toInt())
                    for (k in 1..steps) {
                        val a = (piece.startDeg + piece.sweepDeg * k / steps) * PI / 180
                        out += piece.cx + piece.r * cos(a) to piece.cy + piece.r * sin(a)
                    }
                }
            }
        }
        return out
    }

    /** Whether ([x], [y]) is inside the outline (even-odd, on [points]). */
    fun contains(
        x: Double,
        y: Double,
    ): Boolean {
        val p = points()
        var inside = false
        var j = p.size - 1
        for (i in p.indices) {
            val (xi, yi) = p[i]
            val (xj, yj) = p[j]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    companion object {
        /** The outline of [shape] in a [w] x [h] pixel box, or null for the rectangle, which is its box. */
        fun of(
            shape: PipShape,
            w: Double,
            h: Double,
        ): PipOutline? {
            require(w > 0 && h > 0) { "A shape needs a box" }
            return when (shape) {
                PipShape.RECTANGLE -> null
                PipShape.CIRCLE -> circle(w, h)
                PipShape.CLOUD -> cloud(w, h)
            }
        }

        /** The largest circle in the box, in its middle (its box is square, so it fills it). */
        private fun circle(
            w: Double,
            h: Double,
        ): PipOutline {
            val r = min(w, h) / 2
            val cx = w / 2
            val cy = h / 2
            return PipOutline(cx + r, cy, listOf(Piece.Arc(cx, cy, r, 0.0, 180.0), Piece.Arc(cx, cy, r, 180.0, 180.0)))
        }

        /**
         * A cloud's top: five domes, left to right, as (where the middle is, a share of the box's width; how far
         * down it is, a share of the box's height; its radius, a share of the height). The first and the last
         * touch the box's sides and the middle one its top. Calm and nearly even, with no small bumps, so it
         * reads as a cloud rather than a cartoon.
         */
        private val DOMES =
            listOf(
                Triple(0.0, 0.64, 0.24),
                Triple(0.27, 0.46, 0.30),
                Triple(0.50, 0.40, 0.40),
                Triple(0.74, 0.50, 0.30),
                Triple(1.0, 0.64, 0.22),
            )

        /** The round valleys between the domes, left to right (shares of the height): softer at the shoulders. */
        private val VALLEYS = listOf(0.12, 0.07, 0.07, 0.12)

        /** The radius of the flat bottom's corners, a share of the height. */
        private const val BOTTOM_CORNER = 0.14

        /**
         * A soft cloud filling a [w] x [h] box (made for a wide box): a flat bottom with round corners, straight
         * sides up to the end domes, and five domes along the top joined by round valleys.
         */
        private fun cloud(
            w: Double,
            h: Double,
        ): PipOutline {
            val s = min(w, h)
            val domes =
                DOMES.mapIndexed { i, (share, down, radius) ->
                    val r = radius * s
                    val cx =
                        when (i) {
                            0 -> r
                            DOMES.lastIndex -> w - r
                            else -> share * w
                        }
                    Triple(cx, down * s, r)
                }
            val rc = BOTTOM_CORNER * s
            val pieces = mutableListOf<Piece>()
            pieces += Piece.Arc(rc, h - rc, rc, 90.0, 90.0)
            pieces += Piece.Line(0.0, domes.first().second)
            var angle = 180.0
            for (i in 0 until domes.lastIndex) {
                val (x1, y1, r1) = domes[i]
                val (x2, y2, r2) = domes[i + 1]
                val f = VALLEYS[i] * s
                val (fx, fy) = above(x1, y1, r1 + f, x2, y2, r2 + f)
                val t1 = degrees(atan2(fy - y1, fx - x1)).upFrom(angle)
                pieces += Piece.Arc(x1, y1, r1, angle, t1 - angle)
                val b0 = degrees(atan2(y1 - fy, x1 - fx))
                val b1 = degrees(atan2(y2 - fy, x2 - fx)).downFrom(b0)
                pieces += Piece.Arc(fx, fy, f, b0, b1 - b0)
                angle = degrees(atan2(fy - y2, fx - x2))
            }
            val (xk, yk, rk) = domes.last()
            // On along the last dome to its right-most point, where the right side starts.
            pieces += Piece.Arc(xk, yk, rk, angle, 0.0.upFrom(angle) - angle)
            pieces += Piece.Line(w, h - rc)
            pieces += Piece.Arc(w - rc, h - rc, rc, 0.0, 90.0)
            pieces += Piece.Line(rc, h)
            return PipOutline(rc, h, pieces)
        }

        /** The upper (smaller y) of the two points [r1] from ([x1], [y1]) and [r2] from ([x2], [y2]). */
        private fun above(
            x1: Double,
            y1: Double,
            r1: Double,
            x2: Double,
            y2: Double,
            r2: Double,
        ): Pair<Double, Double> {
            val dx = x2 - x1
            val dy = y2 - y1
            val d = hypot(dx, dy)
            val a = (r1 * r1 - r2 * r2 + d * d) / (2 * d)
            val k = sqrt(max(r1 * r1 - a * a, 0.0))
            val mx = x1 + a * dx / d
            val my = y1 + a * dy / d
            val p = mx + k * dy / d to my - k * dx / d
            val q = mx - k * dy / d to my + k * dx / d
            return if (p.second < q.second) p else q
        }

        private fun degrees(radians: Double) = radians * 180 / PI

        /** This angle plus whole turns, so it is at least [from]. */
        private fun Double.upFrom(from: Double): Double {
            var a = this
            while (a < from) a += 360.0
            return a
        }

        /** This angle less whole turns, so it is at most [from]. */
        private fun Double.downFrom(from: Double): Double {
            var a = this
            while (a > from) a -= 360.0
            return a
        }
    }
}
