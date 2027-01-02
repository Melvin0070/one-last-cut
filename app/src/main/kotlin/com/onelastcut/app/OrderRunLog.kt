package com.onelastcut.app

import android.database.sqlite.SQLiteException
import androidx.annotation.StringRes
import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.RunLog
import com.onelastcut.core.model.StageTime
import java.util.Locale
import kotlin.time.Instant
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

internal data class RunLogRow(
    val time: Instant,
    @StringRes val kind: Int,
    @StringRes val status: Int? = null,
    val details: List<String> = emptyList(),
    val inferenceBadge: InferenceBadge? = null,
)

/** [initMs] is the cold load and graph compile for this call, null when the model was already warm. */
internal data class InferenceBadge(val backend: Backend, val runMs: Double, val initMs: Double? = null)

internal sealed interface RunLogReadState {
    data object Loading : RunLogReadState
    data class Available(val rows: List<RunLogRow>) : RunLogReadState
    data object Unavailable : RunLogReadState
}

internal class OrderRunLog(private val log: RunLog) {
    fun states(orderId: OrderId) = flow<List<LogEntry>?> {
        emitAll(log.forOrder(orderId))
    }.catch { failure ->
        // JSON serialization and decoded model validation can both throw IllegalArgumentException.
        // Catch only source failures, not rendering bugs or cancellation.
        if (failure is SQLiteException || failure is IllegalArgumentException) emit(null) else throw failure
    }.map { entries ->
        if (entries == null) {
            RunLogReadState.Unavailable
        } else {
            // Clocks can tie or move backwards. Never render a foreign or session row.
            RunLogReadState.Available(entries.filter { it.orderId == orderId }.map { it.toRow() })
        }
    }
}

private fun LogEntry.toRow(): RunLogRow = when (this) {
    is LogEntry.CaptureGate -> RunLogRow(time, R.string.log_capture_gate, resultLabel(refusal != null))
    is LogEntry.Rectify -> RunLogRow(time, R.string.log_rectify, resultLabel(refusal != null))
    is LogEntry.Reading -> RunLogRow(time, R.string.log_reading, details = listOf(mode.name))
    is LogEntry.Inference -> toInferenceRow()
    is LogEntry.Solve -> RunLogRow(
        time, R.string.log_solve, details = listOf(verdict.name, basis.proof.name, scheme.name),
    )
    is LogEntry.StaleCheck -> RunLogRow(time, R.string.log_stale_check)
    is LogEntry.BackendSelfTest -> RunLogRow(time, R.string.log_backend_self_test)
    is LogEntry.ClothSize -> RunLogRow(
        time, R.string.log_cloth_size, details = listOfNotNull(outcome.name, source.name, cause),
    )
    is LogEntry.ApprovalKey -> RunLogRow(
        time, R.string.log_approval_key, details = listOfNotNull(level.name, keyId?.value, cause),
    )
    is LogEntry.Heat -> RunLogRow(
        time, R.string.log_heat,
        details = listOfNotNull(
            from.name, to.name, thermalStatus?.let { "status $it" },
            thermalHeadroom?.let { "headroom %.2f".format(Locale.ROOT, it) },
        ),
    )
    is LogEntry.StageTimes -> RunLogRow(time, R.string.log_stages, details = stages.map { it.text() })
    is LogEntry.Session -> RunLogRow(time, R.string.log_session, details = listOf(event.name))
}

private fun LogEntry.Inference.toInferenceRow(): RunLogRow {
    // The skeleton runtime echoes the input and marks its facts as fake even when its status is ok.
    val badge = if (stage != InferenceStage.SELFTEST && facts.runtimeVersion.isNotBlank() &&
        !facts.runtimeVersion.equals("fake", ignoreCase = true) && facts.delegateStatus == "ok" &&
        facts.runMs.isFinite() && facts.runMs >= 0.0
    ) {
        InferenceBadge(facts.actual, facts.runMs, facts.initMs.takeIf { it.isFinite() && it > 0.0 })
    } else {
        return RunLogRow(
            time = time,
            kind = R.string.log_inference,
            status = if (facts.fallback == null) {
                R.string.log_inference_unverified
            } else {
                R.string.log_inference_unverified_fallback
            },
            details = listOf(stage.name, facts.delegateStatus) + listOfNotNull(facts.fallback?.name),
        )
    }
    return RunLogRow(
        time,
        R.string.log_inference,
        if (facts.fallback == null) R.string.log_inference_details else R.string.log_inference_fallback_details,
        listOf(stage.name, facts.requested.joinToString { it.name }, facts.actual.name) +
            listOfNotNull(facts.fallback?.name),
        badge,
    )
}

private fun resultLabel(refused: Boolean) = if (refused) R.string.log_refused else R.string.log_passed

/** One stage as the run log and the phone check show it. The stage names are the ones in a system trace. */
internal fun StageTime.text() = if (runs == 1) {
    "%s %.0f ms".format(Locale.ROOT, stage, maxMs)
} else {
    "%s %d x, median %.1f ms, p95 %.1f ms, max %.0f ms".format(Locale.ROOT, stage, runs, medianMs, p95Ms, maxMs)
}
