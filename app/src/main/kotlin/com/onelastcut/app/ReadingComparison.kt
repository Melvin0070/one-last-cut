package com.onelastcut.app

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcTone

/** Every way this photo's cloth could be sized, with what each one gave. Only the tailor changes which is used. */
@Composable
internal fun ReadingComparison(
    scan: ClothScan?,
    photo: Bitmap?,
    enabled: Boolean,
    pick: (ReadBy) -> Unit,
    onTape: () -> Unit,
) {
    val used = scan?.reading ?: return
    val all = (listOf(scan) + scan.others).filter { it.reading != null }.sortedBy { it.reading?.by }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.reading_title), style = MaterialTheme.typography.titleMedium)
        for (one in all) ReadingCard(one, photo, one.reading?.by == used.by, enabled, pick)
        OlcCard {
            Text(stringResource(R.string.reading_tape), style = MaterialTheme.typography.titleSmall)
            Small(stringResource(R.string.reading_tape_help))
            SecondaryAction(onTape, enabled) { Text(stringResource(R.string.reading_use_tape)) }
        }
    }
}

@Composable
private fun ReadingCard(scan: ClothScan, photo: Bitmap?, used: Boolean, enabled: Boolean, pick: (ReadBy) -> Unit) {
    val facts = scan.reading ?: return
    OlcCard {
        Text(stringResource(facts.by.title()), style = MaterialTheme.typography.titleSmall)
        if (facts.by == ReadBy.AI && facts.model != null) {
            OlcPill(stringResource(R.string.reading_test_model), tone = OlcTone.Warning)
        }
        if (scan.trace.isNotEmpty()) TracedPhoto(photo, scan.trace)
        if (scan.grain == null) {
            Text(stringResource(R.string.reading_none))
            Small(refusedScan(scan) ?: scanMessage(scan))
            // The part of a refusal that names a file or a check. It is for whoever installed the model.
            if (facts.by == ReadBy.AI) scan.cause?.let { Small(it) }
        } else {
            val size = if (scan.outline != null) R.string.live_audited else R.string.live_estimate
            Text(stringResource(size, scan.grain, scan.width.toString()))
            scan.edge?.let { Small(stringResource(R.string.reading_edge, it.value / 1e3)) }
        }
        val seconds = facts.millis / 1e3
        facts.backend?.let { Small(stringResource(R.string.reading_time, seconds, it.name)) }
        when {
            used && scan.grain != null -> OlcPill(stringResource(R.string.reading_used), tone = OlcTone.Positive)
            scan.grain != null -> SecondaryAction({ pick(facts.by) }, enabled) {
                Text(stringResource(R.string.reading_use))
            }
        }
    }
}

/** Whose outline the plan stands on, for every step after the cloth. Nothing for sizes the tailor gave. */
@Composable
internal fun ReadingNote(ticket: LiveTicket) {
    when (ticket.readBy) {
        ReadBy.AI -> OlcPill(stringResource(R.string.reading_note_ai), tone = OlcTone.Warning)
        ReadBy.CLASSIC -> Small(stringResource(R.string.reading_note_classic))
        null -> Unit
    }
}

private fun ReadBy.title() = when (this) {
    ReadBy.CLASSIC -> R.string.reading_classic
    ReadBy.AI -> R.string.reading_ai
}

@Composable
private fun Small(text: String) {
    Text(text, color = OlcColors.MutedInk, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun TracedPhoto(photo: Bitmap?, trace: List<ImageFraction>) {
    if (photo == null) return
    Image(
        photo.asImageBitmap(), stringResource(R.string.live_outline),
        Modifier.fillMaxWidth().height(150.dp).drawWithContent {
            drawContent()
            val scale = minOf(size.width / photo.width, size.height / photo.height)
            val path = Path()
            for ((i, p) in trace.withIndex()) {
                val at =
                    center + Offset((p.x - 0.5).toFloat() * photo.width, (p.y - 0.5).toFloat() * photo.height) * scale
                if (i == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
            }
            path.close()
            drawPath(path, Color.Black, style = Stroke(4.dp.toPx()))
            drawPath(path, OlcColors.Marigold, style = Stroke(2.dp.toPx()))
        },
    )
}
