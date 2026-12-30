package com.onelastcut.orders

import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.KeyId
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StatedBasis
import kotlin.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

private const val VERSION = 1

// Optional fields are omitted rather than written as null (06 §5), and decode back to null.
private val payloadJson = Json {
    encodeDefaults = true
    explicitNulls = false
}

/** The phone-clock facts hashed into every event body (06 §2.5): boot count, `elapsedRealtime`, UTC offset. */
internal data class ClockStamp(val boot: Int, val elapsedMs: Long, val tzMin: Int)

/** The hashed event body of 06 §5 step 2, decoded. */
internal data class EventBody(
    val appVersion: Long,
    val clock: ClockStamp,
    val kid: KeyId?,
    val orderId: OrderId,
    val payloadHash: Sha256,
    val prev: Sha256,
    val seq: Int,
    val timeMs: Long,
    val type: EventType,
)

internal object EventCodec {
    /** Canonical payload bytes. The payload's own class picks the fields; replay checks it matches the event type. */
    fun encodePayload(payload: Payload): ByteArray {
        val fields = payloadJson.encodeToJsonElement(serializerOf(payload), payload).jsonObject
        return Canon.write(JsonObject(fields + ("v" to JsonPrimitive(VERSION))))
    }

    fun encodeBasis(basis: StatedBasis): JsonElement =
        payloadJson.encodeToJsonElement(StatedBasis.serializer(), basis)

    /** Null when the bytes are not a version-1 payload of this event type. Does not check canonical form. */
    fun decodePayload(type: EventType, bytes: ByteArray): Payload? {
        val fields = (Canon.parse(bytes) as? JsonObject) ?: return null
        if ((fields["v"] as? JsonPrimitive)?.intOrNull != VERSION) return null
        return try {
            payloadJson.decodeFromJsonElement(serializerOf(type), JsonObject(fields - "v"))
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun encodeBody(body: EventBody): ByteArray = Canon.write(
        buildJsonObject {
            put("av", body.appVersion)
            put(
                "clk",
                buildJsonObject {
                    put("boot", body.clock.boot)
                    put("elMs", body.clock.elapsedMs)
                    put("tzMin", body.clock.tzMin)
                },
            )
            body.kid?.let { put("kid", it.value) }
            put("order", body.orderId.value)
            put("ph", body.payloadHash.hex)
            put("prev", body.prev.hex)
            put("seq", body.seq)
            put("t", body.timeMs)
            put("type", body.type.name)
            put("v", VERSION)
        },
    )

    /** Null when the bytes are not a version-1 body. Does not check canonical form. */
    fun decodeBody(bytes: ByteArray): EventBody? {
        val o = Canon.parse(bytes) as? JsonObject ?: return null
        val clk = o["clk"] as? JsonObject ?: return null
        if (o.int("v") != VERSION) return null
        val type = EventType.entries.firstOrNull { it.name == o.string("type") } ?: return null
        return EventBody(
            appVersion = o.long("av") ?: return null,
            clock = ClockStamp(
                clk.int("boot") ?: return null, clk.long("elMs") ?: return null, clk.int("tzMin") ?: return null,
            ),
            kid = o.string("kid")?.let(::KeyId),
            orderId = OrderId(o.string("order") ?: return null),
            payloadHash = Sha256(o.string("ph") ?: return null),
            prev = Sha256(o.string("prev") ?: return null),
            seq = o.int("seq") ?: return null,
            timeMs = o.long("t") ?: return null,
            type = type,
        )
    }

    fun time(body: EventBody): Instant = Instant.fromEpochMilliseconds(body.timeMs)

    private fun JsonObject.long(key: String): Long? = (get(key) as? JsonPrimitive)?.takeUnless {
        it.isString
    }?.longOrNull
    private fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    @Suppress("UNCHECKED_CAST")
    private fun serializerOf(payload: Payload): KSerializer<Payload> = when (payload) {
        is Payload.ConsentTicked -> Payload.ConsentTicked.serializer()
        is Payload.IntakeCaptured -> Payload.IntakeCaptured.serializer()
        is Payload.FlawAdded -> Payload.FlawAdded.serializer()
        is Payload.ClothConfirmed -> Payload.ClothConfirmed.serializer()
        is Payload.OrderEntered -> Payload.OrderEntered.serializer()
        is Payload.BoardComputed -> Payload.BoardComputed.serializer()
        is Payload.OptionChosen -> Payload.OptionChosen.serializer()
        is Payload.ApprovalShown -> Payload.ApprovalShown.serializer()
        is Payload.Approved -> Payload.Approved.serializer()
        is Payload.RefusedByCustomer -> Payload.RefusedByCustomer.serializer()
        is Payload.ApprovedRemotely -> Payload.ApprovedRemotely.serializer()
        is Payload.CardIssued -> Payload.CardIssued.serializer()
        is Payload.CutRecorded -> Payload.CutRecorded.serializer()
        is Payload.Replanned -> Payload.Replanned.serializer()
        is Payload.StalePlanRefused -> Payload.StalePlanRefused.serializer()
        is Payload.OrderCompleted -> Payload.OrderCompleted.serializer()
        is Payload.OrderStopped -> Payload.OrderStopped.serializer()
        is Payload.ManualIntake -> Payload.ManualIntake.serializer()
        is Payload.MarkingProgressed -> Payload.MarkingProgressed.serializer()
        is Payload.OrderImported -> Payload.OrderImported.serializer()
        is Payload.CutDisputed -> Payload.CutDisputed.serializer()
        is Payload.CutChecked -> Payload.CutChecked.serializer()
        is Payload.RemnantIntake -> Payload.RemnantIntake.serializer()
    } as KSerializer<Payload>

    private fun serializerOf(type: EventType): KSerializer<out Payload> = when (type) {
        EventType.CONSENT_TICKED -> Payload.ConsentTicked.serializer()
        EventType.INTAKE_CAPTURED -> Payload.IntakeCaptured.serializer()
        EventType.FLAW_ADDED -> Payload.FlawAdded.serializer()
        EventType.CLOTH_CONFIRMED -> Payload.ClothConfirmed.serializer()
        EventType.ORDER_ENTERED -> Payload.OrderEntered.serializer()
        EventType.BOARD_COMPUTED -> Payload.BoardComputed.serializer()
        EventType.OPTION_CHOSEN -> Payload.OptionChosen.serializer()
        EventType.APPROVAL_SHOWN -> Payload.ApprovalShown.serializer()
        EventType.APPROVED -> Payload.Approved.serializer()
        EventType.REFUSED -> Payload.RefusedByCustomer.serializer()
        EventType.APPROVED_REMOTELY -> Payload.ApprovedRemotely.serializer()
        EventType.CARD_ISSUED -> Payload.CardIssued.serializer()
        EventType.CUT_RECORDED -> Payload.CutRecorded.serializer()
        EventType.REPLANNED -> Payload.Replanned.serializer()
        EventType.STALE_PLAN_REFUSED -> Payload.StalePlanRefused.serializer()
        EventType.ORDER_COMPLETED -> Payload.OrderCompleted.serializer()
        EventType.ORDER_STOPPED -> Payload.OrderStopped.serializer()
        EventType.MANUAL_INTAKE -> Payload.ManualIntake.serializer()
        EventType.MARKING_PROGRESSED -> Payload.MarkingProgressed.serializer()
        EventType.ORDER_IMPORTED -> Payload.OrderImported.serializer()
        EventType.CUT_DISPUTED -> Payload.CutDisputed.serializer()
        EventType.CUT_CHECKED -> Payload.CutChecked.serializer()
        EventType.REMNANT_INTAKE -> Payload.RemnantIntake.serializer()
    }
}
