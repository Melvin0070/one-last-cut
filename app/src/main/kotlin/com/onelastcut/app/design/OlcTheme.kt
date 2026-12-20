package com.onelastcut.app.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Raw palette. Screens read MaterialTheme.colorScheme; these exist for the few places that need a fixed tone. */
object OlcColors {
    val Ink = Color(0xFF000000)
    val Paper = Color(0xFFFFFFFF)
    val MutedInk = Color(0xFF545454)
    val Wash = Color(0xFFF3F3F3)
    val WashStrong = Color(0xFFE8E8E8)
    val Line = Color(0xFFDDDDDD)

    // Verdict tones stay muted so the words, not the colour, carry the meaning for colour-blind tailors.
    val Positive = Color(0xFF05944F)
    val PositiveWash = Color(0xFFE6F4EC)
    val Warning = Color(0xFF8A5A00)
    val WarningWash = Color(0xFFFFF3D6)
    val Negative = Color(0xFFB3261E)
    val NegativeWash = Color(0xFFFBE9E7)
}

/** Spacing and size tokens on a 4dp grid. */
object OlcSpace {
    val xs = 4.dp
    val sm = 8.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
    val xxl = 48.dp

    /** Edge padding for full-screen pages. */
    val page = 24.dp

    /** Minimum height of every primary or secondary button: easy to hit with a thumb or a chalky finger. */
    val buttonHeight = 56.dp
}

object OlcShapes {
    val chip = RoundedCornerShape(50)
    val button = RoundedCornerShape(16.dp)
    val card = RoundedCornerShape(20.dp)
    val sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
}

private val Colors = lightColorScheme(
    primary = OlcColors.Ink,
    onPrimary = OlcColors.Paper,
    primaryContainer = OlcColors.Wash,
    onPrimaryContainer = OlcColors.Ink,
    inversePrimary = OlcColors.Paper,
    secondary = OlcColors.MutedInk,
    onSecondary = OlcColors.Paper,
    secondaryContainer = OlcColors.Wash,
    onSecondaryContainer = OlcColors.Ink,
    tertiary = OlcColors.MutedInk,
    onTertiary = OlcColors.Paper,
    tertiaryContainer = OlcColors.Wash,
    onTertiaryContainer = OlcColors.Ink,
    background = OlcColors.Paper,
    onBackground = OlcColors.Ink,
    surface = OlcColors.Paper,
    onSurface = OlcColors.Ink,
    surfaceVariant = OlcColors.Wash,
    onSurfaceVariant = OlcColors.MutedInk,
    inverseSurface = OlcColors.Ink,
    inverseOnSurface = OlcColors.Paper,
    surfaceTint = Color.Transparent,
    surfaceBright = OlcColors.Paper,
    surfaceDim = OlcColors.Wash,
    surfaceContainerLowest = OlcColors.Paper,
    surfaceContainerLow = Color(0xFFF8F8F8),
    surfaceContainer = OlcColors.Wash,
    surfaceContainerHigh = OlcColors.WashStrong,
    surfaceContainerHighest = Color(0xFFE2E2E2),
    outline = Color(0xFF6B6B6B),
    outlineVariant = OlcColors.Line,
    error = OlcColors.Negative,
    onError = OlcColors.Paper,
    errorContainer = OlcColors.NegativeWash,
    onErrorContainer = Color(0xFF6D2220),
)

// Platform sans keeps the APK small and offline; weight and size do the work a brand font would.
private val Type = Typography(
    displaySmall = TextStyle(
        fontSize = 40.sp,
        lineHeight = 44.sp,
        fontWeight = FontWeight.Black,
        letterSpacing = (-0.5).sp,
    ),
    headlineLarge = TextStyle(
        fontSize = 34.sp,
        lineHeight = 40.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.25).sp,
    ),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodySmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
    labelMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.4.sp,
    ),
)

@Composable
fun OlcTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Colors,
        typography = Type,
        shapes = Shapes(
            extraSmall = OlcShapes.chip,
            small = OlcShapes.chip,
            medium = OlcShapes.button,
            large = OlcShapes.card,
            extraLarge = OlcShapes.sheet,
        ),
        content = content,
    )
}
