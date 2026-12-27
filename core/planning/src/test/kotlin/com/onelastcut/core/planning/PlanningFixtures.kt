package com.onelastcut.core.planning

import com.onelastcut.core.drafting.ShopAllowanceProfile
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um

internal fun mmBox(x0: Long, y0: Long, x1: Long, y1: Long) = PolygonUm(
    listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1).map { (x, y) -> PointUm(Um(x * 1_000), Um(y * 1_000)) },
)

internal fun inches(value: Double) = Mm(Math.round(value * 25_400) / 1_000.0)

/** Drafting spec 5.1 reference M with the shop's standard allowances, as the studio plans it. */
internal fun sizeM(
    sleeve: Double = 8.0,
    others: List<Double> = emptyList(),
    changes: Map<String, Double> = emptyMap(),
) =
    ShopAllowanceProfile.standard().applyTo(
        Order(
            "blouse.plain_darted",
            (
                mapOf(
                    "B" to 36.0, "W" to 30.0, "SH" to 14.0, "BL" to 14.0, "SL" to sleeve, "SG" to 11.0,
                    "AH" to 16.0, "FND" to 7.0, "BND" to 5.5,
                ) + changes
                ).mapValues { inches(it.value) },
            OrderOptions(
                inches(sleeve), others.map(::inches), emptySet(), emptySet(), setOf(FoldScheme.FLAT), false,
                CurveMode.DRAWN, emptySet(), emptyList(),
            ),
            EdgeAllowances(emptyMap()), emptySet(),
        ),
    )

internal val studioGuard = Um(10_000)

/** The studio's grid and gap. The time is long because these tests check answers, not speed, on a shared machine. */
internal val studioSettings = PlanSettings(Um(10_000), Um(3_000), 120_000, Budget(120_000, 2_000_000))

internal fun cloth(length: Long, width: Long, vararg flaws: PolygonUm) =
    PlanCloth.rectangle(Um(length * 1_000), Um(width * 1_000), studioGuard, flaws.toList())
