package com.onelastcut.ml

import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.ModelRuntime
import kotlinx.coroutines.CoroutineScope

/**
 * The runtime the app ships. No model asset or reference tensor is bundled yet (decision 0005 needs both before a
 * backend may run), so no model has a binder: the self-test lists no trial and every run answers
 * `failed:model_outside_chain`, which callers must read as "AI reading disabled". A model becomes runnable by adding
 * its binder here, never by a default that pretends.
 */
fun deviceModelRuntime(
    device: () -> DeviceFacts,
    soc: String,
    fingerprint: String,
    releaseScope: CoroutineScope,
): ModelRuntime = BoundModelRuntime(emptyMap(), device, soc, fingerprint, releaseScope)
