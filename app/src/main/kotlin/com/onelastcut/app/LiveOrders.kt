package com.onelastcut.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.onelastcut.vision.capture.CameraJpeg
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal enum class LiveStep(val title: String) {
    PHOTO("Photograph cloth"),
    CLOTH("Measure the cloth"),
    SIZE("Blouse measurements"),
    LAYOUT("Choose a layout"),
    CUSTOMER("Customer review"),
    CHECK("Before marking"),
    MARK("Mark the outline"),
    DONE("Marking complete"),
}

@Serializable
internal data class OrderPhoto(val path: String, val rotation: Int, val hash: String)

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
) {
    val chosen get() = selection?.let { options.getOrNull(it) }
    fun revise(target: LiveStep) = copy(
        step = target, options = emptyList(), selection = null, approved = null, point = 0,
    )
    fun select(index: Int): LiveTicket? {
        if (step != LiveStep.LAYOUT || options.getOrNull(index)?.fit == null) return null
        return copy(step = LiveStep.CUSTOMER, selection = index, approved = null, point = 0)
    }
    fun decide(accept: Boolean): LiveTicket? {
        if (step != LiveStep.CUSTOMER || chosen?.fit == null || photo == null) return null
        return if (accept) {
            copy(step = LiveStep.CHECK, approved = System.currentTimeMillis())
        } else {
            copy(step = LiveStep.LAYOUT, selection = null, approved = null)
        }
    }
    fun resume() = if (step == LiveStep.MARK) copy(step = LiveStep.CHECK) else this
}

// A manual tape order has no calibrated survey or homography. Never forge an INTAKE_CAPTURED event.
internal class TicketFiles(private val root: File) {
    private fun folder(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(root, id)
    }
    private fun file(id: String) = AtomicFile(File(folder(id), "order.json"))

    fun list(onUnreadable: () -> Unit): List<LiveTicket> = root.listFiles().orEmpty()
        .filter { it.isDirectory }.mapNotNull { dir ->
            runCatching {
                val item = Json.decodeFromString<LiveTicket>(file(dir.name).readFully().decodeToString())
                check(item.id == dir.name)
                item
            }.getOrElse {
                onUnreadable()
                null
            }
        }.sortedByDescending { it.created }

    fun save(ticket: LiveTicket) {
        val out = file(ticket.id)
        val data = Json.encodeToString(ticket).encodeToByteArray()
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
    fun delete(ticket: LiveTicket) {
        check(folder(ticket.id).deleteRecursively())
    }

    private fun original(ticket: LiveTicket): File {
        val base = folder(ticket.id).canonicalFile
        val image = File(base, checkNotNull(ticket.photo).path).canonicalFile
        check(image.path.startsWith(base.path + File.separator))
        return image
    }

    fun attach(ticket: LiveTicket, image: CameraJpeg): LiveTicket {
        require(image.bytes.size in 4..24 * 1024 * 1024 && image.rotationDegrees in setOf(0, 90, 180, 270))
        val name = "${UUID.randomUUID()}.jpg"
        val hash = MessageDigest.getInstance("SHA-256").digest(image.bytes).toHexString()
        write(AtomicFile(File(folder(ticket.id), name)), image.bytes)
        val photo = OrderPhoto(name, image.rotationDegrees, hash)
        return ticket.revise(LiveStep.CLOTH).copy(photo = photo, input = ticket.input.copy(length = "", width = ""))
    }

    fun preview(ticket: LiveTicket): Bitmap {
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
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, opts)
        check(opts.outWidth in 1..8192 && opts.outHeight in 1..8192)
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 1500) {
            opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
        }
        opts.inJustDecodeBounds = false
        val raw = checkNotNull(BitmapFactory.decodeFile(file.path, opts))
        val rotation = Matrix().apply { postRotate(photo.rotation.toFloat()) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, rotation, true)
    }
    fun removePrevious(ticket: LiveTicket) {
        if (ticket.photo != null) original(ticket).delete()
    }
}

internal class LiveOrders(app: Application) : AndroidViewModel(app) {
    private val setup = AtomicFile(File(app.noBackupFilesDir, "scan-table.json"))
    var table by mutableStateOf<ScanTable?>(null)
        private set
    private val files = TicketFiles(File(app.noBackupFilesDir, "tape-orders"))
    var orders by mutableStateOf(emptyList<LiveTicket>())
        private set
    var active by mutableStateOf<LiveTicket?>(null)
        private set
    var preview by mutableStateOf<Bitmap?>(null)
        private set
    var layouts by mutableStateOf(emptyMap<Int, List<Outline>>())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var paused = false
    var checkSession by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    var draft by mutableStateOf<TapeInput?>(null)
        private set

    fun update(input: TapeInput) {
        if (!busy && active?.step in setOf(LiveStep.SIZE, LiveStep.CLOTH)) draft = input
    }

    init {
        load()
    }

    private fun runTask(problem: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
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

    fun load() = runTask("Could not read orders. Check storage and retry.") {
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
        var unreadable = false
        orders = withContext(Dispatchers.IO) { files.list { unreadable = true } }
        if (unreadable) error = "Some orders could not be read."
    }

    fun configure(value: ScanTable?, done: () -> Unit) = runTask("Could not save table settings.") {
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

    private suspend fun commit(next: LiveTicket) {
        withContext(Dispatchers.IO) { files.save(next) }
        orders = (orders.filterNot { it.id == next.id } + next).sortedByDescending { it.created }
        draft = null
        active = if (paused) next.resume() else next
    }

    fun create(reference: String) {
        if (active != null || reference.isBlank()) return
        runTask("Could not create order. Check storage.") { commit(LiveTicket(reference.trim())) }
    }

    fun open(ticket: LiveTicket) = runTask("Could not verify this order. Check the saved photo and layout.") {
        val image = withContext(Dispatchers.IO) { if (ticket.photo != null) files.preview(ticket) else null }
        val verified = verify(ticket)
        check(ticket.step == LiveStep.PHOTO || image != null)
        if (ticket.step >= LiveStep.CUSTOMER) check(ticket.selection in verified.keys)
        preview = image
        layouts = verified
        if (ticket.step >= LiveStep.CHECK) check(ticket.approved != null)
        val total = verified[ticket.selection]?.sumOf { it.outline.vertices.size } ?: 0
        if (ticket.step >= LiveStep.CHECK) check(ticket.point in 0 until total)
        active = ticket.resume()
    }

    private suspend fun verify(ticket: LiveTicket) = withContext(Dispatchers.Default) {
        ticket.options.mapIndexedNotNull { index, option ->
            if (option.fit == null) null else index to checkNotNull(LivePlanning.replay(ticket.input, option))
        }.toMap()
    }

    fun capture(image: CameraJpeg) {
        val old = active?.takeIf { it.step == LiveStep.PHOTO } ?: return
        runTask("Could not save the photo. Check storage and retake.") {
            val next = withContext(Dispatchers.IO) { files.attach(old, image) }
            val picture = withContext(Dispatchers.IO) { files.preview(next) }
            val result = withContext(Dispatchers.Default) { ClothScanner.read(picture, table) }
            commit(next.copy(scan = result, input = result.applyTo(next.input)))
            preview = picture
            withContext(Dispatchers.IO) { files.removePrevious(old) }
        }
    }

    fun scanAgain() {
        val item = active?.takeIf { it.step == LiveStep.CLOTH } ?: return
        val photo = preview ?: return
        runTask("Scan failed. Use tape measurements.") {
            val result = withContext(Dispatchers.Default) { ClothScanner.read(photo, table) }
            val input = draft ?: item.input
            val stale = item.scan?.grain != null && item.scan.applyTo(input) == input
            val revised = if (result.grain != null || stale) result.applyTo(input) else input
            commit(item.copy(scan = result, input = revised))
        }
    }

    fun cloth(input: TapeInput) {
        val item = active?.takeIf { it.step == LiveStep.CLOTH && it.photo != null && input.measured } ?: return
        save(item.revise(LiveStep.SIZE).copy(input = input))
    }

    fun plan(input: TapeInput) {
        val current = active?.takeIf { it.step == LiveStep.SIZE && it.photo != null } ?: return
        if (input.length != current.input.length || input.width != current.input.width) return
        runTask("Layout check failed. Review the measurements and retry.") {
            val draft = current.revise(LiveStep.SIZE).copy(input = input)
            commit(draft)
            val options = LivePlanning.solve(input)
            if (options.isEmpty()) {
                error = "Check the measurements and shorter sleeve."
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

    private fun save(next: LiveTicket) = runTask("Could not save changes. Check storage and retry.") { commit(next) }

    fun choose(index: Int) {
        if (index in layouts) active?.select(index)?.let(::save)
    }
    fun respond(approved: Boolean) {
        val item = active ?: return
        if (item.selection in layouts) item.decide(approved)?.let(::save)
    }
    fun confirm() {
        val item = active ?: return
        if (item.step == LiveStep.CHECK && item.approved != null && item.selection in layouts) {
            save(item.copy(step = LiveStep.MARK))
        }
    }
    fun advance(delta: Int) {
        val item = active?.takeIf { it.step == LiveStep.MARK && it.approved != null } ?: return
        val count = layouts[item.selection]?.sumOf { it.outline.vertices.size } ?: return
        val to = item.point + delta
        if (delta !in setOf(-1, 1) || to !in 0..count) return
        save(if (to == count) item.copy(step = LiveStep.DONE) else item.copy(point = to))
    }
    fun edit() {
        val item = active ?: return
        if (item.step == LiveStep.CHECK) save(item.revise(LiveStep.CLOTH))
    }
    fun back() {
        val item = active ?: return
        when (item.step) {
            LiveStep.PHOTO, LiveStep.CHECK, LiveStep.DONE -> home()
            LiveStep.CLOTH -> save(item.revise(LiveStep.PHOTO))
            LiveStep.SIZE -> save(item.revise(LiveStep.CLOTH).copy(input = draft ?: item.input))
            LiveStep.LAYOUT -> save(item.revise(LiveStep.SIZE))
            LiveStep.CUSTOMER -> respond(false)
            LiveStep.MARK -> save(item.resume())
        }
    }
    fun pause(value: Boolean) {
        paused = value
        if (value) {
            checkSession++
            active = active?.resume()
        }
    }
    fun home() {
        if (busy) return
        val ticket = active
        val input = draft
        if (ticket != null && input != null && input != ticket.input) {
            runTask("Could not save measurements. Retry.") {
                commit(ticket.copy(input = input))
                clearOrder()
            }
        } else {
            clearOrder()
        }
    }
    private fun clearOrder() {
        draft = null
        active = null
        layouts = emptyMap()
        preview = null
        error = null
    }
    fun delete(item: LiveTicket) = runTask("Could not remove this order.") {
        withContext(Dispatchers.IO) { files.delete(item) }
        orders = orders.filterNot { it.id == item.id }
    }
}
