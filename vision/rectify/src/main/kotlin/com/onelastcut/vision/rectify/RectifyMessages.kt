package com.onelastcut.vision.rectify

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/**
 * String resource for a cause or action key from [AuditedStillRectifier]'s refusals, or null for another module's
 * key. Arguments: `tag` is a marker number (Count), `angle` degrees and `percent` print scale (Decimal).
 */
fun rectifyTextResource(textKey: String): Int? = when (textKey) {
    "rectify.busy" -> R.string.rectify_busy
    "rectify.retry" -> R.string.rectify_retry
    "rectify.optics_unverified" -> R.string.rectify_optics_unverified
    "rectify.check_lens" -> R.string.rectify_check_lens
    "rectify.partial_unsupported" -> R.string.rectify_partial_unsupported
    "rectify.capture_full" -> R.string.rectify_capture_full
    "rectify.survey_unusable" -> R.string.rectify_survey_unusable
    "rectify.resurvey" -> R.string.rectify_resurvey
    "rectify.photo_unreadable" -> R.string.rectify_photo_unreadable
    "rectify.photo_changed" -> R.string.rectify_photo_changed
    "rectify.retake" -> R.string.rectify_retake
    "rectify.markers_missing" -> R.string.rectify_markers_missing
    "rectify.show_six_markers" -> R.string.rectify_show_six_markers
    "rectify.marker_unreadable" -> R.string.rectify_marker_unreadable
    "rectify.detector_unavailable" -> R.string.rectify_detector_unavailable
    "rectify.photo_inconsistent" -> R.string.rectify_photo_inconsistent
    "rectify.print_scale" -> R.string.rectify_print_scale
    "rectify.reprint" -> R.string.rectify_reprint
    "rectify.tag_inconsistent" -> R.string.rectify_tag_inconsistent
    "rectify.check_tag" -> R.string.rectify_check_tag
    "rectify.tag_not_flat" -> R.string.rectify_tag_not_flat
    "rectify.tape_tag_down" -> R.string.rectify_tape_tag_down
    "rectify.tag_moved" -> R.string.rectify_tag_moved
    "rectify.replace_or_resurvey" -> R.string.rectify_replace_or_resurvey
    "rectify.angle_too_steep" -> R.string.rectify_angle_too_steep
    "rectify.retake_closer" -> R.string.rectify_retake_closer
    "rectify.pose_unreliable" -> R.string.rectify_pose_unreliable
    "rectify.raster_failed" -> R.string.rectify_raster_failed
    "rectify.raster_not_saved" -> R.string.rectify_raster_not_saved
    "rectify.profile_invalid" -> R.string.rectify_profile_invalid
    "rectify.rerun_accuracy_test" -> R.string.rectify_rerun_accuracy_test
    "rectify.not_offered" -> R.string.rectify_not_offered
    "rectify.tighten_posture" -> R.string.rectify_tighten_posture
    else -> null
}

/** Section 6.4's stored copy: JPEG quality 90 of the audited raster. Null when the encoder fails. */
fun encodeMetricRasterJpeg(rectification: StillRectification.Audited): ByteArray? {
    val frame = rectification.frame
    val rgba = rectification.copyRgba()
    val bitmap = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
    try {
        val row = IntArray(frame.width)
        for (v in 0 until frame.height) {
            for (u in row.indices) {
                val i = (v * frame.width + u) * 4
                row[u] = (0xff shl 24) or ((rgba[i].toInt() and 255) shl 16) or
                    ((rgba[i + 1].toInt() and 255) shl 8) or (rgba[i + 2].toInt() and 255)
            }
            bitmap.setPixels(row, 0, frame.width, 0, v, frame.width, 1)
        }
        return ByteArrayOutputStream().use { out ->
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, RASTER_JPEG_QUALITY, out)) out.toByteArray() else null
        }
    } finally {
        bitmap.recycle()
    }
}

private const val RASTER_JPEG_QUALITY = 90
