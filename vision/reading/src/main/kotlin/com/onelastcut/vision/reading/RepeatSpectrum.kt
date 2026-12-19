package com.onelastcut.vision.reading

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Linear autocorrelation from a zero-padded 2-D FFT. The padding prevents wrapping across the crop. */
internal class RepeatSpectrum(signal: DoubleArray, private val side: Int) {
    // Only lags through half the window plus the peak-neighborhood radius are ever read.
    private val size = Integer.highestOneBit(side + side / 2 + PEAK_RADIUS - 1) shl 1
    private val real = DoubleArray(size * size)
    private val imag = DoubleArray(size * size)
    private val taper = DoubleArray(side) { 0.5 - 0.5 * cos(2 * PI * it / (side - 1)) }
    private val overlap = DoubleArray(side / 2 + 2) { d ->
        (0 until side - d).sumOf { taper[it] * taper[it + d] }
    }

    init {
        val mean = signal.average()
        for (y in 0 until side) {
            for (x in 0 until side) {
                real[y * size + x] = (signal[y * side + x] - mean) * taper[y] * taper[x]
            }
        }
        val fft = Radix2(size)
        transform(fft, inverse = false)
        for (i in real.indices) {
            real[i] = real[i] * real[i] + imag[i] * imag[i]
            imag[i] = 0.0
        }
        transform(fft, inverse = true)
    }

    private fun transform(fft: Radix2, inverse: Boolean) {
        for (i in 0 until size) fft.line(real, imag, i * size, 1, inverse)
        for (i in 0 until size) fft.line(real, imag, i, size, inverse)
    }

    fun tapered(x: Int, y: Int): Double =
        if (real[0] > 0.0) real[(y and (size - 1)) * size + (x and (size - 1))] / real[0] else 0.0

    /** Compare peaks on the same scale despite less shared Hann weight at long lags. */
    fun corrected(x: Int, y: Int): Double =
        tapered(x, y) * overlap[0] * overlap[0] / (overlap[kotlin.math.abs(x)] * overlap[kotlin.math.abs(y)])
}

private class Radix2(private val size: Int) {
    private val bits = Integer.numberOfTrailingZeros(size)
    private val reverse = IntArray(size) { Integer.reverse(it) ushr (32 - bits) }
    private val cosines = DoubleArray(size / 2) { cos(2 * PI * it / size) }
    private val sines = DoubleArray(size / 2) { sin(2 * PI * it / size) }

    fun line(real: DoubleArray, imag: DoubleArray, offset: Int, stride: Int, inverse: Boolean) {
        for (i in 0 until size) {
            val j = reverse[i]
            if (i >= j) continue
            val p = offset + i * stride
            val q = offset + j * stride
            val r = real[p]
            val m = imag[p]
            real[p] = real[q]
            imag[p] = imag[q]
            real[q] = r
            imag[q] = m
        }
        var span = 2
        while (span <= size) {
            val half = span / 2
            for (start in 0 until size step span) {
                for (k in 0 until half) {
                    val t = k * (size / span)
                    val c = cosines[t]
                    val s = if (inverse) sines[t] else -sines[t]
                    val p = offset + (start + k) * stride
                    val q = p + half * stride
                    val r = c * real[q] - s * imag[q]
                    val m = c * imag[q] + s * real[q]
                    real[q] = real[p] - r
                    imag[q] = imag[p] - m
                    real[p] += r
                    imag[p] += m
                }
            }
            span *= 2
        }
        // The common inverse FFT scale cancels against zero lag.
    }
}
