package com.onelastcut.core.solver

import kotlin.test.assertEquals

internal data class DifferentialRun(val sampleCount: Int, val python: String?) {
    fun assertComplete(compared: Int, live: Int) {
        assertEquals(sampleCount, compared, "Completed solver comparisons")
        assertEquals(if (python == null) 0 else sampleCount, live, "Completed live oracle comparisons")
    }
}

internal fun differentialRun(requestedCount: String?, python: String?): DifferentialRun {
    if (requestedCount == null) return DifferentialRun(1_000, python)
    val count = requestedCount.toIntOrNull()
    require(count != null && count >= 10_000) { "OLC_SOLVER_ORACLE_CASES must be an integer of at least 10000" }
    require(!python.isNullOrBlank()) { "OLC_SOLVER_ORACLE_PYTHON is required for a nightly run" }
    return DifferentialRun(count, python)
}
