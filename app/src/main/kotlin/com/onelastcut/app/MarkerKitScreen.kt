package com.onelastcut.app

import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.onelastcut.app.design.OlcOutlineButton
import com.onelastcut.app.design.OlcPage

@Composable
internal fun MarkerKitScreen(save: MarkerKitSave?, onSave: () -> Unit, onBack: () -> Unit) {
    OlcPage(bottomBar = { OlcOutlineButton(stringResource(R.string.kit_back), onBack) }) {
        run {
            Text(stringResource(R.string.kit_title), style = MaterialTheme.typography.headlineLarge)
            Text(stringResource(R.string.kit_contents))
            HorizontalDivider()
            Text(stringResource(R.string.kit_print), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.kit_check_bars))
            Text(stringResource(R.string.kit_field_limits))
            PrimaryAction(
                onSave, enabled = save != MarkerKitSave.Saving,
            ) {
                Text(stringResource(R.string.kit_save))
            }
            if (save != null) {
                val message = when (save) {
                    MarkerKitSave.Saving -> R.string.kit_saving
                    MarkerKitSave.Saved -> R.string.kit_saved
                    MarkerKitSave.Cancelled -> R.string.kit_cancelled
                    MarkerKitSave.Failed -> R.string.kit_save_failed
                }
                Text(
                    stringResource(message),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (save == MarkerKitSave.Failed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
    }
}
