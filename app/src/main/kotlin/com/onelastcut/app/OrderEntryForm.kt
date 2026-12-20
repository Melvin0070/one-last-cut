package com.onelastcut.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.FoldScheme

@Composable
internal fun OrderEntryForm(entry: OrderEntryState, onEdit: (OrderEntryState) -> Unit) {
    val checked = entry.checked()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.order_style), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.order_plain_blouse))
        Text(stringResource(R.string.order_measurements), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.order_quarters))
        SecondaryAction({ onEdit(entry.copy(values = sampleSizeM)) }) {
            Text(stringResource(R.string.order_fill_sample))
        }
        for (field in OrderField.entries) {
            val text = entry.values[field].orEmpty()
            val error = checked.errors[field]
            val warning = checked.warnings[field]
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { onEdit(entry.copy(values = entry.values + (field to it))) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.order_field_inches, stringResource(field.label))) },
                    isError = error != null,
                    supportingText = {
                        when {
                            error != null -> Text(stringResource(error, stringResource(field.label)))
                            warning != null -> Text(stringResource(warning))
                            else -> quarterInput(text)?.let {
                                Text(stringResource(R.string.order_rounded, it.text))
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((fraction, label) in listOf(
                        "¼" to R.string.order_quarter,
                        "½" to R.string.order_half,
                        "¾" to R.string.order_three_quarters,
                    )) {
                        TextButton(
                            onClick = {
                                val whole = text.trim().takeWhile(Char::isDigit)
                                onEdit(entry.copy(values = entry.values + (field to "$whole$fraction")))
                            },
                            modifier = Modifier.heightIn(min = 56.dp),
                        ) { Text(stringResource(label)) }
                    }
                }
            }
        }
        Text(stringResource(R.string.order_choices), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.order_measured_sleeve))
        Text(stringResource(R.string.order_borders))
        for ((choice, label) in listOf(
            "sleeve_hem" to R.string.order_sleeve_hem,
            "back_hem" to R.string.order_back_hem,
            "none" to R.string.order_none,
        )) {
            OrderChoice(label, BorderChoice(choice) in entry.borders) { onEdit(entry.border(BorderChoice(choice))) }
        }
        Text(stringResource(R.string.order_folds))
        for ((scheme, label) in listOf(
            FoldScheme.LENGTHWISE to R.string.order_one_fold,
            FoldScheme.GATE to R.string.order_gate,
            FoldScheme.STRIP_THEN_FOLD to R.string.order_strip,
            FoldScheme.FLAT to R.string.order_flat,
        )) {
            OrderChoice(label, scheme in entry.folds) { onEdit(entry.fold(scheme)) }
        }
        OrderChoice(R.string.order_box, entry.boxMode) { onEdit(entry.copy(boxMode = !entry.boxMode)) }
        Text(stringResource(R.string.order_unsupported))
    }
}

@Composable
private fun OrderChoice(label: Int, selected: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(selected, role = Role.Checkbox, onValueChange = { onToggle() }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(selected, onCheckedChange = null)
        Text(stringResource(label))
    }
}
