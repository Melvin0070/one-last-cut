package com.onelastcut.app

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TagId
import com.onelastcut.core.model.Um
import com.onelastcut.orders.MicroDeg
import com.onelastcut.orders.RoomSurveyStore
import com.onelastcut.orders.SurveyDocument
import com.onelastcut.orders.SurveyPut
import com.onelastcut.orders.SurveyRecord
import com.onelastcut.vision.capture.AcceptedSurveyAnchor
import com.onelastcut.vision.capture.AnchoredSurvey
import com.onelastcut.vision.capture.SurveyResult
import com.onelastcut.vision.capture.SurveySave
import com.onelastcut.vision.capture.SurveyWrite
import com.onelastcut.vision.capture.TagPair
import com.onelastcut.vision.capture.saveSurvey
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal sealed interface SurveyStorageSave {
    data class Saved(val id: SurveyId) : SurveyStorageSave
    data object InvalidAnchor : SurveyStorageSave
    data object InvalidTable : SurveyStorageSave
    data object DuplicateId : SurveyStorageSave
    data object Unavailable : SurveyStorageSave
}

/** Connects accepted capture evidence to the immutable Room insert. Does not select an active survey. */
internal class SurveyStorageAdapter(private val put: suspend (SurveyRecord) -> SurveyPut) {
    constructor(store: RoomSurveyStore) : this(store::put)

    suspend fun save(
        id: SurveyId,
        name: String,
        createdMs: Long,
        solution: SurveyResult.Solved,
        anchor: AcceptedSurveyAnchor,
    ): SurveyStorageSave = withContext(Dispatchers.IO) {
        // Acknowledge only in-memory staging at the synchronous capture boundary. The gate's
        // provisional Saved is local until the suspending Room insert confirms the actual write.
        when (val staged = saveSurvey(id, name, createdMs, solution, anchor) { SurveyWrite.Stored }) {
            is SurveySave.Saved -> persist(staged.record)
            SurveySave.InvalidAnchor -> SurveyStorageSave.InvalidAnchor
            SurveySave.InvalidTable -> SurveyStorageSave.InvalidTable
            SurveySave.DuplicateId -> SurveyStorageSave.DuplicateId
            SurveySave.Unavailable -> SurveyStorageSave.Unavailable
        }
    }

    private suspend fun persist(survey: AnchoredSurvey): SurveyStorageSave {
        val solution = survey.solution
        val centres = mutableMapOf<TagId, PointUm>()
        for ((tag, point) in solution.centres) {
            val x = point.x.canonicalUm() ?: return SurveyStorageSave.InvalidAnchor
            val y = point.y.canonicalUm() ?: return SurveyStorageSave.InvalidAnchor
            centres[tag] = PointUm(x, y)
        }
        // The capture gate currently rounds centres with ties toward positive infinity. Never
        // substitute different centres for the ones that anchor validation actually checked.
        if (centres != survey.centres) return SurveyStorageSave.InvalidAnchor
        val rotations = mutableMapOf<TagId, MicroDeg>()
        for ((tag, radians) in survey.anchor.rotationsRad) {
            val rounded = canonicalInteger(Math.toDegrees(radians) * MICRO_DEG_PER_DEG)
                ?: return SurveyStorageSave.InvalidAnchor
            rotations[tag] = MicroDeg(rounded)
        }
        if (!roundedFootprintsSeparate(centres, rotations, survey.tagSize)) return SurveyStorageSave.InvalidAnchor

        val checkBars = mutableMapOf<TagId, Um>()
        for ((tag, checkBar) in solution.input.checkBars) {
            checkBars[tag] = checkBar.canonicalUm() ?: return SurveyStorageSave.InvalidTable
        }
        val document = SurveyDocument(
            distances = solution.input.distances.canonicalPairs() ?: return SurveyStorageSave.InvalidTable,
            checkBars = checkBars,
            centres = centres,
            rotations = rotations,
            anchorPhotoHash = survey.anchor.photoHash,
            rms = solution.rms.canonicalUm() ?: return SurveyStorageSave.InvalidTable,
            residuals = solution.residuals.canonicalPairs() ?: return SurveyStorageSave.InvalidTable,
        )
        return when (put(SurveyRecord(survey.id, survey.name, survey.createdMs, document))) {
            SurveyPut.Stored -> SurveyStorageSave.Saved(survey.id)
            SurveyPut.DuplicateId -> SurveyStorageSave.DuplicateId
            SurveyPut.Invalid -> SurveyStorageSave.InvalidTable
            SurveyPut.Unavailable -> SurveyStorageSave.Unavailable
        }
    }
}

private const val MAX_CANONICAL_INT = 9_007_199_254_740_991.0
private const val MICRO_DEG_PER_DEG = 1_000_000.0

private fun canonicalInteger(value: Double): Long? = round(value)
    .takeIf { it.isFinite() && abs(it) <= MAX_CANONICAL_INT }
    ?.toLong()

private fun Mm.canonicalUm(): Um? = canonicalInteger(value * 1000.0)?.let(::Um)

private fun Map<TagPair, Mm>.canonicalPairs(): Map<String, Um>? = buildMap {
    for ((pair, mm) in this@canonicalPairs) {
        val a = pair.first.value
        val b = pair.second.value
        put("${minOf(a, b)}.${maxOf(a, b)}", mm.canonicalUm() ?: return null)
    }
}

private data class SurveyAxis(val x: Double, val y: Double) {
    fun dot(other: SurveyAxis) = x * other.x + y * other.y
}

// The capture gate checks unquantized angles. At the clearance boundary, a rounded angle can
// reduce the gap, so apply the same separating-axis criterion to the actual stored representation.
private fun roundedFootprintsSeparate(
    centres: Map<TagId, PointUm>,
    rotations: Map<TagId, MicroDeg>,
    size: Um,
): Boolean {
    val axes = rotations.mapValues { (_, angle) ->
        val radians = Math.toRadians(angle.value / MICRO_DEG_PER_DEG)
        val c = cos(radians)
        val s = sin(radians)
        listOf(SurveyAxis(c, s), SurveyAxis(-s, c))
    }
    return TagPair.entries.all { pair ->
        val a = centres.getValue(pair.first)
        val b = centres.getValue(pair.second)
        val delta = SurveyAxis((b.x.value - a.x.value).toDouble(), (b.y.value - a.y.value).toDouble())
        val pairAxes = axes.getValue(pair.first) + axes.getValue(pair.second)
        pairAxes.any { axis ->
            val reach = (size.value / 2.0) * pairAxes.sumOf { abs(it.dot(axis)) }
            abs(delta.dot(axis)) - reach >= 1.0
        }
    }
}
