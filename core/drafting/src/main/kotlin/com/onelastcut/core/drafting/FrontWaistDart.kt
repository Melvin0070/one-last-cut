package com.onelastcut.core.drafting

import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import kotlin.math.roundToLong

// Architecture 05 §§2.2 and 3.2: C supplies the fold offset, D the intake. Neither supplies an apex height.
internal fun frontWaistDartMarks(
    spec: PieceSpec,
    points: Map<String, PointUm>,
    measurements: Map<String, Mm>,
): List<DraftPoint>? {
    val bust = measurements["B"]?.value?.div(MM_PER_INCH) ?: return null
    val waist = measurements["W"]?.value?.div(MM_PER_INCH) ?: return null
    val offsets = listOf(30.0 to 3.25, 33.0 to 3.5, 36.0 to 3.75, 39.0 to 4.0, 42.0 to 4.25, 45.0 to null)
    val offset = offsets.lastOrNull { compareNumbers(bust, it.first) >= 0 }?.second ?: return emptyList()
    // Comparing the original-scale operands avoids magnifying conversion error through B - W cancellation.
    val intake = when {
        compareNumbers(waist, bust - 4) >= 0 -> 1.0
        compareNumbers(waist, bust - 6) >= 0 -> 2.0
        else -> 3.0
    }
    val hem = spec.edges.singleOrNull { it.id == "hem" && it.allowanceClass == AllowanceClass.HEM } ?: return null
    if (hem.shape != EdgeShape.Line || hem.from != "WP" || hem.to != "CFW" || spec.fold != "cf") return null
    val side = points.getValue(hem.from)
    val fold = points.getValue(hem.to)
    if (fold.x.value != 0L || side.y != fold.y) return null
    val centre = (offset * 25_400).roundToLong()
    val half = (intake * 25_400 / 2).roundToLong()
    if (centre - half <= fold.x.value || centre + half >= side.x.value) return null
    return listOf(
        waistMark("left", centre - half, fold.y.value, hem.id, "mark.dart_intake"),
        waistMark("centre", centre, fold.y.value, hem.id, "mark.dart_centre"),
        waistMark("right", centre + half, fold.y.value, hem.id, "mark.dart_intake"),
    )
}

// ':' is reserved for generated marks and cannot shadow a template point ID.
private fun waistMark(id: String, x: Long, y: Long, edge: String, key: String) =
    DraftPoint("dart:waist:$id", PointMm(Mm(x / 1000.0), Mm(y / 1000.0)), setOf(edge), key)
