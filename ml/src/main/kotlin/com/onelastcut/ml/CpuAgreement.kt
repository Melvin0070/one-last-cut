package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.Tensor
import kotlin.math.sqrt

/**
 * An accelerator's self-test answer held against this phone's own CPU on the same input. [relativeError] is the length
 * of the difference over the length of the CPU's answer. A cosine and a mask's sign both miss an answer that is right
 * but for its scale, and the cross-check reads how sure the model is from that scale.
 */
internal data class CpuAgreement(val match: ReferenceMatch?, val relativeError: Double) {
    val holds: Boolean
        get() = relativeError <= MAX_RELATIVE_ERROR &&
            // The tolerances of the packaged reference, without the rule on where the nodes ran.
            assessSelfTest(ModelPreflight.Verified, Backend.CPU, match, null) == SelfTestEligibility.Eligible
}

/**
 * Starting value, not measured on a phone. Two answers of one length have a cosine of 0.995, the self-test's limit,
 * when they are this far apart.
 */
internal const val MAX_RELATIVE_ERROR = 0.1

/** No accelerator is trusted on the packaged reference alone: it must also agree with the CPU of the phone it runs on. */
internal fun BackendSelfTest.checkedAgainstCpu(
    contract: InferenceContract,
    answers: Map<Backend, Map<String, Tensor>>,
): BackendSelfTest {
    if (this !is BackendSelfTest.Completed) return this
    val eligible = TrialOutcome.Assessed(SelfTestEligibility.Eligible)
    val cpu = answers[Backend.CPU].takeIf { attempts.any { it.backend == Backend.CPU && it.outcome == eligible } }
    return copy(
        attempts = attempts.map { attempt ->
            if (attempt.backend == Backend.CPU || attempt.outcome != eligible) return@map attempt
            if (cpu == null) {
                return@map attempt.copy(outcome = TrialOutcome.Assessed(SelfTestEligibility.NoCpuAnswer))
            }
            val answer = answers.getValue(attempt.backend)
            val apart = relativeError(cpu.getValue(contract.dense), answer.getValue(contract.dense))
            val agreement = CpuAgreement(contract.compare(cpu, answer), apart)
            attempt.copy(
                outcome = if (agreement.holds) eligible else TrialOutcome.Assessed(SelfTestEligibility.DiffersFromCpu),
                evidence = attempt.evidence?.copy(agreement = agreement),
            )
        },
    )
}

private fun relativeError(expected: Tensor, actual: Tensor): Double {
    val a = expected.data.nativeDuplicate()
    val b = actual.data.nativeDuplicate()
    var apart = 0.0
    var length = 0.0
    while (a.hasRemaining()) {
        val x = a.float.toDouble()
        val y = b.float.toDouble()
        apart += (x - y) * (x - y)
        length += x * x
    }
    if (apart == 0.0) return 0.0
    return if (length == 0.0) Double.POSITIVE_INFINITY else sqrt(apart / length)
}
