package com.onelastcut.app

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcPage
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.EventType
import com.onelastcut.orders.CardCheck
import com.onelastcut.orders.ProofCheck
import com.onelastcut.orders.ProofFault
import com.onelastcut.orders.shortCode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_FILE_BYTES = 24 * 1024 * 1024

/** Checks a card against this phone's own record, or a signature file from any phone. */
@Composable
internal fun CardCheckScreen(cards: ApprovalCards, close: () -> Unit) {
    BackHandler(onBack = close)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf<CardReading?>(null) }

    fun check(load: suspend () -> ByteArray?) {
        if (busy) return
        busy = true
        reading = null
        scope.launch {
            try {
                reading = cards.check(File(context.cacheDir, "card-check.pdf"), load)
                scanning = false
            } finally {
                busy = false
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) check { withContext(Dispatchers.IO) { context.readLimited(uri) } }
    }
    OlcPage {
        TextButton(close) { Text(stringResource(R.string.live_back)) }
        Text(stringResource(R.string.card_check), style = MaterialTheme.typography.headlineLarge)
        Text(stringResource(R.string.card_check_intro))
        if (busy) LinearProgressIndicator()
        reading?.let { Result(it) }
        if (scanning) {
            OrderCamera(false, R.string.card_frame) { photo -> check { photo.bytes } }
        } else {
            PrimaryAction({
                reading = null
                scanning = true
            }, !busy) { Text(stringResource(R.string.card_scan)) }
        }
        SecondaryAction(
            { open.launch(arrayOf("image/*", "application/pdf", "application/json")) }, !busy,
        ) { Text(stringResource(R.string.card_open)) }
        Text(stringResource(R.string.card_check_limits), style = MaterialTheme.typography.bodySmall)
    }
}

private fun Context.readLimited(uri: Uri): ByteArray? = try {
    contentResolver.openInputStream(uri)?.use { input ->
        val file = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (file.size() <= MAX_FILE_BYTES) {
            val read = input.read(buffer)
            if (read < 0) return file.toByteArray()
            file.write(buffer, 0, read)
        }
        null
    }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

/** What the screen says about a card or file. Only [OlcTone.Positive] means a standing approval that verifies here. */
internal data class CardResult(val heading: Int, val tone: OlcTone, val lines: List<String>)

@Composable
private fun Result(reading: CardReading) = OlcCard {
    val result = cardResult(LocalContext.current, reading)
    OlcPill(stringResource(result.heading), tone = result.tone)
    for (line in result.lines) Text(line)
}

private fun notVerified(vararg lines: String) =
    CardResult(R.string.card_not_verified, OlcTone.Negative, lines.toList())

internal fun cardResult(context: Context, reading: CardReading): CardResult = with(context) {
    when (reading) {
        CardReading.NoCode -> notVerified(getString(R.string.card_no_code))
        CardReading.NoReader -> notVerified(getString(R.string.card_no_reader))
        CardReading.Unreadable -> notVerified(getString(R.string.card_unreadable))
        CardReading.Failed -> notVerified(getString(R.string.card_check_failed))
        is CardReading.Card -> cardResult(this, reading.check)
        is CardReading.Proof -> when (val check = reading.check) {
            ProofCheck.NotAProof -> notVerified(getString(R.string.card_unreadable))
            is ProofCheck.Invalid -> notVerified(
                getString(
                    when (check.fault) {
                        ProofFault.NOT_AN_APPROVAL -> R.string.card_proof_other_step
                        ProofFault.KEY_ID, ProofFault.PAYLOAD, ProofFault.SIGNATURE -> R.string.card_proof_broken
                    },
                ),
            )
            // Whoever wrote the file chose its key, so a signature that fits is not green, even for this phone's key:
            // the file does not say whether the approval still stands.
            is ProofCheck.Valid -> CardResult(
                R.string.card_proof_matches, OlcTone.Neutral,
                listOf(
                    getString(if (reading.ownKey) R.string.card_proof_own_key else R.string.card_proof_unknown_key),
                    getString(R.string.card_proof_step, shortCode(check.eventHash), date(check.time)),
                    getString(R.string.card_key, check.kid.value),
                    getString(R.string.card_proof_limits),
                ),
            )
        }
    }
}

private fun cardResult(context: Context, check: CardCheck): CardResult = with(context) {
    when (check) {
        CardCheck.NotACard -> notVerified(getString(R.string.card_other_code))
        CardCheck.NotFound -> notVerified(getString(R.string.card_not_found))
        is CardCheck.DetailsDiffer -> notVerified(getString(R.string.card_differs, check.orderNo))
        is CardCheck.NotVerified -> notVerified(getString(R.string.card_order, check.orderNo), check.fault.text(this))
        is CardCheck.Matches -> {
            val approval = check.type == EventType.APPROVED || check.type == EventType.APPROVED_REMOTELY
            val (heading, tone) = when {
                check.kid == null || !approval -> R.string.card_not_verified to OlcTone.Negative
                !check.stands -> R.string.card_signed_not_standing to OlcTone.Warning
                else -> R.string.card_verified to OlcTone.Positive
            }
            val lines = listOfNotNull(
                getString(R.string.card_matches, check.orderNo, date(check.time), shortCode(check.eventHash)),
                getString(levelText(check.level)),
                if (approval) null else getString(R.string.card_not_approval),
                if (approval && !check.stands) getString(R.string.card_replaced) else null,
                getString(R.string.card_compare_picture),
            )
            CardResult(heading, tone, lines)
        }
    }
}

private fun date(time: Instant) =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time.toEpochMilliseconds()))
