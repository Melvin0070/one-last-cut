package com.onelastcut.core.model

import kotlinx.serialization.Serializable

/** A sentence by template key and arguments, so it can be shown or spoken in any language. */
@Serializable
data class SpokenText(val textKey: String, val args: Map<String, SpokenArg> = emptyMap())

@Serializable
sealed interface SpokenArg {
    @Serializable
    data class Distance(val value: TapeDistance) : SpokenArg

    @Serializable
    data class Count(val value: Int) : SpokenArg

    @Serializable
    data class Decimal(val value: Double) : SpokenArg

    /** Another template key, for example a piece name. */
    @Serializable
    data class Term(val textKey: String) : SpokenArg
}

/** One cause and one action. A refusal is a result of its stage, never an exception. */
@Serializable
data class Refused(val cause: SpokenText, val action: SpokenText) : CaptureResult, RectifyResult, ReadResult
