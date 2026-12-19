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
import com.onelastcut.vision.capture.AnchoredSurvey
import com.onelastcut.vision.capture.SurveyResult
import com.onelastcut.vision.capture.SurveySave
import com.onelastcut.vision.capture.SurveyWrite
import com.onelastcut.vision.capture.TagPair
import com.onelastcut.vision.capture.VerifiedSurveyAnchor
import com.onelastcut.vision.capture.saveVerifiedSurvey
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

/** Inserts only capture-verified surveys. The caller must pass the exact draft used for acquisition. */
internal class SurveyStorageAdapter(private val store: RoomSurveyStore) {

    suspend fun saveVerified(
        id: SurveyId,
        name: String,
        createdMs: Long,
        solution: SurveyResult.Solved,
        anchor: VerifiedSurveyAnchor,
    ): SurveyStorageSave = withContext(Dispatchers.IO) {
        // Acknowledge only in-memory staging at the synchronous capture boundary. The gate's
        // provisional Saved is local until the suspending Room insert confirms the actual write.
        when (val staged = saveVerifiedSurvey(id, name, createdMs, solution, anchor) { SurveyWrite.Stored }) {
            is SurveySave.Saved -> when (val prepared = prepareSurveyRecord(staged.record)) {
                is PreparedSurveyRecord.Ready -> store.put(prepared.record).toStorageSave(id)
                PreparedSurveyRecord.InvalidAnchor -> SurveyStorageSave.InvalidAnchor
                PreparedSurveyRecord.InvalidTable -> SurveyStorageSave.InvalidTable
            }
            SurveySave.InvalidAnchor -> SurveyStorageSave.InvalidAnchor
            SurveySave.InvalidTable -> SurveyStorageSave.InvalidTable
            SurveySave.DuplicateId -> SurveyStorageSave.DuplicateId
            SurveySave.Unavailable -> SurveyStorageSave.Unavailable
        }
    }
}

internal sealed interface PreparedSurveyRecord {
    data class Ready(val record: SurveyRecord) : PreparedSurveyRecord
    data object InvalidAnchor : PreparedSurveyRecord
    data object InvalidTable : PreparedSurveyRecord
}

/** Canonical conversion only. Does not verify acquisition or write to storage. */
internal fun prepareSurveyRecord(survey: AnchoredSurvey): PreparedSurveyRecord {
    val solution = survey.solution
    val centres = mutableMapOf<TagId, PointUm>()
    for ((tag, point) in solution.centres) {
        val x = point.x.canonicalUm() ?: return PreparedSurveyRecord.InvalidAnchor
        val y = point.y.canonicalUm() ?: return PreparedSurveyRecord.InvalidAnchor
        centres[tag] = PointUm(x, y)
    }
    // The capture gate currently rounds centres with ties toward positive infinity. Never
    // substitute different centres for the ones that anchor validation actually checked.
    if (centres != survey.centres) return PreparedSurveyRecord.InvalidAnchor
    val rotations = mutableMapOf<TagId, MicroDeg>()
    for ((tag, radians) in survey.anchor.rotationsRad) {
        val rounded = canonicalInteger(Math.toDegrees(radians) * MICRO_DEG_PER_DEG)
            ?: return PreparedSurveyRecord.InvalidAnchor
        rotations[tag] = MicroDeg(rounded)
    }
    if (!roundedFootprintsSeparate(centres, rotations, survey.tagSize)) return PreparedSurveyRecord.InvalidAnchor

    val checkBars = mutableMapOf<TagId, Um>()
    for ((tag, checkBar) in solution.input.checkBars) {
        checkBars[tag] = checkBar.canonicalUm() ?: return PreparedSurveyRecord.InvalidTable
    }
    val document = SurveyDocument(
        distances = solution.input.distances.canonicalPairs() ?: return PreparedSurveyRecord.InvalidTable,
        checkBars = checkBars,
        centres = centres,
        rotations = rotations,
        anchorPhotoHash = survey.anchor.photoHash,
        rms = solution.rms.canonicalUm() ?: return PreparedSurveyRecord.InvalidTable,
        residuals = solution.residuals.canonicalPairs() ?: return PreparedSurveyRecord.InvalidTable,
    )
    return PreparedSurveyRecord.Ready(SurveyRecord(survey.id, survey.name, survey.createdMs, document))
}

private fun SurveyPut.toStorageSave(id: SurveyId): SurveyStorageSave = when (this) {
    SurveyPut.Stored -> SurveyStorageSave.Saved(id)
    SurveyPut.DuplicateId -> SurveyStorageSave.DuplicateId
    SurveyPut.Invalid -> SurveyStorageSave.InvalidTable
    SurveyPut.Unavailable -> SurveyStorageSave.Unavailable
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
