package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Picture-in-picture shapes (cm-pip-shapes): each shape's box, and the outline the preview and the export cut. */
class PipShapeTest {
    private val landscapeCanvas = 16.0 / 9.0
    private val full = NormRect.FULL

    /** A box's size in pixels of a canvas one unit high. */
    private fun px(
        size: Pair<Double, Double>,
        canvasAspect: Double,
    ) = size.first * canvasAspect to size.second

    @Test
    fun `the landscape rectangle is sized exactly as before`() {
        for (canvas in listOf(16.0 / 9.0, 9.0 / 16.0, 1.0)) {
            for (scale in listOf(0.15, 0.35, 0.6, 0.9)) {
                val room = NormRect(0.1, 0.2, 0.7, 0.5)
                val w = room.w * scale
                val h = (w * canvas * 9.0 / 16.0).coerceAtMost(room.h)
                assertThat(PipPlacement(scale = scale).sizeIn(room, canvas)).isEqualTo(w to h)
            }
        }
    }

    @Test
    fun `every other shape has the landscape box's area at its own aspect`() {
        for (canvas in listOf(16.0 / 9.0, 9.0 / 16.0, 1.0)) {
            val landscape = px(PipPlacement(scale = 0.35).sizeIn(full, canvas), canvas)
            val area = landscape.first * landscape.second
            for ((shape, orientation, aspect) in listOf(
                Triple(PipShape.RECTANGLE, PipOrientation.PORTRAIT, 9.0 / 16.0),
                Triple(PipShape.CIRCLE, PipOrientation.LANDSCAPE, 1.0),
                Triple(PipShape.CLOUD, PipOrientation.PORTRAIT, 5.0 / 4.0),
            )) {
                val (w, h) = px(PipPlacement(scale = 0.35, shape = shape, orientation = orientation).sizeIn(full, canvas), canvas)
                assertWithMessage("$shape $orientation on $canvas").that(w / h).isWithin(1e-9).of(aspect)
                assertWithMessage("$shape $orientation on $canvas").that(w * h).isWithin(1e-9).of(area)
            }
        }
        // Portrait is the landscape box turned upright.
        val land = px(PipPlacement(scale = 0.35).sizeIn(full, landscapeCanvas), landscapeCanvas)
        val upright = px(PipPlacement(scale = 0.35, orientation = PipOrientation.PORTRAIT).sizeIn(full, landscapeCanvas), landscapeCanvas)
        assertThat(upright.first).isWithin(1e-9).of(land.second)
        assertThat(upright.second).isWithin(1e-9).of(land.first)
    }

    @Test
    fun `a shape too big for its room is made smaller as a whole, so a circle stays round`() {
        val room = NormRect(0.0, 0.3, 1.0, 0.4)
        for (shape in PipShape.entries) {
            for (orientation in PipOrientation.entries) {
                val pip = PipPlacement(scale = PipPlacement.MAX_SCALE, shape = shape, orientation = orientation)
                val (w, h) = pip.sizeIn(room, landscapeCanvas)
                assertThat(w).isAtMost(room.w + 1e-12)
                assertThat(h).isAtMost(room.h + 1e-12)
                if (!pip.isLandscapeBox) assertThat(w * landscapeCanvas / h).isWithin(1e-9).of(pip.boxAspect)
            }
        }
    }

    @Test
    fun `every shape's box stays inside its room, in each corner and wherever it was dragged`() {
        val rooms = listOf(full, NormRect(0.1, 0.1, 0.5, 0.8), NormRect(0.05, 0.4, 0.9, 0.3))
        for (canvas in listOf(16.0 / 9.0, 9.0 / 16.0, 1.0)) {
            for (room in rooms) {
                for (shape in PipShape.entries) {
                    for (orientation in PipOrientation.entries) {
                        for (scale in listOf(PipPlacement.MIN_SCALE, 0.5, PipPlacement.MAX_SCALE)) {
                            val spots = listOf(null, Spot(0.0, 0.0), Spot(1.0, 1.0), Spot.CENTRE)
                            for (corner in Corner.entries) {
                                for (spot in spots) {
                                    val r = PipPlacement(corner, scale, spot, shape = shape, orientation = orientation).rectIn(room, canvas)
                                    val what = "$shape $orientation $scale $corner $spot in $room on $canvas"
                                    assertWithMessage(what).that(r.x).isAtLeast(room.x - 1e-9)
                                    assertWithMessage(what).that(r.y).isAtLeast(room.y - 1e-9)
                                    assertWithMessage(what).that(r.x + r.w).isAtMost(room.x + room.w + 1e-9)
                                    assertWithMessage(what).that(r.y + r.h).isAtMost(room.y + room.h + 1e-9)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `the rectangle has no outline, it is its box`() {
        assertThat(PipOutline.of(PipShape.RECTANGLE, 320.0, 180.0)).isNull()
    }

    @Test
    fun `the circle is the largest circle in its box`() {
        val o = PipOutline.of(PipShape.CIRCLE, 200.0, 200.0)!!
        assertThat(o.contains(100.0, 100.0)).isTrue()
        assertThat(o.contains(100.0, 2.0)).isTrue()
        assertThat(o.contains(198.0, 100.0)).isTrue()
        // The box's corners are cut away.
        for ((x, y) in listOf(5.0 to 5.0, 195.0 to 5.0, 5.0 to 195.0, 195.0 to 195.0)) assertThat(o.contains(x, y)).isFalse()
        for ((x, y) in o.points()) assertThat(abs(kotlin.math.hypot(x - 100, y - 100) - 100)).isLessThan(1e-9)
    }

    @Test
    fun `the cloud fills its box, touching every side, with even puffs all the way round`() {
        for ((w, h) in listOf(225.0 to 180.0, 1215.0 to 972.0, 67.5 to 54.0)) {
            val o = PipOutline.of(PipShape.CLOUD, w, h)!!
            val p = o.points(0.5)
            assertThat(p.minOf { it.first }).isWithin(w * 0.002).of(0.0)
            assertThat(p.maxOf { it.first }).isWithin(w * 0.002).of(w)
            assertThat(p.minOf { it.second }).isWithin(h * 0.01).of(0.0)
            assertThat(p.maxOf { it.second }).isWithin(h * 0.01).of(h)
            for ((x, y) in p) {
                assertThat(x).isIn(
                    com.google.common.collect.Range
                        .closed(-1e-6, w + 1e-6),
                )
                assertThat(y).isIn(
                    com.google.common.collect.Range
                        .closed(-1e-6, h + 1e-6),
                )
            }
            assertThat(o.contains(w / 2, h / 2)).isTrue()
            // All four corners are cut away: curves on every side, the bottom as well as the top.
            for ((x, y) in listOf(0.02 to 0.05, 0.98 to 0.05, 0.02 to 0.95, 0.98 to 0.95)) assertThat(o.contains(w * x, h * y)).isFalse()
            // Eight equal puffs, mirrored top to bottom and left to right.
            val puffs = o.pieces.filterIsInstance<PipOutline.Piece.Arc>().filter { it.sweepDeg > 0 }
            assertThat(puffs).hasSize(8)
            assertThat(puffs.map { it.r }.distinct().size).isEqualTo(1)
            for ((x, y) in listOf(0.3 to 0.1, 0.1 to 0.4, 0.6 to 0.85, 0.85 to 0.3)) {
                for ((mx, my) in listOf(x to y, 1 - x to y, x to 1 - y)) {
                    assertWithMessage("($x, $y) against ($mx, $my) at $w x $h").that(o.contains(w * mx, h * my)).isEqualTo(
                        o.contains(
                            w * x,
                            h * y,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun `the cloud's outline is one unbroken, smooth line`() {
        val o = PipOutline.of(PipShape.CLOUD, 225.0, 180.0)!!
        var x = o.startX
        var y = o.startY
        var heading: Double? = null
        for (piece in o.pieces) {
            val (sx, sy, startHeading, endHeading, ex, ey) =
                when (piece) {
                    is PipOutline.Piece.Line -> {
                        val a = kotlin.math.atan2(piece.y - y, piece.x - x)
                        Six(x, y, a, a, piece.x, piece.y)
                    }

                    is PipOutline.Piece.Arc -> {
                        fun at(deg: Double) = piece.cx + piece.r * cos(deg * PI / 180) to piece.cy + piece.r * sin(deg * PI / 180)
                        val (ax, ay) = at(piece.startDeg)
                        val (bx, by) = at(piece.startDeg + piece.sweepDeg)
                        // The way along the arc: a quarter turn from the radius, clockwise for a positive sweep.
                        val turn = if (piece.sweepDeg >= 0) PI / 2 else -PI / 2
                        Six(
                            ax,
                            ay,
                            piece.startDeg * PI / 180 + turn,
                            (piece.startDeg + piece.sweepDeg) * PI / 180 + turn,
                            bx,
                            by,
                        )
                    }
                }
            assertWithMessage("$piece starts where the last ended").that(abs(sx - x) + abs(sy - y)).isLessThan(1e-6)
            heading?.let { assertWithMessage("$piece goes on the same way").that(angleBetween(it, startHeading)).isLessThan(1e-6) }
            heading = endHeading
            x = ex
            y = ey
        }
        // It ends where it began.
        assertThat(abs(x - o.startX) + abs(y - o.startY)).isLessThan(1e-6)
        // It closes as smoothly as it goes: the last valley turns straight into the first puff.
        assertThat(angleBetween(heading!!, firstHeading(o))).isLessThan(1e-6)
        // Every dent is about as deep as the others, and deep enough to read as a puff at a small size.
        val dents = dentDepths(o, 225.0, 180.0)
        assertThat(dents).hasSize(8)
        for (d in dents) {
            assertThat(d).isIn(
                com.google.common.collect.Range
                    .closed(0.06, 0.09),
            )
        }
        assertThat(dents.max() - dents.min()).isLessThan(0.01)
        // The puffs turn through about as much as each other, so none looks flatter.
        val sweeps =
            o.pieces
                .filterIsInstance<PipOutline.Piece.Arc>()
                .filter { it.sweepDeg > 0 }
                .map { it.sweepDeg }
        assertThat(sweeps.min() / sweeps.max()).isGreaterThan(0.6)
        // Its dents are soft: every valley is a round of its own, and none reaches past a quarter of the height in.
        val valleys = o.pieces.filterIsInstance<PipOutline.Piece.Arc>().filter { it.sweepDeg < 0 }
        assertThat(valleys).hasSize(8)
        for ((x, y) in o.points(0.5)) {
            val inX = minOf(x, 225 - x)
            val inY = minOf(y, 180 - y)
            assertThat(minOf(inX, inY)).isLessThan(180 * 0.25)
        }
    }

    @Test
    fun `a placement keeps its shape through a copy, and the default is the rectangle held wide`() {
        assertThat(PipPlacement.DEFAULT.shape).isEqualTo(PipShape.RECTANGLE)
        assertThat(PipPlacement.DEFAULT.orientation).isEqualTo(PipOrientation.LANDSCAPE)
        assertThat(PipPlacement.DEFAULT.isLandscapeBox).isTrue()
        assertThat(PipPlacement(shape = PipShape.CIRCLE, orientation = PipOrientation.PORTRAIT).boxAspect).isEqualTo(1.0)
    }

    /** The way the outline sets off from its start (its first piece is a puff, turning clockwise). */
    private fun firstHeading(o: PipOutline): Double {
        val a = o.pieces.first() as PipOutline.Piece.Arc
        return a.startDeg * PI / 180 + PI / 2
    }

    /**
     * Each valley's depth as a share of the box's short side: how far its bottom lies in from the outer edges of
     * the two puffs beside it, measured along the line from the box's middle through the valley.
     */
    private fun dentDepths(
        o: PipOutline,
        w: Double,
        h: Double,
    ): List<Double> {
        val arcs = o.pieces.filterIsInstance<PipOutline.Piece.Arc>()
        val puffs = arcs.filter { it.sweepDeg > 0 }
        val valleys = arcs.filter { it.sweepDeg < 0 }
        return valleys.mapIndexed { i, v ->
            val d = kotlin.math.hypot(v.cx - w / 2, v.cy - h / 2)
            val ux = (v.cx - w / 2) / d
            val uy = (v.cy - h / 2) / d
            val bottom = d - v.r
            val top =
                listOf(puffs[i], puffs[(i + 1) % puffs.size]).maxOf { p -> (p.cx - w / 2) * ux + (p.cy - h / 2) * uy + p.r }
            (top - bottom) / minOf(w, h)
        }
    }

    private data class Six(
        val a: Double,
        val b: Double,
        val c: Double,
        val d: Double,
        val e: Double,
        val f: Double,
    )

    private fun angleBetween(
        a: Double,
        b: Double,
    ): Double {
        var d = (b - a) % (2 * PI)
        if (d < -PI) d += 2 * PI
        if (d > PI) d -= 2 * PI
        return abs(d)
    }
}
