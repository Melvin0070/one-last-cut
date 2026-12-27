package com.onelastcut.app

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Sha256
import com.onelastcut.vision.capture.CameraJpeg
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal sealed interface PrivateStillSave {
    /** Source-byte receipt only. Proxy metadata is copied, not verified or promoted to a core Still. */
    data class Stored(
        val original: FileRef,
        val sha256: Sha256,
        val byteCount: Int,
        val widthPx: Int,
        val heightPx: Int,
        val rotationDegrees: Int,
        val proxyTimestampNanos: Long,
    ) : PrivateStillSave

    enum class Refused : PrivateStillSave { INPUT_LIMIT, DUPLICATE, STORAGE_UNAVAILABLE }
}

/**
 * Takes the trusted app context's filesDir. Run on an I/O dispatcher and keep the source stable during the copy.
 * The private directory must not be renamed or mutated by another app component during save, except for other
 * saver calls. This does not open an order, approve a capture, or register it for deletion.
 */
internal class PrivateStillSaver(private val filesDir: File) {
    suspend fun save(order: OrderId, capture: CaptureId, jpeg: CameraJpeg): PrivateStillSave {
        val context = coroutineContext
        context.ensureActive()
        val orderPart = component(order.value) ?: return PrivateStillSave.Refused.INPUT_LIMIT
        val capturePart = component(capture.value) ?: return PrivateStillSave.Refused.INPUT_LIMIT
        if (jpeg.bytes.size !in 4..MAX_BYTES || jpeg.widthPx !in 1..MAX_SIDE || jpeg.heightPx !in 1..MAX_SIDE ||
            jpeg.widthPx.toLong() * jpeg.heightPx > MAX_PIXELS || jpeg.rotationDegrees !in setOf(0, 90, 180, 270)
        ) {
            return PrivateStillSave.Refused.INPUT_LIMIT
        }
        val snapshot = jpeg.bytes.copyOf()
        val expected = sha256().digest(snapshot)
        val relative = "orders/$orderPart/still-$capturePart.jpg"
        val root = filesDir.toPath().toAbsolutePath()
        val orders = root.resolve("orders")
        val dir = orders.resolve(orderPart)
        val target = root.resolve(relative)
        var staging: Path? = null
        var published = false
        var committed = false
        try {
            context.ensureActive()
            requireDirectory(root)
            createDirectory(orders)
            createDirectory(dir)
            val stage = Files.createTempFile(dir, ".still-", ".part")
            staging = stage
            FileChannel.open(stage, WRITE, NOFOLLOW_LINKS).use { file ->
                var offset = 0
                while (offset < snapshot.size) {
                    context.ensureActive()
                    val buffer = ByteBuffer.wrap(snapshot, offset, minOf(CHUNK_BYTES, snapshot.size - offset))
                    while (buffer.hasRemaining()) file.write(buffer)
                    offset = buffer.position()
                }
                file.force(true)
            }
            val actual = readDigest(stage, snapshot.size, context)
            if (!actual.contentEquals(expected)) return PrivateStillSave.Refused.STORAGE_UNAVAILABLE
            context.ensureActive()
            if (!publishWithoutReplacing(stage, target)) {
                context.ensureActive()
                return PrivateStillSave.Refused.DUPLICATE
            }
            published = true
            staging = null
            // Sync the new name and every possibly new ancestor, from child to parent.
            syncDirectory(dir)
            syncDirectory(orders)
            syncDirectory(root)
            context.ensureActive()
            committed = true
            return PrivateStillSave.Stored(
                FileRef(relative), Sha256(actual.toHexString()), snapshot.size, jpeg.widthPx, jpeg.heightPx,
                jpeg.rotationDegrees, jpeg.proxyTimestampNanos,
            )
        } catch (_: IOException) {
            context.ensureActive()
            return PrivateStillSave.Refused.STORAGE_UNAVAILABLE
        } catch (_: SecurityException) {
            context.ensureActive()
            return PrivateStillSave.Refused.STORAGE_UNAVAILABLE
        } catch (_: UnsupportedOperationException) {
            context.ensureActive()
            return PrivateStillSave.Refused.STORAGE_UNAVAILABLE
        } finally {
            if (!committed) {
                // Best effort only: a crash or broken storage can leave unacknowledged files for future recovery.
                if (published) cleanup(target)
                staging?.let(::cleanup)
            }
        }
    }
}

private const val MAX_BYTES = 24 * 1024 * 1024
private const val MAX_SIDE = 6144
private const val MAX_PIXELS = 16_000_000L
private const val CHUNK_BYTES = 64 * 1024

// Encode code units injectively, even for unpaired surrogates, on case-insensitive filesystems too.
private fun component(value: String): String? = value.takeIf { it.length in 1..48 }
    ?.map { it.code.toHexString().takeLast(4) }
    ?.joinToString(separator = "", prefix = "id-")

private fun createDirectory(path: Path) {
    try {
        Files.createDirectory(path)
    } catch (_: FileAlreadyExistsException) {
        // Concurrent saves may create the directory first. A symlink or non-directory is never accepted.
    }
    requireDirectory(path)
}

private fun requireDirectory(path: Path) {
    if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw IOException("Private still directory unavailable")
}

private fun syncDirectory(path: Path) {
    FileChannel.open(path, READ, NOFOLLOW_LINKS).use { it.force(true) }
}

private fun cleanup(path: Path) {
    try {
        if (Files.deleteIfExists(path)) syncDirectory(path.parent)
    } catch (_: IOException) {
        // No receipt was issued. Do not expose a path or any source data in diagnostics.
    } catch (_: SecurityException) {
        // A denied cleanup must not mask cancellation or the original storage failure.
    } catch (_: UnsupportedOperationException) {
        // Some providers do not support syncing directories.
    }
}

private val publishing = Any()

/**
 * Renames [stage] to [target] in the same directory, or returns false when that name is taken. Android's security
 * policy denies apps hard links, and a rename silently replaces, so the check and the rename share one lock. The
 * private directory has no other writer, and a crash leaves either the staged name or the whole file.
 */
internal fun publishWithoutReplacing(stage: Path, target: Path): Boolean = synchronized(publishing) {
    if (Files.exists(target, NOFOLLOW_LINKS)) return false
    Files.move(stage, target, ATOMIC_MOVE)
    true
}

private fun sha256(): MessageDigest = MessageDigest.getInstance("SHA-256")

private fun readDigest(path: Path, expectedSize: Int, context: CoroutineContext): ByteArray {
    val digest = sha256()
    val buffer = ByteBuffer.allocate(CHUNK_BYTES)
    var size = 0
    FileChannel.open(path, READ, NOFOLLOW_LINKS).use { file ->
        while (true) {
            context.ensureActive()
            val count = file.read(buffer)
            if (count == -1) break
            size += count
            if (size > expectedSize) throw IOException("Private still size changed")
            digest.update(buffer.array(), 0, count)
            buffer.clear()
        }
    }
    if (size != expectedSize) throw IOException("Private still size changed")
    return digest.digest()
}
