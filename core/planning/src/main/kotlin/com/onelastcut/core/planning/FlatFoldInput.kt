package com.onelastcut.core.planning

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.FoldMark
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import kotlin.math.abs
import kotlin.math.roundToLong

sealed interface FoldInput<out T> {
    data class Ready<T>(val value: T) : FoldInput<T>
    data class Unsupported(val reason: String) : FoldInput<Nothing>
}

/**
 * Prepares an independent, warp-grain drafted half without moving its origin. The caller supplies
 * the final allowed turns (including any one-way restriction) and all active border rules.
 * `draft.borderEdges` lists capabilities, not active rules. Actual border rules and linked pieces
 * need a different adapter. [onto] describes prospective cloth creases, unused in a flat solve.
 */
fun draftFoldHalf(
    draft: Piece,
    onto: List<LineUm>,
    allowedTurns: Set<Turn>,
    activeBorderRules: List<BorderEdge>,
): FoldInput<SolvePiece> {
    val fold = draft.foldEdge
    if (fold == null || fold.pieceId != draft.id || draft.grain != Axis.Y || draft.mirrorOf != null ||
        draft.matchGroup != null || activeBorderRules.isNotEmpty() || allowedTurns.isEmpty() ||
        !draft.turns.containsAll(allowedTurns)
    ) {
        return FoldInput.Unsupported("Expected an independent drafted warp-grain fold half with no active border rules")
    }
    val cut = draft.cutLine.toSolveRing() ?: return FoldInput.Unsupported("Invalid drafted cut ring")
    val seam = draft.seamLine.toSolveRing() ?: return FoldInput.Unsupported("Invalid drafted seam ring")
    val seamCrease = seam.creaseBoundary()?.edge ?: return FoldInput.Unsupported("Invalid drafted seam crease")
    val marks = draft.draftPoints.filter { fold.edgeId in it.edges }
    if (marks.size != 2 || marks.mapNotNull { it.at.toSolvePoint() }.toSet() != setOf(seamCrease.from, seamCrease.to)) {
        return FoldInput.Unsupported("Named fold edge does not identify the seam crease")
    }
    val cutCrease = cut.creaseBoundary()?.edge ?: return FoldInput.Unsupported("Invalid drafted cut crease")
    if (!cutCrease.contains(seamCrease) || !PolygonRegionUm(cut).coversWithClearance(PolygonRegionUm(seam))) {
        return FoldInput.Unsupported("Cut does not preserve the drafted seam and crease")
    }
    val mark = FoldMark(cutCrease, onto.toList())
    return FoldInput.Ready(SolvePiece(draft.id, cut, allowedTurns.toSet(), emptyList(), mark, null))
}

/**
 * Prepares the original and its declared drafted twin, preserving both solve origins and allowed turns.
 * The caller must declare any active print matching in [Problem.links] and [Problem.repeat]. Drafted
 * `matchGroup` identifies pieces that can be matched, not a claim that this cloth has a repeat.
 */
fun draftFoldPair(
    twin: Piece,
    original: Piece,
    twinTurns: Set<Turn>,
    originalTurns: Set<Turn>,
    twinBorders: List<BorderEdge>,
    originalBorders: List<BorderEdge>,
): FoldInput<List<SolvePiece>> {
    val unsupported = FoldInput.Unsupported("Expected a drafted warp-grain mirror pair with no active border rules")
    if (twin.id == original.id || twin.mirrorOf != original.id || original.mirrorOf != null ||
        twinBorders.isNotEmpty() || originalBorders.isNotEmpty()
    ) {
        return unsupported
    }
    fun Piece.prepare(allowed: Set<Turn>, other: Piece): SolvePiece? {
        if (foldEdge != null || grain != Axis.Y || allowed.isEmpty() || !turns.containsAll(allowed)) {
            return null
        }
        val cut = cutLine.toSolveRing() ?: return null
        return SolvePiece(id, cut, allowed, emptyList(), null, other.id).foldSnapshot()
    }
    val a = original.prepare(originalTurns, twin) ?: return unsupported
    val b = twin.prepare(twinTurns, original) ?: return unsupported
    if (prepareFoldPair(a, b) == null) return unsupported
    return FoldInput.Ready(listOf(a, b).foldFrozenList())
}

/**
 * Replaces each supported fold half by its exact whole cut ring and keeps every other flat input.
 * Prospective `onto` creases are fold-only. A border rule on a half, a pair, a shared link, or a
 * regular repeat cannot be promoted to a flat solver input by removing the relation.
 */
fun unfoldFlatFoldPieces(problem: Problem): FoldInput<Problem> {
    if (problem.pieces.isEmpty() || problem.pieces.size > 32 || problem.links.isNotEmpty() ||
        problem.repeat is PrintRepeat.Regular || problem.pieces.any { it.pairOf != null } ||
        problem.pieces.map { it.id }.toSet().size != problem.pieces.size
    ) {
        return FoldInput.Unsupported("Invalid flat piece set or unsupported pair, link, or regular repeat")
    }
    val pieces = problem.pieces.map { piece ->
        if (piece.fold == null) {
            piece
        } else {
            val unfolded = piece.unfolded() ?: return FoldInput.Unsupported("Cannot unfold ${piece.id.value}")
            piece.copy(cutLine = unfolded, fold = null)
        }
    }
    return FoldInput.Ready(problem.copy(pieces = pieces))
}

internal fun SolvePiece.unfolded(): PolygonUm? {
    val mark = fold ?: return null
    if (pairOf != null || borderEdges.isNotEmpty() || turns.isEmpty()) return null
    val (crease, outside) = cutLine.creaseBoundary() ?: return null
    if (!crease.sameSegment(mark.edge)) return null
    val mirror = TransformUm(reflected = true)
    // The two simple halves meet along exactly one boundary run. Splice the non-crease path to
    // its reversed reflection, omitting only the common endpoints in the second path.
    val reflected = outside.asReversed().drop(1).dropLast(1).map { mirror.apply(it).valueOrNull() ?: return null }
    val whole = PolygonUm(outside + reflected)
    return whole.takeIf { PolygonRegionUm(it).isSupportedRegion() }
}

private data class CreaseBoundary(val edge: LineUm, val outside: List<PointUm>)

/** Restrict the turn-zero piece frame to one connected run on y=0 and a single open half-plane. */
private fun PolygonUm.creaseBoundary(): CreaseBoundary? {
    if (!PolygonRegionUm(this).isSupportedRegion()) return null
    val onCrease = vertices.indices.filter { vertices[it].y.value == 0L }
    val offCrease = vertices.filter { it.y.value != 0L }
    if (onCrease.size < 2 || offCrease.isEmpty()) return null
    val negativeSide = offCrease.first().y.value < 0
    if (offCrease.any { (it.y.value < 0) != negativeSide }) return null
    fun next(i: Int) = (i + 1) % vertices.size
    val end = onCrease.singleOrNull { vertices[next(it)].y.value != 0L } ?: return null
    val outside = buildList {
        var i = end
        add(vertices[i])
        do {
            i = next(i)
            add(vertices[i])
        } while (vertices[i].y.value != 0L)
    }
    return CreaseBoundary(LineUm(outside.first(), outside.last()), outside)
}

private fun Polygon.toSolveRing(): PolygonUm? {
    if (vertices.size !in 3..128) return null
    return PolygonUm(vertices.map { it.toSolvePoint() ?: return null })
}

private fun PointMm.toSolvePoint(): PointUm? {
    val x = x.toDraftUm() ?: return null
    val y = y.toDraftUm() ?: return null
    // With a proper rotation, drafted +y becomes solve-frame +x and drafted +x becomes -y.
    return TransformUm(Turn.DEG_270).apply(PointUm(x, y)).valueOrNull()
}

private fun Mm.toDraftUm(): Um? {
    val scaled = value * 1_000
    if (!scaled.isFinite() || abs(scaled) > GEOMETRY_LIMIT) return null
    val rounded = scaled.roundToLong()
    // The drafter emitted integer micrometres as Mm; tolerate floating round-trip noise only.
    return Um(rounded).takeIf { abs(scaled - rounded) <= 1e-6 }
}

internal const val GEOMETRY_LIMIT = 100_000_000L

internal fun PolygonRegionUm.isSupportedRegion(): Boolean =
    outer.vertices.size in 3..128 && holes.all { it.vertices.size in 3..128 } && offset(Um(0)) is OffsetResult.Offset

internal fun LineUm.sameSegment(other: LineUm): Boolean = this == other || (from == other.to && to == other.from)

internal fun LineUm.contains(line: LineUm): Boolean {
    val span = minOf(from.x.value, to.x.value)..maxOf(from.x.value, to.x.value)
    return from.y == to.y && line.from.y == from.y && line.to.y == from.y &&
        line.from.x.value in span && line.to.x.value in span
}

internal fun <T> TransformResult<T>.valueOrNull(): T? = (this as? TransformResult.Success)?.value
