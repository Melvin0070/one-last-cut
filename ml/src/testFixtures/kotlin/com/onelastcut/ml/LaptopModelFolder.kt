package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.TensorType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/**
 * [openModelFolder] on a laptop. The Android LiteRT library has no laptop build, so `tools/models/serve_model.py` runs
 * the same `.tflite` on the CPU through Google's Python package. Everything above the interpreter is the app's own code.
 */
fun laptopModelFolder(
    folder: File,
    python: String,
    server: String,
    dispatcher: CoroutineDispatcher,
    scope: CoroutineScope,
): ModelInstall = openModelFolder(
    folder, { DeviceFacts(null, null, null, null, "laptop", "laptop", 0) }, "laptop", "laptop", dispatcher, scope,
    mapOf(Backend.CPU to { model -> PythonInterpreter(model, python, server) }),
)

private class PythonInterpreter(model: ByteBuffer, python: String, server: String) : LiteRtInterpreter {
    private val folder = Files.createTempDirectory("olc-model").toFile()
    private val process: Process

    override val runtimeBuild: String
    override val delegateBuild: String? = null
    override val configuration = "laptop CPU through Python; one thread"
    override val delegation: DelegationEvidence? = null
    override val inputs: List<LiteRtTensor>
    override val outputs: List<LiteRtTensor>

    init {
        val file = File(folder, "model.tflite")
        file.outputStream().channel.use { it.write(model.duplicate()) }
        process = ProcessBuilder(python, "-I", server, folder.path).redirectError(File("/dev/null")).start()
        runtimeBuild = line()
        inputs = List(line().toInt()) { tensor() }
        outputs = List(line().toInt()) { tensor() }
    }

    private fun line() = process.inputStream.bufferedLine() ?: throw IOException("The model server stopped")

    private fun tensor(): LiteRtTensor {
        val (name, type, shape, signature, bytes) = line().split('\t')
        fun ints(text: String) = text.split(',').map(String::toInt)
        return LiteRtTensor(
            name, TensorType.FLOAT32.takeIf { type == "float32" }, ints(shape), ints(signature), bytes.toInt(),
        )
    }

    override fun run(inputs: Array<Any>, outputs: Map<Int, ByteBuffer>) {
        for ((i, input) in inputs.withIndex()) {
            File(folder, "in$i.bin").outputStream().channel.use { it.write((input as ByteBuffer).duplicate()) }
        }
        process.outputStream.write("run\n".toByteArray())
        process.outputStream.flush()
        check(line() == "ok")
        for ((i, output) in outputs) {
            output.put(ByteBuffer.wrap(File(folder, "out$i.bin").readBytes()).order(ByteOrder.nativeOrder()))
        }
    }

    override fun close() {
        process.destroy()
        folder.deleteRecursively()
    }
}

private fun InputStream.bufferedLine(): String? {
    val bytes = ByteArrayOutputStream()
    while (true) {
        val next = read()
        if (next < 0) return null
        if (next == '\n'.code) return bytes.toByteArray().decodeToString()
        bytes.write(next)
    }
}
