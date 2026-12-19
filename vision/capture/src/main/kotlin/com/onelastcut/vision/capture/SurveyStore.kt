package com.onelastcut.vision.capture

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TagId
import com.onelastcut.core.model.Um
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

internal val TAG_SIZE = Um(120_000)

/** Read-only anchor data delivered to storage. Angles are in radians. */
sealed class SurveyAnchorData {
    internal abstract val surveyedLayout: SurveyResult.Solved
    abstract val photoHash: Sha256
    abstract val rotationsRad: Map<TagId, Double>
}

/** Acquisition-verified handoff. The original is the frozen shutter record for the first exposure. */
sealed class VerifiedSurveyAnchor : SurveyAnchorData() {
    abstract val originalStill: Still
}

/** Legacy candidate with no exposure provenance. Not accepted by [saveVerifiedSurvey]. */
class AcceptedSurveyAnchor(
    internal override val surveyedLayout: SurveyResult.Solved,
    override val photoHash: Sha256,
    rotationsRad: Map<TagId, Double>,
) : SurveyAnchorData() {
    override val rotationsRad = snapshot(rotationsRad)
}

class AnchoredSurvey internal constructor(
    val id: SurveyId,
    val name: String,
    val createdMs: Long,
    val solution: SurveyResult.Solved,
    val anchor: SurveyAnchorData,
) {
    val centres: Map<TagId, PointUm> = snapshot(
        solution.centres.mapValues { (_, p) ->
            PointUm(Um((p.x.value * 1000).roundToLong()), Um((p.y.value * 1000).roundToLong()))
        },
    )
    val tagSize = TAG_SIZE
}

/** Orders adapter: atomically insert an immutable survey, never overwrite an existing id. Call off the UI thread. */
fun interface SurveyStore {
    fun insert(record: AnchoredSurvey): SurveyWrite
}

sealed interface SurveyWrite {
    data object Stored : SurveyWrite
    data object DuplicateId : SurveyWrite
    data object Unavailable : SurveyWrite
}

sealed interface SurveySave {
    data class Saved(val record: AnchoredSurvey) : SurveySave
    data object InvalidAnchor : SurveySave
    data object InvalidTable : SurveySave
    data object DuplicateId : SurveySave
    data object Unavailable : SurveySave
}

/** Legacy path pending migration of the app storage adapter. Prefer [saveVerifiedSurvey]. */
fun saveSurvey(
    id: SurveyId,
    name: String,
    createdMs: Long,
    solution: SurveyResult.Solved,
    anchor: AcceptedSurveyAnchor,
    store: SurveyStore,
): SurveySave = insertSurvey(id, name, createdMs, solution, anchor, store)

fun saveVerifiedSurvey(
    id: SurveyId,
    name: String,
    createdMs: Long,
    solution: SurveyResult.Solved,
    anchor: VerifiedSurveyAnchor,
    store: SurveyStore,
): SurveySave = insertSurvey(id, name, createdMs, solution, anchor, store)

private fun insertSurvey(
    id: SurveyId,
    name: String,
    createdMs: Long,
    solution: SurveyResult.Solved,
    anchor: SurveyAnchorData,
    store: SurveyStore,
): SurveySave {
    if (id.value.isBlank() || name.isBlank() || createdMs < 0) return SurveySave.InvalidTable
    if (anchor.surveyedLayout !== solution || anchor.rotationsRad.keys != solution.centres.keys ||
        anchor.rotationsRad.values.any { !it.isFinite() } ||
        anchor.photoHash.hex.length != 64 || anchor.photoHash.hex.any { it !in "0123456789abcdef" }
    ) {
        return SurveySave.InvalidAnchor
    }
    val record = AnchoredSurvey(id, name, createdMs, solution, anchor)
    if (!footprintsSeparated(record)) return SurveySave.InvalidAnchor
    return when (store.insert(record)) {
        SurveyWrite.Stored -> SurveySave.Saved(record)
        SurveyWrite.DuplicateId -> SurveySave.DuplicateId
        SurveyWrite.Unavailable -> SurveySave.Unavailable
    }
}

private data class Axis(val x: Double, val y: Double) {
    fun dot(other: Axis) = x * other.x + y * other.y
}

private fun footprintsSeparated(record: AnchoredSurvey): Boolean {
    val halfSizeUm = record.tagSize.value / 2.0
    val axes = record.anchor.rotationsRad.mapValues { (_, theta) ->
        val c = cos(theta)
        val s = sin(theta)
        listOf(Axis(c, s), Axis(-s, c))
    }
    return TagPair.entries.all { pair ->
        val a = record.centres.getValue(pair.first)
        val b = record.centres.getValue(pair.second)
        val delta = Axis((b.x.value - a.x.value).toDouble(), (b.y.value - a.y.value).toDouble())
        val pairAxes = axes.getValue(pair.first) + axes.getValue(pair.second)
        // A separating axis exists among the edges' normals. Test in the stored frame and
        // require a positive gap (one storage unit also avoids accepting contact via roundoff).
        pairAxes.any { axis ->
            val reach = halfSizeUm * pairAxes.sumOf { abs(it.dot(axis)) }
            abs(delta.dot(axis)) - reach >= 1.0
        }
    }
}
