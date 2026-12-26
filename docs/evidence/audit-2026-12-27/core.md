# Core audit: model, geometry, solver, planning, drafting, oracle

Checkout `main` at d59b147. Read-only; nothing in the repo was changed.
Paths are short: `solver/X.kt` = `core/solver/src/main/kotlin/com/onelastcut/core/solver/X.kt`, and likewise for the others.

**Evidence labels.** [ran] = reproduced with a throwaway harness in `scratchpad/harness` (H.kt, H2.kt) against the jars already in `core/*/build/libs` (no core main source is newer than the planning jar). [read] = traced in source. [unverified] = suspicion.
**Not done.** No Gradle tests were run. No phone timing. Not read, or only partly: vendored Clipper2, TemplateLoader/ExpressionParser, most test bodies, model payload/event types.

## Judgement: keep the kernel, repair and generalise the layer above it. Do not rewrite.

The exact verifier, bitset search, verdict discipline, geometry predicates and template engine are worth keeping. What is missing is the product: most of the spec exists as strict, mutually incompatible special cases that no screen calls. The live order path is a third, hand-written planner.

## P0: none found

I looked for a false FITS, and a NO FIT from an unfinished search, and found neither by reading or in the cases I ran.
- Every witness is rechecked with exact BigInteger predicates on the raw cut lines (`solver/BitLayoutSolver.kt:310-357`). A failure becomes Unresolved.
- NO FIT needs a completed generous search and a final limit poll (`:86-98`). Timeouts, caps, cancellation and exceptions become Unresolved.
- No reachable um overflow found: inputs are capped at 1e8 um and larger products use BigInteger. Exception: near-parallel huge vectors in MotifRule [unverified].

**Trap that would create a P0 next week.** `app/.../LivePlanning.kt:99-110` and `planning/RestrictedFlatBlouse.kt:29-34` search sleeves at turn 0 only. A solver `NoFit` from those problems covers only that restricted problem, not the order. Today both paths hide it as "undecided", so nothing false is shown. Do not simply pass `NoFit` through: first give the sleeves their full turns with `pairOf` set (the kernel supports it, `solver/PrintLinks.kt:48-50`).

## P1: missing or unusable against the spec

1. **Negative verdicts never reach the user on real paths.** [read]
   - `planning/RestrictedFlatOptionPlanner.kt:235-253` turns NoFit and Tight into Unresolved; relaxations are always empty (`:172`).
   - `LivePlanning.kt:75-77` maps everything except a fit to "Undecided".
   - Kernel ability [ran]: size M blouse on 500 x 1120 mm gives NoFit in 0.63 s (10 mm grid), 700 x 1120 gives Tight, 800 x 1120 gives Fits. These runs use the turn-0 sleeve restriction above.
2. **Three disconnected planners.** [read] `RestrictedFlatOptionPlanner` (board, bundled straight panels), `LivePlanning` (typed length x width, plain rectangle, exactly 4 pieces, 10 mm grid, no holes, flaws, borders, joins or folds), and `planFlatFirstFold` (called only by `SyntheticSample`). No caller in app main: `IntactFirstJoinSolver`, `adviseYardage`, `rankFlat`, `diagnoseFlat`, `decideWithMotifs`, `replayLengthwiseTape`. `searchPhysicalFold` is reached only through `planFlatFirstFold`.
3. **The board planner refuses most must-haves** [read] (`RestrictedFlatOptionPlanner.kt:180-197`): folds, joins, borders, box mode, optional pieces, blouse nudges, already-cut pieces. So there is no re-plan after a cut.
4. **Photographed cloth will normally be refused.** [read] `planning/RestrictedFlatStock.kt:45-54, 88-97` and `drafting/FlatGuidanceBuilder.kt` need rotation of exactly 0/90/180/270, whole-um translation, a vertex exactly at (0,0) and both neighbours exactly on the axes. There is no squaring step in core.
5. **65,536-cell cap refuses realistic cloth on finer grids** (`solver/BitLayoutSolver.kt:375`, `RasterDomains.kt:31-39`). [ran] On 1120 mm wide cloth: 1500 mm at 5 mm, and 1000 mm at 2.5 mm, both return "Grid window cap" at once. By arithmetic, limits are about 1.46 m at 5 mm and 0.365 m at 2.5 mm. `adviseYardage` at 5 mm with longest = 2000 mm fails immediately because it solves the longest first; at 10 mm it answers 730.2 mm.
6. **Borders need micrometre equality** (`solver/RuleGeometry.kt:94-101`). [ran] One 200 mm square, 20 mm depth, 5 mm grid: straight edge on the lattice gives Fits; the same edge moved 1 mm gives Tight; a 0.1 mm slant over 600 mm is refused ("does not span the band"). The generous search drops border rules, so a border can never prove NO FIT. Needs a tolerance and anchors snapped to the border.
7. **Joins do not cover the real garment.** [read] Only exact 4-vertex rectangles (`solver/PreparedJoin.kt:106-112`); starts only after a proven NO FIT (`IntactFirstJoinSolver.kt:61`), so TOO TIGHT orders never try a join; one Tight option ends the sweep (`:110`); under-arm is one side only. The plain-darted template has no `joins`, so the drafter rejects them (`drafting/TemplateDrafter.kt:113`).
8. **Folds only work on an exact axis-aligned rectangle** [read] (`planning/PhysicalFoldSearch.kt:215-236`) with rectilinear holes and flaws (`LengthwiseFoldCheck.kt:121-122`) and even/divisible-by-4 um widths. `Layout.foldLines` is never filled and the board's scheme is always FLAT.
9. **No marking guidance for the real blouse.** [read] `FlatGuidanceBuilder` and `VerifiedFlatMarking.kt:121-131, 179` accept straight-edged flat pieces only; curves, folds, pairs and joins are refused.
10. **Ranking is not usable as specified.** [read] Clearance is reduced by max(guard, gap) (`BitLayoutSolver.kt:352-356`), so neighbours at the 3 mm gap score 0 under a 10 mm guard. If no layout is adequate, `planning/LayoutRanking.kt:43-55` ignores clearance and picks by remnant. Only two candidate layouts are produced.
11. **Drafting self-checks from 05 section 5.2 are missing.** [searched TemplateDrafter; no implementation found] Closed-form bounding box, equal shoulder seams, cap versus armhole length, armhole versus AH. `AH` is accepted as input but no drafted armhole is compared with it.
12. **Spec section 5 finishing is missing.** [searched solver, planning, drafting] No slack centring and no sixteenth-inch fallback (the enum value exists; nothing in core produces it).

## P2: quality

- **Print tolerance widened silently.** [ran] With a 3 mm tolerance on a 10 mm grid, layouts 4 mm and 5 mm out of phase return Fits. `PrintLinks.kt:69` raises tolerance to half a cell, in the final verifier too. The spec allows this ("never below h/2") but the verdict does not say so. Print matching should use a 5 mm grid or report the effective tolerance.
- **Weak impossibility proofs.** [ran] Two 100 mm squares, guard 5, gap 3, cloth 211 x 112 mm: 213 mm is needed, answer is Tight. The generous model drops the piece gap. Honest but vague.
- `RigidGroup` links refused (`PrintLinks.kt:57`); `BoundedGridCascade.kt:151-164` refuses links, repeats and pairs. A print repeat without links is ignored by the solver.
- Motif lattice is not reduced (`MotifRule.kt:41-62`), so skewed bases may miss valid positions [unverified].
- `solver/README` is stale: it says links, twins and under-arm piecing are unsupported.
- The comment in `RestrictedFlatBlouse.kt:29` ("solver cannot enforce a same-turn link") is stale and costs lost fits.

### Tests
- Good: no disabled or ignored tests found; the solver differential test compares against exact enumeration and Shapely; cancellation and budget races are covered.
- `DifferentialTest.kt:103` fixes `SEED = 202`, so the nightly repeats the same cases. Coordinates are toy-sized (3-48 um pieces), with uniform guards and no borders, links or folds.
- Geometry's Shapely tests return silently when the env var is unset (`ExactPredicatesTest.kt:114`, `PolygonOffsetTest.kt:88`), and the nightly does not run them.
- `testdata/paper` holds only a README; `PaperNoFitRelaxationTest` says it is a synthetic analogue. The T-201 round-1 replay is still open per `tools/oracle/README`.
- No monotonicity or mirror property test, and no real-scale blouse threshold test, was found by name. The blouse board test uses a 50 mm grid.
- Nightly workflow: the last 7 runs passed; the 20 December run failed after 8 s (cause not checked).

### Performance (laptop JVM, one or two runs each; phone not measured)

| Size M blouse, 1120 mm wide | 10 mm grid | 5 mm grid |
|---|---|---|
| 500 mm, NoFit | 0.63 s | 2.6 s |
| 700 mm, Tight | 0.63 s | 3.0 s |
| 800 mm, Fits | 0.13 s | 0.42 s |
| Yardage search to 1400 mm | 3.2 s | 15.5 s |

Few nodes are searched (98 to 1485), so most time is probably mask building with per-cell BigInteger predicates and `cloth.boundary()` rebuilt per cell (`RasterDomains.kt:80-127`) [not profiled]. Fix that before raising the cap. The cautious search runs first by default, so a hard one can use the budget the NO FIT proof needs.

### Design
- `tools/check_module_graph.py` passes: 12 modules follow the graph.
- `LivePlanning` puts planning and a second verifier in the app module.
- Three budget types, several coordinate-limit constants, duplicate freeze/snapshot helpers and several Mm-to-Um converters with different tolerances.
- Side-channel inputs live outside `core/model` (`BandReferenceSegment`, `MotifRule`), and `OptionBoard` does not carry the exact problem that guidance must rebuild.

## Suggested order
1. One planner, used by the app: full sleeve turns with `pairOf`, then pass NoFit/Tight and diagnostics through. Delete `LivePlanning`'s copy.
2. Cloth normalisation: square to the reference edge with a rigid transform and charge any straightening error to the edge guard. Needs a decision record.
3. Faster mask building, then raise the cell cap; add real-scale blouse fixtures and a rotating, logged seed.
4. Border tolerance and border-snapped anchors.
5. Marking guidance for curved and folded pieces.
6. Joins on real outlines and after Tight; then folds on non-rectangular cloth.
7. Ranking, centring and drafting self-checks.
