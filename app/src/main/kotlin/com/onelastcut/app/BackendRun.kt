package com.onelastcut.app

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.ModelId
import com.onelastcut.ml.AcceleratorShare
import com.onelastcut.ml.BackendLadder
import com.onelastcut.ml.LadderStep
import com.onelastcut.ml.StepOutcome
import com.onelastcut.vision.reading.MobileSamCall
import kotlinx.serialization.Serializable

@Serializable
internal enum class StepWhy {
    USED,
    NOT_NEEDED,
    NOT_IN_BUILD,
    FORCED_OFF,
    NOT_ON_PHONE,
    LOAD_FAILED,
    RUN_FAILED,
    RELEASE_FAILED,
    NOT_ENOUGH_SHARE,
    DIFFERS_FROM_REFERENCE,
    DIFFERS_FROM_CPU,
    NO_CPU_TO_COMPARE,
    NOT_TRIED,
}

@Serializable
internal enum class ShareKind { COUNTED, ALL, NOT_ALL, NOT_REPORTED, NO_ACCELERATOR }

@Serializable
internal data class ShareSeen(val kind: ShareKind, val delegated: Int = 0, val total: Int = 0)

@Serializable
internal data class StepSeen(
    val backend: Backend,
    val why: StepWhy,
    val share: ShareSeen,
    val detail: String? = null,
    val agreement: String? = null,
)

/** What one of the two models got. The times are null when it gave no output, and cover [runs] runs. */
@Serializable
internal data class ModelRun(
    val model: ModelId,
    val steps: List<StepSeen>,
    val loadMs: Double? = null,
    val runMs: Double? = null,
    val runs: Int = 0,
) {
    val used: StepSeen? get() = steps.firstOrNull { it.why == StepWhy.USED }

    /** Every step above the one used, or all of them when none was. */
    val passedOver: List<StepSeen> get() = steps.takeWhile { it.why != StepWhy.USED }
}

/** Which backend each model ran on and why, as the card shows it and the run log keeps it. */
@Serializable
internal data class BackendRun(val cpuOnly: Boolean, val models: List<ModelRun>)

/** The times are those of [calls], which the photo needed, and not of the self-test before them. */
internal fun backendRun(cpuOnly: Boolean, ladders: List<BackendLadder>, calls: List<MobileSamCall>): BackendRun? {
    if (ladders.isEmpty()) return null
    return BackendRun(
        cpuOnly,
        ladders.map { ladder ->
            val ran = calls.filter { it.model == ladder.model && it.facts.delegateStatus == "ok" }.map { it.facts }
            ModelRun(
                ladder.model, ladder.steps.map { it.seen() },
                loadMs = if (ran.isEmpty()) null else ran.sumOf { it.initMs },
                runMs = if (ran.isEmpty()) null else ran.sumOf { it.runMs },
                runs = ran.size,
            )
        },
    )
}

/** The times are the self-test's own, for the phone check, which has no photo. */
internal fun selfTestRun(cpuOnly: Boolean, ladders: List<BackendLadder>): BackendRun? {
    if (ladders.isEmpty()) return null
    return BackendRun(
        cpuOnly,
        ladders.map { ladder ->
            val used = ladder.steps.firstOrNull { it.outcome == StepOutcome.Used }
            val ran = used?.runMs != null
            ModelRun(
                ladder.model, ladder.steps.map { it.seen() }, used?.loadMs?.toDouble(), used?.runMs?.toDouble(),
                runs = if (ran) 1 else 0,
            )
        },
    )
}

private fun LadderStep.seen(): StepSeen {
    val (why, detail) = when (val outcome = outcome) {
        StepOutcome.Used -> StepWhy.USED to null
        StepOutcome.NotNeeded -> StepWhy.NOT_NEEDED to null
        StepOutcome.NotInBuild -> StepWhy.NOT_IN_BUILD to null
        StepOutcome.ForcedOff -> StepWhy.FORCED_OFF to null
        is StepOutcome.NotOnPhone -> StepWhy.NOT_ON_PHONE to outcome.detail
        is StepOutcome.LoadFailed -> StepWhy.LOAD_FAILED to outcome.detail
        is StepOutcome.RunFailed -> StepWhy.RUN_FAILED to outcome.detail
        is StepOutcome.ReleaseFailed -> StepWhy.RELEASE_FAILED to outcome.detail
        StepOutcome.NotEnoughShare -> StepWhy.NOT_ENOUGH_SHARE to null
        is StepOutcome.DiffersFromReference -> StepWhy.DIFFERS_FROM_REFERENCE to outcome.detail
        is StepOutcome.DiffersFromCpu -> StepWhy.DIFFERS_FROM_CPU to outcome.detail
        StepOutcome.NoCpuToCompare -> StepWhy.NO_CPU_TO_COMPARE to null
        StepOutcome.NotTried -> StepWhy.NOT_TRIED to null
    }
    return StepSeen(backend, why, share.seen(), detail, agreement)
}

private fun AcceleratorShare.seen() = when (this) {
    is AcceleratorShare.Counted -> ShareSeen(ShareKind.COUNTED, delegated, total)
    AcceleratorShare.All -> ShareSeen(ShareKind.ALL)
    AcceleratorShare.NotAll -> ShareSeen(ShareKind.NOT_ALL)
    AcceleratorShare.NotReported -> ShareSeen(ShareKind.NOT_REPORTED)
    AcceleratorShare.NoAccelerator -> ShareSeen(ShareKind.NO_ACCELERATOR)
}

/** For the run log and the phone check's export, which are in English like the rest of both. */
internal fun BackendRun.logged(): String {
    val chosen = if (cpuOnly) "Use CPU is on. " else ""
    return chosen + models.joinToString("; ") { "${it.model}: ${it.logged()}" }
}

private fun ModelRun.logged(): String {
    val way = passedOver.map { step ->
        val share = step.share.logged().takeIf { step.why == StepWhy.NOT_ENOUGH_SHARE }
        val why = listOfNotNull(step.detail, share).joinToString().ifEmpty { null }
        "${step.backend} ${step.why}" + why?.let { " ($it)" }.orEmpty()
    }
    val end = used?.let { step ->
        val ran = runMs?.let { "load %.0f ms, run %.0f ms in %d".format(java.util.Locale.ROOT, loadMs, it, runs) }
        val like = step.agreement?.let { "against this phone's CPU $it" }
        "${step.backend} used (" +
            listOfNotNull(ran ?: "no completed run", step.share.logged(), like).joinToString() + ")"
    }
    return (way + (end ?: "none used")).joinToString(" -> ")
}

private fun ShareSeen.logged() = when (kind) {
    ShareKind.COUNTED -> "$delegated of $total nodes on the accelerator"
    ShareKind.ALL -> "all nodes on the accelerator, no count reported"
    ShareKind.NOT_ALL -> "not all nodes on the accelerator, no count reported"
    ShareKind.NOT_REPORTED -> "accelerator share not reported"
    ShareKind.NO_ACCELERATOR -> "no accelerator"
}
