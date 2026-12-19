package com.onelastcut.app

import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Um

internal data class QuarterInput(val text: String, val mm: Mm, val um: Um)

internal fun quarterInput(text: String): QuarterInput? = null

internal enum class OrderField(val key: String) {
    BUST("B"),
    WAIST("W"),
    SHOULDER("SH"),
    BLOUSE_LENGTH("BL"),
    SLEEVE_LENGTH("SL"),
    SLEEVE_ROUND("SG"),
    ARMHOLE("AH"),
    FRONT_NECK("FND"),
    BACK_NECK("BND"),
}

internal data class OrderEntryState(
    val values: Map<OrderField, String> = emptyMap(),
    val borders: Set<BorderChoice> = setOf(BorderChoice("none")),
    val folds: Set<FoldScheme> = FoldScheme.entries.toSet(),
    val boxMode: Boolean = false,
) {
    fun border(choice: BorderChoice): OrderEntryState = this

    fun fold(scheme: FoldScheme): OrderEntryState = this

    fun checked(): CheckedOrder = CheckedOrder(null, emptyMap(), emptyMap())
}

internal data class CheckedOrder(
    val order: Order?,
    val errors: Map<OrderField, Int>,
    val warnings: Map<OrderField, Int>,
)
