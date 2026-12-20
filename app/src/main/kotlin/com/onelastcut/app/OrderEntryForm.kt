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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.FoldScheme

@Composable
internal fun OrderEntryForm(entry: OrderEntryState, onEdit: (OrderEntryState) -> Unit) {
    val checked = entry.checked()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.order_plain_blouse))
        Text(stringResource(R.string.order_quarters))
        for (field in OrderField.entries) {
            val text = entry.values[field].orEmpty()
            var focused by remember { mutableStateOf(false) }
            val error = checked.errors[field]?.takeIf { field in entry.values }
            val warning = checked.warnings[field]
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        if (it.length <=
                            8
                        ) {
                            onEdit(entry.copy(values = entry.values + (field to it.asciiDigits())))
                        }
                    },
                    modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                    label = { Text(stringResource(R.string.order_field_inches, stringResource(field.label))) },
                    isError = error != null,
                    supportingText = {
                        when {
                            error != null -> Text(stringResource(error, stringResource(field.label)))
                            warning != null -> Text(stringResource(warning))
                            else -> quarterInput(text)?.takeIf { it.text != text }?.let {
                                Text(stringResource(R.string.order_rounded, it.text))
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                    singleLine = true,
                )
                if (focused) {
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
        }
    }
}
