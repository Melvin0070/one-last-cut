package com.onelastcut.core.solver

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DifferentialRunTest {
    @Test
    fun `local run retains the optional oracle and smoke count`() {
        assertEquals(DifferentialRun(1_000, null), differentialRun(null, null))
        assertEquals(DifferentialRun(1_000, "python"), differentialRun(null, "python"))
    }

    @Test
    fun `requested nightly count requires an oracle`() {
        for (missing in listOf(null, "", " ")) {
            assertFailsWith<IllegalArgumentException> { differentialRun("10000", missing) }
        }
        assertEquals(DifferentialRun(10_000, "python"), differentialRun("10000", "python"))
        assertEquals(DifferentialRun(12_345, "python"), differentialRun("12345", "python"))
    }

    @Test
    fun `malformed and below minimum counts never fall back to smoke`() {
        for (bad in listOf("", "nightly", "-1", "0", "1000", "9999", "2147483648")) {
            assertFailsWith<IllegalArgumentException>(bad) { differentialRun(bad, "python") }
        }
    }

    @Test
    fun `requested run cannot report success with partial or zero execution`() {
        val run = differentialRun("10000", "python")
        for ((compared, live) in listOf(0 to 0, 10_000 to 0, 10_000 to 9_999, 9_999 to 10_000)) {
            assertFailsWith<AssertionError> { run.assertComplete(compared, live) }
        }
        run.assertComplete(10_000, 10_000)
    }
}
