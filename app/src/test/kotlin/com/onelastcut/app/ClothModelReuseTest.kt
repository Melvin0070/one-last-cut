package com.onelastcut.app

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.BackendReport
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.InferenceFacts
import com.onelastcut.core.model.InferenceResult
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import com.onelastcut.ml.MobileSamAbi
import com.onelastcut.ml.ModelInstall
import com.onelastcut.vision.reading.ClassicMatResult
import com.onelastcut.vision.reading.ClassicMatSegmenter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.fail
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** Counts what a photo opens and closes. The masks are blank, so each look ends with "no clear outline". */
@OptIn(ExperimentalCoroutinesApi::class)
class ClothModelReuseTest {
    private val folder: File = Files.createTempDirectory("models").toFile()
    private val sha = Sha256("a".repeat(64))
    private val device = DeviceFacts(null, null, null, null, "soc", "phone", 4096)
    private var opened = 0
    private var closed = 0
    private var encodes = 0
    private var status = "ok"
    private var refusal: String? = null

    private val side = 256
    private val rgb = IntArray(side * side) {
        if (it % side in 60 until 200 && it / side in 60 until 200) 0xb45a78 else 0x286e46
    }
    private val view = CheckedView(
        side, side, rgb,
        assertIs<ClassicMatResult.Outline>(ClassicMatSegmenter.segment(side, side, rgb, matPresent = true)),
    ) { null }

    @AfterTest
    fun delete() {
        folder.deleteRecursively()
    }

    private inner class Runtime : ModelRuntime {
        override suspend fun selfTest() = BackendReport(
            emptyList(), listOf(ModelId.MOBILESAM_ENC, ModelId.MOBILESAM_DEC).associateWith { Backend.CPU },
            "soc", "phone", null,
        )

        override suspend fun warm(model: ModelId) = Unit
        override fun release(model: ModelId) = Unit

        override suspend fun run(model: ModelId, inputs: Map<String, Tensor>): InferenceResult {
            val facts = InferenceFacts(
                sha, "stand-in", null, listOf(Backend.CPU), Backend.CPU, status, null, 0, 1, false, 1.0, 2.0, device,
            )
            if (model == ModelId.MOBILESAM_ENC) encodes++
            if (status != "ok") return InferenceResult(emptyMap(), facts)
            return InferenceResult(
                if (model == ModelId.MOBILESAM_ENC) {
                    mapOf("features" to blank(MobileSamAbi.EMBEDDING_SHAPE))
                } else {
                    mapOf("logits" to blank(MobileSamAbi.MASKS_SHAPE), "iou" to blank(MobileSamAbi.SCORES_SHAPE))
                },
                facts,
            )
        }

        private fun blank(shape: List<Int>) = Tensor(
            TensorType.FLOAT32, shape,
            ByteBuffer.allocateDirect(4 * shape.reduce(Int::times)).order(ByteOrder.nativeOrder()),
        )
    }

    private fun TestScope.model() =
        InstalledClothModel(folder, "soc", "phone", backgroundScope, open = { _, _ -> install() }) { device }

    private fun install(): ModelInstall {
        refusal?.let { return ModelInstall.Refused(it) }
        opened++
        val abi = MobileSamAbi("pixels", "features", "embedding", "xy", "kind", "logits", "iou", points = 2)
        return ModelInstall.Ready(Runtime(), abi, sha, sha, clothReference = false) { closed++ }
    }

    private suspend fun ClothModel.look() = check(view) {}.fault

    @Test
    fun `photos in a row share one open pair, which closes by itself when idle and opens again`() = runTest {
        val model = model()
        repeat(5) {
            assertEquals(CheckFault.NO_CLEAR_OUTLINE, model.look())
            testScheduler.advanceTimeBy(29_000)
        }
        assertEquals(Triple(1, 0, 5), Triple(opened, closed, encodes))
        testScheduler.advanceTimeBy(1_001)
        testScheduler.runCurrent()
        assertEquals(1 to 1, opened to closed)
        assertEquals(CheckFault.NO_CLEAR_OUTLINE, model.look())
        assertEquals(2 to 1, opened to closed)
    }

    @Test
    fun `a release closes it at once, and only once`() = runTest {
        val checker = ClothChecker(model())
        checker.check(view)
        checker.release()
        checker.release()
        assertEquals(1 to 1, opened to closed)
        checker.check(view)
        checker.makeRoom(free = 300_000_000)
        assertEquals(2 to 1, opened to closed)
        checker.makeRoom(free = 299_999_999)
        assertEquals(2 to 2, opened to closed)
    }

    @Test
    fun `a run that failed is not kept`() = runTest {
        val model = model()
        status = "failed:run"
        model.look()
        assertEquals(1 to 1, opened to closed)
        refusal = "test"
        assertEquals(CheckFault.REFUSED_FILES, model.look())
        assertEquals(1 to 1, opened to closed)
    }

    @Test
    fun `a hot phone runs no model and says so`() = runTest {
        val hot = ClothChecker({ _, _ -> fail("Ran") }, tooHot = { true })
        assertEquals(CheckFault.TOO_HOT, hot.check(view).fault)
        // Heat that comes after the check began reaches the runtime, which refuses the encode.
        status = "failed:thermal_severe"
        assertEquals(CheckFault.TOO_HOT, model().look())
        assertEquals(1 to 1, opened to closed)
    }
}
