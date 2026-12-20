package com.onelastcut.app

import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Variant
import com.onelastcut.core.model.Verdict

/** A point in the cloth frame, millimetres. Drawing only; never fed back to planning. */
internal data class DrawPoint(val x: Double, val y: Double)

internal data class PreviewPiece(
    val id: PieceId,
    val name: String,
    val outline: List<DrawPoint>,
    val bordered: Boolean,
    /** The hem edge in the cloth frame, set only for bordered pieces so the band can be hatched on it. */
    val hem: Pair<DrawPoint, DrawPoint>?,
    val garmentOutline: List<DrawPoint>,
    val garmentHem: Pair<DrawPoint, DrawPoint>?,
)

internal data class ClothPreview(
    val width: Double,
    val height: Double,
    val pieces: List<PreviewPiece>,
    val folds: List<Pair<DrawPoint, DrawPoint>>,
    val remnant: List<DrawPoint>?,
)

/**
 * Builds the S12 drawing from a verdict that carries a verified layout. Verdicts without one return null: the screen
 * then has nothing to draw, which is how FR-01 (no layout for a miss) is kept.
 */
internal object ClothPreviewBuilder {
    fun build(verdict: Verdict, variant: Variant, pieces: List<Piece>, cloth: ClothRecord): ClothPreview? {
        val layout: Layout = when (verdict) {
            is Verdict.Fits -> verdict.layout
            is Verdict.FitsWithJoin -> verdict.layout
            else -> return null
        }
        if (!OptionBoardPresenter.tone(verdict).hasLayout) return null
        val all = pieces + ((verdict as? Verdict.FitsWithJoin)?.join?.pieces ?: emptyList())
        val bordered = OptionBoardPresenter.borderedPieces(variant, all)
        val byId = all.associateBy { it.id }
        val vertices = cloth.outline.vertices
        if (vertices.size < 3 || vertices.any { !it.x.value.isFinite() || !it.y.value.isFinite() }) return null
        val width = vertices.maxOf { it.x.value } - vertices.minOf { it.x.value }
        val height = vertices.maxOf { it.y.value } - vertices.minOf { it.y.value }
        val frame = cloth.tableToCloth ?: return null
        val clothSize = when (frame.rotationDeg) {
            0.0, -0.0, 180.0, -180.0 -> width to height
            90.0, -90.0, 270.0, -270.0 -> height to width
            else -> return null
        }
        if (!clothSize.first.isFinite() || clothSize.first <= 0.0 ||
            !clothSize.second.isFinite() || clothSize.second <= 0.0
        ) {
            return null
        }
        val drawn = layout.placements.map { placement ->
            val piece = byId[placement.pieceId] ?: return null
            val garment = piece.cutLine.vertices.map { DrawPoint(it.x.value, it.y.value) }
            if (garment.size < 3 || garment.any { !it.x.isFinite() || !it.y.isFinite() }) return null
            if (garment.all { it.x == garment.first().x } || garment.all { it.y == garment.first().y }) return null
            val ax = placement.at.x.value / 1000.0
            val ay = placement.at.y.value / 1000.0
            fun place(p: DrawPoint): DrawPoint {
                // Match the planner: rotate the draft into the solver frame, then apply the placement there.
                val x = p.y
                val y = if (placement.mirrored) p.x else -p.x
                return when (placement.turn) {
                    Turn.DEG_0 -> DrawPoint(ax + x, ay + y)
                    Turn.DEG_90 -> DrawPoint(ax - y, ay + x)
                    Turn.DEG_180 -> DrawPoint(ax - x, ay - y)
                    Turn.DEG_270 -> DrawPoint(ax + y, ay - x)
                }
            }
            val isBordered = piece.id in bordered
            val garmentHem = if (isBordered) {
                val maxY = garment.maxOf { it.y }
                val hemPoints = garment.filter { it.y == maxY }
                if (hemPoints.size >= 2) hemPoints.minBy { it.x } to hemPoints.maxBy { it.x } else null
            } else {
                null
            }
            PreviewPiece(
                piece.id, piece.name, garment.map(::place), isBordered,
                garmentHem?.let { place(it.first) to place(it.second) }, garment, garmentHem,
            )
        }
        val remnant = (verdict as? Verdict.Fits)?.remnant?.let {
            val x = it.x.value / 1000.0
            val y = it.y.value / 1000.0
            val w = it.width.value / 1000.0
            val h = it.height.value / 1000.0
            listOf(DrawPoint(x, y), DrawPoint(x + w, y), DrawPoint(x + w, y + h), DrawPoint(x, y + h))
        }
        return ClothPreview(
            width = clothSize.first,
            height = clothSize.second,
            pieces = drawn,
            folds = layout.foldLines.map {
                DrawPoint(it.from.x.value / 1000.0, it.from.y.value / 1000.0) to
                    DrawPoint(it.to.x.value / 1000.0, it.to.y.value / 1000.0)
            },
            remnant = remnant,
        )
    }
}
