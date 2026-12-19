package com.onelastcut.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF111111)
private val MutedInk = Color(0xFF494949)
private val Neutral = Color(0xFFF1F1F1)
private val Line = Color(0xFFD1D1D1)

// Use a fixed palette and platform type so the offline UI stays consistent across devices.
private val WorkwearColors = lightColorScheme(
    primary = Color.Black,
    onPrimary = Color.White,
    primaryContainer = Neutral,
    onPrimaryContainer = Ink,
    inversePrimary = Color.White,
    secondary = MutedInk,
    onSecondary = Color.White,
    secondaryContainer = Neutral,
    onSecondaryContainer = Ink,
    tertiary = MutedInk,
    onTertiary = Color.White,
    tertiaryContainer = Neutral,
    onTertiaryContainer = Ink,
    background = Color.White,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Neutral,
    onSurfaceVariant = MutedInk,
    inverseSurface = Ink,
    inverseOnSurface = Color.White,
    surfaceTint = Color.Transparent,
    surfaceBright = Color.White,
    surfaceDim = Neutral,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8F8F8),
    surfaceContainer = Neutral,
    surfaceContainerHigh = Color(0xFFE8E8E8),
    surfaceContainerHighest = Color(0xFFE2E2E2),
    outline = Color(0xFF6B6B6B),
    outlineVariant = Line,
    error = Color(0xFF852F2B),
    onError = Color.White,
    errorContainer = Color(0xFFF7E8E6),
    onErrorContainer = Color(0xFF6D2220),
)

private val WorkwearType = Typography(
    headlineLarge = TextStyle(fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodySmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
)

/** UX spec section 9: every touch target is at least 56 dp. */
internal val MinTouchTarget = 56.dp

private val WorkwearButton = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)
private val WorkwearButtonShape = RoundedCornerShape(8.dp)
private val WorkwearButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

@Composable
internal fun WorkwearTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WorkwearColors,
        typography = WorkwearType,
        shapes = Shapes(small = RoundedCornerShape(4.dp), medium = WorkwearButtonShape),
        content = content,
    )
}

@Composable
internal fun StatusLabel(text: String, isError: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (isError) colors.errorContainer else colors.secondaryContainer,
        contentColor = if (isError) colors.onErrorContainer else colors.onSecondaryContainer,
    ) {
        Text(
            text,
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
internal fun PrimaryAction(onClick: () -> Unit, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Button(
        onClick = onClick,
        modifier = WorkwearButton,
        enabled = enabled,
        shape = WorkwearButtonShape,
        contentPadding = WorkwearButtonPadding,
        content = content,
    )
}

@Composable
internal fun SecondaryAction(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = WorkwearButton,
        shape = WorkwearButtonShape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        contentPadding = WorkwearButtonPadding,
        content = content,
    )
}
