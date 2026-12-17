package com.onelastcut.core.model.fakes

import com.onelastcut.core.model.CaptureConfig
import com.onelastcut.core.model.CaptureController
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.CaptureResult
import com.onelastcut.core.model.ClothReader
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.CutCheck
import com.onelastcut.core.model.CutVerifier
import com.onelastcut.core.model.EdgeRef
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.ReadEdit
import com.onelastcut.core.model.ReadHints
import com.onelastcut.core.model.ReadResult
import com.onelastcut.core.model.ReadSession
import com.onelastcut.core.model.Rectifier
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.RectifyResult
import com.onelastcut.core.model.StalePlanCheck
import com.onelastcut.core.model.StaleResult
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.TableSurvey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

/** Set [result] to a `Refused` to drive a refusal screen. */
class FakeCaptureController(var result: CaptureResult = Canned.still) : CaptureController {
    private var started = false

    override val gates: Flow<GateState> = flowOf(Canned.still.meta.gatesAtShutter)

    override fun start(config: CaptureConfig) {
        started = true
    }

    override suspend fun capture(): CaptureResult {
        check(started) { "capture() before start()" }
        return result
    }

    override fun stop() {
        started = false
    }
}

class FakeRectifier(var result: RectifyResult = Canned.plan) : Rectifier {
    override fun rectify(still: Still, survey: TableSurvey): RectifyResult = result
}

/** Reads the canned cloth, or the canned cloth with a cut-out when the hints carry a previous record. */
class FakeClothReader(private val mode: CaptureMode) : ClothReader {
    override suspend fun open(plan: RectifiedPlan, hints: ReadHints): ReadSession {
        val record = if (hints.previous == null) Canned.cloth else Canned.clothAfterCut
        return FakeReadSession(record.copy(captureMode = mode))
    }
}

/** Counts every edit as a correction and applies only the ones that need no geometry. */
class FakeReadSession(initial: ReadResult) : ReadSession {
    private val current = MutableStateFlow(initial)
    private var closed = false

    override val result: StateFlow<ReadResult> = current

    override suspend fun apply(edit: ReadEdit): ReadResult {
        check(!closed) { "apply() after close()" }
        val record = current.value as? ClothRecord ?: return current.value
        val edited = when (edit) {
            is ReadEdit.AddFlaw -> record.copy(flaws = record.flaws + edit.flaw)
            is ReadEdit.RemoveFlaw -> record.copy(flaws = record.flaws.filterNot { it.id == edit.id })
            is ReadEdit.SetRepeat -> record.copy(repeat = edit.repeat)
            is ReadEdit.SetOneWay -> record.copy(oneWay = edit.oneWay)
            is ReadEdit.RejectBorder -> record.copy(borders = record.borders.filterNot { it.edge == edit.edge })
            is ReadEdit.ConfirmBorder -> record.copy(
                borders = record.borders.map {
                    if (it.edge == edit.edge) it.copy(width = edit.width, confirmed = true) else it
                },
            )
            else -> record
        }
        return edited.copy(corrections = record.corrections + 1).also { current.value = it }
    }

    override fun close() {
        closed = true
    }
}

class FakeCutVerifier : CutVerifier {
    override fun check(planned: Layout, before: ClothRecord, after: ClothRecord): List<CutCheck> =
        planned.placements.take(1).map {
            CutCheck(it.pieceId, Mm(1.5), Mm(0.5), EdgeRef(it.pieceId, "hem"), withinGuard = true)
        }
}

class FakeStalePlanCheck(var result: StaleResult = StaleResult.Same(0.8)) : StalePlanCheck {
    override fun compare(planned: ClothRecord, now: ClothRecord, guard: Mm): StaleResult = result
}
