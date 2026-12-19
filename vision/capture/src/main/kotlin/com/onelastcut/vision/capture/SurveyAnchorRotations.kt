package com.onelastcut.vision.capture

import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.TagId
import java.util.Collections
import kotlin.math.PI

@ConsistentCopyVisibility
data class TagRotation internal constructor(val tag: TagId, val radians: Double)

/**
 * The trusted auditor must independently audit each physical exposure against this exact draft
 * and report canonical marker orientation in its table frame. The exposure ID, file reference
 * and digest must describe the original JPEG actually audited, not a derivative or a request.
 */
class AuditedAnchorStill internal constructor(
    val layout: SurveyResult.Solved,
    val exposureId: String,
    val imageRef: FileRef,
    val photoHash: Sha256,
    rotations: List<TagRotation>,
) {
    val rotations: List<TagRotation> = Collections.unmodifiableList(rotations.toList())
}

internal sealed interface AnchorRotationResult {
    /** Rotation estimate only. Not an accepted anchor or authority to save a survey. */
    class Aggregated(val layout: SurveyResult.Solved, val rotationsRad: Map<TagId, Double>) : AnchorRotationResult

    data class Refused(val cause: AnchorRotationRefusal) : AnchorRotationResult
}

internal sealed interface AnchorRotationRefusal {
    data object StillCount : AnchorRotationRefusal
    data object WrongDraft : AnchorRotationRefusal
    data object MissingStillIdentity : AnchorRotationRefusal
    data object RepeatedStill : AnchorRotationRefusal
    data object InvalidTags : AnchorRotationRefusal
    data class NonFinite(val tag: TagId) : AnchorRotationRefusal
    data class Ambiguous(val tag: TagId) : AnchorRotationRefusal
}

internal fun aggregateAnchorRotations(
    draft: SurveyResult.Solved,
    stills: List<AuditedAnchorStill>,
): AnchorRotationResult {
    fun refuse(cause: AnchorRotationRefusal) = AnchorRotationResult.Refused(cause)

    if (stills.size != 3) return refuse(AnchorRotationRefusal.StillCount)
    if (stills.any { it.layout !== draft }) return refuse(AnchorRotationRefusal.WrongDraft)
    if (stills.any { it.exposureId.isBlank() || it.photoHash.hex.isBlank() }) {
        return refuse(AnchorRotationRefusal.MissingStillIdentity)
    }
    if (stills.map { it.exposureId }.toSet().size != stills.size ||
        stills.map { it.photoHash }.toSet().size != stills.size
    ) {
        return refuse(AnchorRotationRefusal.RepeatedStill)
    }

    val readings = stills.map { still ->
        still.rotationRefusal()?.let { return refuse(it) }
        still.rotations.associate { it.tag to it.radians }
    }
    val medians = tableTags.associateWith { tag ->
        val angles = readings.map { it.getValue(tag) }
        circularMedian(angles) ?: return refuse(AnchorRotationRefusal.Ambiguous(tag))
    }
    return AnchorRotationResult.Aggregated(draft, snapshot(medians))
}

internal fun AuditedAnchorStill.rotationRefusal(): AnchorRotationRefusal? {
    // Keep the list until validation so a map cannot hide a duplicate detection.
    if (rotations.size != tableTags.size || rotations.map { it.tag }.toSet() != tableTags.toSet()) {
        return AnchorRotationRefusal.InvalidTags
    }
    return tableTags.firstOrNull { tag -> rotations.any { it.tag == tag && !it.radians.isFinite() } }
        ?.let(AnchorRotationRefusal::NonFinite)
}

private const val TURN = 2 * PI

private fun wrap(radians: Double): Double {
    val remainder = radians % TURN
    return when {
        remainder >= PI -> remainder - TURN
        remainder < -PI -> remainder + TURN
        remainder == 0.0 -> 0.0
        else -> remainder
    }
}

private fun circularMedian(angles: List<Double>): Double? {
    val (a, b, c) = angles.map(::wrap).sorted()
    // A strictly empty half-turn gives the unique cut: the middle sample on the other
    // side is the median. This defines an unambiguous branch, not an audit tolerance.
    return when {
        c - a < PI -> b
        b - a > PI -> c
        c - b > PI -> a
        else -> null
    }
}
