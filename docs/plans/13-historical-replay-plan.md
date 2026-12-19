# Historical solver replay: what is missing and what can stand in (#143)

Status: proposal for Sriman. Nothing here is historical evidence, and no historical replay has been run.

## 1. What #143 asks for, and what exists

| Check | Needs | In the repository today |
|---|---|---|
| Round 1 replay | The 122 original cases with per-case verdicts, or the original generator, version, seed, configuration and answer key | Only the totals (4 intact, 10 join, 108 grid misses), recorded in the work breakdown and #12. No inputs, no per-case key, no generator. `tools/oracle` can run `replay --round1` once a corpus exists. |
| R3 node-count comparison | The Python prototype (`05_Experiments/check_cut.py`, `05_Experiments/explore_cut.py`, cited in R3), its per-case inputs and its search configuration (grid, masks, ordering, pruning, stopping) | Only the summary tables in `docs/research/R3-layout-solver.md` section 9.2 (for example: 18 flawed no-fit instances, median 52 and max 10,240 nodes; threshold walk 675 to 700 mm). The prototype files and instances are not in this repository. |
| Threshold walk inputs for #23 | The original walk instances | Only the six widths and node counts in R3 section 9.2. |

These source files sit outside this repository (the `05_Experiments/` and `01_Decision/` folders cited in R3). Unless someone recovers them, the historical checks cannot run as written.

## 2. Evidence the solver already has (none of it is historical)

1. **Oracle differential, every build.** `core/solver/.../DifferentialTest.kt` generates problems from fixed seed 202 and compares the Kotlin solver with coordinate enumeration and, when configured, the live Python and Shapely oracle (`tools/oracle`, #110 and #142).
2. **Nightly oracle run.** `.github/workflows/solver-oracle-nightly.yml` runs the same differential with `OLC_SOLVER_ORACLE_CASES=10000` against the live oracle. The run must log `compared=10000 live=10000` to pass.
3. **Hand-derived unit and regression cases** in `core:solver` and `core:planning`: soundness guards (NO FIT only with `NONE_ANYWHERE`, budget exhaustion is `Unresolved`), joins (centre-back, inner-sleeve, under-arm in #237), and the authored guard and flaw regressions (#171).
4. **Paper-key tooling without data.** `tools/paper` preflight and replay validate a 20-case, two-guard P6 bundle and run oracle diagnostics on it. `testdata/paper/README.md` states that no executed P6 corpus is checked in.

What these do not show: that the Kotlin solver reproduces the Round 1 verdicts or the R3 node counts, or how it performs on a phone.

## 3. Proposed replacement criteria (each needs Sriman's explicit approval)

- **A. Round 1.** Mark it "not recoverable". Point to the seeded differential (seed 202) and the nightly 10,000-case live-oracle run as the correctness evidence. Do not present them as Round 1.
- **B. R3 node counts.** Drop the per-case match. Record the Kotlin solver's node counts on newly authored instances in the same families as R3 section 9.2, labelled as new measurements with their own configuration. Never compare them against the R3 numbers as if they were the same instances.
- **C. #23 threshold walk.** Author a new walk at the documented widths (675 to 700 mm at 1100 mm wide), labelled as new, and log the actual node counts.
- **D. Paper key (#81).** It stays open until the executed P6 cases exist. Then wire `tools/paper` replay and an L4 JVM regression into CI as `testdata/paper/README.md` describes.

If the original files turn up, they replace A to C and the checks in #143 run as written.

## 4. What this document does not do

It does not fabricate cases, verdicts or node counts. It does not tick any box in #143, and it closes nothing.
