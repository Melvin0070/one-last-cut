package com.onelastcut.vision.capture

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TagId
import com.onelastcut.core.model.Um
import kotlin.math.roundToLong

/** Evidence supplied by the anchor capture/audit, not by the tape fit. Angles are in radians. */
class AcceptedSurveyAnchor(
    internal val surveyedLayout: SurveyResult.Solved,
    val photoHash: Sha256,
    rotationsRad: Map<TagId, Double>,
) {
    val rotationsRad = snapshot(rotationsRad)
}

class AnchoredSurvey internal constructor(
    val id: SurveyId,
    val name: String,
    val createdMs: Long,
    val solution: SurveyResult.Solved,
    val anchor: AcceptedSurveyAnchor,
) {
    val centres: Map<TagId, PointUm> = snapshot(
        solution.centres.mapValues { (_, p) ->
            PointUm(Um((p.x.value * 1000).roundToLong()), Um((p.y.value * 1000).roundToLong()))
        },
    )
    val tagSize = Um(120_000)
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

fun saveSurvey(
    id: SurveyId,
    name: String,
    createdMs: Long,
    solution: SurveyResult.Solved,
    anchor: AcceptedSurveyAnchor,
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
    return when (store.insert(record)) {
        SurveyWrite.Stored -> SurveySave.Saved(record)
        SurveyWrite.DuplicateId -> SurveySave.DuplicateId
        SurveyWrite.Unavailable -> SurveySave.Unavailable
    }
}
