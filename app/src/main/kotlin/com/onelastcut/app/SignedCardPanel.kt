package com.onelastcut.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.ChainFault
import com.onelastcut.core.model.ChainStatus
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.orders.ApprovalCheck
import com.onelastcut.orders.shortCode
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The approval as this phone can prove it, and its card to share. A change of [seen] has it checked again. */
@Composable
internal fun SignedCardPanel(cards: ApprovalCards, ticket: LiveTicket, shapes: List<Outline>, seen: Any?) {
    var check by remember(ticket.id, ticket.approved, seen) { mutableStateOf<ApprovalCheck?>(null) }
    var refusals by remember { mutableIntStateOf(0) }
    LaunchedEffect(ticket.id, ticket.approved, seen, refusals) { check = cards.approval(ticket.id) }
    val refused: () -> Unit = { refusals++ }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val found = check) {
            null -> Text(stringResource(R.string.card_checking))
            // An order finished before the store has no approval step, only what its old file says.
            ApprovalCheck.None -> LiveReceipt(ticket, shapes)
            is ApprovalCheck.NotVerified -> RecordFault(found.fault)
            is ApprovalCheck.Unsigned -> {
                OlcPill(stringResource(R.string.card_not_signed), tone = OlcTone.Warning)
                if (ticket.step != LiveStep.DONE) Text(stringResource(R.string.card_mark_unsigned))
                cards.signingFault?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                CardActions(cards, ticket, shapes, signed = false, refused)
            }
            is ApprovalCheck.Signed -> {
                val tone = if (found.level == KeyLevel.SOFTWARE) OlcTone.Warning else OlcTone.Positive
                OlcPill(stringResource(levelText(found.level)), tone = tone)
                found.fallback?.let {
                    Text(stringResource(R.string.card_key_fallback, it), style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    stringResource(R.string.card_code, shortCode(found.eventHash)),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(stringResource(R.string.card_key, found.kid.value), style = MaterialTheme.typography.bodySmall)
                CardActions(cards, ticket, shapes, signed = true, refused)
            }
        }
    }
}

@Composable
private fun CardActions(
    cards: ApprovalCards,
    ticket: LiveTicket,
    shapes: List<Outline>,
    signed: Boolean,
    refused: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember(ticket, shapes) { mutableStateOf<CardFiles?>(null) }
    var status by remember(ticket, shapes) { mutableIntStateOf(0) }
    val busy = status == R.string.receipt_saving

    fun run(done: Int, use: suspend (CardFiles) -> Unit) {
        status = R.string.receipt_saving
        scope.launch {
            status = try {
                val ready = files?.takeIf { it.picture.exists() } ?: cards.make(context, ticket, shapes)
                files = ready
                if (ready == null) {
                    refused()
                    R.string.receipt_unavailable
                } else {
                    use(ready)
                    done
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: ActivityNotFoundException) {
                R.string.card_no_app
            } catch (_: Exception) {
                R.string.card_failed
            }
        }
    }

    val contract = remember { ActivityResultContracts.CreateDocument("application/pdf") }
    val save = rememberLauncherForActivityResult(contract) { uri ->
        if (uri == null) {
            status = 0
        } else {
            run(R.string.receipt_saved) { ready ->
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { out ->
                        ready.pdf.inputStream().use { it.copyTo(out) }
                    }
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.card_notice), style = MaterialTheme.typography.bodySmall)
        SecondaryAction({ run(0) { context.share(it.picture, "image/png") } }, !busy) {
            Text(stringResource(R.string.card_share))
        }
        SecondaryAction({ run(0) { context.share(it.pdf, "application/pdf") } }, !busy) {
            Text(stringResource(R.string.card_share_pdf))
        }
        SecondaryAction({ run(0) { save.launch(it.pdf.name) } }, !busy) { Text(stringResource(R.string.receipt_save)) }
        if (signed) {
            Text(stringResource(R.string.card_proof_note), style = MaterialTheme.typography.bodySmall)
            SecondaryAction(
                { run(0) { ready -> ready.proof?.let { context.share(it, "application/json") } } }, !busy,
            ) { Text(stringResource(R.string.card_share_proof)) }
        }
        if (files?.hasQr == false) Text(stringResource(R.string.card_no_qr), color = OlcColors.Warning)
        if (status != 0) {
            Text(stringResource(status), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

/** The receiving app does any sending. It can read this one file, and nothing else of ours. */
private fun Context.share(file: File, type: String) = startActivity(
    Intent.createChooser(shareIntent(this, file, type), getString(R.string.card_share)),
)

internal fun shareIntent(context: Context, file: File, type: String): Intent {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.cards", file)
    return Intent(Intent.ACTION_SEND).setType(type)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = ClipData.newRawUri(null, uri) }
}

/** A record that does not verify, with the step at fault. */
@Composable
internal fun RecordFault(fault: ChainStatus.Broken) {
    OlcPill(stringResource(R.string.card_not_verified), tone = OlcTone.Negative)
    Text(fault.text(LocalContext.current), color = OlcColors.Negative)
}

internal fun ChainStatus.Broken.text(context: Context): String = context.getString(
    when (code) {
        ChainFault.SIGNATURE -> R.string.card_fault_signature
        ChainFault.KEY_UNKNOWN -> R.string.card_fault_key
        ChainFault.BLOB_MISSING, ChainFault.BLOB_HASH -> R.string.card_fault_file
        ChainFault.SEQ_GAP, ChainFault.HEAD_MISMATCH -> R.string.card_fault_missing
        ChainFault.PAYLOAD_HASH, ChainFault.EVENT_HASH, ChainFault.CHAIN_LINK, ChainFault.BAD_ORDER ->
            R.string.card_fault_changed
    },
    seq + 1,
)
