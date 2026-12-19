package com.onelastcut.core.planning

import com.onelastcut.core.model.Link
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import java.util.Collections

internal fun <T> Collection<T>.foldFrozenList(): List<T> = Collections.unmodifiableList(ArrayList(this))

internal fun <T> Collection<T>.foldFrozenSet(): Set<T> = Collections.unmodifiableSet(LinkedHashSet(this))

internal fun PolygonUm.foldSnapshot(): PolygonUm = PolygonUm(vertices.foldFrozenList())

internal fun SolvePiece.foldSnapshot(): SolvePiece = copy(
    cutLine = cutLine.foldSnapshot(),
    turns = turns.foldFrozenSet(),
    borderEdges = borderEdges.foldFrozenList(),
    fold = fold?.let { it.copy(onto = it.onto.foldFrozenList()) },
)

internal fun Problem.foldSnapshot(): Problem? {
    if (pieces.size !in 1..32 || holes.size > 64 || flaws.size > 64 || holes.size + flaws.size > 64 ||
        bands.isNotEmpty() || links.size > 64 || links.any { it !is Link.SameTurn } ||
        edgeGuard.size > 65 * 128 || (listOf(cloth) + holes + flaws).any { it.vertices.size !in 3..128 } ||
        pieces.any {
            it.cutLine.vertices.size !in 3..128 || it.turns.size > 4 || it.borderEdges.isNotEmpty() ||
                (it.fold?.onto?.size ?: 0) > 64
        }
    ) {
        return null
    }
    return copy(
        cloth = cloth.foldSnapshot(),
        holes = holes.map { it.foldSnapshot() }.foldFrozenList(),
        flaws = flaws.map { it.foldSnapshot() }.foldFrozenList(),
        edgeGuard = edgeGuard.foldFrozenList(),
        bands = bands.map { it.copy(polygon = it.polygon.foldSnapshot()) }.foldFrozenList(),
        pieces = pieces.map { it.foldSnapshot() }.foldFrozenList(),
        links = links.map { if (it is Link.RigidGroup) it.copy(pieces = it.pieces.foldFrozenSet()) else it }
            .foldFrozenList(),
    )
}
