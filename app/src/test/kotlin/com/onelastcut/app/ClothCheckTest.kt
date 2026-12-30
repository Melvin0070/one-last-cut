package com.onelastcut.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothSizeOutcome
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
import com.onelastcut.vision.reading.ClassicMatPoint
import com.onelastcut.vision.reading.ClassicMatResult
import com.onelastcut.vision.reading.ClothSide
import com.onelastcut.vision.reading.CrossCheckFault
import com.onelastcut.vision.reading.CrossCheckResult
import com.onelastcut.vision.reading.DifferenceKind
import com.onelastcut.vision.reading.MobileSamCall
import com.onelastcut.vision.reading.OutlineDifference
import com.onelastcut.vision.reading.SideOffset
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.hypot
import kotlin.test.assertEquals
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
import org.junit.After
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
class ClothCheckTest {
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

    @After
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

    private val agrees = ClothCheck(
        CheckOutcome.AGREES, 900, Backend.CPU, sha, Um(9_000),
        ClothSide.entries.map { CheckedSide(it, Um(0), Um(3_000)) },
    )

    private fun disagrees(side: ClothSide = ClothSide.RIGHT, kind: DifferenceKind = DifferenceKind.MODEL_SHORT) =
        agrees.copy(outcome = CheckOutcome.DISAGREES, places = listOf(CheckedPlace(kind, side, Um(50_000))))

    private fun says(check: ClothCheck) = ClothModel { _, record ->
        record(call())
        check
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

    private fun studio(model: ClothModel, audit: PhotoAudit = audit()): LiveOrders {
        store = StudioStore.open(app, scope)
        return LiveOrders(app, store, audit, model).also { it.settle() }
    }

    private fun photographed(model: ClothModel, audit: PhotoAudit = audit()) = studio(model, audit)
        .run { configure(survey) {} }.run { create("Blue silk", false) }.run { capture(jpeg(), shot) }

    /** The same sizes as an estimate, which the tailor may correct. */
    private fun ClothScan.asEstimate() = copy(outline = null, basis = ScanBasis.ESTIMATE)

    private fun LiveOrders.scan() = assertNotNull(active?.scan)
    private fun LiveOrders.input() = assertNotNull(active).input
    private fun LiveOrders.useCloth() = run { cloth(input()) }
    private fun LiveOrders.planned() = run { plan(input().copy(values = sampleSizeM, alternate = "6")) }

    private fun LiveOrders.log(count: Int) = runBlocking {
        val order = OrderId(assertNotNull(active).id)
        withTimeout(60_000) { store.runLog.forOrder(order).first { it.size >= count } }
    }

    private fun LiveOrders.causes(count: Int) =
        log(count).filterIsInstance<LogEntry.ClothSize>().map { it.outcome to it.cause.orEmpty() }

    @Test
    fun `an unanswered disagreement holds the cloth, and looking at it lets it go on`() {
        val order = photographed(says(disagrees()))
        assertEquals(ClothBlock.MODEL_DISAGREES, order.scan().hold(order.input()))
        order.useCloth()
        assertEquals(LiveStep.CLOTH, order.active?.step)

        order.run { answerCheck(CheckAnswer(looked = true)) }
        assertNull(order.scan().hold(order.input()))
        order.useCloth()
        assertEquals(LiveStep.SIZE, order.active?.step)
        val causes = order.causes(3)
        assertEquals(ClothSizeOutcome.ESTIMATED, causes[0].first)
        assertTrue("DISAGREES past 9.0 mm on CPU, 900 ms: MODEL_SHORT RIGHT 50.0 mm" in causes[0].second, "$causes")
        assertTrue("not answered" in causes[0].second, "$causes")
        assertEquals(ClothSizeOutcome.CONFIRMED, causes[1].first)
        assertTrue("Answer: looked at the cloth" in causes[1].second, "$causes")
        assertEquals(CaptureMode.AI, order.log(3).filterIsInstance<LogEntry.Inference>().single().mode)

        val saved = studio(NoClothModel).run { open(orders.single()) }
        assertEquals(CheckAnswer(looked = true), saved.scan().check?.answer)
    }

    @Test
    fun `an order past the cloth step goes back when its disagreement was never answered`() {
        val order = photographed(says(agrees)).useCloth()
        val ticket = assertNotNull(order.active)
        assertNull(ticket.hold())
        val scan = ticket.scan?.copy(check = disagrees())
        assertEquals(ClothBlock.MODEL_DISAGREES, ticket.copy(scan = scan).hold())
    }

    @Test
    fun `a tape that matches the audited outline answers`() {
        val order = photographed(says(disagrees()))
        val input = order.input()
        val (length, _) = assertNotNull(LivePlanning.tapeSize(input.copy(photo = order.scan().photoCloth(input))))
        val tape = (length.value / 1_000).toInt()
        order.run { answerCheck(CheckAnswer(looked = false, length = tape)) }
        assertNull(order.scan().hold(order.input()))
        order.useCloth()
        assertEquals(LiveStep.SIZE, order.active?.step)
        val causes = order.causes(3)
        assertTrue("Answer: tape length $tape mm" in causes.last().second, "$causes")
    }

    @Test
    fun `a tape that contradicts the photo keeps the cloth held, whatever is said after it`() {
        val order = photographed(says(disagrees()))
        val length = order.input().length.toInt()
        order.run { answerCheck(CheckAnswer(looked = false, length = length - 50)) }
        assertEquals(ClothBlock.TAPE_DIFFERS, order.scan().hold(order.input()))
        order.run { answerCheck(CheckAnswer(looked = true)) }.useCloth()
        assertEquals(LiveStep.CLOTH, order.active?.step)
        // Reading the same photo again does not lose the tape.
        order.run { scanAgain() }
        assertEquals(ClothBlock.TAPE_DIFFERS, order.scan().hold(order.input()))
        val causes = order.causes(3)
        assertTrue(causes.any { it.first == ClothSizeOutcome.REFUSED && "tape length ${length - 50} mm" in it.second })
        order.run { dropPhoto() }
        assertTrue(assertNotNull(order.active).tapeOnly)
    }

    @Test
    fun `the tape has to match closely, and may be longer only by what the edges are read inside`() {
        val order = photographed(says(disagrees()))
        val (scan, input) = order.scan().asEstimate() to order.input()
        val shown = input.length.toInt()
        fun held(tape: Int) = assertNotNull(scan.answered(CheckAnswer(false, length = tape), input)).hold(input)
        assertNull(held(shown - 5))
        assertEquals(ClothBlock.TAPE_DIFFERS, held(shown - 6))
        assertNull(held(shown + 10))
        assertEquals(ClothBlock.TAPE_DIFFERS, held(shown + 11))
    }

    @Test
    fun `an estimate corrected to the tape goes on`() {
        val order = photographed(says(disagrees()))
        val input = order.input()
        val tape = input.length.toInt() - 50
        val scan = assertNotNull(order.scan().asEstimate().answered(CheckAnswer(false, length = tape), input))
        assertEquals(ClothBlock.TAPE_DIFFERS, scan.hold(input))
        assertNull(scan.hold(input.copy(length = "$tape")))
    }

    @Test
    fun `going back for another photo answers it and is logged`() {
        val order = photographed(says(disagrees())).run { back() }
        assertEquals(LiveStep.PHOTO, order.active?.step)
        val refused = order.causes(3).last()
        assertEquals(ClothSizeOutcome.REFUSED, refused.first)
        assertTrue("Left for another photo" in refused.second && "DISAGREES" in refused.second, "$refused")
        order.run { capture(jpeg(), shot) }
        assertEquals(ClothBlock.MODEL_DISAGREES, order.scan().hold(order.input()), "A new photo is checked again")
    }

    @Test
    fun `an answer has to fit the question`() {
        val order = photographed(says(disagrees(ClothSide.TOP)))
        val (scan, input) = order.scan() to order.input()
        assertNull(scan.answered(CheckAnswer(looked = false, length = 1_200), input))
        assertNull(scan.answered(CheckAnswer(looked = false), input))
        assertNotNull(scan.answered(CheckAnswer(looked = false, width = 1_100), input))
        // A tape across the cloth says nothing about a hole in it.
        val hole = scan.copy(check = disagrees(ClothSide.TOP, DifferenceKind.MODEL_OPENING))
        assertNull(hole.answered(CheckAnswer(looked = false, width = 1_100), input))
        assertNotNull(hole.answered(CheckAnswer(looked = true), input))
        assertNull(scan.copy(check = agrees).answered(CheckAnswer(looked = true), input))
    }

    @Test
    fun `no check holds the cloth for none of its causes, and each is logged`() {
        for (fault in CheckFault.entries) {
            val model = when (fault) {
                CheckFault.NOT_IN_BUILD -> NoClothModel
                CheckFault.LOW_MEMORY -> ClothModel { _, _ -> throw OutOfMemoryError("test") }
                CheckFault.RUN_FAILED -> ClothModel { _, _ -> throw IllegalStateException("test") }
                else -> ClothModel { _, _ -> ClothCheck(CheckOutcome.COULD_NOT_CHECK, 5, fault = fault) }
            }
            val order = photographed(model)
            assertEquals(CheckOutcome.COULD_NOT_CHECK, order.scan().check?.outcome)
            assertEquals(fault, order.scan().check?.fault)
            assertNull(order.scan().hold(order.input()))
            order.useCloth()
            assertEquals(LiveStep.SIZE, order.active?.step)
            val causes = order.causes(2)
            assertTrue(causes.size == 2 && causes.all { "COULD_NOT_CHECK" in it.second && fault.name in it.second })
            order.run { home() }
        }
    }

    @Test
    fun `an agreement changes no size, doubt, label or plan`() {
        val alone = photographed(NoClothModel).useCloth().planned().run { choose(layouts.keys.first()) }
        val plain = assertNotNull(alone.active)
        val plainLayout = alone.layouts.getValue(assertNotNull(plain.selection))
        alone.run { home() }
        val checked = photographed(says(agrees)).useCloth().planned().run { choose(layouts.keys.first()) }
        val ticket = assertNotNull(checked.active)

        assertEquals(CheckOutcome.AGREES, ticket.scan?.check?.outcome)
        assertEquals(plain.scan?.copy(check = null), ticket.scan?.copy(check = null))
        assertEquals(plain.input, ticket.input)
        assertNotNull(ticket.input.photo?.outline)
        fun TapeInput.stock() = assertNotNull(LivePlanning.tapeStock(this)).run {
            listOf(cloth.measured, cloth.inner, cloth.outer, guard, chalk?.reserve)
        }
        assertEquals(plain.input.stock(), ticket.input.stock())
        fun TapeInput.sheet() = assertNotNull(LivePlanning.sheet(this)).run {
            listOf(length, width, margin, avoid, cloth)
        }
        assertEquals(plain.input.sheet(), ticket.input.sheet())
        assertEquals(plain.basis, ticket.basis)
        fun LiveTicket.kinds() = options.map {
            it.copy(fit = it.fit?.run { copy(basis = basis.copy(nodes = 0, millis = 0)) })
        }
        assertEquals(plain.kinds(), ticket.kinds())

        // The same order with and without the check gives the same receipt, code included.
        checked.run { respond(true) }
        val approved = assertNotNull(checked.active)
        val layout = checked.layouts.getValue(assertNotNull(approved.selection))
        assertEquals(plainLayout, layout)
        val without = approved.copy(scan = approved.scan?.copy(check = plain.scan?.check))
        val receipt = assertNotNull(studioReceipt(approved, layout))
        val bare = assertNotNull(studioReceipt(without, layout))
        assertEquals(bare.code, receipt.code)
        assertEquals(bare.lines(app), receipt.lines(app))
    }

    @Test
    fun `the model is not asked about a photo colour could not read`() {
        val never = ClothModel { _, _ -> fail("Asked") }
        assertNull(photographed(never, audit(visible = false)).scan().check)
        val refusal = Refused(SpokenText("rectify.detector_unavailable"), SpokenText("rectify.retake"))
        val refused = LiveOrders(app, store, { _, _, _, _ -> AuditedPhoto.No(refusal) }, never).also { it.settle() }
            .run { create("Red", false) }.run { capture(jpeg(), shot) }
        assertEquals(SCAN_REFUSED, refused.scan().message)
        assertNull(refused.scan().check)
    }

    @Test
    fun `a comparison keeps its figures and is placed on the photo`() {
        val compared = CrossCheckResult.Compared(
            Mm(9.0), listOf(SideOffset(ClothSide.TOP, Mm(12.0), Mm(0.5))),
            listOf(
                OutlineDifference(
                    DifferenceKind.MODEL_BEYOND, ClothSide.TOP, Mm(12.0),
                    ClassicMatPoint(Mm(10.0), Mm(20.0)), ClassicMatPoint(Mm(30.0), Mm(40.0)),
                ),
            ),
        )
        val check = compared.asCheck { points -> points.map { ImageFraction(it.x / 100, it.y / 100) } }
        assertEquals(CheckOutcome.DISAGREES, check.outcome)
        assertEquals(Um(9_000), check.tolerance)
        assertEquals(CheckedSide(ClothSide.TOP, Um(12_000), Um(500)), check.sides.single())
        assertEquals(
            listOf(0.1 to 0.2, 0.3 to 0.2, 0.3 to 0.4, 0.1 to 0.4),
            check.places.single().corners.map { it.x to it.y },
        )
        assertEquals(CheckOutcome.AGREES, compared.copy(differences = emptyList()).asCheck { null }.outcome)
        val none = CrossCheckResult.NotChecked(CrossCheckFault.MODEL_UNAVAILABLE, "failed:checksum").asCheck { null }
        assertEquals(CheckFault.SELF_TEST, none.fault)
        assertTrue("failed:checksum" in none.cause.orEmpty())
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
    fun `an ordinary build looks for no model and says so`() = runBlocking {
        val folder = File(app.noBackupFilesDir, "models/mobilesam")
        val model = InstalledClothModel(folder, "soc", "build", scope) { fail("Asked") }
        val shape = ClassicMatResult.Outline(emptyList(), emptyList())
        val check = model.check(CheckedView(200, 200, IntArray(40_000), shape) { fail("Placed") }) { fail("Ran") }
        assertTrue(check.fault in setOf(CheckFault.NOT_IN_BUILD, CheckFault.NOT_INSTALLED), "$check")
    }
}
