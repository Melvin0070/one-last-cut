package com.onelastcut.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcOutlineButton
import com.onelastcut.app.design.OlcPage
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcSpace
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Verdict
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val viewModel: SyntheticSampleViewModel by viewModels {
        viewModelFactory { initializer { SyntheticSampleViewModel() } }
    }
    private val firstRun: FirstRunViewModel by viewModels {
        viewModelFactory {
            initializer { FirstRunViewModel(getSharedPreferences("first-run", Context.MODE_PRIVATE)) }
        }
    }
    private val rehearsal: StoryNavigationViewModel by viewModels()
    private val practice: PracticeViewModel by viewModels {
        viewModelFactory { initializer { PracticeViewModel((application as OneLastCutApp).graph) } }
    }
    private val kitViewModel: MarkerKitViewModel by viewModels()
    private val options: OptionsViewModel by viewModels {
        viewModelFactory {
            initializer {
                val graph = (application as OneLastCutApp).graph
                // The board must be asked about the cloth and order the wired planner was built for.
                OptionsViewModel(
                    graph.planner,
                    cloth = BundledFlatSample.cloth(),
                    order = graph.order,
                    pieces = (graph.drafter.draft(graph.order) as? DraftResult.Drafted)?.pieces.orEmpty(),
                )
            }
        }
    }
    private val ordersTimeline: OrdersTimelineViewModel by viewModels()
    private val probeViewModel: ProbeViewModel by viewModels()
    private val createMarkerKit = registerForActivityResult(LocalPdfDocument()) { kitViewModel.export(it) }

    private fun chooseMarkerKitDestination() {
        try {
            createMarkerKit.launch(MARKER_KIT_FILENAME)
        } catch (_: ActivityNotFoundException) {
            kitViewModel.pickerUnavailable()
        } catch (_: SecurityException) {
            kitViewModel.pickerUnavailable()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            WorkwearTheme {
                val state by viewModel.state.collectAsState()
                val setup by firstRun.state.collectAsState()
                LaunchedEffect(setup.route) {
                    if (setup.route == StoryRoute.SOLVER) viewModel.openSample()
                }
                val back = {
                    if (setup.route == StoryRoute.SOLVER && state.stage in setOf(
                            SampleStage.APPROVAL, SampleStage.APPROVED, SampleStage.REFUSED,
                            SampleStage.MARKING_REHEARSAL,
                        )
                    ) {
                        viewModel.back()
                    } else {
                        if (setup.route == StoryRoute.SOLVER) viewModel.back()
                        firstRun.back()
                    }
                }
                var rehearsing by rememberSaveable { mutableStateOf(false) }
                val story by rehearsal.state.collectAsState()
                val rehearsalBack = {
                    if (story.route == StoryRoute.HOME) rehearsing = false else rehearsal.back()
                }
                BackHandler(enabled = rehearsing || setup.route != StoryRoute.HOME) {
                    if (rehearsing) rehearsalBack() else back()
                }
                if (rehearsing) {
                    StoryScreen(
                        story, rehearsal.actions,
                        onAction = rehearsal::act,
                        onConsent = rehearsal::setConsent,
                        onOrderEdit = rehearsal::editOrder,
                        onBack = rehearsalBack,
                    )
                } else {
                    when (setup.route) {
                        StoryRoute.SOLVER -> SampleScreen(
                            state, viewModel, back, setup.saveFailed,
                            onComplete = { firstRun.completePractice(state) },
                            say = { step, locale -> (application as OneLastCutApp).graph.speaker.say(step, locale) },
                        )
                        StoryRoute.PRACTICE -> {
                            val run by practice.state.collectAsState()
                            PracticeScreen(run, practice, firstRun::back, onSolver = firstRun::openSolver)
                        }
                        StoryRoute.KIT_EXPORT -> {
                            val save by kitViewModel.save.collectAsState()
                            MarkerKitScreen(save, ::chooseMarkerKitDestination, firstRun::back)
                        }
                        StoryRoute.PROBE -> {
                            val probe by probeViewModel.state.collectAsState()
                            ProbeScreen(
                                probe, probeViewModel::run,
                                onExport = { text ->
                                    try {
                                        startActivity(probeShareIntent(text))
                                    } catch (_: ActivityNotFoundException) {
                                        // No share target: the values stay on screen.
                                    }
                                },
                                onBack = firstRun::back,
                            )
                        }
                        StoryRoute.ORDERS -> OrdersTimelineScreen(ordersTimeline.timeline, firstRun::back)
                        StoryRoute.OPTIONS -> OptionsRoute(options, firstRun)
                        StoryRoute.DETAIL -> DetailRoute(options, firstRun)
                        else -> FirstRunScreen(
                            setup, firstRun,
                            onRehearse = { rehearsing = true },
                            onDemoOrder = {
                                rehearsing = true
                                rehearsal.act(StoryAction.NEW_ORDER)
                            },
                            onResumeDemo = if (story.orderStep != null) {
                                {
                                    rehearsing = true
                                    rehearsal.act(StoryAction.RESUME)
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }
}

private class LocalPdfDocument : ActivityResultContracts.CreateDocument("application/pdf") {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
private fun SamplePage(
    title: Int,
    bottomBar: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    OlcPage(bottomBar = bottomBar) {
        OlcPill(stringResource(R.string.sample_banner), tone = OlcTone.Warning)
        Text(stringResource(title), style = MaterialTheme.typography.headlineLarge)
        content()
    }
}

@Composable
private fun SampleScreen(
    state: SampleState,
    model: SyntheticSampleViewModel,
    onBack: () -> Unit,
    saveFailed: Boolean,
    onComplete: () -> Unit,
    say: (SpokenText, Locale) -> Unit,
) {
    val title = when (state.stage) {
        SampleStage.APPROVAL -> {
            val result = state.approvalResult
            CustomerApprovalRehearsalScreen(
                canRespond = result != null,
                onRespond = model::respond,
                onBack = onBack,
            ) {
                result?.let { SampleResultRow(it) }
            }
            return
        }
        SampleStage.MARKING_REHEARSAL -> {
            MarkingRehearsalScreen(rehearsalApproved = state.approvalResult != null, onBack = onBack, say = say)
            return
        }
        SampleStage.CONSENT -> R.string.sample_consent_title
        SampleStage.READY, SampleStage.SOLVING -> R.string.sample_geometry
        SampleStage.FAILED, SampleStage.RESULTS -> R.string.sample_results
        SampleStage.APPROVED, SampleStage.REFUSED -> R.string.sample_review
    }
    val backLabel = when (state.stage) {
        SampleStage.APPROVAL, SampleStage.APPROVED, SampleStage.REFUSED -> R.string.sample_back_results
        else -> R.string.kit_back
    }
    SamplePage(title, bottomBar = { OlcOutlineButton(stringResource(backLabel), onBack) }) {
        when (state.stage) {
            SampleStage.CONSENT -> {
                Text(stringResource(R.string.sample_notice))
                OlcCard {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = OlcSpace.buttonHeight)
                            .toggleable(state.consentChecked, role = Role.Checkbox, onValueChange = model::setConsent),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Checkbox(state.consentChecked, onCheckedChange = null)
                        Text(stringResource(R.string.sample_consent_check))
                    }
                }
                PrimaryAction(model::acceptConsent, enabled = state.consentChecked) {
                    Text(stringResource(R.string.sample_continue))
                }
            }
            SampleStage.READY, SampleStage.SOLVING -> {
                Text(stringResource(R.string.sample_panels))
                val cloth = SyntheticFixture.ORDERED
                Text(stringResource(R.string.sample_cloth, cloth.widthMm, cloth.heightMm))
                Text(stringResource(R.string.sample_assumptions, SyntheticSample.GUARD_MM, SyntheticSample.GAP_MM))
                if (state.stage == SampleStage.READY) {
                    PrimaryAction(model::runSolver) { Text(stringResource(R.string.sample_run)) }
                } else {
                    Text(stringResource(R.string.sample_solving))
                }
            }
            SampleStage.RESULTS -> {
                Text(stringResource(R.string.sample_results_intro))
                state.results.forEach { SampleResultRow(it) }
                if (state.results.isNotEmpty()) {
                    PrimaryAction(onComplete) { Text(stringResource(R.string.setup_finish_practice)) }
                }
                if (saveFailed) Text(stringResource(R.string.setup_save_failed))
                state.results.filter { it.canRehearseApproval }.forEach { result ->
                    PrimaryAction({ model.openApproval(result.fixture) }) {
                        val fixture = stringResource(result.fixture.label())
                        Text(stringResource(R.string.sample_review_button, fixture))
                    }
                }
                SecondaryAction(model::restart) { Text(stringResource(R.string.sample_restart)) }
            }
            SampleStage.FAILED -> {
                OlcPill(stringResource(R.string.sample_unresolved))
                Text(stringResource(R.string.sample_failed))
                PrimaryAction(model::runSolver) { Text(stringResource(R.string.sample_retry)) }
            }
            SampleStage.APPROVED -> {
                state.approvalResult?.let {
                    SampleResultRow(it)
                    if (it.preview.isNotEmpty()) SampleLayoutPreview(it)
                }
                Text(stringResource(R.string.sample_approved))
                Text(stringResource(R.string.marking_rehearsal_notice))
                PrimaryAction(model::openMarkingRehearsal, enabled = state.approvalResult != null) {
                    Text(stringResource(R.string.marking_rehearse))
                }
            }
            SampleStage.REFUSED -> {
                state.approvalResult?.let { SampleResultRow(it) }
                Text(stringResource(R.string.sample_declined))
            }
            SampleStage.APPROVAL, SampleStage.MARKING_REHEARSAL -> Unit
        }
    }
}

@Composable
private fun SampleResultRow(result: SyntheticResult) {
    OlcCard {
        Text(
            stringResource(
                R.string.sample_fixture,
                stringResource(result.fixture.label()), result.fixture.widthMm, result.fixture.heightMm,
            ),
            style = MaterialTheme.typography.titleMedium,
        )
        val (label, reason) = when (val verdict = result.verdict) {
            is Verdict.Fits -> if (result.canRehearseApproval) {
                R.string.sample_fit to stringResource(R.string.sample_fit_reason, verdict.layout.placements.size)
            } else {
                R.string.sample_unresolved to stringResource(R.string.sample_unverified_reason)
            }
            is Verdict.NoFit -> if (verdict.basis.proof == Proof.NONE_ANYWHERE) {
                R.string.sample_no_fit to stringResource(R.string.sample_no_fit_reason)
            } else {
                R.string.sample_unresolved to stringResource(R.string.sample_unverified_reason)
            }
            is Verdict.Tight -> R.string.sample_tight to stringResource(R.string.sample_tight_reason)
            is Verdict.Unresolved -> R.string.sample_unresolved to verdict.reason
            is Verdict.FitsWithJoin -> R.string.sample_unresolved to stringResource(R.string.sample_unverified_reason)
        }
        OlcPill(
            stringResource(label),
            tone = when (label) {
                R.string.sample_fit -> OlcTone.Positive
                R.string.sample_no_fit -> OlcTone.Negative
                R.string.sample_tight -> OlcTone.Warning
                else -> OlcTone.Neutral
            },
        )
        Text(reason)
        if (result.canRehearseApproval) {
            val fit = result.verdict as Verdict.Fits
            fit.layout.placements.forEachIndexed { index, placement ->
                Text(
                    stringResource(
                        R.string.sample_anchor, index + 1, placement.at.x.value / 1_000, placement.at.y.value / 1_000,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Text(stringResource(R.string.sample_time, result.millis), style = MaterialTheme.typography.bodySmall)
        if (!result.canRehearseApproval) Text(stringResource(R.string.sample_no_approval))
    }
}

private fun SyntheticFixture.label() = when (this) {
    SyntheticFixture.ORDERED -> R.string.sample_ordered
    SyntheticFixture.SLEEVE_6 -> R.string.sample_sleeve_6
    SyntheticFixture.SLEEVE_5 -> R.string.sample_sleeve_5
    SyntheticFixture.REMNANT -> R.string.sample_remnant
}

@Composable
private fun ColumnScope.SampleLayoutPreview(result: SyntheticResult) {
    val label = stringResource(R.string.sample_layout_preview)
    val cloth = MaterialTheme.colorScheme.surfaceVariant
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Text(label, style = MaterialTheme.typography.titleMedium)
    Canvas(
        Modifier.fillMaxWidth()
            .aspectRatio(result.fixture.widthMm.toFloat() / result.fixture.heightMm.toFloat())
            .semantics { contentDescription = label },
    ) {
        drawRect(cloth)
        val scale = size.width / (result.fixture.widthMm * 1_000f)
        result.preview.forEach { polygon ->
            val outline = Path()
            polygon.vertices.forEachIndexed { index, point ->
                val x = point.x.value.toFloat() * scale
                val y = point.y.value.toFloat() * scale
                if (index == 0) outline.moveTo(x, y) else outline.lineTo(x, y)
            }
            outline.close()
            drawPath(outline, ink.copy(alpha = 0.2f))
            drawPath(outline, ink, style = Stroke(width = 2.dp.toPx()))
        }
    }
}
