package com.onelastcut.app

import com.onelastcut.core.drafting.MeasurementValidator
import com.onelastcut.core.drafting.ShopAllowanceProfile
import com.onelastcut.core.drafting.TemplateLoadResult
import com.onelastcut.core.drafting.TemplateLoader
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.Um
import java.math.BigDecimal
import java.math.RoundingMode

internal data class QuarterInput(val text: String, val mm: Mm, val um: Um)

internal fun String.asciiDigits(): String = buildString {
    for (c in this@asciiDigits) append(c.digitToIntOrNull()?.digitToChar() ?: c)
}

private fun inchDecimal(text: String): BigDecimal? {
    val match = Regex("([0-9]+(?:\\.[0-9]+)?)?\\s*([¼½¾])?").matchEntire(text.trim().asciiDigits()) ?: return null
    val whole = match.groupValues[1]
    val fraction = match.groupValues[2]
    if (whole.isEmpty() && fraction.isEmpty()) return null
    if (fraction.isNotEmpty() && '.' in whole) return null
    val value = (whole.toBigDecimalOrNull() ?: BigDecimal.ZERO) + when (fraction) {
        "¼" -> BigDecimal("0.25")
        "½" -> BigDecimal("0.5")
        "¾" -> BigDecimal("0.75")
        else -> BigDecimal.ZERO
    }
    return value.takeIf { it <= BigDecimal(1000) }
}

internal fun quarterInput(text: String): QuarterInput? {
    val value = inchDecimal(text) ?: return null
    val quarters = value.multiply(BigDecimal(4)).setScale(0, RoundingMode.HALF_UP)
    val inches = quarters.divide(BigDecimal(4))
    val um = Um(quarters.multiply(BigDecimal(6350)).longValueExact())
    return QuarterInput(inches.stripTrailingZeros().toPlainString(), Mm(um.value / 1000.0), um)
}

internal enum class OrderField(val key: String, val label: Int) {
    BUST("B", R.string.order_bust),
    WAIST("W", R.string.order_waist),
    SHOULDER("SH", R.string.order_shoulder),
    BLOUSE_LENGTH("BL", R.string.order_blouse_length),
    SLEEVE_LENGTH("SL", R.string.order_sleeve_length),
    SLEEVE_ROUND("SG", R.string.order_sleeve_round),
    ARMHOLE("AH", R.string.order_armhole),
    FRONT_NECK("FND", R.string.order_front_neck),
    BACK_NECK("BND", R.string.order_back_neck),
}

private val orderTemplate by lazy {
    val source = checkNotNull(OrderEntryState::class.java.getResource("/templates/blouse.plain_darted.v1.json"))
    val loaded = TemplateLoader.load(source.readText())
    check(loaded is TemplateLoadResult.Loaded) { "Invalid bundled blouse template: $loaded" }
    loaded.template
}

internal data class OrderEntryState(
    val values: Map<OrderField, String> = emptyMap(),
    val borders: Set<BorderChoice> = setOf(BorderChoice("none")),
    val folds: Set<FoldScheme> = FoldScheme.entries.toSet(),
    val boxMode: Boolean = false,
) {
    fun border(choice: BorderChoice): OrderEntryState {
        val none = BorderChoice("none")
        val selected = when {
            choice == none -> setOf(none)
            choice in borders -> borders - choice
            else -> borders - none + choice
        }
        return copy(borders = selected.ifEmpty { setOf(none) })
    }

    fun fold(scheme: FoldScheme): OrderEntryState = copy(
        folds = if (scheme in folds && folds.size > 1) folds - scheme else folds + scheme,
    )

    fun checked(): CheckedOrder {
        val errors = mutableMapOf<OrderField, Int>()
        val measurements = buildMap {
            for (field in OrderField.entries) {
                val text = this@OrderEntryState.values[field].orEmpty()
                val raw = inchDecimal(text)
                val input = quarterInput(text)
                val range = orderTemplate.measurements.getValue(field.key).range
                when {
                    text.isBlank() -> errors[field] = R.string.order_required
                    input == null || raw == null -> errors[field] = R.string.order_invalid
                    raw < BigDecimal.valueOf(range.start) || raw > BigDecimal.valueOf(range.endInclusive) ->
                        errors[field] = R.string.order_range
                    else -> put(field.key, input.mm)
                }
            }
        }
        val validation = MeasurementValidator.validate(orderTemplate, measurements)
        for (error in validation.errors) {
            val field = OrderField.entries.first { it.key == error.field }
            errors.putIfAbsent(field, messageResource(error.message.textKey))
        }
        val warnings = validation.warnings.mapNotNull { warning ->
            OrderField.entries.firstOrNull { it.key == warning.field }?.let {
                it to messageResource(warning.message.textKey)
            }
        }.toMap()
        if (errors.isNotEmpty()) return CheckedOrder(null, errors, warnings)
        val sleeve = measurements.getValue("SL")
        val order = Order(
            orderTemplate.id, measurements,
            OrderOptions(
                sleeve, listOf(sleeve), borders, emptySet(), folds, boxMode,
                CurveMode.ENVELOPE, emptySet(), emptyList(),
            ),
            EdgeAllowances(emptyMap()), emptySet(),
        )
        val withInlay = ShopAllowanceProfile.standard().applyTo(order)
        // Remove floating-point conversion noise at the UI's whole-micrometre boundary.
        val inlay = withInlay.allowances.byClass.mapValues { (_, mm) ->
            Mm(BigDecimal.valueOf(mm.value).setScale(3, RoundingMode.HALF_UP).toDouble())
        }
        return CheckedOrder(withInlay.copy(allowances = EdgeAllowances(inlay)), errors, warnings)
    }
}

private fun messageResource(message: String): Int = when (message) {
    "draft.waist_bust" -> R.string.order_waist_bust
    "draft.shoulder_bust" -> R.string.order_shoulder_bust
    "draft.neck_width" -> R.string.order_neck_width
    "draft.neck_depth" -> R.string.order_neck_depth
    "draft.sleeve_cap" -> R.string.order_sleeve_cap
    "draft.sleeve_flare" -> R.string.order_sleeve_flare
    "draft.no_apex" -> R.string.order_no_apex
    else -> R.string.order_range
}

/** The spec's example size M, offered so a walkthrough need not type nine numbers. Not a customer's measurements. */
internal val sampleSizeM: Map<OrderField, String> = mapOf(
    OrderField.BUST to "36", OrderField.WAIST to "30", OrderField.SHOULDER to "14",
    OrderField.BLOUSE_LENGTH to "14", OrderField.SLEEVE_LENGTH to "8", OrderField.SLEEVE_ROUND to "11",
    OrderField.ARMHOLE to "16", OrderField.FRONT_NECK to "7", OrderField.BACK_NECK to "5½",
)

internal data class CheckedOrder(
    val order: Order?,
    val errors: Map<OrderField, Int>,
    val warnings: Map<OrderField, Int>,
)
