package com.itsluminous.clearmovie.ui.components

import android.graphics.BlurMaskFilter
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.ui.theme.MediaColors

/**
 * How the selected item is outlined (cm-selection-glow), on the timeline and
 * on the preview: one unbroken cream line, a dark keyline on each side of it,
 * and a soft glow just outside. The cream shows on dark items and dark rows,
 * the keylines on light ones, so the outline reads on every item colour and
 * on a photo or video of any brightness. It does not move or pulse.
 */
object SelectionOutline {
    /** The cream line: as thick as the outline the timeline had before. */
    val LINE: Dp = 3.dp

    /** The dark keyline inside the cream, between it and the item. */
    val KEYLINE: Dp = 1.dp

    /** The dark keyline just outside the item's edge: wider, so the outline's edge holds on a light row. */
    val OUTER_KEYLINE: Dp = 2.dp

    /**
     * The glow's blur radius, outside the outer keyline. An item leaves 4 dp
     * (photos and videos) or 5 dp (the other rows) above and below it inside
     * its row, which clips: with the 2 dp keyline, the glow has faded to
     * under a tenth by the row's edge there.
     */
    val GLOW: Dp = 2.dp
}

/**
 * Draws the selection outline over this element when [selected]: the cream
 * line [line] thick inside its edge, with rounded corners of [corner] (the
 * element's own), a keyline inside the cream and one just outside the edge,
 * and the glow beyond that (without [inner], no keyline inside the cream:
 * for a block that is cream all over). Put it before any clip of the element, so the
 * outer keyline and the glow are not cut off. Draws nothing otherwise. The
 * glow's paint is made once per colours and density, not on every
 * recomposition (the timeline recomposes on every playhead tick).
 */
fun Modifier.selectionOutline(
    selected: Boolean,
    corner: Dp,
    colors: MediaColors,
    line: Dp = SelectionOutline.LINE,
    inner: Boolean = true,
): Modifier = if (!selected) this else this then SelectionOutlineElement(corner, line, colors, inner)

private data class SelectionOutlineElement(
    val corner: Dp,
    val line: Dp,
    val colors: MediaColors,
    val inner: Boolean,
) : ModifierNodeElement<SelectionOutlineNode>() {
    override fun create() = SelectionOutlineNode(corner, line, colors, inner)

    override fun update(node: SelectionOutlineNode) {
        if (node.corner != corner || node.line != line || node.colors != colors || node.inner != inner) {
            node.corner = corner
            node.line = line
            node.inner = inner
            if (node.colors != colors) node.glow = null
            node.colors = colors
            node.invalidateDraw()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "selectionOutline"
    }
}

private class SelectionOutlineNode(
    var corner: Dp,
    var line: Dp,
    var colors: MediaColors,
    var inner: Boolean,
) : Modifier.Node(),
    DrawModifierNode {
    var glow: Paint? = null
    private var glowDensity = 0f

    override fun ContentDrawScope.draw() {
        drawContent()
        val paint =
            glow?.takeIf { glowDensity == density } ?: glowPaint(colors, SelectionOutline.GLOW.toPx()).also {
                glow = it
                glowDensity = density
            }
        drawSelectionOutline(Offset.Zero, size, corner.toPx(), line.toPx(), colors, paint, inner)
    }
}

/** The glow's paint: an outer blur of [colors]' glow colour, [radiusPx] wide. Make it once, never per frame. */
fun glowPaint(
    colors: MediaColors,
    radiusPx: Float,
): Paint =
    Paint().apply {
        asFrameworkPaint().apply {
            isAntiAlias = true
            color = colors.selectionGlow.toArgb()
            maskFilter = BlurMaskFilter(radiusPx, BlurMaskFilter.Blur.OUTER)
        }
    }

/**
 * The outline of the box at [topLeft] of [size], with corners of [cornerPx]:
 * the cream line [linePx] thick inside its edge, a keyline inside the cream,
 * the wider outer keyline just outside the edge, and [glow] outside that.
 * With [inner] false the keyline inside the cream is left out (the trim
 * handles draw their own).
 */
fun DrawScope.drawSelectionOutline(
    topLeft: Offset,
    size: Size,
    cornerPx: Float,
    linePx: Float,
    colors: MediaColors,
    glow: Paint,
    inner: Boolean = true,
) {
    val key = SelectionOutline.KEYLINE.toPx()
    val outer = SelectionOutline.OUTER_KEYLINE.toPx()
    drawSelectionGlow(
        Offset(topLeft.x - outer, topLeft.y - outer),
        Size(size.width + 2 * outer, size.height + 2 * outer),
        cornerPx + outer,
        glow,
    )
    // The outer keyline, just outside the edge.
    ring(topLeft, size, -outer / 2, cornerPx + outer / 2, outer, colors.selectionKeyline)
    if (linePx > 0f) {
        // The cream line, inside the edge.
        ring(topLeft, size, linePx / 2, cornerPx - linePx / 2, linePx, colors.selection)
    }
    // The inner keyline, inside the cream.
    if (inner && size.width > 2 * (linePx + key) && size.height > 2 * (linePx + key)) {
        ring(topLeft, size, linePx + key / 2, cornerPx - linePx - key / 2, key, colors.selectionKeyline)
    }
}

/** The glow ([glow], an outer blur) around the box at [topLeft] of [size] with corners of [cornerPx]: none inside it. */
fun DrawScope.drawSelectionGlow(
    topLeft: Offset,
    size: Size,
    cornerPx: Float,
    glow: Paint,
) {
    drawIntoCanvas {
        it.nativeCanvas.drawRoundRect(
            topLeft.x,
            topLeft.y,
            topLeft.x + size.width,
            topLeft.y + size.height,
            cornerPx,
            cornerPx,
            glow.asFrameworkPaint(),
        )
    }
}

/** A stroke [width] wide along the box inset by [inset] (negative: outset), with corners of [corner]. */
private fun DrawScope.ring(
    topLeft: Offset,
    size: Size,
    inset: Float,
    corner: Float,
    width: Float,
    color: Color,
) {
    val w = size.width - 2 * inset
    val h = size.height - 2 * inset
    if (w <= 0f || h <= 0f) return
    val r = corner.coerceAtLeast(0f)
    drawRoundRect(color, Offset(topLeft.x + inset, topLeft.y + inset), Size(w, h), CornerRadius(r), style = Stroke(width))
}
