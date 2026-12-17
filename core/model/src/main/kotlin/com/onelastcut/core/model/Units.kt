package com.onelastcut.core.model

import kotlinx.serialization.Serializable

/** Millimetres, for measurements still in progress. Anything stored, hashed, shown or verified is [Um]. */
@JvmInline
@Serializable
value class Mm(val value: Double)

/** Whole micrometres. An eighth of an inch is exactly 3175. */
@JvmInline
@Serializable
value class Um(val value: Long)

/** A distance the tailor can read off a tape: a whole count of one tape unit. */
@Serializable
data class TapeDistance(val count: Int, val unit: TapeUnit)

/** Sixteenths are used only where no eighth passes exact verification (solver spec, section 5). */
@Serializable
enum class TapeUnit { EIGHTH_INCH, SIXTEENTH_INCH, MILLIMETRE }
