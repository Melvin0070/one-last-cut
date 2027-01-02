package com.onelastcut.ml

import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A MobileSAM pair placed on the phone by hand, as `export_mobilesam.py` and `make_reference.py` wrote it. The hashes
 * come from the same folder as the files, so they catch a damaged or mixed-up copy and not a deliberate swap. That is
 * why nothing from a folder ever counts as approved.
 */
internal class ModelFolder private constructor(
    private val root: File,
    val abi: MobileSamAbi,
    private val pins: Map<ModelId, Pin>,
    private val tensors: Map<String, Bin>,
    val clothReference: Boolean,
) {
    private class Pin(val file: String, val sha256: Sha256)
    private class Bin(val file: String, val sha256: Sha256, val shape: List<Int>)

    sealed interface Opened {
        class Ready(val folder: ModelFolder) : Opened
        data object Missing : Opened
        data class Refused(val reason: String) : Opened
    }

    fun pin(model: ModelId): Sha256 = pins.getValue(model).sha256

    fun file(model: ModelId): File = File(root, pins.getValue(model).file)

    fun asset(model: ModelId): SelfTestAsset {
        val pin = pins.getValue(model)
        return SelfTestAsset(model, pin.sha256) { File(root, pin.file).inputStream() }
    }

    /** Null when a reference file is unreadable or is not the one its manifest names. */
    fun fixture(model: ModelId): ReferenceFixture? {
        val (inputs, outputs) = when (model) {
            ModelId.MOBILESAM_ENC ->
                mapOf(abi.image to "image") to mapOf(abi.embeddingOut to "image_embeddings")
            else -> mapOf(
                abi.embeddingIn to "image_embeddings", abi.coords to "point_coords", abi.labels to "point_labels",
            ) to mapOf(abi.masks to "masks", abi.scores to "scores")
        }
        fun load(names: Map<String, String>): Map<String, Tensor>? =
            names.mapValues { (_, role) -> read(tensors.getValue(role)) ?: return null }
        return ReferenceFixture(model, pin(model), load(inputs) ?: return null, load(outputs) ?: return null)
    }

    private fun read(bin: Bin): Tensor? {
        val bytes = try {
            File(root, bin.file).readBytes()
        } catch (_: IOException) {
            return null
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        if (!MessageDigest.isEqual(bin.sha256.digestBytes(), digest)) return null
        return Tensor(TensorType.FLOAT32, bin.shape, ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()))
    }

    private class Mismatch(message: String) : Exception(message)

    companion object {
        const val MANIFEST = "manifest.json"
        const val REFERENCE = "reference.json"
        private const val MAX_JSON_BYTES = 1L shl 20

        fun open(root: File): Opened {
            if (!File(root, MANIFEST).isFile) return Opened.Missing
            return try {
                Opened.Ready(parse(root))
            } catch (failure: Mismatch) {
                Opened.Refused(failure.message.orEmpty())
            } catch (_: SerializationException) {
                Opened.Refused("unreadable manifest")
            } catch (_: IOException) {
                Opened.Refused("unreadable manifest")
            }
        }

        private fun parse(root: File): ModelFolder {
            // The reference tensors are little-endian, like every phone this app supports.
            need(ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN, "byte order")
            val manifest = json(File(root, MANIFEST))
            need(manifest["version"].int() == 1, "manifest version")
            need(manifest.at("image", "colour").text() == "RGB", "image colour")
            need(manifest.at("image", "range").numbers() == listOf(0.0, 1.0), "image range")
            need(manifest.at("image", "layout").text() == "NCHW", "image layout")
            need(manifest.at("image", "normalisation").text() == "in graph", "image normalisation")
            need(manifest.at("prompt", "frame").text() == PROMPT_FRAME, "prompt frame")
            need(manifest.at("prompt", "labels") == PROMPT_LABELS, "prompt labels")
            need(manifest.at("masks", "values").text() == "raw logits", "mask values")
            need(
                (manifest.at("masks", "candidate_order") as? JsonArray)?.map { it.text() } == CANDIDATE_ORDER,
                "mask order",
            )
            val points = manifest.at("prompt", "points").int() ?: 0
            need(points in 2..MAX_POINTS, "prompt slots")

            val encoder = graph(manifest, "encoder", listOf("image"), listOf("image_embeddings"))
            val decoder = graph(
                manifest, "decoder", listOf("image_embeddings", "point_coords", "point_labels"),
                listOf("masks", "scores"),
            )
            val shapes = mapOf(
                "image" to MobileSamAbi.IMAGE_SHAPE, "image_embeddings" to MobileSamAbi.EMBEDDING_SHAPE,
                "point_coords" to listOf(1, points, 2), "point_labels" to listOf(1, points),
                "masks" to MobileSamAbi.MASKS_SHAPE, "scores" to MobileSamAbi.SCORES_SHAPE,
            )
            for ((role, tensor) in encoder.roles + decoder.roles) need(tensor.shape == shapes[role], "$role shape")
            need(encoder.roles.getValue("image_embeddings").shape == MobileSamAbi.EMBEDDING_SHAPE, "embedding shape")
            val abi = MobileSamAbi(
                encoder.name("image"), encoder.name("image_embeddings"), decoder.name("image_embeddings"),
                decoder.name("point_coords"), decoder.name("point_labels"), decoder.name("masks"),
                decoder.name("scores"), points,
            )
            val pins = mapOf(ModelId.MOBILESAM_ENC to encoder.pin, ModelId.MOBILESAM_DEC to decoder.pin)
            for (pin in pins.values) need(File(root, pin.file).isFile, "${pin.file} missing")

            // Without a reference no backend may run (decision 0005).
            need(File(root, REFERENCE).isFile, "$REFERENCE missing")
            val reference = json(File(root, REFERENCE))
            need(reference["version"].int() == 1, "reference version")
            need(reference.at("preprocessing", "revision").int() == PREPROCESSING, "reference preprocessing")
            for ((name, pin) in listOf("encoder" to encoder.pin, "decoder" to decoder.pin)) {
                need(reference.at("models", name, "sha256").text() == pin.sha256.hex, "reference is for another $name")
            }
            val tensors = shapes.mapValues { (role, shape) ->
                val entry = reference.at("tensors", role)
                need(entry.at("dtype").text() == "float32" && entry.at("byte_order").text() == "little", "$role type")
                need(entry.at("shape").ints() == shape, "reference $role shape")
                Bin(fileName(entry.at("file")), sha(entry.at("sha256")), shape)
            }
            val usable = (reference["usable_as_reference"] as? JsonPrimitive)?.booleanOrNull == true
            return ModelFolder(root, abi, pins, tensors, usable)
        }

        private class TensorEntry(val name: String, val shape: List<Int>)

        private class Graph(val pin: Pin, val roles: Map<String, TensorEntry>) {
            fun name(role: String) = roles.getValue(role).name
        }

        private fun graph(manifest: JsonObject, key: String, inputs: List<String>, outputs: List<String>): Graph {
            val entry = manifest.at("files", key)
            val roles = entry.at("roles") as? JsonObject
            need(roles?.keys == (inputs + outputs).toSet(), "$key roles")
            fun bind(side: String, wanted: List<String>): Map<String, TensorEntry> {
                val listed = (entry.at(side) as? JsonArray).orEmpty().associate { tensor ->
                    val shape = tensor.at("shape").ints()
                    need(tensor.at("dtype").text() == "float32", "$key $side type")
                    need(shape != null && shape == tensor.at("shape_signature").ints(), "$key $side is not fixed")
                    tensor.at("name").text().orEmpty() to checkNotNull(shape)
                }
                val bound = wanted.associateWith { roles?.get(it).text().orEmpty() }
                need(bound.values.toSet() == listed.keys && listed.size == wanted.size, "$key $side names")
                return bound.mapValues { (_, name) -> TensorEntry(name, listed.getValue(name)) }
            }
            val pin = Pin(fileName(entry.at("file")), sha(entry.at("sha256")))
            return Graph(pin, bind("inputs", inputs) + bind("outputs", outputs))
        }

        private fun json(file: File): JsonObject {
            need(file.length() <= MAX_JSON_BYTES, "${file.name} size")
            return Json.parseToJsonElement(file.readText()) as? JsonObject ?: throw Mismatch("${file.name} layout")
        }

        private fun need(met: Boolean, what: String) {
            if (!met) throw Mismatch(what)
        }

        private fun fileName(value: JsonElement?): String {
            val name = value.text().orEmpty()
            need(FILE_NAME.matches(name), "file name")
            return name
        }

        private fun sha(value: JsonElement?): Sha256 {
            val hex = value.text().orEmpty()
            need(SHA256.matches(hex), "sha256")
            return Sha256(hex)
        }

        private fun JsonElement?.at(vararg path: String): JsonElement? =
            path.fold(this) { node, key -> (node as? JsonObject)?.get(key) }

        private fun JsonElement?.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun JsonElement?.int() = (this as? JsonPrimitive)?.intOrNull

        private fun JsonElement?.numbers() = (this as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull }

        private fun JsonElement?.ints() = (this as? JsonArray)?.map { it.int() ?: return null }

        private val FILE_NAME = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]*")
        private val SHA256 = Regex("[0-9a-f]{64}")
        private const val PREPROCESSING = 1
        private const val MAX_POINTS = 64
        private const val PROMPT_FRAME = "encoder input pixels, 1024 x 1024, x then y"
        private val CANDIDATE_ORDER = listOf("single", "multimask_1", "multimask_2", "multimask_3")
        private val PROMPT_LABELS = JsonObject(
            mapOf("padding" to -1, "negative" to 0, "positive" to 1, "box_top_left" to 2, "box_bottom_right" to 3)
                .mapValues { JsonPrimitive(it.value) },
        )
    }
}
