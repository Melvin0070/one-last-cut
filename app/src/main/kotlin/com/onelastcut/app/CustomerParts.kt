package com.onelastcut.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcShapes
import com.onelastcut.app.design.OlcSpace

/** One step larger than the tailor's screens (UX spec 7.1): the customer reads it at arm's length. */
internal val customerText: TextStyle
    @Composable get() = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 28.sp)

/** Shows whose turn it is on every customer screen, with the language within reach. */
@Composable
internal fun CustomerPage(
    onLanguage: () -> Unit,
    canChangeLanguage: Boolean,
    practice: Boolean,
    bottomBar: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    // Pinned buttons grow with the text. Where they would cover the cloth, they follow the page instead.
    val pinned = height / LocalDensity.current.fontScale >= 560.dp
    Scaffold(
        containerColor = OlcColors.Paper,
        topBar = {
            Row(
                Modifier.fillMaxWidth().background(OlcColors.Marigold).statusBarsPadding()
                    .padding(start = OlcSpace.page, end = OlcSpace.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.customer_band), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, color = OlcColors.Ink,
                )
                TextButton(onLanguage, Modifier.heightIn(min = 56.dp), enabled = canChangeLanguage) {
                    Text(
                        stringResource(R.string.live_language),
                        style = MaterialTheme.typography.titleMedium, color = OlcColors.Ink,
                    )
                }
            }
        },
        bottomBar = {
            if (pinned) {
                Surface(color = OlcColors.Paper, shadowElevation = 2.dp) {
                    Column(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(OlcSpace.md),
                        verticalArrangement = Arrangement.spacedBy(OlcSpace.sm), content = bottomBar,
                    )
                }
            }
        },
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState())
                .padding(horizontal = OlcSpace.page, vertical = OlcSpace.md),
            verticalArrangement = Arrangement.spacedBy(OlcSpace.md),
        ) {
            if (practice) {
                Text(
                    stringResource(R.string.sample_banner),
                    style = MaterialTheme.typography.titleSmall, color = OlcColors.Warning,
                )
            }
            content()
            if (!pinned) bottomBar()
        }
    }
}

@Composable
internal fun CustomerTitle(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
}

@Composable
internal fun Working(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(OlcSpace.sm)) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(text, style = customerText)
    }
}

private const val MAX_ZOOM = 4f
private const val ZOOM_STEP = 1.5f

@Stable
private class Zoom {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    var size = IntSize.Zero

    /** Keeps [centre] under the fingers, and the picture over its frame. */
    fun by(factor: Float, pan: Offset = Offset.Zero, centre: Offset = Offset.Zero) {
        val next = (scale * factor).coerceIn(1f, MAX_ZOOM)
        val moved = (offset - centre) * (next / scale) + centre + pan
        val reach = Offset(size.width * (next - 1) / 2, size.height * (next - 1) / 2)
        scale = next
        offset = Offset(moved.x.coerceIn(-reach.x, reach.x), moved.y.coerceIn(-reach.y, reach.y))
    }

    fun whole() {
        scale = 1f
        offset = Offset.Zero
    }
}

/** The picture with pinch and drag. Every gesture has a button (US-902). */
@Composable
internal fun ZoomablePicture(picture: CustomerPicture.Ready, description: String, maxHeight: Dp) {
    val zoom = remember(picture) { Zoom() }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.clip(OlcShapes.card).background(OlcColors.WashStrong).fillMaxWidth()
                .pointerInput(zoom) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            // One finger on the whole picture still scrolls the page.
                            if (event.changes.count { it.pressed } >= 2 || zoom.scale > 1f) {
                                val middle = Offset(size.width / 2f, size.height / 2f)
                                val at = event.calculateCentroid()
                                val centre = if (at == Offset.Unspecified) Offset.Zero else at - middle
                                zoom.by(event.calculateZoom(), event.calculatePan(), centre)
                                for (change in event.changes) if (change.positionChanged()) change.consume()
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                picture.image, description,
                Modifier.fillMaxWidth().heightIn(max = maxHeight).onSizeChanged { zoom.size = it }.graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.offset.x
                    translationY = zoom.offset.y
                },
                contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(OlcSpace.sm), verticalAlignment = Alignment.CenterVertically) {
            ZoomButton("−", stringResource(R.string.customer_zoom_out), zoom.scale > 1f) { zoom.by(1 / ZOOM_STEP) }
            ZoomButton("+", stringResource(R.string.customer_zoom_in), zoom.scale < MAX_ZOOM) { zoom.by(ZOOM_STEP) }
            val whole = stringResource(R.string.customer_zoom_whole)
            ZoomButton(whole, whole, zoom.scale > 1f, zoom::whole)
        }
    }
}

@Composable
private fun ZoomButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val style = MaterialTheme.typography.run { if (label.length == 1) displaySmall else titleLarge }
    TextButton(
        onClick,
        Modifier.sizeIn(minWidth = 56.dp, minHeight = 56.dp).semantics { contentDescription = description },
        enabled = enabled,
    ) { Text(label, style = style) }
}
