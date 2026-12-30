package com.onelastcut.orders

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.room3.Room
import androidx.room3.useWriterConnection
import com.onelastcut.core.model.Appended
import com.onelastcut.core.model.BlobRole
import com.onelastcut.core.model.BlobSource
import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.CardDoc
import com.onelastcut.core.model.ChainFault
import com.onelastcut.core.model.ChainStatus
import com.onelastcut.core.model.ChainWarning
import com.onelastcut.core.model.EventDraft
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.FlawPhase
import com.onelastcut.core.model.KeyId
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.OrderStore
import com.onelastcut.core.model.OrderSummary
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StoredDoc
import com.onelastcut.core.model.SurveyId
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.TimeZone
import java.util.UUID
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val STRONGBOX_CANNOT_SIGN = "StrongBox could not sign"
internal const val ORDER_STORE_DATABASE_FILE = "olc-orders.db"

/**
 * The order store for the app. Call once and keep the instance for the process; close it only when nothing else will
 * call it. `surveyHash` gives the stored hash of a table survey (06 §2.3), which the store copies into each intake
 * event; an unknown survey makes that append throw. `shopName` is the name printed on cards built by [OrderStore.cardDoc].
 * `keys` signs the approvals.
 */
fun openOrderStore(
    context: Context,
    surveyHash: suspend (SurveyId) -> Sha256?,
    shopName: suspend () -> String,
    keys: ApprovalKeys = KeystoreKeys(context),
): RoomOrderStore {
    val app = context.applicationContext
    val version = app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode
    return openOrderStore(
        app.getDatabasePath(ORDER_STORE_DATABASE_FILE), app.filesDir, app.cacheDir, surveyHash, shopName, version, keys,
    ) { at ->
        ClockStamp(
            Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0),
            SystemClock.elapsedRealtime(),
            TimeZone.getDefault().getOffset(at.toEpochMilliseconds()) / 60_000,
        )
    }
}

internal fun openOrderStore(
    database: File,
    filesDir: File,
    cacheDir: File,
    surveyHash: suspend (SurveyId) -> Sha256?,
    shopName: suspend () -> String,
    appVersion: Long,
    keys: ApprovalKeys,
    stamp: (Instant) -> ClockStamp,
): RoomOrderStore = RoomOrderStore(
    Room.databaseBuilder<OrderStoreDatabase>(database.absolutePath).addCallback(OrderStoreSchema).build(),
    filesDir, cacheDir, surveyHash, shopName, appVersion, keys, stamp,
)

/**
 * One committed step with its payload, hashes filled in. Not evidence that the chain verifies.
 */
data class RecordedEvent(val event: OrderEvent, val payload: Payload)

/**
 * [OrderStore] on Room and content-addressed files (06 §2 to §9). Each event's payload and body are canonical JSON
 * (06 §5); `payloadHash` and `eventHash` are SHA-256 of those exact bytes, and the body carries the previous
 * `eventHash`, so `verify` detects any edited payload, body, link, missing step or (in deep mode) document.
 *
 * The types of 06 §6 are signed over the exact body bytes with the phone's current [ApprovalKeys] key, so one signature
 * covers the order id, the step's payload and, through `prev`, every step before it. The key is made at the first such
 * step. If it has gone, the next one takes over and the old row says why. If none can be made or used, the step is
 * still recorded, with `keyLevel` [KeyLevel.NONE], and `verify` warns [ChainWarning.UNSIGNED_APPROVAL]; [approval] is
 * what keeps such an approval from being marked. `inputsHash` covers the cloth and pieces refs and the latest order entry, not the guard, which no payload
 * records. Order deletion does not reach the separate run-log database. The card document holds the record's fields;
 * drawing it (T-606) is elsewhere.
 */
class RoomOrderStore internal constructor(
    private val database: OrderStoreDatabase,
    private val filesDir: File,
    private val cacheDir: File,
    private val surveyHash: suspend (SurveyId) -> Sha256?,
    private val shopName: suspend () -> String,
    private val appVersion: Long,
    private val keys: ApprovalKeys,
    private val stamp: (Instant) -> ClockStamp,
) : OrderStore, AutoCloseable {
    private val dao = database.store()
    private val lock = Mutex()
    private val changes = MutableStateFlow(0L)

    /** Why the last step that should have been signed was not. Null once one is. */
    @Volatile
    var signingFault: String? = null
        private set

    private class Stored(val row: StoreEventRow, val body: EventBody, val payload: Payload, val event: OrderEvent)

    override suspend fun open(consent: EventDraft): OrderId = lock.withLock {
        check(consent.type == EventType.CONSENT_TICKED) { "An order opens with consent, not ${consent.type}" }
        val id = OrderId(UUID.randomUUID().toString())
        add(id, null, emptyList(), consent)
        id
    }

    /**
     * Opens an order that was saved before the store held it. It keeps its old id, so a second import of the same order
     * throws instead of making a copy.
     */
    suspend fun openImported(id: OrderId, imported: EventDraft): Appended = lock.withLock {
        check(imported.type == EventType.ORDER_IMPORTED) { "An import opens with ORDER_IMPORTED, not ${imported.type}" }
        require(UUID.fromString(id.value).toString() == id.value) { "An order id is a UUID" }
        check(dao.order(id.value) == null) { "Order $id is already in the store" }
        add(id, null, emptyList(), imported)
    }

    /** Every step in order, or null when the stored steps do not decode or do not follow one another. */
    suspend fun history(orderId: OrderId): List<RecordedEvent>? {
        val rows = dao.events(orderId.value)
        val steps = decoded(orderId, rows)
        if (steps.isEmpty() || steps.size != rows.size) return null
        val replay = replayOrder(orderId, steps.map { ReplayInput(it.event, it.payload) })
        if (replay is ReplayResult.Rejected) return null
        return steps.map { RecordedEvent(it.event, it.payload) }
    }

    /** Input typed but not yet committed as a step. It outlives the process, is never hashed and goes with the order. */
    suspend fun draft(orderId: OrderId): String? = dao.draft(orderId.value)

    suspend fun setDraft(orderId: OrderId, json: String?, at: Instant): Unit = lock.withLock {
        checkNotNull(dao.order(orderId.value)) { "No order $orderId" }
        if (json == null) {
            dao.deleteDraft(orderId.value)
        } else {
            dao.putDraft(StoreDraftRow(orderId.value, json, at.toEpochMilliseconds()))
        }
    }

    override suspend fun append(orderId: OrderId, draft: EventDraft): Appended = lock.withLock {
        val order = checkNotNull(dao.order(orderId.value)) { "No order $orderId" }
        val history = committed(orderId)
        check(history.size == order.headSeq + 1) { "Order $orderId does not match its head; verify it" }
        add(orderId, order, history, draft)
    }

    override suspend fun delete(orderId: OrderId) = lock.withLock {
        val order = dao.order(orderId.value) ?: return@withLock
        remove(listOf(order), "ONE")
    }

    /** One transaction for every order, then their files. Each leaves a receipt that names no customer. */
    suspend fun deleteAll() = lock.withLock {
        remove(dao.orders(), "ALL")
        withContext(Dispatchers.IO) {
            removeTree(ordersDir())
            removeTree(cacheDir.toPath().resolve("previews"))
            removeTree(cacheDir.toPath().resolve("exports"))
        }
    }

    private suspend fun remove(orders: List<StoreOrderRow>, scope: String) {
        dao.deleteOrders(orders, scope, Clock.System.now().toEpochMilliseconds())
        database.useWriterConnection { it.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { query -> query.step() } }
        withContext(Dispatchers.IO) {
            for (order in orders) {
                removeTree(ordersDir().resolve(order.orderId))
                removeTree(cacheDir.toPath().resolve("previews").resolve(order.orderId))
                removeTree(cacheDir.toPath().resolve("exports").resolve(order.orderNo.toString()))
            }
        }
        changes.update { it + 1 }
    }

    /** Compaction for one document (06 §9): the file goes, the row keeps its hash and reads back as pruned. */
    suspend fun prune(orderId: OrderId, hash: Sha256, at: Instant) = lock.withLock {
        val blob = checkNotNull(dao.blob(orderId.value, hash.hex)) { "No document $hash" }
        dao.prune(orderId.value, hash.hex, at.toEpochMilliseconds())
        withContext(Dispatchers.IO) { Files.deleteIfExists(filesDir.toPath().resolve(blob.path)) }
        changes.update { it + 1 }
    }

    override suspend fun setLabel(orderId: OrderId, label: String?) = lock.withLock {
        check(dao.setLabel(orderId.value, label) == 1) { "No order $orderId" }
        changes.update { it + 1 }
    }

    override suspend fun cardDoc(orderId: OrderId, forSeq: Int): CardDoc {
        val order = checkNotNull(dao.order(orderId.value)) { "No order $orderId" }
        return card(order, committed(orderId), forSeq, shopName(), printedLabel(order))
    }

    /**
     * The card for one step with the shop name and label as they will be printed. A card already made with the same
     * details is returned again, with no new step.
     */
    suspend fun issueCard(orderId: OrderId, forSeq: Int, shopName: String, orderLabel: String): IssuedCard =
        lock.withLock {
            val order = checkNotNull(dao.order(orderId.value)) { "No order $orderId" }
            val history = committed(orderId)
            val doc = card(order, history, forSeq, shopName, orderLabel)
            if (history.none { it.isCard(forSeq, doc.hash) }) {
                val issued = Payload.CardIssued(forSeq, shopName, orderLabel)
                add(orderId, order, history, EventDraft(EventType.CARD_ISSUED, Clock.System.now(), issued))
            }
            IssuedCard(CardCode(history[forSeq].event.eventHash, doc.hash), doc)
        }

    private fun Stored.isCard(forSeq: Int, hash: Sha256) =
        payload is Payload.CardIssued && payload.forSeq == forSeq && payload.refs[BlobRole.CARD] == hash

    /** Checks the whole record, documents included, and then the approval that stands in it. */
    suspend fun approval(orderId: OrderId): ApprovalCheck = lock.withLock {
        val status = verify(orderId, deep = true)
        if (status is ChainStatus.Broken) return@withLock ApprovalCheck.NotVerified(status)
        val history = committed(orderId)
        val seq = approvalSeq(orderId, history) ?: return@withLock ApprovalCheck.None
        val step = history[seq]
        val kid = step.event.kid ?: return@withLock ApprovalCheck.Unsigned(seq)
        val fallback = dao.keys().firstOrNull { it.kid == kid.value }?.fallback
        ApprovalCheck.Signed(seq, step.event.eventHash, kid, checkNotNull(step.payload.keyLevel), fallback)
    }

    /** The key the next signed step will use, or null before the first one and after one is lost for good. */
    suspend fun signingKey(): SigningKey? = dao.keys().firstOrNull { it.retiredMs == null }
        ?.let { SigningKey(KeyId(it.kid), KeyLevel.valueOf(it.securityLevel), it.fallback) }

    /** True when this phone made the key that signed the file. The whole key is compared, not its short id. */
    suspend fun isOwnKey(proof: ProofCheck.Valid): Boolean =
        dao.keys().any { it.spki.contentEquals(proof.spki.value) }

    private fun approvalSeq(orderId: OrderId, history: List<Stored>): Int? {
        val replay = replayOrder(orderId, history.map { ReplayInput(it.event, it.payload) })
        return (replay as? ReplayResult.Projected)?.order?.approvalSeq
    }

    /** Looks a scanned card up in this phone's record (06 §7). It checks the code, not the printed picture or words. */
    suspend fun checkCard(text: String): CardCheck = lock.withLock {
        val code = CardCode.parse(text) ?: return@withLock CardCheck.NotACard
        val place = dao.eventByHash(code.eventHash.hex) ?: return@withLock CardCheck.NotFound
        val id = OrderId(place.orderId)
        val order = checkNotNull(dao.order(place.orderId)) { "Step without an order" }
        val status = verify(id, deep = true)
        if (status is ChainStatus.Broken) return@withLock CardCheck.NotVerified(order.orderNo, status)
        val history = committed(id)
        val issued = history.firstOrNull { it.isCard(place.seq, code.cardHash) }?.payload as? Payload.CardIssued
        val rebuilt = issued?.let { card(order, history, place.seq, it.shopName, it.orderLabel).hash }
        if (rebuilt != code.cardHash) return@withLock CardCheck.DetailsDiffer(order.orderNo)
        val step = history[place.seq]
        CardCheck.Matches(
            id, order.orderNo, step.event.type, step.event.time, code.eventHash, step.event.kid, step.payload.keyLevel,
            stands = approvalSeq(id, history) == place.seq,
        )
    }

    /** A file that shows another phone who signed the step at `seq`, for [checkProof]. Null if nobody did. */
    suspend fun proof(orderId: OrderId, seq: Int): Bytes? {
        val row = checkNotNull(dao.events(orderId.value).getOrNull(seq)) { "No event $seq" }
        val kid = EventCodec.decodeBody(row.body)?.kid ?: return null
        val key = dao.keys().firstOrNull { it.kid == kid.value } ?: return null
        return Bytes(writeProof(kid, key.spki, row.body, row.payload, row.signature ?: return null))
    }

    override fun orders(): Flow<List<OrderSummary>> = changes.map { dao.orders().map(::summary) }

    override fun order(orderId: OrderId): Flow<OrderSummary> =
        changes.mapNotNull { dao.order(orderId.value)?.let(::summary) }.distinctUntilChanged()

    /** Stops before the first step that cannot be decoded; [verify] names it. */
    override fun timeline(orderId: OrderId): Flow<List<OrderEvent>> =
        changes.map { decoded(orderId).map(Stored::event) }.distinctUntilChanged()

    override suspend fun payload(orderId: OrderId, seq: Int): Payload {
        val row = checkNotNull(dao.events(orderId.value).getOrNull(seq)) { "No event $seq" }
        val body = checkNotNull(EventCodec.decodeBody(row.body)) { "Event $seq is damaged" }
        return checkNotNull(EventCodec.decodePayload(body.type, row.payload)) { "Event $seq is damaged" }
    }

    override suspend fun read(orderId: OrderId, hash: Sha256): StoredDoc {
        val blob = checkNotNull(dao.blob(orderId.value, hash.hex)) { "No document $hash" }
        return blob.prunedMs?.let { StoredDoc.Pruned(Instant.fromEpochMilliseconds(it)) }
            ?: StoredDoc.Present(FileRef(blob.path))
    }

    override suspend fun verify(orderId: OrderId, deep: Boolean): ChainStatus {
        val order = checkNotNull(dao.order(orderId.value)) { "No order $orderId" }
        val rows = dao.events(orderId.value)
        val blobs = dao.blobs(orderId.value).associateBy { it.hash }
        val known = dao.keys().associateBy { it.kid }
        val warnings = linkedSetOf<ChainWarning>()
        val history = mutableListOf<ReplayInput>()
        var prev = ZERO
        var prevBody: EventBody? = null
        var failure: ChainStatus.Broken? = null
        for ((i, row) in rows.withIndex()) {
            failure = inspect(i, row, orderId, prev, blobs, known, deep, warnings)
            if (failure != null) break
            val body = checkNotNull(EventCodec.decodeBody(row.body))
            val payload = checkNotNull(EventCodec.decodePayload(body.type, row.payload))
            prevBody?.let {
                if (it.clock.boot == body.clock.boot &&
                    jumped(it, body)
                ) {
                    warnings += ChainWarning.CLOCK_JUMP
                }
            }
            history += ReplayInput(event(row, body, payload), payload)
            prev = Sha256(row.eventHash)
            prevBody = body
        }
        val replay = if (history.isEmpty()) null else replayOrder(orderId, history)
        if (replay is ReplayResult.Rejected) {
            return broken(replay.seq, ChainFault.BAD_ORDER, history[replay.seq].event.type)
        }
        if (failure != null) return failure
        if (rows.isEmpty()) return broken(0, ChainFault.SEQ_GAP, null)
        if (order.headSeq != rows.size - 1 || order.headHash != prev.hex) {
            return broken(minOf(order.headSeq, rows.size), ChainFault.HEAD_MISMATCH, null)
        }
        return ChainStatus.Ok(prev, rows.count { it.signature != null }, warnings.toList())
    }

    override suspend fun recover() = lock.withLock {
        val live = dao.orders().associateBy { it.orderId }
        withContext(Dispatchers.IO) {
            val folders = ordersDir().toFile().listFiles().orEmpty()
            for (folder in folders) {
                if (folder.name !in live) {
                    removeTree(folder.toPath())
                    continue
                }
                removeTree(folder.toPath().resolve("tmp"))
                val owned = dao.blobs(folder.name).map { filesDir.toPath().resolve(it.path).normalize() }.toSet()
                folder.resolve("blobs").listFiles().orEmpty()
                    .filter { it.toPath().normalize() !in owned }
                    .forEach { removeTree(it.toPath()) }
            }
            removeTree(cacheDir.toPath().resolve("exports"))
        }
    }

    override fun close() = database.close()

    /** The step an interrupted order resumes at, from its committed events alone. */
    internal suspend fun resumeStep(orderId: OrderId): ResumeStep? {
        val history = decoded(orderId).map { ReplayInput(it.event, it.payload) }
        if (history.isEmpty()) return null
        return (replayOrder(orderId, history) as? ReplayResult.Projected)?.order?.resume
    }

    private suspend fun add(id: OrderId, order: StoreOrderRow?, history: List<Stored>, draft: EventDraft): Appended {
        val seq = history.size
        val given = draft.payload.refs
        check(draft.docs.keys.none { it in given }) { "A role is both given and supplied" }
        if (given.isNotEmpty()) {
            val held = dao.blobs(id.value).map { it.hash }.toSet()
            given.forEach { (role, hash) -> check(hash.hex in held) { "No document $hash for $role in $id" } }
        }
        val contents = withContext(Dispatchers.IO) { draft.docs.mapValues { it.value.read() } }.toMutableMap()
        val payload = draft.payload
        if (payload is Payload.CardIssued) {
            val owner = checkNotNull(order) { "A card needs an order" }
            contents[BlobRole.CARD] = card(owner, history, payload.forSeq, payload.shopName, payload.orderLabel)
                .canonical.value
        }
        val refs = given + contents.mapValues { sha256(it.value) }
        val (row, body, stored) = if (draft.type in signedTypes) {
            signed(id, draft, refs, history)
        } else {
            compose(id, draft, refs, history, null)
        }
        val event = event(row, body, stored).copy(refs = refs)
        val replay = replayOrder(id, history.map { ReplayInput(it.event, it.payload) } + ReplayInput(event, stored))
        if (replay is ReplayResult.Rejected) {
            error("${draft.type} cannot follow ${history.map { it.event.type }} (${replay.fault})")
        }
        val state = (replay as ReplayResult.Projected).order.state

        val blobs = withContext(Dispatchers.IO) { write(id, seq, contents.values) }
        val at = body.timeMs
        val projection = StoreOrderRow(id.value, 0, order?.label, state.name, seq, row.eventHash, at, at)
        val expected = order?.let { it.headSeq to it.headHash }
        check(dao.commit(projection, expected, row, blobs) is Commit.Stored) { "Order $id moved on while appending" }
        changes.update { it + 1 }
        return Appended(event, refs)
    }

    private data class Composed(val row: StoreEventRow, val body: EventBody, val payload: Payload)

    /** One step's exact bytes. The key is named in the payload and the body, so it is chosen before they are signed. */
    private suspend fun compose(
        id: OrderId,
        draft: EventDraft,
        refs: Map<String, Sha256>,
        history: List<Stored>,
        key: SigningKeyRow?,
    ): Composed {
        val level = key?.let { KeyLevel.valueOf(it.securityLevel) } ?: KeyLevel.NONE
        val payloadBytes = EventCodec.encodePayload(fill(draft.payload, refs, history, level))
        val stored = checkNotNull(EventCodec.decodePayload(draft.type, payloadBytes)) {
            "A ${draft.payload::class.simpleName} payload cannot be a ${draft.type}"
        }
        val body = EventBody(
            appVersion, stamp(draft.time), key?.let { KeyId(it.kid) }, id, sha256(payloadBytes),
            history.lastOrNull()?.event?.eventHash ?: ZERO, history.size, draft.time.toEpochMilliseconds(), draft.type,
        )
        val bytes = EventCodec.encodeBody(body)
        val row = StoreEventRow(id.value, history.size, sha256(bytes).hex, bytes, payloadBytes, null)
        return Composed(row, body, stored)
    }

    /**
     * Signed with the current key, or with one new key if that has gone or sits in a StrongBox that will not sign.
     * Otherwise unsigned, and it says so. An ordinary key that fails is kept, since the next attempt may work.
     */
    private suspend fun signed(
        id: OrderId,
        draft: EventDraft,
        refs: Map<String, Sha256>,
        history: List<Stored>,
    ): Composed {
        var key = dao.keys().firstOrNull { it.retiredMs == null } ?: newKey()
        var replaced = false
        while (key != null) {
            val step = compose(id, draft, refs, history, key)
            val signing = sign(key, step.row.body)
            if (signing is Signing.Signed) {
                signingFault = null
                val row = step.row
                return step.copy(
                    row = StoreEventRow(row.orderId, row.seq, row.eventHash, row.body, row.payload, signing.der),
                )
            }
            signingFault = signing.toString()
            val failed = signing as? Signing.Failed
            // Only a key tried in StrongBox first has no fallback, so this happens once at most.
            val strongBox = key.securityLevel == KeyLevel.STRONGBOX.name && key.fallback == null
            val why = when {
                failed == null -> if (replaced) break else signing.toString()
                strongBox -> "$STRONGBOX_CANNOT_SIGN: ${failed.cause}"
                else -> break
            }
            dao.retireKey(key.kid, Clock.System.now().toEpochMilliseconds(), why)
            replaced = true
            key = newKey()
        }
        return compose(id, draft, refs, history, null)
    }

    private suspend fun newKey(): SigningKeyRow? {
        val known = dao.keys()
        // A StrongBox that could not sign once is not trusted with another key.
        val noStrongBox = known.mapNotNull { it.retiredBecause }.lastOrNull { it.startsWith(STRONGBOX_CANNOT_SIGN) }
        return when (val made = withContext(Dispatchers.IO) { keys.create(known.size + 1, noStrongBox) }) {
            is KeyCreation.Failed -> {
                signingFault = made.cause
                null
            }
            is KeyCreation.Created -> SigningKeyRow(
                keyId(made.spki).value, made.alias, made.spki, made.level.name, made.fallback,
                Clock.System.now().toEpochMilliseconds(), null, null,
            ).also { dao.insertKey(it) }
        }
    }

    /** A signature the recorded public key does not match means the alias now holds some other key. */
    private suspend fun sign(key: SigningKeyRow, body: ByteArray): Signing = withContext(Dispatchers.IO) {
        val signing = keys.sign(key.alias, body)
        val stray = signing is Signing.Signed && !signatureMatches(key.spki, body, signing.der)
        if (stray) Signing.KeyInvalidated else signing
    }

    private suspend fun fill(
        payload: Payload,
        refs: Map<String, Sha256>,
        history: List<Stored>,
        level: KeyLevel,
    ): Payload =
        when (payload) {
            is Payload.ConsentTicked -> payload.copy(refs = refs)
            is Payload.IntakeCaptured -> payload.copy(
                surveyHash = checkNotNull(surveyHash(payload.surveyId)) { "No survey ${payload.surveyId}" },
                refs = refs,
            )
            is Payload.ClothConfirmed -> payload.copy(refs = refs)
            is Payload.BoardComputed -> payload.copy(inputsHash = inputsHash(refs, history), refs = refs)
            is Payload.OptionChosen -> payload.copy(refs = refs)
            is Payload.ApprovalShown -> payload.copy(refs = refs)
            is Payload.ApprovedRemotely -> payload.copy(keyLevel = level, refs = refs)
            is Payload.CardIssued -> payload.copy(refs = refs)
            is Payload.CutRecorded -> payload.copy(refs = refs)
            is Payload.Replanned -> payload.copy(refs = refs)
            is Payload.StalePlanRefused -> payload.copy(refs = refs)
            is Payload.Approved -> payload.copy(keyLevel = level)
            is Payload.RefusedByCustomer -> payload.copy(keyLevel = level)
            is Payload.OrderCompleted -> payload.copy(keyLevel = level)
            is Payload.OrderStopped -> payload.copy(keyLevel = level)
            is Payload.ManualIntake -> payload.copy(refs = refs)
            is Payload.OrderImported -> payload.copy(refs = refs)
            is Payload.CutChecked -> payload.copy(refs = refs)
            is Payload.CutDisputed -> payload.copy(refs = refs)
            is Payload.RemnantIntake -> payload.copy(refs = refs)
            is Payload.FlawAdded, is Payload.OrderEntered, is Payload.MarkingProgressed -> payload
        }

    /** Null leaves the board unacceptable to replay, which needs both refs and an order entry. */
    private fun inputsHash(refs: Map<String, Sha256>, history: List<Stored>): Sha256? {
        val cloth = refs[BlobRole.CLOTH] ?: return null
        val pieces = refs[BlobRole.PIECES] ?: return null
        val entry = history.lastOrNull { it.event.type == EventType.ORDER_ENTERED } ?: return null
        return sha256(
            Canon.write(
                buildJsonObject {
                    put("cloth", cloth.hex)
                    put("order", entry.event.payloadHash.hex)
                    put("pieces", pieces.hex)
                    put("v", 1)
                },
            ),
        )
    }

    /** Built from events up to `forSeq` only, so the same record, label and shop always give the same bytes. */
    private fun card(order: StoreOrderRow, history: List<Stored>, forSeq: Int, shop: String, label: String): CardDoc {
        val target = checkNotNull(history.getOrNull(forSeq)) { "No event $forSeq" }
        val kind = when (target.event.type) {
            EventType.APPROVED, EventType.APPROVED_REMOTELY -> "APPROVAL"
            EventType.REFUSED -> "REFUSAL"
            EventType.APPROVAL_SHOWN -> "PROPOSAL"
            else -> error("${target.event.type} has no card")
        }
        val upTo = history.take(forSeq + 1)
        val chosen = upTo.lastOrNull { it.payload is Payload.OptionChosen }?.payload as? Payload.OptionChosen
        // A manual intake replaces the cloth, so flaws noted on an earlier one are not this cloth's.
        val intakeAt = upTo.indexOfLast { it.payload is Payload.ManualIntake }
        val manual = (upTo.getOrNull(intakeAt)?.payload as? Payload.ManualIntake)
            // Cutting has changed the size since. The cloth document named by clothHash has the one planned on.
            ?.takeIf { upTo.none { it.payload is Payload.RemnantIntake } }
        val flaws = upTo.drop(intakeAt + 1).map { it.payload }.filterIsInstance<Payload.FlawAdded>()
            .filter { it.phase == FlawPhase.INTAKE }
        val p = target.payload
        val image = when (p) {
            is Payload.ApprovalShown -> p.refs[BlobRole.IMAGE]
            is Payload.Approved -> p.shownImageHash
            is Payload.RefusedByCustomer -> history.getOrNull(p.shownSeq)?.payload?.refs?.get(BlobRole.IMAGE)
            else -> null
        }
        val layout = when (p) {
            is Payload.ApprovalShown -> p.chosenLayoutHash
            is Payload.Approved -> p.chosenLayoutHash
            is Payload.ApprovedRemotely -> p.chosenLayoutHash
            else -> null
        }
        val cloth = upTo.lastOrNull { BlobRole.CLOTH in it.event.refs }?.event?.refs?.get(BlobRole.CLOTH)
        val bytes = Canon.write(
            buildJsonObject {
                put("av", target.body.appVersion)
                chosen?.let { put("basis", EventCodec.encodeBasis(it.basis)) }
                cloth?.let { put("clothHash", it.hex) }
                manual?.let {
                    put("clothLengthUm", it.length.value)
                    put("clothSizeSource", it.source.name)
                    put("clothWidthUm", it.width.value)
                }
                put("eventHash", target.event.eventHash.hex)
                put("eventType", target.event.type.name)
                image?.let { put("imageHash", it.hex) }
                put("intakeFlawNotes", JsonArray(flaws.map { JsonPrimitive(it.note.orEmpty()) }))
                if (kind != "PROPOSAL") p.keyLevel?.let { put("keyLevel", it.name) }
                put("kind", kind)
                layout?.let { put("layoutHash", it.hex) }
                when (p) {
                    is Payload.ApprovedRemotely -> {
                        put("channel", p.channel.name)
                        put("note", p.note)
                    }
                    is Payload.Approved -> p.note?.let { put("note", it) }
                    is Payload.RefusedByCustomer -> {
                        put("refusal", p.reason.name)
                        p.note?.let { put("note", it) }
                    }
                    else -> Unit
                }
                put("orderLabel", label)
                put("orderNo", order.orderNo)
                put("shopName", shop)
                put("t", target.body.timeMs)
                put("tzMin", target.body.clock.tzMin)
                put("v", 1)
                chosen?.let { put("variantId", it.variantId.value) }
            },
        )
        return CardDoc(Bytes(bytes), sha256(bytes))
    }

    private fun inspect(
        seq: Int,
        row: StoreEventRow,
        orderId: OrderId,
        prev: Sha256,
        blobs: Map<String, StoreBlobRow>,
        known: Map<String, SigningKeyRow>,
        deep: Boolean,
        warnings: MutableSet<ChainWarning>,
    ): ChainStatus.Broken? {
        if (row.seq != seq) return broken(seq, ChainFault.SEQ_GAP, null)
        val body = EventCodec.decodeBody(row.body)
        if (body == null || !Canon.isCanonical(row.body) || sha256(row.body).hex != row.eventHash) {
            return broken(seq, ChainFault.EVENT_HASH, body?.type)
        }
        if (body.orderId != orderId || body.seq != seq) return broken(seq, ChainFault.BAD_ORDER, body.type)
        val payload = EventCodec.decodePayload(body.type, row.payload)
        if (payload == null || !Canon.isCanonical(row.payload) || sha256(row.payload) != body.payloadHash) {
            return broken(seq, ChainFault.PAYLOAD_HASH, body.type)
        }
        if (body.prev != prev) return broken(seq, ChainFault.CHAIN_LINK, body.type)
        if (body.type in signedTypes) {
            signatureFault(row, body, payload, known)?.let { return broken(seq, it, body.type) }
            if (payload.keyLevel == KeyLevel.SOFTWARE) warnings += ChainWarning.SOFTWARE_KEY
            if (body.kid == null) warnings += ChainWarning.UNSIGNED_APPROVAL
        }
        for (hash in payload.refs.values) {
            val blob = blobs[hash.hex] ?: return broken(seq, ChainFault.BLOB_MISSING, body.type)
            if (blob.prunedMs != null) {
                warnings += ChainWarning.PRUNED
                continue
            }
            if (!deep) continue
            val file = filesDir.resolve(blob.path)
            if (!file.isFile) return broken(seq, ChainFault.BLOB_MISSING, body.type)
            if (sha256(file.readBytes()) != hash) return broken(seq, ChainFault.BLOB_HASH, body.type)
        }
        return null
    }

    private fun signatureFault(
        row: StoreEventRow,
        body: EventBody,
        payload: Payload,
        known: Map<String, SigningKeyRow>,
    ): ChainFault? {
        val unsigned = payload.keyLevel == KeyLevel.NONE
        if (unsigned && body.kid == null && row.signature == null) return null
        if (unsigned || body.kid == null || row.signature == null) return ChainFault.SIGNATURE
        val key = known[body.kid.value]?.takeIf { keyId(it.spki) == body.kid } ?: return ChainFault.KEY_UNKNOWN
        return if (signatureMatches(key.spki, row.body, row.signature)) null else ChainFault.SIGNATURE
    }

    private fun broken(seq: Int, code: ChainFault, type: EventType?): ChainStatus.Broken {
        val step = if (type == null) "Step $seq" else "Step $seq (${type.name})"
        val message = when (code) {
            ChainFault.SEQ_GAP -> "Step $seq is missing from the record. Something was removed."
            ChainFault.PAYLOAD_HASH -> "$step no longer matches what was saved."
            ChainFault.EVENT_HASH -> "Step $seq was changed after it was saved."
            ChainFault.CHAIN_LINK -> "The record breaks at step $seq: it does not follow step ${seq - 1}."
            ChainFault.BAD_ORDER -> "$step cannot follow step ${seq - 1}."
            ChainFault.SIGNATURE -> "The signature on step $seq does not match this phone's key."
            ChainFault.KEY_UNKNOWN -> "Step $seq was signed by a key this phone does not hold."
            ChainFault.BLOB_MISSING -> "A file for step $seq is missing."
            ChainFault.BLOB_HASH -> "A file for step $seq was changed."
            ChainFault.HEAD_MISMATCH -> "Later steps are missing from this order."
        }
        return ChainStatus.Broken(seq, code, message)
    }

    private fun jumped(before: EventBody, after: EventBody): Boolean {
        val wall = after.timeMs - before.timeMs
        return wall < 0 || abs(wall - (after.clock.elapsedMs - before.clock.elapsedMs)) > CLOCK_JUMP_MS
    }

    /** Throws for an order whose committed rows no longer decode; appending to it would extend a broken chain. */
    private suspend fun committed(orderId: OrderId): List<Stored> {
        val rows = dao.events(orderId.value)
        val decoded = decoded(orderId, rows)
        check(decoded.size == rows.size) { "Order $orderId is damaged at step ${decoded.size}; verify it" }
        return decoded
    }

    private suspend fun decoded(orderId: OrderId, rows: List<StoreEventRow>? = null): List<Stored> {
        val stored = mutableListOf<Stored>()
        for (row in rows ?: dao.events(orderId.value)) {
            val body = EventCodec.decodeBody(row.body) ?: break
            val payload = EventCodec.decodePayload(body.type, row.payload) ?: break
            stored += Stored(row, body, payload, event(row, body, payload))
        }
        return stored
    }

    private fun event(row: StoreEventRow, body: EventBody, payload: Payload) = OrderEvent(
        orderId = body.orderId,
        seq = body.seq,
        type = body.type,
        time = EventCodec.time(body),
        payloadHash = body.payloadHash,
        prevHash = body.prev,
        eventHash = Sha256(row.eventHash),
        kid = body.kid,
        signature = row.signature?.let { Bytes(it.copyOf()) },
        refs = payload.refs,
    )

    private fun summary(row: StoreOrderRow) = OrderSummary(
        OrderId(row.orderId), row.orderNo, OrderState.valueOf(row.state), row.label, row.headSeq,
        Instant.fromEpochMilliseconds(row.updatedMs),
    )

    private fun printedLabel(order: StoreOrderRow) = order.label ?: "Order ${order.orderNo}"

    private fun BlobSource.read(): ByteArray = when (this) {
        is BlobSource.InMemory -> bytes.value.copyOf()
        is BlobSource.OnDisk -> filesDir.resolve(file.path).readBytes()
    }

    private fun ordersDir(): Path = filesDir.toPath().resolve("orders")

    /** Step 2 of 06 §8: each document is written beside its final name, synced, then renamed into place. */
    private suspend fun write(id: OrderId, seq: Int, contents: Collection<ByteArray>): List<StoreBlobRow> {
        val held = dao.blobs(id.value).associateBy { it.hash }
        val folder = ordersDir().resolve(id.value)
        return contents.distinctBy { sha256(it) }.map { bytes ->
            val hash = sha256(bytes)
            held[hash.hex]?.let { return@map it }
            val target = folder.resolve("blobs").resolve(hash.hex)
            if (!Files.isRegularFile(target)) {
                val part = folder.resolve("tmp").resolve("${hash.hex}.part")
                Files.createDirectories(part.parent)
                Files.createDirectories(target.parent)
                FileOutputStream(part.toFile()).use { out ->
                    out.write(bytes)
                    out.fd.sync()
                }
                Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
            StoreBlobRow(id.value, hash.hex, filesDir.toPath().relativize(target).toString(), seq, null)
        }
    }

    private companion object {
        val ZERO = Sha256("0".repeat(64))
        const val CLOCK_JUMP_MS = 60_000L
        val signedTypes = setOf(
            EventType.APPROVED, EventType.APPROVED_REMOTELY, EventType.REFUSED, EventType.ORDER_COMPLETED,
            EventType.ORDER_STOPPED,
        )

        // The default walker unlinks a symlink rather than following it out of the order's folder.
        fun removeTree(path: Path) {
            Files.walkFileTree(
                path,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        Files.delete(file)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        if (exc != null) throw exc
                        Files.delete(dir)
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                        if (file == path && exc is NoSuchFileException) return FileVisitResult.CONTINUE
                        throw exc
                    }
                },
            )
        }
    }
}
