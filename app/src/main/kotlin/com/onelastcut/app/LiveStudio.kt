package com.onelastcut.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcPage
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcShapes
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Um
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date

@Composable
internal fun LiveStudio(model: LiveOrders, onDemo: () -> Unit) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val ticket = model.active
    var setup by rememberSaveable { mutableStateOf(false) }
    if (setup && ticket != null) {
        ScanSetup(model) { setup = false }
        return
    }
    androidx.compose.runtime.LaunchedEffect(ticket?.id) {
        if (ticket != null) creating = false
    }
    val activity = androidx.activity.compose.LocalActivity.current
    val light = creating || ticket != null
    androidx.compose.runtime.SideEffect {
        activity?.let {
            androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView)
                .isAppearanceLightStatusBars = light
        }
    }
    BackHandler(enabled = ticket != null || creating || model.busy) {
        if (!model.busy) {
            if (creating) creating = false else model.back()
        }
    }
    if (ticket == null && !creating) {
        StudioLanding({ if (!model.busy) creating = true }, { if (!model.busy) onDemo() }) {
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            model.error?.let { Text(it, color = OlcColors.Negative) }
            if (model.orders.isEmpty()) {
                Text("Start with a photo", style = MaterialTheme.typography.titleLarge)
                Text("Scan a plain rectangle with markers or measure with a tape.")
            }
            model.orders.forEach { item ->
                key(item.id) { OrderRow(item, { model.open(item) }, { model.delete(item) }) }
            }
        }
        return
    }
    if (ticket == null) {
        NewOrder(model.busy, model.error, model::create) { creating = false }
        return
    }
    key(ticket.id, ticket.step) {
        var confirmed by remember(model.checkSession) { mutableStateOf(false) }
        val input = model.draft ?: ticket.input
        val entry = OrderEntryState(values = input.values)
        val option = ticket.chosen
        val shapes = model.layouts[ticket.selection].orEmpty()
        val step = ticket.step
        val blocked = model.busy
        OlcPage(bottomBar = {
            model.error?.let { Text(it, color = OlcColors.Negative) }
            if (blocked && step != LiveStep.MARK) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    when (step) {
                        LiveStep.SIZE -> "Checking layouts…"
                        LiveStep.PHOTO, LiveStep.CLOTH -> "Reading cloth…"
                        else -> "Saving…"
                    },
                )
            } else {
                when (step) {
                    LiveStep.CLOTH -> PrimaryAction({ model.cloth(input) }, confirmed && input.measured) {
                        Text("Enter blouse measurements")
                    }
                    LiveStep.SIZE -> PrimaryAction(
                        { model.plan(input) },
                        entry.checked().order != null &&
                            input.validSleeves && (input.alternate.isBlank() || input.order(true) != null),
                    ) {
                        Text("Find layouts")
                    }
                    LiveStep.CUSTOMER -> {
                        PrimaryAction({ model.respond(true) }) { Text("Approve this layout") }
                        SecondaryAction({ model.respond(false) }) { Text("Choose another") }
                    }
                    LiveStep.CHECK -> {
                        PrimaryAction(model::confirm, confirmed) { Text("Start marking") }
                        SecondaryAction(model::edit) { Text("Change cloth or measurements") }
                    }
                    LiveStep.MARK -> {
                        val total = shapes.sumOf { it.outline.vertices.size }
                        PrimaryAction({ model.advance(1) }, !blocked) {
                            Text(if (ticket.point + 1 == total) "Finish marking" else "Next point")
                        }
                        SecondaryAction({ model.advance(-1) }, !blocked && ticket.point > 0) {
                            Text("Previous point")
                        }
                    }
                    LiveStep.DONE -> PrimaryAction(model::home) { Text("All orders") }
                    else -> Unit
                }
            }
        }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (step !in setOf(LiveStep.CUSTOMER, LiveStep.DONE)) {
                    TextButton(model::back, enabled = !blocked) {
                        Text(
                            when (step) {
                                LiveStep.CLOTH -> "Retake"
                                LiveStep.LAYOUT -> "Edit"
                                else -> "Back"
                            },
                        )
                    }
                }
                Text(ticket.reference, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton(model::home, enabled = !blocked) { Text("Orders") }
            }
            SeamProgress(step.ordinal + 1, LiveStep.entries.size)
            Text(step.title, style = MaterialTheme.typography.headlineLarge)
            when (step) {
                LiveStep.PHOTO -> if (!blocked) {
                    TextButton({ setup = true }) {
                        Text(if (model.table == null) "Set up automatic measurement" else "Marker table · Settings")
                    }
                    OrderCamera(model.table != null, model::capture)
                }
                LiveStep.CLOTH -> {
                    val scan = ticket.scan
                    ScanImage(model.preview, scan?.corners.orEmpty())
                    if (scan?.grain != null) {
                        Text("Estimated · ${scan.grain} × ${scan.width} mm")
                        Detail("Check the outline and correct either value below. Accuracy not yet measured.")
                    } else {
                        Detail(scan?.message ?: "Enter tape measurements or scan the photo.")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Dimension("Grain · mm", input.length, Modifier.weight(1f)) {
                            confirmed = false
                            model.update(input.copy(length = it))
                        }
                        Dimension("Width · mm", input.width, Modifier.weight(1f)) {
                            confirmed = false
                            model.update(input.copy(width = it))
                        }
                    }
                    ConfirmLine(
                        "I checked both dimensions. Plain rectangle, no flaws, holes, borders or directional print.",
                        confirmed,
                    ) {
                        confirmed = it
                    }
                    Detail("Usable edges only · Round down · Max 5,000 mm")
                    Row {
                        TextButton({ setup = true }, enabled = !blocked) { Text("Marker setup") }
                        if (model.table != null) {
                            TextButton({
                                confirmed = false
                                model.scanAgain()
                            }, enabled = !blocked) { Text("Rescan photo") }
                        }
                    }
                }
                LiveStep.SIZE -> {
                    OrderEntryForm(entry) { model.update(input.copy(values = it.values)) }
                    OutlinedTextField(
                        input.alternate, { if (it.length <= 8) model.update(input.copy(alternate = it)) },
                        Modifier.fillMaxWidth(), label = { Text("Shorter sleeve · in (optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                    )
                    if (input.alternate.isNotBlank() && entry.checked().order != null) {
                        if (!input.validSleeves || input.order(true) == null) {
                            Text("Enter a valid shorter length or leave blank.", color = OlcColors.Negative)
                        } else {
                            Detail("Alternative · ${quarterInput(input.alternate)?.text} in")
                        }
                    }
                    Detail("Allowances · Side and hem 1½ in, shoulder 1 in, neck and armhole ½ in.")
                }
                LiveStep.LAYOUT -> {
                    val scan = ticket.scan
                    val source = when {
                        scan?.grain == null -> "Manual"
                        scan.applyTo(input) == input -> "Camera · confirmed"
                        else -> "Camera · corrected"
                    }
                    Detail("$source · ${input.length} × ${input.width} mm · 10 mm edge guard · 3 mm gap")
                    Detail("Accuracy not yet measured")
                    ticket.options.forEachIndexed { index, row ->
                        OlcCard {
                            Text("${row.sleeve} in sleeves", style = MaterialTheme.typography.titleLarge)
                            val layout = model.layouts[index]
                            if (layout != null) {
                                OlcPill("Verified on entered dimensions", tone = OlcTone.Positive)
                                PlanDrawing(input, layout)
                                PrimaryAction({ model.choose(index) }, !blocked) { Text("Show customer") }
                            } else {
                                OlcPill(row.message, tone = OlcTone.Warning)
                                Detail("No verified layout. Review sizes or try another sleeve length.")
                            }
                        }
                    }
                    SecondaryAction({ model.planAgain() }, !blocked) { Text("Check again") }
                }
                LiveStep.CUSTOMER, LiveStep.CHECK, LiveStep.DONE -> {
                    ticket.approved?.let { OlcPill("Approved · ${date(it)}", tone = OlcTone.Positive) }
                    Text("Darted blouse · ${option?.sleeve} in sleeves", style = MaterialTheme.typography.titleLarge)
                    if (step == LiveStep.CUSTOMER) {
                        if (option?.shorter == true) {
                            val original = input.values.getValue(OrderField.SLEEVE_LENGTH)
                            Detail("Shortened from ${quarterInput(original)?.text} in to ${option.sleeve} in")
                        }
                        OrderImage(model.preview)
                    }
                    PlanDrawing(input, shapes)
                    Detail("Single layer · ${input.length} × ${input.width} mm · Four pieces")
                    if (step == LiveStep.CHECK) {
                        Text("Top left is zero. Grain runs right along the selvedge. Width runs down.")
                        ConfirmLine("I checked the same uncut cloth, edges and measurements.", confirmed) {
                            confirmed = it
                        }
                        Detail("If anything changed, edit the order and get fresh approval.")
                    }
                    if (step == LiveStep.CUSTOMER) Detail("Your response is saved with this order on this phone.")
                    if (step == LiveStep.DONE) Text("Check every outline against the pattern before cutting.")
                }
                LiveStep.MARK -> MarkPoint(ticket, shapes)
            }
        }
    }
}

private fun date(time: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

@Composable
private fun OrderRow(item: LiveTicket, open: () -> Unit, delete: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    OlcCard(onClick = open) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.reference, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton({ confirm = true }) { Text("Delete", color = OlcColors.Negative) }
        }
        Detail("${item.resume().step.title} · ${date(item.created)}")
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete ${item.reference}?") },
            text = { Text("This removes the photo, measurements and approval from this phone.") },
            confirmButton = {
                TextButton({
                    confirm = false
                    delete()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun NewOrder(busy: Boolean, error: String?, create: (String) -> Unit, exit: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var consent by rememberSaveable { mutableStateOf(false) }
    OlcPage(bottomBar = {
        PrimaryAction({ create(name) }, !busy && consent && name.isNotBlank()) { Text("Create order & open camera") }
        SecondaryAction(exit, !busy) { Text("Cancel") }
    }) {
        Text("New order", style = MaterialTheme.typography.headlineLarge)
        PatternPanel(150)
        OutlinedTextField(
            name, { if (it.length <= 40) name = it }, Modifier.fillMaxWidth(),
            label = { Text("Order reference") }, singleLine = true,
        )
        Text("Plain darted blouse · Flat cloth")
        Detail("Photo, sizes and approval stay on this phone until deleted. Use an order number instead of a name.")
        ConfirmLine("Customer agrees to capture and storage", consent) { consent = it }
        error?.let { Text(it, color = OlcColors.Negative) }
    }
}

@Composable
private fun Dimension(label: String, value: String, modifier: Modifier = Modifier, change: (String) -> Unit) {
    OutlinedTextField(
        value, { if (it.length <= 4 && it.all(Char::isDigit)) change(it) }, modifier,
        label = {
            Text(label)
        }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun ConfirmLine(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, null)
        Text(label, Modifier.padding(10.dp))
    }
}

@Composable
private fun OrderImage(photo: android.graphics.Bitmap?) {
    if (photo != null) {
        Image(
            photo.asImageBitmap(), "Captured cloth",
            Modifier.fillMaxWidth().height(180.dp)
                .clip(OlcShapes.card).background(OlcColors.WashStrong),
        )
    }
}

@Composable
private fun Detail(text: String) {
    Text(text, color = OlcColors.MutedInk, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ColumnScope.MarkPoint(ticket: LiveTicket, shapes: List<Outline>) {
    val points = shapes.flatMap { shape -> shape.outline.vertices.mapIndexed { i, p -> Triple(shape, i, p) } }
    val (shape, index, point) = points[ticket.point]
    val name = when (shape.id) {
        "sleeve_r" -> "Right sleeve"
        "sleeve" -> "Left sleeve"
        else -> shape.id.replaceFirstChar { it.uppercase() }
    }
    Text("$name · ${index + 1} of ${shape.outline.vertices.size}", style = MaterialTheme.typography.titleLarge)
    LinearProgressIndicator(
        progress = { ticket.point.toFloat() / points.size },
        modifier = Modifier.fillMaxWidth(),
        color = OlcColors.Marigold,
    )
    PlanDrawing(ticket.input, shapes, point, shape.id)
    OlcCard {
        Text("From left   ${mm(point.x)} mm", style = MaterialTheme.typography.titleMedium)
        Text("From top   ${mm(point.y)} mm", style = MaterialTheme.typography.titleMedium)
    }
    Detail("From the same top-left corner · Grain →")
    Text(
        if (index == shape.outline.vertices.lastIndex) {
            "Close this outline back to its first point."
        } else {
            "Mark the highlighted outline point."
        },
    )
    Detail("Cut outline only. Check curves, darts and seams against the pattern.")
}

private fun mm(distance: Um) = BigDecimal.valueOf(distance.value, 3).stripTrailingZeros().toPlainString()

@Composable
private fun PlanDrawing(input: TapeInput, shapes: List<Outline>, point: PointUm? = null, active: String? = null) {
    Canvas(Modifier.fillMaxWidth().height(192.dp).clip(OlcShapes.card).background(OlcColors.WashStrong)) {
        val length = input.length.toFloat() * 1000
        val width = input.width.toFloat() * 1000
        val scale = minOf((size.width - 32.dp.toPx()) / length, (size.height - 32.dp.toPx()) / width)
        val area = Size(length * scale, width * scale)
        val start = Offset((size.width - area.width) / 2, (size.height - area.height) / 2)
        fun xy(p: PointUm) = start + Offset(p.x.value * scale, p.y.value * scale)
        drawRect(Color.White, start, area)
        drawRect(OlcColors.MutedInk, start, area, style = Stroke(1.dp.toPx()))
        shapes.forEachIndexed { i, piece ->
            val path = Path()
            piece.outline.vertices.forEachIndexed { j, p ->
                val v = xy(p)
                if (j == 0) path.moveTo(v.x, v.y) else path.lineTo(v.x, v.y)
            }
            path.close()
            val fill = if (active != null && active != piece.id) {
                OlcColors.WashStrong
            } else if (i % 2 == 0) {
                OlcColors.Marigold
            } else {
                OlcColors.WarningWash
            }
            drawPath(path, fill)
            drawPath(path, OlcColors.Ink, style = Stroke(1.dp.toPx()))
        }
        drawCircle(OlcColors.Ink, 3.dp.toPx(), start)
        if (point != null) {
            val target = xy(point)
            drawLine(OlcColors.Sky, target, Offset(target.x, start.y), 1.dp.toPx())
            drawLine(OlcColors.Sky, target, Offset(start.x, target.y), 1.dp.toPx())
            drawCircle(Color.White, 7.dp.toPx(), target)
            drawCircle(OlcColors.Sky, 5.dp.toPx(), target)
        }
    }
}
