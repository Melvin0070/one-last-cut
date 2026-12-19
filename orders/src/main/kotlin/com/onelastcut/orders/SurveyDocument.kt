package com.onelastcut.orders

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TagId
import com.onelastcut.core.model.Um
import java.security.MessageDigest
import java.util.Collections
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

@JvmInline
value class MicroDeg(val value: Long)

data class SurveyRecord(val id: SurveyId, val name: String, val createdMs: Long, val document: SurveyDocument)

/** Already quantized per architecture §5, from the accepted fit and its matching photo anchor. */
data class SurveyDocument(
    /** Unordered tag pairs written as ascending ids separated by a dot, e.g. `0.3`. */
    val distances: Map<String, Um>,
    val checkBars: Map<TagId, Um>,
    val centres: Map<TagId, PointUm>,
    val rotations: Map<TagId, MicroDeg>,
    val anchorPhotoHash: Sha256,
    val rms: Um,
    /** Signed fitted-minus-measured distance, keyed the same way as [distances]. */
    val residuals: Map<String, Um>,
)

internal const val TAG_SIZE_UM = 120_000L
internal const val TAG_FAMILY = "36h11"
private const val MAX_CANON_INT = 9_007_199_254_740_991L
private const val VERSION = 1L
private val tags = (0..5).map(::TagId).toSet()
private val requiredPairs = setOf("0.1", "0.3", "0.4", "1.2", "1.3", "1.4", "1.5", "2.4", "2.5", "3.4", "4.5")
private val allPairs = requiredPairs + setOf("0.2", "0.5", "2.3", "3.5")

internal fun SurveyRecord.hasValidMetadata(): Boolean = id.value.isNotBlank() && id.value.isWellFormed() &&
    name.isNotBlank() && name.isWellFormed() && createdMs in 0..MAX_CANON_INT

internal fun SurveyDocument.isValid(): Boolean =
    (distances.keys == requiredPairs || distances.keys == allPairs) &&
        distances.values.all { it.value in 1..1_000_000_000 } &&
        checkBars.keys == tags && checkBars.values.all { it.value in 99_500..100_500 } &&
        centres.keys == tags && centres.values.all { it.x.value.isCanonicalInt() && it.y.value.isCanonicalInt() } &&
        rotations.keys == tags && rotations.values.all { it.value.isCanonicalInt() } &&
        anchorPhotoHash.hex.length == 64 && anchorPhotoHash.hex.all { it in "0123456789abcdef" } &&
        rms.value in 0..1000 && residuals.keys == distances.keys && residuals.values.all { it.value in -1000..1000 }

private fun Long.isCanonicalInt() = this in -MAX_CANON_INT..MAX_CANON_INT

private fun String.isWellFormed(): Boolean = codePoints().noneMatch { it in 0xD800..0xDFFF }

internal fun SurveyDocument.snapshot(): SurveyDocument = copy(
    distances = distances.frozen(), checkBars = checkBars.frozen(), centres = centres.frozen(),
    rotations = rotations.frozen(), residuals = residuals.frozen(),
)

private fun <K, V> Map<K, V>.frozen(): Map<K, V> = Collections.unmodifiableMap(LinkedHashMap(this))

// Only this survey document is supported. Its restricted key/value domain needs no generic canonicalizer.
internal fun SurveyDocument.canonicalJson(): String = buildJsonObject {
    put("anchorPhotoHash", anchorPhotoHash.hex)
    put(
        "centresUm",
        tagObject(centres) { point ->
            buildJsonArray {
                add(JsonPrimitive(point.x.value))
                add(JsonPrimitive(point.y.value))
            }
        },
    )
    put("checkBarsUm", tagObject(checkBars) { JsonPrimitive(it.value) })
    put("distancesUm", lengthObject(distances))
    put("residualsUm", lengthObject(residuals))
    put("rmsUm", rms.value)
    put("rotationsMicroDeg", tagObject(rotations) { JsonPrimitive(it.value) })
    put("v", VERSION)
}.toString()

private fun <V> tagObject(values: Map<TagId, V>, element: (V) -> JsonElement): JsonObject =
    buildJsonObject {
        values.entries.sortedBy { it.key.value }.forEach { (id, value) -> put(id.value.toString(), element(value)) }
    }

private fun lengthObject(values: Map<String, Um>): JsonObject = buildJsonObject {
    values.toSortedMap().forEach { (key, value) -> put(key, value.value) }
}

internal fun parseSurveyDocument(text: String): SurveyDocument? = try {
    val json = Json.parseToJsonElement(text).jsonObject
    if (json.getValue("v").jsonPrimitive.long != VERSION) {
        null
    } else {
        SurveyDocument(
            distances = json.lengths("distancesUm"),
            checkBars = json.tagValues("checkBarsUm") { Um(it.jsonPrimitive.long) },
            centres = json.tagValues("centresUm") { element ->
                val xy = element.jsonArray
                require(xy.size == 2)
                PointUm(Um(xy[0].jsonPrimitive.long), Um(xy[1].jsonPrimitive.long))
            },
            rotations = json.tagValues("rotationsMicroDeg") { MicroDeg(it.jsonPrimitive.long) },
            anchorPhotoHash = Sha256(requireNotNull(json.getValue("anchorPhotoHash").jsonPrimitive.contentOrNull)),
            rms = Um(json.getValue("rmsUm").jsonPrimitive.long),
            residuals = json.lengths("residualsUm"),
        ).takeIf { it.isValid() && it.canonicalJson() == text }?.snapshot()
    }
} catch (_: IllegalArgumentException) {
    null
} catch (_: IllegalStateException) {
    null
} catch (_: NoSuchElementException) {
    null
}

private fun JsonObject.lengths(key: String): Map<String, Um> =
    getValue(key).jsonObject.mapValues { Um(it.value.jsonPrimitive.long) }

private fun <V> JsonObject.tagValues(key: String, convert: (JsonElement) -> V): Map<TagId, V> =
    getValue(key).jsonObject.entries.associate { (id, element) -> TagId(id.toInt()) to convert(element) }

internal fun String.surveyDigest(): Sha256 {
    val bytes = MessageDigest.getInstance("SHA-256").digest(encodeToByteArray())
    return Sha256(bytes.toHexString())
}
