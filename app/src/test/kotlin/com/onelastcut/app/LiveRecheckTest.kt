package com.onelastcut.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.os.Looper
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.BlobRole
import com.onelastcut.core.model.BlobSource
import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.ChainStatus
import com.onelastcut.core.model.ClothSizeSource
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.EventDraft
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
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Um
import com.onelastcut.core.planning.CutFinding
import com.onelastcut.orders.ApprovalCheck
import com.onelastcut.orders.ProofCheck
import com.onelastcut.orders.RoomOrderStore
import com.onelastcut.orders.checkProof
import com.onelastcut.orders.openOrderStore
import com.onelastcut.vision.capture.CameraJpeg
import com.onelastcut.vision.capture.TagPair
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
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

/** Drawn cloths with drawn cuts behind a stand-in for the marker audit. Nothing here is evidence about a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LiveRecheckTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val keys = (app as TestApp).keys
    private val scope = CoroutineScope(SupervisorJob())
    private lateinit var store: StudioStore

    /** Table points in mm, y up. */
    private class Scene(val cloth: List<ScanPoint>, val cuts: List<List<ScanPoint>> = emptyList()) {
        /** The same cloth laid down again, turned about its middle and shifted. */
        fun moved(degrees: Double, dx: Double, dy: Double): Scene {
            val a = degrees * PI / 180
            fun ScanPoint.moved() = ScanPoint(
                800 + dx + (x - 800) * cos(a) - (y - 795) * sin(a), 795 + dy + (x - 800) * sin(a) + (y - 795) * cos(a),
            )
            return Scene(cloth.map { it.moved() }, cuts.map { cut -> cut.map { it.moved() } })
        }
    }

    private val cloth = Scene(
        listOf(
            130.0 to 256.0, 500.0 to 251.0, 1000.0 to 253.0, 1470.0 to 250.0, 1467.0 to 800.0, 1471.0 to 1340.0,
            900.0 to 1336.0, 400.0 to 1341.0, 129.0 to 1338.0, 133.0 to 700.0,
        ).map { ScanPoint(it.first, it.second) },
    ).moved(0.6, 0.0, 0.0)
    private var scene = cloth

    private val survey = ScanTable(
        List(6) { Mm(100.0) },
        TagPair.entries.filterNot { it.optional }.associateWith {
            val (a, b) = it.first.value to it.second.value
            Mm(hypot((a % 3 - b % 3) * 800.0, (a / 3 - b / 3) * 1590.0))
        },
    )
    private val meta = CaptureMeta(
        CaptureId("c"), "0", 1600, 1600, DistortionCorrection.HIGH_QUALITY, IntrinsicsSource.FOCAL_LENGTH,
        null, null, null, null, null, GateState(emptyList(), emptySet(), true),
    )
    private val shot = ShotRecord(meta, LensRecord(1500.0, 1500.0, 799.5, 799.5, IntrinsicsSource.FOCAL_LENGTH))

    private val audit = PhotoAudit { _, photo, _, solved ->
        val (w, h) = 3040 to 2520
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
        val pixels = IntArray(w * h).also { view.getPixels(it, 0, w, 0, 0, w, h) }
        view.recycle()
        val rgba = ByteArray(w * h * 4)
        for ((i, pixel) in pixels.withIndex()) {
            rgba[4 * i] = Color.red(pixel).toByte()
            rgba[4 * i + 1] = Color.green(pixel).toByte()
            rgba[4 * i + 2] = Color.blue(pixel).toByte()
        }
        val hull = Polygon(
            listOf(60.0 to 60.0, 1540.0 to 60.0, 1540.0 to 1530.0, 60.0 to 1530.0).map {
                PointMm(Mm(it.first), Mm(it.second))
            },
        )
        val facts = MeasurementAudit(0.3, 6, emptyList(), 20.0)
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
        val deadline = System.nanoTime() + 120_000_000_000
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
        assertNull(error, error?.let(app::getString))
        return this
    }

    private fun studio(): LiveOrders {
        store = StudioStore.open(app, scope)
        return unhurriedOrders(app, store, audit).also { it.settle() }
    }

    private fun reopened() = studio().run { open(orders.single()) }

    private val LiveOrders.ticket get() = assertNotNull(active)

    private fun LiveOrders.approved(sizes: Map<OrderField, String> = sampleSizeM) =
        run { plan(ticket.input.copy(values = sizes, alternate = "6")) }.approve()

    private fun LiveOrders.approve() = run { choose(layouts.keys.first()) }.run { respond(true) }.run { confirm() }

    private fun photographed() = studio().run { configure(survey) {} }
        .run { create("Blue silk", false) }.run { capture(jpeg(), shot) }.run { cloth(ticket.input) }.approved()

    private fun taped() = studio().run { create("Blue silk", true) }
        .run { cloth(TapeInput(LENGTH, WIDTH)) }.approved()

    private fun LiveOrders.marking() = assertNotNull(StudioMarker.marking(ticket))

    /** Marks up to the end of the next piece, and returns it with its marked line. */
    private fun LiveOrders.markNext(): Pair<String, PolygonUm> {
        val marking = marking()
        val open = ticket.uncheckedCuts(marking).size
        while (ticket.uncheckedCuts(marking).size == open) run { advance(1) }
        val piece = ticket.uncheckedCuts(marking).last().piece
        return piece to marking.cuts.getValue(piece)
    }

    private fun LiveOrders.photo(pieces: Set<String>, onLine: Boolean = true) =
        run { startRecheck() }.run { checkByPhoto(CutClaim(pieces, onLine), jpeg(), shot) }

    private fun LiveOrders.tape(claim: CutClaim, length: String = LENGTH, width: String = WIDTH, box: FlawBox? = null) =
        run { startRecheck() }.run { checkByTape(claim, TapeRemnant(length, width, box)) }

    private fun LiveOrders.checked() = assertIs<RecheckReport.Checked>(
        recheck?.report, (recheck?.report as? RecheckReport.CannotTell)?.reason?.name,
    )

    private fun LiveOrders.refusal() = assertIs<RecheckReport.CannotTell>(recheck?.report).reason

    private fun <T> record(use: suspend RoomOrderStore.(OrderId) -> T) = runBlocking {
        openOrderStore(app, { null }, { "" }, keys).use { it.use(it.orders().first().single().id) }
    }

    private fun types() = record { assertNotNull(history(it)) }.map { it.event.type }

    /** Every step, document and signature is checked, as when an order is opened. */
    private fun assertWhole(last: EventType, signed: Int) {
        assertEquals(last, types().last())
        val status = assertIs<ChainStatus.Ok>(record { verify(it, deep = true) })
        assertEquals(signed to emptyList(), status.signed to status.warnings)
        assertNull(reopened().fault)
    }

    private fun LiveOrders.approval() = runBlocking { cards.approval(ticket.id) }

    private fun LiveOrders.signed() = assertIs<ApprovalCheck.Signed>(approval())

    /** The code on the card of the approval at [seq]. */
    private fun code(seq: Int) = record { issueCard(it, seq, "", "#1") }.code.text

    private fun proof(seq: Int) = record { assertNotNull(proof(it, seq)) }.value.let {
        assertIs<ProofCheck.Valid>(checkProof(it))
    }

    private fun LiveOrders.said(code: String) =
        cardResult(app, CardReading.Card(runBlocking { cards.card(code) })).let { it.heading to it.tone }

    private fun LiveOrders.refusesToMark(why: Int?) {
        confirm()
        settle()
        assertEquals(why, error)
        assertTrue(ticket.step != LiveStep.MARK)
    }

    /** A trim that takes the approved plan with it, one piece being cut. */
    private fun LiveOrders.trimmed(): LiveOrders {
        val (first, _) = markNext()
        return tape(CutClaim(setOf(first), true), "${LENGTH.toInt() - 60}").run { acceptRecheck() }
    }

    private fun LiveOrders.answer() = run { plan(ticket.input) }.run { choose(layouts.keys.first()) }
        .run { respond(true) }

    private fun LiveOrders.torn(cuts: List<List<ScanPoint>>, done: Set<String>): Scene {
        val waiting = onTable(marking().cuts.filterKeys { it !in done }.values.first())
        val right = waiting.maxOf { it.x }
        val y = (waiting.minOf { it.y } + waiting.maxOf { it.y }) / 2
        val tear = listOf(-90.0 to -20.0, -50.0 to -20.0, -50.0 to 20.0, -90.0 to 20.0)
            .map { ScanPoint(right + it.first, y + it.second) }
        return Scene(cloth.cloth, cuts + listOf(tear))
    }

    private fun LiveOrders.logged(done: (List<LogEntry>) -> Boolean) = runBlocking {
        withTimeout(60_000) { store.runLog.forOrder(OrderId(ticket.id)).first(done) }
    }

    private fun LiveOrders.assertLogged(cause: String) {
        logged { entries -> entries.any { it is LogEntry.ClothSize && cause in it.cause.orEmpty() } }
    }

    /** Plan points on the table as it was first photographed. */
    private fun LiveOrders.onTable(ring: PolygonUm): List<ScanPoint> {
        val outline = assertNotNull(ticket.input.photo?.outline).outer
        val shown = assertNotNull(assertNotNull(LivePlanning.sheet(ticket.input)).cloth).vertices
        val dx = outline[0].x.value - shown[0].x.value + 60_000
        val dy = outline[0].y.value - shown[0].y.value + 185_000
        return ring.vertices.map { ScanPoint((it.x.value + dx) / 1e3, 1590 - (it.y.value + dy) / 1e3) }
    }

    private fun region(ring: List<ScanPoint>): PolygonRegionUm {
        val points = ring.map { PointUm(Um((it.x * 1000).roundToLong()), Um((it.y * 1000).roundToLong())) }
        val twice = points.indices.sumOf { i ->
            val (a, b) = points[i] to points[(i + 1) % points.size]
            a.x.value.toDouble() * b.y.value - b.x.value.toDouble() * a.y.value
        }
        return PolygonRegionUm(PolygonUm(if (twice > 0) points else points.reversed()))
    }

    private fun middle(ring: List<ScanPoint>) = ScanPoint(
        ring.sumOf { it.x } / ring.size,
        ring.sumOf { it.y } / ring.size,
    )

    /** Cut wide of the line all round by about [by] millimetres. */
    private fun wide(ring: List<ScanPoint>, by: Double): List<ScanPoint> {
        val c = middle(ring)
        return ring.map { p ->
            val d = hypot(p.x - c.x, p.y - c.y)
            ScanPoint(p.x + (p.x - c.x) * by / d, p.y + (p.y - c.y) * by / d)
        }
    }

    /** The drawn truth behind a plan that holds: each piece still to cut lies on cloth that no cut has reached. */
    private fun LiveOrders.assertRestClearOf(cuts: List<List<ScanPoint>>, done: Set<String>) {
        for ((id, line) in marking().cuts.filterKeys { it !in done }) {
            val place = region(onTable(line))
            assertTrue(region(cloth.cloth).coversWithClearance(place, Um(5_000)), "$id leaves the cloth")
            for (cut in cuts) assertTrue(place.isSeparatedFrom(region(cut), Um(2_000)), "$id is cut into")
        }
    }

    private fun LiveOrders.reached(cut: List<ScanPoint>, except: Set<String>) = marking().cuts
        .filter { (id, line) -> id !in except && !region(onTable(line)).isSeparatedFrom(region(cut), Um(0)) }.keys

    /** The ring with a point at least every 5 mm. */
    private fun dense(ring: List<ScanPoint>) = ring.indices.flatMap { i ->
        val (a, b) = ring[i] to ring[(i + 1) % ring.size]
        val parts = (hypot(b.x - a.x, b.y - a.y) / 5).toInt() + 1
        (0 until parts).map { ScanPoint(a.x + (b.x - a.x) * it / parts, a.y + (b.y - a.y) * it / parts) }
    }

    /**
     * [cut] with a bite [deep] millimetres into the place of [into], or null when they lie
     * far apart. Below zero it stops short of it.
     */
    private fun LiveOrders.biting(cut: List<ScanPoint>, into: String, deep: Double): List<ScanPoint>? {
        val place = dense(onTable(marking().cuts.getValue(into)))
        val from = dense(cut)
        fun gap(i: Int, q: ScanPoint) = hypot(from[i].x - q.x, from[i].y - q.y)
        val pairs = from.indices.flatMap { i -> place.map { i to it } }.filter { (i, q) -> gap(i, q) < 45 }
        for ((i, near) in pairs.sortedBy { (i, q) -> gap(i, q) }) {
            val d = gap(i, near)
            val (nx, ny) = (near.x - from[i].x) / d to (near.y - from[i].y) / d
            fun bite(side: Double) = ScanPoint(near.x + nx * deep - ny * side, near.y + ny * deep + nx * side)
            for (side in listOf(12.0, -12.0)) {
                val bitten = from.take(i + 1) + bite(side) + bite(-side) + from.drop(i + 1)
                if (inside(place, bite(side)) == (deep > 0) && !crossesItself(bitten)) return bitten
            }
        }
        return null
    }

    private fun crossesItself(ring: List<ScanPoint>): Boolean {
        val sides = ring.indices.map { ring[it] to ring[(it + 1) % ring.size] }
        fun turn(a: ScanPoint, b: ScanPoint, c: ScanPoint) = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
        return sides.indices.any { i ->
            sides.indices.any { j ->
                val (a, b) = sides[i]
                val (c, d) = sides[j]
                turn(a, b, c) * turn(a, b, d) < 0 && turn(c, d, a) * turn(c, d, b) < 0
            }
        }
    }

    /** No area that may prove NO FIT covers cloth that is still there, beyond the edge it is allowed to be off by. */
    private fun LiveOrders.assertCertainAreasGone(cuts: List<List<ScanPoint>>) {
        val certain = assertNotNull(ticket.remnant).lost.filter { it.certain }.map {
            onTable(it.ring) to
                it.uncertainty.value / 1e3
        }
        for ((ring, spread) in certain) {
            val edge = ring + ring.first()
            fun depth(p: ScanPoint) = edge.zipWithNext().minOf { (a, b) ->
                val (dx, dy) = b.x - a.x to b.y - a.y
                val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
                hypot(p.x - a.x - t * dx, p.y - a.y - t * dy)
            }
            for (p in grid(ring).filter { depth(it) > spread }) {
                assertTrue(cuts.any { inside(it, p) }, "Sound cloth at ${p.x}, ${p.y} counts as gone")
            }
        }
        for (cut in cuts) {
            val points = grid(cut)
            val proven = points.count { p -> certain.any { (ring, _) -> inside(ring, p) } }
            assertTrue(proven > points.size * 9 / 10, "Only $proven of ${points.size} points of a hole are certain")
        }
    }

    private fun grid(ring: List<ScanPoint>): List<ScanPoint> {
        val across = ring.minOf { it.x }.toInt()..ring.maxOf { it.x }.toInt() step 7
        val down = ring.minOf { it.y }.toInt()..ring.maxOf { it.y }.toInt() step 7
        return across.flatMap { x -> down.map { ScanPoint(x.toDouble(), it.toDouble()) } }.filter { inside(ring, it) }
    }

    private fun inside(ring: List<ScanPoint>, p: ScanPoint) = ring.indices.count { i ->
        val (a, b) = ring[i] to ring[(i + 1) % ring.size]
        (a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x
    } % 2 == 1

    private fun assertLocked(piece: String) {
        assertEquals(EventType.CUT_DISPUTED, types().last())
        val again = reopened()
        assertTrue(again.ticket.disputed, piece)
        again.run { confirm() }
        assertEquals(LiveStep.CHECK, again.ticket.step)
    }

    private fun LiveOrders.stillFiles() = File(app.noBackupFilesDir, "tape-orders/${ticket.id}").list().orEmpty().size

    @Test
    fun `cuts on their lines keep the plan, however the cloth is laid down again`() {
        val model = photographed()
        val approval = model.ticket.approved
        val (first, firstLine) = model.markNext()
        val cut = model.onTable(firstLine)
        scene = Scene(cloth.cloth, listOf(cut)).moved(2.0, 14.0, -9.0)
        model.photo(setOf(first))
        val report = model.checked()
        assertIs<CutFinding.OnLine>(report.findings[first])
        assertEquals(emptyList(), report.lost)
        assertTrue(report.holds(emptySet()))
        model.assertRestClearOf(listOf(cut), setOf(first))
        assertEquals(EventType.MARKING_PROGRESSED, types().last(), "Nothing is recorded before the tailor goes on")
        model.run { acceptRecheck() }
        assertEquals(EventType.CUT_CHECKED, types().last())
        assertEquals(approval, model.ticket.approved)
        assertNull(model.recheck)
        assertEquals(1, model.stillFiles(), "The photo is kept in the order, not beside it")

        val (second, secondLine) = model.markNext()
        val both = listOf(cut, model.onTable(secondLine))
        scene = Scene(cloth.cloth, both).moved(-1.5, -10.0, 6.0)
        model.photo(setOf(second))
        assertTrue(model.checked().holds(emptySet()), "${model.checked().findings} ${model.checked().lost}")
        model.assertRestClearOf(both, setOf(first, second))
        model.run { acceptRecheck() }

        val again = reopened()
        assertEquals(listOf(first, second), again.ticket.remnant?.cut?.map { it.id })
        assertEquals(LiveStep.CHECK, again.ticket.step)
        assertEquals(approval, again.ticket.approved)
        again.run { edit() }
        assertEquals(LiveStep.CHECK, again.ticket.step, "Cut cloth cannot be measured afresh in the same order")
        again.logged { entries -> entries.count { it is LogEntry.StaleCheck } >= 2 }
        again.assertLogged("Rest keeps its places")
    }

    @Test
    fun `an oversized cut is reported, and the rest is planned on the real cloth and approved again`() {
        val model = photographed()
        val (first, line) = model.markNext()
        val cut = wide(model.onTable(line), 45.0)
        scene = Scene(cloth.cloth, listOf(cut)).moved(1.0, -8.0, 5.0)
        model.photo(setOf(first))
        val report = model.checked()
        val finding = assertIs<CutFinding.OffLine>(report.findings[first])
        assertTrue(finding.outward.value > 20_000, "$finding")
        assertTrue(report.lost.isNotEmpty())
        assertFalse(report.holds(emptySet()))
        model.run { acceptRecheck() }
        assertEquals(EventType.REMNANT_INTAKE, types().last())
        assertEquals(LiveStep.SIZE, model.ticket.step)
        assertNull(model.ticket.approved)

        val again = reopened()
        assertEquals(LiveStep.SIZE, again.ticket.step)
        assertEquals(model.ticket.remnant, again.ticket.remnant)
        val locked = again.ticket.input
        again.update(locked.copy(values = locked.values + (OrderField.BUST to "30")))
        assertNull(again.draft, "A size that a cut piece was made to cannot change")
        again.run { plan(ticket.input) }
        assertEquals(LiveStep.LAYOUT, again.ticket.step)
        assertTrue(again.layouts.isNotEmpty(), "${again.ticket.options.map { it.message }}")
        for (piece in again.layouts.values.flatten()) {
            assertTrue(piece.id != first)
            val placed = region(again.onTable(piece.outline))
            assertTrue(region(cloth.cloth).coversWithClearance(placed, Um(10_000)), piece.id)
            assertTrue(placed.isSeparatedFrom(region(cut), Um(10_000)), piece.id)
        }
        again.approve()
        assertEquals(LiveStep.MARK, again.ticket.step)
        assertEquals(2, types().count { it == EventType.APPROVED })
        assertTrue(again.marking().steps.none { it.piece == first })
        val (next, nextLine) = again.markNext()
        val both = listOf(cut, again.onTable(nextLine))
        scene = Scene(cloth.cloth, both).moved(-1.0, 3.0, 3.0)
        again.photo(setOf(next))
        assertTrue(again.checked().holds(emptySet()), "${again.checked().findings} ${again.checked().lost}")
        again.assertRestClearOf(both, setOf(next))
    }

    @Test
    fun `a cut in the wrong place never counts as the marked piece`() {
        val model = photographed()
        val (first, line) = model.markNext()
        val right = model.onTable(line)
        val c = middle(right)
        // The same shape, moved across the cloth to the far side.
        val (dx, dy) = (if (c.x < 800) 500.0 else -500.0) to (if (c.y < 795) 300.0 else -300.0)
        val x = dx.coerceIn(170 - right.minOf { it.x }, 1430 - right.maxOf { it.x })
        val y = dy.coerceIn(290 - right.minOf { it.y }, 1300 - right.maxOf { it.y })
        val wrong = right.map { ScanPoint(it.x + x, it.y + y) }
        scene = Scene(cloth.cloth, listOf(wrong))
        model.photo(setOf(first))
        val report = model.checked()
        assertFalse(report.findings.getValue(first) is CutFinding.OnLine)
        assertFalse(report.holds(emptySet()))
        model.run { acceptRecheck(setOf(first)) }
        assertEquals(emptyList(), model.ticket.remnant?.cut)
        model.run { plan(ticket.input) }
        for (piece in model.layouts.values.flatten()) {
            val placed = region(model.onTable(piece.outline))
            assertTrue(placed.isSeparatedFrom(region(wrong), Um(10_000)), piece.id)
        }
        model.run { back() }.run { back() }
        assertNull(model.active, "There is no way back to measuring the uncut cloth")
    }

    @Test
    fun `a photo that cannot answer changes nothing and is logged`() {
        val model = photographed()
        val before = model.ticket
        val (first, _) = model.markNext()
        val at = model.ticket.point
        // The piece was left lying in its place, or never cut.
        model.photo(setOf(first))
        assertEquals(RecheckRefusal.CUT_NOT_FOUND, model.refusal())
        model.run { acceptRecheck() }.run { leaveRecheck() }
        // Another cloth.
        scene =
            Scene(
                listOf(200.0 to 300.0, 1200.0 to 300.0, 1200.0 to 1100.0, 200.0 to 1100.0).map {
                    ScanPoint(it.first, it.second)
                },
            )
        model.run { checkByPhoto(CutClaim(setOf(first), true), jpeg(), shot) }
        assertEquals(RecheckRefusal.NO_MATCH, model.refusal())
        model.run { leaveRecheck() }
        // A photo without the facts to audit it with is never estimated instead.
        model.run { checkByPhoto(CutClaim(setOf(first), true), jpeg(), null) }
        assertEquals(RecheckRefusal.PHOTO_REFUSED, model.refusal())
        assertEquals(1, model.stillFiles())
        model.run { back() }.run { back() }
        assertNull(model.recheck)
        assertEquals(before.copy(point = at), model.ticket)
        assertEquals(EventType.MARKING_PROGRESSED, types().last())
        for (reason in listOf("CUT_NOT_FOUND", "NO_MATCH", "PHOTO_REFUSED")) model.assertLogged("Cannot tell: $reason")
    }

    @Test
    fun `a photographed order can be checked by tape, but a shorter tape cannot say which edge is gone`() {
        val model = photographed()
        val (first, _) = model.markNext()
        // What a tape finds on the drawn cloth, along its own edges.
        val (length, width) = "1341" to "1090"
        model.tape(CutClaim(setOf(first), true), "${length.toInt() - 40}", width)
        assertEquals(RecheckRefusal.TAPE_SHORTER, model.refusal())
        model.run { leaveRecheck() }.tape(CutClaim(setOf(first), true), length, width)
        assertEquals(ClothSizeSource.TAPE, model.checked().source)
        model.run { acceptRecheck() }
        assertEquals(EventType.CUT_CHECKED, types().last())
    }

    @Test
    fun `a photo that shows a tear stops the plan, and neither a restart nor a tape brings it back`() {
        val model = photographed()
        val (first, line) = model.markNext()
        val cut = model.onTable(line)
        scene = model.torn(listOf(cut), setOf(first))
        val tear = scene.cuts.last()
        model.photo(setOf(first))
        assertIs<CutFinding.OnLine>(model.checked().findings[first])
        assertTrue(model.checked().lost.isNotEmpty())
        assertEquals(EventType.CUT_DISPUTED, types().last())

        val again = reopened()
        assertTrue(again.ticket.disputed)
        again.run { confirm() }
        again.run { edit() }
        assertEquals(LiveStep.CHECK, again.ticket.step, "Cloth with a cut in it cannot be measured afresh")
        again.tape(CutClaim(setOf(first), true), "1341", "1090")
        assertEquals(RecheckRefusal.PHOTO_DISPUTES, again.refusal())
        again.run { leaveRecheck() }.run { checkByPhoto(CutClaim(setOf(first), true), jpeg(), shot) }
        again.run { acceptRecheck() }.run { plan(ticket.input) }
        for (piece in again.layouts.values.flatten()) {
            val placed = region(again.onTable(piece.outline))
            assertTrue(placed.isSeparatedFrom(region(tear), Um(10_000)), piece.id)
        }
        assertFalse(again.ticket.disputed)
    }

    @Test
    fun `a clean photo without the tailor's word asks for the word and does not lock the plan`() {
        val model = photographed()
        val cuts = mutableListOf<List<ScanPoint>>()
        var piece = ""
        // Every cut is on its line. The first piece with a neighbour 3 mm away needs the tailor's word.
        while (model.recheck == null) {
            val (id, line) = model.markNext()
            piece = id
            cuts += model.onTable(line)
            scene = Scene(cloth.cloth, cuts.toList())
            model.photo(setOf(id), onLine = false)
            if (model.checked().holds(emptySet())) model.run { acceptRecheck() }
        }
        assertTrue(model.checked().lost.isNotEmpty())
        assertFalse(model.ticket.disputed)
        assertTrue(EventType.CUT_DISPUTED !in types())
        model.run { leaveRecheck() }.run { checkByPhoto(CutClaim(setOf(piece), true), jpeg(), shot) }
        assertTrue(model.checked().holds(emptySet()))
        model.assertRestClearOf(cuts, setOf(piece) + model.ticket.remnant?.cut.orEmpty().map { it.id })
    }

    @Test
    fun `a cut into a waiting piece locks the plan even when another ticked piece was never cut`() {
        val model = photographed()
        val two = listOf(model.markNext(), model.markNext())
        val ticked = two.map { it.first }.toSet()
        val waiting = model.marking().cuts.keys - ticked
        val (cut, into) = two.flatMap { (_, line) ->
            waiting.mapNotNull { id -> model.biting(model.onTable(line), id, 20.0)?.let { it to id } }
        }.first { (cut, into) -> model.reached(cut, emptySet()) - ticked == setOf(into) }
        scene = Scene(cloth.cloth, listOf(cut))
        model.photo(ticked)
        assertTrue(CutFinding.NotFound in model.checked().findings.values)
        assertTrue(into in model.checked().lost)
        assertTrue(model.ticket.disputed)
        assertLocked(into)
    }

    @Test
    fun `an earlier cut that strayed up to a waiting piece locks the plan when nothing new was cut`() {
        val model = photographed()
        val lines = List(2) { model.markNext() }
        val done = lines.map { it.first }.toSet()
        model.tape(CutClaim(done, true), "1341", "1090").run { acceptRecheck() }
        assertEquals(EventType.CUT_CHECKED, types().last())
        val (next, _) = model.markNext()
        // Within what the tape check already counts as gone, but too near the last piece to be proven clear of it.
        val into = (model.marking().cuts.keys - done - next).single()
        val cut = lines.firstNotNullOf { (_, line) -> model.biting(model.onTable(line), into, -2.5) }
        val other = lines.map { model.onTable(it.second) }.single {
            it !== cut && middle(it).x != middle(cut).x &&
                region(it).isSeparatedFrom(region(cut), Um(0))
        }
        scene = Scene(cloth.cloth, listOf(other, cut))
        model.photo(setOf(next))
        assertEquals(CutFinding.NotFound, model.checked().findings[next])
        assertTrue(into in model.checked().lost)
        assertLocked(into)
    }

    @Test
    fun `a cut into a ticked piece that was never cut locks the plan`() {
        val model = photographed()
        val two = listOf(model.markNext(), model.markNext())
        val (cut, uncut) = listOf(two, two.reversed()).firstNotNullOf { (a, b) ->
            model.biting(model.onTable(a.second), b.first, 20.0)
                ?.takeIf { model.reached(it, setOf(a.first)) == setOf(b.first) }?.let { it to b.first }
        }
        scene = Scene(cloth.cloth, listOf(cut))
        model.photo(two.map { it.first }.toSet())
        assertEquals(CutFinding.NotFound, model.checked().findings[uncut])
        assertTrue(uncut in model.checked().lost)
        assertLocked(uncut)
    }

    @Test
    fun `a good cut beside a ticked piece that was left lying is undecided and does not lock`() {
        val model = photographed()
        val two = listOf(model.markNext(), model.markNext())
        scene = Scene(cloth.cloth, listOf(model.onTable(two[0].second)))
        model.photo(two.map { it.first }.toSet())
        assertEquals(RecheckRefusal.CUT_NOT_FOUND, model.refusal())
        assertFalse(model.ticket.disputed)
    }

    @Test
    fun `a photo that shows a taped cut elsewhere takes back the proof that its marked place is gone`() {
        val model = photographed()
        val (first, line) = model.markNext()
        model.tape(CutClaim(setOf(first), true), "1341", "1090").run { acceptRecheck() }
        val (second, next) = model.markNext()
        val marked = model.onTable(line)
        val c = middle(marked)
        val real = marked.map { ScanPoint(it.x + if (c.x < 800) 25 else -25, it.y + if (c.y < 795) 25 else -25) }
        val cuts = listOf(real, model.onTable(next))
        assertTrue(region(cuts[0]).isSeparatedFrom(region(cuts[1]), Um(0)))
        scene = Scene(cloth.cloth, cuts)
        model.photo(setOf(second))
        model.run { acceptRecheck(setOf(second)) }
        assertEquals(EventType.REMNANT_INTAKE, types().last())
        model.assertCertainAreasGone(cuts)
        assertEquals(model.ticket.remnant, reopened().ticket.remnant)
    }

    @Test
    fun `a taped cut in an approved new plan loses its proof too when a photo shows it elsewhere`() {
        val model = photographed()
        val (first, line) = model.markNext()
        // Taken as cut on its line, but another piece is spoiled, so the rest is planned round the marked place.
        val (second, _) = model.markNext()
        model.tape(CutClaim(setOf(first, second), true), "1341", "1090").run { acceptRecheck(setOf(second)) }
        assertEquals(EventType.REMNANT_INTAKE, types().last())
        val other = model.onTable(assertNotNull(model.ticket.remnant).lost.last().ring)
        val marked = model.onTable(line)
        val c = middle(marked)
        val real = marked.map { ScanPoint(it.x + if (c.x < 800) 25 else -25, it.y + if (c.y < 795) 25 else -25) }
        model.run { plan(ticket.input) }
        if (model.layouts.isEmpty()) fail("Nothing to approve: ${model.ticket.options.map { it.message }}")
        model.approve()
        val (third, next) = model.markNext()
        val cuts = listOf(real, other, model.onTable(next))
        scene = Scene(cloth.cloth, cuts)
        model.photo(setOf(third))
        model.run { acceptRecheck(setOf(third)) }
        model.assertCertainAreasGone(cuts)
    }

    @Test
    fun `cloth left over is not stated once pieces are cut out of it`() {
        val model = taped()
        assertTrue(CustomerBoard.cards(model.ticket, model.layouts).any { it.leftOver != null })
        val (first, _) = model.markNext()
        model.tape(CutClaim(setOf(first), true), "${LENGTH.toInt() - 60}").run { acceptRecheck() }
        model.run { plan(ticket.input) }
        assertTrue(model.layouts.isNotEmpty())
        // The right-most piece still to cut says nothing about the hole beyond it.
        assertTrue(model.ticket.options.all { it.remainingMm < 0 })
        assertTrue(CustomerBoard.cards(model.ticket, model.layouts).all { it.leftOver == null })
        // Nor can a cloth with a hole in it be described by one length that would be enough.
        val small = model.ticket.input.copy(length = "300")
        for (option in runBlocking { solveUnhurried(small) }) {
            assertEquals(LiveDecision.NO_FIT to 0L, option.decision to option.minimumMm)
        }
    }

    @Test
    fun `a cloth turned round with a bad cut is not read as one cut elsewhere`() {
        val model = photographed()
        val (first, line) = model.markNext()
        scene = Scene(cloth.cloth, listOf(wide(model.onTable(line), 20.0))).moved(180.0, 0.0, 0.0)
        model.photo(setOf(first))
        assertEquals(RecheckRefusal.TURNED, model.refusal())
    }

    @Test
    fun `a taped order holds on the same sizes and the tailor's word, and is undecided when the cloth grew`() {
        val model = taped()
        val (first, _) = model.markNext()
        model.tape(CutClaim(setOf(first), true), "${LENGTH.toInt() + 20}")
        assertEquals(RecheckRefusal.TAPE_LONGER, model.refusal())
        model.run { leaveRecheck() }.tape(CutClaim(setOf(first), true), "${LENGTH.toInt() - 5}")
        assertTrue(model.checked().holds(emptySet()))
        assertTrue(model.checked().findings.isEmpty(), "A tape measures no cut")
        model.run { acceptRecheck() }
        assertEquals(listOf(first), reopened().ticket.remnant?.cut?.map { it.id })
    }

    @Test
    fun `cloth trimmed after a cut is planned again without the cut piece and clear of its hole`() {
        val model = taped()
        val (first, line) = model.markNext()
        val shorter = LENGTH.toInt() - 60
        model.tape(CutClaim(setOf(first), true), "$shorter")
        assertFalse(model.checked().holds(emptySet()))
        model.run { acceptRecheck() }.run { plan(ticket.input) }
        assertTrue(model.layouts.isNotEmpty(), "${model.ticket.options.map { it.message }}")
        val sheet = region(
            listOf(
                0.0 to 0.0, shorter.toDouble() to 0.0, shorter.toDouble() to WIDTH.toDouble(),
                0.0 to WIDTH.toDouble(),
            )
                .map { ScanPoint(it.first, it.second) },
        )
        for (piece in model.layouts.values.flatten()) {
            assertTrue(piece.id != first)
            val placed = region(piece.outline.vertices.map { ScanPoint(it.x.value / 1e3, it.y.value / 1e3) })
            assertTrue(sheet.coversWithClearance(placed, Um(10_000)), piece.id)
            // Cut off at the right, the hole is where it was. Cut off at the left, it moved up by all of it.
            for (moved in listOf(0, 60)) {
                val hole = region(line.vertices.map { ScanPoint(it.x.value / 1e3 - moved, it.y.value / 1e3) })
                assertTrue(placed.isSeparatedFrom(hole, Um(10_000)), piece.id)
            }
        }
        model.approve()
        assertEquals(LiveStep.MARK, model.ticket.step)
        assertEquals(LiveStep.CHECK, reopened().ticket.step)
    }

    @Test
    fun `a boxed overcut into the next piece makes the plan stale, and one clear of it does not`() {
        val model = taped()
        val (first, _) = model.markNext()
        val waiting = model.marking().cuts.filterKeys { it != first }
        val (id, line) = waiting.entries.first()
        // Three quarters along lies in the body of the piece. Its middle can fall in the neckline.
        val (left, right) = line.vertices.minOf { it.x.value } to line.vertices.maxOf { it.x.value }
        val x = (left + 3 * right) / 4_000
        val y = (line.vertices.minOf { it.y.value } + line.vertices.maxOf { it.y.value }) / 2_000
        model.tape(CutClaim(setOf(first), false), box = FlawBox("${x - 10}", "${x + 10}", "${y - 10}", "${y + 10}"))
        assertEquals(listOf(id), model.checked().lost)
        val far = FlawBox("${LENGTH.toInt() - 30}", "${LENGTH.toInt() - 10}", "10", "30")
        model.run { leaveRecheck() }.tape(CutClaim(setOf(first), false), box = far)
        assertTrue(model.checked().holds(emptySet()))
        model.run { leaveRecheck() }.tape(CutClaim(setOf(first), false))
        assertEquals(RecheckRefusal.TAPE_BOX, model.refusal())
    }

    @Test
    fun `once a sleeve is cut the other keeps its length`() {
        val model = taped()
        var cut = model.markNext().first
        while (!cut.startsWith("sleeve")) cut = model.markNext().first
        val sleeve = assertNotNull(model.ticket.chosen).sleeve
        val open = model.ticket.uncheckedCuts(model.marking()).map { it.piece }.toSet()
        model.tape(CutClaim(open, true)).run { acceptRecheck(open - cut) }
        val input = model.ticket.input
        assertEquals(sleeve to "", input.values[OrderField.SLEEVE_LENGTH] to input.alternate)
        model.update(input.copy(alternate = "5"))
        assertNull(model.draft)
        model.run { plan(ticket.input) }
        assertEquals(listOf(sleeve), model.ticket.options.map { it.sleeve })
    }

    @Test
    @Config(shadows = [ShadowPdfDocument::class])
    fun `a second approval has its own signature and card, and the first one's card no longer stands`() {
        val model = taped()
        val old = model.signed()
        val oldCode = code(old.seq)
        val verified = R.string.card_verified to OlcTone.Positive
        val lapsed = R.string.card_signed_not_standing to OlcTone.Warning
        assertEquals(verified, model.said(oldCode))
        model.trimmed()
        val cut = assertNotNull(model.ticket.remnant).cut.single().id
        for (phone in listOf(model, reopened())) assertEquals(lapsed, phone.said(oldCode))

        model.answer()
        val new = model.signed()
        assertEquals(LiveStep.CHECK, model.ticket.step)
        assertTrue(new.seq > old.seq && new.eventHash != old.eventHash)
        assertTrue(proof(new.seq).layoutHash != proof(old.seq).layoutHash)
        val newCode = code(new.seq)
        for (phone in listOf(model, reopened())) {
            assertEquals(new, phone.signed())
            assertEquals(lapsed, phone.said(oldCode))
            assertEquals(verified, phone.said(newCode))
        }

        val shapes = model.layouts.getValue(model.ticket.selection!!)
        val files = assertNotNull(runBlocking { model.cards.make(app, model.ticket, shapes) })
        val shared = assertIs<ProofCheck.Valid>(checkProof(assertNotNull(files.proof).readBytes()))
        assertEquals(new.eventHash to proof(new.seq).layoutHash, shared.eventHash to shared.layoutHash)
        val terms = assertNotNull(studioReceipt(model.ticket, shapes)).terms(app)
        assertEquals(app.getString(R.string.card_cut_before, app.getString(pieceText(cut)!!)), terms.last())
        // The size of the uncut cloth is not the size this plan was made on.
        val facts = record { cardDoc(it, new.seq) }.canonical.value.decodeToString()
        assertFalse("clothLengthUm" in facts, facts)
        assertTrue("clothLengthUm" in record { cardDoc(it, old.seq) }.canonical.value.decodeToString())
        model.run { confirm() }
        assertEquals(LiveStep.MARK, model.ticket.step)
    }

    @Test
    fun `marking a new plan never starts from the signature on the old one`() {
        val model = taped()
        val old = model.signed()
        model.trimmed()
        for (phone in listOf(model, reopened())) {
            assertEquals(ApprovalCheck.None, phone.approval())
            assertEquals(MarkingCheck.Unsigned, runBlocking { phone.cards.marking(phone.ticket.id) })
            phone.refusesToMark(null)
        }
        // The old signature is still in the record and still good, but the new approval has none.
        keys.available = false
        model.answer()
        assertEquals(old.eventHash, proof(old.seq).eventHash)
        for (phone in listOf(model, reopened())) {
            assertTrue(assertIs<ApprovalCheck.Unsigned>(phone.approval()).seq > old.seq)
            phone.refusesToMark(R.string.card_mark_unsigned)
        }
        assertFalse(EventType.MARKING_PROGRESSED in types().takeLastWhile { it != EventType.REMNANT_INTAKE })
    }

    @Test
    fun `the record stays whole through a check, a dispute and a new plan`() {
        val model = photographed()
        val approval = model.signed()
        val (first, line) = model.markNext()
        val cut = model.onTable(line)
        scene = Scene(cloth.cloth, listOf(cut))
        model.photo(setOf(first)).run { acceptRecheck() }
        assertWhole(EventType.CUT_CHECKED, signed = 1)
        assertEquals(approval, model.signed())

        val (second, next) = model.markNext()
        scene = model.torn(listOf(cut, model.onTable(next)), setOf(first, second))
        model.photo(setOf(second))
        assertWhole(EventType.CUT_DISPUTED, signed = 1)
        // The signature is as good as it was. It is the cloth that has changed.
        assertEquals(approval, model.signed())
        code(approval.seq)
        val again = reopened()
        assertTrue(again.ticket.disputed, "Sharing a card must not lift the lock")
        again.refusesToMark(null)

        again.photo(setOf(second)).run { acceptRecheck() }
        assertWhole(EventType.REMNANT_INTAKE, signed = 1)
        again.answer()
        assertWhole(EventType.APPROVED, signed = 2)
    }

    @Test
    fun `a disputed plan with an unsigned approval stays blocked until both are put right`() {
        keys.available = false
        val model = studio().run { configure(survey) {} }.run { create("Blue silk", false) }
            .run { capture(jpeg(), shot) }.run { cloth(ticket.input) }
            .run { plan(ticket.input.copy(values = sampleSizeM, alternate = "6")) }.answer()
        model.refusesToMark(R.string.card_mark_unsigned)
        // Marking never starts from an unsigned approval now, so the steps of an older order are written here.
        val marking = model.marking()
        val point = (1..marking.steps.size).first { model.ticket.copy(point = it).uncheckedCuts(marking).isNotEmpty() }
        val first = model.ticket.copy(point = point).uncheckedCuts(marking).single().piece
        val cut = model.onTable(marking.cuts.getValue(first))
        record {
            val step = Payload.MarkingProgressed(point, finished = false)
            append(it, EventDraft(EventType.MARKING_PROGRESSED, Clock.System.now(), step))
            val seen = listOf(BlobRole.STILL, BlobRole.SCAN)
                .associateWith { role -> BlobSource.InMemory(Bytes(role.encodeToByteArray())) }
            val dispute = Payload.CutDisputed(setOf(PieceId(first)))
            append(it, EventDraft(EventType.CUT_DISPUTED, Clock.System.now(), dispute, seen))
        }
        val both = reopened()
        assertTrue(both.ticket.disputed)
        assertIs<ApprovalCheck.Unsigned>(both.approval())
        // Neither a key that works again nor the lock's own end is enough alone.
        keys.available = true
        both.refusesToMark(null)
        scene = Scene(cloth.cloth, listOf(cut))
        both.photo(setOf(first)).run { acceptRecheck() }
        assertEquals(EventType.CUT_CHECKED, types().last())
        assertFalse(both.ticket.disputed)
        for (phone in listOf(both, reopened())) phone.refusesToMark(R.string.card_mark_unsigned)
    }

    @Test
    fun `finishing the marks with unchecked cuts is logged`() {
        val model = taped()
        while (model.ticket.step == LiveStep.MARK) model.run { advance(1) }
        assertEquals(LiveStep.DONE, model.ticket.step)
        model.assertLogged("Finished without a cut check")
    }

    private companion object {
        const val LENGTH = "1800"
        const val WIDTH = "1300"
        val MAT = Color.rgb(40, 110, 70)
    }
}
