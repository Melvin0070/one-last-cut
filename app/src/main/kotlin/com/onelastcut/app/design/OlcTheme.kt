package com.onelastcut.app.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onelastcut.app.R

/** Raw palette. Screens read MaterialTheme.colorScheme; these exist for the few places that need a fixed tone. */
object OlcColors {
    val Paper = Color(0xFFF5F5F2)
    val Ink = Color(0xFF232321)
    val MutedInk = Color(0xFF5A5B56)
    val Quiet = Color(0xFF6C6D66)
    val Wash = Color(0xFFFBFBF8)
    val WashStrong = Color(0xFFECECE7)
    val Line = Color(0x1A262323)
    val Marigold = Color(0xFFF2992E)
    val Positive = Color(0xFF2D6628)
    val PositiveWash = Color(0xFFDCEFD5)
    val Warning = Color(0xFF95500C)
    val WarningWash = Color(0xFFFBECD3)
    val Negative = Color(0xFF9C3220)
    val NegativeWash = Color(0xFFFAE2DA)
    val Sky = Color(0xFF24569A)
    val SkyWash = Color(0xFFDDE9F9)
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
    val page = 20.dp

    /** Minimum height of every primary or secondary button: easy to hit with a thumb or a chalky finger. */
    val buttonHeight = 56.dp
}

object OlcShapes {
    val chip = RoundedCornerShape(8.dp)
    val button = RoundedCornerShape(12.dp)
    val card = RoundedCornerShape(18.dp)
    val sheet = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
}

private val Colors = lightColorScheme(
    primary = OlcColors.Ink,
    onPrimary = OlcColors.Paper,
    primaryContainer = OlcColors.Wash,
    onPrimaryContainer = OlcColors.Ink,
    inversePrimary = OlcColors.Paper,
    secondary = OlcColors.Warning,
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
    surfaceContainerLow = OlcColors.Wash,
    surfaceContainer = OlcColors.Wash,
    surfaceContainerHigh = OlcColors.WashStrong,
    surfaceContainerHighest = OlcColors.WashStrong,
    outline = Color(0xFF6B6B6B),
    outlineVariant = OlcColors.Line,
    error = OlcColors.Negative,
    onError = OlcColors.Paper,
    errorContainer = OlcColors.NegativeWash,
    onErrorContainer = OlcColors.Negative,
)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun face(resource: Int, weight: Int) = Font(
    resource, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

private val Latin = studioType(R.font.onest)
private val Hindi = studioType(R.font.anekdevanagari)

private fun studioType(resource: Int): Typography {
    val family = FontFamily(face(resource, 400), face(resource, 500))
    return Typography(
        displaySmall = TextStyle(
            fontFamily = family,
            fontSize = 40.sp,
            lineHeight = 44.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-0.5).sp,
        ),
        headlineLarge = TextStyle(
            fontFamily = family,
            fontSize = 34.sp,
            lineHeight = 40.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-0.25).sp,
        ),
        headlineMedium = TextStyle(
            fontFamily = family,
            fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium,
        ),
        headlineSmall = TextStyle(
            fontFamily = family,
            fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium,
        ),
        titleLarge = TextStyle(
            fontFamily = family,
            fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.Medium,
        ),
        titleMedium = TextStyle(
            fontFamily = family,
            fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium,
        ),
        titleSmall = TextStyle(
            fontFamily = family,
            fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
        ),
        bodyLarge = TextStyle(
            fontFamily = family,
            fontSize = 17.sp, lineHeight = 25.sp,
        ),
        bodyMedium = TextStyle(
            fontFamily = family,
            fontSize = 16.sp, lineHeight = 23.sp,
        ),
        bodySmall = TextStyle(
            fontFamily = family,
            fontSize = 14.sp, lineHeight = 20.sp,
        ),
        labelLarge = TextStyle(
            fontFamily = family,
            fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium,
        ),
        labelMedium = TextStyle(
            fontFamily = family,
            fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
        ),
        labelSmall = TextStyle(
            fontFamily = family,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.4.sp,
        ),
    )
}

@Composable
fun OlcTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Colors,
        typography = if (androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language ==
            "hi"
        ) {
            Hindi
        } else {
            Latin
        },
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
