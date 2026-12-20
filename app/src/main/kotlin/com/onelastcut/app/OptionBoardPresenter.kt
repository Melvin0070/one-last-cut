package com.onelastcut.app

import com.onelastcut.core.model.Change
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Shortfall
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Variant
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.Verdict
import java.math.BigDecimal

/** The five words of UX spec section 4, ordered as the board sorts them. */
internal enum class VerdictTone(val word: String) {
    FITS("FITS"),
    FITS_JOIN("FITS WITH 1 JOIN"),
    NOT_DECIDED("NOT DECIDED"),
    TIGHT("TOO TIGHT"),
    NO_FIT("NO FIT"),
    ;

    val hasLayout: Boolean get() = this == FITS || this == FITS_JOIN
    val canRetry: Boolean get() = this == NOT_DECIDED || this == TIGHT
}

internal data class OptionRow(
    val id: VariantId,
    val name: String,
    val tone: VerdictTone,
    val figure: String,
    val basis: String,
    val fix: String?,
    val showsLayout: Boolean,
)

internal data class RelaxationRow(val change: String, val tone: VerdictTone, val figure: String, val basis: String)

internal data class BoardView(
    val asAsked: String,
    val asAskedTone: VerdictTone,
    val asAskedFigure: String,
    val asAskedBasis: String,
    val rows: List<OptionRow>,
    val relaxations: List<RelaxationRow>,
    val computing: Boolean,
    val decidedCount: Int,
    val canRetry: Boolean,
    val nothingFits: Boolean,
)

/**
 * Turns an [OptionBoard] into the words of S11. It never upgrades a verdict: a Fits without a safe-layout proof and a
 * NoFit without a complete search are both shown as NOT DECIDED, so NO FIT on screen always means a finished search.
 */
internal object OptionBoardPresenter {
    fun tone(verdict: Verdict): VerdictTone = when (verdict) {
        is Verdict.Fits -> fitTone(verdict.basis, verdict.layout, VerdictTone.FITS)
        is Verdict.FitsWithJoin -> fitTone(verdict.basis, verdict.layout, VerdictTone.FITS_JOIN)
        is Verdict.Tight ->
            if (verdict.basis.proof == Proof.NONE_ON_GRID) VerdictTone.TIGHT else VerdictTone.NOT_DECIDED
        is Verdict.NoFit ->
            if (verdict.basis.proof == Proof.NONE_ANYWHERE) VerdictTone.NO_FIT else VerdictTone.NOT_DECIDED
        is Verdict.Unresolved -> VerdictTone.NOT_DECIDED
    }

    private fun fitTone(basis: SearchBasis, layout: Layout, fit: VerdictTone): VerdictTone =
        if (basis.proof == Proof.SAFE_LAYOUT && layout.placements.isNotEmpty()) fit else VerdictTone.NOT_DECIDED

    fun present(
        board: OptionBoard,
        cloth: ClothRecord?,
        orderedSleeve: Um?,
        computing: Boolean,
        sample: Boolean = false,
    ): BoardView {
        val asked = board.asOrdered
        val askedTone = tone(asked)
        val rows = board.variants.map { result ->
            val t = tone(result.verdict)
            OptionRow(
                id = result.variant.id,
                name = variantName(result.variant, orderedSleeve),
                tone = t,
                figure = figure(result.verdict, t),
                basis = basisLine(result.verdict.basis, cloth, sample),
                fix = if (t == VerdictTone.TIGHT || t == VerdictTone.NO_FIT) {
                    suggestedChange(result.verdict, result.variant.sleeveLength)
                } else {
                    null
                },
                showsLayout = t.hasLayout,
            )
        }.sortedWith(compareBy({ it.tone.ordinal }, { shortfallOf(board, it.id) }))
        val relaxations = board.relaxations.map {
            val t = tone(it.verdict)
            RelaxationRow(
                changeText(it.change, orderedSleeve), t, figure(it.verdict, t),
                basisLine(it.verdict.basis, cloth, sample),
            )
        }
        val nothingFits = !computing && cloth?.partial != true && askedTone == VerdictTone.NO_FIT &&
            rows.all { it.tone == VerdictTone.NO_FIT }
        val canRetry = !computing &&
            (askedTone.canRetry || rows.any { it.tone.canRetry } || relaxations.any { it.tone.canRetry })
        return BoardView(
            asAsked = "As asked",
            asAskedTone = askedTone,
            asAskedFigure = figure(asked, askedTone),
            asAskedBasis = basisLine(asked.basis, cloth, sample),
            rows = rows,
            relaxations = relaxations,
            computing = computing,
            decidedCount = rows.count { !it.tone.canRetry },
            canRetry = canRetry,
            nothingFits = nothingFits,
        )
    }

    fun figure(verdict: Verdict, tone: VerdictTone): String = when {
        tone == VerdictTone.NOT_DECIDED && verdict is Verdict.Unresolved -> reasonText(verdict.reason)
        tone == VerdictTone.NOT_DECIDED && (verdict is Verdict.Fits || verdict is Verdict.FitsWithJoin) ->
            "No verified layout to show"
        tone == VerdictTone.NOT_DECIDED -> "Search not finished"
        verdict is Verdict.Fits -> "Room to spare: ${inchesDown(verdict.minClearance)}"
        verdict is Verdict.FitsWithJoin -> "Join: ${wornText(verdict.join.wornKey)}"
        verdict is Verdict.Tight -> "No safe layout found on this grid"
        verdict is Verdict.NoFit -> verdict.diagnostics.filterIsInstance<Shortfall.Area>().firstOrNull()
            ?.let { "Short by ${inchesUp(it.shortLength)}" } ?: "No layout at any position"
        else -> ""
    }

    private fun suggestedChange(verdict: Verdict, sleeve: Um): String? {
        val diagnostics = when (verdict) {
            is Verdict.Tight -> verdict.diagnostics
            is Verdict.NoFit -> verdict.diagnostics
            else -> return null
        }
        return diagnostics.filterIsInstance<Shortfall.NeedsChange>().firstOrNull()
            ?.let { "Suggested change: ${changeText(it.change, sleeve).replaceFirstChar(Char::lowercase)}" }
    }

    fun changeText(change: Change, orderedSleeve: Um?): String = when (change) {
        is Change.ShortenSleeve -> orderedSleeve?.takeIf { it.value > change.to.value }
            ?.let { "Shorten sleeve by ${exactLength(Um(it.value - change.to.value))}" }
            ?: "Shorten sleeve to ${exactLength(change.to)}"
        is Change.NarrowSideAllowance -> "Narrow side allowance to ${exactLength(change.to)}"
        is Change.AllowCrossGrain -> "Allow ${pretty(change.pieceId.value)} across the grain"
        is Change.ReleaseBorder -> "Drop the border on the ${pretty(change.border.value)}"
        is Change.AllowJoin -> "Allow a join at the ${pretty(change.join.value)}"
    }

    /** Spec section 4 basis line. Photo error is the worst outline uncertainty the reader reported, never a guess. */
    fun basisLine(basis: SearchBasis, cloth: ClothRecord?, sample: Boolean = false): String {
        val turns = when (basis.turns) {
            emptySet<Turn>() -> "turns unknown"
            setOf(Turn.DEG_0) -> "no turning"
            else -> "turns " + basis.turns.sortedBy { it.ordinal }.joinToString(" ") { degrees(it) }
        }
        val parts = mutableListOf("${mmText(basis.grid)} grid", turns, "margin ${mmText(basis.guard)}")
        if (sample) {
            parts += "canned inputs"
            parts += "not measured"
        } else if (cloth != null) {
            val error = cloth.outline.uncertainty.maxOfOrNull { it.value }
            parts += if (error != null) "photo error ${oneDecimal(error)} mm" else "photo error unknown"
            parts += when (cloth.captureMode.name) {
                "AI" -> "AI read"
                "CLASSIC" -> "classic read"
                else -> "hand traced"
            }
        } else {
            parts += "photo error unknown"
        }
        if (cloth?.partial == true) parts += "PART OF CLOTH"
        return parts.joinToString(" · ")
    }

    fun variantName(variant: Variant, orderedSleeve: Um?): String {
        val sleeve = if (orderedSleeve != null && variant.sleeveLength != orderedSleeve) {
            "Sleeve ${exactLength(variant.sleeveLength)}"
        } else {
            "Sleeve as asked"
        }
        val border = variant.border?.let { "border on ${pretty(it.value)}" } ?: "no border"
        val join = variant.join?.let { " + join" } ?: ""
        return "$sleeve, $border$join"
    }

    /** Pieces whose hem carries the chosen border: the template names a border `<piece name>_<edge>`. */
    fun borderedPieces(variant: Variant, pieces: List<Piece>): Set<PieceId> {
        val border = variant.border?.value ?: return emptySet()
        return pieces.filter { piece -> piece.borderEdges.any { "${piece.name}_${it.edgeId}" == border } }
            .map { it.id }.toSet()
    }

    private fun shortfallOf(board: OptionBoard, id: VariantId): Long {
        val verdict = board.variants.first { it.variant.id == id }.verdict
        return (verdict as? Verdict.NoFit)?.diagnostics?.filterIsInstance<Shortfall.Area>()?.firstOrNull()
            ?.shortLength?.value ?: 0
    }

    private fun reasonText(reason: String) = when (reason) {
        "budget", "timeout" -> "Ran out of time"
        "cancelled" -> "Stopped before it finished"
        else -> "Not decided: $reason"
    }

    private fun wornText(key: String) = when (key) {
        "join.worn.centre_back" -> "centre back seam"
        "join.worn.underarm" -> "under the arm"
        "join.worn.inner_sleeve" -> "inside the sleeve"
        else -> pretty(key.substringAfterLast('.'))
    }

    private fun degrees(turn: Turn) = when (turn) {
        Turn.DEG_0 -> "0°"
        Turn.DEG_90 -> "90°"
        Turn.DEG_180 -> "180°"
        Turn.DEG_270 -> "270°"
    }

    private fun pretty(id: String) = id.replace('_', ' ')

    private fun mmText(um: Um): String =
        if (um.value % 1000 == 0L) "${um.value / 1000} mm" else "${oneDecimal(um.value / 1000.0)} mm"

    private fun oneDecimal(v: Double): String {
        val tenths = Math.round(v * 10)
        return "${tenths / 10}.${tenths % 10}"
    }

    /** Clearance is rounded down to the eighth so the screen never promises more room than was verified. */
    fun inchesDown(um: Um): String = eighths(um.value / EIGHTH_UM)

    /** Shortfalls are rounded up to the eighth so the screen never understates what is missing. */
    fun inchesUp(um: Um): String = eighths(um.value / EIGHTH_UM + if (um.value % EIGHTH_UM > 0) 1 else 0)

    // A rounded target might describe a different change from the one the planner checked.
    private fun exactLength(um: Um): String = if (um.value % EIGHTH_UM == 0L) {
        inchesDown(um)
    } else {
        "${BigDecimal.valueOf(um.value, 3).stripTrailingZeros().toPlainString()} mm"
    }

    private fun eighths(count: Long): String {
        val whole = count / 8
        var num = count % 8
        var den = 8L
        while (num != 0L && num % 2 == 0L) {
            num /= 2
            den /= 2
        }
        return when {
            num == 0L -> "$whole in"
            whole == 0L -> "$num/$den in"
            else -> "$whole $num/$den in"
        }
    }

    private const val EIGHTH_UM = 3175L
}
