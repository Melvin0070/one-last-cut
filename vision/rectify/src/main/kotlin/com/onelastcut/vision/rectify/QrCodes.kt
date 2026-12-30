package com.onelastcut.vision.rectify

import org.opencv.core.CvException
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.objdetect.QRCodeDetector
import org.opencv.objdetect.QRCodeEncoder
import org.opencv.objdetect.QRCodeEncoder_Params

private const val CHECK_SCALE = 8

/** White modules every side of a printed code needs. */
const val QR_QUIET_MODULES = 4

/** A square of modules, true for black, with no white border. */
class QrModules(val size: Int, private val black: BooleanArray) {
    init {
        require(black.size == size * size)
    }

    fun black(column: Int, row: Int) = black[row * size + column]

    /** One byte per pixel, with the white border, at [scale] pixels a module. */
    internal fun luma(scale: Int): Pair<Int, ByteArray> {
        val side = (size + 2 * QR_QUIET_MODULES) * scale
        val pixels = ByteArray(side * side) { at ->
            val column = at % side / scale - QR_QUIET_MODULES
            val row = at / side / scale - QR_QUIET_MODULES
            if (column in 0 until size && row in 0 until size && black(column, row)) 0 else -1
        }
        return side to pixels
    }
}

sealed interface QrDrawing {
    data class Ready(val modules: QrModules) : QrDrawing

    /** OpenCV does not load on this phone, or what it drew did not read back as the same text. */
    data object Unavailable : QrDrawing
}

sealed interface QrReading {
    data class Text(val value: String) : QrReading
    data object NoCode : QrReading

    /** OpenCV does not load on this phone. */
    data object Unavailable : QrReading
}

/** QR codes with the OpenCV already in the app (decision 0024). Calls block for tens of milliseconds or more. */
object QrCodes {
    /** Byte mode, medium correction. The code is read back before it is returned, so a bad one never reaches a card. */
    fun draw(text: String): QrDrawing = native(QrDrawing.Unavailable) {
        val params = QRCodeEncoder_Params().apply {
            set_mode(QRCodeEncoder.MODE_BYTE)
            set_correction_level(QRCodeEncoder.CORRECT_LEVEL_M)
        }
        val drawn = Mat()
        val modules = try {
            QRCodeEncoder.create(params).encode(text, drawn)
            val pixels = ByteArray(drawn.rows() * drawn.cols())
            drawn.get(0, 0, pixels)
            trimmed(pixels, drawn.cols())
        } finally {
            drawn.release()
        }
        val (side, luma) = modules?.luma(CHECK_SCALE) ?: return@native QrDrawing.Unavailable
        if (read(side, side, luma) == QrReading.Text(text)) QrDrawing.Ready(modules) else QrDrawing.Unavailable
    }

    fun read(width: Int, height: Int, luma: ByteArray): QrReading {
        require(luma.size == width * height)
        return native(QrReading.Unavailable) {
            val image = Mat(height, width, CvType.CV_8UC1)
            try {
                image.put(0, 0, luma)
                val text = QRCodeDetector().detectAndDecode(image)
                if (text.isNullOrEmpty()) QrReading.NoCode else QrReading.Text(text)
            } finally {
                image.release()
            }
        }
    }

    private fun <T> native(otherwise: T, block: () -> T): T = try {
        if (nativeDetectorReady) block() else otherwise
    } catch (_: LinkageError) {
        otherwise
    } catch (_: CvException) {
        otherwise
    }
}

/** The encoder adds a white border of its own, so the code is cut to its outermost black modules. */
internal fun trimmed(pixels: ByteArray, columns: Int): QrModules? {
    val black = pixels.indices.filter { pixels[it].toInt() == 0 }
    if (black.isEmpty()) return null
    val left = black.minOf { it % columns }
    val top = black.minOf { it / columns }
    val size = black.maxOf { it % columns } - left + 1
    if (black.maxOf { it / columns } - top + 1 != size) return null
    return QrModules(
        size,
        BooleanArray(size * size) {
            pixels[(top + it / size) * columns + left + it % size].toInt() ==
                0
        },
    )
}
