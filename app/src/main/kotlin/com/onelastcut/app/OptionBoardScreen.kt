package com.onelastcut.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onelastcut.core.model.VariantId

// S11 and S12 sit on a dark surface (UX spec S11) so the cloth and the verdict colours carry the screen.
private val Night = Color(0xFF0B0B0C)
private val Card = Color(0xFF17181A)
private val CardRaised = Color(0xFF212327)
private val Hairline = Color(0xFF2E3035)
private val Paper = Color(0xFFF5F5F5)
private val Dim = Color(0xFFA7A9AE)

internal fun toneColor(tone: VerdictTone): Color = when (tone) {
    VerdictTone.FITS -> Color(0xFF3CCB7F)
    VerdictTone.FITS_JOIN -> Color(0xFF5AA9FF)
    VerdictTone.TIGHT -> Color(0xFFF2B33D)
    VerdictTone.NO_FIT -> Color(0xFFFF5A52)
    VerdictTone.NOT_DECIDED -> Color(0xFF9A9CA3)
}

/** Shape plus word, so a verdict never rests on colour alone (UX spec section 4, US-903). */
@Composable
internal fun VerdictChip(tone: VerdictTone, large: Boolean = false) {
    val color = toneColor(tone)
    Row(
        Modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(50))
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(50))
            .padding(horizontal = if (large) 14.dp else 10.dp, vertical = if (large) 8.dp else 5.dp)
            .semantics(mergeDescendants = true) { contentDescription = tone.word }
            .testTag("verdict-${tone.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VerdictShape(tone, if (large) 22 else 16)
        Text(
            tone.word,
            color = color,
            fontWeight = FontWeight.Bold,
            fontSize = if (large) 22.sp else 14.sp,
            letterSpacing = 0.6.sp,
        )
    }
}

@Composable
private fun VerdictShape(tone: VerdictTone, sizeDp: Int) {
    val color = toneColor(tone)
    Canvas(Modifier.size(sizeDp.dp)) {
        val s = size.minDimension
        val stroke = Stroke(width = s * 0.12f)
        when (tone) {
            VerdictTone.FITS -> {
                drawCircle(color)
                tick(Color.Black, s)
            }
            VerdictTone.FITS_JOIN -> {
                drawCircle(color, style = stroke)
                tick(color, s)
                drawLine(
                    color, Offset(0f, s * 0.5f), Offset(s, s * 0.5f), s * 0.08f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(s * 0.12f, s * 0.08f)),
                )
            }
            VerdictTone.TIGHT -> {
                val p = Path().apply {
                    moveTo(s / 2, s * 0.06f)
                    lineTo(s * 0.96f, s * 0.92f)
                    lineTo(s * 0.04f, s * 0.92f)
                    close()
                }
                drawPath(p, color, style = stroke)
                drawLine(color, Offset(s / 2, s * 0.38f), Offset(s / 2, s * 0.64f), s * 0.1f)
                drawCircle(color, s * 0.05f, Offset(s / 2, s * 0.78f))
            }
            VerdictTone.NO_FIT -> {
                drawRect(color)
                drawLine(Color.Black, Offset(s * 0.28f, s * 0.28f), Offset(s * 0.72f, s * 0.72f), s * 0.12f)
                drawLine(Color.Black, Offset(s * 0.72f, s * 0.28f), Offset(s * 0.28f, s * 0.72f), s * 0.12f)
            }
            VerdictTone.NOT_DECIDED -> drawCircle(
                color,
                style = Stroke(s * 0.1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(s * 0.18f, s * 0.12f))),
            )
        }
    }
}

private fun DrawScope.tick(color: Color, s: Float) {
    val p = Path().apply {
        moveTo(s * 0.27f, s * 0.52f)
        lineTo(s * 0.44f, s * 0.68f)
        lineTo(s * 0.74f, s * 0.34f)
    }
    drawPath(p, color, style = Stroke(s * 0.12f))
}

@Composable
private fun BasisLine(text: String) {
    // Never truncated: at large text it wraps (UX spec section 4).
    Text(text, color = Dim, fontSize = 14.sp, fontFamily = FontFamily.Monospace, lineHeight = 19.sp)
}

@Composable
private fun SectionLabel(text: String) {
    Text(text.uppercase(), color = Dim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
}

@Composable
private fun DarkPage(banner: String, title: String, content: @Composable () -> Unit) {
    Scaffold(containerColor = Night) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(banner, color = Dim, fontSize = 14.sp)
            Text(title, color = Paper, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun DarkButton(text: String, primary: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .background(if (primary) Paper else CardRaised, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (primary) Night else Paper, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
    }
}

@Composable
internal fun OptionBoardScreen(
    view: BoardView?,
    failed: Boolean,
    onOpen: (VariantId) -> Unit,
    onRetry: () -> Unit,
    onChangeOrder: (() -> Unit)?,
    onBack: () -> Unit,
) {
    DarkPage(SAMPLE_BANNER, "Options for sample cloth") {
        if (view == null) {
            val message = if (failed) "Not decided: sample check unavailable" else "Checking…"
            Text(message, color = Paper, fontSize = 18.sp)
            if (failed) DarkButton("Try again", primary = false, onClick = onRetry)
            DarkButton("Back", primary = false, onClick = onBack)
            return@DarkPage
        }
        if (view.nothingFits) {
            Text(
                "This cloth can't make this order as asked",
                color = Paper,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Relaxations(view)
        }
        Column(
            Modifier.fillMaxWidth().background(Card, RoundedCornerShape(20.dp)).padding(18.dp).testTag("as-asked"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionLabel(view.asAsked)
            VerdictChip(view.asAskedTone, large = true)
            Text(view.asAskedFigure, color = Paper, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            BasisLine(view.asAskedBasis)
        }
        if (view.computing) {
            Text(
                "Checking… ${view.decidedCount} options decided",
                color = Dim,
                fontSize = 16.sp,
                modifier = Modifier.testTag("computing"),
            )
        }
        SectionLabel("Other ways this cloth can go")
        view.rows.forEach { row -> OptionCard(row, onOpen) }
        if (view.canRetry) {
            DarkButton("Check undecided options again", primary = false, onClick = onRetry)
        }
        if (!view.nothingFits) Relaxations(view)
        if (onChangeOrder != null) DarkButton("Change order", primary = false, onClick = onChangeOrder)
        DarkButton("Back", primary = false, onClick = onBack)
    }
}

@Composable
private fun Relaxations(view: BoardView) {
    if (view.relaxations.isEmpty()) return
    val title = if (view.relaxations.all { it.tone.hasLayout }) "Changes that fit" else "Changes checked"
    SectionLabel(title)
    view.relaxations.forEach { r ->
        Column(
            Modifier.fillMaxWidth().background(Card, RoundedCornerShape(16.dp)).padding(16.dp).testTag("relaxation"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(r.change, color = Paper, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                VerdictChip(r.tone)
                Text(r.figure, color = Paper, fontSize = 15.sp)
            }
            BasisLine(r.basis)
        }
    }
}

@Composable
private fun OptionCard(row: OptionRow, onOpen: (VariantId) -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .background(Card, RoundedCornerShape(18.dp))
            .border(1.dp, Hairline, RoundedCornerShape(18.dp))
            .then(if (row.showsLayout) Modifier.clickable(role = Role.Button) { onOpen(row.id) } else Modifier)
            .padding(16.dp)
            .testTag("option-${row.id.value}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.name,
                color = Paper,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (row.showsLayout) Text("Open ›", color = Paper, fontSize = 15.sp)
        }
        VerdictChip(row.tone)
        Text(row.figure, color = Paper, fontSize = 16.sp)
        row.fix?.let {
            Text(it, color = Dim, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        BasisLine(row.basis)
    }
}

internal data class DetailView(
    val row: OptionRow,
    val preview: ClothPreview?,
)

@Composable
internal fun OptionDetailScreen(
    primary: DetailView,
    second: DetailView?,
    candidates: List<OptionRow>,
    onCompare: (VariantId?) -> Unit,
    onShowCustomer: (() -> Unit)?,
    onBack: () -> Unit,
) {
    var asGarment by remember { mutableStateOf(false) }
    DarkPage(SAMPLE_BANNER, "Option detail") {
        Row(
            Modifier.fillMaxWidth().background(Card, RoundedCornerShape(50)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Segment("On the cloth", !asGarment, { asGarment = false }, Modifier.weight(1f))
            Segment("As the blouse", asGarment, { asGarment = true }, Modifier.weight(1f))
        }
        DetailPanel(primary, asGarment)
        if (second != null) {
            SectionLabel("Compared with")
            DetailPanel(second, asGarment)
            DarkButton("Stop comparing", primary = false) { onCompare(null) }
        } else {
            val others = candidates.filter { it.showsLayout && it.id != primary.row.id }
            if (others.isNotEmpty()) SectionLabel("Compare with")
            others.forEach { other ->
                Row(
                    Modifier.fillMaxWidth().background(Card, RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) { onCompare(other.id) }.padding(14.dp)
                        .testTag("compare-${other.id.value}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(other.name, color = Paper, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    VerdictChip(other.tone)
                }
            }
        }
        if (onShowCustomer != null) DarkButton("Show customer", primary = true, onClick = onShowCustomer)
        DarkButton("Back to options", primary = false, onClick = onBack)
    }
}

@Composable
private fun Segment(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp)
            .background(if (selected) Paper else Color.Transparent, RoundedCornerShape(50))
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) Night else Paper, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
private fun DetailPanel(view: DetailView, asGarment: Boolean) {
    Column(
        Modifier.fillMaxWidth().background(Card, RoundedCornerShape(20.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(view.row.name, color = Paper, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VerdictChip(view.row.tone)
            Text(view.row.figure, color = Paper, fontSize = 15.sp)
        }
        val preview = view.preview
        if (preview == null) {
            // FR-01: a miss never shows a layout.
            Text("No layout to show for this option.", color = Dim, fontSize = 15.sp)
        } else if (asGarment) {
            GarmentDrawing(preview)
        } else {
            ClothDrawing(preview)
        }
        if (preview?.pieces?.any { it.bordered } == true) {
            val names = preview.pieces.filter { it.bordered }.joinToString(", ") { it.name }
            Text(
                "Border (hatched) on: $names",
                color = Paper,
                fontSize = 15.sp,
                modifier = Modifier.testTag("border-on"),
            )
        }
        BasisLine(view.row.basis)
    }
}

private val PieceFill = Color(0xFF34373D)
private val BorderInk = Color(0xFFE7C36A)

@Composable
private fun ClothDrawing(preview: ClothPreview) {
    Canvas(
        Modifier.fillMaxWidth().aspectRatio((preview.width / preview.height).toFloat().coerceIn(0.4f, 2.5f))
            .background(Color(0xFF26282C), RoundedCornerShape(12.dp)).testTag("on-cloth"),
    ) {
        val k = minOf(size.width / preview.width.toFloat(), size.height / preview.height.toFloat())
        fun o(p: DrawPoint) = Offset(p.x.toFloat() * k, p.y.toFloat() * k)
        preview.remnant?.let { r ->
            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
            drawPath(polygon(r.map(::o)), Dim, style = Stroke(2f, pathEffect = dash))
        }
        preview.pieces.forEachIndexed { i, piece ->
            drawPiece(piece.outline.map(::o), piece.hem?.let { o(it.first) to o(it.second) }, i + 1)
        }
        preview.folds.forEach { (a, b) ->
            drawLine(Paper, o(a), o(b), 3f)
            drawLine(Paper, o(a) + Offset(0f, 6f), o(b) + Offset(0f, 6f), 3f)
        }
    }
}

/** Front then back, each piece in its own seam frame with the hem down, so the border shows where it is worn. */
@Composable
private fun GarmentDrawing(preview: ClothPreview) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("Front" to "back", "Back" to "front").forEach { (label, exclude) ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, color = Dim, fontSize = 14.sp)
                val shown = preview.pieces.filter { it.name != exclude }
                Canvas(
                    Modifier.fillMaxWidth().aspectRatio(0.8f)
                        .background(Color(0xFF26282C), RoundedCornerShape(12.dp)),
                ) {
                    shown.forEachIndexed { i, piece ->
                        val xs = piece.garmentOutline.map { it.x }
                        val ys = piece.garmentOutline.map { it.y }
                        val w = (xs.max() - xs.min()).toFloat()
                        val h = (ys.max() - ys.min()).toFloat()
                        val body = piece.name == "front" || piece.name == "back"
                        val slotX = if (body) {
                            size.width * 0.25f
                        } else if (i % 2 == 0) {
                            0f
                        } else {
                            size.width * 0.75f
                        }
                        val slot = Offset(slotX, size.height * 0.05f)
                        val boxW = if (body) size.width * 0.5f else size.width * 0.25f
                        val k = minOf(boxW / w, size.height * 0.9f / h)
                        fun o(p: DrawPoint) =
                            slot + Offset((p.x - xs.min()).toFloat() * k, (p.y - ys.min()).toFloat() * k)
                        drawPiece(
                            piece.garmentOutline.map(::o), piece.garmentHem?.let { o(it.first) to o(it.second) }, null,
                        )
                    }
                }
            }
        }
    }
}

private fun polygon(points: List<Offset>) = Path().apply {
    points.firstOrNull()?.let { moveTo(it.x, it.y) }
    points.drop(1).forEach { lineTo(it.x, it.y) }
    close()
}

private fun DrawScope.drawPiece(points: List<Offset>, hem: Pair<Offset, Offset>?, number: Int?) {
    val path = polygon(points)
    drawPath(path, PieceFill)
    drawPath(path, Paper, style = Stroke(2.5f))
    if (hem != null) {
        // Hatched band along the hem edge: edge-border is drawn by pattern as well as colour.
        val (a, b) = hem
        val centre = Offset(points.map { it.x }.average().toFloat(), points.map { it.y }.average().toFloat())
        val mid = (a + b) / 2f
        val inward = (centre - mid).let { it / it.getDistance().coerceAtLeast(1f) } * 14f
        drawLine(BorderInk, a, b, 6f)
        val steps = 10
        for (i in 0..steps) {
            val p = a + (b - a) * (i / steps.toFloat())
            drawLine(BorderInk, p, p + inward + (b - a) * (0.04f), 2f)
        }
    }
    if (number != null) {
        val c = Offset(points.map { it.x }.average().toFloat(), points.map { it.y }.average().toFloat())
        drawCircle(Paper, 13f, c)
        drawCircle(Night, 10f, c)
    }
}

// The verdicts are computed on the phone, but the cloth is a bundled sample, so nothing here is a measurement.
private const val SAMPLE_BANNER = "BUNDLED SAMPLE · Solved on this phone · Not measured · Do not cut"
