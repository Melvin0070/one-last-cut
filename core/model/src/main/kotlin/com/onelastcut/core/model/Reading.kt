package com.onelastcut.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class CaptureMode { AI, CLASSIC, MANUAL }

@Serializable
data class BorderBand(val edge: ClothEdgeId, val band: Polygon, val width: Mm, val confirmed: Boolean)

@Serializable
enum class FlawSource { TAILOR, MODEL, STICKER }

@Serializable
data class Flaw(val id: FlawId, val polygon: Polygon, val note: String?, val source: FlawSource)

@Serializable
enum class RepeatSource { MEASURED, TAILOR }

@Serializable
sealed interface PrintRepeat {
    /** Two lattice vectors cover half-drops; `v2` is null for stripes. */
    @Serializable
    data class Regular(
        val v1: VecMm,
        val v2: VecMm?,
        val phase: VecMm,
        val confidence: Double,
        val source: RepeatSource,
    ) : PrintRepeat

    @Serializable
    data object Irregular : PrintRepeat

    @Serializable
    data object None : PrintRepeat
}

@Serializable
sealed interface ReadResult

/** Geometry is in the table frame of its photo. `tableToCloth` is set when the tailor confirms the reference edges. */
@Serializable
data class ClothRecord(
    val outline: UncertainPolygon,
    val holes: List<UncertainPolygon>,
    val borders: List<BorderBand>,
    val flaws: List<Flaw>,
    val repeat: PrintRepeat,
    val grainAxis: Axis,
    val oneWay: Boolean,
    val tableToCloth: Rigid2D?,
    val captureMode: CaptureMode,
    val corrections: Int,
    val partial: Boolean,
) : ReadResult

@Serializable
data class ReadHints(
    val mode: CaptureMode,
    val previous: ClothRecord?,
    val matPresent: Boolean,
    val plannedLayout: Layout?,
)

/** One correction by the tailor. Positions are in the table frame. */
@Serializable
sealed interface ReadEdit {
    /** Re-decodes the outline with one more point prompt. */
    @Serializable
    data class Tap(val at: PointMm, val onCloth: Boolean) : ReadEdit

    @Serializable
    data class ReplaceOutline(val outline: Polygon) : ReadEdit

    @Serializable
    data class AddHole(val hole: Polygon) : ReadEdit

    @Serializable
    data class RemoveHole(val index: Int) : ReadEdit

    @Serializable
    data class ConfirmBorder(val edge: ClothEdgeId, val width: Mm) : ReadEdit

    @Serializable
    data class RejectBorder(val edge: ClothEdgeId) : ReadEdit

    @Serializable
    data class AddFlaw(val flaw: Flaw) : ReadEdit

    /** Final only (US-210): the reader outlines the flaw around the tap. */
    @Serializable
    data class TapFlaw(val at: PointMm, val note: String?) : ReadEdit

    @Serializable
    data class RemoveFlaw(val id: FlawId) : ReadEdit

    @Serializable
    data class SetRepeat(val repeat: PrintRepeat) : ReadEdit

    @Serializable
    data class SetOneWay(val oneWay: Boolean) : ReadEdit

    /** Fixes the cloth frame: x along `selvedge`, origin where it meets `crossEdge`. */
    @Serializable
    data class ConfirmReferenceEdges(val selvedge: ClothEdgeId, val crossEdge: ClothEdgeId) : ReadEdit
}

@Serializable
data class CutCheck(
    val pieceId: PieceId,
    val maxInward: Mm,
    val maxOutward: Mm,
    val where: EdgeRef,
    val withinGuard: Boolean,
)
