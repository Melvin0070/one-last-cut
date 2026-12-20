package com.onelastcut.ml

import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.ModelId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class DeviceModelRuntimeTest {
    @Test
    fun `with no bundled model the runtime reports nothing ran and never returns outputs`() = runTest {
        val runtime = deviceModelRuntime(
            device = { DeviceFacts(null, null, null, null, "soc", "phone", 16_384) },
            soc = "soc",
            fingerprint = "build",
            releaseScope = backgroundScope,
        )
        val report = runtime.selfTest()
        assertTrue(report.trials.isEmpty())
        assertTrue(report.chosen.isEmpty())
        for (model in ModelId.entries) {
            val result = runtime.run(model, emptyMap())
            assertTrue(result.outputs.isEmpty())
            assertEquals("failed:model_outside_chain", result.facts.delegateStatus)
        }
    }
}
