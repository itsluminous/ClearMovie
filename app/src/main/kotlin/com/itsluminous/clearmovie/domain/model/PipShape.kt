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

        /** How many equal puffs a cloud has, all the way round. */
        private const val PUFFS = 8

        /** A puff's radius, as a share of the box's short side. */
        private const val PUFF = 0.30

        /** The round valley between two puffs, as a share of the box's short side: it keeps the border smooth there. */
        private const val VALLEY = 0.06

        /** Points along the ellipse the puffs' middles lie on, for spacing them evenly by length. */
        private const val ELLIPSE_STEPS = 720

        /**
         * A soft cloud filling a [w] x [h] box (made for a wide box): [PUFFS] equal round puffs all the way round,
         * their middles evenly spaced along an ellipse inset from the box by a puff's radius, so the outermost puffs
         * touch each side, each joined to the next by a round valley. Even all round, so it reads as a calm cloud
         * rather than a cartoon.
         */
        private fun cloud(
            w: Double,
            h: Double,
        ): PipOutline {
            val s = min(w, h)
            val r = PUFF * s
            val f = VALLEY * s
            val centres = evenlyOnEllipse(w / 2, h / 2, w / 2 - r, h / 2 - r, PUFFS)
            val mid = w / 2 to h / 2
            // The valley after each puff: its round's middle, outside the shape, as far from the middle as it can be.
            val valleys = centres.indices.map { i -> outer(centres[i], centres[(i + 1) % centres.size], r + f, mid) }
            val pieces = mutableListOf<Piece>()
            var startX = 0.0
            var startY = 0.0
            for (i in centres.indices) {
                val (cx, cy) = centres[i]
                val (inX, inY) = valleys[(i + centres.size - 1) % centres.size]
                val (outX, outY) = valleys[i]
                val a0 = degrees(atan2(inY - cy, inX - cx))
                val a1 = degrees(atan2(outY - cy, outX - cx)).upFrom(a0)
                if (i == 0) {
                    startX = cx + r * cos(a0 * PI / 180)
                    startY = cy + r * sin(a0 * PI / 180)
                }
                pieces += Piece.Arc(cx, cy, r, a0, a1 - a0)
                val (nx, ny) = centres[(i + 1) % centres.size]
                val b0 = degrees(atan2(cy - outY, cx - outX))
                val b1 = degrees(atan2(ny - outY, nx - outX)).downFrom(b0)
                pieces += Piece.Arc(outX, outY, f, b0, b1 - b0)
            }
            return PipOutline(startX, startY, pieces)
        }

        /** [n] points evenly spaced by length round the ellipse at ([cx], [cy]) with half-axes [a] and [b], from its right end, clockwise on the screen. */
        private fun evenlyOnEllipse(
            cx: Double,
            cy: Double,
            a: Double,
            b: Double,
            n: Int,
        ): List<Pair<Double, Double>> {
            val at = { t: Double -> cx + a * cos(t) to cy + b * sin(t) }
            val lengths = DoubleArray(ELLIPSE_STEPS + 1)
            var last = at(0.0)
            for (k in 1..ELLIPSE_STEPS) {
                val p = at(2 * PI * k / ELLIPSE_STEPS)
                lengths[k] = lengths[k - 1] + hypot(p.first - last.first, p.second - last.second)
                last = p
            }
            val total = lengths[ELLIPSE_STEPS]
            var k = 0
            return (0 until n).map { i ->
                val want = total * i / n
                while (lengths[k + 1] < want) k++
                // Between the two steps, by length.
                val part = if (lengths[k + 1] > lengths[k]) (want - lengths[k]) / (lengths[k + 1] - lengths[k]) else 0.0
                at(2 * PI * (k + part) / ELLIPSE_STEPS)
            }
        }

        /** Of the two points [r] from both [c1] and [c2], the one farther from [mid]. */
        private fun outer(
            c1: Pair<Double, Double>,
            c2: Pair<Double, Double>,
            r: Double,
            mid: Pair<Double, Double>,
        ): Pair<Double, Double> {
            val (x1, y1) = c1
            val (x2, y2) = c2
            val dx = x2 - x1
            val dy = y2 - y1
            val d = hypot(dx, dy)
            val k = sqrt(max(r * r - d * d / 4, 0.0))
            val mx = x1 + dx / 2
            val my = y1 + dy / 2
            val p = mx + k * dy / d to my - k * dx / d
            val q = mx - k * dy / d to my + k * dx / d
            val far = { o: Pair<Double, Double> -> hypot(o.first - mid.first, o.second - mid.second) }
            return if (far(p) >= far(q)) p else q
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
