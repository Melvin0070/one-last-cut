package com.onelastcut.core.geometry

import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm

sealed interface TransformResult<out T> {
    data class Success<T>(val value: T) : TransformResult<T>
    data object Overflow : TransformResult<Nothing>
}

/**
 * Reflect across the source x axis if requested, rotate about the origin, then translate.
 * A positive quarter turn sends +x to +y. Coordinates are exact, not rounded. Overflow means
 * the requested output (including the translation of a composed or inverse transform) cannot fit in [Um].
 */
data class TransformUm(
    val turn: Turn = Turn.DEG_0,
    val translation: VecUm = VecUm(Um(0), Um(0)),
    val reflected: Boolean = false,
) {
    fun apply(point: PointUm): TransformResult<PointUm> = checked { mapPoint(point) }

    /** A vector is a displacement, so it does not receive the translation. */
    fun apply(vector: VecUm): TransformResult<VecUm> = checked {
        val (x, y) = coordinates(vector.dx, vector.dy)
        VecUm(x, y)
    }

    fun apply(line: LineUm): TransformResult<LineUm> = checked {
        LineUm(mapPoint(line.from), mapPoint(line.to))
    }

    /** Keep vertex indices even under reflection so edge metadata remains attached to the same segment. */
    fun apply(ring: PolygonUm): TransformResult<PolygonUm> = checked { mapRing(ring) }

    fun apply(region: PolygonRegionUm): TransformResult<PolygonRegionUm> = checked {
        PolygonRegionUm(mapRing(region.outer), region.holes.map(::mapRing))
    }

    /** Return the transform equivalent to applying this first, then [next], where results fit. */
    fun then(next: TransformUm): TransformResult<TransformUm> = checked {
        // Moving a reflection across a rotation reverses the turn.
        val firstDegrees = if (next.reflected) -turn.degrees else turn.degrees
        val (x, y) = next.coordinates(translation.dx, translation.dy, next.translation.dx, next.translation.dy)
        TransformUm(turnAt(next.turn.degrees + firstDegrees), VecUm(x, y), reflected xor next.reflected)
    }

    fun inverse(): TransformResult<TransformUm> = checked {
        val orientation = TransformUm(turnAt(if (reflected) turn.degrees else -turn.degrees), reflected = reflected)
        val (x, y) = orientation.coordinates(translation.dx, translation.dy, negate = true)
        orientation.copy(translation = VecUm(x, y))
    }

    private fun mapPoint(point: PointUm): PointUm {
        val (x, y) = coordinates(point.x, point.y, translation.dx, translation.dy)
        return PointUm(x, y)
    }

    private fun mapRing(ring: PolygonUm) = PolygonUm(ring.vertices.map(::mapPoint))

    private fun coordinates(
        x: Um,
        y: Um,
        offsetX: Um = Um(0),
        offsetY: Um = Um(0),
        negate: Boolean = false,
    ): Pair<Um, Um> {
        // Fuse sign and translation: negating Long.MIN_VALUE alone can overflow even when the result fits.
        fun combine(value: Um, offset: Um, negative: Boolean): Um = Um(
            if (negative xor negate) {
                Math.subtractExact(offset.value, value.value)
            } else {
                Math.addExact(offset.value, value.value)
            },
        )
        return when (turn) {
            Turn.DEG_0 -> combine(x, offsetX, false) to combine(y, offsetY, reflected)
            Turn.DEG_90 -> combine(y, offsetX, !reflected) to combine(x, offsetY, false)
            Turn.DEG_180 -> combine(x, offsetX, true) to combine(y, offsetY, !reflected)
            Turn.DEG_270 -> combine(y, offsetX, reflected) to combine(x, offsetY, true)
        }
    }
}

private val Turn.degrees: Int
    get() = when (this) {
        Turn.DEG_0 -> 0
        Turn.DEG_90 -> 90
        Turn.DEG_180 -> 180
        Turn.DEG_270 -> 270
    }

private fun turnAt(degrees: Int): Turn = when (Math.floorMod(degrees, 360)) {
    0 -> Turn.DEG_0
    90 -> Turn.DEG_90
    180 -> Turn.DEG_180
    270 -> Turn.DEG_270
    else -> error("Expected a multiple of 90 degrees")
}

private inline fun <T> checked(operation: () -> T): TransformResult<T> = try {
    TransformResult.Success(operation())
} catch (_: ArithmeticException) {
    TransformResult.Overflow
}
