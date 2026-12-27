package com.onelastcut.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcPage
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcShapes
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.PointUm
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun LiveStudio(model: LiveOrders, onDemo: () -> Unit, onProbe: () -> Unit, onLanguage: () -> Unit) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val ticket = model.active
    var setup by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(ticket?.id) {
        if (ticket != null) creating = false
    }
    val activity = androidx.activity.compose.LocalActivity.current
    val light = setup || creating || ticket != null
    androidx.compose.runtime.SideEffect {
        activity?.let {
            androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView)
                .isAppearanceLightStatusBars = light
        }
    }
    if (setup) {
        ScanSetup(model) { setup = false }
        return
    }
    BackHandler(enabled = ticket != null || creating || model.busy) {
        if (!model.busy) {
            if (creating) creating = false else model.back()
        }
    }
    if (ticket == null && !creating) {
        StudioLanding({ if (!model.busy) creating = true }, model::practice, onLanguage) {
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            model.error?.let { Text(stringResource(it), color = OlcColors.Negative) }
            if (model.orders.isEmpty()) {
                Text(stringResource(R.string.live_first), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.live_intro))
                Detail(stringResource(R.string.live_help))
            } else {
                Text(stringResource(R.string.live_saved), style = MaterialTheme.typography.titleLarge)
            }
            model.orders.forEach { item ->
                key(item.id) { OrderRow(item, { model.open(item) }, { model.delete(item) }) }
            }
            StudioRecords(model)
            androidx.compose.material3.HorizontalDivider()
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onDemo, enabled = !model.busy) { Text(stringResource(R.string.live_four)) }
                TextButton({ setup = true }, enabled = !model.busy) { Text(stringResource(R.string.live_setup)) }
                TextButton(onProbe, enabled = !model.busy) { Text(stringResource(R.string.story_action_probe)) }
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
            if (ticket.practice) {
                Text(stringResource(R.string.sample_banner), color = OlcColors.Warning)
            }
            model.error?.let { Text(stringResource(it), color = OlcColors.Negative) }
            if (blocked && step != LiveStep.MARK) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    when (step) {
                        LiveStep.SIZE -> stringResource(R.string.live_checking)
                        LiveStep.PHOTO, LiveStep.CLOTH -> stringResource(R.string.live_reading)
                        else -> stringResource(R.string.live_saving)
                    },
                )
            } else {
                when (step) {
                    LiveStep.CLOTH -> PrimaryAction({ model.cloth(input) }, confirmed && input.measured) {
                        Text(stringResource(R.string.live_enter))
                    }
                    LiveStep.SIZE -> PrimaryAction(
                        { model.plan(input) },
                        entry.checked().order != null &&
                            input.validSleeves && (input.alternate.isBlank() || input.order(true) != null),
                    ) {
                        Text(stringResource(R.string.live_find))
                    }
                    LiveStep.CUSTOMER -> {
                        PrimaryAction({ model.respond(true) }) {
                            val label = if (ticket.practice) R.string.sample_approve else R.string.live_approve
                            Text(stringResource(label))
                        }
                        SecondaryAction({ model.respond(false) }) { Text(stringResource(R.string.live_another)) }
                    }
                    LiveStep.CHECK -> {
                        PrimaryAction(model::confirm, confirmed) { Text(stringResource(R.string.live_start)) }
                        SecondaryAction(model::edit) { Text(stringResource(R.string.live_change)) }
                    }
                    LiveStep.MARK -> {
                        val total = shapes.sumOf { it.outline.vertices.size }
                        PrimaryAction({ model.advance(1) }, !blocked) {
                            val last = ticket.point + 1 == total
                            Text(stringResource(if (last) R.string.live_finish else R.string.live_next))
                        }
                        SecondaryAction({ model.advance(-1) }, !blocked && ticket.point > 0) {
                            Text(stringResource(R.string.live_previous))
                        }
                    }
                    LiveStep.DONE -> PrimaryAction(model::home) { Text(stringResource(R.string.live_all)) }
                    else -> Unit
                }
            }
        }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (step !in setOf(LiveStep.CUSTOMER, LiveStep.DONE) && !(ticket.tapeOnly && step == LiveStep.CLOTH)) {
                    TextButton(model::back, enabled = !blocked) {
                        Text(
                            when (step) {
                                LiveStep.CLOTH -> stringResource(R.string.live_retake)
                                LiveStep.LAYOUT -> stringResource(R.string.live_edit)
                                else -> stringResource(R.string.live_back)
                            },
                        )
                    }
                }
                val title = if (ticket.practice) stringResource(R.string.live_practice) else ticket.reference
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton(model::home, enabled = !blocked) { Text(stringResource(R.string.live_list)) }
            }
            SeamProgress(step.ordinal + 1, LiveStep.entries.size)
            Text(stringResource(step.title), style = MaterialTheme.typography.headlineLarge)
            when (step) {
                LiveStep.PHOTO -> if (!blocked) {
                    TextButton({ setup = true }) {
                        val label = if (model.table == null) R.string.live_auto else R.string.live_settings
                        Text(stringResource(label))
                    }
                    OrderCamera(model.table != null, model::capture)
                    if (ticket.photo == null && ticket.consentAt != null) {
                        SecondaryAction(model::switchToTape) { Text(stringResource(R.string.live_tape)) }
                    }
                }
                LiveStep.CLOTH -> {
                    val scan = ticket.scan
                    ScanImage(model.preview, scan?.corners.orEmpty())
                    if (scan?.grain != null) {
                        Text(stringResource(R.string.live_estimate, scan.grain, scan.width.toString()))
                        Detail(stringResource(R.string.live_correct))
                    } else {
                        Detail(scan?.let { scanMessage(it) } ?: stringResource(R.string.live_direction))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Dimension(stringResource(R.string.live_grain), input.length, Modifier.weight(1f)) {
                            confirmed = false
                            model.update(input.copy(length = it))
                        }
                        Dimension(stringResource(R.string.live_width), input.width, Modifier.weight(1f)) {
                            confirmed = false
                            model.update(input.copy(width = it))
                        }
                    }
                    ConfirmLine(stringResource(R.string.live_block), input.flaw != null) { add ->
                        confirmed = false
                        model.update(input.copy(flaw = if (add) FlawBox() else null))
                    }
                    input.flaw?.let { box ->
                        Detail(stringResource(R.string.live_block_help))
                        fun editBox(next: FlawBox) {
                            confirmed = false
                            model.update(input.copy(flaw = next))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Dimension(stringResource(R.string.live_left), box.left, Modifier.weight(1f)) {
                                editBox(box.copy(left = it))
                            }
                            Dimension(stringResource(R.string.live_right), box.right, Modifier.weight(1f)) {
                                editBox(box.copy(right = it))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Dimension(stringResource(R.string.live_top), box.top, Modifier.weight(1f)) {
                                editBox(box.copy(top = it))
                            }
                            Dimension(stringResource(R.string.live_bottom), box.bottom, Modifier.weight(1f)) {
                                editBox(box.copy(bottom = it))
                            }
                        }
                        if (input.measured) {
                            PlanDrawing(input, emptyList())
                        } else {
                            Detail(stringResource(R.string.live_invalid_box))
                        }
                    }
                    ConfirmLine(
                        stringResource(R.string.live_confirm),
                        confirmed,
                    ) {
                        confirmed = it
                    }
                    Detail(stringResource(R.string.live_edges))
                    if (!ticket.tapeOnly) {
                        Row {
                            TextButton({ setup = true }, enabled = !blocked) {
                                Text(stringResource(R.string.live_setup))
                            }
                            if (model.table != null) {
                                TextButton({
                                    confirmed = false
                                    model.scanAgain()
                                }, enabled = !blocked) { Text(stringResource(R.string.live_rescan)) }
                            }
                        }
                    }
                }
                LiveStep.SIZE -> {
                    OrderEntryForm(entry) { model.update(input.copy(values = it.values)) }
                    OutlinedTextField(
                        input.alternate, { if (it.length <= 8) model.update(input.copy(alternate = it.asciiDigits())) },
                        Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.live_shorter)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                    )
                    if (input.alternate.isNotBlank() && entry.checked().order != null) {
                        if (!input.validSleeves || input.order(true) == null) {
                            Text(stringResource(R.string.live_short_invalid), color = OlcColors.Negative)
                        } else {
                            Detail(stringResource(R.string.live_alt, quarterInput(input.alternate)?.text.orEmpty()))
                        }
                    }
                    Detail(stringResource(R.string.live_allowance))
                }
                LiveStep.LAYOUT -> {
                    val scan = ticket.scan
                    val source = when {
                        scan?.grain == null -> stringResource(R.string.live_manual)
                        scan.applyTo(input) == input -> stringResource(R.string.live_confirmed)
                        else -> stringResource(R.string.live_corrected)
                    }
                    Detail(stringResource(R.string.live_basis, source, input.length, input.width))
                    if (scan?.grain != null) Detail(stringResource(R.string.live_accuracy))
                    val texture = previewTexture(ticket, model.preview)
                    val comparable = ticket.options.size == 2 && model.layouts.size == 2
                    var compare by remember { mutableStateOf(false) }
                    if (comparable) {
                        SecondaryAction({ compare = !compare }) {
                            Text(stringResource(if (compare) R.string.live_expand else R.string.live_compare))
                        }
                    }
                    if (comparable && compare) {
                        LayoutComparison(ticket, model.layouts, texture, blocked, model::choose)
                    } else {
                        ticket.options.forEachIndexed { index, row ->
                            OlcCard {
                                val label = stringResource(R.string.live_sleeves, row.sleeve)
                                Text(label, style = MaterialTheme.typography.titleLarge)
                                val layout = model.layouts[index]
                                if (layout != null) {
                                    OlcPill(stringResource(R.string.live_verified), tone = OlcTone.Positive)
                                    PlanDrawing(input, layout, texture = texture)
                                    Detail(row.adviceText())
                                    PrimaryAction({ model.choose(index) }, !blocked) {
                                        Text(stringResource(R.string.live_show))
                                    }
                                } else {
                                    OlcPill(row.statusText(), tone = OlcTone.Warning)
                                    Detail(row.adviceText())
                                }
                            }
                        }
                    }
                    SecondaryAction({ model.planAgain() }, !blocked) { Text(stringResource(R.string.live_again)) }
                }
                LiveStep.CUSTOMER, LiveStep.CHECK, LiveStep.DONE -> {
                    ticket.approved?.let {
                        val label = if (ticket.practice) {
                            stringResource(R.string.sample_approved)
                        } else {
                            stringResource(R.string.live_approved, date(it))
                        }
                        OlcPill(label, tone = OlcTone.Positive)
                    }
                    val choice = stringResource(R.string.live_choice, option?.sleeve.orEmpty())
                    Text(choice, style = MaterialTheme.typography.titleLarge)
                    if (step == LiveStep.CUSTOMER) {
                        if (option?.shorter == true) {
                            val original = input.values.getValue(OrderField.SLEEVE_LENGTH)
                            val length = quarterInput(original)?.text.orEmpty()
                            Detail(stringResource(R.string.live_change_size, length, option.sleeve))
                        }
                        if (ticket.photo != null) OrderImage(model.preview)
                    }
                    val texture = if (step == LiveStep.CUSTOMER) previewTexture(ticket, model.preview) else null
                    PlanDrawing(input, shapes, texture = texture)
                    Detail(stringResource(R.string.live_layer, input.length, input.width))
                    if (step == LiveStep.CHECK) {
                        if (ticket.photo != null) OrderImage(model.preview)
                        Text(stringResource(R.string.live_zero))
                        val check = if (ticket.practice) R.string.live_rehearse else R.string.live_recheck
                        ConfirmLine(stringResource(check), confirmed) {
                            confirmed = it
                        }
                        Detail(stringResource(R.string.live_refresh))
                    }
                    if (step == LiveStep.CUSTOMER) {
                        val note = if (ticket.practice) R.string.sample_review_notice else R.string.live_response
                        Detail(stringResource(note))
                    }
                    if (step == LiveStep.DONE) Text(stringResource(R.string.live_pattern))
                    if (!ticket.practice && step in setOf(LiveStep.CHECK, LiveStep.DONE)) {
                        LiveReceipt(ticket, shapes)
                    }
                }
                LiveStep.MARK -> LiveGuide(ticket, shapes) { point, pieceId ->
                    PlanDrawing(ticket.input, shapes, point, pieceId)
                }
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
            TextButton({ confirm = true }) { Text(stringResource(R.string.live_delete), color = OlcColors.Negative) }
        }
        Detail("${stringResource(item.resume().step.title)} · ${date(item.created)}")
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.live_remove, item.reference)) },
            text = { Text(stringResource(R.string.live_notice)) },
            confirmButton = {
                TextButton({
                    confirm = false
                    delete()
                }) { Text(stringResource(R.string.live_delete)) }
            },
            dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.live_cancel)) } },
        )
    }
}

@Composable
private fun NewOrder(busy: Boolean, error: Int?, create: (String, Boolean) -> Unit, exit: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var consent by rememberSaveable { mutableStateOf(false) }
    OlcPage(bottomBar = {
        val ready = !busy && consent && name.isNotBlank()
        PrimaryAction({ create(name, false) }, ready) { Text(stringResource(R.string.live_camera)) }
        SecondaryAction({ create(name, true) }, ready) { Text(stringResource(R.string.live_tape)) }
    }) {
        TextButton(exit, enabled = !busy) { Text(stringResource(R.string.live_cancel)) }
        Text(stringResource(R.string.live_new), style = MaterialTheme.typography.headlineLarge)
        PatternPanel(100)
        OutlinedTextField(
            name, { if (it.length <= 40) name = it }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.live_reference)) }, singleLine = true,
        )
        Text(stringResource(R.string.live_plain))
        Detail(stringResource(R.string.live_privacy))
        ConfirmLine(stringResource(R.string.live_consent), consent) { consent = it }
        Detail(stringResource(R.string.studio_retention, STUDIO_RETENTION_MONTHS))
        error?.let { Text(stringResource(it), color = OlcColors.Negative) }
    }
}

@Composable
private fun Dimension(label: String, value: String, modifier: Modifier = Modifier, change: (String) -> Unit) {
    OutlinedTextField(
        value, { if (it.length <= 4 && it.all(Char::isDigit)) change(it.asciiDigits()) }, modifier,
        label = {
            Text(label)
        }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun ConfirmLine(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked, role = Role.Checkbox, onValueChange = change),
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
            photo.asImageBitmap(), stringResource(R.string.live_captured),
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
private fun previewTexture(ticket: LiveTicket, photo: android.graphics.Bitmap?): ImageBitmap? {
    val scan = ticket.scan ?: return null
    if (ticket.photo == null || photo == null || scan.grain == null) return null
    if (scan.applyTo(ticket.input) != ticket.input) return null
    val image by androidx.compose.runtime.produceState<ImageBitmap?>(null, photo, scan, ticket.input) {
        value = withContext(Dispatchers.Default) { clothTexture(photo, scan, ticket.input)?.asImageBitmap() }
    }
    if (image != null) Detail(stringResource(R.string.live_texture))
    return image
}

@Composable
private fun LayoutComparison(
    ticket: LiveTicket,
    layouts: Map<Int, List<Outline>>,
    texture: ImageBitmap?,
    blocked: Boolean,
    choose: (Int) -> Unit,
) {
    OlcPill(stringResource(R.string.live_verified), tone = OlcTone.Positive)
    val columns = LocalDensity.current.fontScale <= 1.3f

    @Composable
    fun CompareOption(index: Int, modifier: Modifier = Modifier) {
        val row = ticket.options[index]
        Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.live_sleeves, row.sleeve), style = MaterialTheme.typography.titleMedium)
            PlanDrawing(ticket.input, layouts.getValue(index), texture = texture, compact = true)
            Detail(row.adviceText())
            PrimaryAction({ choose(index) }, !blocked) { Text(stringResource(R.string.live_review)) }
        }
    }
    if (columns) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(2) { CompareOption(it, Modifier.weight(1f)) }
        }
    } else {
        repeat(2) { CompareOption(it, Modifier.fillMaxWidth()) }
    }
    ticket.input.flaw?.let { box ->
        Detail(stringResource(R.string.live_excluded, box.left, box.right, box.top, box.bottom))
    }
}

@Composable
private fun PlanDrawing(
    input: TapeInput,
    shapes: List<Outline>,
    point: PointUm? = null,
    active: String? = null,
    texture: ImageBitmap? = null,
    compact: Boolean = false,
) {
    val exclusion = input.flaw?.buffered(input.length, input.width)
    val description = stringResource(R.string.live_diagram, input.length, input.width, shapes.size)
    val diagram = Modifier.fillMaxWidth().semantics { contentDescription = description }
    Canvas(diagram.height(192.dp).clip(OlcShapes.card).background(OlcColors.WashStrong)) {
        val length = input.length.toInt().toFloat() * 1000
        val width = input.width.toInt().toFloat() * 1000
        val scale = minOf((size.width - 32.dp.toPx()) / length, (size.height - 32.dp.toPx()) / width)
        val area = Size(length * scale, width * scale)
        val start = Offset((size.width - area.width) / 2, (size.height - area.height) / 2)
        fun xy(p: PointUm) = start + Offset(p.x.value * scale, p.y.value * scale)
        drawRect(Color.White, start, area)
        drawRect(OlcColors.MutedInk, start, area, style = Stroke(1.dp.toPx()))
        exclusion?.let { box ->
            val (a, b, c, d) = box.vertices.map(::xy)
            drawRect(OlcColors.NegativeWash, a, Size(c.x - a.x, c.y - a.y))
            drawRect(OlcColors.Negative, a, Size(c.x - a.x, c.y - a.y), style = Stroke(1.dp.toPx()))
            drawLine(OlcColors.Negative, a, c, 1.dp.toPx())
            drawLine(OlcColors.Negative, b, d, 1.dp.toPx())
        }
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
            if (texture == null) {
                drawPath(path, fill)
            } else {
                clipPath(path) {
                    drawImage(
                        texture, dstOffset = IntOffset(start.x.toInt(), start.y.toInt()),
                        dstSize = IntSize(area.width.toInt().coerceAtLeast(1), area.height.toInt().coerceAtLeast(1)),
                    )
                }
                drawPath(path, Color.White, style = Stroke(2.5.dp.toPx()))
            }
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
    if (!compact) {
        input.flaw?.let { box ->
            Detail(stringResource(R.string.live_excluded, box.left, box.right, box.top, box.bottom))
        }
    }
}

@Composable
private fun scanMessage(scan: ClothScan) = stringResource(
    when (scan.message) {
        "No scale. Set up markers or enter tape measurements." -> R.string.live_no_scale
        "Possible edges · No scale. Set up markers or enter tape measurements." -> R.string.live_possible
        "Show all six markers clearly or enter tape measurements." -> R.string.live_missing_tags
        "Check marker positions and camera angle. Retake or use a tape." -> R.string.live_bad_angle
        "Table outside scan range. Use a tape." -> R.string.live_range
        SCAN_LOW_MEMORY -> R.string.live_memory
        SCAN_UNREADABLE -> R.string.live_photo_unreadable
        "Edges unclear. Leave bare mat around all four sides." -> R.string.live_unclear
        "Leave more bare mat around the cloth." -> R.string.live_bare
        "Check for holes or uneven edges. Only plain rectangles are supported." -> R.string.live_holes
        else -> R.string.live_failed
    },
)
