package com.onelastcut.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.os.Looper
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.ClothSizeOutcome
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.MeasurementAudit
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.orders.openOrderStore
import com.onelastcut.vision.capture.CameraJpeg
import com.onelastcut.vision.capture.TagPair
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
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

/** Drawn cloths behind a stand-in for the marker audit, so nothing here says how well a phone measures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PhotoClothOrderTest {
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
    private lateinit var store: StudioStore

    /** Table points in mm, y up, in the order they are drawn. */
    private class Scene(val cloth: List<ScanPoint>, val cuts: List<List<ScanPoint>> = emptyList())

    private fun turned(points: List<Pair<Double, Double>>, degrees: Double = 0.6) = points.map { (x, y) ->
        val a = degrees * PI / 180
        ScanPoint(800 + (x - 800) * cos(a) - (y - 795) * sin(a), 795 + (x - 800) * sin(a) + (y - 795) * cos(a))
    }

    private fun box(x0: Double, y0: Double, x1: Double, y1: Double) =
        turned(listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1))

    /** Nearly rectangular, turned a little on the table, with a bowed long side. */
    private val ragged = turned(
        listOf(
            120.0 to 246.0, 500.0 to 241.0, 1000.0 to 243.0, 1480.0 to 240.0, 1477.0 to 800.0, 1481.0 to 1350.0,
            900.0 to 1346.0, 400.0 to 1351.0, 119.0 to 1348.0, 123.0 to 700.0,
        ),
    )
    private val slit = box(700.0, 780.0, 703.0, 860.0)

    private fun audit(scene: Scene) = PhotoAudit { _, photo, _, solved ->
        val w = 3040
        val h = 2520
        val view = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.eraseColor(MAT)
        val canvas = Canvas(view)
        canvas.concat(Matrix().apply { setValues(floatArrayOf(2f, 0f, -80f, 0f, -2f, 2850f, 0f, 0f, 1f)) })
        fun fill(ring: List<ScanPoint>, shade: Int) {
            val path = Path()
            for ((i, p) in ring.withIndex()) {
                if (i == 0) path.moveTo(p.x.toFloat(), p.y.toFloat()) else path.lineTo(p.x.toFloat(), p.y.toFloat())
            }
            path.close()
            canvas.drawPath(path, Paint().apply { color = shade })
        }
        fill(scene.cloth, Color.rgb(180, 90, 120))
        for (cut in scene.cuts) fill(cut, MAT)
        val rgba = ByteArray(w * h * 4)
        val row = IntArray(w)
        for (y in 0 until h) {
            view.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val i = 4 * (y * w + x)
                rgba[i] = Color.red(row[x]).toByte()
                rgba[i + 1] = Color.green(row[x]).toByte()
                rgba[i + 2] = Color.blue(row[x]).toByte()
            }
        }
        view.recycle()
        val hull = Polygon(
            listOf(60.0 to 60.0, 1540.0 to 60.0, 1540.0 to 1530.0, 60.0 to 1530.0).map {
                PointMm(Mm(it.first), Mm(it.second))
            },
        )
        val facts = MeasurementAudit(0.3, 6, emptyList(), 20.0)
        // 1 px per mm, y up.
        val toTable = Homography(listOf(1.0, 0.0, 0.0, 0.0, -1.0, 1600.0, 0.0, 0.0, 1.0))
        AuditedPhoto.Yes(
            RectifiedPlan(FileRef(rasterName(photo)), 0.5, toTable, solved.id, hull, facts, Mm(10.0), false, false),
            TableRaster(w, h, PointMm(Mm(40.0), Mm(1425.0)), 0.5, rgba),
            ScanAudit(facts, Mm(10.0), accuracyMeasured = false, lensChecked = false, rotationsFromStill = true),
        )
    }

    private fun jpeg(): CameraJpeg {
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(1600, 1600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            .compress(Bitmap.CompressFormat.JPEG, 95, out)
        return CameraJpeg::class.java.constructors.single()
            .newInstance(out.toByteArray(), 1600, 1600, 0, 0L) as CameraJpeg
    }

    @After
    fun close() = scope.cancel()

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

    private fun studio(scene: Scene): LiveOrders {
        store = StudioStore.open(app, scope)
        return unhurriedOrders(app, store, audit(scene)).also { it.settle() }
    }

    private fun photographed(scene: Scene) = studio(scene).run { configure(survey) {} }
        .run { create("Blue silk", false) }.run { capture(jpeg(), shot) }

    private fun LiveOrders.scan() = assertNotNull(active?.scan)

    private fun LiveOrders.sized() = run { cloth(assertNotNull(active).input) }

    private fun LiveOrders.planned() =
        run { plan(assertNotNull(active).input.copy(values = sampleSizeM, alternate = "6")) }

    private fun reopened(scene: Scene) = studio(scene).run { open(orders.single()) }

    private fun LiveOrders.log(count: Int) = runBlocking {
        val order = OrderId(assertNotNull(active).id)
        withTimeout(60_000) {
            store.runLog.forOrder(order).map { all -> all.filterNot { it is LogEntry.StageTimes } }
                .first { it.size >= count }
        }.map { it as LogEntry.ClothSize }
    }

    private fun types(id: String) = runBlocking {
        openOrderStore(app, { null }, { "" }).use { assertNotNull(it.history(OrderId(id))) }
    }.map { it.event.type }

    /** Plan points on the drawn table, turned over: x along the marker rows and y down from the far side. */
    private fun onTable(ring: PolygonUm, input: TapeInput): PolygonUm {
        val outline = assertNotNull(assertNotNull(input.photo).outline).outer
        val shown = assertNotNull(assertNotNull(LivePlanning.sheet(input)).cloth).vertices
        val dx = outline[0].x.value - shown[0].x.value + 60_000
        val dy = outline[0].y.value - shown[0].y.value + 185_000
        return PolygonUm(ring.vertices.map { PointUm(Um(it.x.value + dx), Um(it.y.value + dy)) })
    }

    private fun drawn(ring: List<ScanPoint>) = PolygonUm(
        ring.map { PointUm(Um((it.x * 1000).roundToLong()), Um(((1590 - it.y) * 1000).roundToLong())) }.reversed(),
    )

    @Test
    fun `an audited photo is planned on its own outline, approved, marked and reopened`() {
        val scene = Scene(ragged)
        val model = photographed(scene)
        val scan = model.scan()
        assertEquals(ScanBasis.AUDITED, scan.basis)
        assertTrue(scan.skipped.isEmpty())
        model.sized().planned()
        val ticket = assertNotNull(model.active)
        assertEquals(SizeBasis.AUDITED, ticket.basis)
        assertEquals(LiveStep.LAYOUT, ticket.step)
        val real = PolygonRegionUm(drawn(ragged))
        assertTrue(model.layouts.isNotEmpty(), "${ticket.options.map { it.message }}")
        for (piece in model.layouts.values.flatten()) {
            val cut = PolygonRegionUm(onTable(piece.outline, ticket.input))
            assertTrue(real.coversWithClearance(cut, Um(10_000)), piece.id)
        }
        assertTrue(assertNotNull(model.log(2).last().cause).startsWith("Planned on the audited outline, squared to "))

        model.run { choose(model.layouts.keys.first()) }.run { respond(true) }.run { confirm() }
        val marking = assertNotNull(StudioMarker.marking(assertNotNull(model.active)))
        assertTrue(marking.chalked)
        assertTrue(marking.steps.take(6).all { it.chalks } && marking.steps.count { it.chalks } in 6..7)
        val firstMark = marking.steps.first { it.mark != null }
        assertTrue("left chalk line" in firstMark.text.english, firstMark.text.english)
        for ((piece, cut) in marking.cuts) {
            val placed = PolygonRegionUm(onTable(cut, ticket.input))
            assertTrue(real.coversWithClearance(placed, Um(10_000)), piece)
        }
        model.run { advance(1) }

        val again = reopened(scene)
        assertEquals(1, again.active?.point)
        assertEquals(ticket.input.photo, again.active?.input?.photo)
        assertEquals(model.layouts, again.layouts)
    }

    @Test
    fun `a slit blocks the cloth until it is answered, and damage is kept clear and recorded`() {
        val scene = Scene(ragged, listOf(slit))
        val model = photographed(scene)
        val gap = model.scan().skipped.single()
        assertTrue(gap.slit)
        assertEquals(4, gap.corners.size)
        val seen = gap.corners.map { it.x * 1600 to 1600 - it.y * 1600 }
        assertTrue(seen.all { (x, y) -> x in 695.0..710.0 && y in 775.0..865.0 }, "$seen")
        assertEquals(ClothBlock.UNANSWERED, model.scan().block(assertNotNull(model.active).input))
        model.sized()
        assertEquals(LiveStep.CLOTH, model.active?.step, "Nothing goes on before the answer")

        model.run { answer(0, GapAnswer.DAMAGE) }
        val kept = reopened(scene)
        assertEquals(GapAnswer.DAMAGE, kept.scan().skipped.single().answer)
        kept.sized().planned()
        val ticket = assertNotNull(kept.active)
        assertEquals(listOf(EventType.MANUAL_INTAKE, EventType.FLAW_ADDED), types(ticket.id).subList(1, 3))
        val hurt = PolygonRegionUm(drawn(slit))
        for (piece in kept.layouts.values.flatten()) {
            val cut = PolygonRegionUm(onTable(piece.outline, ticket.input))
            assertTrue(cut.isSeparatedFrom(hurt, Um(10_000)), piece.id)
        }
        val causes = kept.log(2).map { it.cause.orEmpty() }
        assertTrue(causes.any { "Openings: 1, not a hole: 0, damage: 0" in it }, "$causes")
        assertTrue(causes.any { "Openings: 1, not a hole: 0, damage: 1" in it }, "$causes")
    }

    @Test
    fun `a slit that is not a hole keeps nothing clear, and rescanning asks again`() {
        val model = photographed(Scene(ragged, listOf(slit)))
        model.run { answer(0, GapAnswer.NOT_A_HOLE) }.sized()
        assertEquals(emptyList(), model.active?.input?.photo?.avoid)
        model.run { back() }.run { scanAgain() }
        assertNull(model.scan().skipped.single().answer)
    }

    /** Every cut on the board, on the drawn cloth and off [hurt], by the 10 mm guard. */
    private fun LiveOrders.assertCutsAreSafe(cloth: List<ScanPoint>, hurt: List<ScanPoint>? = null) {
        val input = assertNotNull(active).input
        assertTrue(layouts.isNotEmpty(), "${active?.options?.map { it.message }}")
        for (piece in layouts.values.flatten()) {
            val cut = PolygonRegionUm(onTable(piece.outline, input))
            assertTrue(PolygonRegionUm(drawn(cloth)).coversWithClearance(cut, Um(10_000)), piece.id)
            if (hurt != null) assertTrue(cut.isSeparatedFrom(PolygonRegionUm(drawn(hurt)), Um(10_000)), piece.id)
        }
    }

    @Test
    fun `a size typed over a photographed outline is refused, so a missing corner is never planned on`() {
        val cut = turned(
            listOf(120.0 to 240.0, 1440.0 to 240.0, 1480.0 to 280.0, 1480.0 to 1350.0, 120.0 to 1350.0),
        )
        val model = photographed(Scene(cut))
        val scan = model.scan()
        val read = assertNotNull(model.active).input
        for (typed in listOf(read.copy(length = "${read.length.toInt() + 1}"), read.copy(width = "1000"))) {
            assertEquals(ClothBlock.SIZE_DIFFERS, scan.hold(typed))
            model.update(typed)
            model.run { cloth(typed) }
            assertEquals(LiveStep.CLOTH, model.active?.step)
        }
        val causes = model.log(2).map { it.cause.orEmpty() }
        assertEquals(1, causes.count { "differs from the photographed outline" in it }, "$causes")
        model.update(read)
        model.sized().planned().assertCutsAreSafe(cut)
        assertEquals(SizeBasis.AUDITED, model.active?.basis)
    }

    @Test
    fun `the tape can replace the photo, which then leaves the order`() {
        val scene = Scene(ragged, listOf(slit))
        val model = photographed(scene).run { dropPhoto() }
        val dropped = assertNotNull(model.active)
        assertTrue(dropped.tapeOnly && dropped.photo == null && dropped.scan == null && dropped.input == TapeInput())
        assertEquals("Tape chosen over the photo", model.log(2).last().cause)
        model.run { cloth(TapeInput("1300", "1050")) }
        assertEquals(SizeBasis.TAPE, reopened(scene).active?.basis)
    }

    @Test
    fun `a stain boxed from the real edges is cleared on a cloth lying one and a half degrees off`() {
        val slant = 1.5
        val cloth = turned(listOf(122.0 to 243.0, 1478.0 to 243.0, 1478.0 to 1347.0, 122.0 to 1347.0), slant)
        val model = photographed(Scene(cloth))
        val read = assertNotNull(model.active).input.copy(values = sampleSizeM)
        val plain = read.copy(photo = model.scan().photoCloth(read))
        val pieces = runBlocking { solveUnhurried(plain) }.single()
        var planned = 0
        for (piece in assertNotNull(LivePlanning.replay(plain, pieces))) {
            // Back to the tailor's own distances, from the cloth's left and top edges.
            val ring = onTable(piece.outline, plain).vertices.map { p ->
                val (x, y) = p.x.value / 1e3 to 1590 - p.y.value / 1e3
                val local = turned(listOf(x to y), -slant).single()
                ScanPoint(local.x - 122, 1347 - local.y)
            }
            val right = ring.maxBy { it.x }
            val low = ring.maxBy { it.y }
            // Closer than the guard, so a plan that puts the box in the wrong place leaves the piece on the stain.
            for (gap in listOf(2, 7)) {
                for ((left, top) in listOf(right.x + gap to right.y - 20, low.x - 20 to low.y + gap)) {
                    if (left + 41 > read.length.toInt() || top + 41 > read.width.toInt()) continue
                    val box =
                        FlawBox("${left.toInt()}", "${left.toInt() + 41}", "${top.toInt()}", "${top.toInt() + 41}")
                    val sized = plain.copy(flaw = box)
                    val option = runBlocking { solveUnhurried(sized) }.single()
                    val cuts = LivePlanning.replay(sized, option) ?: continue
                    planned++
                    val (u, v) = box.left.toInt() + 122.0 to 1347.0 - box.top.toInt()
                    val stain = turned(listOf(u to v - 41, u + 41 to v - 41, u + 41 to v, u to v), slant)
                    for (cut in cuts) {
                        val placed = PolygonRegionUm(onTable(cut.outline, sized))
                        assertTrue(PolygonRegionUm(drawn(cloth)).coversWithClearance(placed, Um(10_000)), cut.id)
                        assertTrue(placed.isSeparatedFrom(PolygonRegionUm(drawn(stain)), Um(10_000)), "${cut.id} $box")
                    }
                }
            }
        }
        assertTrue(planned >= 6, "$planned")
    }

    private val estimate = ClothScan(
        "Camera estimate", grain = 1800, width = 1300, origin = PointUm(Um(50_000), Um(40_000)),
        skipped = listOf(200, 900).map { x ->
            val area = PhotoArea(Um(x * 1000L), Um(300_000), Um(x * 1000L + 4_000), Um(400_000))
            ScanGap(emptyList(), area, slit = true)
        },
    )

    /** An order whose photo was read as [scan], as saved by this or an earlier version, opened in a new process. */
    private fun restored(scan: ClothScan, step: LiveStep = LiveStep.CLOTH): LiveOrders {
        val scene = Scene(ragged)
        val taken = assertNotNull(photographed(scene).active)
        val input = scan.applyTo(TapeInput(values = sampleSizeM, alternate = "6"))
        val ticket = taken.copy(
            scan = scan, input = input,
            options = if (step > LiveStep.SIZE) runBlocking { solveUnhurried(input) } else emptyList(),
        )
        runBlocking {
            for (next in LiveStep.entries.filter { it in LiveStep.CLOTH..step }) {
                val chosen = if (next >= LiveStep.CUSTOMER) 0 else null
                store.save(
                    ticket.copy(
                        step = next, selection = chosen,
                        approved = if (next >=
                            LiveStep.CHECK
                        ) {
                            9
                        } else {
                            null
                        },
                    ),
                )
            }
        }
        val model = studio(scene)
        model.open(model.orders.single())
        model.settle()
        return model
    }

    @Test
    fun `an order saved with an old scan goes back to the cloth, whatever step it had reached`() {
        val old = ClothScan("Camera estimate", grain = 1800, width = 1300)
        for (step in listOf(LiveStep.SIZE, LiveStep.LAYOUT, LiveStep.CUSTOMER, LiveStep.CHECK, LiveStep.MARK)) {
            val model = restored(old, step)
            val ticket = assertNotNull(model.active)
            assertEquals(R.string.opening_sent_back, model.error, "$step")
            assertEquals(LiveStep.CLOTH, ticket.step, "$step")
            assertTrue(ticket.options.isEmpty() && ticket.approved == null && model.layouts.isEmpty(), "$step")
            assertEquals(ClothBlock.SCAN_OUTDATED, ticket.hold())
            assertTrue(model.log(2).any { "earlier version" in it.cause.orEmpty() }, "$step")
            model.cloth(ticket.input)
            model.settle()
            assertEquals(LiveStep.CLOTH, model.active?.step, "$step")
            val again = reopened(Scene(ragged))
            assertEquals(LiveStep.CLOTH, again.active?.step, "$step, opened again")
            // The way on: a new scan, planned on the outline.
            again.run { configure(survey) {} }.run { scanAgain() }.sized().planned().assertCutsAreSafe(ragged)
            again.run { home() }.run { delete(orders.single()) }
        }
    }

    @Test
    fun `a finished order with an old scan still opens`() {
        val model = restored(ClothScan("Camera estimate", grain = 1800, width = 1300), LiveStep.DONE)
        assertNull(model.error)
        assertEquals(LiveStep.DONE, model.active?.step)
    }

    @Test
    fun `two damaged openings need one box that the tailor confirms for both`() {
        val model = restored(estimate)
        model.run { answer(0, GapAnswer.DAMAGE) }.run { answer(1, GapAnswer.DAMAGE) }
        // One box around the first slit only, on a size the photo did not give.
        val first = assertNotNull(model.active).input.copy(length = "1795", flaw = FlawBox("140", "170", "250", "370"))
        model.update(first)
        model.run { cloth(first) }
        assertEquals(LiveStep.CLOTH, model.active?.step)
        val both = first.copy(flaw = FlawBox("140", "870", "250", "370"))
        model.update(both)
        model.run { confirmBox(true) }.run { cloth(both) }
        assertEquals(LiveStep.SIZE, model.active?.step)
        assertEquals(both.flaw, model.active?.input?.flaw)
        model.planned()
        val slits = estimate.skipped.map { gap ->
            val (dx, dy) = 50_000L to 40_000L
            val seen = gap.area
            PhotoArea(
                Um(seen.left.value - dx), Um(seen.top.value - dy),
                Um(seen.right.value - dx), Um(seen.bottom.value - dy),
            )
        }
        assertTrue(model.layouts.isNotEmpty())
        for (piece in model.layouts.values.flatten()) {
            for (slit in slits) {
                val clear = PolygonRegionUm(piece.outline).isSeparatedFrom(PolygonRegionUm(slit.ring()), Um(10_000))
                assertTrue(clear, piece.id)
            }
        }
        // Answering again asks for the box again.
        model.run { back() }.run { back() }.run { answer(0, GapAnswer.DAMAGE) }
        assertEquals(ClothBlock.BOX_NOT_CONFIRMED, model.active?.hold())
    }

    @Test
    fun `damage the photo cannot place is logged when it stops the order`() {
        val model = restored(estimate.copy(grain = null, width = null, origin = null))
        model.run { answer(0, GapAnswer.DAMAGE) }.run { answer(1, GapAnswer.NOT_A_HOLE) }
        assertEquals(ClothBlock.DAMAGE_NOT_PLACED, model.active?.hold())
        assertTrue(model.log(2).any { "box needed" in it.cause.orEmpty() })
    }

    @Test
    fun `a miss by a few millimetres on an estimate is undecided, where a tape proves it`() {
        val wanted = TapeInput("5000", "300", sampleSizeM)
        val least = runBlocking { solveUnhurried(wanted) }.single().minimumMm
        // The estimate may be inset by 5 mm on each side.
        val fits = wanted.copy(width = "${least + 6}")
        assertNotNull(runBlocking { solveUnhurried(fits) }.single().fit, "The real cloth is large enough")
        val narrow = wanted.copy(width = "${least - 4}")
        assertEquals(LiveDecision.NARROW, runBlocking { solveUnhurried(narrow) }.single().decision)

        val model = restored(estimate.copy(grain = 5000, width = (least - 4).toInt(), skipped = emptyList()))
        model.sized().run { plan(assertNotNull(active).input.copy(values = sampleSizeM, alternate = "")) }
        val ticket = assertNotNull(model.active)
        assertEquals(SizeBasis.ESTIMATE, ticket.basis)
        assertEquals(LiveDecision.ESTIMATE, ticket.options.single().decision)
        val board = runBlocking {
            openOrderStore(app, { null }, { "" }).use { assertNotNull(it.history(OrderId(ticket.id))) }
        }.firstNotNullOf { it.payload as? Payload.BoardComputed }
        assertEquals(VerdictKind.UNRESOLVED to Proof.INCOMPLETE, board.asOrdered to board.proof)
    }

    @Test
    fun `cloth far from a rectangle is refused by name and logged with the reason`() {
        val cornerless = turned(
            listOf(
                120.0 to 240.0, 1480.0 to 240.0, 1480.0 to 900.0, 1000.0 to 900.0, 1000.0 to 1350.0,
                120.0 to 1350.0,
            ),
        )
        val model = photographed(Scene(cornerless))
        assertEquals(SCAN_SQUARE, model.scan().message)
        assertNull(model.scan().grain)
        assertEquals("", model.active?.input?.length)
        val entry = model.log(1).single()
        assertEquals(ClothSizeOutcome.REFUSED, entry.outcome)
        assertTrue("too far from a rectangle to square" in entry.cause.orEmpty(), entry.cause)
    }

    private companion object {
        val MAT = Color.rgb(40, 110, 70)
    }
}
