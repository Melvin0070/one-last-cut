package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** Stand-in files and interpreters with the exported pair's names and shapes. No real model runs here. */
class ModelFolderTest {
    private val root = Files.createTempDirectory("model-folder").toFile()

    @AfterTest
    fun clean() {
        root.deleteRecursively()
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun write(name: String, bytes: ByteArray): String {
        File(root, name).writeBytes(bytes)
        return sha(bytes)
    }

    private fun values(count: Int, value: (Int) -> Float) = ByteBuffer.allocate(count * 4)
        .order(ByteOrder.nativeOrder()).apply { repeat(count) { putFloat(value(it)) } }.array()

    private fun tensor(name: String, shape: String) =
        """{"name":"$name","dtype":"float32","shape":[$shape],"shape_signature":[$shape]}"""

    private fun install(manifestEdit: (String) -> String = { it }, referenceEdit: (String) -> String = { it }) {
        val encoder = write("enc.tflite", byteArrayOf(1, 2, 3))
        val decoder = write("dec.tflite", byteArrayOf(4, 5, 6))
        val manifest = """
            {"version":1,"approval":"none",
             "prompt":{"points":2,"frame":"encoder input pixels, 1024 x 1024, x then y",
               "labels":{"padding":-1,"negative":0,"positive":1,"box_top_left":2,"box_bottom_right":3}},
             "image":{"colour":"RGB","range":[0,1],"layout":"NCHW","normalisation":"in graph"},
             "masks":{"values":"raw logits","candidate_order":["single","multimask_1","multimask_2","multimask_3"]},
             "files":{
               "encoder":{"file":"enc.tflite","sha256":"$encoder",
                 "roles":{"image":"args_0","image_embeddings":"output_0"},
                 "inputs":[${tensor("args_0", "1,3,1024,1024")}],"outputs":[${tensor("output_0", "1,256,64,64")}]},
               "decoder":{"file":"dec.tflite","sha256":"$decoder",
                 "roles":{"image_embeddings":"args_0","point_coords":"args_1","point_labels":"args_2",
                   "masks":"output_0","scores":"output_1"},
                 "inputs":[${tensor("args_0", "1,256,64,64")},${tensor("args_1", "1,2,2")},${tensor("args_2", "1,2")}],
                 "outputs":[${tensor("output_0", "1,4,256,256")},${tensor("output_1", "1,4")}]}}}
        """
        fun bin(role: String, file: String, shape: String, count: Int, value: (Int) -> Float) =
            """"$role":{"file":"$file","sha256":"${write(file, values(count, value))}","shape":[$shape],
                "dtype":"float32","byte_order":"little"}"""
        val reference = """
            {"version":1,"approval":"none","usable_as_reference":false,"preprocessing":{"revision":1},
             "models":{"encoder":{"sha256":"$encoder"},"decoder":{"sha256":"$decoder"}},
             "tensors":{
               ${bin("image", "image.bin", "1,3,1024,1024", 3 shl 20) { 0.5f }},
               ${bin("image_embeddings", "embed.bin", "1,256,64,64", 1 shl 20) { 1f }},
               ${bin("point_coords", "coords.bin", "1,2,2", 4) { 8f * it }},
               ${bin("point_labels", "labels.bin", "1,2", 2) { 2f + it }},
               ${bin("masks", "masks.bin", "1,4,256,256", 1 shl 18) { if (it % 2 == 0) 3f else -3f }},
               ${bin("scores", "scores.bin", "1,4", 4) { 0.9f }}}}
        """
        File(root, ModelFolder.MANIFEST).writeText(manifestEdit(manifest))
        File(root, ModelFolder.REFERENCE).writeText(referenceEdit(reference))
    }

    private fun described(name: String, shape: List<Int>) =
        LiteRtTensor(name, TensorType.FLOAT32, shape, shape, shape.reduce(Int::times) * 4)

    private inner class Engine(model: ByteBuffer, private val mask: Float = 3f) : LiteRtInterpreter {
        private val encoder = model.duplicate().get().toInt() == 1
        override val runtimeBuild = "stand-in"
        override val delegateBuild: String? = null
        override val configuration = "stand-in"
        override val delegation: DelegationEvidence? = null
        override val inputs = if (encoder) {
            listOf(described("args_0", MobileSamAbi.IMAGE_SHAPE))
        } else {
            listOf(
                described("args_0", MobileSamAbi.EMBEDDING_SHAPE), described("args_1", listOf(1, 2, 2)),
                described("args_2", listOf(1, 2)),
            )
        }
        override val outputs = if (encoder) {
            listOf(described("output_0", MobileSamAbi.EMBEDDING_SHAPE))
        } else {
            listOf(described("output_0", MobileSamAbi.MASKS_SHAPE), described("output_1", MobileSamAbi.SCORES_SHAPE))
        }

        override fun run(inputs: Array<Any>, outputs: Map<Int, ByteBuffer>) {
            if (encoder) {
                outputs.getValue(0).put(values(1 shl 20) { 1f })
            } else {
                outputs.getValue(0).put(values(1 shl 18) { if (it % 2 == 0) mask else -mask })
                outputs.getValue(1).put(values(4) { 0.9f })
            }
            openRuns++
        }

        init {
            opened++
        }

        override fun close() {
            closed++
        }
    }

    private var openRuns = 0
    private var opened = 0
    private var closed = 0

    private fun TestScope.open(
        openers: Map<Backend, (ByteBuffer) -> LiteRtInterpreter> = mapOf(Backend.CPU to { Engine(it) }),
    ) = openModelFolder(
        root, { DeviceFacts(null, null, null, null, "soc", "phone", 0) }, "soc", "build",
        StandardTestDispatcher(testScheduler), backgroundScope, openers,
    )

    private fun floats(shape: List<Int>) = Tensor(
        TensorType.FLOAT32, shape,
        ByteBuffer.wrap(
            values(shape.reduce(Int::times)) {
                0.5f
            },
        ).order(ByteOrder.nativeOrder()),
    )

    @Test
    fun `an intact pair is bound by the names in its own manifest and runs on the CPU`() = runTest {
        install()
        val ready = assertIs<ModelInstall.Ready>(open())
        val abi = MobileSamAbi("args_0", "output_0", "args_0", "args_1", "args_2", "output_0", "output_1", points = 2)
        assertEquals(abi, ready.abi)
        assertEquals(false, ready.clothReference)
        val report = ready.runtime.selfTest()
        assertEquals(Backend.CPU, report.chosen[ModelId.MOBILESAM_ENC])
        assertEquals(Backend.CPU, report.chosen[ModelId.MOBILESAM_DEC])
        val result = ready.runtime.run(ModelId.MOBILESAM_ENC, mapOf("args_0" to floats(MobileSamAbi.IMAGE_SHAPE)))
        assertEquals("ok", result.facts.delegateStatus)
        assertEquals(ready.encoder, result.facts.modelSha256)
        assertEquals(setOf("output_0"), result.outputs.keys)
        ready.close()
        val after = ready.runtime.run(ModelId.MOBILESAM_ENC, mapOf("args_0" to floats(MobileSamAbi.IMAGE_SHAPE)))
        assertEquals("failed:closed", after.facts.delegateStatus)
    }

    @Test
    fun `photos in a row open each file once after its self-test`() = runTest {
        install()
        val ready = assertIs<ModelInstall.Ready>(open())
        ready.runtime.selfTest()
        assertEquals(2 to 2, opened to closed)
        repeat(4) {
            val result = ready.runtime.run(ModelId.MOBILESAM_ENC, mapOf("args_0" to floats(MobileSamAbi.IMAGE_SHAPE)))
            assertEquals("ok", result.facts.delegateStatus)
        }
        assertEquals(3 to 2, opened to closed)
        ready.close()
        assertEquals(opened, closed)
    }

    @Test
    fun `a build without a runtime and an empty folder are told apart`() = runTest {
        assertEquals(ModelInstall.Missing, open())
        assertEquals(ModelInstall.NotInBuild, open(emptyMap()))
        install()
        assertEquals(ModelInstall.NotInBuild, open(emptyMap()))
    }

    @Test
    fun `a manifest that describes another ABI is refused before anything is loaded`() = runTest {
        val edits = mapOf(
            "image layout" to ("\"NCHW\"" to "\"NHWC\""),
            "image normalisation" to ("\"in graph\"" to "\"caller\""),
            "prompt labels" to ("\"box_top_left\":2" to "\"box_top_left\":1"),
            "prompt slots" to ("\"points\":2" to "\"points\":1"),
            "point_coords shape" to ("\"points\":2" to "\"points\":3"),
            "mask order" to ("\"single\",\"multimask_1\"" to "\"multimask_1\",\"single\""),
            "masks shape" to ("[1,4,256,256]" to "[1,256,256,4]"),
            "decoder roles" to ("\"scores\":\"output_1\"" to "\"iou\":\"output_1\""),
            "decoder outputs names" to ("\"scores\":\"output_1\"" to "\"scores\":\"output_7\""),
            "file name" to ("\"file\":\"enc.tflite\"" to "\"file\":\"../enc.tflite\""),
            "enc2.tflite missing" to ("\"file\":\"enc.tflite\"" to "\"file\":\"enc2.tflite\""),
            "manifest version" to ("\"version\":1" to "\"version\":2"),
            "unreadable manifest" to ("{\"version\"" to "{version"),
        )
        for ((reason, edit) in edits) {
            install(manifestEdit = {
                it.also { text -> assertTrue(edit.first in text) }.replace(edit.first, edit.second)
            })
            assertEquals(ModelInstall.Refused(reason), open())
        }
        assertEquals(0, openRuns)
    }

    @Test
    fun `no reference, or one for another model, is refused`() = runTest {
        install()
        File(root, ModelFolder.REFERENCE).delete()
        assertEquals(ModelInstall.Refused("reference.json missing"), open())
        val other = "0".repeat(64)
        install(referenceEdit = { it.replace(sha(byteArrayOf(4, 5, 6)), other) })
        assertEquals(ModelInstall.Refused("reference is for another decoder"), open())
        install(referenceEdit = { it.replace("\"revision\":1", "\"revision\":2") })
        assertEquals(ModelInstall.Refused("reference preprocessing"), open())
    }

    @Test
    fun `a changed file never runs`() = runTest {
        install()
        File(root, "enc.tflite").writeBytes(byteArrayOf(1, 2, 4))
        File(root, "scores.bin").writeBytes(values(4) { 0.8f })
        val ready = assertIs<ModelInstall.Ready>(open())
        val report = ready.runtime.selfTest()
        assertNull(report.chosen[ModelId.MOBILESAM_ENC])
        assertNull(report.chosen[ModelId.MOBILESAM_DEC])
        suspend fun status(model: ModelId) = ready.runtime.run(model, emptyMap()).facts.delegateStatus
        assertEquals("failed:checksum_mismatch", status(ModelId.MOBILESAM_ENC))
        assertEquals("failed:invalid_reference", status(ModelId.MOBILESAM_DEC))
        assertEquals(0, openRuns)
    }

    @Test
    fun `a graph that disagrees with its manifest or its reference is not chosen`() = runTest {
        install()
        val renamed = assertIs<ModelInstall.Ready>(
            open(
                mapOf(
                    Backend.CPU to { model ->
                        val engine = Engine(model)
                        object : LiteRtInterpreter by engine {
                            override val outputs = engine.outputs.map { it.copy(name = "other ${it.name}") }
                        }
                    },
                ),
            ),
        )
        assertTrue(renamed.runtime.selfTest().chosen.values.all { it == null })
        assertEquals(0, openRuns)
        assertEquals(2, closed)
        val inverted = assertIs<ModelInstall.Ready>(open(mapOf(Backend.CPU to { Engine(it, mask = -3f) })))
        val chosen = inverted.runtime.selfTest().chosen
        assertEquals(Backend.CPU, chosen[ModelId.MOBILESAM_ENC])
        assertNull(chosen[ModelId.MOBILESAM_DEC])
    }
}
