package com.onelastcut.vision.reading

import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.BorderBand
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.ReadEdit
import com.onelastcut.core.model.ReadResult
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.UncertainPolygon
import java.util.Collections
import java.util.UUID
import kotlin.math.hypot

/** The caller must change capture identity whenever the accepted image or table mapping changes. */
data class ManualFrameId(val capture: CaptureId, val survey: SurveyId)

/** Upstream must already have accepted this calibrated table-mm coverage. This is not a certification step. */
data class PrecertifiedManualFrame(val id: ManualFrameId, val coverage: Polygon, val partial: Boolean)

enum class ManualCoordinates { TABLE_MILLIMETRES, TABLE_MICROMETRES, IMAGE_PIXELS }
enum class ManualRepeatChoice { PLAIN, IRREGULAR }

/** An in-process capability for one accepted snapshot, not an identifier to persist or re-create. */
class ManualEditStamp internal constructor()

data class ManualOutlineEdge(val id: ClothEdgeId, val from: PointMm, val to: PointMm)
data class ManualEditSnapshot(val stamp: ManualEditStamp, val result: ReadResult, val edges: List<ManualOutlineEdge>)

/**
 * Explicit geometry edits only. Not a [com.onelastcut.core.model.ClothReader]: that interface's raw
 * edit entry point cannot carry the current frame, snapshot stamp or vertex placement scale.
 * Calls are serialized; a refusal leaves the last accepted snapshot intact unless the frame expired.
 */
class ManualTableEditor(private val frame: PrecertifiedManualFrame, repeat: ManualRepeatChoice) {
    private val coverage = ManualRing.read(frame.coverage)?.takeIf { it.convex }
    private val repeat = if (repeat == ManualRepeatChoice.PLAIN) PrintRepeat.None else PrintRepeat.Irregular
    private val edgeNamespace = UUID.randomUUID().toString()
    private var current = ManualEditSnapshot(
        ManualEditStamp(), refused("outline_required", "trace_outline"), emptyList(),
    )
    private var outline: ManualRing? = null
    private var holes = emptyList<ManualRing>()
    private var terminalRefusal: Refused? = null

    val snapshot: ManualEditSnapshot
        @Synchronized get() = current

    /**
     * [currentFrame] must be read from the active capture, not from the edit being submitted.
     * [mmPerScreenPixel] gives the table-mm scale at each outline or hole vertex's last placement.
     * Other edits must omit scales. Actual calibration and correctly labelled input are caller obligations.
     */
    @Synchronized
    fun apply(
        currentFrame: ManualFrameId,
        stamp: ManualEditStamp,
        coordinates: ManualCoordinates,
        edit: ReadEdit,
        mmPerScreenPixel: List<Double>? = null,
    ): ReadResult {
        checkSnapshot(currentFrame, stamp)?.let { return it }
        if (coordinates != ManualCoordinates.TABLE_MILLIMETRES) return refused("wrong_units", "use_table_mm")
        val previous = current.result as? ClothRecord
        if (previous?.corrections == Int.MAX_VALUE) return invalid()
        if (edit is ReadEdit.ReplaceOutline) return replaceOutline(edit.outline, mmPerScreenPixel, previous)
        if (edit !is ReadEdit.AddHole && mmPerScreenPixel != null) return invalid()
        if (previous == null) return current.result
        val outer = checkNotNull(outline)
        val changed = when (edit) {
            is ReadEdit.AddHole -> addHole(edit.hole, mmPerScreenPixel, previous, outer)
            is ReadEdit.RemoveHole -> removeHole(edit.index, previous)
            is ReadEdit.ConfirmBorder -> confirmBorder(edit, previous, outer)
            is ReadEdit.RejectBorder -> previous.takeIf { it.borders.any { band -> band.edge == edit.edge } }
                ?.copy(borders = frozen(previous.borders.filterNot { it.edge == edit.edge }))
            is ReadEdit.AddFlaw -> addFlaw(edit, previous, outer)
            is ReadEdit.RemoveFlaw -> previous.takeIf { it.flaws.any { flaw -> flaw.id == edit.id } }
                ?.copy(flaws = frozen(previous.flaws.filterNot { it.id == edit.id }))
            is ReadEdit.SetOneWay -> previous.copy(oneWay = edit.oneWay)
            else -> return refused("unsupported_edit", "use_manual_geometry")
        } ?: return invalid()
        return publish(changed.copy(corrections = previous.corrections + 1))
    }

    @Synchronized
    internal fun readSnapshot(currentFrame: ManualFrameId, stamp: ManualEditStamp): ReadResult =
        checkSnapshot(currentFrame, stamp) ?: current.result

    private fun checkSnapshot(currentFrame: ManualFrameId, stamp: ManualEditStamp): Refused? {
        terminalRefusal?.let { return it }
        if (currentFrame != frame.id) return expire("stale_frame")
        if (coverage == null || frame.id.capture.value.isBlank() || frame.id.survey.value.isBlank()) {
            return expire("invalid_frame")
        }
        if (stamp !== current.stamp) return refused("stale_edit", "refresh_edit")
        return null
    }

    @Synchronized
    fun close() {
        if (terminalRefusal == null) expire("session_closed")
    }

    private fun expire(reason: String): Refused {
        outline = null
        holes = emptyList()
        val result = refused(reason, "open_current_frame")
        terminalRefusal = result
        current = ManualEditSnapshot(ManualEditStamp(), result, emptyList())
        return result
    }

    private fun replaceOutline(polygon: Polygon, scales: List<Double>?, old: ClothRecord?): ReadResult {
        val candidate = ManualRing.read(polygon) ?: return invalid()
        val recordRing = uncertain(candidate, scales) ?: return invalid()
        if (!checkNotNull(coverage).covers(candidate) || holes.any { !candidate.strictlyContains(it) } ||
            old?.flaws.orEmpty().any { !candidate.covers(checkNotNull(ManualRing.read(it.polygon))) }
        ) {
            return invalid()
        }
        // Do not silently discard confirmed bands or retarget their IDs after a reshape.
        if (old?.borders.orEmpty().isNotEmpty()) return refused("outline_has_borders", "remove_borders_first")
        val corrections = (old?.corrections ?: 0) + 1
        val vertices = candidate.polygon.vertices
        val edges = vertices.indices.map { index ->
            ManualOutlineEdge(
                ClothEdgeId("manual-$edgeNamespace-$corrections-$index"),
                vertices[index],
                vertices[(index + 1) % vertices.size],
            )
        }
        val record = old?.copy(outline = recordRing, corrections = corrections) ?: ClothRecord(
            outline = recordRing, holes = emptyList(), borders = emptyList(), flaws = emptyList(), repeat = repeat,
            grainAxis = Axis.X, oneWay = false, tableToCloth = null, captureMode = CaptureMode.MANUAL,
            corrections = corrections, partial = frame.partial,
        )
        outline = candidate
        return publish(record, frozen(edges))
    }

    private fun addHole(polygon: Polygon, scales: List<Double>?, old: ClothRecord, outer: ManualRing): ClothRecord? {
        if (holes.size >= MAX_MARKS) return null
        val ring = ManualRing.read(polygon) ?: return null
        val recordRing = uncertain(ring, scales) ?: return null
        if (!outer.strictlyContains(ring) || holes.any { !it.disjoint(ring) } ||
            old.borders.any { !checkNotNull(ManualRing.read(it.band)).disjoint(ring) } ||
            old.flaws.any { !checkNotNull(ManualRing.read(it.polygon)).disjoint(ring) }
        ) {
            return null
        }
        holes = holes + ring
        return old.copy(holes = frozen(old.holes + recordRing))
    }

    private fun removeHole(index: Int, old: ClothRecord): ClothRecord? {
        if (index !in holes.indices) return null
        holes = holes.filterIndexed { i, _ -> i != index }
        return old.copy(holes = frozen(old.holes.filterIndexed { i, _ -> i != index }))
    }

    private fun addFlaw(edit: ReadEdit.AddFlaw, old: ClothRecord, outer: ManualRing): ClothRecord? {
        val flaw = edit.flaw
        if (old.flaws.size >= MAX_MARKS || flaw.source != FlawSource.TAILOR || flaw.id.value.isBlank() ||
            old.flaws.any { it.id == flaw.id }
        ) {
            return null
        }
        val ring = ManualRing.read(flaw.polygon) ?: return null
        if (!outer.covers(ring) || holes.any { !it.disjoint(ring) }) return null
        return old.copy(flaws = frozen(old.flaws + flaw.copy(polygon = ring.polygon)))
    }

    private fun confirmBorder(edit: ReadEdit.ConfirmBorder, old: ClothRecord, outer: ManualRing): ClothRecord? {
        val edge = current.edges.firstOrNull { it.id == edit.edge } ?: return null
        val width = edit.width.value
        if (width !in MIN_BORDER_MM..MAX_TABLE_MM) return null
        val dx = edge.to.x.value - edge.from.x.value
        val dy = edge.to.y.value - edge.from.y.value
        val length = hypot(dx, dy)
        val nx = -dy / length * outer.winding * width
        val ny = dx / length * outer.winding * width
        fun offset(point: PointMm) = PointMm(Mm(point.x.value + nx), Mm(point.y.value + ny))
        val strip = Polygon(listOf(edge.from, edge.to, offset(edge.to), offset(edge.from)))
        val ring = ManualRing.read(strip) ?: return null
        if (!outer.covers(ring) || holes.any { !it.disjoint(ring) }) return null
        val band = BorderBand(edge.id, ring.polygon, edit.width, confirmed = true)
        return old.copy(borders = frozen(old.borders.filterNot { it.edge == edge.id } + band))
    }

    private fun publish(record: ClothRecord, edges: List<ManualOutlineEdge> = current.edges): ClothRecord {
        current = ManualEditSnapshot(ManualEditStamp(), record, edges)
        return record
    }

    private companion object {
        const val MAX_MARKS = 32
        const val MIN_BORDER_MM = 0.001

        fun uncertain(ring: ManualRing, scales: List<Double>?): UncertainPolygon? {
            val vertices = ring.polygon.vertices
            if (scales == null || scales.size != vertices.size ||
                scales.any { it !in 0.0..MAX_TABLE_MM || it == 0.0 }
            ) {
                return null
            }
            val segmentUncertainty = scales.indices.map { i ->
                Mm(maxOf(1.0, scales[i], scales[(i + 1) % scales.size]))
            }
            return UncertainPolygon(vertices, frozen(segmentUncertainty))
        }

        fun <T> frozen(items: List<T>): List<T> = Collections.unmodifiableList(ArrayList(items))
        fun invalid() = refused("invalid_geometry", "check_manual_geometry")
        fun refused(reason: String, action: String) =
            Refused(SpokenText("manual_read.$reason"), SpokenText("manual_read.$action"))
    }
}
