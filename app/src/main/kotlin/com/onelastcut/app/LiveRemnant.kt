package com.onelastcut.app

import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.planning.GoneArea
import kotlinx.serialization.Serializable

/** A piece cut out and kept. [line] is where its marks led, in the plan's frame. */
@Serializable
internal data class CutOut(val id: String, val turn: Turn, val line: PolygonUm)

/** [GoneArea] as an order keeps it, in the plan's frame. */
@Serializable
internal data class LostCloth(val ring: PolygonUm, val uncertainty: Um, val certain: Boolean) {
    fun area() = GoneArea(ring, uncertainty, certain)
}

/**
 * What cutting has taken from the confirmed cloth. [boxes] are the tailor's own, measured like the damaged area, around
 * places where a cut went past its line.
 */
@Serializable
internal data class Remnant(
    val cut: List<CutOut> = emptyList(),
    val lost: List<LostCloth> = emptyList(),
    val boxes: List<FlawBox> = emptyList(),
) {
    val sleeveCut get() = cut.any { it.id in SLEEVES }
}

/** The sizes are here too, because a taped cloth can come back shorter. */
@Serializable
internal data class RemnantRecord(
    val length: String,
    val width: String,
    val flaw: FlawBox?,
    val remnant: Remnant,
)

/** The approved plan goes on, with these pieces done. */
internal fun LiveTicket.afterCut(record: RemnantRecord) = copy(remnant = record.remnant, disputed = false)

/** The rest has to be planned, chosen and approved again. */
internal fun LiveTicket.toReplan(record: RemnantRecord): LiveTicket {
    val sized = input.copy(
        length = record.length, width = record.width, flaw = record.flaw, remnant = record.remnant,
    )
    // One sleeve is cut, so the other has no choice of length left.
    val sleeve = chosen?.sleeve?.takeIf { record.remnant.sleeveCut }
    val next = if (sleeve == null) {
        sized
    } else {
        sized.copy(values = sized.values + (OrderField.SLEEVE_LENGTH to sleeve), alternate = "")
    }
    return revise(LiveStep.SIZE).copy(input = next, remnant = record.remnant, disputed = false)
}

private val SLEEVES = setOf("sleeve", "sleeve_r")
