package com.onelastcut.core.planning

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import java.math.BigInteger
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * An exact rotation and shift from the squared frame to the measured one. With `c² + s² = d²` in whole numbers,
 * `measured · d = R(c, s) · squared + (tx, ty)`, so comparing in measured space scaled by `d` rounds nothing. Only the
 * angle is approximate: within 0.002° of the requested grain.
 */
class SquareFrame private constructor(
    private val c: Long,
    private val s: Long,
    internal val d: Long,
    private val tx: Long,
    private val ty: Long,
) {
    /** For drawing and for describing places on the measured cloth, not for verification. Off by at most 1 µm an axis. */
    fun toMeasured(point: PointUm): PointUm = scaled(point).let {
        PointUm(Um(Math.floorDiv(it.x.value, d)), Um(Math.floorDiv(it.y.value, d)))
    }

    /** Exact, in units of 1/d µm. Within [GEOMETRY_LIMIT] on both sides nothing here can overflow. */
    internal fun scaled(point: PointUm) = PointUm(
        Um(c * point.x.value - s * point.y.value + tx),
        Um(s * point.x.value + c * point.y.value + ty),
    )

    internal fun scaled(ring: PolygonUm) = PolygonUm(ring.vertices.map(::scaled))

    /** A whole measured point in the squared frame, times d. */
    internal fun squaredTimesD(measured: PointUm): Pair<Long, Long> {
        val x = BigInteger.valueOf(measured.x.value * d - tx)
        val y = BigInteger.valueOf(measured.y.value * d - ty)

        // Both sums are whole multiples of d because c² + s² = d² and the shifts are whole, so nothing is dropped.
        fun mix(a: Long, b: Long) =
            (x * BigInteger.valueOf(a) + y * BigInteger.valueOf(b)).divide(BigInteger.valueOf(d)).toLong()
        return mix(c, s) to mix(-s, c)
    }

    internal fun nearestSquared(ring: PolygonUm) = PolygonUm(
        ring.vertices.map {
            val (x, y) = squaredTimesD(it)
            PointUm(Um(Math.floorDiv(2 * x + d, 2 * d)), Um(Math.floorDiv(2 * y + d, 2 * d)))
        },
    )

    internal fun startingAt(x: Long, y: Long) = scaled(PointUm(Um(x), Um(y))).let {
        SquareFrame(c, s, d, it.x.value, it.y.value)
    }

    internal companion object {
        private const val HALF_ANGLE_DENOMINATOR = 1L shl 15

        fun along(grain: VecUm): SquareFrame {
            var gx = grain.dx.value
            var gy = grain.dy.value
            var quarters = 0
            while (gx < abs(gy)) {
                val turned = gy
                gy = -gx
                gx = turned
                quarters++
            }
            // Any whole q gives an exact rotation (tan of half the angle is q/p); floating point only picks which one.
            val p = HALF_ANGLE_DENOMINATOR
            val q = (StrictMath.tan(StrictMath.atan2(gy.toDouble(), gx.toDouble()) / 2) * p).roundToLong()
            val common = listOf(p * p - q * q, 2 * p * q, p * p + q * q)
                .fold(BigInteger.ZERO) { gcd, n -> gcd.gcd(BigInteger.valueOf(n)) }.toLong()
            var c = (p * p - q * q) / common
            var s = 2 * p * q / common
            repeat(quarters) {
                val turned = c
                c = -s
                s = turned
            }
            return SquareFrame(c, s, (p * p + q * q) / common, 0, 0)
        }
    }
}
