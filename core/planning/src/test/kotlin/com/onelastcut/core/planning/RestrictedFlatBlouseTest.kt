package com.onelastcut.core.planning

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.VecMm
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

class RestrictedFlatBlouseTest {
    private val gap = Um(3_000)
    private val guard = Mm(2.0)
    private val planner = RestrictedFlatOptionPlanner.bundledPlainDartedBlouse(
        Um(50_000), gap, PreparedFlatBoardBudget(30_000, Budget(10_000, 200_000), 2),
    )

    // Architecture 05 §5.1 reference M. Roomy test cloth is not a demo or field measurement.
    private val order = Order(
        "blouse.plain_darted",
        mapOf(
            "B" to 36.0, "W" to 30.0, "SH" to 14.0, "BL" to 14.0,
            "SL" to 8.0, "SG" to 11.0, "FND" to 7.0, "BND" to 5.5,
        ).mapValues { inches(it.value) },
        OrderOptions(
            inches(8.0), listOf(inches(6.0)), emptySet(), emptySet(), setOf(FoldScheme.FLAT),
            false, CurveMode.DRAWN, emptySet(), emptyList(),
        ),
        EdgeAllowances(
            mapOf(
                AllowanceClass.SIDE to 1.5, AllowanceClass.HEM to 1.5, AllowanceClass.SHOULDER to 0.5,
                AllowanceClass.ARMHOLE to 0.5, AllowanceClass.NECK to 0.25,
            ).mapValues { inches(it.value) },
        ),
        emptySet(),
    )

    @Test
    fun `board streams verified whole bodice and both real sleeves for each redraft`() = runBlocking<Unit> {
        val cloth = cloth(1_300.0)
        val updates = planner.board(cloth, order, guard).toList()
        assertEquals(2, updates.size)
        replay(assertIs<Verdict.Fits>(updates.first().asOrdered), order, cloth)
        assertIs<Verdict.Unresolved>(updates.first().variants.single().verdict)
        val row = updates.last().variants.single()
        assertEquals(Um(152_400), row.variant.sleeveLength)
        val shorter = order.copy(options = order.options.copy(sleeveLength = inches(6.0)))
        replay(assertIs<Verdict.Fits>(row.verdict), shorter, cloth)
        assertTrue(updates.all { it.relaxations.isEmpty() })
    }

    @Test
    fun `cloth narrower than the whole bodice does not acquire a fit from half shapes`() = runBlocking<Unit> {
        val baseline = order.copy(options = order.options.copy(acceptableSleeveLengths = emptyList()))
        val result = planner.board(cloth(450.0), baseline, guard).single()
        assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(result.asOrdered).basis.proof)
    }

    @Test
    fun `envelopes optional pieces folds and joins stay out of blouse scope`() = runBlocking<Unit> {
        val options = order.options
        for (unsupported in listOf(
            options.copy(curveMode = CurveMode.ENVELOPE), options.copy(boxMode = true),
            options.copy(optionalPieces = setOf("patti")),
            options.copy(foldSchemes = setOf(FoldScheme.FLAT, FoldScheme.LENGTHWISE)),
            options.copy(allowedJoins = setOf(JoinId("under_arm"))),
        )) {
            val result = planner.board(cloth(1_300.0), order.copy(options = unsupported), guard).single()
            assertIs<Verdict.Unresolved>(result.asOrdered)
            assertIs<Verdict.Unresolved>(result.variants.single().verdict)
        }
    }

    private fun replay(fit: Verdict.Fits, input: Order, cloth: ClothRecord) {
        assertEquals(FoldScheme.FLAT, fit.scheme)
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertTrue(fit.layout.foldLines.isEmpty())
        val draft = assertIs<DraftResult.Drafted>(TemplateDrafter.bundledPlainDartedBlouse().draft(input))
        assertEquals(setOf("front", "back", "sleeve", "sleeve_r"), draft.pieces.map { it.id.value }.toSet())
        val poses = fit.layout.placements.associateBy { it.pieceId }
        assertEquals(draft.pieces.map { it.id }.toSet(), poses.keys)
        assertEquals(4, fit.layout.placements.size)
        val region = PolygonRegionUm(assertNotNull(cloth.outline.vertices.restrictedRing(TransformUm())))
        val regionsByPiece = draft.pieces.map { piece ->
            val pose = poses.getValue(piece.id)
            assertEquals(1, pose.layers)
            assertFalse(pose.mirrored)
            assertTrue(pose.turn in piece.turns)
            if (piece.foldEdge == null) assertEquals(Turn.DEG_0, pose.turn)
            val cutter = assertNotNull(piece.cutLine.vertices.restrictedRing(TransformUm(Turn.DEG_270)))
            val halves = if (piece.foldEdge != null) {
                listOf(cutter, PolygonUm(cutter.vertices.map { it.copy(y = Um(-it.y.value)) }))
            } else {
                listOf(cutter)
            }
            val transform = TransformUm(pose.turn, VecUm(pose.at.x, pose.at.y))
            halves.map { ring ->
                PolygonRegionUm(assertNotNull(transform.apply(ring).valueOrNull())).also {
                    assertTrue(region.coversWithClearance(it, Um(2_000)))
                }
            }
        }
        for ((index, regions) in regionsByPiece.withIndex()) {
            for (other in regionsByPiece.take(index).flatten()) {
                assertTrue(regions.all { it.isSeparatedFrom(other, gap) })
            }
        }
    }

    private fun cloth(width: Double): ClothRecord = ClothRecord(
        UncertainPolygon(
            listOf(0.0 to 0.0, 1_800.0 to 0.0, 1_800.0 to width, 0.0 to width)
                .map { (x, y) -> PointMm(Mm(x), Mm(y)) },
            List(4) { Mm(0.0) },
        ),
        emptyList(), emptyList(), emptyList(), PrintRepeat.None, Axis.X, false,
        Rigid2D(0.0, VecMm(Mm(0.0), Mm(0.0))), CaptureMode.MANUAL, 0, false,
    )

    private fun inches(value: Double) = Mm(value * 25.4)
}
