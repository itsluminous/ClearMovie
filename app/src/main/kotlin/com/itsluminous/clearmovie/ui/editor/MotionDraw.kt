package com.itsluminous.clearmovie.ui.editor

import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import com.itsluminous.clearmovie.render.plan.MotionFrame
import com.itsluminous.clearmovie.render.plan.MotionMath

/**
 * Draws [content] (a picture filling this scope's box) turned in perspective
 * about the box's centre and kept from its left edge as far as a reveal has
 * come, as [f] says (cm-more-animations): the same turn and cut as the
 * export's shader ([MotionMath.turnMatrix]), in the picture's own space, so
 * a scale and move around it apply after it, as they do there. A flat,
 * whole picture is drawn as it is.
 */
internal inline fun DrawScope.drawTurned(
    f: MotionFrame,
    cutToBox: Boolean = false,
    crossinline content: DrawScope.() -> Unit,
) {
    val turn = MotionMath.turnOnBox(f, size.width, size.height)
    if (turn == null && f.reveal >= 1f) {
        content()
        return
    }
    val width = size.width
    val height = size.height
    withTransform({
        if (turn != null) transform(turn.toComposeMatrix())
        // In the picture's own space (after the turn is set up): with [cutToBox], a turned picture is cut to its
        // box before it turns, as the export cuts a picture to its window before its motion. Otherwise, only the
        // right edge moves in: what the picture draws past its other edges (a caption's outline) stays.
        val cut = cutToBox && turn != null
        if (f.reveal < 1f || cut) {
            clipRect(
                left = if (cut) 0f else -OPEN,
                top = if (cut) 0f else -OPEN,
                right = if (f.reveal < 1f) width * f.reveal else width,
                bottom = if (cut) height else height + OPEN,
            )
        }
    }) { content() }
}

/** Far enough past a box's edge that a clip there cuts nothing it draws. */
internal const val OPEN = 100_000f

/** A 3 x 3 matrix, row by row, as Compose's 4 x 4 one (column by column): the perspective row included. */
internal fun DoubleArray.toComposeMatrix(): Matrix {
    val m = this
    return Matrix(
        floatArrayOf(
            m[0].toFloat(),
            m[3].toFloat(),
            0f,
            m[6].toFloat(),
            m[1].toFloat(),
            m[4].toFloat(),
            0f,
            m[7].toFloat(),
            0f,
            0f,
            1f,
            0f,
            m[2].toFloat(),
            m[5].toFloat(),
            0f,
            m[8].toFloat(),
        ),
    )
}
