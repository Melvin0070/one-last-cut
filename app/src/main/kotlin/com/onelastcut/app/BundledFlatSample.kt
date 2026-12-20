package com.onelastcut.app

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.drafting.TemplateLoadResult
import com.onelastcut.core.drafting.TemplateLoader
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothReader
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.ReadHints
import com.onelastcut.core.model.ReadSession
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.VecMm
import com.onelastcut.core.model.fakes.FakeReadSession
import com.onelastcut.core.planning.RestrictedFlatOptionPlanner

/**
 * A bundled, authored flat sample the real planner supports today: two straight panels, one plain cloth rectangle
 * and one shorter sleeve alternative. The numbers are invented teaching inputs, not field measurements or a real
 * blouse draft. Verdicts on it come from the real planner and solver, never from a fixture.
 */
internal object BundledFlatSample {
    const val TEMPLATE_RESOURCE = "/samples/panels.straight.v1.json"
    const val CLOTH_LENGTH_MM = 640.0
    const val CLOTH_WIDTH_MM = 300.0
    const val EDGE_UNCERTAINTY_MM = 1.0
    const val ENGINE_VERSION = "RestrictedFlatOptionPlanner+BitLayoutSolver (unversioned)"

    /** Decision 0008: 5 mm grid. Spec section 2: 3 mm piece gap, one chalk line. */
    val grid = Um(5_000)
    val pieceGap = Um(3_000)

    val templateSource: String by lazy {
        checkNotNull(BundledFlatSample::class.java.getResource(TEMPLATE_RESOURCE)) { "Missing $TEMPLATE_RESOURCE" }
            .readText()
    }

    fun drafter(): TemplateDrafter {
        val loaded = TemplateLoader.load(templateSource)
        check(loaded is TemplateLoadResult.Loaded) { "Invalid bundled sample template: $loaded" }
        return TemplateDrafter(loaded.template)
    }

    fun planner() = RestrictedFlatOptionPlanner(templateSource, grid, pieceGap)

    val order = Order(
        templateId = "panels.straight",
        measurements = mapOf("B" to inch(34.0), "BL" to inch(15.0), "SG" to inch(12.0)),
        options = OrderOptions(
            sleeveLength = inch(10.0),
            acceptableSleeveLengths = listOf(inch(6.0)),
            borderEdges = emptySet(),
            optionalPieces = emptySet(),
            foldSchemes = setOf(FoldScheme.FLAT),
            boxMode = false,
            curveMode = CurveMode.ENVELOPE,
            allowedJoins = emptySet(),
            nudges = emptyList(),
        ),
        allowances = EdgeAllowances(mapOf(AllowanceClass.SIDE to inch(0.5))),
        done = emptySet(),
    )

    fun cloth(lengthMm: Double = CLOTH_LENGTH_MM, widthMm: Double = CLOTH_WIDTH_MM) = ClothRecord(
        outline = UncertainPolygon(
            listOf(0.0 to 0.0, lengthMm to 0.0, lengthMm to widthMm, 0.0 to widthMm)
                .map { (x, y) -> PointMm(Mm(x), Mm(y)) },
            List(4) { Mm(EDGE_UNCERTAINTY_MM) },
        ),
        holes = emptyList(),
        borders = emptyList(),
        flaws = emptyList(),
        repeat = PrintRepeat.None,
        grainAxis = Axis.X,
        oneWay = false,
        tableToCloth = Rigid2D(0.0, VecMm(Mm(0.0), Mm(0.0))),
        captureMode = CaptureMode.MANUAL,
        corrections = 0,
        partial = false,
    )

    private fun inch(value: Double) = Mm(value * 25.4)
}

/**
 * Stands in for the reader until capture lands. The first read is the bundled plain cloth. A read after a cut is a
 * simulation, not a photo: it adds the hole the next planned piece leaves when cut exactly on its line, so the real
 * cut verifier and stale-plan check have something true to their inputs to compare.
 */
internal class BundledSampleClothReader(private val mode: CaptureMode, private val cutLines: CutLines) : ClothReader {
    override suspend fun open(plan: RectifiedPlan, hints: ReadHints): ReadSession {
        val previous = hints.previous ?: return FakeReadSession(BundledFlatSample.cloth().copy(captureMode = mode))
        val next = hints.plannedLayout?.placements?.getOrNull(previous.holes.size)
        val hole = next?.let { cutLines.hole(it, previous, Mm(BundledFlatSample.EDGE_UNCERTAINTY_MM)) }
        return FakeReadSession(previous.copy(holes = previous.holes + listOfNotNull(hole), captureMode = mode))
    }
}
