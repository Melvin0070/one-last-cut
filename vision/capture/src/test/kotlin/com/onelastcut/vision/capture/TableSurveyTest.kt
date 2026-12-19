package com.onelastcut.vision.capture

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TagId
import com.onelastcut.core.model.Um
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TableSurveyTest {
    // Synthetic, deliberately skewed layout. Distances are derived from known centres.
    private val xy = listOf(0.0 to 0.0, 600.0 to 0.0, 1245.0 to 28.0, -30.0 to 980.0, 630.0 to 1010.0, 1210.0 to 940.0)
    private val bars = (0..5).associate { TagId(it) to Mm(100.0) }
    private val wrong = TagPair.T0_T4

    private fun input(extra: Boolean = false, centres: List<Pair<Double, Double>> = xy) = SurveyInput(
        TagPair.entries.filter { extra || !it.optional }.associateWith { pair ->
            val (ax, ay) = centres[pair.first.value]
            val (bx, by) = centres[pair.second.value]
            Mm(hypot(ax - bx, ay - by))
        },
        bars,
    )

    private fun wrongReading(extra: Boolean): SurveyInput {
        val input = input(extra)
        return input.copy(distances = input.distances + (wrong to Mm(input.distances.getValue(wrong).value + 40)))
    }

    @Test
    fun `wrong diagonal refuses with left group`() {
        val result = assertIs<SurveyResult.Refused>(solveSurvey(wrongReading(false)))
        assertEquals(SurveyGroup.LEFT, assertIs<SurveyCause.InconsistentDistances>(result.cause).group)
        assertEquals(SurveyAction.ReMeasure(SurveyGroup.LEFT), result.action)
    }

    @Test
    fun `ten mm error on first baseline refuses despite passing overall rms`() {
        val input = input()
        val broken = input.copy(distances = input.distances + (TagPair.T0_T1 to Mm(610.0)))
        val result = assertIs<SurveyResult.Refused>(solveSurvey(broken))
        val cause = assertIs<SurveyCause.InconsistentDistances>(result.cause)
        assertTrue(cause.rms.value < 1.0)
        assertEquals(SurveyAction.ReMeasure(SurveyGroup.LEFT), result.action)
    }

    @Test
    fun `exact distances do not excuse necessarily overlapping marker squares`() {
        val centres = listOf(0.0 to 0.0, 10.0 to 0.0, 20.0 to 0.0, 0.0 to 10.0, 10.0 to 10.0, 20.0 to 10.0)
        val result = assertIs<SurveyResult.Refused>(solveSurvey(input(centres = centres)))
        assertEquals(SurveyAction.CheckLayout, result.action)
    }

    @Test
    fun `anchor checks actual square rotations before writing without excluding a feasible draft`() {
        val centres = listOf(0.0 to 0.0, 140.0 to 0.0, 740.0 to 0.0, 0.0 to 800.0, 140.0 to 800.0, 740.0 to 800.0)
        val draft = assertIs<SurveyResult.Solved>(solveSurvey(input(centres = centres)))
        val id = SurveyId("synthetic-table")
        val hash = Sha256("a".repeat(64))
        val aligned = bars.keys.associateWith { 0.0 }
        val overlapping = AcceptedSurveyAnchor(draft, hash, aligned + (TagId(1) to Math.PI / 4))
        assertIs<SurveySave.InvalidAnchor>(
            saveSurvey(id, "Table", 123L, draft, overlapping) {
                error("An overlapping anchor must not write")
            },
        )
        val separated = AcceptedSurveyAnchor(draft, hash, aligned)
        assertIs<SurveySave.Saved>(saveSurvey(id, "Table", 123L, draft, separated) { SurveyWrite.Stored })
    }

    @Test
    fun `good survey sends all positions to storage only after a matching accepted anchor`() {
        val draft = assertIs<SurveyResult.Solved>(solveSurvey(input()))
        var stored: AnchoredSurvey? = null
        val store = SurveyStore { survey ->
            stored = survey
            SurveyWrite.Stored
        }
        val hash = Sha256("a".repeat(64))
        val unrelated = assertIs<SurveyResult.Solved>(solveSurvey(input(extra = true)))
        val id = SurveyId("synthetic-table")
        assertEquals(
            SurveySave.InvalidAnchor,
            saveSurvey(
                id, "Table", 123L, draft,
                AcceptedSurveyAnchor(
                    unrelated, hash,
                    bars.keys.associateWith {
                        0.12
                    },
                ),
                store,
            ),
        )
        assertNull(stored)
        val anchor = AcceptedSurveyAnchor(draft, hash, bars.keys.associateWith { 0.12 })
        val result = assertIs<SurveySave.Saved>(saveSurvey(id, "Table", 123L, draft, anchor, store))
        val record = stored ?: error("Survey was not passed to the store")
        assertEquals(result.record, record)
        assertEquals(id, record.id)
        assertEquals(hash, record.anchor.photoHash)
        assertEquals(input(), record.solution.input)
        assertEquals(bars.keys, record.centres.keys)
        xy.forEachIndexed { tag, (x, y) ->
            assertEquals(PointUm(Um((x * 1000).toLong()), Um((y * 1000).toLong())), record.centres.getValue(TagId(tag)))
        }
        assertTrue(draft.rms.value < 0.0001)
    }

    @Test
    fun `complete extra distances identify a uniquely inconsistent reading without accepting it`() {
        val result = assertIs<SurveyResult.Refused>(solveSurvey(wrongReading(true)))
        assertEquals(SurveyAction.ReMeasureReading(wrong), result.action)
    }

    @Test
    fun `extra readings name a single impossible diagonal even when the full fit fails`() {
        val input = input(extra = true)
        val impossible = input.copy(distances = input.distances + (wrong to Mm(1_000_000.0)))
        val result = assertIs<SurveyResult.Refused>(solveSurvey(impossible))
        assertEquals(SurveyAction.ReMeasureReading(wrong), result.action)
    }

    @Test
    fun `failed full fit does not guess a reading when two distances are impossible`() {
        val input = input(extra = true)
        val impossible = input.copy(
            distances = input.distances + (wrong to Mm(1_000_000.0)) + (TagPair.T1_T5 to Mm(1_000_000.0)),
        )
        val result = assertIs<SurveyResult.Refused>(solveSurvey(impossible))
        assertEquals(SurveyAction.CheckLayout, result.action)
    }

    @Test
    fun `partial extra readings do not silently fall back to the required set`() {
        val complete = input(extra = true)
        val missing = TagPair.T2_T3
        val result =
            assertIs<SurveyResult.Refused>(solveSurvey(complete.copy(distances = complete.distances - missing)))
        assertEquals(SurveyAction.EnterDistance(missing), result.action)
    }

    @Test
    fun `store refusal is never reported as saved`() {
        val draft = assertIs<SurveyResult.Solved>(solveSurvey(input()))
        val anchor = AcceptedSurveyAnchor(draft, Sha256("a".repeat(64)), bars.keys.associateWith { 0.0 })
        val id = SurveyId("synthetic-table")
        assertEquals(SurveySave.DuplicateId, saveSurvey(id, "Table", 123L, draft, anchor) { SurveyWrite.DuplicateId })
        assertEquals(SurveySave.Unavailable, saveSurvey(id, "Table", 123L, draft, anchor) { SurveyWrite.Unavailable })
    }

    @Test
    fun `print scale refusal names the sheet and percentage`() {
        val result =
            assertIs<SurveyResult.Refused>(solveSurvey(input().copy(checkBars = bars + (TagId(4) to Mm(99.2)))))
        assertEquals(SurveyCause.PrintScale(TagId(4), 99.2), result.cause)
        assertEquals(SurveyAction.Reprint(TagId(4)), result.action)
    }

    @Test
    fun `a low residual does not make a collinear layout safe`() {
        val input = input()
        val collapsed = input.copy(
            distances = input.distances.keys.associateWith {
                Mm(200.0 * kotlin.math.abs(it.first.value - it.second.value))
            },
        )
        assertIs<SurveyResult.Refused>(solveSurvey(collapsed))
    }

    @Test
    fun `least squares accommodates tape noise instead of pinning the first recorded distance`() {
        val input = input()
        val noisy = input.copy(distances = input.distances + (TagPair.T0_T1 to Mm(600.8)))
        val result = assertIs<SurveyResult.Solved>(solveSurvey(noisy))
        assertTrue(result.rms.value in 0.01..1.0)
        assertTrue(result.residuals.getValue(TagPair.T0_T1).value < -0.01)
    }
}
