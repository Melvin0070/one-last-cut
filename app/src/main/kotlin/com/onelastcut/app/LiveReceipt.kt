package com.onelastcut.app

import android.content.ActivityNotFoundException
import android.content.ContentResolver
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LiveReceipt(ticket: LiveTicket, shapes: List<Outline>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var document by remember(ticket, shapes) { mutableStateOf<StudioReceipt?>(null) }
    var status by remember(ticket, shapes) { mutableIntStateOf(0) }
    LaunchedEffect(ticket, shapes) {
        document = withContext(Dispatchers.Default) { studioReceipt(ticket, shapes) }
        if (document == null) status = R.string.receipt_unavailable
    }
    val contract = remember { ActivityResultContracts.CreateDocument("application/pdf") }
    val createPdf = rememberLauncherForActivityResult(contract) { uri ->
        val receipt = document
        if (uri == null) {
            status = 0
        } else if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
            status = R.string.receipt_failed
        } else {
            status = R.string.receipt_saving
            scope.launch {
                status = try {
                    withContext(Dispatchers.IO) {
                        val ready = receipt ?: checkNotNull(studioReceipt(ticket, shapes))
                        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                            ready.write(context, it)
                        }
                    }
                    R.string.receipt_saved
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    R.string.receipt_failed
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        document?.let { receipt ->
            Text(stringResource(R.string.receipt_code, receipt.code), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.receipt_notice), style = MaterialTheme.typography.bodySmall)
            SecondaryAction({
                status = R.string.receipt_saving
                try {
                    createPdf.launch("One-Last-Cut-${receipt.code}.pdf")
                } catch (_: ActivityNotFoundException) {
                    status = R.string.receipt_failed
                }
            }, enabled = status != R.string.receipt_saving) {
                Text(stringResource(R.string.receipt_save))
            }
        }
        if (status != 0) {
            Text(stringResource(status), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}
