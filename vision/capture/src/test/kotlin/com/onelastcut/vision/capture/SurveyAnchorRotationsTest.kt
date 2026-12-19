package com.onelastcut.vision.capture

import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.TagId
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class SurveyAnchorRotationsTest {
    private val tags = (0..5).map(::TagId)
    private val input = SurveyInput(
        TagPair.entries.filterNot { it.optional }.associateWith { pair ->
            val a = pair.first.value
            val b = pair.second.value
            Mm(hypot((a % 3 - b % 3) * 600.0, (a / 3 - b / 3) * 800.0))
        },
        tags.associateWith { Mm(100.0) },
    )
    private val draft = assertIs<SurveyResult.Solved>(solveSurvey(input))
    private val zeros = tags.map { TagRotation(it, 0.0) }

    private fun still(
        n: Int,
        layout: SurveyResult.Solved = draft,
        exposureId: String = "exposure-$n",
        photoHash: Sha256 = Sha256(n.toString().repeat(64)),
        rotations: List<TagRotation> = zeros,
    ) = AuditedAnchorStill(layout, exposureId, FileRef("stills/$n.jpg"), photoHash, rotations)

    private fun refuse(expected: AnchorRotationRefusal, vararg stills: AuditedAnchorStill) {
        val result = assertIs<AnchorRotationResult.Refused>(aggregateAnchorRotations(draft, stills.toList()))
        assertEquals(expected, result.cause)
    }

    @Test
    fun `median wraps at pi and is per marker independent of report and tag order`() {
        val a = listOf(PI - 0.08, -0.5, 0.3, PI - 0.1, -1.5, -PI + 0.05)
        val b = listOf(-PI + 0.02, 0.1, 0.2, PI - 0.05, 1.5, PI - 0.05)
        val c = listOf(3 * PI, 0.25, 0.1, -PI + 0.05, 0.25, -PI + 0.1)
        val stills = listOf(a, b, c).mapIndexed { i, angles ->
            val rotations = tags.zip(angles, ::TagRotation)
            still(i + 1, rotations = if (i == 1) rotations.reversed() else rotations)
        }
        val expected = tags.zip(listOf(-PI, 0.1, 0.2, PI - 0.05, 0.25, -PI + 0.05)).toMap()
        val centresBefore = draft.centres.toMap()
        for (first in stills.indices) {
            val others = stills.indices.filter { it != first }
            for (rest in listOf(others, others.reversed())) {
                val result = assertIs<AnchorRotationResult.Aggregated>(
                    aggregateAnchorRotations(draft, (listOf(first) + rest).map(stills::get)),
                )
                assertSame(draft, result.layout)
                assertEquals(centresBefore, result.layout.centres)
                assertEquals(expected, result.rotationsRad)
            }
        }
    }

    @Test
    fun `exactly three audited reports are required`() {
        for (count in listOf(0, 1, 2, 4)) {
            refuse(AnchorRotationRefusal.StillCount, *(1..count).map { still(it) }.toTypedArray())
        }
    }

    @Test
    fun `separately solved draft with identical readings does not match`() {
        val other = assertIs<SurveyResult.Solved>(solveSurvey(input))
        assertEquals(draft.centres, other.centres)
        refuse(AnchorRotationRefusal.WrongDraft, still(1), still(2, layout = other), still(3))
    }

    @Test
    fun `both exposure identity and photo metadata must be present and distinct`() {
        refuse(AnchorRotationRefusal.RepeatedStill, still(1), still(2, exposureId = "exposure-1"), still(3))
        refuse(AnchorRotationRefusal.RepeatedStill, still(1), still(2, photoHash = still(1).photoHash), still(3))
        refuse(AnchorRotationRefusal.MissingStillIdentity, still(1), still(2, exposureId = " "), still(3))
        refuse(AnchorRotationRefusal.MissingStillIdentity, still(1), still(2, photoHash = Sha256("")), still(3))
    }

    @Test
    fun `each report needs exactly one rotation for each whitelisted marker`() {
        val unknown = TagRotation(TagId(37), 0.0)
        val short = zeros.dropLast(1)
        for (bad in listOf(short, zeros + zeros.first(), short + zeros.first(), zeros + unknown, short + unknown)) {
            refuse(AnchorRotationRefusal.InvalidTags, still(1), still(2, rotations = bad), still(3))
        }
    }

    @Test
    fun `all angles must be finite`() {
        val tag = tags.last()
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            val rotations = zeros.dropLast(1) + TagRotation(tag, bad)
            refuse(AnchorRotationRefusal.NonFinite(tag), still(1), still(2, rotations = rotations), still(3))
        }
    }

    @Test
    fun `antipodal and spread triples refuse without a unique open semicircle`() {
        val tag = tags.last()
        for (bad in listOf(listOf(0.0, PI, 0.0), listOf(-1.0, PI - 1.0, 0.5), listOf(0.0, 2 * PI / 3, -2 * PI / 3))) {
            val stills = bad.mapIndexed { i, angle ->
                val rotations = zeros.dropLast(1) + TagRotation(tag, angle)
                still(i + 1, rotations = rotations)
            }
            refuse(AnchorRotationRefusal.Ambiguous(tag), *stills.toTypedArray())
        }
    }

    @Test
    fun `identical bearings from different exposures and extreme finite angles are supported`() {
        val big = tags.map { TagRotation(it, Double.MAX_VALUE) }
        val result = assertIs<AnchorRotationResult.Aggregated>(
            aggregateAnchorRotations(draft, (1..3).map { still(it, rotations = big) }),
        )
        val remainder = Double.MAX_VALUE % (2 * PI)
        val expected = if (remainder >= PI) remainder - 2 * PI else remainder
        assertEquals(tags.associateWith { expected }, result.rotationsRad)
    }
}
