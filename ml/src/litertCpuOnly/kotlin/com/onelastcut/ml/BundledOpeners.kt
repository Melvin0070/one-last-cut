package com.onelastcut.ml

import com.onelastcut.core.model.Backend

/** The backends the app may try in this build. */
internal fun bundledOpeners(): Map<Backend, ModelOpener> =
    mapOf(Backend.CPU to { model, _ -> openBundledInterpreter(model) })
