package com.onelastcut.app

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Sha256
import com.onelastcut.vision.capture.CameraJpeg
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PrivateStillSaverTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val order = OrderId("../other/order")
    private val capture = CaptureId("../../photo")

    @Test
    fun `original bytes and digest can be read by a later owner independently of input mutations`() = runBlocking {
        val root = temporary.newFolder().toPath()
        val input = original()
        val expected = input.copyOf()
        val first = assertIs<PrivateStillSave.Stored>(
            PrivateStillSaver(root.toFile()).save(order, capture, camera(input)),
        )
        input.fill(0)
        val resolved = root.resolve(first.original.path).normalize()
        assertTrue(resolved.startsWith(root.resolve("orders")))
        assertFalse(Path.of(first.original.path).isAbsolute)
        assertEquals(3, Path.of(first.original.path).nameCount)
        val onDisk = Files.readAllBytes(resolved)
        assertContentEquals(expected, onDisk)
        assertEquals(Sha256(MessageDigest.getInstance("SHA-256").digest(onDisk).toHexString()), first.sha256)
        assertEquals(expected.size, first.byteCount)
        assertEquals(31, first.widthPx)
        assertEquals(17, first.heightPx)
        assertEquals(90, first.rotationDegrees)
        assertEquals(42L, first.proxyTimestampNanos)
        val later = PrivateStillSaver(root.toFile())
        assertEquals(PrivateStillSave.Refused.DUPLICATE, later.save(order, capture, camera(original(255))))
        assertContentEquals(expected, Files.readAllBytes(resolved))
        val other = assertIs<PrivateStillSave.Stored>(later.save(OrderId("other"), capture, camera(original(255))))
        assertFalse(first.original == other.original)
        assertEquals(2, regularFiles(root).size)
    }

    @Test
    fun `concurrent writes to one capture publish exactly one complete original`() = runBlocking {
        val root = temporary.newFolder().toPath()
        val originals = listOf(original(), original(255))
        val results = originals.map { bytes ->
            async(Dispatchers.IO) { PrivateStillSaver(root.toFile()).save(order, capture, camera(bytes)) }
        }.awaitAll()
        val winner = results.indexOfFirst { it is PrivateStillSave.Stored }
        val receipt = assertIs<PrivateStillSave.Stored>(results[winner])
        assertEquals(PrivateStillSave.Refused.DUPLICATE, results[1 - winner])
        assertContentEquals(originals[winner], Files.readAllBytes(root.resolve(receipt.original.path)))
        assertEquals(listOf(root.resolve(receipt.original.path)), regularFiles(root))
    }

    @Test
    fun `symlink directories and occupied non-directory sinks fail closed`() = runBlocking {
        val outside = temporary.newFolder().toPath()
        val root = temporary.newFolder().toPath()
        val orders = root.resolve("orders")
        Files.createSymbolicLink(orders, outside)
        val saver = PrivateStillSaver(root.toFile())
        assertEquals(PrivateStillSave.Refused.STORAGE_UNAVAILABLE, saver.save(order, capture, camera(original())))
        assertTrue(regularFiles(outside).isEmpty())
        Files.delete(orders)
        val sentinel = byteArrayOf(42)
        Files.write(orders, sentinel)
        assertEquals(PrivateStillSave.Refused.STORAGE_UNAVAILABLE, saver.save(order, capture, camera(original())))
        assertContentEquals(sentinel, Files.readAllBytes(orders))
    }

    @Test
    fun `publishing moves the staged file and never replaces a taken name`() {
        val dir = temporary.newFolder().toPath()
        val stage = Files.write(dir.resolve(".still.part"), byteArrayOf(1, 2, 3))
        val target = dir.resolve("still.jpg")
        assertTrue(publishWithoutReplacing(stage, target))
        assertFalse(Files.exists(stage), "A rename leaves one name, a hard link would leave two")
        assertContentEquals(byteArrayOf(1, 2, 3), Files.readAllBytes(target))
        val second = Files.write(dir.resolve(".other.part"), byteArrayOf(9))
        assertFalse(publishWithoutReplacing(second, target))
        assertContentEquals(byteArrayOf(1, 2, 3), Files.readAllBytes(target))
        assertTrue(Files.exists(second))
    }

    @Test
    fun `preexisting target symlink is never followed or replaced`() = runBlocking {
        val root = temporary.newFolder().toPath()
        val saver = PrivateStillSaver(root.toFile())
        val first = assertIs<PrivateStillSave.Stored>(saver.save(order, capture, camera(original())))
        val target = root.resolve(first.original.path)
        Files.delete(target)
        val outside = temporary.newFile().toPath()
        val sentinel = byteArrayOf(7)
        Files.write(outside, sentinel)
        Files.createSymbolicLink(target, outside)
        assertEquals(PrivateStillSave.Refused.DUPLICATE, saver.save(order, capture, camera(original(255))))
        assertTrue(Files.isSymbolicLink(target))
        assertContentEquals(sentinel, Files.readAllBytes(outside))
        assertEquals(listOf(target), regularFiles(root))
    }

    @Test
    fun `out of bounds input and cancelled callers do not create files`() = runBlocking {
        val root = temporary.newFolder().toPath()
        val saver = PrivateStillSaver(root.toFile())
        val invalidInputs = listOf(
            camera(byteArrayOf()),
            camera(ByteArray(24 * 1024 * 1024 + 1)),
            camera(original(), 6145),
        )
        for (invalid in invalidInputs) {
            assertEquals(PrivateStillSave.Refused.INPUT_LIMIT, saver.save(order, capture, invalid))
        }
        assertEquals(
            PrivateStillSave.Refused.INPUT_LIMIT,
            saver.save(OrderId("x".repeat(49)), capture, camera(original())),
        )
        var returned = false
        val child = launch(start = CoroutineStart.UNDISPATCHED) {
            coroutineContext[Job]!!.cancel()
            saver.save(order, capture, camera(original()))
            returned = true
        }
        child.join()
        assertTrue(child.isCancelled)
        assertFalse(returned)
        assertFalse(Files.exists(root.resolve("orders")))
    }

    private fun regularFiles(root: Path): List<Path> = Files.walk(root).use { paths ->
        paths.filter { !Files.isDirectory(it) }.toList()
    }

    private fun original(color: Int = 0): ByteArray {
        val image = BufferedImage(31, 17, BufferedImage.TYPE_BYTE_GRAY)
        for (x in 0 until image.width) for (y in 0 until image.height) image.raster.setSample(x, y, 0, color)
        return ByteArrayOutputStream().also { check(ImageIO.write(image, "jpeg", it)) }.toByteArray()
    }

    private fun camera(bytes: ByteArray, width: Int = 31): CameraJpeg {
        // Tests use transport objects without opening a camera or widening its internal constructor.
        val constructor = CameraJpeg::class.java.getDeclaredConstructor(
            ByteArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Long::class.javaPrimitiveType,
        )
        constructor.isAccessible = true
        return constructor.newInstance(bytes, width, 17, 90, 42L)
    }
}
