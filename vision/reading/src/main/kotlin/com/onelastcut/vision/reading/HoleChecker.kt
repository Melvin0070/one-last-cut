package com.onelastcut.vision.reading

import kotlin.time.TimeSource

/**
 * A 0.5 mm/px sRGB crop with the selected cloth mask (true = cloth, interior cut-outs false).
 * The caller must not mutate either buffer while a check runs.
 */
class ReadingCrop(val width: Int, val height: Int, internal val rgb: IntArray, internal val cloth: BooleanArray) {
    init {
        require(width in 3..MAX_SIDE && height in 3..MAX_SIDE) { "Crop axis outside 3..$MAX_SIDE" }
        require(rgb.size == width * height && cloth.size == rgb.size)
    }

    private companion object {
        const val MAX_SIDE = 4096
    }
}

/** Crop-local pixel coordinates (0.5 mm/px) of a hole's centroid; the point prompt for the check decode. */
data class HolePrompt(val x: Double, val y: Double)

/** Why a candidate ended where it did. The UI shows `check` holes with a marker for the tailor (section 3.5). */
sealed interface HoleVerdict {
    val deltaE: Double

    /** Background shows through: ΔE to the background at or under 10. */
    data class Confirmed(override val deltaE: Double) : HoleVerdict

    /**
     * Probably a dark motif: ΔE at or over 25, or the decode disagreed. A proposal to fill, not a decision:
     * a real cut-out over something other than the mat measures the same, so the tailor confirms it.
     */
    data class Filled(override val deltaE: Double, val decodeIou: Double?) : HoleVerdict

    /** Accepted only through the point decode; shown with a "check" marker. */
    data class ModelCheck(override val deltaE: Double, val decodeIou: Double) : HoleVerdict

    /** Inconclusive colour and no decode available. The tailor decides; never silently kept or dropped. */
    data class AskTailor(override val deltaE: Double, val reason: String) : HoleVerdict
}

data class HoleCandidate(
    val outline: List<ClassicMatPoint>,
    val areaMm2: Double,
    val prompt: HolePrompt,
    val verdict: HoleVerdict,
)

sealed interface HoleCheckResult {
    /** [skipped] are openings under 4 cm². They are not checked, and the tailor must see them. */
    data class Checked(val candidates: List<HoleCandidate>, val skipped: List<SkippedRegion>) : HoleCheckResult

    sealed interface Refusal : HoleCheckResult {
        val action: String
    }

    /** A hole-sized region has no simple outline. Going on without it could place a piece over a real cut-out. */
    data object UntraceableHole : Refusal {
        override val action = "Lay every cut-out flat and open, then retake the photo, or trace the cloth manually."
    }
}

/**
 * Detector-local provenance for the run log. `decodes` counts point decodes requested. When [untraceableHole]
 * is true the check stopped there, and the counts cover only the candidates before it.
 */
data class HoleCheckLog(
    val candidates: Int,
    val decodes: Int,
    val unavailableDecodes: Int,
    val elapsedMs: Long,
    val untraceableHole: Boolean = false,
)

/**
 * Section 3.5 of the cloth-reading architecture. [decode] runs one point-prompt decode and returns a mask the
 * size of the crop, or null when no model is available; a null is logged and the hole goes to the tailor.
 */
class HoleChecker(
    private val record: (HoleCheckLog) -> Unit,
    private val decode: ((HolePrompt) -> BooleanArray?)? = null,
) {
    fun check(crop: ReadingCrop): HoleCheckResult {
        val start = TimeSource.Monotonic.markNow()
        val w = crop.width
        val h = crop.height
        val mask = ClassicMatMask(w, h)
        val labels = ByteArray(w * h) { if (crop.cloth[it]) 1 else 0 }
        // Background connected to the crop border is the reference colour; everything else not cloth is a hole.
        for (i in labels.indices) if (labels[i].toInt() == 0 && mask.onBoundary(i)) mask.flood(labels, i, 0, 2)
        val background = medianLab(crop.rgb, (0 until w * h).filter { labels[it].toInt() == 2 })
        val result = ArrayList<HoleCandidate>()
        val skipped = ArrayList<SkippedRegion>()
        var decodes = 0
        var unavailable = 0
        fun log(untraceableHole: Boolean) = record(
            HoleCheckLog(
                result.size,
                decodes,
                unavailable,
                start.elapsedNow().inWholeMilliseconds,
                untraceableHole,
            ),
        )
        for (seed in labels.indices) {
            if (labels[seed].toInt() != 0) continue
            val count = mask.flood(labels, seed, 0, 4)
            if (count < HOLE_MIN_PIXELS) {
                skipped += mask.skipped(count, SkippedKind.SMALL_HOLE)
                continue
            }
            val pixels = IntArray(count) { mask.queue[it] }
            val holeMask = BooleanArray(w * h)
            pixels.forEach { holeMask[it] = true }
            val traceMask = ByteArray(w * h) { if (holeMask[it]) 0 else 1 }
            val outline = mask.trace(traceMask, pixels.min(), hole = true)
            if (outline == null) {
                log(untraceableHole = true)
                return HoleCheckResult.UntraceableHole
            }
            val interior = erode(holeMask, w, h, ERODE_PX).let { e -> pixels.filter { e[it] } }
            val sample = interior.ifEmpty { pixels.toList() }
            val deltaE = if (background == null) {
                Double.NaN
            } else {
                val lab = medianLab(crop.rgb, sample)!!
                ClassicMatColor.distance(lab, background)
            }
            val prompt = HolePrompt(
                pixels.sumOf { it % w } / count.toDouble(),
                pixels.sumOf { it / w } / count.toDouble(),
            )
            val verdict = when {
                deltaE.isNaN() -> HoleVerdict.AskTailor(deltaE, "No background visible around the cloth")
                deltaE <= CONFIRM_DELTA_E -> HoleVerdict.Confirmed(deltaE)
                deltaE >= FILL_DELTA_E -> HoleVerdict.Filled(deltaE, null)
                else -> {
                    decodes++
                    val decoded = decode?.invoke(prompt)
                    if (decoded == null || decoded.size != w * h) {
                        unavailable++
                        HoleVerdict.AskTailor(deltaE, "Colour is inconclusive and no model decode ran")
                    } else {
                        val iou = iou(holeMask, decoded)
                        val outsideCloth = decoded.indices.none { decoded[it] && crop.cloth[it] }
                        if (iou >= MIN_IOU && outsideCloth) {
                            HoleVerdict.ModelCheck(deltaE, iou)
                        } else {
                            HoleVerdict.Filled(deltaE, iou)
                        }
                    }
                }
            }
            result += HoleCandidate(outline, count * PIXEL_MM2, prompt, verdict)
        }
        log(untraceableHole = false)
        return HoleCheckResult.Checked(result, skipped)
    }

    private fun erode(mask: BooleanArray, w: Int, h: Int, r: Int): BooleanArray = BooleanArray(mask.size) { i ->
        val x = i % w
        val y = i / w
        mask[i] && (-r..r).all { dy ->
            (-r..r).all { dx ->
                val nx = x + dx
                val ny = y + dy
                nx in 0 until w && ny in 0 until h && mask[ny * w + nx]
            }
        }
    }

    private fun iou(a: BooleanArray, b: BooleanArray): Double {
        var inter = 0
        var union = 0
        for (i in a.indices) {
            if (a[i] && b[i]) inter++
            if (a[i] || b[i]) union++
        }
        return if (union == 0) 0.0 else inter.toDouble() / union
    }

    private fun medianLab(rgb: IntArray, pixels: List<Int>): DoubleArray? {
        if (pixels.isEmpty()) return null
        val lab = DoubleArray(3)
        val channels = Array(3) { DoubleArray(pixels.size) }
        pixels.forEachIndexed { k, i ->
            ClassicMatColor.lab(rgb[i], lab)
            for (c in 0..2) channels[c][k] = lab[c]
        }
        return DoubleArray(3) { c ->
            channels[c].sort()
            val n = channels[c].size
            (channels[c][(n - 1) / 2] + channels[c][n / 2]) / 2
        }
    }

    companion object {
        /** 4 cm² at 0.25 mm² per pixel, matching the classic segmenter. */
        const val HOLE_MIN_PIXELS = 1600
        const val CONFIRM_DELTA_E = 10.0
        const val FILL_DELTA_E = 25.0
        const val MIN_IOU = 0.6
        private const val ERODE_PX = 4 // 2 mm.
        private const val PIXEL_MM2 = CLASSIC_MM_PER_PIXEL * CLASSIC_MM_PER_PIXEL
    }
}

/** The tailor's decisions over checked holes. Only kept holes reach `ClothRecord.holes`. */
class HoleReview(val candidates: List<HoleCandidate>) {
    private val decisions = HashMap<Int, Boolean>()

    fun confirm(index: Int) {
        require(index in candidates.indices)
        decisions[index] = true
    }

    fun reject(index: Int) {
        require(index in candidates.indices)
        decisions[index] = false
    }

    /** Holes that still need a tap before the record can be confirmed. */
    val pending: List<Int>
        get() = candidates.indices.filter { i ->
            i !in decisions && candidates[i].verdict !is HoleVerdict.Confirmed
        }

    // An undecided hole stays a hole: treating real cut-outs as cloth could produce a wrong fit.
    val kept: List<HoleCandidate>
        get() = candidates.filterIndexed { i, _ -> decisions[i] ?: true }
}
