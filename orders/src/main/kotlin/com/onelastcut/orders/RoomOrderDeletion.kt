package com.onelastcut.orders

import android.database.sqlite.SQLiteException
import com.onelastcut.core.model.OrderId
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal sealed interface OrderDeletion {
    data object Deleted : OrderDeletion
    data class Failed(val cause: Exception) : OrderDeletion
}

/** Cleanup for the prototype journal and run log, which currently live in separate databases. */
internal class RoomOrderDeletion(
    private val journal: OrderJournalDatabase,
    private val logs: RunLogDatabase,
    private val files: File,
    private val cache: File,
    private val unlink: (Path) -> Unit = { Files.delete(it) },
) {
    private val mutex = Mutex()

    // The future store must exclude concurrent writes and retain the order number for retries.
    suspend fun deleteOrder(id: OrderId, orderNo: Int? = null): OrderDeletion = remove {
        journal.journal().deleteOrder(id.value)
        logs.log().deleteForOrder(id.value)
        val names = buildList {
            val value = id.value
            if (rawName.matches(value) && !encodedName.matches(value)) add(value)
            if (value.length in 1..48) {
                add(value.map { it.code.toHexString().takeLast(4) }.joinToString("", prefix = "id-"))
            }
        }
        for (name in names) {
            removeChild(files.toPath().resolve("orders"), name)
            removeChild(cache.toPath().resolve("previews"), name)
        }
        orderNo?.let { removeChild(cache.toPath().resolve("exports"), it.toString()) }
    }

    suspend fun deleteAll(): OrderDeletion = remove {
        journal.journal().deleteAll()
        logs.log().deleteAll()
        removeTree(files.toPath().resolve("orders"))
        removeTree(cache.toPath().resolve("previews"))
        removeTree(cache.toPath().resolve("exports"))
    }

    private suspend fun remove(action: suspend () -> Unit): OrderDeletion = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                action()
                OrderDeletion.Deleted
            } catch (failure: SQLiteException) {
                OrderDeletion.Failed(failure)
            } catch (failure: IOException) {
                OrderDeletion.Failed(failure)
            } catch (failure: SecurityException) {
                OrderDeletion.Failed(failure)
            }
        }
    }

    private fun removeChild(parent: Path, name: String) {
        val attrs = try {
            Files.readAttributes(parent, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return
        }
        if (!attrs.isDirectory) throw IOException("Order storage is not a directory")
        removeTree(parent.resolve(name))
    }

    private fun removeTree(path: Path) {
        // The default walker unlinks a symlink rather than traversing its target.
        Files.walkFileTree(
            path,
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    unlink(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    unlink(dir)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    if (file == path && exc is NoSuchFileException) return FileVisitResult.CONTINUE
                    throw exc
                }
            },
        )
    }

    private companion object {
        val rawName = Regex("[A-Za-z0-9_-]{1,255}")
        val encodedName = Regex("id-(?:[0-9a-f]{4}){1,48}", RegexOption.IGNORE_CASE)
    }
}
