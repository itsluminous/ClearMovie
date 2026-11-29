package com.itsluminous.clearmovie.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.Fit

/** Test tag of a fit's row in [FitOptions]. */
fun fitOptionTag(fit: Fit) = "fit_option_${fit.name}"

/** A fit's name: Fill the frame, Fit, blurred background, or Fit, black bars. */
fun fitName(fit: Fit): Int =
    when (fit) {
        Fit.FILL_CROP -> R.string.fit_fill
        Fit.FIT_BLUR -> R.string.fit_blur
        Fit.FIT_BARS -> R.string.fit_bars
    }

/** What a fit does, in plain words. */
fun fitBody(fit: Fit): Int =
    when (fit) {
        Fit.FILL_CROP -> R.string.fit_fill_body
        Fit.FIT_BLUR -> R.string.fit_blur_body
        Fit.FIT_BARS -> R.string.fit_bars_body
    }

/**
 * The fits as radio rows (cm-fit-type): each with a small picture of it, its
 * name and what it does, as [ShapeOptions] lists the video shapes. Rows are
 * 56 dp or taller and wrap their words, so they fit any text size.
 */
@Composable
fun FitOptions(
    selected: Fit,
    onSelect: (Fit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.selectableGroup()) {
        for (fit in Fit.entries) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .selectable(selected = fit == selected, role = Role.RadioButton) { onSelect(fit) }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag(fitOptionTag(fit)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = fit == selected, onClick = null)
                Spacer(Modifier.width(16.dp))
                FitGlyph(fit, MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    Text(stringResource(fitName(fit)), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(fitBody(fit)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * A small picture of [fit]: a wide frame with an upright picture in it.
 * Fill covers the frame; Fit, blurred background shows the picture solid
 * with a soft fill around it; Fit, black bars shows it as an outline between
 * two solid bars.
 */
@Composable
fun FitGlyph(
    fit: Fit,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    Canvas(modifier.size(size)) {
        val stroke = 2.dp.toPx()
        val w = this.size.width - stroke
        val h = w * 9f / 16f
        val topLeft = Offset(stroke / 2, (this.size.height - h) / 2)
        val corner = CornerRadius(2.dp.toPx())
        val pw = h * 9f / 16f
        val px = (this.size.width - pw) / 2
        when (fit) {
            Fit.FILL_CROP -> {
                drawRoundRect(color, topLeft, Size(w, h), corner)
            }

            Fit.FIT_BLUR -> {
                drawRoundRect(color.copy(alpha = SOFT_ALPHA), topLeft, Size(w, h), corner)
                drawRoundRect(color, topLeft, Size(w, h), corner, style = Stroke(stroke))
                drawRect(color, Offset(px, topLeft.y), Size(pw, h))
            }

            Fit.FIT_BARS -> {
                // The bars, solid, either side of the picture, which is drawn as an outline.
                drawRoundRect(color, topLeft, Size(w, h), corner, style = Stroke(stroke))
                drawRect(color, topLeft, Size(px - topLeft.x, h))
                drawRect(color, Offset(px + pw, topLeft.y), Size(topLeft.x + w - px - pw, h))
                drawRect(color, Offset(px + stroke / 2, topLeft.y + stroke / 2), Size(pw - stroke, h - stroke), style = Stroke(stroke))
            }
        }
    }
}

private const val SOFT_ALPHA = 0.35f
