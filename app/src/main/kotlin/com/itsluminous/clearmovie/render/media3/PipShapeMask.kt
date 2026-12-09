package com.itsluminous.clearmovie.render.media3

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PipOutline
import com.itsluminous.clearmovie.domain.model.PipShape
import kotlin.math.ceil
import kotlin.math.floor

/**
 * A shaped picture in picture's edge (cm-pip-shapes) as Android drawing: the
 * [PipOutline] as a [Path], which the preview clips to, and the export's
 * mask, drawn from that same path, so both cut the same edge.
 */
object PipShapeMask {
    /** [outline] as a path, offset by ([dx], [dy]) pixels. */
    fun path(
        outline: PipOutline,
        dx: Float = 0f,
        dy: Float = 0f,
    ): Path {
        val path = Path()
        path.moveTo(outline.startX.toFloat() + dx, outline.startY.toFloat() + dy)
        for (piece in outline.pieces) {
            when (piece) {
                is PipOutline.Piece.Line -> {
                    path.lineTo(piece.x.toFloat() + dx, piece.y.toFloat() + dy)
                }

                is PipOutline.Piece.Arc -> {
                    val oval =
                        RectF(
                            (piece.cx - piece.r).toFloat() + dx,
                            (piece.cy - piece.r).toFloat() + dy,
                            (piece.cx + piece.r).toFloat() + dx,
                            (piece.cy + piece.r).toFloat() + dy,
                        )
                    path.arcTo(oval, piece.startDeg.toFloat(), piece.sweepDeg.toFloat(), false)
                }
            }
        }
        path.close()
        return path
    }

    /**
     * The preview's white border round [edge]: the edge widened by [borderPx] and half a pixel outside the shape
     * (round, so it follows every curve), and half a pixel inside it, so the picture's clip, which softens its edge
     * over about that pixel, lies on white and [borderPx] of white shows past it. Further in, nothing is white, as in the export, whose mask's border reaches
     * as far in as its anti-aliased shape edge and no further. Made once, drawn on every frame.
     */
    class Ring(
        private val edge: Path,
        borderPx: Float,
        color: Int,
    ) {
        // Half a pixel further out than the border's width: the picture's soft edge covers that much of it, so the
        // white that shows past the picture is as wide as the border, and a border of about a pixel (a small
        // phone's preview) never fades to a faint line.
        private val outside = borderPaint(borderPx + OVERLAP_PX).apply { this.color = color }
        private val under =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = OVERLAP_PX * 2
                strokeJoin = Paint.Join.ROUND
                this.color = color
            }

        fun draw(canvas: Canvas) {
            canvas.save()
            canvas.clipOutPath(edge)
            canvas.drawPath(edge, outside)
            canvas.restore()
            canvas.drawPath(edge, under)
        }
    }

    /** A paint for the white border: the outline widened by [borderPx] each way (round, so it follows every curve). */
    fun borderPaint(borderPx: Float): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = borderPx * 2
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

    /**
     * The export's mask for a [shape] in [window] (canvas units) on a [canvasWidth] x [canvasHeight] canvas
     * with a [borderPx] border: [bitmap]'s red is how much of each pixel is inside the shape, its alpha how
     * much is inside the shape or its border, and [rect] is where it lies on the canvas (canvas units). Each
     * bitmap pixel is one canvas pixel, so the shader reads it pixel for pixel. Null for the rectangle.
     */
    fun of(
        shape: PipShape,
        window: NormRect,
        canvasWidth: Int,
        canvasHeight: Int,
        borderPx: Double,
    ): Mask? {
        val boxX = window.x * canvasWidth
        val boxY = window.y * canvasHeight
        val boxW = window.w * canvasWidth
        val boxH = window.h * canvasHeight
        val outline = PipOutline.of(shape, boxW, boxH) ?: return null
        val margin = ceil(borderPx).toInt() + MARGIN_PX
        val left = floor(boxX).toInt() - margin
        val top = floor(boxY).toInt() - margin
        val width = ceil(boxX + boxW).toInt() + margin - left
        val height = ceil(boxY + boxH).toInt() + margin - top
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val path = path(outline, (boxX - left).toFloat(), (boxY - top).toFloat())
        canvas.drawPath(path, borderPaint(borderPx.toFloat()).apply { color = Color.GREEN })
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.YELLOW })
        val rect =
            NormRect(
                left.toDouble() / canvasWidth,
                top.toDouble() / canvasHeight,
                width.toDouble() / canvasWidth,
                height.toDouble() / canvasHeight,
            )
        return Mask(bitmap, rect)
    }

    /** A drawn mask and where it lies on the canvas. */
    class Mask(
        val bitmap: Bitmap,
        val rect: NormRect,
    )

    /** How far inside the shape's edge the preview's border reaches, under the picture's soft edge. */
    private const val OVERLAP_PX = 0.5f

    /** Clear pixels around the border, so the edge's softening is never cut by the bitmap's own edge. */
    private const val MARGIN_PX = 2
}
