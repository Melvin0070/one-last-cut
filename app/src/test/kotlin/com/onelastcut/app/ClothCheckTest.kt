package com.onelastcut.app

import android.app.Application
import android.content.ComponentCallbacks2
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
import com.onelastcut.core.model.HeatStep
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
import com.onelastcut.vision.reading.CrossCheckFault
import com.onelastcut.vision.reading.CrossCheckResult
import com.onelastcut.vision.reading.DifferenceKind
import com.onelastcut.vision.reading.MobileSamCall
import com.onelastcut.vision.reading.OutlineDifference
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
        beyond = Um(0), short = Um(3_000),
    )

    private fun place(kind: DifferenceKind = DifferenceKind.MODEL_SHORT) =
        CheckedPlace(kind, Um(1_150_000), Um(0), Um(50_000), Um(1_100_000), Um(50_000))

    private fun disagrees(vararg places: CheckedPlace = arrayOf(place())) =
        agrees.copy(outcome = CheckOutcome.DISAGREES, places = places.toList())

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

    private fun studio(model: ClothModel, audit: PhotoAudit = audit()) = studio(ClothChecker(model), audit)

    private fun studio(checker: ClothChecker, audit: PhotoAudit = audit()): LiveOrders {
        store = StudioStore.open(app, scope)
        return unhurriedOrders(app, store, audit, checker).also { it.settle() }
    }

    private fun photographed(model: ClothModel, audit: PhotoAudit = audit()) =
        photographed(ClothChecker(model), audit)

    private fun photographed(checker: ClothChecker, audit: PhotoAudit = audit()) = studio(checker, audit)
        .run { configure(survey) {} }.run { create("Blue silk", false) }.run { capture(jpeg(), shot) }

    /** The same sizes as an estimate, which the tailor may correct. */
    private fun ClothScan.asEstimate() = copy(outline = null, basis = ScanBasis.ESTIMATE)

    private fun LiveOrders.scan() = assertNotNull(active?.scan)
    private fun LiveOrders.input() = assertNotNull(active).input
    private fun LiveOrders.useCloth() = run { cloth(input()) }
    private fun LiveOrders.planned() = run { plan(input().copy(values = sampleSizeM, alternate = "6")) }

    private fun LiveOrders.log(count: Int) = runBlocking {
        val order = OrderId(assertNotNull(active).id)
        withTimeout(60_000) {
            store.runLog.forOrder(order).map { all -> all.filterNot { it is LogEntry.StageTimes } }
                .first { it.size >= count }
        }
    }

    private fun LiveOrders.causes(count: Int) =
        log(count).filterIsInstance<LogEntry.ClothSize>().map { it.outcome to it.cause.orEmpty() }

    @Test
    fun `an unanswered disagreement holds the cloth until every place is answered`() {
        val order = photographed(says(disagrees(place(), place(DifferenceKind.MODEL_OPENING))))
        assertEquals(ClothBlock.MODEL_DISAGREES, order.scan().hold(order.input()))
        order.useCloth()
        assertEquals(LiveStep.CLOTH, order.active?.step)

        order.run { answerCheck(0, right = true) }
        assertEquals(ClothBlock.MODEL_DISAGREES, order.scan().hold(order.input()), "One place is still open")
        order.useCloth()
        assertEquals(LiveStep.CLOTH, order.active?.step)
        order.run { answerCheck(1, right = true) }.run { answerCheck(0, right = false) }
        assertEquals(ClothBlock.MODEL_DISAGREES, order.scan().hold(order.input()), "An answer can be taken back")
        order.run { answerCheck(0, right = true) }.useCloth()
        assertEquals(LiveStep.SIZE, order.active?.step)

        val causes = order.causes(4)
        assertEquals("Model check started", causes[0].second)
        assertEquals(ClothSizeOutcome.ESTIMATED, causes[1].first)
        val where = "1 MODEL_SHORT 50.0 x 1100.0 mm, 50.0 mm deep, at 1150.0, 0.0 mm: not answered"
        assertTrue("DISAGREES past 9.0 mm on CPU, 900 ms" in causes[1].second && where in causes[1].second, "$causes")
        assertEquals(ClothSizeOutcome.CONFIRMED, causes[2].first)
        val word = "looked, outline right for ${order.input().length} x ${order.input().width} mm"
        assertEquals(2, causes[2].second.split(word).size - 1, "$causes")
        assertEquals(CaptureMode.AI, order.log(4).filterIsInstance<LogEntry.Inference>().single().mode)

        val saved = studio(NoClothModel).run { open(orders.single()) }
        assertTrue(assertNotNull(saved.scan().check).places.all { it.answeredFor(saved.input()) })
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
    fun `changing or blanking a size never answers a disagreement`() {
        val order = photographed(says(disagrees()))
        val input = order.input()
        val typed = listOf("", "0", "abc", "99999999999", "1100", "50")
        for (size in typed) {
            for (changed in listOf(input.copy(length = size), input.copy(width = size), TapeInput(size, size))) {
                order.run { update(changed) }
                assertNotNull(order.scan().hold(changed), "$changed")
                order.useCloth()
                assertEquals(LiveStep.CLOTH, order.active?.step)
                // The same on an estimate, whose sizes the tailor may correct.
                val estimate = order.scan().asEstimate()
                assertEquals(ClothBlock.MODEL_DISAGREES, estimate.hold(changed), "$changed")
                if (!changed.measured) assertNull(estimate.answered(0, right = true, changed))
            }
        }
        order.run { update(input) }.run { answerCheck(5, right = true) }
        assertEquals(ClothBlock.MODEL_DISAGREES, order.scan().hold(input))
    }

    @Test
    fun `an answer holds only for the size it was given for`() {
        val order = photographed(says(disagrees()))
        val input = order.input()
        val answered = assertNotNull(order.scan().asEstimate().answered(0, right = true, input))
        assertNull(answered.hold(input))
        assertEquals(ClothBlock.MODEL_DISAGREES, answered.hold(input.copy(length = "900")))
        assertEquals(ClothBlock.MODEL_DISAGREES, answered.hold(input.copy(width = "900")))
        assertEquals(ClothBlock.MODEL_DISAGREES, answered.hold(input.copy(width = "")))
    }

    @Test
    fun `using the tape only takes the photo and its disagreement away`() {
        val order = photographed(says(disagrees())).run { dropPhoto() }
        val item = assertNotNull(order.active)
        assertTrue(item.tapeOnly && item.photo == null && item.scan == null)
        assertEquals("" to "", item.input.length to item.input.width)
        val last = order.causes(4).last()
        assertEquals(ClothSizeOutcome.SWITCHED_TO_TAPE, last.first)
        assertTrue("DISAGREES" in last.second, "$last")
    }

    @Test
    fun `a new photo asks again, and leaving the old one is logged`() {
        val order = photographed(says(disagrees())).run { back() }
        assertEquals(LiveStep.PHOTO, order.active?.step)
        val refused = order.causes(4).last()
        assertEquals(ClothSizeOutcome.REFUSED, refused.first)
        assertTrue("Left for another photo" in refused.second && "DISAGREES" in refused.second, "$refused")
        order.run { capture(jpeg(), shot) }
        assertEquals(ClothBlock.MODEL_DISAGREES, order.scan().hold(order.input()))
    }

    @Test
    fun `a second look at the same photo that gives nothing leaves the disagreement and its answers`() {
        var looks = 0
        val order = photographed(
            ClothModel { _, _ ->
                looks++
                if (looks == 2) throw OutOfMemoryError("test")
                if (looks == 4) agrees else disagrees(place(), place())
            },
        ).run { answerCheck(0, right = true) }
        val before = assertNotNull(order.scan().check)
        order.run { scanAgain() }
        assertEquals(before.copy(later = CheckFault.LOW_MEMORY), order.scan().check)
        assertEquals(ClothBlock.MODEL_DISAGREES, order.scan().hold(order.input()))
        assertTrue("LOW_MEMORY" in order.causes(4).last().second)
        order.run { answerCheck(1, right = true) }
        assertNull(order.scan().hold(order.input()))

        order.run { scanAgain() }
        assertEquals(ClothBlock.MODEL_DISAGREES, order.scan().hold(order.input()), "A new disagreement asks again")
        order.run { scanAgain() }
        assertEquals(CheckOutcome.AGREES, order.scan().check?.outcome)
        assertNull(order.scan().hold(order.input()))
    }

    @Test
    fun `a rescan that colour cannot read leaves the disagreement too`() {
        var visible = true
        val order = photographed(says(disagrees()), { a, b, c, d -> audit(visible).audit(a, b, c, d) })
        visible = false
        order.run { scanAgain() }
        assertNull(order.scan().grain)
        assertEquals(ClothBlock.MODEL_DISAGREES, order.scan().hold(TapeInput("1200", "1100")))
    }

    @Test
    fun `photo and colour reading are saved before the model runs`() {
        val inside = CountDownLatch(1)
        val go = CountDownLatch(1)
        val model = ClothModel { _, _ ->
            inside.countDown()
            go.await()
            disagrees()
        }
        val order = studio(model).run { configure(survey) {} }.run { create("Blue silk", false) }
        order.capture(jpeg(), shot)
        while (inside.count > 0) {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
        // What an app that was killed here would find.
        val found = unhurriedOrders(app, StudioStore.open(app, scope)).also {
            it.settle()
        }.run { open(orders.single()) }
        assertEquals(LiveStep.CLOTH, found.active?.step)
        assertNotNull(found.scan().grain)
        assertNotNull(found.active?.photo)
        assertEquals(CheckFault.INTERRUPTED, found.scan().check?.fault)
        assertNull(found.scan().hold(found.input()))
        go.countDown()
        order.settle()
        assertEquals(CheckOutcome.DISAGREES, order.scan().check?.outcome)
    }

    @Test
    fun `a model that stopped the app is not run again until the tailor asks`() {
        val running = File(app.noBackupFilesDir, "running").apply { createNewFile() }
        var looks = 0
        val checker = ClothChecker(
            { _, _ ->
                looks++
                assertTrue(running.exists())
                agrees
            },
            running,
        )
        val order = photographed(checker)
        assertEquals(CheckFault.INTERRUPTED, order.scan().check?.fault)
        assertEquals(0, looks)
        order.run { scanAgain() }
        assertEquals(CheckOutcome.AGREES, order.scan().check?.outcome)
        assertEquals(1, looks)
        assertTrue(!running.exists())
    }

    @Test
    fun `a model that hangs is given up, and no second run starts beside it`() {
        val go = CountDownLatch(1)
        var looks = 0
        val model = ClothModel { _, _ ->
            looks++
            go.await()
            disagrees()
        }
        val order = photographed(ClothChecker(model, limit = 200.milliseconds))
        assertEquals(CheckFault.TIMED_OUT, order.scan().check?.fault)
        assertNull(order.scan().hold(order.input()))
        order.run { scanAgain() }
        assertEquals(CheckFault.TIMED_OUT, order.scan().check?.fault)
        assertEquals(1, looks)
        go.countDown()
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
            val causes = order.causes(if (fault == CheckFault.NOT_IN_BUILD) 2 else 3).takeLast(2)
            assertTrue(causes.all { "COULD_NOT_CHECK" in it.second && fault.name in it.second }, "$fault $causes")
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

    /** The order from photo to layouts on a phone that reports [status], with what its run log says. */
    private fun plannedAt(status: Int): Pair<LiveOrders, List<LogEntry>> {
        store = StudioStore.open(app, scope)
        val source = FakeHeat()
        val guard = HeatGuard(source, scope, changed = store::logHeat)
        val checker = ClothChecker(says(agrees), tooHot = { guard.hot })
        val order = unhurriedOrders(app, store, audit(), checker, guard).also { it.settle() }
        guard.start()
        order.run { configure(survey) {} }.run { create("Blue silk", false) }
        source.report(status)
        order.run { capture(jpeg(), shot) }.useCloth().planned()
        val id = OrderId(assertNotNull(order.active).id)
        val log = runBlocking {
            withTimeout(60_000) {
                store.runLog.forOrder(id).first { log -> log.count { it is LogEntry.StageTimes } == 2 }
            }
        }
        guard.stop()
        return order to log
    }

    @Test
    fun `heat changes what is judged and checked, says so, and never the size, layouts or answers`() {
        val (cool, coolLog) = plannedAt(0)
        val expected = assertNotNull(cool.active)
        val layouts = cool.layouts
        assertEquals(emptyList(), coolLog.filterIsInstance<LogEntry.Heat>())
        assertEquals(CheckOutcome.AGREES, expected.scan?.check?.outcome)
        cool.run { home() }
        for ((status, step) in listOf(2 to HeatStep.WARM, 3 to HeatStep.HOT)) {
            val (order, log) = plannedAt(status)
            val ticket = assertNotNull(order.active)
            assertEquals(step, order.heatState.value.step)
            assertTrue(order.frameIntervalNanos() > cool.frameIntervalNanos())
            val heat = log.filterIsInstance<LogEntry.Heat>().single()
            assertEquals(listOf(HeatStep.NORMAL, step), listOf(heat.from, heat.to))
            assertEquals(status, heat.thermalStatus)
            val fault = CheckFault.TOO_HOT.takeIf { step == HeatStep.HOT }
            assertEquals(fault, ticket.scan?.check?.fault)
            assertEquals(
                fault != null,
                log.filterIsInstance<LogEntry.ClothSize>().any {
                    "TOO_HOT" in it.cause.orEmpty()
                },
            )

            assertEquals(expected.scan?.copy(check = null), ticket.scan?.copy(check = null))
            assertEquals(expected.input, ticket.input)
            assertEquals(layouts, order.layouts)
            // Only how long the search took may differ.
            fun LiveTicket.answers() = options.map {
                it.copy(fit = it.fit?.run { copy(basis = basis.copy(millis = 0)) })
            }
            assertEquals(expected.answers(), ticket.answers())
            order.run { home() }
        }
    }

    @Test
    fun `the run log times the photo and the search under their trace names`() {
        val (_, log) = plannedAt(0)
        val (photo, search) = log.filterIsInstance<LogEntry.StageTimes>().map { entry -> entry.stages.map { it.stage } }
        assertTrue(photo.containsAll(listOf("OLC/preview", "OLC/rectify", "OLC/colour")), "$photo")
        assertEquals(listOf("OLC/solve"), search)
    }

    @Test
    fun `a hidden app drops the photo on screen and reads it back`() {
        val order = photographed(says(agrees))
        assertNotNull(order.preview)
        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertNotNull(order.preview, "It is still on screen")
        order.pause(true)
        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertNull(order.preview)
        order.pause(false)
        val deadline = System.nanoTime() + 30_000_000_000
        while (order.preview == null && System.nanoTime() < deadline) {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertNotNull(order.preview)
        assertEquals(LiveStep.CLOTH, order.active?.step)
    }

    @Test
    fun `the model is not asked about a photo colour could not read`() {
        val never = ClothModel { _, _ -> fail("Asked") }
        assertNull(photographed(never, audit(visible = false)).scan().check)
        val refusal = Refused(SpokenText("rectify.detector_unavailable"), SpokenText("rectify.retake"))
        val refused = unhurriedOrders(app, store, { _, _, _, _ ->
            AuditedPhoto.No(refusal)
        }, ClothChecker(never)).also { it.settle() }
            .run { create("Red", false) }.run { capture(jpeg(), shot) }
        assertEquals(SCAN_REFUSED, refused.scan().message)
        assertNull(refused.scan().check)
    }

    @Test
    fun `a comparison keeps its figures and is placed on the photo`() {
        val compared = CrossCheckResult.Compared(
            Mm(9.0), Mm(12.0), Mm(0.5),
            listOf(
                OutlineDifference(
                    DifferenceKind.MODEL_BEYOND, Mm(-5.0), Mm(3.0), Mm(12.0),
                    ClassicMatPoint(Mm(10.0), Mm(20.0)), ClassicMatPoint(Mm(30.0), Mm(45.0)),
                ),
            ),
        )
        val check = compared.asCheck { points -> points.map { ImageFraction(it.x / 100, it.y / 100) } }
        assertEquals(CheckOutcome.DISAGREES, check.outcome)
        assertEquals(listOf(Um(9_000), Um(12_000), Um(500)), listOf(check.tolerance, check.beyond, check.short))
        val place = check.places.single()
        assertEquals(
            listOf(-5_000L, 3_000, 20_000, 25_000, 12_000),
            listOf(place.left, place.top, place.length, place.width, place.depth).map { it.value },
        )
        assertEquals(
            listOf(0.1 to 0.2, 0.3 to 0.2, 0.3 to 0.45, 0.1 to 0.45),
            place.corners.map { it.x to it.y },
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
