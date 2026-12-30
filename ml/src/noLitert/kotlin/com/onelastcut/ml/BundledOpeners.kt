package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import java.nio.ByteBuffer

/** This build holds no model runtime. The opt-in debug build replaces this file. */
internal fun bundledOpeners(): Map<Backend, (ByteBuffer) -> LiteRtInterpreter> = emptyMap()
