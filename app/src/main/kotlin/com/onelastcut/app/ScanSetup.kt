package com.onelastcut.app

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcPage
import com.onelastcut.core.model.Mm
import com.onelastcut.vision.capture.SurveyAction
import com.onelastcut.vision.capture.SurveyResult
import com.onelastcut.vision.capture.TagPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ScanImage(
    photo: Bitmap?,
    corners: List<ImageFraction>,
    gaps: List<ScanGap> = emptyList(),
    doubts: List<CheckedPlace> = emptyList(),
) {
    if (photo == null) return
    val digits = rememberTextMeasurer()
    val digitStyle = MaterialTheme.typography.labelLarge.copy(color = Color.White)
    Image(
        photo.asImageBitmap(), stringResource(R.string.live_outline),
        Modifier.fillMaxWidth().height(195.dp).drawWithContent {
            drawContent()
            val scale = minOf(size.width / photo.width, size.height / photo.height)
            fun ImageFraction.shown() =
                center + Offset((x - 0.5).toFloat() * photo.width, (y - 0.5).toFloat() * photo.height) * scale
            val points = corners.map { it.shown() }
            if (points.size == 4) {
                for ((i, point) in points.withIndex()) {
                    val next = points[(i + 1) % 4]
                    drawLine(Color.Black, point, next, 4.dp.toPx())
                    drawLine(OlcColors.Marigold, point, next, 2.dp.toPx())
                    drawCircle(Color.White, 4.dp.toPx(), point)
                }
            }
            for ((index, gap) in gaps.withIndex()) {
                if (gap.corners.size != 4) continue
                val ring = gap.corners.map { it.shown() }
                val color = if (gap.blocks) OlcColors.Negative else OlcColors.MutedInk
                for ((i, point) in ring.withIndex()) drawLine(color, point, ring[(i + 1) % 4], 2.dp.toPx())
                val label = digits.measure("${index + 1}", digitStyle)
                val at = ring[1] + Offset(10.dp.toPx(), -10.dp.toPx())
                drawCircle(color, 10.dp.toPx(), at)
                drawText(label, topLeft = at - Offset(label.size.width / 2f, label.size.height / 2f))
            }
            // Dashed blue with a square number, so that they are not taken for the openings above.
            val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
            for ((index, place) in doubts.withIndex()) {
                if (place.corners.size != 4) continue
                val ring = place.corners.map { it.shown() }
                for ((i, point) in ring.withIndex()) {
                    drawLine(Color.White, point, ring[(i + 1) % 4], 4.dp.toPx())
                    drawLine(OlcColors.Sky, point, ring[(i + 1) % 4], 3.dp.toPx(), pathEffect = dash)
                }
                val label = digits.measure("${index + 1}", digitStyle)
                val at = (ring[0] + ring[2]) / 2f
                val half = 9.dp.toPx()
                drawRect(OlcColors.Sky, at - Offset(half, half), Size(2 * half, 2 * half))
                drawText(label, topLeft = at - Offset(label.size.width / 2f, label.size.height / 2f))
            }
        },
    )
}

@Composable
internal fun ScanSetup(model: LiveOrders, close: () -> Unit) {
    BackHandler { if (!model.busy) close() }
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = rememberCoroutineScope()
    var export by rememberSaveable { mutableStateOf<MarkerKitSave?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        scope.launch {
            export = withContext(Dispatchers.IO) {
                saveMarkerKit(
                    { context.assets.open(MARKER_KIT_FILENAME) },
                    uri?.let { { context.contentResolver.openOutputStream(it) } },
                )
            }
        }
    }
    val table = model.table
    val pairs = TagPair.entries.filterNot { it.optional }
    var fields by rememberSaveable {
        mutableStateOf(
            ArrayList(
                List(6) { table?.bars?.get(it)?.value?.toString().orEmpty() } +
                    pairs.map { table?.distances?.get(it)?.value?.toString().orEmpty() },
            ),
        )
    }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    OlcPage(bottomBar = {
        (error ?: model.error?.let { stringResource(it) })?.let { Text(it, color = OlcColors.Negative) }
        PrimaryAction({
            val values = fields.map { Mm(it.toDoubleOrNull() ?: Double.NaN) }
            val setup = ScanTable(values.take(6), pairs.associateWith { values[6 + it.ordinal] })
            when (val result = setup.solve()) {
                is SurveyResult.Solved -> model.configure(setup, close)
                is SurveyResult.Refused -> error = when (val reason = result.action) {
                    is SurveyAction.Reprint -> resources.getString(R.string.live_reprint, reason.tag.value)
                    is SurveyAction.EnterCheckBar -> resources.getString(R.string.live_bar_error, reason.tag.value)
                    is SurveyAction.EnterDistance -> {
                        val pair = reason.pair.name.replace('_', '–')
                        resources.getString(R.string.live_distance_error, pair)
                    }
                    else -> resources.getString(R.string.live_disagree)
                }
            }
        }, !model.busy) { Text(stringResource(R.string.live_table_save)) }
        SecondaryAction(close, !model.busy) { Text(stringResource(R.string.live_cancel)) }
    }) {
        Text(stringResource(R.string.live_table), style = MaterialTheme.typography.headlineLarge)
        Text(stringResource(R.string.live_print))
        TextButton({ launcher.launch(MARKER_KIT_FILENAME) }) { Text(stringResource(R.string.live_kit)) }
        if (export == MarkerKitSave.Failed) Text(stringResource(R.string.live_pdf_error), color = OlcColors.Negative)
        if (export == MarkerKitSave.Saved) Text(stringResource(R.string.live_pdf_ok))
        Text(stringResource(R.string.live_steel))
        if (table != null) {
            TextButton({ model.configure(null, close) }, enabled = !model.busy) {
                Text(stringResource(R.string.live_forget))
            }
        }
        fields.forEachIndexed { i, text ->
            if (i == 0) Text(stringResource(R.string.live_bars), style = MaterialTheme.typography.titleMedium)
            if (i == 6) Text(stringResource(R.string.live_centres), style = MaterialTheme.typography.titleMedium)
            val label = if (i < 6) stringResource(R.string.live_bar, i) else pairs[i - 6].name.replace('_', '–')
            OutlinedTextField(
                text, { value ->
                    if (value.length <= 9) {
                        fields = ArrayList(fields).apply { set(i, value.asciiDigits()) }
                        error = null
                    }
                }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        }
    }
}
