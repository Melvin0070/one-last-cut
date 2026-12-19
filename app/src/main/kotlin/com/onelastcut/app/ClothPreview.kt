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
        if (OptionBoardPresenter.tone(verdict).let {
                it != VerdictTone.FITS && it != VerdictTone.FITS_JOIN
            }
        ) {
            return null
        }
        val all = pieces + ((verdict as? Verdict.FitsWithJoin)?.join?.pieces ?: emptyList())
        val bordered = OptionBoardPresenter.borderedPieces(variant, all)
        val byId = all.associateBy { it.id }
        val xs = cloth.outline.vertices.map { it.x.value }
        val ys = cloth.outline.vertices.map { it.y.value }
        val drawn = layout.placements.mapNotNull { placement ->
            val piece = byId[placement.pieceId] ?: return@mapNotNull null
            val ax = placement.at.x.value / 1000.0
            val ay = placement.at.y.value / 1000.0
            fun place(px: Double, py: Double): DrawPoint {
                val sx = if (placement.mirrored) -px else px
                // Turn 0 lays the piece's length (its y) along cloth +x (system architecture, Piece).
                return when (placement.turn) {
                    Turn.DEG_0 -> DrawPoint(ax + py, ay + sx)
                    Turn.DEG_90 -> DrawPoint(ax - sx, ay + py)
                    Turn.DEG_180 -> DrawPoint(ax - py, ay - sx)
                    Turn.DEG_270 -> DrawPoint(ax + sx, ay - py)
                }
            }
            val outline = piece.cutLine.vertices.map { place(it.x.value, it.y.value) }
            val isBordered = piece.id in bordered
            val hem = if (isBordered) {
                val maxY = piece.cutLine.vertices.maxOf { it.y.value }
                val hemPoints = piece.cutLine.vertices.filter { it.y.value == maxY }
                if (hemPoints.size >= 2) {
                    place(hemPoints.minOf { it.x.value }, maxY) to place(hemPoints.maxOf { it.x.value }, maxY)
                } else {
                    null
                }
            } else {
                null
            }
            PreviewPiece(piece.id, piece.name, outline, isBordered, hem)
        }
        val remnant = (verdict as? Verdict.Fits)?.remnant?.let {
            val x = it.x.value / 1000.0
            val y = it.y.value / 1000.0
            val w = it.width.value / 1000.0
            val h = it.height.value / 1000.0
            listOf(DrawPoint(x, y), DrawPoint(x + w, y), DrawPoint(x + w, y + h), DrawPoint(x, y + h))
        }
        return ClothPreview(
            width = xs.max() - xs.min(),
            height = ys.max() - ys.min(),
            pieces = drawn,
            folds = layout.foldLines.map {
                DrawPoint(it.from.x.value / 1000.0, it.from.y.value / 1000.0) to
                    DrawPoint(it.to.x.value / 1000.0, it.to.y.value / 1000.0)
            },
            remnant = remnant,
        )
    }
}
