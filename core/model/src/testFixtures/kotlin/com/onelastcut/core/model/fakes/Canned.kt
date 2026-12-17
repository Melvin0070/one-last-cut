package com.onelastcut.core.model.fakes

import com.onelastcut.core.model.BackendReport
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.MarkingPlan
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.TableSurvey
import kotlinx.serialization.json.Json

val fixtureJson = Json {
    allowStructuredMapKeys = true
    prettyPrint = true
    prettyPrintIndent = "  "
}

/**
 * One invented order, read from `testdata/fakes`. The shapes are plausible rectangles, not drafted or solved
 * geometry: nothing here may be used as an expected answer. The board shows all five verdicts.
 */
object Canned {
    val survey: TableSurvey by lazy { read("survey") }
    val still: Still by lazy { read("still") }
    val plan: RectifiedPlan by lazy { read("plan") }
    val cloth: ClothRecord by lazy { read("cloth") }
    val clothAfterCut: ClothRecord by lazy { read("cloth-after-cut") }
    val order: Order by lazy { read("order") }
    val pieces: List<Piece> by lazy { read("pieces") }
    val board: OptionBoard by lazy { read("board") }
    val marking: MarkingPlan by lazy { read("marking") }
    val backendReport: BackendReport by lazy { read("backend-report") }

    private inline fun <reified T> read(name: String): T {
        val stream = checkNotNull(Canned::class.java.getResourceAsStream("/fakes/$name.json")) { "No fixture $name" }
        return fixtureJson.decodeFromString(stream.bufferedReader().use { it.readText() })
    }
}
