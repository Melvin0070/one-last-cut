package com.onelastcut.vision.rectify

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.Bundle
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TableSurvey
import com.onelastcut.core.model.TagId
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Runs in the library's standalone test APK, without replacing or starting the app. */
class StillTagInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) = start()

    override fun onStart() {
        val failure = runCatching {
            runBlocking { exerciseDetector() }
            exerciseQrCodes()
        }.exceptionOrNull()
        finish(
            if (failure == null) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply {
                putString("stream", failure?.stackTraceToString() ?: "Still tag and QR JNI checks passed\n")
            },
        )
    }
}

/** The round trip decision 0024 asks for, at the length of a card's code. */
private fun exerciseQrCodes() {
    val text = "OLC1:${"0123456789abcdef".repeat(4)}:${"fedcba9876543210".repeat(4)}"
    val drawing = QrCodes.draw(text)
    check(drawing is QrDrawing.Ready) { "$drawing" }
    for (scale in listOf(3, 6, 10)) {
        val (side, luma) = drawing.modules.luma(scale)
        check(QrCodes.read(side, side, luma) == QrReading.Text(text)) { "At $scale px a module" }
    }
    check(QrCodes.read(200, 200, ByteArray(200 * 200) { -1 }) == QrReading.NoCode)
}

private suspend fun exerciseDetector() {
    val luma = ByteArray(WIDTH * HEIGHT) { -1 }
    for (id in 0..5) paint(luma, id)
    val found = detectStillTags(WIDTH, HEIGHT, luma)
    check(found is StillTagDetection.Detected) { "$found" }
    check(found.widthPx == WIDTH && found.heightPx == HEIGHT)
    check(found.tags.map { it.id.value } == (0..5).toList())
    for (tag in found.tags) {
        val id = tag.id.value
        val (cx, cy) = centre(id)
        val expected = if (id == 4) {
            listOf(cx + 120 to cy - 120, cx - 120 to cy - 120, cx - 120 to cy + 120, cx + 120 to cy + 120)
        } else {
            listOf(cx - 120 to cy - 120, cx - 120 to cy + 120, cx + 120 to cy + 120, cx + 120 to cy - 120)
        }
        tag.corners.zip(expected).forEach { (actual, xy) ->
            val error = hypot(actual.x - (xy.first - 0.5), actual.y - (xy.second - 0.5))
            check(error <= 1.0) { "T$id corner $actual does not match $xy" }
        }
    }
    val knownWorld = (0..5).map(::syntheticSurvey)
    val audit = auditStillCorners(found.tags, knownWorld)
    check(audit is StillCornerAudit.Consistent) { "$audit" }
    val h = audit.imageToTable.rowMajor
    for ((x, y) in listOf(300 to 180, 800 to 500, 1040 to 700)) {
        val u = 799.5 + x * 2
        val v = 2299.5 - y * 2
        val w = h[6] * u + h[7] * v + h[8]
        val error = hypot((h[0] * u + h[1] * v + h[2]) / w - x, (h[3] * u + h[4] * v + h[5]) / w - y)
        check(error < 0.5) { "Independent point ($x, $y): $error mm" }
    }

    exerciseRectification(luma, knownWorld)

    luma.fill(-1)
    for (id in 0..5) paint(luma, id, raised = id == 5)
    val raised = detectStillTags(WIDTH, HEIGHT, luma)
    check(raised is StillTagDetection.Detected) { "$raised" }
    val refused = auditStillCorners(raised.tags, knownWorld)
    check(refused is StillCornerAudit.Refused && refused.reason is CornerRefusal.TagOutlier) { "$refused" }
    check(refused.reason.id == TagId(5)) { "$refused" }
    val lifted = rectifyScene(luma, knownWorld)
    check(lifted is StillRectification.CornersRefused && lifted.reason is CornerRefusal.TagOutlier) { "$lifted" }
    check(lifted.reason.id == TagId(5)) { "$lifted" }

    luma.fill(-1)
    for (id in 0..4) paint(luma, id)
    val incomplete = StillTagDetection.Refused(StillTagRefusal.INCOMPLETE_OR_DUPLICATE_SET)
    check(detectStillTags(WIDTH, HEIGHT, luma) == incomplete)
    paint(luma, 5)
    paint(luma, 0, location = 2000 to 1450)
    check(detectStillTags(WIDTH, HEIGHT, luma) == incomplete)
    check(detectStillTags(WIDTH, HEIGHT - 1, luma) == StillTagDetection.Refused(StillTagRefusal.INPUT_EXTENT))
    val cancelled = Job().apply { cancel() }
    val result = runCatching { withContext(cancelled) { detectStillTags(WIDTH, HEIGHT, luma) } }
    check(result.exceptionOrNull() is CancellationException) { "Cancelled detection delivered $result" }
}

private suspend fun exerciseRectification(luma: ByteArray, world: List<SurveyedTagCorners>) {
    // Paint an independent reference in the usable interior, away from the fiducials.
    for (y in 1296 until 1304) luma.fill(0, y * WIDTH + 2396, y * WIDTH + 2404)
    val result = rectifyScene(luma, world, checkRefusals = true)
    check(result is StillRectification.Audited) { "$result" }
    check(result.audit.tagsUsed == 6 && result.audit.perTag.all { it.found && it.edgeErrorPercent.size == 4 })
    check(result.frame.mmPerPx == Mm(0.5) && result.audit.maxIncidenceDeg < 40)
    val h = result.imageToTable.rowMajor
    for ((x, y) in listOf(300 to 180, 800 to 500, 1040 to 700)) {
        val u = 799.5 + x * 2
        val v = 2299.5 - y * 2
        val w = h[6] * u + h[7] * v + h[8]
        val recovered = hypot((h[0] * u + h[1] * v + h[2]) / w - x, (h[3] * u + h[4] * v + h[5]) / w - y)
        check(recovered <= 0.5) { "Audited point ($x, $y): $recovered mm" }
    }
    val marker = result.frame.toRaster(MetricRasterWorldPoint(Mm(800.0), Mm(500.0)))
    val rgba = result.copyRgba()
    fun red(col: Int, row: Int) = rgba[(row * result.frame.width + col) * 4].toInt() and 255
    check(red(marker.u.toInt(), marker.v.toInt()) < 32)
    check(red(marker.u.toInt(), marker.v.toInt() - 12) > 224)
}

private suspend fun rectifyScene(
    luma: ByteArray,
    world: List<SurveyedTagCorners>,
    checkRefusals: Boolean = false,
): StillRectification {
    val jpeg = encodeScene(luma)
    val ref = FileRef("synthetic-original.jpg")
    val id = CaptureId("synthetic-exposure")
    val meta = CaptureMeta(
        id, "rear", WIDTH, HEIGHT, DistortionCorrection.OFF, IntrinsicsSource.LENS_CALIBRATION,
        null, null, null, null, null, GateState(emptyList(), emptySet(), false),
    )
    val still = Still(ref, 90, meta, null, true)
    val hash = Sha256(MessageDigest.getInstance("SHA-256").digest(jpeg).toHexString())
    val evidence = SensorStillEvidence(
        id, ref, hash,
        SensorIntrinsics(2000.0, 2000.0, 1999.5, 1499.5, IntrinsicsSource.LENS_CALIBRATION),
        StillLensPath.NO_CORRECTION_REQUIRED, DistortionCorrection.OFF,
    )
    val survey = TableSurvey(SurveyId("synthetic"), world.associate { it.id to it.centre }, 0.0, emptyMap())
    val rotations = world.associate { it.id to if (it.id.value == 4) -PI / 2 else 0.0 }
    if (checkRefusals) {
        check(
            rectifyOriginalStill(still, jpeg, evidence.copy(originalRef = FileRef("wrong.jpg")), survey, rotations) ==
                StillRectification.StillIdentityMismatch,
        )
        check(
            rectifyOriginalStill(still, jpeg, evidence.copy(lensPath = StillLensPath.UNVERIFIED), survey, rotations) ==
                StillRectification.LensNotCleared,
        )
        check(rectifyOriginalStill(still, jpeg, evidence, survey, emptyMap()) == StillRectification.InvalidSurvey)
        val steep = evidence.copy(intrinsics = evidence.intrinsics.copy(fx = 500.0, fy = 500.0))
        check(rectifyOriginalStill(still, jpeg, steep, survey, rotations) is StillRectification.SteepIncidence)
        val wrongHash = Sha256((if (hash.hex.startsWith('0')) "1" else "0") + hash.hex.drop(1))
        check(
            rectifyOriginalStill(still, jpeg, evidence.copy(originalSha256 = wrongHash), survey, rotations) ==
                StillRectification.AdmissionRefused(OriginalStillRefusal.HASH_MISMATCH),
        )
    }
    return rectifyOriginalStill(still, jpeg, evidence, survey, rotations)
}

private fun encodeScene(luma: ByteArray): ByteArray {
    val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
    try {
        val row = IntArray(WIDTH)
        for (y in 0 until HEIGHT) {
            for (x in row.indices) {
                val grey = luma[y * WIDTH + x].toInt() and 255
                row[x] = (0xff shl 24) or (grey * 0x010101)
            }
            bitmap.setPixels(row, 0, WIDTH, 0, y, WIDTH, 1)
        }
        return ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it))
            it.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}

private const val WIDTH = 4000
private const val HEIGHT = 3000

// The eight black/white rows from the six checked-in kit PDF streams, not generated by the tested runtime.
private val kitPattern = listOf(
    intArrayOf(0xff, 0xef, 0xcb, 0xf5, 0xf3, 0xa3, 0xa9, 0xff),
    intArrayOf(0xff, 0xb7, 0xa5, 0xf3, 0xe1, 0x8b, 0xc9, 0xff),
    intArrayOf(0xff, 0xc7, 0xef, 0xb7, 0xfd, 0xdb, 0x89, 0xff),
    intArrayOf(0xff, 0xf3, 0xd9, 0xb5, 0x8d, 0x8f, 0xb1, 0xff),
    intArrayOf(0xff, 0xdd, 0xfd, 0xd7, 0x85, 0xe1, 0xd1, 0xff),
    intArrayOf(0xff, 0xe5, 0xc7, 0x95, 0xc9, 0xb9, 0xe1, 0xff),
)

private fun centre(id: Int) = 800 + id % 3 * 1100 to 2300 - id / 3 * 1560

private fun paint(luma: ByteArray, id: Int, raised: Boolean = false, location: Pair<Int, Int> = centre(id)) {
    val (cx, cy) = location
    // Nadir pinhole, 2 px/mm on the table. Raised plane is 20 mm above the table, depth 1000 mm.
    val scale = if (raised) 1000.0 / 980 else 1.0
    fun edge(c: Int, origin: Int, delta: Int) = (origin + scale * (c - origin + delta)).roundToInt()
    for (y in 0..7) {
        for (x in 0..7) {
            val row = if (id == 4) 7 - x else y
            val col = if (id == 4) y else x
            if ((kitPattern[id][row] and (1 shl (7 - col))) == 0) continue
            val left = edge(cx, WIDTH / 2, 30 * x - 120)
            val right = edge(cx, WIDTH / 2, 30 * (x + 1) - 120)
            val top = edge(cy, HEIGHT / 2, 30 * y - 120)
            val bottom = edge(cy, HEIGHT / 2, 30 * (y + 1) - 120)
            for (line in top until bottom) luma.fill(0, line * WIDTH + left, line * WIDTH + right)
        }
    }
}

private fun syntheticSurvey(id: Int): SurveyedTagCorners {
    val cx = id % 3 * 550
    val cy = id / 3 * 780
    fun mm(x: Int, y: Int) = PointMm(Mm(x.toDouble()), Mm(y.toDouble()))
    val offsets = listOf(-60 to 60, -60 to -60, 60 to -60, 60 to 60)
    return SurveyedTagCorners(
        TagId(id), mm(cx, cy), offsets.map { (x, y) -> if (id == 4) mm(cx + y, cy - x) else mm(cx + x, cy + y) },
    )
}
