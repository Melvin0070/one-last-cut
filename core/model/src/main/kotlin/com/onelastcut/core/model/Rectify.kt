package com.onelastcut.core.model

import java.time.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Serialising [profiles] to JSON needs `allowStructuredMapKeys`. */
@Serializable
data class TableSurvey(
    val id: SurveyId,
    val tagPositions: Map<TagId, PointMm>,
    val residualMm: Double,
    val profiles: Map<ProfileKey, MeasuredProfile>,
)

@Serializable
data class ProfileKey(val deviceModel: String, val cameraId: String, val posture: Posture)

@Serializable
enum class Posture { NEAR_NADIR, TILTED }

/** With no profile for a key the base guard is 10 mm and plans say "accuracy not yet measured" (decision 0007). */
@Serializable
data class MeasuredProfile(
    val worstErrorMm: Double,
    val medianErrorMm: Double,
    val baseGuard: Mm,
    @Serializable(with = IsoDateSerializer::class) val measuredOn: LocalDate,
)

/** `edgeErrorPercent` is empty and `centreErrorMm` null when the tag was not found. */
@Serializable
data class TagAudit(
    val id: TagId,
    val found: Boolean,
    val edgeErrorPercent: List<Double>,
    val centreErrorMm: Double?,
)

@Serializable
data class MeasurementAudit(
    val rmsPx: Double,
    val tagsUsed: Int,
    val perTag: List<TagAudit>,
    val maxIncidenceDeg: Double,
)

@Serializable
sealed interface RectifyResult

/**
 * `tagHull` is in the table frame. When `accuracyMeasured` is false no measured profile exists: `baseGuard` is 10 mm
 * and everything derived from the plan says "accuracy not yet measured".
 */
@Serializable
data class RectifiedPlan(
    val imageRef: FileRef,
    val mmPerPx: Double,
    val imageToTable: Homography,
    val surveyId: SurveyId,
    val tagHull: Polygon,
    val audit: MeasurementAudit,
    val baseGuard: Mm,
    val accuracyMeasured: Boolean,
    val partial: Boolean,
) : RectifyResult

@Serializable
sealed interface StaleResult {
    @Serializable
    data class Same(val residualMm: Double) : StaleResult

    /** A slide does not invalidate the plan: marking distances are in the cloth frame (decision 0015). */
    @Serializable
    data class Slid(val move: Rigid2D, val residualMm: Double) : StaleResult

    @Serializable
    data class Changed(val residualMm: Double, val where: PointMm) : StaleResult
}

internal object IsoDateSerializer : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("com.onelastcut.IsoDate", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}
