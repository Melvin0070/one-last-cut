package com.onelastcut.vision.rectify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The encoder and detector are native, so their round trip is in the instrumented check. */
class QrCodesTest {
    private fun pixels(vararg rows: String) =
        rows.joinToString("").map { if (it == '#') 0.toByte() else (-1).toByte() }.toByteArray()

    @Test
    fun `the encoder's own border is cut off and the printed border is four modules`() {
        val modules = assertNotNull(trimmed(pixels(".....", ".##..", ".#...", ".....", "....."), 5))
        assertEquals(2, modules.size)
        assertEquals(listOf(true, true, true, false), (0..3).map { modules.black(it % 2, it / 2) })
        val (side, luma) = modules.luma(3)
        assertEquals((2 + 2 * QR_QUIET_MODULES) * 3, side)
        val dark = luma.indices.filter { luma[it].toInt() == 0 }
        assertEquals(3 * 9, dark.size)
        assertEquals(12 * side + 12, dark.first())
    }

    @Test
    fun `a blank or lopsided drawing is not a code`() {
        assertNull(trimmed(pixels("..", ".."), 2))
        assertNull(trimmed(pixels("##", ".."), 2))
    }
}
