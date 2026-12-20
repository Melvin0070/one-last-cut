package com.onelastcut.app

import com.onelastcut.core.drafting.FlatGuidanceBuilder
import com.onelastcut.core.model.CaptureController
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothReader
import com.onelastcut.core.model.CutVerifier
import com.onelastcut.core.model.Drafter
import com.onelastcut.core.model.GuidanceBuilder
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.OptionPlanner
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderStore
import com.onelastcut.core.model.PreviewRenderer
import com.onelastcut.core.model.Rectifier
import com.onelastcut.core.model.RunLog
import com.onelastcut.core.model.Speaker
import com.onelastcut.core.model.StalePlanCheck
import com.onelastcut.core.model.TableSurvey
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.model.fakes.FakeCaptureController
import com.onelastcut.core.model.fakes.FakeModelRuntime
import com.onelastcut.core.model.fakes.FakeOrderStore
import com.onelastcut.core.model.fakes.FakePreviewRenderer
import com.onelastcut.core.model.fakes.FakeRectifier
import com.onelastcut.core.model.fakes.FakeRunLog
import com.onelastcut.core.model.fakes.FakeSpeaker
import com.onelastcut.core.solver.BitLayoutSolver
import com.onelastcut.vision.reading.LayoutCutVerifier
import com.onelastcut.vision.rectify.RigidStalePlanCheck
import java.io.File

/**
 * The composition root: the only place that names an implementation. Each workstream replaces its own default here
 * when its module is ready.
 */
class AppGraph(
    filesDir: File,
    val survey: TableSurvey = Canned.survey,
    val capture: CaptureController = FakeCaptureController(),
    val rectifier: Rectifier = FakeRectifier(),
    val cutLines: CutLines = CutLines(),
    val readers: Map<CaptureMode, ClothReader> =
        CaptureMode.entries.associateWith { BundledSampleClothReader(it, cutLines) },
    val order: Order = BundledFlatSample.order,
    val drafter: Drafter = BundledFlatSample.drafter(),
    val solver: LayoutSolver = BitLayoutSolver(),
    val planner: OptionPlanner = BundledFlatSample.planner(),
    /** Recorded with each board. Tests that inject a fake planner must say so here. */
    val plannerVersion: String = BundledFlatSample.ENGINE_VERSION,
    val previews: PreviewRenderer = FakePreviewRenderer(filesDir),
    // 10 mm is the base guard for a phone and table not yet measured (decision 0007, amended); 3 mm is the
    // solver spec's default piece gap. The builder re-checks every placement, so it refuses rather than guesses.
    val guidance: GuidanceBuilder = FlatGuidanceBuilder(
        baseGuard = Um(UNMEASURED_BASE_GUARD_UM),
        pieceGap = Um(DEFAULT_PIECE_GAP_UM),
        grid = Um(GUIDANCE_GRID_UM),
    ),
    val staleCheck: StalePlanCheck = RigidStalePlanCheck(),
    val cutVerifier: CutVerifier = LayoutCutVerifier(
        cutLines = { cutLines.solverFrame },
        guard = { Mm(UNMEASURED_BASE_GUARD_UM / UM_PER_MM) },
    ),
    val models: ModelRuntime = FakeModelRuntime(),
    val speaker: Speaker = FakeSpeaker(),
    val orders: OrderStore = FakeOrderStore(filesDir),
    val runLog: RunLog = FakeRunLog(),
)

private const val UNMEASURED_BASE_GUARD_UM = 10_000L
private const val UM_PER_MM = 1000.0
private const val DEFAULT_PIECE_GAP_UM = 3_000L
private const val GUIDANCE_GRID_UM = 1_000L
