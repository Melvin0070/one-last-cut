package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import java.nio.ByteBuffer

/** The backends the app may try in this build. */
internal fun bundledOpeners(): Map<Backend, (ByteBuffer) -> LiteRtInterpreter> =
    mapOf(Backend.CPU to ::openBundledInterpreter)
