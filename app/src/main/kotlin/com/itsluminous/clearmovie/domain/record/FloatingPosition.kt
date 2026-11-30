package com.itsluminous.clearmovie.domain.record

import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Where the floating Record button sits over other apps (cm-record-other-app),
 * in screen pixels, as plain Kotlin. A finger that moves less than the touch
 * slop is a tap (Record or Stop); further, it is a drag that moves the button.
 * The button is kept whole on the screen, below the status bar and above the
 * navigation bar, and stays where it is let go (no snapping to an edge). Its
 * place is remembered as a fraction of the room it can move in, so it comes
 * back in the same part of the screen after a turn or on another session.
 */
object FloatingPosition {
    /** The free area the button may use: the screen without its bars. */
    data class Area(
        val width: Int,
        val height: Int,
        /** Taken at the top (the status bar, a cutout). */
        val top: Int,
        /** Taken at the bottom (the navigation bar). */
        val bottom: Int,
        val left: Int = 0,
        val right: Int = 0,
    )

    /** Where a new install puts it: at the right edge, a third of the way down. */
    const val DEFAULT_FX = 1f
    const val DEFAULT_FY = 0.33f

    /** True once a finger has moved [dx], [dy] pixels from where it went down: a drag, no longer a tap. */
    fun isDrag(
        dx: Float,
        dy: Float,
        slopPx: Float,
    ): Boolean = hypot(dx, dy) > slopPx

    /** [x], [y] (the button's top left) moved so a [w] by [h] button is wholly in [area]. */
    fun clamp(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        area: Area,
    ): Pair<Int, Int> {
        val minX = area.left
        val maxX = (area.width - area.right - w).coerceAtLeast(minX)
        val minY = area.top
        val maxY = (area.height - area.bottom - h).coerceAtLeast(minY)
        return x.coerceIn(minX, maxX) to y.coerceIn(minY, maxY)
    }

    /** A position as fractions (0 to 1) of the room the button moves in, to remember it. */
    fun toFraction(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        area: Area,
    ): Pair<Float, Float> {
        val (cx, cy) = clamp(x, y, w, h, area)
        val roomX = area.width - area.right - w - area.left
        val roomY = area.height - area.bottom - h - area.top
        val fx = if (roomX > 0) (cx - area.left).toFloat() / roomX else 0f
        val fy = if (roomY > 0) (cy - area.top).toFloat() / roomY else 0f
        return fx.coerceIn(0f, 1f) to fy.coerceIn(0f, 1f)
    }

    /** The position remembered as [fx], [fy], on this screen. */
    fun fromFraction(
        fx: Float,
        fy: Float,
        w: Int,
        h: Int,
        area: Area,
    ): Pair<Int, Int> {
        val roomX = (area.width - area.right - w - area.left).coerceAtLeast(0)
        val roomY = (area.height - area.bottom - h - area.top).coerceAtLeast(0)
        val x = area.left + (fx.coerceIn(0f, 1f) * roomX).roundToInt()
        val y = area.top + (fy.coerceIn(0f, 1f) * roomY).roundToInt()
        return clamp(x, y, w, h, area)
    }
}
