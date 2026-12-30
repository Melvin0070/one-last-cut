package com.onelastcut.core.model

import kotlinx.serialization.Serializable

/** The roles a document can play in an event: the keys of [EventDraft.docs], [Payload.refs] and [Appended.refs]. */
object BlobRole {
    /** The consent notice exactly as shown, as UTF-8 text. */
    const val NOTICE = "notice"
    const val STILL = "still"
    const val RASTER = "raster"
    const val CLOTH = "cloth"
    const val CLOTH_NOW = "cloth_now"
    const val PIECES = "pieces"
    const val BOARD = "board"
    const val LAYOUT = "layout"
    const val IMAGE = "image"
    const val EVIDENCE = "evidence"

    /** The app's own record of a size estimate from an unsurveyed photo. Opaque bytes, like a photo. */
    const val SCAN = "scan"

    /** An order exactly as it was saved before the store held it. */
    const val IMPORTED = "imported"

    /** Added by the store, which builds the card document itself. */
    const val CARD = "card"
}

@Serializable
enum class VerdictKind { FITS, FITS_WITH_JOIN, TIGHT, NO_FIT, UNRESOLVED }

@Serializable
enum class KeyLevel { STRONGBOX, TRUSTED_ENVIRONMENT, SOFTWARE, NONE }

/**
 * The data behind the stated-basis line (FR-04). Timings are left out because this is hashed. `foldScheme` is the
 * layout's for a fit and `FLAT` otherwise, because every other answer comes from the flat search (decision 0009).
 */
@Serializable
data class StatedBasis(
    val grid: Um,
    val turns: Set<Turn>,
    val guard: Um,
    val pieceGap: Um,
    val proof: Proof,
    val joinsTried: Int,
    val foldScheme: FoldScheme,
    val residualRms: Um,
    val captureMode: CaptureMode,
    val partial: Boolean,
    val accuracyMeasured: Boolean,
)

/**
 * One type per [EventType]. Hashed, so it holds no floating-point number: lengths are [Um], ratios are ppm.
 *
 * A caller never computes a hash. It copies one from the [Appended.refs] of an earlier event, or leaves null a field
 * documented as filled by the store.
 */
@Serializable
sealed interface Payload {
    /**
     * Set by the caller only to point at a document stored by an earlier event. The store adds the hashes of
     * [EventDraft.docs].
     */
    val refs: Map<String, Sha256> get() = emptyMap()

    /** On every signed payload. The store owns the key and fills it; a caller leaves it null. */
    val keyLevel: KeyLevel? get() = null

    @Serializable
    data class ConsentTicked(
        val noticeVersion: Int,
        val locale: String,
        val retentionMonths: Int,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    /** The store fills `surveyHash`. */
    @Serializable
    data class IntakeCaptured(
        val phase: CapturePhase,
        val captureId: CaptureId,
        val captureMode: CaptureMode,
        val surveyId: SurveyId,
        val mmPerPx: Um,
        val baseGuard: Um,
        val accuracyMeasured: Boolean,
        val partial: Boolean,
        val rmsPxMilli: Int,
        val sizeErrPpm: List<Int>,
        val posErr: List<Um>,
        val surveyHash: Sha256? = null,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    @Serializable
    data class FlawAdded(
        val flawId: FlawId,
        val phase: FlawPhase,
        val source: FlawSource,
        val polygon: PolygonUm,
        val note: String?,
    ) : Payload

    @Serializable
    data class ClothConfirmed(
        val captureMode: CaptureMode,
        val corrections: Int,
        val partial: Boolean,
        val repeat: RepeatKind,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    @Serializable
    data class OrderEntered(
        val revision: Int,
        val reason: EntryReason,
        val templateId: String,
        val measurements: Map<String, Um>,
        val options: EnteredOptions,
        val allowances: Map<AllowanceClass, Um>,
        val done: Set<PieceId>,
    ) : Payload

    /** The store fills `inputsHash`. */
    @Serializable
    data class BoardComputed(
        val asOrdered: VerdictKind,
        val proof: Proof,
        val variantCount: Int,
        val engineVersion: String,
        val inputsHash: Sha256? = null,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    @Serializable
    data class OptionChosen(
        val variantId: VariantId,
        val verdictKind: VerdictKind,
        val join: ChosenJoin?,
        val minClearance: Um,
        val basis: StatedBasis,
        val relaxation: Change?,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    @Serializable
    data class ApprovalShown(
        val chosenLayoutHash: Sha256,
        val locale: String,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    @Serializable
    data class Approved(
        val shownSeq: Int,
        val shownImageHash: Sha256,
        val chosenLayoutHash: Sha256,
        val approverMethod: ApproverMethod,
        val joinAcknowledged: Boolean,
        val note: String?,
        override val keyLevel: KeyLevel? = null,
    ) : Payload

    @Serializable
    data class RefusedByCustomer(
        val shownSeq: Int,
        val reason: RefusalReason,
        val note: String?,
        override val keyLevel: KeyLevel? = null,
    ) : Payload

    @Serializable
    data class ApprovedRemotely(
        val note: String,
        val channel: RemoteChannel,
        val chosenLayoutHash: Sha256,
        val cardHash: Sha256,
        override val keyLevel: KeyLevel? = null,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    /** `shopName` and `orderLabel` are as printed, so a later rename does not alter the card. */
    @Serializable
    data class CardIssued(
        val forSeq: Int,
        val shopName: String,
        val orderLabel: String,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    /** `slide` and `rotMicroDeg` are zero when the cloth did not move. */
    @Serializable
    data class CutRecorded(
        val pieceIds: Set<PieceId>,
        val slid: Boolean,
        val slide: VecUm,
        val rotMicroDeg: Long,
        val maxDeviation: Map<PieceId, Um>,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    @Serializable
    data class Replanned(
        val reason: ReplanReason,
        val previousLayoutHash: Sha256,
        val previousApprovalSeq: Int,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    @Serializable
    data class StalePlanRefused(
        val residual: Um,
        val threshold: Um,
        val plannedClothHash: Sha256,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    @Serializable
    data class OrderCompleted(
        val piecesDone: Set<PieceId>,
        val remnantAreaMm2: Long?,
        override val keyLevel: KeyLevel? = null,
    ) : Payload

    /** `basis` and `shortfall` are set only when the reason is [StopReason.NO_FIT]. */
    @Serializable
    data class OrderStopped(
        val reason: StopReason,
        val basis: StatedBasis?,
        val shortfall: Um?,
        override val keyLevel: KeyLevel? = null,
    ) : Payload

    /**
     * `length` runs along the grain. The tailor confirmed both, so no [ClothConfirmed] follows. A later one replaces
     * the cloth, and with it the board, the choice and any approval.
     */
    @Serializable
    data class ManualIntake(
        val source: ClothSizeSource,
        val length: Um,
        val width: Um,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    /**
     * `step` is the tape-guide step on screen, from 0, or the last one when `finished`. Written on each start, resume
     * and move.
     */
    @Serializable
    data class MarkingProgressed(val step: Int, val finished: Boolean) : Payload

    /** Times are what the old record claimed, in epoch milliseconds. An old approval is not carried over. */
    @Serializable
    data class OrderImported(
        val createdMs: Long,
        val consentMs: Long?,
        val approvedMs: Long?,
        val layoutsKept: Boolean,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    /**
     * `pieceIds` are cut and usable, and every other piece keeps its approved place. `maxDeviation` has the furthest
     * each cut was read from its line, and no entry for a piece that nobody measured. Ref `cloth` says what is gone.
     */
    @Serializable
    data class CutChecked(
        val pieceIds: Set<PieceId>,
        val source: ClothSizeSource,
        val maxDeviation: Map<PieceId, Um>,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    /** [CutChecked] from a photo, or [RemnantIntake], ends the lock this puts on marking. A tape cannot. */
    @Serializable
    data class CutDisputed(
        val claimed: Set<PieceId>,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload

    /**
     * Like [CutChecked], but the rest needs a new plan and the customer a new approval. `pieceIds` is empty when the
     * only cut spoiled its piece. Cloth has been cut, so no [ManualIntake] may follow.
     */
    @Serializable
    data class RemnantIntake(
        val pieceIds: Set<PieceId>,
        val source: ClothSizeSource,
        val maxDeviation: Map<PieceId, Um>,
        override val refs: Map<String, Sha256> = emptyMap(),
    ) : Payload
}

/** Where a manual cloth size came from. The photo sources are estimates with no survey behind them. */
@Serializable
enum class ClothSizeSource { TAPE, PHOTO_ESTIMATE, PHOTO_CORRECTED }

/** A `RECHECK` is a retake while cutting, after a stale-plan refusal. It changes no state. */
@Serializable
enum class CapturePhase { INTAKE, RECHECK }

@Serializable
enum class FlawPhase { INTAKE, CUTTING }

@Serializable
enum class RepeatKind { REGULAR, IRREGULAR, NONE }

@Serializable
enum class EntryReason { INITIAL, CHANGED }

@Serializable
enum class ApproverMethod {
    TAP,
}

@Serializable
enum class RefusalReason { TOO_TIGHT, PREFERS_OTHER, OTHER }

@Serializable
enum class RemoteChannel { WHATSAPP, CALL, OTHER }

@Serializable
enum class ReplanReason { OPTION_CHANGED, JOIN_ADDED, FLAW_FOUND, CLOTH_CHANGED }

@Serializable
data class ChosenJoin(val join: JoinId, val wornKey: String)

/** [OrderOptions] with every length in whole micrometres, as hashing requires. */
@Serializable
data class EnteredOptions(
    val sleeveLength: Um,
    val acceptableSleeveLengths: List<Um>,
    val borderEdges: Set<BorderChoice>,
    val optionalPieces: Set<String>,
    val foldSchemes: Set<FoldScheme>,
    val boxMode: Boolean,
    val curveMode: CurveMode,
    val allowedJoins: Set<JoinId>,
    val nudges: List<EnteredNudge>,
)

@Serializable
data class EnteredNudge(val pieceId: PieceId, val pointId: String, val by: VecUm)
