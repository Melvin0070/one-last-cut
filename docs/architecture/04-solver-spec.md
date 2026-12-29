# Solver and planning (`core:solver`, `core:planning`)

Status: draft v1, 17 Dec 2026. Owner: V. Built from [R3](../research/R3-layout-solver.md), which holds the derivations, the prototype measurements and the library survey. Contracts are in [01-system-architecture.md](01-system-architecture.md); decisions 0008, 0009 and 0011 in the [decision log](../decisions/decision-log.md). Numbers marked † are starting values to be tuned on the test set. Phone timings are estimates until measured on the dev phone.

## 1. What this part promises

For one cloth record and one order it returns one of five answers, and it never returns the wrong one of the first two.

| Answer | Meaning | What it rests on |
|---|---|---|
| **FITS** | A layout exists and is safe to cut | A layout found on the cautious grid, then checked exactly on the real outlines with the guard band applied |
| **FITS WITH ONE JOIN** | As above, with one allowed join | The same, after the plain order failed |
| **TOO TIGHT** | No safe layout was found at this grid size, but one with less margin, or between grid points, may exist | A finished search on the cautious grid that found nothing, while the generous grid still finds a layout |
| **NO FIT** | No layout exists at any position, for the allowed turns and the stated guard | A finished search on the generous grid that found nothing. This is a proof, not a grid statement |
| **NOT DECIDED** | The search ran out of time or failed | Never reported as either of the two above |

"Cautious" and "generous" are the two rasterisations in section 3. TOO TIGHT is new since the Round 1 plan: R3 measured that on a blouse-like order the cautious 5 mm grid first fits at 700 mm of cloth length and the generous one at 615 mm, so an 85 mm band of cloth lengths would otherwise have been called NO FIT without proof. The band narrows with the grid size.

`core:solver` decides one problem. `core:planning` builds problems (variants, ways of folding, joins, relaxations) from drafted pieces and assembles the option board. Neither has an Android dependency.

## 2. The problem the solver sees

```kotlin
data class Problem(
    val cloth: PolygonUm,                    // outer boundary in the cloth frame: x along the grain (selvedge or border line), whole micrometres
    val holes: List<PolygonUm>,              // cut-outs already made
    val edgeGuard: List<Um>,                 // per boundary segment of cloth and holes: base guard + that segment's reading uncertainty
    val flaws: List<PolygonUm>,              // each grown by the base guard
    val bands: List<Band>,                   // border bands: polygon + which cloth edge it follows
    val repeat: PrintRepeat,                 // None | Regular(v1, v2?, phase) | Irregular
    val pieces: List<SolvePiece>,            // cut-line polygons; allowed turns; border edges; match links; pair and fold marks
    val pieceGap: Um,                        // clearance between two pieces, default 3 mm† (one chalk line), shop setting
    val grid: Um,                            // 5 mm; 10 mm in the first pass; 2.5 mm in the fine re-check
    val links: List<Link>,                   // same-turn, print-phase and rigid-group links between pieces
)
data class Budget(val millis: Long, val nodes: Long)        // default 3,000 ms†, 200,000 nodes†
```

`Problem` holds no pixels and nothing about folding. A fold is expressed by planning as a changed cloth polygon and changed pieces (section 7).

A photographed cloth is never an exact rectangle on the axes. When it is nearly one, planning squares it to the grain and gives the solver two problems, an inner rectangle that can prove FITS and an outer one that can prove NO FIT (decision 0027). The inner one also gives up the error of chalking its sides on the cloth (decision 0029).

Drafting hands over pieces with the grain along their own y axis; planning rotates each one so that its grain lies along the cloth's x before it enters a `Problem`, and a turn of 0° means the piece's downward direction points along cloth +x. The cloth frame is aligned to the grain before rasterising, so that a turn of 0° is on grain and turns of 90° and 180° are exact on the grid.

## 3. Two grids, one search

Cell size `h`. `outer(X)` is the set of cells that touch `X`; `inner(X)` the cells wholly inside `X`. `⊕ r` grows a shape by `r`, `⊖ r` shrinks it.

| | Cautious model C | Generous model O |
|---|---|---|
| Free cells | `inner(cloth shrunk by each segment's guard) − outer(flaws and holes grown by their guard)` | The same |
| Piece mask | `outer(piece ⊕ gap/2)` | `inner(piece ⊕ gap/2 ⊖ h/√2)` |
| Border and print rules | As stated | Widened by one cell and by `h/2` |
| A layout found means | The real pieces fit with the full guard (R3 4.2) | Nothing by itself |
| No layout found means | None on this grid | None at any position in the plane (R3 4.4) |

Both are searched by the same code. The four possible outcomes:

| C finds a layout | O finds a layout | Answer |
|---|---|---|
| yes | (not needed) | FITS, after exact verification |
| no | no | NO FIT, proven |
| no | yes | TOO TIGHT |
| either search unfinished | | NOT DECIDED, unless the other one alone settles it (C yes, or O no) |

**Cascade.** Cheap passes first, each able to end the decision: C at 10 mm (a fit is a real fit), O at 10 mm (a miss is a proof), C at 5 mm, O at 5 mm. C and O at the same grid run at the same time. A TOO TIGHT result starts a 2.5 mm pass of both in the background and the board row updates if it settles.

**Per-segment guard.** The cloth is shrunk by subtracting, for each boundary segment, that segment grown by its own guard, so a doubtful edge costs margin only along itself.

## 4. The search

Precomputed once per problem and grid (R3 3.3):

- `shape[i][t]`: the piece mask for piece `i` at turn `t`, as row runs.
- `F[i][t]`: the static anchors, a bitset of every cell where the piece lies wholly on free cells and meets its own rules (border band rows, motif phase). Computed by run-based erosion.
- `NFP[i,t,j,u]`: for each ordered pair, the bitset of offsets at which the two masks would overlap. `TOUCH_LEFT` and `TOUCH_DOWN` are the same mask shifted by one cell.

Bitsets are row-major `LongArray`s, four words per row at 5 mm. Domains for each search depth are preallocated; nothing is allocated inside the search.

```
dfs(depth, dom, placed, owed):
    count the node; over budget → NOT DECIDED
    all placed → verifyExact(placed) must pass, return FOUND
    i = unplaced piece with the fewest anchors left (ties: larger area)
    for each turn t, each anchor a in dom[i][t], bottom-left first:
        for each other unplaced j, turn u:  dom'[j][u] = dom[j][u] and not NFP[i,t,j,u] shifted by a
        apply the identical-piece order rule and the print links
        some piece has no anchor left → next anchor
        for each owed push (k, dir) and the two new ones for i (LEFT, DOWN):
            k already stopped in dir by the cloth, a rule or a placed piece → settled
            no unplaced piece can still stop it → next anchor
            else keep it owed
        dfs(depth + 1, dom', placed + (i,t,a), owed') == FOUND → return FOUND
    return FAIL
```

Three things make it finish in time.

1. **Fewest anchors first, with forward checking.** Pieces tied to the border have a thin strip of anchors and are placed first.
2. **Identical pieces are ordered.** Two sleeves from one draft may not swap.
3. **Pushed layouts only.** Any layout can be pushed left and down, one cell at a time, until every piece is stopped by the cloth edge, a flaw, a rule or another piece. So only such layouts need searching, and a branch is dropped as soon as some placed piece could still move and no unplaced piece could stop it. R3 3.6 gives the proof, including the non-convex case where the stopping piece is placed later. In the prototype this cut the nodes by 99 to 99.6 percent (125,409 to 487 on one case) and agreed with the plain search on 236 of 236 random cases.

Pieces joined by a print link move as one rigid group when pushed, so their phase is kept (R3 5.3).

The search is deterministic: same input, same answer, same first layout. It is cancellable, and any exception inside it is reported as NOT DECIDED.

## 5. Exact verification and tape snapping

Every layout passes this before anything is shown (FR-01). It shares no code with the rasteriser.

1. Each piece, grown by the guard of the nearest boundary, lies inside the cloth and clear of every flaw and hole.
2. Pieces grown by half the gap do not intersect one another.
3. Border edges lie inside their band at the stated depth; linked pieces are within the print tolerance; turns are in the allowed set.

All of it runs on whole-micrometre coordinates with integer polygon booleans and round-join offsets (Clipper2, Java port). A failure is a defect: the layout is discarded, the run log records it, and the answer becomes NOT DECIDED.

**Slack and centring.** With the others fixed, each piece is moved to the middle of its own free pocket (twice round), which raises the smallest clearance without moving any piece toward an obstacle (R3 4.5).

**Tape snapping.** Marking distances are spoken in eighths of an inch (or whole millimetres in centimetre mode), and a 5 mm grid position is not an eighth. So each piece's anchor is then moved to the nearest position whose distances from its two reference edges are whole eighths, inside its pocket, and the layout is verified again. If no such position passes, the piece keeps its place and its distances are spoken to the sixteenth. The layout that is spoken is therefore the layout that was verified.

`minClearance` is the smallest distance from any grown piece to an obstacle after these steps.

## 6. Rules

Every rule is a filter on a piece's anchors, computed once, or a link between two pieces applied during forward checking.

| Rule | Form | Notes |
|---|---|---|
| Grain and turns | Turn set per piece, default {0°, 180°} | 90° and 270° only where the order allows cross grain. One-way cloth: {0°} for all |
| Border edge | Anchor filter: the named edge lies in the band at the chosen depth, within the edge's own uncertainty up to 3 mm†, and that far clear of the band's edges (decision 0027) | Leaves a one-dimensional slide along the border |
| Flaws, holes, reserved areas | Blocked cells | A reserved strip (for a patti, say) is a blocked region |
| Print match | Link: anchor difference minus the drafted offset, modulo the repeat, within tolerance τ = 3 mm† (never below h/2) | Pairs and joined halves |
| Motif placement | Anchor filter on the repeat phase | US-409 |
| Pair, same turn | Link | Sleeves, joined halves |
| Irregular print | Print rules off, stated in the basis | |

## 7. Ways of folding (planning)

Decision 0009 as amended. The flat layout is the truth: every way of folding and cutting unfolds to a single-layer layout of whole pieces. So the answer in section 1 comes from the **flat** problem, and the fold schemes only decide how the tailor is told to cut.

| Scheme | Cloth given to the solver | Pieces given to the solver |
|---|---|---|
| `FLAT` | The cloth as read | Half-pieces unfolded about their fold edge; a pair as two mirrored pieces, linked to the same turn |
| `LENGTHWISE` | One side of a fold line parallel to the selvedge; free cells = cloth and its mirror image across the line | Half-pieces with the fold edge filtered onto the fold line; a pair as one piece |
| `GATE` | Two fold lines, each a quarter of the width in from a selvedge†; two folded regions meeting at the centre | As above, each fold piece on either fold |
| `STRIP_THEN_FOLD` | A strip across the width, of the depth being tried, folded in half; and the remainder, folded by `LENGTHWISE` or `GATE` | Sleeve pair in the strip; the rest in the remainder |

- Fold lines are placed on cell boundaries, tried in 5 mm steps over the allowed range, nearest the centre first. Strip depths are tried in 5 mm steps from the sleeve's cut height.
- A folded region adds a fold guard of 3 mm† for the layers slipping on each other.
- A flaw or hole under either layer blocks both, because free cells are the intersection of the cloth with its mirror image.
- Order of work: the flat cascade first. If it is NO FIT or TOO TIGHT no scheme is tried. If it fits, the schemes the shop allows are tried simplest first and the first that fits is shown, named on the board. If none fits, the flat layout is shown with whole-piece marking from a chalked centre line.
- A scheme that fails is reported as "does not fit with this fold", never as NO FIT.
- Soundness check, as a property test: every layout found under a scheme, unfolded, passes exact verification as a flat layout.

## 8. Joins (planning)

Decision 0011: an allow-list, one join per order, tried only when the plain order does not fit. Catalogue and allowances are in [05-pattern-drafting.md](05-pattern-drafting.md), section 7.

For each allowed join and each position of its split line at 10 mm steps, the panel is cut into two sub-pieces with the join allowance on both new edges, linked to the same turn and print phase, and the problem is solved again.

- Before any search: positions where either half alone has no anchor are dropped by binary search (the halves grow and shrink monotonically with the position), and a panel is skipped if the order fails even without it.
- Options run in parallel, most hidden first; the first that fits stops the rest.
- "No single join fits" is claimed only for the listed joins at 10 mm steps of the position, and the basis line says so.
- The answer for a join carries the same proof level as the model that produced it.

## 9. The option board (planning)

```kotlin
data class VariantResult(val variant: Variant, val verdict: Verdict)     // variant: sleeve length, border choice, join or none
```

The board holds the order as written, each variant the order allows (acceptable sleeve lengths, border placements, each allowed join) and, for a miss, the smallest relaxations.

- The order as written is solved first and shown as soon as it resolves. Variants follow in the order a tailor would offer them: shorter sleeve, other border placement, join.
- Each solve has its own budget; the board as a whole has 8 s†. What has not resolved by then shows as NOT DECIDED with a `Check again` action.
- Results are a `Flow<OptionBoard>`; rows fill in as they finish.
- Work is spread over four threads: C and O side by side, then variants, then join positions and fold lines. Everything is cancelled when the order changes.

**Ranking among layouts that fit.** After the first layout the search runs on for up to 300 ms† from each of the four corners and keeps the best by: fewest joins; simplest way of folding; smallest clearance at or above the target (guard + 5 mm†); largest reusable leftover rectangle; fewest distinct tape distances. This is the best of the layouts seen, not a proven best, and the board does not claim otherwise.

**Diagnostics for a miss** (R3 7.2), in this order until the budget ends:

1. Area: short by so many square inches, about so much length at this width.
2. One piece alone does not fit anywhere: its size against the largest clear rectangle.
3. The smallest set of pieces that cannot fit together, by removing pieces one at a time.
4. The smallest single change that fits, each by binary search because each is monotone: shorten the sleeve; narrow the side allowance to the shop's minimum; allow cross grain for a named piece; release the border rule; allow a join. The guard band is never offered as a change.

## 10. After a cut

The piece just cut becomes a hole: the union of its planned cut line, grown by the guard and a cutting allowance of 5 mm†, and the hole found in the new photo. If the new cloth record matches the plan within the guard, the remaining layout is verified again and kept; no search runs. A new flaw, a cut outside its line, or a changed shape starts a new search on what is left, with the pieces already cut removed from the order. A changed answer returns the order to the board and needs a new approval.

The studio keeps the plan after a cut outside its line when the piece is usable and every remaining piece is verified against the cloth as cut (decision 0032, proposed).

## 11. Contract changes this spec needs

Applied to [01-system-architecture.md](01-system-architecture.md) on 17 Dec 2026.

```kotlin
sealed interface Verdict {
    data class Fits(val layout: Layout, val scheme: FoldScheme, val minClearance: Um, val remnant: RectUm?, val basis: SearchBasis) : Verdict
    data class FitsWithJoin(val layout: Layout, val scheme: FoldScheme, val join: JoinProposal, val minClearance: Um, val basis: SearchBasis) : Verdict
    data class Tight(val basis: SearchBasis, val diagnostics: List<Shortfall>) : Verdict     // TOO TIGHT
    data class NoFit(val basis: SearchBasis, val diagnostics: List<Shortfall>) : Verdict     // proven
    data class Unresolved(val basis: SearchBasis, val reason: String) : Verdict              // NOT DECIDED
}
data class SearchBasis(val grid: Um, val turns: Set<Turn>, val guard: Um, val pieceGap: Um,
                       val proof: Proof,            // SAFE_LAYOUT | NONE_ON_GRID | NONE_ANYWHERE | INCOMPLETE
                       val joinsTried: Int, val nodes: Long, val millis: Long)   // nodes and millis are logged, not hashed
data class Layout(val placements: List<Placement>, val foldLines: List<LineUm>, val stripDepth: Um?)
data class Placement(val pieceId: PieceId, val turn: Turn, val mirrored: Boolean, val at: PointUm, val layers: Int)
```

## 12. Speed

From the R3 prototype's node counts and its arithmetic for a flagship core (50 to 90 µs per node in Kotlin, estimated, not measured):

| Case | Nodes | One core | Four cores |
|---|---|---|---|
| Fits | 6 to 50 | under 5 ms | |
| Typical miss | about 50 | under 5 ms | |
| Hard miss (90th percentile) | 3,200 | 0.2 to 0.3 s | about 0.1 s |
| Just below the threshold | 21,600 | 1.1 to 1.9 s | 0.4 to 0.7 s |
| Beyond budget | 100,000 and more | NOT DECIDED at 3 s | |

Preparation (masks and anchors) is under 50 ms. Memory is about 1.2 MB. The GPU is not used: a node is microseconds of dependent work and a dispatch costs more. The bit operations sit behind one interface (`BitKernel`) so a native version can replace them if the dev phone measures much slower than this table. The first task on the dev phone is to time the threshold walk.

## 13. Tests

| Kind | What |
|---|---|
| Reference searches | Plain depth-first search with no pruning at 10 to 20 mm; a coordinate-set enumerator for two or three pieces that shares no bit code; a CP-SAT model on the laptop (R3 9.5); Shapely as a second exact checker |
| Soundness | Every FITS passes exact verification |
| C and O agree | C fits implies O fits; O misses implies C misses |
| Monotone | More cloth, fewer flaws, a smaller piece, more turns or a wider tolerance never turn a fit into a miss |
| Mirror | Mirroring cloth, pieces and rules gives the same answer (catches direction errors in the push rule) |
| Differential | The production search equals each reference wherever the reference finishes |
| Honest timeout | A tiny budget, or an exception thrown inside the search, gives NOT DECIDED |
| Deterministic | Same input, same answer and same first layout |
| Planted | Problems built from a known layout must fit |
| Join complete | If no join fits, each listed join and position fails when solved directly |
| Fold sound | Section 7 |
| Tape snapping | Every spoken distance is a whole eighth (or sixteenth where stated) and the snapped layout passes verification |
| Fixtures | The 20 real-cloth cases as JSON; the R3 threshold walk (1100 mm wide, 675 to 700 mm); size M on 0.8 m by 44 in, which must fail `LENGTHWISE` and fit `STRIP_THEN_FOLD` (decision 0009; hand arithmetic until this fixture runs) |
| Speed gate | 50 fixed problems timed on the dev phone; the build fails if the 95th percentile passes 3 s or any answer changes |

The generator samples measurements in R4's ranges, drafts with the app's own code, and sets the cloth length within 60 mm of the fit threshold, where the hard cases are.

## 14. Build order

| Step | Work | Tickets |
|---|---|---|
| 1 | Bit kernel, outer and inner rasterisers, static anchors, overlap masks, each tested against cell-by-cell loops | T-202 |
| 2 | Search with ordering, forward checking, identical-piece rule, push rule, budget; node counts compared with the R3 prototype on the same problems | T-202, T-207 |
| 3 | Exact verifier, the C and O cascade, TOO TIGHT, tape snapping | T-202, T-212 |
| 4 | Rules: border, turns, flaws, per-segment guard, then print links | T-203, T-204 |
| 5 | Planning: flat first, then fold schemes | T-205 |
| 6 | Joins | T-206 |
| 7 | Ranking, diagnostics, relaxations, option board | T-208, T-209 |
| 8 | Generator and property tests, running from step 2 onward | T-201, WS8 |

## 15. Open items

| # | Item | Closed by |
|---|---|---|
| 1 | Gap between pieces: 3 mm, or a shared cut line (0) as some tailors may cut | Interviews; it moves the threshold |
| 2 | Width of the TOO TIGHT band on real orders, and whether the 2.5 mm pass settles most of it | The 20 cases |
| 3 | Kotlin cost per node on the dev phone against the estimate | First timing run |
| 4 | Gate fold line position (a quarter in from each selvedge, or wherever the tailor folds) | Interviews |
| 5 | Fold slip guard of 3 mm | A folded test cloth |
| 6 | Whether the leftover rectangle should rank above extra clearance for boutiques that reuse offcuts | Interviews |
| 7 | Clipper2's original repository is archived and the Java port is third-party: pin the version and keep the source in the repository | Repository creation |
