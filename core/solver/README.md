# Flat bit kernel (T-202 / T-203)

`BitLayoutSolver` implements `LayoutSolver` for one grid, with explicit allowed quarter turns in the grain-aligned cloth frame, ordered nonnegative per-segment boundary guards, holes and already-grown flaws. The print repeat is descriptive in this subset: constraints would be carried by links, which are refused. Fold marks and twins are refused. Border rules have the restricted reference-side support below. Multi-grid scheduling, links, ranking and marking are not included. Coordinates and distances in preparation are bounded to the geometry validator's ±100 m range. Polygon complexity, lattice windows, static anchors and collision cache have explicit caps. The node budget spans both passes and time/cancellation is polled during preparation and search. A refused, interrupted or failed pass is `Unresolved`, not exhaustion.

## Cautious and generous geometry

C uses T-104 closed-cell masks. Unary containment uses only the raw cut line's outer cells. Pair collisions use the outer cells of the gap/2 neighbourhood, including half-micrometre radii. Consequently C can miss equality or close fits. Before returning `Fits`, the solver checks the transformed cut lines independently using T-103 containment and exact Euclidean distance to each guarded outer or hole segment, separation from already-grown flaws, and pair separation. Verification failure is `Unresolved`. Reported residual clearance is a conservative lower bound (raw minimum less the maximum required guard/gap, clamped to zero). Remnant is not computed here.

The R3 generous proof puts the gap-grown piece inside guarded cloth. That implication does not hold: `pieceGap` is a pair constraint, even when there is only one piece and its raw cut line fits exactly. Instead O uses the following relaxation:

1. An O free cell is a **closed** cell exactly covered by cloth with the minimum boundary guard and admissible against holes and grown flaws, with equality allowed. This uniform minimum only relaxes the ordered segment guards. O also omits border rules rather than imposing an unproven snap tolerance. In particular, it does not use C's strict zero-guard boundary handling.
2. Let `h` be the grid step and `s = ceil(h/2)` in µm. For each turn, retain a local cell only if the whole cell expanded by `s` along both axes is inside the **raw** rotated piece. The same core is used for O pair collisions. This omits positive pair gap in O only.
3. Any feasible continuous translation `t` can be snapped componentwise to `t'` on the origin-zero lattice with `|t' - t|∞ ≤ h/2 ≤ s`, including odd `h`. Each retained cell translated by `t'` is therefore covered by the original piece at `t`. It is a free cell: containment and boundary-clearance lower bounds are inherited by subsets. Two such translated masks cannot occupy a common cell, since the cell has positive area and the actual pieces' interiors cannot overlap. Neither assertion needs gap-grown material in the cloth.
4. For each axis, raw containment bounds `t` between `cloth.min - piece.min` and `cloth.max - piece.max`. Expand both ends by `s`, then enumerate the lattice points in that finite interval. This includes `t'` even if the core is empty and supplies a bounded domain for push normalization. A cap refusal is not a miss.

Thus every feasible continuous placement produces an O witness, but an O witness does not establish a fit. Exhaustion of O proves `NoFit` for this subset. Exhaustion of C with an O witness yields `Tight`; it is a statement about the cautious raster, not a miss in the exact geometric grid model.

## Border reference subset

The hem segment must be on the cut-line boundary. Its transformed segment must lie wholly inside or on the named band polygon, at exactly the specified perpendicular inward distance from the reference segment, in whole micrometres. This is a static anchor condition in C and the exact-grid test mode, and is checked again on the final witness. An absent on-grid hem cannot by itself prove `NoFit`.

`ClothEdgeId` is opaque. The two-argument `LayoutSolver.decide` still requires a referenced band to share a positive-length boundary with exactly one outer cloth segment. Zero candidates or multiple candidates yield `Unresolved`.

Call `BitLayoutSolver.decide(problem, budget, bandReferences)` to supply an intentional choice for a corner band. Each `BandReferenceSegment` binds an ID used by a piece border rule to the exact endpoints of one full outer-ring segment. Endpoint order is immaterial because the ring's winding determines inward. The chosen segment must share a positive-length boundary with the band, and the entire band must lie within its inward perpendicular strip. Duplicate, unused or invalid bindings yield `Unresolved` without falling back to a different segment. Unbound bands still use the legacy unique-overlap rule. No convention is inferred from the ID string or vertex index. Both entry points use the same witness checks and generous relaxation.

## Search and normalization

Turns and anchors are collected in turn/y/x order. Domains are packed candidate bits with preallocated buffers at each depth. Pair offsets are packed masks, cached on first use: two runs on matching rows collide over the inclusive interval `[a.first - b.last, a.last - b.first]` at their relative y. DFS picks the smallest live domain (ties by larger raw area, then input index), clears collisions from the other domains and refuses a branch on an empty domain. Cautious and generous forward checking use contiguous x spans at a fixed turn and y. Each span clips to the relevant collision-mask row and clears matching candidate bits a word at a time, including unaligned word slices. Coordinate gaps split spans rather than padding the packed domain. Exact-grid forward checking and push blocker checks remain scalar. Only pieces with equal cut lines, turn sets, and border rules are exchangeable. Sorting their anchors by input ID order, including ties, preserves at least one representative.

Pushing any physically feasible grid layout one cell toward negative x or y strictly decreases the sum of anchor coordinates. The domains are finite, so a layout eventually has each such move blocked. Equivalent pieces can then be relabelled in anchor order without changing physical blockers. At each partial layout, a move is considered stopped if its target is absent from the **static** domain, if a placed piece blocks it, or if any surviving unplaced candidate could block it later. Only absence of all three prunes, because domains only shrink below the branch. The option to disable push pruning is used to check search equivalence. Push changes traversal, not verdict semantics on completed passes.

## Evidence

```sh
. scripts/java-home.sh
OLC_SOLVER_ORACLE_PYTHON=/absolute/path/to/venv/bin/python ./gradlew :core:solver:test --rerun
```

Install the existing `tools/oracle/requirements.txt` in that environment. The 1,000 seeded cases always compare the exact finite-grid kernel to independent coordinate enumeration and compare push enabled/disabled, including on C/O. With the interpreter set they also cross-check the same exact-grid cases against the live Shapely 2.2.0 repository oracle. A cautious fit may not disagree with an exact-grid miss; a generous miss may not disagree with an exact-grid fit. The reverse directions are deliberately not required. Separate hand-derived cases cover off-grid witnesses and raw cloth at positive guard equality with an otherwise irrelevant pair gap.

R3 documents aggregate and threshold node counts, but supplies neither a runnable prototype nor enough per-case geometry and configuration to make an exact replay. No R3 node-count match or Round 1 evidence is claimed. Field evidence is separate from ticket #13's implementation closure. Word-wise forward checking is separately checked against direct translated-cell overlap, including sparse spans, negative offsets, turns, word seams and tail bits. The R3 phone performance numbers are not asserted here.
