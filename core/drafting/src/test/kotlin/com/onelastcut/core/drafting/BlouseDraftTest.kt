package com.onelastcut.core.drafting

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.offsetEdges
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BlouseDraftTest {
    @Test
    fun specifiedPerpendicularInlayMeetsStrictSmallSleeveReference() {
        val row = REFERENCE.first()
        val half = row.bust / 6 + 1
        val cap = row.bust / 8 - 0.5
        val hem = row.round / 2
        fun um(inches: Double) = Um((inches * 25_400).roundToLong())
        fun point(x: Double, y: Double) = PointUm(um(x), um(y))

        // Architecture 05 §§3.1/3.3: envelope cap plus original underarm and hem edges.
        val seam = PolygonRegionUm(
            PolygonUm(
                listOf(
                    point(0.0, 0.0), point(2 * half, 0.0), point(2 * half, cap),
                    point(half + hem, row.sleeve), point(half - hem, row.sleeve), point(0.0, cap),
                ),
            ),
        )
        val cut = assertIs<OffsetResult.Offset>(seam.offsetEdges(listOf(0.5, 0.5, 1.5, 1.5, 1.5, 0.5).map(::um)))
        val vertices = cut.regions.single().outer.vertices
        val widthMm = (vertices.maxOf { it.x.value } - vertices.minOf { it.x.value }) / 1000.0
        near(row, "sleeve width from perpendicular allowances", widthMm, row.exactSleeveWidth)
        near(row, "displayed sleeve width from perpendicular allowances", widthMm, row.sleeveWidth, 25.0)
    }

    @Test
    fun smallReferenceHeightsBodiesFoldGrainAndWinding() = checkReference(REFERENCE[0])

    @Test
    fun mediumReferenceHeightsBodiesFoldGrainAndWinding() = checkReference(REFERENCE[1])

    @Test
    fun largeReferenceHeightsBodiesFoldGrainAndWinding() = checkReference(REFERENCE[2])

    @Test
    fun smallMirroredSleeveWidths() = checkSleeveWidths(REFERENCE[0])

    @Test
    fun mediumMirroredSleeveWidths() = checkSleeveWidths(REFERENCE[1])

    @Test
    fun largeMirroredSleeveWidths() = checkSleeveWidths(REFERENCE[2])

    private fun checkReference(row: Reference) {
        val pieces = draft(row.order()).associateBy { it.id.value }
        assertEquals(setOf("back", "front", "sleeve", "sleeve_r"), pieces.keys)
        for ((id, height) in listOf(
            "back" to row.backHeight,
            "front" to row.frontHeight,
            "sleeve" to row.sleeveHeight,
            "sleeve_r" to row.sleeveHeight,
        )) {
            val vertices = pieces.getValue(id).cutLine.vertices
            near(row, "$id height", vertices.height(), height)
        }
        val armholeMm = pieces.getValue("back").point("CP").y.value
        near(row, "back armhole (displayed)", armholeMm, row.armhole)
        near(row, "back armhole (exact)", armholeMm, row.exactArmhole)
        near(row, "sleeve cap", pieces.getValue("sleeve").point("UL").y.value, row.cap)
        for (piece in pieces.values) {
            assertEquals(Axis.Y, piece.grain)
            assertEquals(setOf(Turn.DEG_0, Turn.DEG_180), piece.turns)
            assertTrue(piece.seamLine.vertices.winding() > 0, "${piece.id} seam winding")
            assertTrue(piece.cutLine.vertices.winding() > 0, "${piece.id} cut winding")
        }
        for ((id, edge) in listOf("back" to "cb", "front" to "cf")) {
            val piece = pieces.getValue(id)
            assertEquals(edge, piece.foldEdge?.edgeId)
            assertEquals(piece.id, piece.foldEdge?.pieceId)
            assertEquals(0.0, piece.cutLine.vertices.minOf { it.x.value })
            assertEquals(2, piece.draftPoints.count { edge in it.edges && it.at.x == Mm(0.0) })
        }
        val left = pieces.getValue("sleeve")
        val right = pieces.getValue("sleeve_r")
        assertEquals(left.id, right.mirrorOf)
        near(
            row, "mirrored underarm point", left.point("UL").x.value + right.point("UL").x.value,
            left.seamLine.vertices.width() / 25.4,
        )
        assertEquals(left.point("UL").y, right.point("UL").y)
        for (id in listOf("back", "front")) {
            near(row, "$id width", pieces.getValue(id).cutLine.vertices.width(), row.bodyWidth)
        }
    }

    private fun checkSleeveWidths(row: Reference) {
        val sleeves = draft(row.order()).filter { it.id.value in setOf("sleeve", "sleeve_r") }
        assertEquals(2, sleeves.size)
        val widths = sleeves.map { it.cutLine.vertices.width() }
        assertEquals(widths[0], widths[1], 0.001)
        for (width in widths) {
            near(row, "mirrored sleeve width (exact)", width, row.exactSleeveWidth)
            near(row, "mirrored sleeve width (displayed)", width, row.sleeveWidth, toleranceMm = 25.0)
        }
    }

    @Test
    fun bindingUsesOnlyNominalNeckAndLeavesOtherPiecesUnchanged() {
        val order = REFERENCE[1].order()
        val bundled = TemplateDrafter.bundledPlainDartedBlouse()
        for (mode in CurveMode.entries) {
            val base = order.copy(options = order.options.copy(curveMode = mode))
            val optedIn = base.withBinding()
            val original = assertIs<DraftResult.Drafted>(bundled.draft(base))
            val changed = assertIs<DraftResult.Drafted>(bundled.draft(optedIn))
            val binding = changed.pieces.single { it.id.value == "binding" }
            assertEquals(original, changed.copy(pieces = changed.pieces - binding))
            assertEquals(38.1, binding.cutLine.vertices.width())
            assertEquals(binding.seamLine, binding.cutLine)
            assertEquals(Axis.Y, binding.grain)
            assertEquals(Turn.entries.toSet(), binding.turns)
            assertEquals(null, binding.foldEdge)
            assertEquals(null, binding.mirrorOf)
            assertTrue(binding.cutLine.vertices.winding() > 0)
            // Architecture 05 §§3.1/3.3: same marked neck in both modes, even when the solver uses chords.
            // The orthogonal control legs total 5 + 7 in front and 5 + 5.5 in back; double each and add 1 in.
            assertEquals(1168.4, binding.cutLine.vertices.height())
            val wider = EdgeAllowances(order.allowances.byClass + (AllowanceClass.NECK to inch(0.5)))
            val withAllowance = assertIs<DraftResult.Drafted>(bundled.draft(optedIn.copy(allowances = wider)))
            assertEquals(binding, withAllowance.pieces.single { it.id.value == "binding" })
        }
    }

    @Test
    fun oversizedBindingRefusesBothCurveModesWithoutAffectingOptOut() {
        val bundled = TemplateDrafter.bundledPlainDartedBlouse()
        val order = REFERENCE[2].order()
        for (mode in CurveMode.entries) {
            val deep = order.copy(
                options = order.options.copy(curveMode = mode),
                measurements = order.measurements + mapOf("SH" to inch(18.0), "FND" to inch(10.0), "BND" to inch(10.0)),
            )
            assertIs<DraftResult.Drafted>(bundled.draft(deep))
            val invalid = assertIs<DraftResult.Invalid>(bundled.draft(deep.withBinding()))
            assertEquals(listOf("binding"), invalid.errors.map { it.field })

            val narrower = deep.copy(measurements = deep.measurements + ("FND" to inch(5.0)))
            val result = assertIs<DraftResult.Drafted>(bundled.draft(narrower.withBinding()))
            val binding = result.pieces.single { it.id.value == "binding" }
            assertEquals(38.1, binding.cutLine.vertices.width())
            assertEquals(1498.6, binding.cutLine.vertices.height())
        }
    }

    @Test
    fun bindingLeavesCustomAndUnsupportedOptionsInvalid() {
        val order = REFERENCE[1].order().withBinding()
        val bundled = TemplateDrafter.bundledPlainDartedBlouse()
        fun fields(result: DraftResult) = assertIs<DraftResult.Invalid>(result).errors.map { it.field }.toSet()
        assertEquals(setOf("optionalPieces"), fields(drafter().draft(order)))
        val unknown = order.copy(options = order.options.copy(optionalPieces = setOf("binding", "unknown")))
        assertEquals(setOf("optionalPieces"), fields(bundled.draft(unknown)))
        val piping = order.copy(options = order.options.copy(borderEdges = setOf(BorderChoice("neck_piping"))))
        assertEquals(setOf("borderEdges"), fields(bundled.draft(piping)))
        assertTrue("FND" in fields(bundled.draft(order.copy(measurements = order.measurements - "FND"))))
    }

    private fun Order.withBinding() = copy(options = options.copy(optionalPieces = setOf("binding")))

    @Test
    fun sleeveAndBorderVariantsAndOptionalPattiChangeOnlyRelevantPieces() {
        val order = REFERENCE[1].order()
        val original = draft(order).associateBy { it.id }
        val changed = draft(
            order.copy(
                options = order.options.copy(
                    sleeveLength = inch(7.0),
                    borderEdges = setOf(BorderChoice("sleeve_hem")),
                    optionalPieces = setOf("patti"),
                ),
            ),
        )
        val patti = changed.filterNot { it.id in original }
        assertEquals(4, patti.size)
        assertEquals(4, patti.map { it.id }.toSet().size)
        for (piece in patti) {
            assertEquals(63.5, piece.cutLine.vertices.width(), 0.001)
            assertEquals(215.9, piece.cutLine.vertices.height(), 0.001)
        }
        for (piece in changed.filter { it.id in original }) {
            val old = original.getValue(piece.id)
            if (piece.id.value in setOf("sleeve", "sleeve_r")) {
                assertEquals(Turn.entries.toSet(), piece.turns)
                assertTrue(piece.borderEdges.any { it.pieceId == piece.id && it.edgeId == "hem" })
                assertEquals(25.4, old.seamLine.vertices.height() - piece.seamLine.vertices.height(), 0.001)
                assertTrue(old.seamLine.vertices != piece.seamLine.vertices)
            } else {
                assertEquals(old, piece)
            }
        }
    }

    @Test
    fun invalidInputsAreReportedByFieldRatherThanDrafted() {
        val order = REFERENCE[1].order()
        val missing = order.copy(measurements = order.measurements - "B" + ("W" to Mm(Double.NaN)))
        assertTrue(invalid(missing).containsAll(setOf("B", "W")))
        assertTrue("SL" in invalid(order.copy(options = order.options.copy(sleeveLength = inch(3.0)))))
        val binding = order.copy(options = order.options.copy(optionalPieces = setOf("binding")))
        assertTrue("optionalPieces" in invalid(binding))
        assertTrue("templateId" in invalid(order.copy(templateId = "unknown")))
    }

    @Test
    fun emptyAllowancesReportAllRequiredClasses() {
        val order = REFERENCE[1].order().copy(allowances = EdgeAllowances(emptyMap()))
        assertEquals(
            setOf("allowances.SIDE", "allowances.SHOULDER", "allowances.ARMHOLE", "allowances.NECK", "allowances.HEM"),
            invalid(order),
        )
    }

    @Test
    fun missingAllowanceIsNotTreatedAsExplicitZero() {
        val original = REFERENCE[1].order()
        val withoutSide = original.allowances.byClass - AllowanceClass.SIDE
        assertEquals(setOf("allowances.SIDE"), invalid(original.copy(allowances = EdgeAllowances(withoutSide))))
        draft(original.copy(allowances = EdgeAllowances(withoutSide + (AllowanceClass.SIDE to Mm(0.0)))))
    }

    @Test
    fun inactiveOptionalPieceDoesNotRequireItsAllowanceClass() {
        val source = templateSource().replace("\"class\": \"NONE\"", "\"class\": \"JOIN\"")
        val drafter = drafter(source)
        val order = REFERENCE[1].order()
        assertIs<DraftResult.Drafted>(drafter.draft(order))
        val active = order.copy(options = order.options.copy(optionalPieces = setOf("patti")))
        val result = assertIs<DraftResult.Invalid>(drafter.draft(active))
        assertEquals(listOf("allowances.JOIN"), result.errors.map { it.field })
    }

    @Test
    fun selectedStandardShopProfileUsesDocumentedDefaultsButNeverOverwritesAnOrder() {
        val expected = mapOf(
            AllowanceClass.SIDE to inch(1.5), AllowanceClass.SHOULDER to inch(1.0),
            AllowanceClass.ARMHOLE to inch(0.5), AllowanceClass.NECK to inch(0.5),
            AllowanceClass.HEM to inch(1.5), AllowanceClass.JOIN to inch(0.5),
        )
        for (row in REFERENCE) {
            val original = row.order()
            val empty = original.copy(allowances = EdgeAllowances(emptyMap()))
            val resolved = ShopAllowanceProfile.standard().applyTo(empty)
            assertEquals(
                expected,
                resolved.allowances.byClass.filterKeys {
                    it !in
                        setOf(AllowanceClass.FOLD, AllowanceClass.NONE)
                },
            )
            assertEquals(draft(empty.copy(allowances = EdgeAllowances(expected))), draft(resolved))
            assertEquals(draft(original), draft(ShopAllowanceProfile.standard().applyTo(original)))
            assertEquals(emptyMap(), empty.allowances.byClass)
        }
    }

    @Test
    fun aCustomShopProfileDoesNotInheritStandardValuesOrRepairExplicitErrors() {
        val order = REFERENCE[1].order()
        val base = order.allowances.byClass - setOf(AllowanceClass.SIDE, AllowanceClass.HEM)
        val profile = ShopAllowanceProfile.custom(EdgeAllowances(mapOf(AllowanceClass.SIDE to inch(2.0))))
        val partial = order.copy(allowances = EdgeAllowances(base))
        assertEquals(setOf("allowances.HEM"), invalid(profile.applyTo(partial)))
        val zero = partial.copy(allowances = EdgeAllowances(base + (AllowanceClass.SIDE to Mm(0.0))))
        assertEquals(Mm(0.0), profile.applyTo(zero).allowances.byClass[AllowanceClass.SIDE])
        val bad = order.copy(allowances = EdgeAllowances(order.allowances.byClass + (AllowanceClass.SIDE to Mm(-1.0))))
        assertEquals(setOf("allowances"), invalid(ShopAllowanceProfile.standard().applyTo(bad)))
    }

    @Test
    fun boxedCutIsExactBoundsAndKeepsFoldPairAndCopiesInBothCurveModes() {
        val bundled = TemplateDrafter.bundledPlainDartedBlouse()
        for (row in REFERENCE) {
            for (mode in CurveMode.entries) {
                val order = row.order().let {
                    it.copy(options = it.options.copy(curveMode = mode, optionalPieces = setOf("patti", "binding")))
                }
                val shaped = assertIs<DraftResult.Drafted>(bundled.draft(order)).pieces.associateBy { it.id }
                val boxed = assertIs<DraftResult.Drafted>(bundled.draft(order.boxed()))
                assertEquals(shaped.keys, boxed.pieces.map { it.id }.toSet())
                for (part in boxed.pieces) {
                    val original = shaped.getValue(part.id)
                    val cut = original.cutLine.vertices
                    val left = cut.minBy { it.x.value }.x
                    val right = cut.maxBy { it.x.value }.x
                    val top = cut.minBy { it.y.value }.y
                    val bottom = cut.maxBy { it.y.value }.y
                    val corners =
                        listOf(PointMm(left, top), PointMm(right, top), PointMm(right, bottom), PointMm(left, bottom))
                    assertEquals(corners, part.cutLine.vertices)
                    assertEquals(part.cutLine, part.seamLine)
                    assertEquals(corners, part.draftPoints.map { it.at })
                    assertTrue(part.draftPoints.all { it.textKey == "mark.corner" && it.edges.size == 2 })
                    assertEquals(original.grain, part.grain)
                    assertEquals(original.turns, part.turns)
                    assertEquals(original.matchGroup, part.matchGroup)
                    assertEquals(original.mirrorOf, part.mirrorOf)
                    assertEquals(original.foldEdge, part.foldEdge)
                    part.foldEdge?.let { fold ->
                        assertEquals(
                            listOf(Mm(0.0), Mm(0.0)),
                            part.draftPoints.filter {
                                fold.edgeId in it.edges
                            }.map { it.at.x },
                        )
                    }
                }
                assertTrue(boxed.warnings.any { it.message.textKey == "draft.box_border_unavailable" })
            }
        }
    }

    @Test
    fun boxRetainsBorderOnlyWhenOriginalOffsetEdgeMakesAnExactBoxSide() {
        val custom = boxPanel(
            """"points":{"TL":[0,0],"TR":[4,0],"BR":[4,6],"BL":[0,6]},"edges":[
                {"id":"top","from":"TL","to":"TR","shape":"line","class":"NONE"},
                {"id":"right","from":"TR","to":"BR","shape":"line","class":"NONE"},
                {"id":"bottom","from":"BR","to":"BL","shape":"line","class":"HEM"},
                {"id":"left","from":"BL","to":"TL","shape":"line","class":"NONE"}]""",
            "bottom",
        )
        val order = REFERENCE[1].order().boxed("panel_bottom")
        val result = assertIs<DraftResult.Drafted>(custom.draft(order))
        for (piece in result.pieces) {
            val border = piece.borderEdges.single()
            assertEquals(piece.id, border.pieceId)
            assertEquals("bottom", border.edgeId)
            val ends = piece.draftPoints.filter { border.edgeId in it.edges }.map { it.at }
            assertEquals(setOf(PointMm(Mm(0.0), Mm(190.5)), PointMm(Mm(101.6), Mm(190.5))), ends.toSet())
            assertEquals(Axis.X, piece.grain)
            assertEquals(setOf(Turn.DEG_90), piece.turns)
            assertEquals("motif", piece.matchGroup)
        }
    }

    @Test
    fun boxRefusesRequestedObliqueCurvedOrTooShortBorderAndAllowedJoin() {
        val order = REFERENCE[1].order()
        val sleeve = assertIs<DraftResult.Invalid>(drafter().draft(order.boxed("sleeve_hem")))
        assertEquals(listOf("borderEdges"), sleeve.errors.map { it.field })
        val sloped = boxPanel(
            """"points":{"TL":[0,0],"TR":[4,1],"BR":[4,6],"BL":[0,6]},"edges":[
                {"id":"top","from":"TL","to":"TR","shape":"line","class":"NONE"},
                {"id":"right","from":"TR","to":"BR","shape":"line","class":"NONE"},
                {"id":"bottom","from":"BR","to":"BL","shape":"line","class":"NONE"},
                {"id":"left","from":"BL","to":"TL","shape":"line","class":"NONE"}]""",
            "top",
        )
        assertEquals(
            listOf("borderEdges"),
            assertIs<DraftResult.Invalid>(sloped.draft(order.boxed("panel_top"))).errors.map {
                it.field
            },
        )
        val curved = boxPanel(
            """"points":{"TL":[0,0],"TR":[4,0],"BR":[4,6],"BL":[0,6]},"edges":[
                {"id":"top","from":"TL","to":"TR","shape":{"concave":[2,1]},"class":"NONE"},
                {"id":"right","from":"TR","to":"BR","shape":"line","class":"NONE"},
                {"id":"bottom","from":"BR","to":"BL","shape":"line","class":"NONE"},
                {"id":"left","from":"BL","to":"TL","shape":"line","class":"NONE"}]""",
            "top",
        )
        assertEquals(
            listOf("borderEdges"),
            assertIs<DraftResult.Invalid>(curved.draft(order.boxed("panel_top"))).errors.map {
                it.field
            },
        )
        val joined = order.boxed().let { it.copy(options = it.options.copy(allowedJoins = setOf(JoinId("splice")))) }
        assertEquals(
            listOf("allowedJoins"),
            assertIs<DraftResult.Invalid>(sloped.draft(joined)).errors.map {
                it.field
            },
        )
    }

    private fun boxPanel(outline: String, border: String): TemplateDrafter = drafter(
        """{"template":"blouse.plain_darted","version":1,"units":"inch","measurements":{},
            "pieces":{"panel":{"name":"panel","grain":"weft","turns":[90],"pair_of":"twin",
                "match_group":"motif","border_capable":["$border"],$outline}},
            "joins":{"splice":{"worn":"splice","split":{"parallel":{"edges":{"panel":"bottom"},"offsets":[1],"side":"inside"}}}},
            "variants":{"border":["panel_$border"],"fold_schemes":["lengthwise"]}}""",
    )

    private fun Order.boxed(vararg choices: String) = copy(
        options = options.copy(boxMode = true, borderEdges = choices.map(::BorderChoice).toSet()),
    )

    @Test
    fun drawnModeUsesCustomConcaveGeometryInsteadOfTheEnvelopeChord() {
        val source = templateSource().replace(
            "\"neckX\",\n              \"BND\"", "\"neckX/2\",\n              \"BND\"",
        )
        val order = REFERENCE[1].order()
        val envelope = draft(order).first()
        val custom = drafter(source)
        assertEquals(envelope, assertIs<DraftResult.Drafted>(custom.draft(order)).pieces.first())
        val drawn = assertIs<DraftResult.Drafted>(custom.draft(order.drawn())).pieces.first()
        assertTrue(drawn.seamLine.vertices.winding() < envelope.seamLine.vertices.winding())
        val samples = drawn.draftPoints.filter { it.edges == setOf("neck") }
        assertTrue(samples.size > 2)
        assertTrue(samples.zipWithNext().all { (a, b) -> a.at.x.value < b.at.x.value })
        assertTrue(
            samples.all {
                abs(it.at.y.value - 139.7 * (1 - (it.at.x.value / 127.0).let { t -> t * t })) < 0.003
            },
        )
        // At t=1/2, a quadratic with the changed control is halfway across, not three-quarters.
        assertTrue(samples.any { abs(it.at.x.value - 63.5) < 0.002 && abs(it.at.y.value - 104.775) < 0.002 })
        assertTrue(drawn.cutLine.vertices.all { it.x.value >= 0.0 })
        val neck = drawn.seamLine.vertices.takeWhile { it != drawn.point("NP") } + drawn.point("NP")
        for (i in 0..1_000) {
            val t = i / 1_000.0
            val x = 127.0 * t
            val y = 139.7 * (1 - t * t)
            val (a, b) = neck.zipWithNext().first { (a, b) -> x in a.x.value..b.x.value }
            val dx = b.x.value - a.x.value
            val dy = b.y.value - a.y.value
            val inward = (dx * (y - a.y.value) - dy * (x - a.x.value)) / hypot(dx, dy)
            assertTrue(inward in -1e-9..0.5, "neck chord deviation $inward mm at x=$x")
        }
    }

    @Test
    fun drawnReferenceOrdersKeepTheirCutHeightsAndFoldEdges() {
        for (row in REFERENCE) {
            val pieces = draft(row.order().drawn()).associateBy { it.id.value }
            for ((id, height) in listOf(
                "back" to row.backHeight, "front" to row.frontHeight,
                "sleeve" to row.sleeveHeight, "sleeve_r" to row.sleeveHeight,
            )) {
                val piece = pieces.getValue(id)
                near(row, "$id drawn height", piece.cutLine.vertices.height(), height)
                assertTrue(piece.seamLine.vertices.winding() > 0)
                assertTrue(piece.cutLine.vertices.winding() > 0)
                if (piece.foldEdge != null) assertEquals(0.0, piece.cutLine.vertices.minOf { it.x.value })
            }
        }
    }

    @Test
    fun drawnCapContainsTheQuadraticsAndKeepsPeakAndEdgeAssociations() {
        val order = REFERENCE[1].order()
        val drawn = draft(order.drawn()).associateBy { it.id.value }
        val sleeve = drawn.getValue("sleeve")
        val peak = sleeve.draftPoints.single { it.id == "CT" }
        assertEquals(PointMm(Mm(177.8), Mm(0.0)), peak.at)
        assertEquals(setOf("cap"), peak.edges)
        val vertices = sleeve.seamLine.vertices
        assertTrue(vertices.size > 10)
        assertTrue(vertices.winding() < draft(order).first { it.id == sleeve.id }.seamLine.vertices.winding())
        assertEquals(-0.5, vertices.minOf { it.y.value })
        val cap = vertices.takeWhile { it != sleeve.point("UR") } + sleeve.point("UR")
        val peakIndex = cap.indexOf(PointMm(peak.at.x, Mm(-0.5)))
        assertTrue(peakIndex in 1 until cap.lastIndex)
        for (neighbor in listOf(cap[peakIndex - 1], cap[peakIndex + 1])) {
            assertTrue(abs((neighbor.y.value + 0.5) / (neighbor.x.value - peak.at.x.value)) < 0.03)
        }
        for (i in 0..1_000) {
            val t = i / 1_000.0
            val x = 177.8 * t * t
            val y = 101.6 * (1 - t) * (1 - t)
            for (at in listOf(x, 355.6 - x)) {
                val top = cap.zipWithNext().filter { (a, b) -> a.x.value <= at && at <= b.x.value }
                    .minOf { (a, b) ->
                        if (a.x == b.x) {
                            minOf(a.y.value, b.y.value)
                        } else {
                            a.y.value + (b.y.value - a.y.value) * (at - a.x.value) / (b.x.value - a.x.value)
                        }
                    }
                assertTrue(top <= y + 1e-9, "cap clips the quadratic at x=$at: $top > $y")
                assertTrue(top >= y - 1.0, "cap overhang exceeds 1 mm at x=$at")
            }
        }
        assertEquals(vertices.size, vertices.toSet().size)
        assertTrue(vertices.winding() > 0)
        assertEquals(vertices.toSet(), drawn.getValue("sleeve_r").seamLine.vertices.toSet())
    }

    @Test
    fun bundledEnvelopeUsesTheSameNominalMarksAsDrawnWithoutChangingSolverGeometry() {
        val bundled = TemplateDrafter.bundledPlainDartedBlouse()
        for (row in REFERENCE) {
            val order = row.order()
            val envelope = assertIs<DraftResult.Drafted>(bundled.draft(order)).pieces.associateBy { it.id }
            val drawn = assertIs<DraftResult.Drafted>(bundled.draft(order.drawn())).pieces.associateBy { it.id }
            val baseline = draft(order).associateBy { it.id }
            assertEquals(baseline.keys, envelope.keys)
            assertEquals(drawn.keys, envelope.keys)
            for (piece in envelope.values) {
                val other = drawn.getValue(piece.id)
                val original = baseline.getValue(piece.id)
                val label = "${row.size} ${piece.id.value}"
                assertEquals(original, piece.copy(draftPoints = original.draftPoints), "$label envelope geometry")
                assertTrue(piece.seamLine.vertices.size < other.seamLine.vertices.size, label)
                assertEquals(piece.draftPoints.size, piece.draftPoints.map { it.id }.toSet().size, label)
                val edges = if (piece.foldEdge == null) listOf("cap") else listOf("neck", "armhole")
                for (edge in edges) {
                    assertTrue(piece.draftPoints.count { it.edges == setOf(edge) } > 2, "$label $edge samples")
                }
                assertEquals(other.draftPoints, piece.draftPoints, "$label nominal marks")
                for (mark in original.draftPoints) {
                    assertEquals(mark, piece.draftPoints.single { it.id == mark.id }, "$label ${mark.id}")
                }
                val source = piece.mirrorOf?.let(envelope::getValue) ?: continue
                for ((left, right) in source.draftPoints.zip(piece.draftPoints)) {
                    assertEquals(left.copy(at = right.at), right, label)
                    assertEquals(left.at.y, right.at.y, label)
                    assertEquals(source.seamLine.vertices.width(), left.at.x.value + right.at.x.value, 0.001, label)
                }
            }
        }
    }

    @Test
    fun bundledArmholeRoundedToVerticalHasNoSpuriousCurveMarks() {
        val base = REFERENCE[1].order()
        val order = base.copy(measurements = base.measurements + ("SH" to inch(17.999999)))
        val bundled = TemplateDrafter.bundledPlainDartedBlouse()
        for (input in listOf(order, order.drawn())) {
            val result = assertIs<DraftResult.Drafted>(bundled.draft(input))
            for (body in result.pieces.filter { it.foldEdge != null }) {
                assertEquals(body.point("SP").x, body.point("CP").x)
                assertEquals(listOf("SP", "CP"), body.draftPoints.filter { "armhole" in it.edges }.map { it.id })
            }
        }
    }

    @Test
    fun drawnCapMarksFollowTheNominalQuadraticsWithoutSolverPaddingOrClosures() {
        val order = REFERENCE[1].order()
        val sleeves = draft(order.drawn()).filter { it.id.value in setOf("sleeve", "sleeve_r") }
        assertEquals(2, sleeves.size)
        for (sleeve in sleeves) {
            val cap = sleeve.draftPoints.filter { "cap" in it.edges }
            assertEquals("UL", cap.first().id)
            assertEquals("UR", cap.last().id)
            assertEquals(setOf(0.0, 355.6), setOf(cap.first().at.x.value, cap.last().at.x.value))
            assertEquals(Mm(101.6), cap.first().at.y)
            assertEquals(Mm(101.6), cap.last().at.y)
            assertTrue(cap.first().edges.size == 2 && cap.last().edges.size == 2)
            assertTrue(cap.size > 10)
            val direction = if (sleeve.mirrorOf == null) 1 else -1
            assertTrue(cap.zipWithNext().all { (a, b) -> direction * (b.at.x.value - a.at.x.value) > 0 })
            assertEquals("CT", cap.single { it.at.x == Mm(177.8) }.id)
            for (mark in cap.drop(1).dropLast(1)) {
                assertEquals(setOf("cap"), mark.edges)
                val x = minOf(mark.at.x.value, 355.6 - mark.at.x.value)
                fun yAt(at: Double): Double {
                    val t = sqrt(at.coerceIn(0.0, 177.8) / 177.8)
                    return 101.6 * (1 - t) * (1 - t)
                }
                // At the vertical tangent, rounding X can change the reconstructed Y by more than 1 µm.
                assertTrue(mark.at.y.value + 0.000501 >= yAt(x + 0.000501))
                assertTrue(mark.at.y.value - 0.000501 <= yAt(x - 0.000501))
                assertTrue(mark.at !in sleeve.seamLine.vertices)
            }
        }
    }

    @Test
    fun loadedPointIdsCannotCollideWithGeneratedDrawnMarks() {
        val source = templateSource().replace("\"UL\": [", "\"curve.cap.0\": [1, 1], \"UL\": [")
        val result = assertIs<DraftResult.Drafted>(drafter(source).draft(REFERENCE[1].order().drawn()))
        val points = result.pieces.single { it.id.value == "sleeve" }.draftPoints
        assertEquals(PointMm(Mm(25.4), Mm(25.4)), points.single { it.id == "curve.cap.0" }.at)
        assertEquals(points.size, points.map { it.id }.toSet().size)
    }

    @Test
    fun drawnRetainsPerEdgeAllowances() {
        val order = REFERENCE[1].order().drawn()
        val sleeve = draft(order).first { it.id.value == "sleeve" }
        fun PointMm.um() = PointUm(Um((x.value * 1000).roundToLong()), Um((y.value * 1000).roundToLong()))
        val seam = sleeve.seamLine.vertices
        val underarmIndex = seam.indexOf(sleeve.point("UR"))
        assertTrue(underarmIndex > 5)
        val region = PolygonRegionUm(PolygonUm(seam.map { it.um() }))
        val widths = List(seam.size) { Um(if (it < underarmIndex) 12_700 else 38_100) }
        val expected = assertIs<OffsetResult.Offset>(region.offsetEdges(widths)).regions.single()
        assertEquals(expected.outer.vertices.toSet(), sleeve.cutLine.vertices.map { it.um() }.toSet())
    }

    @Test
    fun unsupportedDrawnCapIsRejectedEvenWhenTheLoadedTemplateDeclaresDrawn() {
        val source = templateSource().replace("\"curve_mode\": \"envelope\"", "\"curve_mode\": \"drawn\"")
            .replace("\"convex\": [", "\"convex\": [[1, 1],")
        val result = assertIs<DraftResult.Invalid>(drafter(source).draft(REFERENCE[1].order().drawn()))
        assertEquals(listOf("sleeve"), result.errors.map { it.field })
    }

    @Test
    fun outwardControlCannotPassAsAnInwardDrawnScoop() {
        val source = templateSource().replace("\"neckX\",\n              \"BND\"", "0,\n              0")
        val drafter = drafter(source)
        val order = REFERENCE[1].order()
        assertIs<DraftResult.Drafted>(drafter.draft(order))
        val result = assertIs<DraftResult.Invalid>(drafter.draft(order.drawn()))
        assertEquals(listOf("back"), result.errors.map { it.field })
    }

    @Test
    fun frontWaistDartUsesExactIntakeTransitionsInBothInputUnits() {
        val bundled = TemplateDrafter.bundledPlainDartedBlouse()
        val units = listOf<(Double) -> Mm>(::inch, { Mm(it * 2.54 * 10) })
        val cases = listOf(
            40.0 to 1.0, 32.000001 to 1.0, 32.0 to 1.0, 31.999999 to 2.0,
            30.000001 to 2.0, 30.0 to 2.0, 29.999999 to 3.0, 22.0 to 3.0,
        )
        for (toMm in units) {
            for ((waist, intake) in cases) {
                val order = REFERENCE[1].order()
                val measured = order.copy(
                    measurements =
                    order.measurements + mapOf("B" to toMm(36.0), "W" to toMm(waist)),
                )
                for (input in listOf(measured, measured.drawn())) {
                    val front = assertIs<DraftResult.Drafted>(bundled.draft(input)).pieces.single {
                        it.id.value ==
                            "front"
                    }
                    val original = draft(input).single { it.id.value == "front" }
                    val nominal = draft(input.drawn()).single { it.id.value == "front" }.draftPoints
                    val marks = front.draftPoints.filter { it.textKey.startsWith("mark.dart") }
                    assertEquals(
                        original.copy(draftPoints = nominal),
                        front.copy(draftPoints = front.draftPoints - marks.toSet()),
                    )
                    assertEquals(3, marks.size, "waist $waist, ${input.options.curveMode}")
                    val (left, centre, right) = marks.sortedBy { it.at.x.value }
                    assertEquals("mark.dart_centre", centre.textKey)
                    assertEquals("mark.dart_intake", left.textKey)
                    assertEquals("mark.dart_intake", right.textKey)
                    assertEquals(95.25, centre.at.x.value, 0.001)
                    assertEquals(intake * 25.4, right.at.x.value - left.at.x.value, 0.001)
                    assertEquals(centre.at.x.value, (left.at.x.value + right.at.x.value) / 2, 0.001)
                    for (mark in marks) {
                        assertEquals(setOf("hem"), mark.edges)
                        assertEquals(front.point("CFW").y, mark.at.y)
                        assertTrue(mark.at.x.value > 0 && mark.at.x.value < front.point("WP").x.value)
                        assertTrue(mark.at !in front.seamLine.vertices)
                    }
                }
            }
        }
    }

    @Test
    fun frontWaistDartKeepsInclusiveIntakeWhenUnitConversionMovesTheDifferenceUp() {
        val bundled = TemplateDrafter.bundledPlainDartedBlouse()
        val cases = listOf(
            Triple(Mm(30.01 * 2.54 * 10), Mm(26.01 * 2.54 * 10), 25.4),
            Triple(inch(30.0), inch(24.0), 50.8),
        )
        for ((bust, waist, intakeMm) in cases) {
            val order = REFERENCE[1].order()
            val input = order.copy(measurements = order.measurements + mapOf("B" to bust, "W" to waist))
            val front = assertIs<DraftResult.Drafted>(bundled.draft(input)).pieces.single { it.id.value == "front" }
            val (left, right) = front.draftPoints.filter { it.textKey == "mark.dart_intake" }.sortedBy { it.at.x.value }
            assertEquals(intakeMm, right.at.x.value - left.at.x.value, 0.001)
        }
    }

    @Test
    fun frontWaistDartOmittedOutsideSourcedBustBands() {
        val bundled = TemplateDrafter.bundledPlainDartedBlouse()
        for (bust in listOf(Mm(711.2), inch(29.999999), inch(45.0), Mm(1219.2))) {
            val order = REFERENCE[1].order()
            val input = order.copy(measurements = order.measurements + mapOf("B" to bust, "SH" to inch(13.0)))
            val result = assertIs<DraftResult.Drafted>(bundled.draft(input))
            assertTrue(result.warnings.any { it.field == "B" && it.message.textKey == "draft.no_apex" })
            val front = result.pieces.single { it.id.value == "front" }
            assertTrue(front.draftPoints.none { it.textKey.startsWith("mark.dart") })
        }
    }

    @Test
    fun frontWaistDartCentreFollowsEachSourcedBustBand() {
        val bundled = TemplateDrafter.bundledPlainDartedBlouse()
        val cases = listOf(
            30.0 to 3.25, 32.999999 to 3.25, 33.0 to 3.5, 36.0 to 3.75, 39.0 to 4.0, 42.0 to 4.25,
            44.999999 to 4.25,
        )
        for ((bust, offset) in cases) {
            val order = REFERENCE[1].order()
            val input = order.copy(measurements = order.measurements + mapOf("B" to inch(bust), "W" to inch(22.0)))
            val front = assertIs<DraftResult.Drafted>(bundled.draft(input)).pieces.single { it.id.value == "front" }
            assertEquals(offset * 25.4, front.draftPoints.single { it.textKey == "mark.dart_centre" }.at.x.value, 0.001)
        }
    }

    @Test
    fun frontWaistDartDoesNotLabelAnUnusableHem() {
        val source = templateSource()
        val order = REFERENCE[1].order()
        for (modified in listOf(
            source.replace(
                "\"CFW\": [\n          0,\n          \"frontL\"",
                "\"CFW\": [\n          0,\n          \"frontL-1\"",
            ),
            source.replace(
                "\"WP\": [\n          \"waistX\",\n          \"frontL\"",
                "\"WP\": [\n          4,\n          \"frontL\"",
            ),
        )) {
            assertTrue(modified != source)
            val template = assertIs<TemplateLoadResult.Loaded>(TemplateLoader.load(modified)).template
            val spec = template.pieces.getValue("front")
            val result = assertIs<DraftResult.Drafted>(drafter(modified).draft(order))
            val front = result.pieces.single { it.id.value == "front" }
            val points = front.draftPoints.associate { mark ->
                mark.id to
                    PointUm(Um((mark.at.x.value * 1000).roundToLong()), Um((mark.at.y.value * 1000).roundToLong()))
            }
            assertEquals(null, frontWaistDartMarks(spec, points, order.measurements))
        }
    }

    private fun Order.drawn() = copy(options = options.copy(curveMode = CurveMode.DRAWN))

    private fun draft(order: Order): List<Piece> {
        val result = drafter().draft(order)
        return assertIs<DraftResult.Drafted>(result, result.toString()).pieces
    }

    private fun invalid(order: Order): Set<String> =
        assertIs<DraftResult.Invalid>(drafter().draft(order)).errors.map { it.field }.toSet()

    private fun templateSource(): String =
        assertNotNull(javaClass.getResource("/templates/blouse.plain_darted.v1.json")).readText()

    private fun drafter(source: String = templateSource()): TemplateDrafter {
        val template = assertIs<TemplateLoadResult.Loaded>(TemplateLoader.load(source)).template
        return TemplateDrafter(template)
    }

    private fun Piece.point(id: String): PointMm = draftPoints.single { it.id == id }.at

    private fun List<PointMm>.width(): Double = maxOf { it.x.value } - minOf { it.x.value }

    private fun List<PointMm>.height(): Double = maxOf { it.y.value } - minOf { it.y.value }

    private fun List<PointMm>.winding(): Double = indices.sumOf { index ->
        val a = this[index]
        val b = this[(index + 1) % size]
        a.x.value * b.y.value - a.y.value * b.x.value
    }

    private fun near(
        row: Reference,
        dimension: String,
        actualMm: Double,
        expectedInches: Double,
        toleranceMm: Double = 5.0,
    ) {
        val expectedMm = inch(expectedInches).value
        assertTrue(
            abs(actualMm - expectedMm) <= toleranceMm,
            "${row.size} $dimension: $actualMm mm, expected $expectedMm ± $toleranceMm mm",
        )
    }

    private data class Reference(
        val size: String,
        val bust: Double,
        val waist: Double,
        val shoulder: Double,
        val length: Double,
        val sleeve: Double,
        val round: Double,
        val bodyWidth: Double,
        val backHeight: Double,
        val frontHeight: Double,
        val sleeveWidth: Double,
        val sleeveHeight: Double,
        val armhole: Double,
        val cap: Double,
        val exactSleeveWidth: Double,
        val exactArmhole: Double,
    ) {
        fun order(): Order = Order(
            "blouse.plain_darted",
            mapOf(
                "B" to bust, "W" to waist, "SH" to shoulder, "BL" to length,
                "SL" to sleeve, "SG" to round, "FND" to 7.0, "BND" to 5.5,
            ).mapValues { inch(it.value) },
            OrderOptions(
                inch(sleeve), emptyList(), emptySet(), emptySet(), setOf(FoldScheme.LENGTHWISE),
                false, CurveMode.ENVELOPE, emptySet(), emptyList(),
            ),
            EdgeAllowances(
                mapOf(
                    AllowanceClass.SIDE to inch(1.5), AllowanceClass.HEM to inch(1.5),
                    AllowanceClass.SHOULDER to inch(0.5), AllowanceClass.ARMHOLE to inch(0.5),
                    AllowanceClass.NECK to inch(0.25),
                ),
            ),
            emptySet(),
        )
    }

    private companion object {
        fun inch(value: Double) = Mm(value * 25.4)

        // Architecture 05 §5.1, corrected rows. These are spec examples, not physical measurements.
        // Keep the exact rational values independent of the evaluator and the printed decimal rows.
        val REFERENCE = listOf(
            Reference(
                "S", 32.0, 26.0, 13.0, 13.5, 7.0, 10.0, 10.0, 15.5, 17.0, 15.7, 9.0, 5.83, 3.5,
                exactSleeveWidth = 47.0 / 3, exactArmhole = 35.0 / 6,
            ),
            Reference(
                "M", 36.0, 30.0, 14.0, 14.0, 8.0, 11.0, 11.0, 16.0, 17.5, 17.0, 10.0, 6.5, 4.0,
                exactSleeveWidth = 17.0, exactArmhole = 6.5,
            ),
            Reference(
                "L", 40.0, 34.0, 15.0, 14.5, 8.5, 12.5, 12.0, 16.5, 18.0, 18.3, 10.5, 7.17, 4.5,
                exactSleeveWidth = 55.0 / 3, exactArmhole = 43.0 / 6,
            ),
        )
    }
}
