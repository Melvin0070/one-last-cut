package com.onelastcut.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcShapes
import com.onelastcut.app.design.OlcSpace
import com.onelastcut.app.design.OlcTheme
import com.onelastcut.app.design.OlcTone

// Legacy entry points wrap the shared design system so older screens pick up the same look unchanged.
private val WorkwearButton = Modifier.fillMaxWidth().heightIn(min = OlcSpace.buttonHeight)
private val WorkwearButtonPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)

@Composable
internal fun WorkwearTheme(content: @Composable () -> Unit) = OlcTheme(content)

@Composable
internal fun StatusLabel(text: String, isError: Boolean = false) {
    OlcPill(text, tone = if (isError) OlcTone.Negative else OlcTone.Neutral)
}

@Composable
internal fun PrimaryAction(onClick: () -> Unit, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Button(
        onClick = onClick,
        modifier = WorkwearButton,
        enabled = enabled,
        shape = OlcShapes.button,
        contentPadding = WorkwearButtonPadding,
        content = content,
    )
}

@Composable
internal fun SecondaryAction(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = WorkwearButton,
        shape = OlcShapes.button,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
        contentPadding = WorkwearButtonPadding,
        content = content,
    )
}
