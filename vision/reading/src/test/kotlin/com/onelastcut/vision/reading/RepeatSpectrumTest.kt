package com.onelastcut.vision.reading

import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals

class RepeatSpectrumTest {
    @Test
    fun `FFT agrees with direct signed linear correlation including near lag boundary`() {
        val n = 39
        val signal = DoubleArray(n * n) { ((11 * it + 3 * (it / n) * (it % n)) % 53).toDouble() }
        val spectrum = RepeatSpectrum(signal, n)
        val mean = signal.average()
        val weighted = DoubleArray(n * n) { i -> (signal[i] - mean) * hann(i % n, n) * hann(i / n, n) }
        val energy = weighted.sumOf { it * it }
        for ((dx, dy) in listOf(0 to 0, 13 to -17, -19 to 4, 19 to 19, 24 to 0, 0 to -24)) {
            var direct = 0.0
            for (y in 0 until n) {
                for (x in 0 until n) {
                    if (x + dx in 0 until n && y + dy in 0 until n) {
                        direct += weighted[y * n + x] * weighted[(y + dy) * n + x + dx]
                    }
                }
            }
            assertEquals(direct / energy, spectrum.tapered(dx, dy), 1e-10, "lag ($dx, $dy)")
        }
    }

    private fun hann(i: Int, n: Int) = (1 - cos(2 * PI * i / (n - 1))) / 2
}
