package com.onelastcut.core.planning

import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.assertIs

internal const val MM = 1_000L

internal fun um(x: Long, y: Long) = PointUm(Um(x), Um(y))

internal fun ringOf(vararg points: Pair<Long, Long>) = PolygonUm(points.map { (x, y) -> um(x, y) })

internal fun boxRing(x0: Long, y0: Long, x1: Long, y1: Long) = ringOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1)

internal fun measured(
    outline: PolygonUm,
    uncertainty: Long = 0,
    grain: VecUm = VecUm(Um(1), Um(0)),
    holes: List<PolygonUm> = emptyList(),
    flaws: List<PolygonUm> = emptyList(),
): MeasuredCloth {
    fun PolygonUm.read() = MeasuredRing(this, List(vertices.size) { Um(uncertainty) })
    return MeasuredCloth(outline.read(), holes.map { it.read() }, flaws, grain)
}

internal fun squared(cloth: MeasuredCloth): SquaredCloth = assertIs<ClothSquaring.Squared>(squareCloth(cloth)).cloth

internal fun panel(id: String, width: Long, height: Long) =
    SolvePiece(PieceId(id), boxRing(0, 0, width, height), setOf(Turn.DEG_0), emptyList(), null, null)

/** Turned by [degrees] and moved, rounded to whole micrometres: one physical cloth as it lies on the table. */
internal fun PolygonUm.lying(degrees: Double, dx: Long, dy: Long): PolygonUm {
    val angle = Math.toRadians(degrees)
    return PolygonUm(
        vertices.map {
            um(
                (it.x.value * cos(angle) - it.y.value * sin(angle)).roundToLong() + dx,
                (it.x.value * sin(angle) + it.y.value * cos(angle)).roundToLong() + dy,
            )
        },
    )
}

internal fun grainAt(degrees: Double): VecUm {
    val angle = Math.toRadians(degrees)
    return VecUm(Um((cos(angle) * 1e8).roundToLong()), Um((sin(angle) * 1e8).roundToLong()))
}

/** A reading of this ring with every vertex, and so every edge, less than [spread] from where it really is. */
internal fun PolygonUm.readWithin(spread: Long, random: Random) = PolygonUm(
    vertices.map {
        val reach = spread * 7 / 10
        um(it.x.value + random.nextLong(-reach, reach + 1), it.y.value + random.nextLong(-reach, reach + 1))
    },
)

/** A rectangle whose sides are cut ragged by up to [rag] and whose far corner is out of square by up to [skew]. */
internal fun raggedCloth(width: Long, height: Long, rag: Long, skew: Long, random: Random): PolygonUm {
    val leanX = random.nextLong(-skew, skew + 1)
    val leanY = random.nextLong(-skew, skew + 1)
    val steps = 6
    fun bite() = random.nextLong(0, rag + 1)
    val top = (0 until steps).map { width * it / steps to leanY * it / steps + bite() }
    val right = (0 until steps).map { width + leanX * it / steps - bite() to leanY + (height - leanY) * it / steps }
    val bottom = (0 until steps).map { (width + leanX) * (steps - it) / steps to height - bite() }
    val left = (0 until steps).map { bite() to height * (steps - it) / steps }
    return ringOf(*(top + right + bottom + left).toTypedArray())
}
