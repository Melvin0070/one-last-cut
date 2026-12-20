package com.onelastcut.core.solver

import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.VecUm
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Same-turn and print-phase rules between pieces (solver spec, section 6; R3 5.3).
 *
 * `pairOf` twins and print-matched pieces must share a turn, otherwise the drafted offset would not describe the
 * seam. Print phase is checked against the repeat lattice in millimetres as read, never a rounded lattice, so a long
 * anchor difference does not accumulate rounding.
 */
internal class PrintLinks(problem: Problem) {
    private class Phase(val other: Int, val offset: VecUm, val toleranceUm: Long, val sign: Int)

    private val n = problem.pieces.size
    private val sameTurn = Array(n) { BooleanArray(n) }
    private val phases = Array(n) { mutableListOf<Phase>() }
    private val lattice: Lattice?

    /** True when the piece takes part in a print-phase link, so pushing it alone could break the phase. */
    val phaseLinked = BooleanArray(n)

    /** True when the piece takes part in any link, so swapping it with an identical piece is not a symmetry. */
    val linked = BooleanArray(n)

    init {
        val index = problem.pieces.withIndex().associate { (i, piece) -> piece.id to i }
        fun at(id: com.onelastcut.core.model.PieceId) = index[id] ?: throw Refusal("Link names an unknown piece")
        fun joinTurn(a: Int, b: Int) {
            requireSolver(a != b, "A piece cannot be linked to itself")
            sameTurn[a][b] = true
            sameTurn[b][a] = true
            linked[a] = true
            linked[b] = true
        }
        requireSolver(problem.links.size <= 256, "Link count cap")
        for (piece in problem.pieces) {
            val twin = piece.pairOf ?: continue
            val j = at(twin)
            requireSolver(problem.pieces[j].pairOf == piece.id, "Pair marks must name each other")
            joinTurn(at(piece.id), j)
        }
        var anyPhase = false
        for (link in problem.links) {
            when (link) {
                is Link.SameTurn -> joinTurn(at(link.a), at(link.b))
                is Link.RigidGroup -> throw Refusal("Rigid-group links are unsupported")
                is Link.PrintPhase -> {
                    val a = at(link.a)
                    val b = at(link.b)
                    joinTurn(a, b)
                    requireSolver(
                        link.tolerance.value in 0..COORDINATE_CAP &&
                            link.draftedOffset.dx.value in -COORDINATE_CAP..COORDINATE_CAP &&
                            link.draftedOffset.dy.value in -COORDINATE_CAP..COORDINATE_CAP,
                        "Invalid print-phase link",
                    )
                    // Never tighter than half a cell, as the spec states for tau.
                    val tolerance = maxOf(link.tolerance.value, (problem.grid.value + 1) / 2)
                    phases[a] += Phase(b, link.draftedOffset, tolerance, 1)
                    phases[b] += Phase(a, link.draftedOffset, tolerance, -1)
                    phaseLinked[a] = true
                    phaseLinked[b] = true
                    anyPhase = true
                }
            }
        }
        lattice = if (anyPhase) {
            val repeat = problem.repeat as? PrintRepeat.Regular
                ?: throw Refusal("Print-phase links need a regular repeat")
            Lattice(repeat)
        } else {
            null
        }
    }

    /**
     * Whether `i` at (`ix`,`iy`, `iTurn`) and `j` at (`jx`,`jy`, `jTurn`) meet every link between them.
     * `slackUm` widens the phase tolerance for the relaxed grid only.
     */
    fun accepts(
        i: Int,
        iTurn: Turn,
        ix: Long,
        iy: Long,
        j: Int,
        jTurn: Turn,
        jx: Long,
        jy: Long,
        slackUm: Long,
    ): Boolean {
        if (sameTurn[i][j] && iTurn != jTurn) return false
        for (phase in phases[i]) {
            if (phase.other != j) continue
            // The drafted offset is in the piece frame; both pieces share the turn, so rotate it once.
            val offset = (TransformUm(iTurn).apply(phase.offset) as? TransformResult.Success)?.value
                ?: throw Refusal("Print offset transform overflow")
            // Offset is defined as anchor(b) - anchor(a); `sign` says which end `i` is.
            val dx = phase.sign * (jx - ix) - offset.dx.value
            val dy = phase.sign * (jy - iy) - offset.dy.value
            if (checkNotNull(lattice).residualUm(dx, dy) > phase.toleranceUm + slackUm) return false
        }
        return true
    }

    fun hasLink(i: Int, j: Int) = sameTurn[i][j]
}

/** The print lattice from the reading, in millimetres. `v2 == null` is a stripe: no phase along its lines. */
internal class Lattice(repeat: PrintRepeat.Regular) {
    private val ax = repeat.v1.dx.value
    private val ay = repeat.v1.dy.value
    private val bx = repeat.v2?.dx?.value
    private val by = repeat.v2?.dy?.value
    private val stripe = repeat.v2 == null

    private val basis: Basis?

    private data class Vector(val x: Double, val y: Double) {
        fun dot(other: Vector) = x * other.x + y * other.y
        fun cross(other: Vector) = x * other.y - y * other.x
        operator fun times(k: Double) = Vector(x * k, y * k)
        operator fun minus(other: Vector) = Vector(x - other.x, y - other.y)
    }

    private data class Basis(val u: Vector, val v: Vector) {
        private val uSquared = u.dot(u)
        private val area = u.cross(v)

        fun residual(point: Vector): Double {
            val row = floor(u.cross(point) / area + 0.5)
            var best = Double.POSITIVE_INFINITY
            // On the nearest row the along-row error is at most |u|/2. Reduction gives row spacing
            // at least sqrt(3)*|u|/2, so rows beyond the nearest row's neighbors cannot improve it.
            for (delta in -1..1) {
                val relative = point - v * (row + delta)
                val col = floor(u.dot(relative) / uSquared + 0.5)
                val error = relative - u * col
                best = minOf(best, hypot(error.x, error.y))
            }
            return best
        }
    }

    init {
        val values = listOfNotNull(ax, ay, bx, by)
        requireSolver(values.all { it.isFinite() && abs(it) <= 10_000.0 }, "Invalid print repeat")
        requireSolver(hypot(ax, ay) >= 0.001, "Print repeat below 1 um")
        basis = if (stripe) {
            null
        } else {
            val a = Vector(ax, ay)
            val b = Vector(checkNotNull(bx), checkNotNull(by))
            requireSolver(hypot(b.x, b.y) >= 0.001, "Print repeat below 1 um")
            requireSolver(abs(a.cross(b)) >= 1e-6, "Degenerate print lattice")
            reduce(a, b)
        }
    }

    private fun reduce(a: Vector, b: Vector): Basis {
        var u = a
        var v = b
        // Integer row operations preserve the repeat lattice while removing arbitrary basis skew.
        repeat(128) {
            if (u.dot(u) > v.dot(v)) {
                val previous = u
                u = v
                v = previous
            }
            val projection = u.dot(v) / u.dot(u)
            if (abs(projection) <= 0.5) return Basis(u, v)
            v -= u * floor(projection + 0.5)
        }
        throw Refusal("Could not reduce print lattice")
    }

    /** Distance in micrometres, rounded up, from the displacement to the nearest print-equivalent displacement. */
    fun residualUm(dxUm: Long, dyUm: Long): Long {
        val x = dxUm / 1000.0
        val y = dyUm / 1000.0
        val mm = if (stripe) {
            // Only the component along v1 changes the stripe phase.
            val length = hypot(ax, ay)
            val along = (x * ax + y * ay) / length
            val k = floor(along / length + 0.5)
            abs(along - k * length)
        } else {
            checkNotNull(basis).residual(Vector(x, y))
        }
        return ceil(mm * 1000.0 - 1e-6).toLong().coerceAtLeast(0)
    }
}
