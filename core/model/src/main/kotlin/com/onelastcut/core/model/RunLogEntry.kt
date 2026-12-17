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

    /**
     * One per model call, so an encode and each decode are separate entries. None in CLASSIC or MANUAL mode, which is
     * the evidence that no model was opened. The field list is owned by the cloth-reading spec, section 8.7.
     */
    @Serializable
    data class Inference(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val mode: CaptureMode,
        val stage: InferenceStage,
        val model: ModelId,
        val modelSha256: Sha256,
        val runtimeVersion: String,
        val delegateVersion: String?,
        val requested: List<Backend>,
        val actual: Backend,
        val delegateStatus: String,
        val fallback: FallbackReason?,
        val nodesDelegated: Int,
        val nodesTotal: Int,
        val cacheHit: Boolean,
        val initMs: Double,
        val preprocessMs: Double,
        val runMs: Double,
        val postprocessMs: Double,
        val prompts: Int,
        val maskIouPred: Double?,
        val stability: Double?,
        val edgeUncertaintyMmP95: Double?,
        val snapAcceptPct: Double?,
        val snapAtLimitPct: Double?,
        val pssMbPeak: Double?,
        val thermalStatus: Int?,
        val thermalHeadroom: Double?,
        val batteryPct: Int?,
        val socModel: String,
        val deviceModel: String,
        val pageSize: Int,
    ) : LogEntry

    /** `scheme` is the fold this solve was for. The exporter writes it inside `basis`, as `fold_scheme`. */
    @Serializable
    data class Solve(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val variantId: VariantId,
        val solverVersion: String,
        val basis: SearchBasis,
        val scheme: FoldScheme,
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
enum class InferenceStage { SELFTEST, ENCODE, DECODE, TILE_ENCODE }

@Serializable
enum class SessionEvent { START, STOP }
