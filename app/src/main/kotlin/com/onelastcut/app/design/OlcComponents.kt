package com.onelastcut.app.design

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** Tone for pills and cards. Each tone pairs with words; never rely on colour alone. */
enum class OlcTone { Neutral, Info, Inverse, Positive, Warning, Negative }

private data class ToneColors(val container: Color, val content: Color)

@Composable
private fun OlcTone.colors(): ToneColors = when (this) {
    OlcTone.Info -> ToneColors(OlcColors.SkyWash, OlcColors.Sky)
    OlcTone.Neutral -> ToneColors(OlcColors.Wash, OlcColors.Ink)
    OlcTone.Inverse -> ToneColors(OlcColors.Ink, OlcColors.Paper)
    OlcTone.Positive -> ToneColors(OlcColors.PositiveWash, OlcColors.Positive)
    OlcTone.Warning -> ToneColors(OlcColors.WarningWash, OlcColors.Warning)
    OlcTone.Negative -> ToneColors(OlcColors.NegativeWash, OlcColors.Negative)
}

/** Slight press-in scale: the only motion buttons and cards use, so it feels alive without distracting. */
@Composable
private fun pressScale(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(stiffness = 600f), label = "press")
    return Modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

private val ButtonPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)

@Composable
fun OlcPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) = GraphiteButton(onClick, enabled, modifier) { Text(text, style = MaterialTheme.typography.labelLarge) }

@Composable
internal fun GraphiteButton(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val face = Brush.verticalGradient(listOf(Color(0xFF4C4C4A), Color(0xFF2E2E2C)))
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = OlcSpace.buttonHeight).then(pressScale(source))
            .then(if (enabled) Modifier.background(face, OlcShapes.button) else Modifier),
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White),
        enabled = enabled,
        shape = OlcShapes.button,
        contentPadding = ButtonPadding,
        interactionSource = source,
        content = content,
    )
}

/** Full-width grey 56dp button for the alternative path. */
@Composable
fun OlcSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val source = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = OlcSpace.buttonHeight).then(pressScale(source)),
        enabled = enabled,
        shape = OlcShapes.button,
        colors = ButtonDefaults.buttonColors(containerColor = OlcColors.Wash, contentColor = OlcColors.Ink),
        contentPadding = ButtonPadding,
        interactionSource = source,
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** Outlined 56dp button, for back or cancel. */
@Composable
fun OlcOutlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = OlcSpace.buttonHeight),
        enabled = enabled,
        shape = OlcShapes.button,
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White),
        border = BorderStroke(1.dp, OlcColors.Line),
        contentPadding = ButtonPadding,
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** Low-emphasis text link with the same touch minimum as other actions. */
@Composable
fun OlcTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick, modifier.sizeIn(minWidth = OlcSpace.buttonHeight, minHeight = OlcSpace.buttonHeight)) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = OlcColors.Ink)
    }
}

/** Small rounded label: status, banners, verdict tags. */
@Composable
fun OlcPill(text: String, modifier: Modifier = Modifier, tone: OlcTone = OlcTone.Neutral) {
    val c = tone.colors()
    Surface(modifier, shape = OlcShapes.chip, color = c.container, contentColor = c.content) {
        Text(
            text,
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/** Big rounded card. Clickable when [onClick] is set; grows smoothly when its content changes. */
@Composable
fun OlcCard(
    modifier: Modifier = Modifier,
    tone: OlcTone = OlcTone.Neutral,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = tone.colors()
    val body: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().animateContentSize().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(OlcSpace.sm),
            content = content,
        )
    }
    if (onClick == null) {
        Surface(
            modifier.fillMaxWidth(), border = BorderStroke(1.dp, OlcColors.Line), shape = OlcShapes.card,
            color = c.container, contentColor = c.content,
        ) {
            body()
        }
    } else {
        val source = remember { MutableInteractionSource() }
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth().heightIn(min = OlcSpace.buttonHeight).then(pressScale(source)),
            shape = OlcShapes.card,
            border = BorderStroke(1.dp, OlcColors.Line),
            color = c.container,
            contentColor = c.content,
            interactionSource = source,
        ) { body() }
    }
}

/** Tappable card row: title, optional subtitle, trailing arrow. The Uber-style menu entry. */
@Composable
fun OlcActionCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    tone: OlcTone = OlcTone.Neutral,
) {
    OlcCard(modifier.heightIn(min = 72.dp), tone = tone, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (subtitle != null) {
                    Text(
                        subtitle, style = MaterialTheme.typography.bodySmall,
                        color = if (tone == OlcTone.Inverse) OlcColors.Paper else OlcColors.MutedInk,
                    )
                }
            }
            Text("→", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = OlcSpace.md))
        }
    }
}

/** Large page heading with an optional eyebrow pill and supporting line. */
@Composable
fun OlcHeader(title: String, modifier: Modifier = Modifier, eyebrow: String? = null, body: String? = null) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OlcSpace.sm)) {
        if (eyebrow != null) OlcPill(eyebrow)
        Text(title, style = MaterialTheme.typography.headlineLarge)
        if (body != null) Text(body, style = MaterialTheme.typography.bodyLarge, color = OlcColors.MutedInk)
    }
}

/** Section label above a group of cards. */
@Composable
fun OlcSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(top = OlcSpace.sm),
        style = MaterialTheme.typography.labelSmall,
        color = OlcColors.MutedInk,
    )
}

/**
 * Standard scrolling page with a pinned bottom action area, like a ride-hailing confirm bar.
 * Put the main call to action in [bottomBar] so it stays under the thumb.
 */
@Composable
fun OlcPage(
    modifier: Modifier = Modifier,
    bottomBar: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // At large font scales, pinned actions can consume the viewport (especially in landscape).
    val pinActions = LocalDensity.current.fontScale < 1.6f &&
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height >= with(LocalDensity.current) {
            520.dp.roundToPx()
        }
    Scaffold(
        modifier.imePadding(),
        containerColor = OlcColors.Paper,
        bottomBar = {
            if (pinActions && bottomBar != null) {
                Surface(color = OlcColors.Paper, shadowElevation = 2.dp) {
                    Column(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(OlcSpace.md),
                        verticalArrangement = Arrangement.spacedBy(OlcSpace.sm),
                        content = bottomBar,
                    )
                }
            }
        },
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState())
                .padding(horizontal = OlcSpace.page, vertical = OlcSpace.lg),
            verticalArrangement = Arrangement.spacedBy(OlcSpace.md),
        ) {
            content()
            if (!pinActions) bottomBar?.invoke(this)
        }
    }
}

/** Modal bottom sheet with the house shape and padding. Caller owns visibility. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OlcBottomSheet(onDismiss: () -> Unit, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = OlcShapes.sheet,
        containerColor = OlcColors.Paper,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = OlcSpace.page).padding(bottom = OlcSpace.lg),
            verticalArrangement = Arrangement.spacedBy(OlcSpace.md),
        ) {
            if (title != null) Text(title, style = MaterialTheme.typography.headlineSmall)
            content()
        }
    }
}

/** Two buttons side by side, for yes/no decisions such as customer approval. */
@Composable
fun OlcButtonRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OlcSpace.sm), content = content)
}
