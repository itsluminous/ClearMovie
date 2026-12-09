package com.itsluminous.clearmovie.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.MediaClip
import com.itsluminous.clearmovie.domain.model.PipOrientation
import com.itsluminous.clearmovie.domain.model.PipOutline
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.PipShape
import com.itsluminous.clearmovie.domain.model.setPip
import com.itsluminous.clearmovie.render.media3.PipShapeMask
import com.itsluminous.clearmovie.ui.components.AutoSizeLabel
import com.itsluminous.clearmovie.ui.components.rememberLabelLines

/** One choice of the Shape panel (cm-pip-shapes): a rectangle held one way or the other, a circle or a cloud. */
enum class PipShapeChoice(
    val shape: PipShape,
    val orientation: PipOrientation?,
) {
    LANDSCAPE(PipShape.RECTANGLE, PipOrientation.LANDSCAPE),
    PORTRAIT(PipShape.RECTANGLE, PipOrientation.PORTRAIT),
    CIRCLE(PipShape.CIRCLE, null),
    CLOUD(PipShape.CLOUD, null),
    ;

    /** [pip] in this shape: a circle or a cloud keeps the rectangle's way for when the rectangle comes back. */
    fun applied(pip: PipPlacement): PipPlacement = pip.copy(shape = shape, orientation = orientation ?: pip.orientation)

    companion object {
        /** The choice [pip] shows. */
        fun of(pip: PipPlacement): PipShapeChoice =
            when (pip.shape) {
                PipShape.RECTANGLE -> if (pip.orientation == PipOrientation.PORTRAIT) PORTRAIT else LANDSCAPE
                PipShape.CIRCLE -> CIRCLE
                PipShape.CLOUD -> CLOUD
            }
    }
}

/** Test tag of a choice in the Shape panel. */
fun pipShapeTag(choice: PipShapeChoice) = "pip_shape_${choice.name}"

private fun PipShapeChoice.title(): Int =
    when (this) {
        PipShapeChoice.LANDSCAPE -> R.string.shape_landscape
        PipShapeChoice.PORTRAIT -> R.string.shape_portrait
        PipShapeChoice.CIRCLE -> R.string.pip_shape_circle
        PipShapeChoice.CLOUD -> R.string.pip_shape_cloud
    }

/**
 * A picture in picture's shape (cm-pip-shapes), whatever the video's own shape: wide or tall, a circle or a
 * cloud. The four are tiles side by side (two rows of two when a name would not fit), each a picture of its
 * shape over its name, so all of them show at once on a phone held upright; the chosen one is filled and
 * outlined. Each choice shows at once on the
 * preview and is one undo step, as Fill or fit's are; the picture fills the new shape and keeps its place
 * and size.
 */
@Composable
internal fun PipShapePanel(
    clip: MediaClip,
    callbacks: EditorCallbacks,
    close: () -> Unit,
) {
    val pip = clip.pip ?: PipPlacement.DEFAULT
    val chosen = PipShapeChoice.of(pip)
    PanelTitle(stringResource(R.string.action_shape), onDone = close, onCancel = null)
    Text(
        stringResource(R.string.pip_shape_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp),
    )
    val labels = PipShapeChoice.entries.map { stringResource(it.title()) }
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        fun labelWidth(columns: Int) = (maxWidth - TILE_GAP * (columns - 1)) / columns - TILE_PADDING * 2
        // Four across when every name fits on one line there (shrunk if it must); else half as many columns,
        // rounded up (two rows of two), so a name is never broken inside a word at a large text size.
        val across = rememberLabelLines(labels, style, labelWidth(ALL), density) == 1
        val columns = if (across) ALL else (ALL + 1) / 2
        // Every tile as tall as the others: when one name needs two lines, all of them leave room for two.
        val lines = rememberLabelLines(labels, style, labelWidth(columns), density)
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(TILE_GAP)) {
            for (row in PipShapeChoice.entries.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TILE_GAP)) {
                    for (choice in row) {
                        val i = choice.ordinal
                        val selected = choice == chosen
                        val colors = MaterialTheme.colorScheme
                        val shape = RoundedCornerShape(12.dp)
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(shape)
                                .background(if (selected) colors.secondaryContainer else Color.Transparent)
                                .border(
                                    if (selected) BorderStroke(2.dp, colors.primary) else BorderStroke(1.dp, colors.outlineVariant),
                                    shape,
                                ).selectable(selected = selected, role = Role.RadioButton) {
                                    val next = choice.applied(pip)
                                    if (next != pip) callbacks.edit { setPip(clip.id, next) }
                                }.padding(horizontal = TILE_PADDING, vertical = 16.dp)
                                .testTag(pipShapeTag(choice)),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            PipShapeGlyph(choice, if (selected) colors.onSecondaryContainer else colors.primary)
                            Spacer(Modifier.height(8.dp))
                            AutoSizeLabel(
                                labels[i],
                                Modifier.fillMaxWidth(),
                                style = style,
                                color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                                textAlign = TextAlign.Center,
                                lines = lines,
                            )
                        }
                    }
                    // A short last row keeps its tiles as wide as the others'.
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

/** The circle's icon, as a share of the others' long side. */
private const val CIRCLE_GLYPH = 0.8f

/** How many choices there are: all across, or half as many columns, rounded up. */
private val ALL = PipShapeChoice.entries.size

/** Room between the shape tiles, and inside each round its picture and name. */
private val TILE_GAP = 8.dp
private val TILE_PADDING = 8.dp

/** A 32 dp outline of [choice], drawn from the same outline the preview and the export cut. */
@Composable
private fun PipShapeGlyph(
    choice: PipShapeChoice,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(32.dp)) {
        // Thinner than a toolbar icon's line, so the cloud's small valleys stay round at this size.
        val stroke = 1.5.dp.toPx()
        val room = size.minDimension - stroke
        val aspect = choice.applied(PipPlacement.DEFAULT).boxAspect.toFloat()
        // The circle a little smaller than its square, so it looks as heavy as the rectangles and the cloud.
        val long = if (choice == PipShapeChoice.CIRCLE) room * CIRCLE_GLYPH else room
        val (w, h) = if (aspect >= 1f) long to long / aspect else long * aspect to long
        val left = (size.width - w) / 2
        val top = (size.height - h) / 2
        val outline = PipOutline.of(choice.shape, w.toDouble(), h.toDouble())
        if (outline == null) {
            // Square corners, as the picture in picture's own rectangle has.
            drawRect(color, Offset(left, top), Size(w, h), style = Stroke(stroke, join = StrokeJoin.Miter))
        } else {
            val path = PipShapeMask.path(outline, left, top).asComposePath()
            drawPath(path, color, style = Stroke(stroke, join = StrokeJoin.Round))
        }
    }
}
