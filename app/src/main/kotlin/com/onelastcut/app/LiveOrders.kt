package com.onelastcut.app

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.onelastcut.core.model.ChainStatus
import com.onelastcut.core.model.ClothSizeOutcome
import com.onelastcut.core.model.OrderId
import com.onelastcut.vision.capture.CameraJpeg
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal enum class LiveStep(val title: Int) {
    PHOTO(R.string.live_photo),
    CLOTH(R.string.live_cloth),
    SIZE(R.string.live_size),
    LAYOUT(R.string.live_layout),
    CUSTOMER(R.string.live_customer),
    CHECK(R.string.live_check),
    MARK(R.string.live_mark),
    DONE(R.string.live_done),
}

@Serializable
internal data class OrderPhoto(val path: String, val rotation: Int, val hash: String, val shot: ShotRecord? = null)

@Serializable
internal data class LiveTicket(
    val reference: String,
    val id: String = UUID.randomUUID().toString(),
    val created: Long = System.currentTimeMillis(),
    val photo: OrderPhoto? = null,
    val scan: ClothScan? = null,
    val input: TapeInput = TapeInput(),
    val step: LiveStep = LiveStep.PHOTO,
    val options: List<LiveOption> = emptyList(),
    val selection: Int? = null,
    val approved: Long? = null,
    val point: Int = 0,
    val tapeOnly: Boolean = false,
    val consentAt: Long? = null,
    val practice: Boolean = false,
    /** Everything cut so far. [TapeInput.remnant] has only what was cut before the plan now in use. */
    val remnant: Remnant? = null,
    /** A photo after a cut showed that the plan may not hold. Only a photo that clears it, or a new plan, goes on. */
    val disputed: Boolean = false,
) {
    val hasSource get() = when {
        practice -> tapeOnly && photo == null && scan == null && consentAt == null
        tapeOnly -> photo == null && scan == null && consentAt != null
        else -> photo != null
    }
    val chosen get() = selection?.let { options.getOrNull(it) }
    fun revise(target: LiveStep) = copy(
        step = target, options = emptyList(), selection = null, approved = null, point = 0,
    )
    fun select(index: Int): LiveTicket? {
        if (step != LiveStep.LAYOUT || options.getOrNull(index)?.fit == null) return null
        return copy(step = LiveStep.CUSTOMER, selection = index, approved = null, point = 0)
    }
    fun decide(accept: Boolean): LiveTicket? {
        if (step != LiveStep.CUSTOMER || chosen?.fit == null || !hasSource) return null
        return if (accept) {
            copy(step = LiveStep.CHECK, approved = System.currentTimeMillis())
        } else {
            copy(step = LiveStep.LAYOUT, selection = null, approved = null)
        }
    }
    fun afterSave(paused: Boolean, started: Int, current: Int) =
        if (paused || started != current) resume() else this

    fun resume() = if (step == LiveStep.MARK) copy(step = LiveStep.CHECK) else this
}

internal sealed interface StillDecode {
    class Ready(val photo: Bitmap, val sample: Int) : StillDecode
    data object OutOfMemory : StillDecode
    data object Unreadable : StillDecode
}

// 64 MB as ARGB. A 12 MP still fits whole, and a 50 MP one becomes 12.5 MP instead of taking 200 MB.
private const val MAX_SCAN_PIXELS = 16_000_000L

internal fun scanSample(width: Int, height: Int): Int {
    var sample = 1
    while ((width / sample).toLong() * (height / sample) > MAX_SCAN_PIXELS) sample *= 2
    return sample
}

// Working photos for the studio, and the order files from before the store held orders (see StudioStore).
// A manual tape order has no calibrated survey or homography. Never forge an INTAKE_CAPTURED event.
internal class TicketFiles(
    private val root: File,
    private val decodeFull: (File, BitmapFactory.Options) -> Bitmap? = { file, options ->
        BitmapFactory.decodeFile(file.path, options)
    },
) {
    // Dynamic defaults (especially the creation clock) must survive a same-millisecond first save.
    private val json = Json { encodeDefaults = true }

    private fun folder(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(root, id)
    }
    private fun file(id: String) = AtomicFile(File(folder(id), "order.json"))

    /** Folders that still hold an order file. AtomicFile may have left only its new or backup copy. */
    fun savedIds(): List<String> = root.listFiles().orEmpty()
        .filter { dir -> dir.isDirectory && dir.list().orEmpty().any { it.startsWith("order.json") } }
        .map { it.name }

    fun savedBytes(id: String): ByteArray = file(id).readFully()

    fun decode(id: String, data: ByteArray): LiveTicket {
        val item = json.decodeFromString<LiveTicket>(data.decodeToString())
        check(item.id == id && !item.practice)
        return item
    }

    /** Drops an imported order's file and keeps its photo, which the studio still shows and rescans. */
    fun removeSaved(id: String) {
        file(id).delete()
        check(id !in savedIds())
    }

    /** An interrupted deletion can leave a photo behind without its order. */
    fun removeOrphans(known: Set<String>) {
        for (dir in root.listFiles().orEmpty()) if (dir.name !in known) dir.deleteRecursively()
    }

    fun deleteFolder(name: String) {
        val dir = File(root, name)
        check(dir.canonicalFile.parentFile == root.canonicalFile)
        check(dir.deleteRecursively())
    }

    fun delete(ticket: LiveTicket) = deleteFolder(ticket.id)

    fun deleteEverything() {
        check(root.deleteRecursively())
    }

    fun photo(ticket: LiveTicket): File = verified(ticket)

    fun list(onUnreadable: () -> Unit): List<LiveTicket> = root.listFiles().orEmpty()
        .filter { it.isDirectory }.mapNotNull { dir ->
            runCatching { decode(dir.name, savedBytes(dir.name)) }.getOrElse {
                onUnreadable()
                null
            }
        }.sortedByDescending { it.created }

    fun save(ticket: LiveTicket) {
        check(!ticket.practice)
        val out = file(ticket.id)
        val data = json.encodeToString(ticket).encodeToByteArray()
        write(out, data)
        check(out.readFully().contentEquals(data))
    }

    private fun write(out: AtomicFile, data: ByteArray) {
        val stream = out.startWrite()
        try {
            stream.write(data)
            out.finishWrite(stream)
        } catch (e: IOException) {
            out.failWrite(stream)
            throw e
        }
    }

    private fun original(ticket: LiveTicket): File {
        val base = folder(ticket.id).canonicalFile
        val image = File(base, checkNotNull(ticket.photo).path).canonicalFile
        check(image.path.startsWith(base.path + File.separator))
        return image
    }

    fun attach(ticket: LiveTicket, image: CameraJpeg, shot: ShotRecord? = null): LiveTicket {
        require(image.bytes.size in 4..24 * 1024 * 1024 && image.rotationDegrees in setOf(0, 90, 180, 270))
        val name = "${UUID.randomUUID()}.jpg"
        val hash = MessageDigest.getInstance("SHA-256").digest(image.bytes).toHexString()
        write(AtomicFile(File(folder(ticket.id), name)), image.bytes)
        val photo = OrderPhoto(name, image.rotationDegrees, hash, shot)
        val cleared = ticket.input.copy(length = "", width = "", flaw = null, photo = null)
        return ticket.revise(LiveStep.CLOTH).copy(photo = photo, input = cleared)
    }

    private fun verified(ticket: LiveTicket): File {
        val photo = checkNotNull(ticket.photo)
        val file = original(ticket)
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        check(digest.digest().toHexString() == photo.hash)
        return file
    }

    private fun bounds(file: File) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.path, this)
    }

    /** Display only. Measure with [scan]. */
    fun preview(ticket: LiveTicket): Bitmap = Stages.time(Stage.PREVIEW) { decodePreview(ticket) }

    private fun decodePreview(ticket: LiveTicket): Bitmap {
        val photo = checkNotNull(ticket.photo)
        val file = verified(ticket)
        val opts = bounds(file)
        check(opts.outWidth in 1..8192 && opts.outHeight in 1..8192)
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 1500) {
            opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
        }
        opts.inJustDecodeBounds = false
        val raw = checkNotNull(BitmapFactory.decodeFile(file.path, opts))
        if (photo.rotation == 0) return raw
        val rotation = Matrix().apply { postRotate(photo.rotation.toFloat()) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, rotation, true).also { raw.recycle() }
    }

    private fun still(ticket: LiveTicket): StillDecode = Stages.time(Stage.STILL) { decodeStill(ticket) }

    private fun decodeStill(ticket: LiveTicket): StillDecode {
        val file = verified(ticket)
        val size = bounds(file)
        if (size.outWidth !in 1..8192 || size.outHeight !in 1..8192) return StillDecode.Unreadable
        val sample = scanSample(size.outWidth, size.outHeight)
        return try {
            val photo = decodeFull(file, BitmapFactory.Options().apply { inSampleSize = sample })
            if (photo == null) StillDecode.Unreadable else StillDecode.Ready(photo, sample)
        } catch (_: OutOfMemoryError) {
            StillDecode.OutOfMemory
        }
    }

    /** Measures the full-size still. A failed decode is the result; the preview is never measured instead. */
    suspend fun scan(
        ticket: LiveTicket,
        table: ScanTable?,
        read: suspend (Bitmap, ScanTable?) -> ClothScan = { photo, survey -> ClothScanner.read(photo, survey) },
    ): ClothScan = when (val still = withContext(Dispatchers.IO) { still(ticket) }) {
        StillDecode.OutOfMemory -> ClothScan(SCAN_LOW_MEMORY)
        StillDecode.Unreadable -> ClothScan(SCAN_UNREADABLE)
        is StillDecode.Ready -> {
            val photo = still.photo
            val pixels = ScanPixels(photo.width, photo.height, still.sample)
            try {
                // Rotating the photo would need a second full-size copy, so the corners are turned instead.
                withContext(Dispatchers.Default) { read(photo, table) }
                    .turned(checkNotNull(ticket.photo).rotation).copy(pixels = pixels)
            } catch (_: OutOfMemoryError) {
                ClothScan(SCAN_LOW_MEMORY, pixels = pixels)
            } finally {
                photo.recycle()
            }
        }
    }

    /** Audited wherever the camera gave the facts to audit with; otherwise [scan], with the reason on the result. */
    suspend fun measure(ticket: LiveTicket, table: ScanTable?, audit: PhotoAudit = StillAudit): ClothScan =
        measure(ticket, table, audit) {}

    /** [seen] gets the traced cloth, for a second look after the photo's own memory is free. */
    suspend fun measure(
        ticket: LiveTicket,
        table: ScanTable?,
        audit: PhotoAudit,
        seen: (CheckedView) -> Unit,
    ): ClothScan {
        val photo = checkNotNull(ticket.photo)
        if (table == null) return scan(ticket, null)
        val shot = photo.shot
        if (shot?.meta == null || shot.notAudited != null) {
            return scan(ticket, table) { still, survey -> ClothScanner.read(still, survey, seen) }
                .copy(estimated = shot?.notAudited ?: EstimateReason.NO_SHOT_DATA)
        }
        return AuditedScanner.read(folder(ticket.id), photo, shot, table, audit, seen)
    }

    /** Traces a photo taken after a cut. Never an estimate: without the facts to audit it with, there is no trace. */
    suspend fun trace(ticket: LiveTicket, photo: OrderPhoto, table: ScanTable, audit: PhotoAudit): ClothTrace {
        val shot = photo.shot
        if (shot?.meta == null || shot.notAudited != null) {
            val why = shot?.notAudited ?: EstimateReason.NO_SHOT_DATA
            return ClothTrace.Refused(ClothScan(SCAN_RANGE, estimated = why))
        }
        return AuditedScanner.trace(folder(ticket.id), photo, shot, table, audit)
    }

    fun removePrevious(ticket: LiveTicket) {
        val photo = ticket.photo ?: return
        original(ticket).delete()
        File(folder(ticket.id), rasterName(photo)).delete()
    }
}

internal class LiveOrders(
    app: Application,
    private val studio: StudioStore,
    private val audit: PhotoAudit = StillAudit,
    private val checker: ClothChecker = ClothChecker(),
    private val solve: suspend (TapeInput) -> List<LiveOption> = LivePlanning::solve,
    private val heat: HeatGuard? = null,
) : AndroidViewModel(app) {
    constructor(app: Application) :
        this(app, (app as OneLastCutApp).studio, checker = app.clothChecker, heat = app.heat)

    val heatState: StateFlow<HeatState> = heat?.state ?: MutableStateFlow(HeatState())

    /** How often a camera frame is judged now. */
    fun frameIntervalNanos() = heat?.frameIntervalNanos ?: HeatGuard.FULL_RATE_NANOS

    private val setup = AtomicFile(File(app.noBackupFilesDir, "scan-table.json"))
    var table by mutableStateOf<ScanTable?>(null)
        private set
    private val files = TicketFiles(File(app.noBackupFilesDir, "tape-orders"))
    var orders by mutableStateOf(emptyList<LiveTicket>())
        private set
    var unreadable by mutableStateOf(emptyList<UnreadableOrder>())
        private set
    var approvalsToRepeat by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    val logFailures get() = studio.logFailures
    val cards get() = studio.cards
    private var shown by mutableStateOf<LiveTicket?>(null)
    var active: LiveTicket?
        get() = shown
        private set(value) {
            shown = value
            studio.working = value?.takeUnless { it.practice }?.let { OrderId(it.id) }
        }
    var preview by mutableStateOf<Bitmap?>(null)
        private set

    /** The photo is only shown, and is on disk, so a hidden app does not keep it in memory. */
    private val trims = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && !busy) preview = null
        }

        override fun onConfigurationChanged(newConfig: Configuration) = Unit

        @Deprecated("Replaced by onTrimMemory")
        override fun onLowMemory() = Unit
    }

    override fun onCleared() {
        getApplication<Application>().unregisterComponentCallbacks(trims)
        studio.working = null
    }

    private fun reloadPreview() {
        val item = active?.takeIf { it.photo != null && preview == null } ?: return
        viewModelScope.launch {
            // Without it the order still works: the picture is missing, as after a failed drawing.
            val image = try {
                withContext(Dispatchers.IO) { files.preview(item) }
            } catch (_: IOException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
            if (active?.id == item.id && active?.photo == item.photo && preview == null) preview = image
        }
    }
    var layouts by mutableStateOf(emptyMap<Int, List<Outline>>())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<Int?>(null)
        private set

    /** The step at fault when [error] is about a record that does not verify. */
    var fault by mutableStateOf<ChainStatus.Broken?>(null)
        private set
    private var paused = false
    var checkSession by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    var draft by mutableStateOf<TapeInput?>(null)
        private set

    /** Set while the tailor checks the cloth after a cut. */
    var recheck by mutableStateOf<RecheckSession?>(null)
        private set

    fun startRecheck() {
        val item = active?.takeIf { it.approved != null && !it.practice } ?: return
        if (item.step != LiveStep.MARK && !(item.step == LiveStep.CHECK && item.disputed)) return
        runTask(R.string.recheck_error) {
            val marking = withContext(Dispatchers.Default) {
                Stages.time(Stage.MARKING) { StudioMarker.marking(item) }
            } ?: return@runTask
            val open = item.uncheckedCuts(marking)
            if (open.isNotEmpty()) recheck = RecheckSession(open)
        }
    }

    private fun rechecked(act: suspend (LiveTicket, RecheckSession) -> Unit) {
        val item = active?.takeIf { it.approved != null } ?: return
        val session = recheck ?: return
        runTask(R.string.recheck_error) { act(item, session) }
    }

    fun checkByTape(claim: CutClaim, tape: TapeRemnant) = rechecked { item, session ->
        val report = withContext(Dispatchers.Default) { Recheck.byTape(item, claim, tape) }
        studio.logCheck(item, claim, report)
        recheck = session.copy(claim = claim, report = report, still = null)
    }

    fun checkByPhoto(claim: CutClaim, image: CameraJpeg, shot: ShotRecord?) = rechecked { item, session ->
        val surveyed = table ?: return@rechecked
        val photo = checkNotNull(withContext(Dispatchers.IO) { files.attach(item, image, shot) }.photo)
        var kept = false
        try {
            val trace = files.trace(item, photo, surveyed, audit)
            val result = withContext(Dispatchers.Default) { Recheck.byPhoto(item, claim, trace) }
            studio.logCheck(item, claim, result.report, result.shape)
            if (result.report.disputes) {
                if (!item.disputed) studio.saveDispute(item, claim, photo)
                keep(item.copy(disputed = true))
            }
            kept = result.report is RecheckReport.Checked
            recheck = session.copy(claim = claim, report = result.report, still = photo.takeIf { kept })
        } finally {
            if (!kept) withContext(NonCancellable + Dispatchers.IO) { files.removePrevious(item.copy(photo = photo)) }
        }
    }

    /** Acts on the check shown: the plan goes on, or the rest is planned and approved again. */
    fun acceptRecheck(spoiled: Set<String> = emptySet()) = rechecked { item, session ->
        val report = session.report as? RecheckReport.Checked ?: return@rechecked
        studio.saveCheck(item, report, spoiled, session.still)
        val record = report.record(spoiled)
        val next = if (report.holds(spoiled)) item.afterCut(record) else item.toReplan(record)
        if (next.step == LiveStep.SIZE) layouts = emptyMap()
        keep(next)
        endRecheck(item, session)
    }

    /** Shows what the store already holds. A pause since then has moved [active] back to the cloth check. */
    private fun keep(next: LiveTicket) {
        orders = orders.map { if (it.id == next.id) next else it }
        active = if (active?.step == LiveStep.CHECK) next.resume() else next
    }

    /** Back to the questions, or out of the check when nothing was read yet. */
    fun leaveRecheck() {
        if (busy) return
        val session = recheck ?: return
        val item = active
        if (session.report == null || item == null) {
            recheck = null
        } else {
            rechecked { _, _ ->
                endRecheck(item, session)
                recheck = RecheckSession(session.open)
            }
        }
    }

    private suspend fun endRecheck(item: LiveTicket, session: RecheckSession) {
        recheck = null
        val photo = session.still ?: return
        withContext(Dispatchers.IO) { files.removePrevious(item.copy(photo = photo)) }
    }

    fun update(input: TapeInput) {
        val item = active ?: return
        if (busy || item.step !in setOf(LiveStep.SIZE, LiveStep.CLOTH)) return
        // Some pieces are already cut to these sizes. Only a sleeve that is not may still get shorter.
        if (item.remnant != null && input.copy(alternate = item.input.alternate) != item.input) return
        if (item.remnant?.sleeveCut == true) return
        draft = input
        if (item.step == LiveStep.CLOTH) noteHold(item, item.scan?.hold(input))
    }

    private var noted: Pair<ClothScan?, ClothBlock>? = null

    /** Logged once for each scan and reason, not at every key press. */
    private fun noteHold(item: LiveTicket, hold: ClothBlock?) {
        val cause = when (hold) {
            ClothBlock.SCAN_OUTDATED -> "Scan from an earlier version, cloth not used"
            ClothBlock.SIZE_DIFFERS -> "Typed size differs from the photographed outline, cloth not used"
            ClothBlock.DAMAGE_NOT_PLACED -> "Damage the photo cannot place, box needed"
            ClothBlock.UNANSWERED, ClothBlock.BOX_NOT_CONFIRMED, ClothBlock.MODEL_DISAGREES, null -> return
        }
        if (noted == item.scan to hold) return
        noted = item.scan to hold
        studio.logSize(item, ClothSizeOutcome.REFUSED, cause)
    }

    /** An order past the cloth step that its own photo does not allow goes back there, whatever it had reached. */
    private suspend fun sendBack(item: LiveTicket, hold: ClothBlock) {
        commit(item.revise(LiveStep.CLOTH).copy(input = item.input.copy(photo = null)))
        layouts = emptyMap()
        noteHold(item, hold)
        error = R.string.opening_sent_back
    }

    private fun held(item: LiveTicket): Boolean {
        val hold = item.hold() ?: return false
        runTask(R.string.live_save_error) { sendBack(item, hold) }
        return true
    }

    init {
        app.registerComponentCallbacks(trims)
        load()
    }

    private fun runTask(problem: Int, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        fault = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = problem
            } finally {
                busy = false
            }
        }
    }

    fun load() = runTask(R.string.live_read_error) {
        table = withContext(Dispatchers.IO) {
            if (!setup.baseFile.exists()) {
                null
            } else {
                runCatching {
                    Json.decodeFromString<ScanTable>(setup.readFully().decodeToString())
                        .takeIf { it.solve() is com.onelastcut.vision.capture.SurveyResult.Solved }
                }.getOrNull()
            }
        }
        val saved = studio.load()
        orders = saved.tickets
        unreadable = saved.unreadable
        approvalsToRepeat += saved.approvalsToRepeat
        if (saved.unreadable.isNotEmpty()) error = R.string.live_missing
    }

    fun configure(value: ScanTable?, done: () -> Unit) = runTask(R.string.live_settings_error) {
        withContext(Dispatchers.IO) {
            if (value == null) {
                setup.delete()
                check(!setup.baseFile.exists())
            } else {
                val stream = setup.startWrite()
                try {
                    stream.write(Json.encodeToString(value).encodeToByteArray())
                    setup.finishWrite(stream)
                } catch (e: IOException) {
                    setup.failWrite(stream)
                    throw e
                }
                check(Json.decodeFromString<ScanTable>(setup.readFully().decodeToString()) == value)
            }
        }
        table = value
        done()
    }

    private suspend fun commit(next: LiveTicket, refused: Boolean = false) {
        val session = checkSession
        var saved = next
        if (!next.practice) {
            if (orders.any { it.id == next.id }) studio.save(next, refused) else saved = studio.create(next)
            orders = (orders.filterNot { it.id == saved.id } + saved).sortedByDescending { it.created }
        }
        draft = null
        active = saved.afterSave(paused, session, checkSession)
    }

    private fun logScan(ticket: LiveTicket) = studio.logSize(
        ticket, if (ticket.scan?.grain == null) ClothSizeOutcome.REFUSED else ClothSizeOutcome.ESTIMATED,
    )

    fun practice() {
        if (busy || active != null) return
        val sample = LiveTicket(
            reference = "M", practice = true, tapeOnly = true, step = LiveStep.SIZE,
            input = TapeInput("720", "1200", sampleSizeM + (OrderField.SLEEVE_LENGTH to "24"), "6"),
        )
        active = sample
        plan(sample.input)
    }

    fun create(reference: String, tapeOnly: Boolean) {
        if (active != null || reference.isBlank()) return
        runTask(R.string.live_create_error) {
            commit(
                LiveTicket(
                    reference.trim(), tapeOnly = tapeOnly, consentAt = System.currentTimeMillis(),
                    step = if (tapeOnly) LiveStep.CLOTH else LiveStep.PHOTO,
                ),
            )
        }
    }

    fun open(ticket: LiveTicket) = runTask(R.string.live_verify_error) {
        studio.fault(ticket.id)?.let {
            fault = it
            error = R.string.studio_chain_broken
            return@runTask
        }
        val image = withContext(Dispatchers.IO) { if (ticket.photo != null) files.preview(ticket) else null }
        val hold = ticket.hold()
        if (hold != null && ticket.step > LiveStep.CLOTH) {
            sendBack(ticket, hold)
            preview = image
            return@runTask
        }
        if (hold != null) noteHold(ticket, hold)
        val verified = verify(ticket)
        check(if (ticket.step == LiveStep.PHOTO) !ticket.tapeOnly else ticket.hasSource)
        if (ticket.step >= LiveStep.CUSTOMER) check(ticket.selection in verified.keys)
        if (ticket.step >= LiveStep.CHECK) check(ticket.approved != null)
        val total = withContext(Dispatchers.Default) { markingStepCount(ticket) } ?: 0
        preview = image
        layouts = verified
        // Older orders saved an outline vertex here, which can be past the end of the marking steps.
        active = ticket.resume().let { if (it.point in 0 until total) it else it.copy(point = 0) }
    }

    private suspend fun verify(ticket: LiveTicket) = withContext(Dispatchers.Default) {
        ticket.options.mapIndexedNotNull { index, option ->
            if (option.fit == null) null else index to checkNotNull(LivePlanning.replay(ticket.input, option))
        }.toMap()
    }

    fun switchToTape() {
        val ticket = active?.takeIf { it.step == LiveStep.PHOTO && it.photo == null && it.consentAt != null } ?: return
        runTask(R.string.live_save_error) {
            commit(ticket.revise(LiveStep.CLOTH).copy(tapeOnly = true))
            studio.logSize(ticket, ClothSizeOutcome.SWITCHED_TO_TAPE)
        }
    }

    /** The way on when the tailor trusts the tape over the photo. The photo and all it said leave the order. */
    fun dropPhoto() {
        val item = active?.takeIf { it.step == LiveStep.CLOTH && it.photo != null && it.consentAt != null } ?: return
        runTask(R.string.live_save_error) {
            val cleared = item.input.copy(length = "", width = "", flaw = null, photo = null)
            commit(item.revise(LiveStep.CLOTH).copy(tapeOnly = true, photo = null, scan = null, input = cleared))
            val doubt = item.scan?.check?.takeIf { it.outcome == CheckOutcome.DISAGREES }?.logged()
            val left = listOfNotNull("Tape chosen over the photo", doubt).joinToString(". ")
            studio.logSize(item, ClothSizeOutcome.SWITCHED_TO_TAPE, left)
            preview = null
            withContext(Dispatchers.IO) { files.removePrevious(item) }
        }
    }

    fun capture(image: CameraJpeg, shot: ShotRecord? = null) {
        val old = active?.takeIf { it.step == LiveStep.PHOTO } ?: return
        runTask(R.string.live_photo_error) {
            checker.makeRoom()
            val next = withContext(Dispatchers.IO) { files.attach(old, image, shot) }
            var view: CheckedView? = null
            val (picture, result) = try {
                withContext(Dispatchers.IO) { files.preview(next) } to files.measure(next, table, audit) { view = it }
            } catch (failure: Exception) {
                if (failure !is CancellationException) withContext(Dispatchers.IO) { files.removePrevious(next) }
                throw failure
            }
            // Once an atomic replacement starts, a readback failure does not imply the old record survived.
            val read = next.copy(scan = result, input = result.applyTo(next.input))
            keepAndCheck(read, view, again = false) {
                preview = picture
                withContext(Dispatchers.IO) { files.removePrevious(old) }
            }
        }
    }

    fun scanAgain() {
        val item = active?.takeIf { it.step == LiveStep.CLOTH && it.photo != null } ?: return
        runTask(R.string.live_scan_error) {
            checker.makeRoom()
            var view: CheckedView? = null
            val result = files.measure(item, table, audit) { view = it }
            val input = draft ?: item.input
            val stale = item.scan?.grain != null && item.scan.applyTo(input) == input
            val revised = if (result.grain != null || stale) result.applyTo(input) else input
            keepAndCheck(item.copy(scan = result.copy(check = item.scan?.check), input = revised), view, again = true)
        }
    }

    /**
     * Saves what colour read before the model runs, so that a run which ends the app costs only the check. The check
     * [read] comes with is an earlier one of the same photo.
     */
    private suspend fun keepAndCheck(
        read: LiveTicket,
        view: CheckedView?,
        again: Boolean,
        saved: suspend () -> Unit = {},
    ) {
        val scan = checkNotNull(read.scan)
        fun with(check: ClothCheck?) = read.copy(scan = scan.copy(check = scan.check.then(check)))
        val seen = view?.takeIf { scan.grain != null }
        if (seen != null && checker.installed) {
            commit(with(InterruptedCheck))
            saved()
            studio.logSize(read.copy(scan = scan.copy(check = null)), ClothSizeOutcome.ESTIMATED, "Model check started")
        }
        val check = seen?.let { checker.check(it, again) { call -> studio.logInference(read, call) } }
        val whole = with(check?.turned(checkNotNull(read.photo).rotation))
        commit(whole)
        if (seen == null || !checker.installed) saved()
        logScan(whole)
        studio.logStages(whole, Stages.drain())
    }

    /** The tailor's word on one place where the model disagrees. It stays with the scan and the size shown. */
    fun answerCheck(index: Int, right: Boolean) {
        val item = active?.takeIf { it.step == LiveStep.CLOTH } ?: return
        val input = draft ?: item.input
        val scan = item.scan?.answered(index, right, input) ?: return
        save(item.copy(scan = scan, input = input))
    }

    /** An answer to one opening of the photo. It stays with the scan, so a new scan asks again. */
    fun answer(index: Int, answer: GapAnswer) {
        val item = active?.takeIf { it.step == LiveStep.CLOTH } ?: return
        val scan = item.scan?.takeIf { index in it.skipped.indices } ?: return
        val gaps = scan.skipped.mapIndexed { i, gap -> if (i == index) gap.copy(answer = answer) else gap }
        val next = item.copy(scan = scan.copy(skipped = gaps, boxed = null), input = draft ?: item.input)
        save(next)
        noteHold(next, next.scan?.hold(next.input))
    }

    /** The tailor's word that the box now on screen covers every damaged opening. */
    fun confirmBox(covers: Boolean) {
        val item = active?.takeIf { it.step == LiveStep.CLOTH } ?: return
        val scan = item.scan ?: return
        val input = draft ?: item.input
        if (covers && (!input.measured || !scan.needsBox(input))) return
        save(item.copy(scan = scan.copy(boxed = if (covers) input.flaw else null), input = input))
    }

    fun cloth(input: TapeInput) {
        val item = active?.takeIf { it.step == LiveStep.CLOTH && it.hasSource && input.measured } ?: return
        if (item.scan?.hold(input) != null) return
        runTask(R.string.live_save_error) {
            val sized = input.copy(photo = item.scan?.photoCloth(input))
            if (withContext(Dispatchers.Default) { LivePlanning.sheet(sized) } == null) {
                studio.logSize(item.copy(input = sized), ClothSizeOutcome.REFUSED, "Cloth not squared for planning")
                error = R.string.live_square
                return@runTask
            }
            val confirmed = item.revise(LiveStep.SIZE).copy(input = sized)
            commit(confirmed)
            studio.logSize(confirmed, ClothSizeOutcome.CONFIRMED)
        }
    }

    fun plan(input: TapeInput) {
        val current = active?.takeIf { it.step == LiveStep.SIZE && it.hasSource } ?: return
        if (input.copy(values = current.input.values, alternate = current.input.alternate) != current.input) return
        if (held(current)) return
        runTask(R.string.live_plan_error) {
            val draft = current.revise(LiveStep.SIZE).copy(input = input)
            commit(draft)
            val solved = Stages.timeSuspending(Stage.SOLVE) { solve(input) }
            studio.logStages(draft, Stages.drain())
            val options = if (draft.basis == SizeBasis.ESTIMATE) solved.map { it.onEstimate() } else solved
            if (options.isEmpty()) {
                error = R.string.live_sizes_error
                return@runTask
            }
            val next = draft.copy(step = LiveStep.LAYOUT, options = options)
            val verified = verify(next)
            commit(next)
            layouts = verified
        }
    }

    fun planAgain() {
        val old = active?.takeIf { it.step == LiveStep.LAYOUT } ?: return
        if (!busy) {
            active = old.revise(LiveStep.SIZE)
            plan(old.input)
        }
    }

    private fun save(next: LiveTicket) = runTask(R.string.live_save_error) { commit(next) }

    fun choose(index: Int) {
        val item = active ?: return
        if (index in layouts && !held(item)) item.select(index)?.let(::save)
    }

    /** Records the choice as shown once more, in the language the customer now reads it in. */
    fun showAgain(recorded: () -> Unit) {
        val item = active?.takeIf { it.step == LiveStep.CUSTOMER && it.selection in layouts } ?: return
        if (held(item)) return
        runTask(R.string.live_save_error) {
            commit(item)
            recorded()
        }
    }

    fun respond(approved: Boolean) {
        val item = active ?: return
        if (item.selection !in layouts || held(item)) return
        val next = item.decide(approved) ?: return
        runTask(R.string.live_save_error) { commit(next, refused = !approved) }
    }
    fun confirm() {
        val item = active ?: return
        if (item.disputed) return
        if (item.step == LiveStep.CHECK && item.approved != null && item.selection in layouts && !held(item)) {
            runTask(R.string.live_save_error) {
                if (!item.practice) {
                    val check = cards.marking(item.id)
                    fault = (check as? MarkingCheck.Broken)?.fault
                    error = when (check) {
                        MarkingCheck.Allowed -> null
                        MarkingCheck.Unsigned -> R.string.card_mark_unsigned
                        is MarkingCheck.Broken -> R.string.studio_chain_broken
                    }
                    if (check != MarkingCheck.Allowed) return@runTask
                }
                commit(item.copy(step = LiveStep.MARK))
                val photographed = item.input.photo != null
                // The guide says so on screen. Without an entry nobody could tell later why the cloth went unmarked.
                if (photographed && withContext(Dispatchers.Default) { StudioMarker.marking(item) } == null) {
                    studio.logSize(item, ClothSizeOutcome.REFUSED, "No safe tape marks on this photographed cloth")
                }
            }
        }
    }
    fun advance(delta: Int) {
        val item = active?.takeIf { it.step == LiveStep.MARK && it.approved != null && !it.disputed } ?: return
        if (delta !in setOf(-1, 1) || held(item)) return
        val session = checkSession
        runTask(R.string.live_save_error) {
            val marking = withContext(Dispatchers.Default) {
                Stages.time(Stage.MARKING) { StudioMarker.marking(item) }
            } ?: return@runTask
            // A pause since the tap asks for the cloth check again. This step must not carry the order past it.
            if (session != checkSession) return@runTask
            val count = marking.steps.size
            val to = item.point + delta
            if (to !in 0..count) return@runTask
            if (to == count && !item.practice) {
                val open = item.uncheckedCuts(marking).map { it.piece }
                if (open.isNotEmpty()) studio.logUnchecked(item, open)
            }
            commit(if (to == count) item.copy(step = LiveStep.DONE) else item.copy(point = to))
        }
    }
    fun edit() {
        val item = active ?: return
        // The cloth is no longer the one that was measured, and no new cloth can take its place in this order.
        val whole = item.remnant == null && !item.disputed
        if (item.step == LiveStep.CHECK && whole) save(item.revise(LiveStep.CLOTH))
    }
    fun back() {
        val item = active ?: return
        if (recheck != null) return leaveRecheck()
        when (item.step) {
            LiveStep.PHOTO, LiveStep.CHECK, LiveStep.DONE -> home()
            LiveStep.CLOTH -> if (item.tapeOnly) {
                home()
            } else {
                save(item.revise(LiveStep.PHOTO))
                item.scan?.takeIf { it.checkBlock(draft ?: item.input) != null }?.check?.let {
                    studio.logSize(item, ClothSizeOutcome.REFUSED, "Left for another photo. ${it.logged()}")
                }
            }
            LiveStep.SIZE -> if (item.remnant != null) {
                home()
            } else {
                save(item.revise(LiveStep.CLOTH).copy(input = draft ?: item.input))
            }
            LiveStep.LAYOUT -> save(item.revise(LiveStep.SIZE))
            // The tailor going back is not the customer refusing.
            LiveStep.CUSTOMER -> item.decide(false)?.let(::save)
            LiveStep.MARK -> save(item.resume())
        }
    }
    fun pause(value: Boolean) {
        paused = value
        if (value) {
            checkSession++
            active = active?.resume()
        } else {
            reloadPreview()
        }
    }
    fun home() {
        if (busy) return
        val ticket = active
        val input = draft
        if (ticket != null && input != null && input != ticket.input) {
            runTask(R.string.live_measure_error) {
                commit(ticket.copy(input = input))
                clearOrder()
            }
        } else {
            clearOrder()
        }
    }
    private fun clearOrder() {
        // Drawing and cards ran on the screen of this order, so what is left belongs to it.
        val left = Stages.drain()
        active?.let { studio.logStages(it, left) }
        draft = null
        recheck = null
        active = null
        layouts = emptyMap()
        preview = null
        error = null
        fault = null
    }
    fun delete(item: LiveTicket) = runTask(R.string.live_delete_error) {
        studio.delete(item.id)
        orders = orders.filterNot { it.id == item.id }
    }
    fun delete(item: UnreadableOrder) = runTask(R.string.live_delete_error) {
        studio.delete(item.id)
        unreadable = unreadable - item
    }
    fun deleteAll() = runTask(R.string.live_delete_error) {
        studio.deleteAll()
        orders = emptyList()
        unreadable = emptyList()
        approvalsToRepeat = 0
    }
}
