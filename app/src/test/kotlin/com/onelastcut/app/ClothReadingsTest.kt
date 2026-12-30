package com.onelastcut.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.InferenceFacts
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.MeasurementAudit
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Um
import com.onelastcut.vision.capture.CameraJpeg
import com.onelastcut.vision.capture.TagPair
import com.onelastcut.vision.reading.ClassicMatResult
import com.onelastcut.vision.reading.ClassicMatSegmenter
import com.onelastcut.vision.reading.ESTIMATE_KEEP_OFF_MM
import com.onelastcut.vision.reading.MobileSamCall
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.hypot
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** A drawn table and a stand-in for the model. What a real model gives is in LocalModelPairTest and on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ClothReadingsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob())
    private val survey = ScanTable(
        List(6) { Mm(100.0) },
        TagPair.entries.filterNot { it.optional }.associateWith {
            val a = it.first.value
            val b = it.second.value
            Mm(hypot((a % 3 - b % 3) * 800.0, (a / 3 - b / 3) * 1590.0))
        },
    )
    private val meta = CaptureMeta(
        CaptureId("c"), "0", 1600, 1600, DistortionCorrection.HIGH_QUALITY, IntrinsicsSource.FOCAL_LENGTH,
        null, null, null, null, null, GateState(emptyList(), emptySet(), true),
    )
    private val shot = ShotRecord(meta, LensRecord(1500.0, 1500.0, 799.5, 799.5, IntrinsicsSource.FOCAL_LENGTH))
    private val sha = Sha256("a".repeat(64))
    private lateinit var store: StudioStore

    @AfterTest
    fun close() = scope.cancel()

    /** 1200 x 1100 mm of cloth on the mat, or no contrast at all. */
    private fun audit(visible: Boolean = true) = PhotoAudit { _, photo, _, solved ->
        val w = 3040
        val h = 2520
        val rgba = ByteArray(w * h * 4)
        for (i in 0 until w * h) {
            val cloth = visible && i % w in 320 until 2720 && i / w in 150 until 2350
            rgba[4 * i] = (if (cloth) 180 else 40).toByte()
            rgba[4 * i + 1] = (if (cloth) 90 else 110).toByte()
            rgba[4 * i + 2] = (if (cloth) 120 else 70).toByte()
        }
        val hull = listOf(60.0 to 60.0, 1540.0 to 60.0, 1540.0 to 1530.0, 60.0 to 1530.0)
        val facts = MeasurementAudit(0.3, 6, emptyList(), 20.0)
        val toTable = Homography(listOf(1.0, 0.0, 0.0, 0.0, -1.0, 1600.0, 0.0, 0.0, 1.0))
        AuditedPhoto.Yes(
            RectifiedPlan(
                FileRef(rasterName(photo)), 0.5, toTable, solved.id,
                Polygon(hull.map { PointMm(Mm(it.first), Mm(it.second)) }), facts, Mm(10.0), false, false,
            ),
            TableRaster(w, h, PointMm(Mm(40.0), Mm(1425.0)), 0.5, rgba),
            ScanAudit(facts, Mm(10.0), accuracyMeasured = false, lensChecked = false, rotationsFromStill = true),
        )
    }

    private fun call() = MobileSamCall(
        InferenceStage.ENCODE, ModelId.MOBILESAM_ENC, 1.0, 1.0, 0,
        InferenceFacts(
            sha, "stand-in", null, listOf(Backend.CPU), Backend.CPU, "ok", null, 0, 1, false, 1.0, 2.0,
            DeviceFacts(null, null, null, null, "soc", "phone", 4096),
        ),
        null,
    )

    /** The drawn cloth with the wider doubt a model's outline carries. */
    private val reader = ModelReading { view, record ->
        record(call())
        val cloth = IntArray(view.rgb.size) {
            val (x, y) = it % view.width to it / view.width
            val inside = x in 300 until view.width - 300 && y in 300 until view.height - 300
            if (inside) 0xb45a78 else 0x286e46
        }
        val shape = ClassicMatSegmenter.segment(view.width, view.height, cloth, matPresent = true)
        view.scan(assertIs<ClassicMatResult.Outline>(shape), Um(6_500))
            .copy(reading = ReadingFacts(ReadBy.AI, 900, Backend.CPU, sha))
    }

    private fun jpeg(): CameraJpeg {
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(1600, 1600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            .compress(Bitmap.CompressFormat.JPEG, 95, out)
        return CameraJpeg::class.java.constructors.single()
            .newInstance(out.toByteArray(), 1600, 1600, 0, 0L) as CameraJpeg
    }

    private fun LiveOrders.settle() {
        val deadline = System.nanoTime() + 60_000_000_000
        shadowOf(Looper.getMainLooper()).idle()
        while (busy) {
            check(System.nanoTime() < deadline) { "The order never settled" }
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun LiveOrders.run(act: LiveOrders.() -> Unit): LiveOrders {
        act()
        settle()
        assertNull(error)
        return this
    }

    private fun studio(model: ModelReading, audit: PhotoAudit = audit()): LiveOrders {
        store = StudioStore.open(app, scope)
        return LiveOrders(app, store, audit, model).also { it.settle() }
    }

    private fun photographed(model: ModelReading, audit: PhotoAudit = audit()) = studio(model, audit)
        .run { configure(survey) {} }.run { create("Blue silk", false) }.run { capture(jpeg(), shot) }

    private fun LiveOrders.scan() = assertNotNull(active?.scan)

    private fun LiveOrders.log(count: Int) = runBlocking {
        val order = OrderId(assertNotNull(active).id)
        withTimeout(60_000) { store.runLog.forOrder(order).first { it.size >= count } }
    }

    @Test
    fun `without a model the classic reading is used as before and the log says why`() {
        for ((message, model) in listOf(
            AI_NOT_IN_BUILD to NoModelReading,
            AI_MISSING to ModelReading { _, _ -> ClothScan(AI_MISSING, reading = ReadingFacts(ReadBy.AI, 0)) },
        )) {
            val order = photographed(model)
            assertEquals(ReadBy.CLASSIC, order.scan().reading?.by)
            assertNotNull(order.scan().grain)
            assertEquals(message, order.scan().others.single().message)
            val cause = assertIs<LogEntry.ClothSize>(order.log(1).single()).cause.orEmpty()
            assertTrue("Outline by CLASSIC on CPU" in cause && "AI not used: ${message.trimEnd('.')}" in cause, cause)
            order.run { pick(ReadBy.AI) }
            assertEquals(ReadBy.CLASSIC, order.scan().reading?.by, "There is nothing to pick")
            order.run { home() }
        }
    }

    @Test
    fun `the AI outline is used only once picked, and every later step and record says so`() {
        val order = photographed(reader)
        val classic = order.scan()
        assertEquals(ReadBy.CLASSIC, classic.reading?.by)
        assertEquals(classic.grain.toString(), order.active?.input?.length)
        val inference = order.log(2).filterIsInstance<LogEntry.Inference>().single()
        assertEquals(CaptureMode.AI, inference.mode)

        order.run { pick(ReadBy.AI) }
        val ai = order.scan()
        assertEquals(ReadBy.AI, ai.reading?.by)
        assertEquals(ReadBy.CLASSIC, ai.others.single().reading?.by)
        assertTrue(ai.trace.size >= 4 && ai.grain != classic.grain)
        assertEquals(ai.grain.toString(), order.active?.input?.length)
        assertTrue(assertNotNull(ai.outline).uncertainty.value >= 6_500)

        order.run { cloth(assertNotNull(active).input) }
            .run { plan(assertNotNull(active).input.copy(values = sampleSizeM, alternate = "6")) }
        assertEquals(LiveStep.LAYOUT, order.active?.step)
        assertEquals(ReadBy.AI, order.active?.readBy)
        val causes = order.log(4).filterIsInstance<LogEntry.ClothSize>().map { it.cause.orEmpty() }
        assertTrue(causes.last().endsWith("Outline by AI"), "$causes")
        assertTrue(causes.any { "Outline by AI on CPU, 900 ms. CLASSIC not used: " in it }, "$causes")

        val cards = CustomerBoard.cards(assertNotNull(order.active), order.layouts)
        assertTrue(cards.isNotEmpty() && cards.all { it.readBy == ReadBy.AI }, "$cards")

        order.run { choose(layouts.keys.first()) }.run { respond(true) }
        val ticket = assertNotNull(order.active)
        val receipt = assertNotNull(studioReceipt(ticket, order.layouts.getValue(assertNotNull(ticket.selection))))
        assertTrue(receipt.lines(app).any { "AI outline, test model not approved" in it.text })

        val again = studio(reader).run { open(orders.single()) }
        assertEquals(ai, again.scan())
        assertEquals(ReadBy.AI, again.active?.readBy)
    }

    @Test
    fun `the classic reading can be taken back`() {
        val order = photographed(reader)
        val before = order.scan()
        order.run { pick(ReadBy.AI) }.run { pick(ReadBy.CLASSIC) }
        assertEquals(before, order.scan())
    }

    @Test
    fun `an AI size is still offered when the colours gave none, but nothing uses it unasked`() {
        val order = photographed(reader, audit(visible = false))
        assertEquals(SCAN_UNCLEAR, order.scan().message)
        assertEquals("", order.active?.input?.length)
        assertNull(order.active?.readBy)
        order.run { pick(ReadBy.AI) }
        assertEquals(ReadBy.AI, order.active?.readBy)
    }

    @Test
    fun `a refused audit is not read by the model either`() {
        val refusal = Refused(SpokenText("rectify.detector_unavailable"), SpokenText("rectify.retake"))
        val order = photographed({ _, _ -> fail("Read after a refusal") }) { _, _, _, _ -> AuditedPhoto.No(refusal) }
        assertEquals(SCAN_REFUSED, order.scan().message)
        assertEquals(emptyList(), order.scan().others)
    }

    @Test
    fun `a model that runs out of memory leaves the classic reading standing`() {
        val order = photographed({ _, _ -> throw OutOfMemoryError("test") })
        assertNotNull(order.scan().grain)
        assertEquals(SCAN_LOW_MEMORY, order.scan().others.single().message)
    }

    @Test
    fun `the AI stays named until nothing of its outline is used`() {
        val order = photographed(reader).run { pick(ReadBy.AI) }
        val ticket = assertNotNull(order.active)
        val confirmed = ticket.input.copy(photo = ticket.scan?.photoCloth(ticket.input))
        assertEquals(ReadBy.AI, ticket.copy(input = confirmed).readBy)
        val length = ticket.input.copy(length = "900")
        assertEquals(ReadBy.AI, ticket.copy(input = length).readBy)
        assertEquals(ReadBy.AI, ticket.copy(input = ticket.input.copy(width = "700")).readBy)
        assertNull(ticket.copy(input = length.copy(width = "700")).readBy)
    }

    @Test
    fun `a plan with one corrected size still says the AI gave the other`() {
        // Only an estimate can be corrected; an audited outline keeps its own sizes.
        val estimate =
            ModelReading { view, record -> reader.read(view, record).copy(outline = null, basis = ScanBasis.ESTIMATE) }
        val order = photographed(estimate).run { pick(ReadBy.AI) }
        order.run { cloth(assertNotNull(active).input.copy(width = "1000")) }
            .run { plan(assertNotNull(active).input.copy(values = sampleSizeM, alternate = "6")) }
        val causes = order.log(4).filterIsInstance<LogEntry.ClothSize>().map { it.cause.orEmpty() }
        assertTrue(causes.last().endsWith("Outline by AI"), "$causes")
        order.run { choose(layouts.keys.first()) }.run { respond(true) }
        val ticket = assertNotNull(order.active)
        assertEquals(SizeBasis.CORRECTED, ticket.basis)
        val layout = order.layouts.getValue(assertNotNull(ticket.selection))
        val receipt = assertNotNull(studioReceipt(ticket, layout))
        assertTrue(receipt.lines(app).any { "AI outline, test model not approved" in it.text })
        val classic = ticket.scan?.copy(reading = ReadingFacts(ReadBy.CLASSIC, 0))
        assertNotEquals(receipt.code, studioReceipt(ticket.copy(scan = classic), layout)?.code)
    }

    @Test
    fun `the plan keeps off the edge as far as the reading takes it to`() {
        assertEquals(ESTIMATE_KEEP_OFF_MM, LivePlanning.guard.value / 1e3)
    }

    @Test
    fun `the memory check counts the weights twice, as the app holds them`() {
        val folder = File(app.cacheDir, "weights").apply { mkdirs() }
        for (name in listOf("a.tflite", "b.tflite", "ref.bin")) File(folder, name).writeBytes(ByteArray(1_000))
        assertEquals(2_000, weightBytes(folder))
        assertEquals(0, weightBytes(File(folder, "missing")))
        assertEquals(98_000_000, heapNeeded(2_000_000, 49_000_000) - heapNeeded(2_000_000, 0))
    }

    @Test
    fun `an estimate is drawn in by what its edge is worse, and its damage reaches further`() {
        val ring = listOf(100.0 to 100.0, 500.0 to 100.0, 500.0 to 400.0, 100.0 to 400.0)
        val shape = ClassicMatResult.Outline(
            ring.map { com.onelastcut.vision.reading.ClassicMatPoint(Mm(it.first), Mm(it.second)) }, emptyList(),
        )
        val box = assertNotNull(rectangularBounds(shape, Um(6_500).beyondClassic() / 1e3))
        assertEquals(ScanPoint(104.0, 104.0), box[0])
        assertEquals(ScanPoint(496.0, 396.0), box[2])
        val gap = ScanGap(emptyList(), PhotoArea(Um(200_000), Um(200_000), Um(210_000), Um(210_000)), true)
        fun avoided(edge: Long?, from: ScanPoint) = ClothScan(
            "Camera estimate", grain = 392, width = 292, origin = from.um(), skipped = listOf(gap),
            edge = edge?.let(::Um),
        ).let { assertNotNull(it.photoCloth(it.applyTo(TapeInput()))).avoid.single() }
        assertEquals(avoided(null, box[0]), avoided(2_500, box[0]))
        // Table x of the real edge is 93.5 to 106.5, so the damage starts 93.5 to 116.5 from it, with its own doubt.
        val area = avoided(6_500, box[0])
        assertTrue(area.left.value <= 200_000 - 106_500 && area.right.value >= 210_000 - 93_500, "$area")
    }

    @Test
    fun `an ordinary build looks for no model and says so`() = runBlocking {
        val folder = File(app.noBackupFilesDir, "models/mobilesam")
        val model = InstalledModel(folder, "soc", "build", scope) { fail("Asked") }
        val view = TopView(200, 200, IntArray(40_000)) { _, _ -> fail("Sized") }
        val scan = model.read(view) { fail("Ran") }
        assertTrue(scan.message in setOf(AI_NOT_IN_BUILD, AI_MISSING), scan.message)
    }
}
