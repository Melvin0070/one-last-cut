package com.onelastcut.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcShapes
import com.onelastcut.app.design.OlcTone

@Composable
internal fun StudioBrand() {
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(Modifier.size(32.dp).background(OlcColors.Marigold, OlcShapes.button)) {
            val unit = size.width / 32
            for (y in listOf(10f, 22f)) {
                drawCircle(OlcColors.Ink, 5 * unit, Offset(9 * unit, y * unit))
                drawCircle(OlcColors.Marigold, 2 * unit, Offset(9 * unit, y * unit))
                drawLine(OlcColors.Ink, Offset(11 * unit, y * unit), Offset(27 * unit, (32 - y) * unit), 3 * unit)
            }
        }
        Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        OlcPill(stringResource(R.string.offline), tone = OlcTone.Positive)
    }
}

@Composable
internal fun PatternPanel(height: Int) {
    Image(
        painterResource(R.drawable.tailor), null,
        Modifier.fillMaxWidth().height(height.dp).clip(OlcShapes.card),
        contentScale = ContentScale.Crop,
    )
}

@Composable
private fun PaperPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = OlcShapes.card,
        color = OlcColors.Wash.copy(alpha = 0.94f),
        contentColor = OlcColors.Ink,
        shadowElevation = 5.dp,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.65f)),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), content = content)
    }
}

@Composable
private fun TapeEdge() {
    Canvas(Modifier.fillMaxWidth().height(30.dp)) {
        val gap = 6.dp.toPx()
        repeat((size.width / gap).toInt() + 1) { index ->
            val tick = when {
                index % 10 == 0 -> 26.dp
                index % 5 == 0 -> 18.dp
                else -> 10.dp
            }
            val x = index * gap
            drawLine(OlcColors.Paper, Offset(x, size.height), Offset(x, size.height - tick.toPx()), 2.dp.toPx())
        }
    }
}

@Composable
private fun SceneAction(text: String, onClick: () -> Unit, primary: Boolean) {
    Button(
        onClick,
        modifier = Modifier.heightIn(min = 56.dp),
        shape = OlcShapes.button,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) Color.White else Color(0xAA103664),
            contentColor = if (primary) OlcColors.Ink else Color.White,
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
internal fun StudioLanding(
    onCreate: () -> Unit,
    onDemo: () -> Unit,
    onLanguage: () -> Unit,
    tools: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(OlcColors.Paper).verticalScroll(rememberScrollState())) {
        val minimum = 380.dp
        Box(Modifier.fillMaxWidth().heightIn(min = minimum), propagateMinConstraints = true) {
            Image(
                painterResource(R.drawable.tailor), null,
                Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            )
            val shade = 0.74f
            val sky = Color(0xFF0C3262).copy(alpha = shade)
            val fade = Brush.verticalGradient(
                0f to sky, 0.66f to sky,
                0.97f to Color.Transparent,
            )
            Box(Modifier.matchParentSize().background(fade))
            Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                Box(Modifier.padding(14.dp)) { PaperPanel { StudioBrand() } }
                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(
                        stringResource(R.string.live_orders),
                        style = MaterialTheme.typography.displaySmall,
                        color = Color.White,
                        letterSpacing = (-1.4).sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.live_flat),
                        color = Color.White, style = MaterialTheme.typography.bodyLarge,
                    )
                    Spacer(Modifier.height(20.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SceneAction(stringResource(R.string.live_new), onCreate, true)
                        SceneAction(stringResource(R.string.live_try), onDemo, false)
                        SceneAction(stringResource(R.string.live_language), onLanguage, false)
                    }
                }
                Spacer(Modifier.weight(1f).heightIn(min = 72.dp))
                TapeEdge()
            }
        }
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            tools()
        }
    }
}

@Composable
internal fun SeamProgress(step: Int, count: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) {
            Spacer(Modifier.weight(1f).height(4.dp).background(if (it < step) OlcColors.Marigold else OlcColors.Line))
        }
    }
}
