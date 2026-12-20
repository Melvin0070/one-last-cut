package com.onelastcut.core.solver

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.JoinProposal
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.isActive

/** Caller-approved drafting input for a search, not customer approval to cut. The parent binds it to the intact input. */
data class ApprovedJoinOption(val parent: Piece, val proposal: JoinProposal)

/** The intact verdict is scoped to the unchanged order and must not be reported as a miss across joins. */
data class JoinSearchResult(val verdict: Verdict, val intact: Verdict?)

/** Searches an explicitly approved subset of single joins, never a complete catalogue. */
class IntactFirstJoinSolver {
    private val kernel = BitLayoutSolver()

    /** Explicit options are tried in caller order, then the optional sleeve sweep and the optional under-arm sweep, each in ascending offset order. */
    suspend fun decide(
        problem: Problem,
        budget: Budget,
        options: List<ApprovedJoinOption>,
        allowedJoins: Set<JoinId>,
        bandReferences: List<BandReferenceSegment> = emptyList(),
        hasPendingUncertainty: Boolean = false,
        innerSleeve: ApprovedInnerSleeveSweep? = null,
        underarm: ApprovedUnderarmPiecing? = null,
    ): JoinSearchResult {
        val context = coroutineContext
        val limit = Limit(budget) { !context.isActive }
        var intact: Verdict? = null
        var joinsTried = 0
        fun unresolved(reason: String): JoinSearchResult {
            val basis = SearchBasis(
                problem.grid, problem.pieces.take(32).flatMap { it.turns }.frozenSet(),
                problem.edgeGuard.take(65 * 128).maxByOrNull { it.value } ?: Um(0),
                problem.pieceGap, Proof.INCOMPLETE, joinsTried, limit.nodes, limit.elapsedMillis(),
            )
            return JoinSearchResult(Verdict.Unresolved(basis, reason), intact)
        }
        return try {
            limit.poll()
            requireSolver(!hasPendingUncertainty, "Pending uncertainty prevents an exact solve")
            requireSolver(problem.repeat == PrintRepeat.None, "Print-aware join solving is unsupported")
            val baseline = kernel.decide(problem, limit, bandReferences)
            intact = baseline
            when (baseline) {
                is Verdict.Fits -> {
                    requireSolver(baseline.basis.proof == Proof.SAFE_LAYOUT, "Intact witness is not certified")
                    return JoinSearchResult(baseline, baseline)
                }
                is Verdict.NoFit -> requireSolver(baseline.basis.proof == Proof.NONE_ANYWHERE, "Missing intact proof")
                is Verdict.Tight -> return unresolved("Intact search is tight; join search not started")
                is Verdict.Unresolved -> return unresolved("Intact search: ${baseline.reason}")
                is Verdict.FitsWithJoin -> return unresolved("Unexpected joined result from intact search")
            }
            requireSolver(options.size <= JOIN_CANDIDATE_CAP, "Join candidate count exceeds cap")
            // Validate the approved set before searching so unresolved options cannot silently be skipped.
            val explicit = options.map { option ->
                limit.requireRemainingNodes()
                requireSolver(option.proposal.join in allowedJoins, "Join family is not approved for this order")
                prepareCentreBack(problem, option)
            }
            val sleeve = if (innerSleeve == null) {
                emptyList()
            } else {
                requireSolver(innerSleeveJoin in allowedJoins, "Inner-sleeve family is not approved for this order")
                prepareInnerSleeveSweep(problem, innerSleeve, JOIN_CANDIDATE_CAP - explicit.size, limit)
            }
            val side = if (underarm == null) {
                emptyList()
            } else {
                requireSolver(underarmJoin in allowedJoins, "Under-arm family is not approved for this order")
                prepareUnderarmPiecing(problem, underarm, JOIN_CANDIDATE_CAP - explicit.size - sleeve.size, limit)
            }
            for (replacement in explicit + sleeve + side) {
                limit.requireRemainingNodes()
                joinsTried++
                for (turn in replacement.turns.sortedBy { it.ordinal }) {
                    limit.requireRemainingNodes()
                    val joined = replacement.problemFor(turn)
                    when (val result = kernel.decide(joined, limit, bandReferences)) {
                        is Verdict.Fits -> {
                            val proposal = replacement.proposal
                            val halves = proposal.pieces.map { it.id }.toSet()
                            val placed = result.layout.placements.filter { it.pieceId in halves }
                            requireSolver(
                                result.basis.proof == Proof.SAFE_LAYOUT && placed.size == 2 &&
                                    placed.map { it.pieceId }.toSet() == halves && placed.all { it.turn == turn },
                                "Joined witness does not match the approved halves and common turn",
                            )
                            limit.poll()
                            val proof = result.basis.copy(joinsTried = joinsTried, millis = limit.elapsedMillis())
                            val fit = Verdict.FitsWithJoin(
                                result.layout, result.scheme, proposal, result.minClearance, proof,
                            )
                            return JoinSearchResult(fit, baseline)
                        }
                        is Verdict.NoFit -> {
                            requireSolver(result.basis.proof == Proof.NONE_ANYWHERE, "Missing join proof")
                        }
                        is Verdict.Tight -> return unresolved("Joined option is tight at the requested grid")
                        is Verdict.Unresolved -> return unresolved("Joined search: ${result.reason}")
                        is Verdict.FitsWithJoin -> return unresolved("Unexpected nested join")
                    }
                }
            }
            unresolved("No certified fit among the supplied options; the full join catalogue was not searched")
        } catch (refusal: Refusal) {
            unresolved(refusal.message ?: "Join search refused")
        } catch (failure: RuntimeException) {
            unresolved("Join search failed: ${failure.javaClass.simpleName}")
        }
    }
}
