package com.onelastcut.core.drafting

import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order

/** An explicitly selected set of shop values, applied before saving or drafting the order. */
class ShopAllowanceProfile private constructor(private val defaults: Map<AllowanceClass, Mm>) {
    /** Explicit order values, including zero, take precedence. Drafting still validates the resolved values. */
    fun applyTo(order: Order): Order = order.copy(allowances = EdgeAllowances(defaults + order.allowances.byClass))

    companion object {
        /** Decision 0010 and architecture 05 §4. */
        fun standard(): ShopAllowanceProfile = ShopAllowanceProfile(
            mapOf(
                AllowanceClass.SIDE to 1.5,
                AllowanceClass.SHOULDER to 1.0,
                AllowanceClass.ARMHOLE to 0.5,
                AllowanceClass.NECK to 0.5,
                AllowanceClass.HEM to 1.5,
                AllowanceClass.JOIN to 0.5,
            ).mapValues { (_, inches) -> Mm(inches * MM_PER_INCH) },
        )

        /** Omitted classes stay omitted. The standard profile is not an implicit second layer. */
        fun custom(allowances: EdgeAllowances): ShopAllowanceProfile = ShopAllowanceProfile(allowances.byClass.toMap())
    }
}
