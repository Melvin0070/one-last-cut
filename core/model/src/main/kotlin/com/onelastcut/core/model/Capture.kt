package com.onelastcut.core.model

import kotlinx.serialization.Serializable

@Serializable
sealed interface CaptureConfig {
    @Serializable
    data object Full : CaptureConfig

    @Serializable
    data class Partial(val declaration: PartialDeclaration) : CaptureConfig

    /** Final only (decision 0014). */
    @Serializable
    data object CloseRange : CaptureConfig
}

/** The sides of the table on which the tailor says the cloth runs past the markers. */
@Serializable
data class PartialDeclaration(val outsideFrame: Set<TableSide>)

@Serializable
enum class TableSide { LEFT, RIGHT, NEAR, FAR }

/** In the order they are spoken: only the first failing gate is said aloud. */
@Serializable
enum class Gate { MARKERS, COVERAGE, INCIDENCE, TILT, EXPOSURE, GLARE, STILLNESS, SHARPNESS }

/** `refusal` is set when the gate does not pass. */
@Serializable
data class GateReading(
    val gate: Gate,
    val value: Double,
    val threshold: Double,
    val passed: Boolean,
    val refusal: Refused? = null,
)

/** `ready` is the capture module's own verdict, because [Gate.TILT] coaches and never blocks. */
@Serializable
data class GateState(val readings: List<GateReading>, val tagsFound: Set<TagId>, val ready: Boolean)

@Serializable
enum class DistortionCorrection { OFF, FAST, HIGH_QUALITY, UNAVAILABLE }

@Serializable
enum class IntrinsicsSource { LENS_CALIBRATION, FOCAL_LENGTH, ASSUMED }

@Serializable
data class CaptureMeta(
    val captureId: CaptureId,
    val cameraId: String,
    val widthPx: Int,
    val heightPx: Int,
    val distortionCorrection: DistortionCorrection,
    val intrinsicsSource: IntrinsicsSource,
    val exposureNanos: Long?,
    val iso: Int?,
    val focusDistanceDioptres: Double?,
    val focalLengthMm: Double?,
    val opticalStabilisation: Boolean?,
    val gatesAtShutter: GateState,
)

@Serializable
sealed interface CaptureResult

@Serializable
data class Still(
    val imageRef: FileRef,
    val rotationDegrees: Int,
    val meta: CaptureMeta,
    val partial: PartialDeclaration?,
    val manualShutter: Boolean,
) : CaptureResult
