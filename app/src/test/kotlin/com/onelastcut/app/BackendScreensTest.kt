package com.onelastcut.app

import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.BackendReport
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Um
import com.onelastcut.ml.AcceleratorShare
import com.onelastcut.ml.BackendLadder
import com.onelastcut.ml.LadderStep
import com.onelastcut.ml.StepOutcome
import com.onelastcut.vision.reading.ClassicMatResult
import com.onelastcut.vision.reading.DifferenceKind
import com.onelastcut.vision.reading.MobileSamCall
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** What the log line and the screen say for each way down the ladder. The ladders are written here, no model runs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BackendScreensTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob())
    private val entries = mutableListOf<LogEntry>()
    private val prefs = app.getSharedPreferences("backend-test", Context.MODE_PRIVATE)
    private fun preference() = BackendPreference(prefs) { entries += it }

    @After
    fun close() = scope.cancel()

    private val notBuilt = LadderStep(Backend.NPU_QNN, StepOutcome.NotInBuild)
    private val cpuUsed =
        LadderStep(Backend.CPU, StepOutcome.Used, AcceleratorShare.NoAccelerator, loadMs = 40, runMs = 700)

    private fun run(gpu: LadderStep, cpu: LadderStep = cpuUsed, forced: Boolean = false) = assertNotNull(
        selfTestRun(forced, listOf(BackendLadder(ModelId.MOBILESAM_ENC, listOf(notBuilt, gpu, cpu)))),
    )

    private fun texts(view: View): List<String> = roots(view)
        .flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    private fun roots(view: View): List<RootForTest> = listOfNotNull(view as? RootForTest) +
        (view as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { roots(g.getChildAt(it)) } }.orEmpty()

    private fun tap(view: View, label: String) {
        val node = roots(view).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.first { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } &&
                node.config.getOrNull(SemanticsActions.OnClick) != null
        }
        assertNotNull(node.config[SemanticsActions.OnClick].action).invoke()
        settle()
    }

    private fun settle() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        Thread.sleep(10)
    }

    private fun screen(content: @Composable ColumnScope.() -> Unit, use: (View) -> Unit) {
        try {
            Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
                val activity = controller.setup().get()
                activity.setContent { WorkwearTheme { Column { content() } } }
                settle()
                use(activity.window.decorView)
            }
        } finally {
            // Compose keeps one dispatcher for the whole process, and a later screen test needs it idle.
            repeat(3) { settle() }
        }
    }

    private fun text(id: Int, vararg args: Any) = app.getString(id, *args)

    private fun shows(run: BackendRun, vararg expected: String) = screen({ BackendRunView(run) }) { view ->
        val seen = texts(view)
        for (line in expected) assertTrue(seen.any { line == it }, "Missing '$line' in $seen")
    }

    private fun step(backend: Int, why: Int) = text(R.string.backend_step, text(backend), text(why))

    @Test
    fun `a GPU run shows its times and that no count was reported`() {
        val gpu = LadderStep(
            Backend.GPU, StepOutcome.Used, AcceleratorShare.All, 310, 45, agreement = "cosine 0.9999",
        )
        val run = run(gpu, cpuUsed.copy(outcome = StepOutcome.NotNeeded))
        assertEquals(
            "MOBILESAM_ENC: NPU_QNN NOT_IN_BUILD -> GPU used (load 310 ms, run 45 ms in 1, " +
                "all nodes on the accelerator, no count reported, against this phone's CPU cosine 0.9999)",
            run.logged(),
        )
        shows(
            run, text(R.string.backend_chip, text(R.string.backend_encoder), "GPU"),
            step(R.string.log_inference_npu, R.string.backend_not_in_build),
            text(R.string.backend_times, 310.0, 45.0, 1),
            text(R.string.backend_share, text(R.string.backend_share_all)),
            text(R.string.backend_agrees, "cosine 0.9999"),
        )
    }

    @Test
    fun `each reason to leave the GPU is in the log and on the screen`() {
        val cases = listOf(
            Triple(StepOutcome.NotInBuild, "GPU NOT_IN_BUILD ->", R.string.backend_not_in_build),
            Triple(StepOutcome.NotOnPhone("none"), "GPU NOT_ON_PHONE (none) ->", R.string.backend_not_on_phone),
            Triple(StepOutcome.LoadFailed("shader"), "GPU LOAD_FAILED (shader) ->", R.string.backend_load_failed),
            Triple(StepOutcome.RunFailed("lost"), "GPU RUN_FAILED (lost) ->", R.string.backend_run_failed),
            Triple(
                StepOutcome.DiffersFromReference("cosine 0.1"), "GPU DIFFERS_FROM_REFERENCE (cosine 0.1) ->",
                R.string.backend_differs_reference,
            ),
            Triple(
                StepOutcome.DiffersFromCpu("cosine 0.2"), "GPU DIFFERS_FROM_CPU (cosine 0.2) ->",
                R.string.backend_differs_cpu,
            ),
            Triple(
                StepOutcome.NotEnoughShare, "GPU NOT_ENOUGH_SHARE (accelerator share not reported) ->",
                R.string.backend_not_enough_share,
            ),
        )
        for ((outcome, line, shown) in cases) {
            val run = run(LadderStep(Backend.GPU, outcome))
            assertContains(run.logged(), line)
            assertContains(run.logged(), "CPU used (load 40 ms, run 700 ms in 1, no accelerator)")
            shows(
                run, step(R.string.log_inference_gpu, shown),
                text(R.string.backend_chip, text(R.string.backend_encoder), "CPU"),
                text(R.string.backend_share, text(R.string.backend_share_cpu)),
            )
        }
    }

    @Test
    fun `a share is shown only as far as it was reported`() {
        val counted = run(LadderStep(Backend.GPU, StepOutcome.NotEnoughShare, AcceleratorShare.Counted(52, 775)))
        assertContains(counted.logged(), "GPU NOT_ENOUGH_SHARE (52 of 775 nodes on the accelerator)")
        shows(counted, text(R.string.backend_share, text(R.string.backend_share_counted, 52, 775)))
        shows(
            run(LadderStep(Backend.GPU, StepOutcome.NotEnoughShare)),
            text(R.string.backend_share, text(R.string.backend_share_not_reported)),
        )
    }

    @Test
    fun `nothing that ran is said as plainly as what did`() {
        val run = run(
            LadderStep(Backend.GPU, StepOutcome.ReleaseFailed("held")), LadderStep(Backend.CPU, StepOutcome.NotTried),
        )
        assertContains(run.logged(), "GPU RELEASE_FAILED (held) -> CPU NOT_TRIED -> none used")
        shows(
            run, text(R.string.backend_chip, text(R.string.backend_encoder), text(R.string.backend_none)),
            step(R.string.log_inference_cpu, R.string.backend_not_tried),
        )
    }

    @Test
    fun `a forced CPU is shown as forced`() {
        val run = run(LadderStep(Backend.GPU, StepOutcome.ForcedOff), forced = true)
        assertContains(run.logged(), "Use CPU is on. MOBILESAM_ENC: NPU_QNN NOT_IN_BUILD -> GPU FORCED_OFF -> CPU used")
        shows(run, text(R.string.backend_forced), step(R.string.log_inference_gpu, R.string.backend_forced_off))
    }

    @Test
    @Config(qualifiers = "hi-w411dp-h2400dp")
    fun `the panel reads in Hindi`() {
        assertEquals("CPU इस्तेमाल करें", text(R.string.backend_use_cpu))
        shows(
            run(LadderStep(Backend.GPU, StepOutcome.DiffersFromCpu("cosine 0.2"))),
            "GPU: इस्तेमाल नहीं हुआ, इसका जवाब CPU के जवाब से अलग है", "एनकोडर · CPU",
        )
    }

    @Test
    fun `the switch outlives the app, is logged once per change and names the order`() {
        val first = preference()
        assertFalse(first.cpuOnly.value)
        first.useCpu(false)
        assertTrue(entries.isEmpty(), "Nothing changed")
        first.useCpu(true, OrderId("o"))
        val again = preference()
        assertTrue(again.cpuOnly.value)
        again.useCpu(false)
        val logged = entries.filterIsInstance<LogEntry.BackendChoice>()
        assertEquals(listOf(OrderId("o") to true, null to false), logged.map { it.orderId to it.cpuOnly })
    }

    @Test
    fun `the cross-check card shows the run and turns the switch`() {
        val preference = preference()
        val check = ClothCheck(
            CheckOutcome.COULD_NOT_CHECK, 900, fault = CheckFault.RUN_FAILED,
            backends = run(LadderStep(Backend.GPU, StepOutcome.LoadFailed("shader"))),
        )
        assertContains(check.logged(), "GPU LOAD_FAILED (shader) -> CPU used")
        screen({ ClothCheckBackends(check, preference, true) { preference.useCpu(it) } }) { view ->
            assertTrue(step(R.string.log_inference_gpu, R.string.backend_load_failed) in texts(view))
            tap(view, text(R.string.backend_use_cpu))
        }
        assertTrue(preference.cpuOnly.value)
        assertEquals(1, entries.size)
        // A build that could never run the model offers no switch for it.
        screen({
            ClothCheckBackends(check.copy(fault = CheckFault.NOT_IN_BUILD), preference, true) {}
        }) { view -> assertFalse(text(R.string.backend_use_cpu) in texts(view)) }
    }

    @Test
    fun `an older disagreement keeps its own backends beside those of the later look`() {
        val old = run(LadderStep(Backend.GPU, StepOutcome.LoadFailed("first")))
        val new = run(LadderStep(Backend.GPU, StepOutcome.ForcedOff), forced = true)
        val place = CheckedPlace(
            DifferenceKind.MODEL_SHORT, um(1), um(1), um(1), um(1), um(1),
        )
        val first = ClothCheck(CheckOutcome.DISAGREES, 9, Backend.CPU, places = listOf(place), backends = old)
        val later = ClothCheck(CheckOutcome.COULD_NOT_CHECK, 9, fault = CheckFault.RUN_FAILED, backends = new)
        val kept = assertNotNull(first.then(later))
        assertEquals(old to new, kept.backends to kept.laterBackends)
        assertContains(kept.logged(), "GPU LOAD_FAILED (first)")
        assertContains(kept.logged(), "Use CPU is on.")
        assertEquals(kept, Json.decodeFromString<ClothCheck>(Json.encodeToString(ClothCheck.serializer(), kept)))
    }

    private fun um(value: Long) = Um(value)

    private fun model(test: suspend () -> ModelTest) = object : ClothModel {
        override suspend fun check(view: CheckedView, record: (MobileSamCall) -> Unit) = error("Not asked")
        override suspend fun selfTest() = test()
    }

    private fun tester(checker: ClothChecker, inBuild: Set<Backend> = setOf(Backend.GPU, Backend.CPU)) =
        ModelTester(checker, preference(), inBuild, scope) { entries += it }

    private fun ModelTester.finish() = runBlocking {
        start()
        withTimeout(30_000) { state.first { it is ModelTestState.Done } as ModelTestState.Done }.test
    }

    @Test
    fun `the phone check runs the self-test when asked, logs it and exports it`() {
        val report = BackendReport(listOf(), mapOf(ModelId.MOBILESAM_ENC to Backend.CPU), "s", "f", null)
        val backends = run(LadderStep(Backend.GPU, StepOutcome.DiffersFromCpu("cosine 0.2")))
        val tester = tester(ClothChecker(model { ModelTest(null, null, backends, report) }))
        screen({ ModelTestSection(tester) }) { view ->
            assertTrue(text(R.string.model_test_not_run) in texts(view))
            val npu = text(R.string.log_inference_npu)
            assertTrue(text(R.string.backend_chip, npu, text(R.string.backend_not_in_build)) in texts(view))
            tap(view, text(R.string.model_test_run))
            tester.finish()
            settle()
            assertTrue(text(R.string.model_test_passed) in texts(view))
            assertTrue(step(R.string.log_inference_gpu, R.string.backend_differs_cpu) in texts(view))
        }
        assertEquals(report, entries.filterIsInstance<LogEntry.BackendSelfTest>().first().report)
        assertContains(
            entries.filterIsInstance<LogEntry.BackendPath>().map { it.path }.first { "started" !in it },
            "NPU_QNN NOT_IN_BUILD -> GPU DIFFERS_FROM_CPU (cosine 0.2) -> CPU used",
        )
        val probe = PhoneProbe(
            "M", "X", "S", "15", null, 4096, emptyList(), Backend.entries, VoiceProbe.TimedOut,
            internetPermission = false,
        )
        val export = PhoneProbeText.export(probe, tester.state.value)
        assertContains(export, "not approved")
        assertContains(export, "GPU DIFFERS_FROM_CPU (cosine 0.2) -> CPU used")
        assertFalse("not run" in export)
        assertContains(PhoneProbeText.export(probe, ModelTestState.NotRun), "self-test not run")
    }

    @Test
    fun `a build without the model offers no test`() {
        screen({ ModelTestSection(tester(ClothChecker(), emptySet())) }) { view ->
            assertTrue(text(R.string.check_not_in_build) in texts(view))
            assertFalse(text(R.string.model_test_run) in texts(view))
        }
        assertEquals(CheckFault.NOT_IN_BUILD, tester(ClothChecker()).finish().fault)
    }

    @Test
    fun `a photo waits for a self-test that is still inside its time`() = runBlocking {
        val go = CountDownLatch(1)
        val inside = CountDownLatch(1)
        val seen = ClothCheck(CheckOutcome.AGREES, 1)
        val checker = ClothChecker(
            object : ClothModel {
                override suspend fun check(view: CheckedView, record: (MobileSamCall) -> Unit) = seen
                override suspend fun selfTest(): ModelTest {
                    inside.countDown()
                    go.await()
                    return ModelTest(null)
                }
            },
        )
        val tester = tester(checker)
        tester.start()
        inside.await()
        assertEquals("AI model: self-test started", entries.filterIsInstance<LogEntry.BackendPath>().single().path)
        val shape = ClassicMatResult.Outline(emptyList(), emptyList())
        val photo = async(Dispatchers.Default) { checker.check(CheckedView(1, 1, IntArray(1), shape) { null }) }
        delay(100)
        assertFalse(photo.isCompleted)
        go.countDown()
        assertEquals(seen, photo.await())
    }

    @Test
    fun `a self-test does not clear the mark of a run that stopped the app`() = runBlocking {
        val running = File(app.noBackupFilesDir, "self-test-mark").apply { createNewFile() }
        val checker = ClothChecker(model { ModelTest(null) }, running)
        assertNull(checker.selfTest().fault)
        assertTrue(running.exists())
        val shape = ClassicMatResult.Outline(emptyList(), emptyList())
        assertEquals(InterruptedCheck, checker.check(CheckedView(1, 1, IntArray(1), shape) { null }))
    }

    @Test
    fun `a self-test shares the guard of the cross-check`() {
        val running = File(app.noBackupFilesDir, "self-test-running")
        val go = CountDownLatch(1)
        val hangs = ClothChecker(
            model {
                assertTrue(running.exists())
                go.await()
                ModelTest(null)
            },
            running, limit = 200.milliseconds,
        )
        val tester = tester(hangs)
        assertEquals(CheckFault.TIMED_OUT, tester.finish().fault)
        assertTrue(running.exists(), "It is still going")
        assertNotNull(runBlocking { hangs.selfTest() }.cause, "No second run beside it")
        go.countDown()
        val failed = tester(ClothChecker(model { throw IllegalStateException("broken") })).finish()
        assertEquals(CheckFault.RUN_FAILED, failed.fault)
        assertContains(failed.cause.orEmpty(), "IllegalStateException")
        assertNull(failed.report)
    }
}
