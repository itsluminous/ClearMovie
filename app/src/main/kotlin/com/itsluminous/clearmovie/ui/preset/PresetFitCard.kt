package com.itsluminous.clearmovie.ui.preset

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itsluminous.clearmovie.R
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.ui.components.FitOptions

const val PRESET_FIT_TAG = "preset_fit"

/**
 * A preset's default fit (cm-fit-type), on the new-preset and preset editor
 * screens: how new photos and videos in its videos fill the frame, from the
 * editor's own three fits. Each item can still be changed in the editor.
 */
@Composable
internal fun FitDefaultCard(
    fit: Fit,
    onFit: (Fit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = modifier.testTag(PRESET_FIT_TAG),
    ) {
        Column(Modifier.padding(vertical = 16.dp).fillMaxWidth()) {
            Text(
                stringResource(R.string.preset_fit_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Text(
                stringResource(R.string.preset_fit_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            FitOptions(fit, onSelect = onFit)
        }
    }
}
