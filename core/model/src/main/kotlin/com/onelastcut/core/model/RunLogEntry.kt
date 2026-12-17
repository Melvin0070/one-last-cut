package com.onelastcut.core.model

import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * One run-log record (data model, section 11). Never hashed, so decimals are fine. The exporter writes the property
 * names in snake case.
 */
@Serializable
sealed interface LogEntry {
    val time: Instant
    val orderId: OrderId?
    val captureId: CaptureId?

    @Serializable
    data class CaptureGate(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val gates: GateState,
        val refusal: Refused?,
        val attempt: Int,
        val autoShutterMs: Long?,
    ) : LogEntry

    @Serializable
    data class Rectify(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val audit: MeasurementAudit?,
        val baseGuard: Mm,
        val partial: Boolean,
        val refusal: Refused?,
    ) : LogEntry

    @Serializable
    data class Reading(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val mode: CaptureMode,
        val prompts: Int,
        val taps: Int,
        val corrections: Int,
        val edgeUncertaintyMmP95: Double,
        val repeat: RepeatKind,
        val repeatConfidence: Double?,
        val secondsTotal: Double,
    ) : LogEntry

    /** One per model call. None in CLASSIC or MANUAL mode, which is the evidence that no model was opened. */
    @Serializable
    data class Inference(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val mode: CaptureMode,
        val model: ModelId,
        val modelSha256: Sha256,
        val runtime: String,
        val requested: List<Backend>,
        val actual: Backend,
        val delegateStatus: String,
        val fallback: FallbackReason?,
        val nodesDelegated: Int,
        val nodesTotal: Int,
        val initMs: Double,
        val preprocessMs: Double,
        val encodeMs: Double?,
        val decodeMs: List<Double>,
        val postprocessMs: Double,
        val prompts: Int,
        val maskIouPred: Double?,
        val edgeUncertaintyMmP95: Double?,
        val pssMbPeak: Double?,
        val thermalStatus: Int?,
        val thermalHeadroom: Double?,
        val batteryPct: Int?,
        val socModel: String,
        val deviceModel: String,
        val pageSize: Int,
    ) : LogEntry

    @Serializable
    data class Solve(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val variantId: VariantId,
        val solverVersion: String,
        val basis: SearchBasis,
        val threads: Int,
        val verdict: VerdictKind,
        val minClearance: Um?,
        val join: JoinId?,
        val cancelled: Boolean,
    ) : LogEntry

    @Serializable
    data class StaleCheck(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val result: StaleResult,
        val threshold: Mm,
    ) : LogEntry

    @Serializable
    data class BackendSelfTest(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val report: BackendReport,
    ) : LogEntry

    @Serializable
    data class Session(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val event: SessionEvent,
        val build: String,
        val thermalStatus: Int?,
    ) : LogEntry
}

@Serializable
enum class SessionEvent { START, STOP }
