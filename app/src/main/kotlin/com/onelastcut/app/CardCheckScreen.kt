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
                val file = load()
                reading = if (file == null) {
                    CardReading.Unreadable
                } else {
                    cards.read(file, File(context.cacheDir, "card-check.pdf"))
                }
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

@Composable
private fun Result(reading: CardReading) = OlcCard {
    val (verified, lines) = resultLines(reading)
    OlcPill(
        stringResource(if (verified) R.string.card_verified else R.string.card_not_verified),
        tone = if (verified) OlcTone.Positive else OlcTone.Negative,
    )
    for (line in lines) Text(line)
}

/** Verified only for a signed step in a record that verifies, or a signature file whose signature holds. */
@Composable
private fun resultLines(reading: CardReading): Pair<Boolean, List<String>> = when (reading) {
    CardReading.NoCode -> false to listOf(stringResource(R.string.card_no_code))
    CardReading.NoReader -> false to listOf(stringResource(R.string.card_no_reader))
    CardReading.Unreadable -> false to listOf(stringResource(R.string.card_unreadable))
    is CardReading.Card -> cardLines(reading.check)
    is CardReading.Proof -> when (val check = reading.check) {
        ProofCheck.NotAProof -> false to listOf(stringResource(R.string.card_unreadable))
        is ProofCheck.Invalid -> false to listOf(stringResource(R.string.card_proof_broken))
        is ProofCheck.Valid -> true to listOf(
            stringResource(R.string.card_proof_valid, shortCode(check.eventHash), date(check.time)),
            stringResource(R.string.card_key, check.kid.value),
            stringResource(R.string.card_proof_limits),
        )
    }
}

@Composable
private fun cardLines(check: CardCheck): Pair<Boolean, List<String>> = when (check) {
    CardCheck.NotACard -> false to listOf(stringResource(R.string.card_other_code))
    CardCheck.NotFound -> false to listOf(stringResource(R.string.card_not_found))
    is CardCheck.DetailsDiffer -> false to listOf(stringResource(R.string.card_differs, check.orderNo))
    is CardCheck.NotVerified ->
        false to listOf(stringResource(R.string.card_order, check.orderNo), faultText(check.fault))
    is CardCheck.Matches -> {
        val approval = check.type == EventType.APPROVED || check.type == EventType.APPROVED_REMOTELY
        val signed = check.kid != null
        (signed && approval) to listOfNotNull(
            stringResource(R.string.card_matches, check.orderNo, date(check.time), shortCode(check.eventHash)),
            stringResource(levelText(check.level)),
            if (approval) null else stringResource(R.string.card_not_approval),
            if (approval && !check.stands) stringResource(R.string.card_replaced) else null,
            stringResource(R.string.card_compare_picture),
        )
    }
}

private fun date(time: Instant) =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time.toEpochMilliseconds()))
