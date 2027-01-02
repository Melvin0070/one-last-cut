package com.onelastcut.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcOutlineButton
import com.onelastcut.app.design.OlcPage
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcShapes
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
    private val orders: LiveOrders by viewModels()
    private val customer: CustomerApproval by viewModels { viewModelFactory { initializer { CustomerApproval() } } }
    private val probe: ProbeViewModel by viewModels()
    private var frames: AutoCloseable? = null

    override fun attachBaseContext(base: Context) {
        val language = base.getSharedPreferences("studio", Context.MODE_PRIVATE).getString("language", null)
        val localized = if (language == null) {
            base
        } else {
            val config = android.content.res.Configuration(base.resources.configuration)
            config.setLocale(Locale.forLanguageTag(language))
            base.createConfigurationContext(config)
        }
        super.attachBaseContext(localized)
    }

    private fun switchLanguage() {
        val next = if (resources.configuration.locales[0].language == "hi") "en" else "hi"
        getSharedPreferences("studio", Context.MODE_PRIVATE).edit().putString("language", next).apply()
        recreate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as OneLastCutApp
        if (app.testBuild) frames = watchFrames(this, app.frames)
        setContent {
            WorkwearTheme {
                var checking by rememberSaveable { mutableStateOf(false) }
                var demo by rememberSaveable { mutableStateOf(false) }
                val bars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                androidx.compose.runtime.SideEffect {
                    if (demo || checking) bars.isAppearanceLightStatusBars = true
                    bars.isAppearanceLightNavigationBars = true
                }
                if (checking) {
                    val status by probe.state.collectAsState()
                    BackHandler { checking = false }
                    val app = application as OneLastCutApp
                    ProbeScreen(status, probe::run, onExport = { text ->
                        try {
                            startActivity(probeShareIntent(text))
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(this, R.string.live_share_failed, Toast.LENGTH_SHORT).show()
                        }
                    }, onBack = { checking = false }, { performance(app.frames, app.heat) }.takeIf { app.testBuild })
                } else if (demo) {
                    val state by viewModel.state.collectAsState()
                    LaunchedEffect(Unit) { viewModel.openSample() }
                    val back = {
                        viewModel.back()
                        if (viewModel.state.value.route == SampleRoute.HOME) demo = false
                    }
                    BackHandler { back() }
                    SampleScreen(
                        state, viewModel, back, false,
                        onComplete = {
                            viewModel.restart()
                            viewModel.back()
                            demo = false
                        },
                        say = { step, locale -> (application as OneLastCutApp).graph.speaker.say(step, locale) },
                    )
                } else {
                    LiveStudio(orders, customer, { demo = true }, { checking = true }, ::switchLanguage)
                }
            }
        }
    }

    override fun onDestroy() {
        frames?.close()
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        (application as OneLastCutApp).heat.start()
    }

    override fun onPause() {
        orders.pause(true)
        super.onPause()
    }

    override fun onStop() {
        if (!isChangingConfigurations) customer.interrupted()
        (application as OneLastCutApp).heat.stop()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        orders.pause(false)
    }
}

@Composable
private fun SamplePage(
    title: Int,
    bottomBar: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    key(title) {
        OlcPage(bottomBar = bottomBar) {
            val step = when (title) {
                R.string.sample_consent_title -> 1
                R.string.sample_geometry -> 2
                R.string.sample_review -> 4
                else -> 3
            }
            SeamProgress(step, 5)
            OlcPill(stringResource(R.string.sample_banner), tone = OlcTone.Warning)
            Text(stringResource(title), style = MaterialTheme.typography.headlineLarge)
            content()
        }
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
                result?.let { SelectedLayout(it) }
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
        else -> R.string.story_back
    }
    var choice by rememberSaveable { mutableStateOf<SyntheticFixture?>(null) }
    val chosen = state.results.firstOrNull { it.fixture == choice && it.canRehearseApproval }
        ?: state.results.firstOrNull { it.canRehearseApproval }
    SamplePage(title, bottomBar = {
        when (state.stage) {
            SampleStage.CONSENT -> PrimaryAction(model::acceptConsent, enabled = state.consentChecked) {
                Text(stringResource(R.string.sample_continue))
            }
            SampleStage.READY -> PrimaryAction(model::runSolver) { Text(stringResource(R.string.sample_run)) }
            SampleStage.SOLVING -> {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.sample_solving))
            }
            SampleStage.RESULTS -> if (state.results.isNotEmpty()) {
                if (chosen != null) {
                    PrimaryAction({ model.openApproval(chosen.fixture) }) {
                        Text(stringResource(R.string.review_option, chosen.fixture.sleeveInches))
                    }
                }
                SecondaryAction(onComplete) { Text(stringResource(R.string.setup_finish_practice)) }
            }
            else -> Unit
        }
        if (state.stage == SampleStage.APPROVED) {
            PrimaryAction(model::openMarkingRehearsal, enabled = state.approvalResult != null) {
                Text(stringResource(R.string.marking_rehearse))
            }
        }
        if (state.stage != SampleStage.RESULTS || state.results.isEmpty()) {
            OlcOutlineButton(stringResource(backLabel), onBack)
        }
    }) {
        when (state.stage) {
            SampleStage.CONSENT -> {
                PatternPanel(148)
                OlcCard {
                    Text(stringResource(R.string.blouse), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.sample_panels))
                }
                Text(stringResource(R.string.sample_notice), style = MaterialTheme.typography.bodyMedium)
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
            }
            SampleStage.READY, SampleStage.SOLVING -> {
                val cloth = SyntheticFixture.ORDERED
                ClothIllustration()
                OlcCard {
                    Text(
                        stringResource(R.string.cloth_size, cloth.widthMm, cloth.heightMm),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(stringResource(R.string.sample_cloth))
                }
                Text(
                    stringResource(R.string.sample_assumptions, SyntheticSample.GUARD_MM, SyntheticSample.GAP_MM),
                    style = MaterialTheme.typography.bodySmall,
                    color = OlcColors.MutedInk,
                )
            }
            SampleStage.RESULTS -> {
                if (saveFailed) Text(stringResource(R.string.setup_save_failed))
                chosen?.let {
                    val preview = androidx.compose.runtime.remember {
                        androidx.compose.foundation.relocation.BringIntoViewRequester()
                    }
                    Column(Modifier.bringIntoViewRequester(preview)) { SelectedLayout(it) }
                    LaunchedEffect(it.fixture) { if (choice != null) preview.bringIntoView() }
                }
                state.results.forEach { result ->
                    SampleResultRow(result, result == chosen) { choice = result.fixture }
                }
                SecondaryAction({
                    choice = null
                    model.restart()
                }) { Text(stringResource(R.string.sample_restart)) }
                OlcOutlineButton(stringResource(backLabel), onBack)
            }
            SampleStage.FAILED -> {
                OlcPill(stringResource(R.string.sample_unresolved))
                Text(stringResource(R.string.sample_failed))
                PrimaryAction(model::runSolver) { Text(stringResource(R.string.sample_retry)) }
            }
            SampleStage.APPROVED -> {
                OlcPill(stringResource(R.string.sample_approved), tone = OlcTone.Positive)
                state.approvalResult?.let { SelectedLayout(it) }
                Text(stringResource(R.string.marking_rehearsal_notice))
            }
            SampleStage.REFUSED -> {
                OlcPill(stringResource(R.string.sample_declined), tone = OlcTone.Warning)
                state.approvalResult?.let { SelectedLayout(it) }
            }
            SampleStage.APPROVAL, SampleStage.MARKING_REHEARSAL -> Unit
        }
    }
}

@Composable
internal fun ClothIllustration() {
    Box(Modifier.fillMaxWidth().aspectRatio(1.12f).clip(OlcShapes.card)) {
        Image(
            painterResource(R.drawable.swatch), null, Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
        )
        OlcPill(
            stringResource(R.string.illustration),
            Modifier.align(Alignment.BottomStart).padding(12.dp),
            OlcTone.Inverse,
        )
    }
}

@Composable
private fun SelectedLayout(result: SyntheticResult) {
    OlcCard {
        Text(stringResource(result.fixture.label()), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.cloth_size, result.fixture.widthMm, result.fixture.heightMm),
            style = MaterialTheme.typography.bodySmall, color = OlcColors.MutedInk,
        )
        if (result.preview.isNotEmpty()) SampleLayoutPreview(result)
    }
}

@Composable
private fun SampleResultRow(result: SyntheticResult, selected: Boolean, select: () -> Unit) {
    var expanded by rememberSaveable(result.fixture) { mutableStateOf(false) }
    OlcCard(
        tone = if (selected) OlcTone.Info else OlcTone.Neutral,
        onClick = if (result.canRehearseApproval) select else ({ expanded = !expanded }),
    ) {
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                (if (selected) "✓  " else "") + stringResource(result.fixture.label()),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
            )
            OlcPill(
                stringResource(label),
                tone = when (label) {
                    R.string.sample_fit -> OlcTone.Positive
                    R.string.sample_no_fit -> OlcTone.Negative
                    R.string.sample_tight -> OlcTone.Warning
                    else -> OlcTone.Neutral
                },
            )
        }
        if (selected || !result.canRehearseApproval || expanded) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.hide_details else R.string.placement_details))
            }
        }
        if (!expanded) return@OlcCard
        Text(reason)
        Text(stringResource(R.string.cloth_size, result.fixture.widthMm, result.fixture.heightMm))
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
    val cloth = OlcColors.WashStrong
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Text(label, style = MaterialTheme.typography.bodySmall, color = OlcColors.Positive)
    Canvas(
        Modifier.align(Alignment.CenterHorizontally).widthIn(max = 210.dp).fillMaxWidth()
            .aspectRatio(result.fixture.widthMm.toFloat() / result.fixture.heightMm.toFloat())
            .semantics { contentDescription = label },
    ) {
        drawRect(cloth)
        val scale = size.width / (result.fixture.widthMm * 1_000f)
        result.preview.forEachIndexed { index, polygon ->
            val outline = Path()
            polygon.vertices.forEachIndexed { index, point ->
                val x = point.x.value.toFloat() * scale
                val y = point.y.value.toFloat() * scale
                if (index == 0) outline.moveTo(x, y) else outline.lineTo(x, y)
            }
            outline.close()
            drawPath(outline, if (index % 2 == 0) OlcColors.Marigold else OlcColors.WarningWash)
            drawPath(outline, ink, style = Stroke(width = 2.dp.toPx()))
        }
    }
}
