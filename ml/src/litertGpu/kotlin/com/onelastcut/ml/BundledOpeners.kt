package com.onelastcut.ml

import com.onelastcut.core.model.Backend

/** The backends the app may try in this build. An NPU opener joins this map; its callers do not change. */
internal fun bundledOpeners(): Map<Backend, ModelOpener> = mapOf(
    Backend.GPU to { model, file ->
        openCompiledGpu(model, compiledModelFile(file, readSignature(model)), BuildConfig.LITERT_GPU)
    },
    Backend.CPU to { model, _ -> openBundledInterpreter(model) },
)
