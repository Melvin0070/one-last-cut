package com.onelastcut.app

import androidx.annotation.StringRes
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.RunLog
import kotlin.time.Instant
import kotlinx.coroutines.flow.map

internal data class RunLogRow(
    val time: Instant,
    @StringRes val kind: Int,
    @StringRes val status: Int? = null,
    val details: List<String> = emptyList(),
)

internal class OrderRunLog(private val log: RunLog) {
    fun rows(orderId: OrderId) = log.forOrder(orderId).map { entries ->
        // Preserve the writer's order: clocks can tie or move backwards. Never render a foreign or session row.
        entries.filter { it.orderId == orderId }.map { it.toRow() }
    }
}

private fun LogEntry.toRow(): RunLogRow = when (this) {
    is LogEntry.CaptureGate -> RunLogRow(time, R.string.log_capture_gate, resultLabel(refusal != null))
    is LogEntry.Rectify -> RunLogRow(time, R.string.log_rectify, resultLabel(refusal != null))
    is LogEntry.Reading -> RunLogRow(time, R.string.log_reading, details = listOf(mode.name))
    is LogEntry.Inference -> RunLogRow(
        time,
        R.string.log_inference,
        if (facts.fallback == null) R.string.log_inference_details else R.string.log_inference_fallback_details,
        listOf(stage.name, facts.requested.joinToString { it.name }, facts.actual.name) +
            listOfNotNull(facts.fallback?.name),
    )
    is LogEntry.Solve -> RunLogRow(
        time, R.string.log_solve, details = listOf(verdict.name, basis.proof.name, scheme.name),
    )
    is LogEntry.StaleCheck -> RunLogRow(time, R.string.log_stale_check)
    is LogEntry.BackendSelfTest -> RunLogRow(time, R.string.log_backend_self_test)
    is LogEntry.Session -> RunLogRow(time, R.string.log_session, details = listOf(event.name))
}

private fun resultLabel(refused: Boolean) = if (refused) R.string.log_refused else R.string.log_passed
