package com.onelastcut.ml

import com.onelastcut.core.model.Backend

/** This build holds no model runtime. The opt-in debug build replaces this file. */
internal fun bundledOpeners(): Map<Backend, ModelOpener> = emptyMap()
