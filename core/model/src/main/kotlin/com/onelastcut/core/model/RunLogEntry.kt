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
     * One per model call, so an encode and each decode are separate entries. The caller of [ModelRuntime.run] writes it
     * from [InferenceResult.facts]. None in CLASSIC or MANUAL mode, which is the evidence that no model was opened. The
     * field list is owned by the cloth-reading spec, section 8.7; the exporter writes it flat.
     *
     * The caller measures `preprocessMs`, from metric raster to input tensors, and `postprocessMs`, from output tensors
     * to the stage's finished result. For a decode that includes choosing the mask, upscaling and edge snapping.
     *
     * A self-test entry has no order, capture or mode. Only a `DECODE` has figures.
     */
    @Serializable
    data class Inference(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val mode: CaptureMode?,
        val stage: InferenceStage,
        val model: ModelId,
        val preprocessMs: Double,
        val postprocessMs: Double,
        val prompts: Int,
        val facts: InferenceFacts,
        val figures: DecodeFigures?,
    ) : LogEntry {
        init {
            if (stage == InferenceStage.SELFTEST) {
                require(orderId == null && captureId == null && mode == null) { "A self-test belongs to no capture" }
            } else {
                require(mode == CaptureMode.AI) { "No model runs in mode $mode" }
            }
            require(figures == null || stage == InferenceStage.DECODE) { "$stage has no figures" }
        }
    }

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

    /** How a manual order got its cloth size (decision 0026). `cause` says why a photo gave none, or was degraded. */
    @Serializable
    data class ClothSize(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val source: ClothSizeSource,
        val outcome: ClothSizeOutcome,
        val cause: String?,
    ) : LogEntry

    /**
     * A new approval key that is not in StrongBox, or an approval left unsigned (decision 0031). `keyId` is null and
     * `level` is `NONE` for the second. `cause` is what the phone reported.
     */
    @Serializable
    data class ApprovalKey(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val keyId: KeyId?,
        val level: KeyLevel,
        val cause: String?,
    ) : LogEntry

    /** The phone's heat moved the app one or more steps down, or one step back up (decision 0034). */
    @Serializable
    data class Heat(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val from: HeatStep,
        val to: HeatStep,
        val thermalStatus: Int?,
        val thermalHeadroom: Double?,
    ) : LogEntry

    /** How long each stage took since the last such entry (decision 0034). Times only; no verdict depends on them. */
    @Serializable
    data class StageTimes(
        override val time: Instant,
        override val orderId: OrderId?,
        override val captureId: CaptureId?,
        val stages: List<StageTime>,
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

/**
 * What heat has turned down. `WARM` judges fewer camera frames and moves an encode one backend down the chain. `HOT`
 * judges fewer still and runs no model. Neither shortens a search.
 */
@Serializable
enum class HeatStep { NORMAL, WARM, HOT }

/** [stage] is the name the stage has in a system trace, such as `OLC/solve`. */
@Serializable
data class StageTime(
    val stage: String,
    val runs: Int,
    val medianMs: Double,
    val p95Ms: Double,
    val maxMs: Double,
)

/** The edge figures are null when the decoded mask was not snapped to the cloth edge. */
@Serializable
data class DecodeFigures(
    val maskIouPred: Double,
    val stability: Double,
    val edgeUncertaintyMmP95: Double?,
    val snapAcceptPct: Double?,
    val snapAtLimitPct: Double?,
)

@Serializable
enum class InferenceStage { SELFTEST, ENCODE, DECODE, TILE_ENCODE }

@Serializable
enum class ClothSizeOutcome { ESTIMATED, REFUSED, SWITCHED_TO_TAPE, CONFIRMED }

@Serializable
enum class SessionEvent { START, STOP }
