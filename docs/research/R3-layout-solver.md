# R3: Layout decision engine (algorithms and libraries)

Researcher role: algorithms. Written 17 Dec 2026. Inputs read: `01_Decision/Round2_Build_Plan.md`, `notes/round1-score-sceptic.md`, `05_Experiments/check_cut.py`, `05_Experiments/explore_cut.py`, and the joins and folding sections of `docs/research/R4-tailoring-domain.md`.

Evidence tags: **[page read]** I opened the page or the repository file (GitHub pages were read through the `gh` API). **[snippet]** search-result summary only. **[memory, unverified]** from training data, not checked today. **[measured]** I ran it myself in a throwaway Python experiment (scripts in `/private/tmp/claude-501/s/340414835593/scratchpad/r3/`, Apple M5 laptop, CPython, no numpy). Every phone runtime number is an **estimate** with the arithmetic shown.

Browser note: Aside is not installed, so `browse` ran on gstack's headless fallback (`$B`) in its own tab (one arXiv page). Every GitHub fact came from `gh api`. Two web searches were used for literature. No files were downloaded.

---

## 1. Summary and recommendation

**Build our own exact grid solver in pure Kotlin. Do not adopt a nesting library.** Every open-source nester (sparrow, jagua-rs, SVGnest, Deepnest, libnest2d, PackingSolver) is built to minimise material on large instances and returns its best attempt. None of them can prove that a layout does not exist. We need that proof ("no fit"), and our instance is tiny: 4 to 7 pieces on a grid of about 220 x 200 cells. The closest published work is the Dotted-Board model and its 2025 exact branch-and-bound-and-prune solver. Those also restrict pieces to grid points and prune by forward checking, which is the same family as what is specified here.

**The algorithm** (section 3):
1. Rasterise the cloth and the pieces conservatively at 5 mm. Fixed rotations only.
2. For each piece and rotation, compute a bitset of anchors where the piece fits the cloth by itself.
3. For each pair of pieces, compute a discrete no-fit mask: the offsets at which they would overlap.
4. Run a depth-first search. At each step place the piece with the fewest remaining anchors, then forward-check every other piece.
5. Break symmetry between identical pieces.
6. **Most important:** prune with a left-down normalisation rule. Any feasible layout can be pushed left and down, one cell at a time, until no piece moves. So the search only needs layouts in which every piece is blocked on its left and below, by the cloth edge, a flaw, a constraint or another piece. If a placed piece is not yet blocked, some unplaced piece must still be able to block it. Otherwise that branch is cut.

**Measured effect of rule 6** [measured, blouse-like instance at 5 mm, five pieces: back, two front halves, two sleeves with their hems on the border]:

| Cloth (mm) | Answer | Plain DFS nodes | DFS + normalisation nodes |
|---|---|---|---|
| 1100 x 650 | no fit | 125,409 | 487 |
| 950 x 700 | no fit | 194,192 | 1,540 |
| 900 x 700 | no fit | 47,029 | 388 |
| 1100 x 600 | no fit | 18,256 | 117 |
| 1100 x 700 | fits | 6 | 6 |

The two searches gave the same verdict on **236 of 236** random instances, 33 of them fits. Plain DFS ran out of its node budget on another 11, so those were not compared. Instances just below the fit threshold are the hard tail: 1100 x 695 needed 21,616 nodes, and one 1070 x 750 cloth did not finish within 20,000 nodes. On a phone that is about 1 to 2 s in Kotlin (section 10 has the arithmetic), so a time budget that returns UNRESOLVED stays mandatory.

**Soundness, and the one new idea worth claiming** (section 4). Run the same search on two rasterisations:
- **Conservative (C):** pieces outer-rasterised and grown by the guard band. A C fit is a fit in the real, continuous world.
- **Optimistic (O):** pieces inner-rasterised and shrunk by the half-cell snap distance. O is a true relaxation, so an O no-fit proves no layout exists at any continuous translation, for the stated rotations and guard band.

Between the two lies a borderline band. At 5 mm on our test instance it is wide [measured]: C first fits at 700 mm of cloth length and O at 615 mm. So "no fit at 5 mm" alone only says no layout exists on the grid. The product should give three honest answers: **FITS**, **NO FIT (proven)**, and **TIGHT: no safe layout found at 5 mm**. TIGHT offers the join or a 2.5 mm re-check.

**Everything else uses the same machinery:**
- **Constraints** become filters on anchors (grain, nap, border edge, print motif position) or two-piece filters (print repeat across a seam).
- **The join** (section 6) enumerates the allowed split lines at 10 mm steps and reruns the solver. A static monotonicity test removes impossible split positions before any search.
- **Folded cloth** (section 8) is the same solver on a different free mask (cloth AND its mirror image), with pieces cut on the fold. R4 says tailors usually cut blouses folded, so this should not stay out of scope for long.
- **Diagnostics for NO FIT** (section 7): a smallest set of pieces that conflict, plus a binary search on the single relaxation that would make it fit (shorter sleeve, a join, a 90° turn).

**Libraries:** Clipper2 Java port (BSL-1.0) for polygon offsets, booleans and join clipping. Everything else is about 1,500 lines of our own Kotlin. OR-Tools CP-SAT and shapely run only on desktop, as independent test oracles. Defer Rust/JNI, GPU, jagua-rs and sparrow.

**Surprises:**
1. The original Clipper2 repository is archived. Development moved to `PolyClipping/Clipper2` (v3.0.0 released 2 Dec 2026), which will be C++ only, so the Java port is now a third-party fork.
2. Normalisation cuts the nodes by 99 to 99.6 percent. The whole plan rests on it.
3. The C to O gap at 5 mm is about 85 mm of cloth length, much bigger than intuition says.

---

## 2. Library landscape

GitHub metadata comes from `gh api repos/...` on 17 Dec 2026 [page read]. "Android path" is my engineering judgement unless tagged otherwise.

| Library | What it is | Licence | Language | Status (last push / release) | Android path | Guarantee | Use for us |
|---|---|---|---|---|---|---|---|
| **jagua-rs** (JeroenGar/jagua-rs) | Collision-detection engine for 2D irregular cutting and packing. Supports holes and "inferior quality zones" in containers, minimum separation, reflections, WASM [page read, README]. Paper in INFORMS J. Computing, doi 10.1287/ijoc.2024.1025 | MPL-2.0 (file-level copyleft) | Rust | push 15 Dec 2026, v2.0.0 7 Nov 2026 | cargo-ndk plus JNI or UniFFI. No official Android binding found | None. Answers "does this placement collide?". The bundled `lbf` optimiser is marked "should not be used ... for any real-world use case" [page read] | Not needed. Our grid bitset test does the same job, exactly, for our sizes. Revisit if we move to continuous placement |
| **sparrow** (JeroenGar/sparrow) | "State-of-the-art nesting heuristic for 2D irregular strip packing" built on jagua-rs. arXiv 2509.13329 [page read, README] | MIT | Rust (>= 1.90) | push 17 Dec 2026, v0.3.0 1 Oct 2026 | As jagua-rs | Heuristic. Minimises strip length; cannot prove infeasibility | No. Wrong objective (strip length, not "fits this fixed remnant") and no proof |
| **SVGnest** (Jack000/SVGnest) | Browser nester: genetic algorithm over order and rotation, placement via no-fit polygons [memory, unverified for method] | MIT | JavaScript | push 1 Feb 2024 | WebView only | Heuristic | No |
| **Deepnest** (Jack000/Deepnest) | Desktop fork of SVGnest with line merging [memory, unverified] | GitHub detects no licence | JS / Electron, C++ addon | push 7 Jul 2020 (stale) | No | Heuristic | No |
| **deepnest-next** | Maintained community fork | MIT (LICENSE file) [page read] | JS / Electron | push 22 Nov 2026, v1.5.6 19 May 2025 | No | Heuristic | No |
| **libnest2d** (tamasmeszaros/libnest2d) | Header-only C++ nesting library. Depends on Clipper (v1) and NLopt [page read, README]. Used by Cura's arrange [memory, unverified] | LGPL-3.0 | C++ | push 3 May 2024 | NDK build possible. LGPL plus static linking in an APK is awkward | Heuristic (first-fit / bottom-left with NFP plus NLopt) | No |
| **PackingSolver** (fontanf/packingsolver) | Broad cutting and packing solver. Its "irregular" mode supports defects, holes, mirroring, spacing, discrete rotations, and a **Feasibility** objective [page read, README] | MIT | C++ (plus Python and web) | push 17 Dec 2026, release tag "latest" 28 Jul 2026 | NDK build of a large C++ tree, not attempted | Tree-search heuristics. I found no claim that it proves infeasibility [memory, unverified] | Good **desktop** cross-check for FITS answers in the test harness. Not on device |
| **OR-Tools CP-SAT** (google/or-tools) | CP / SAT solver | Apache-2.0 | C++ with Java and Python | push 17 Dec 2026, v9.15 12 Jan 2026 | No official Android artifact. Maven lists `ortools-linux-aarch64`, not Android [snippet]. A WASM proof of concept exists [snippet]. An NDK build means cross-compiling abseil and protobuf | **Complete** (proves infeasibility) | Desktop oracle only (section 10.4) |
| **Clipper2** (AngusJohnson/Clipper2) | Polygon booleans and offsets | BSL-1.0 | C++, C#, Delphi | **Archived.** README says development moved to `PolyClipping/Clipper2` and "Clipper will ... become a C++ only library" [page read] | n/a | Exact integer booleans | Use the Java port below |
| **PolyClipping/Clipper2** | New upstream (maintainer Seth Hillbrand) | BSL-1.0 | C++ | push 14 Dec 2026, v3.0.0 2 Dec 2026 [page read] | NDK (small, header-heavy C++) | Exact | Only if we go native |
| **Clipper2-java** (micycle1/Clipper2-java) | Java port of Clipper2 | BSL-1.0 | Java | push and release 2.0.1b, 4 Aug 2026 [page read] | **Pure JVM, works on Android** [memory, unverified on ART] | Exact (64-bit integer coordinates) | **Recommended**: seam-allowance offset, guard-band offset, join clipping, verification booleans |
| **JTS** (locationtech/jts) | Full computational-geometry suite (distance, buffer, predicates) | EPL-2.0 / EDL-1.0 dual (EDL is BSD-style) [page read, licence files] | Java | push 10 Dec 2026, last release 1.20.0 30 Aug 2024 | Pure JVM | Robust predicates | Alternative to Clipper2-java if we want `DistanceOp`. Larger. Second choice |
| **Dotted-Board model** (Toledo et al., IJPE 145(2), 2013) | MIP with binary variables per piece type per grid dot | academic | n/a | n/a | n/a | Exact at grid resolution; solved instances of 16 to 56 pieces [snippet] | Closest formal ancestor of our model |
| **DB-PB** (Lastra-Díaz and Ortuño, arXiv 2503.21009, 2025) | "Exact branch-and-bound-and-prune algorithm to solve the DB model ... forward-checking for pruning" with discrete rotations [page read, abstract] | academic | n/a | n/a | n/a | Exact at grid resolution | Validates our design choice (grid plus forward checking). Our normalisation rule is an extra dominance cut I did not see in the abstract |
| **Spectral packing** (Cui, Rong, Chen, Matusik, ACM TOG 42(4), 2023) | Collision as FFT correlation of voxel grids [snippet] | academic | n/a | n/a | n/a | Heuristic placement, exact collision test | Shows FFT correlation is the standard way to get all collision-free offsets at once. At our sizes bitset dilation is cheaper (section 3.3) |

Prior art that matters for the claim (from the sceptic notes, not re-checked): HideNest does defect-aware leather layout on iPhone; Lectra Versalis nests around marked hide defects; PatchUp (ACM SCF 2025) adds seams to fit scrap fabric. None of these, as reported, gives a proven "no fit" with woven-cloth rules and an approved join. That stays our narrow claim.

**What we need from the landscape:** only exact polygon booleans and offsets (Clipper2-java). The search is ours because nothing available proves infeasibility on a phone.

---

## 3. Algorithm specification

### 3.1 Problem statement (one solve)

Input:
- Cloth plan: polygon `C` with holes (previous cuts), flaw polygons `F_k`, and border band polygons `B_1`, `B_2` (each a strip along a cloth edge).
- The grain direction, as a unit vector from the selvedge or border line.
- A print repeat `(p_x, p_y)` in mm, or none.
- Pieces `P_1..P_n`, polygons already including seam allowance. Each has:
  - an allowed orientation set `R_i`, a subset of {0°, 90°, 180°, 270°} relative to grain, with optional mirroring for drafted mirror pairs;
  - optional border-edge rules, print-match links to other pieces, and an optional motif-centring rule.
- Guard band against cloth edges, holes and flaws: `g`, default 5 mm, set from the measured error.
- Clearance between pieces: `g_p`, default 3 mm (chalk line width). This is separate from `g` because the photo's error does not apply between two pieces drawn by the same tailor with the same tape.
- Cell size `h` (5 mm) and a time budget (default 3 s).

Output:
- **FITS**, with a placement (orientation and anchor for each piece) that passes an exact continuous check;
- **NO FIT**, labelled *proven* (continuous) or *at 5 mm only* (grid), each with a certificate of what was searched;
- **UNRESOLVED**, with search statistics.

### 3.2 Data structures

- `Grid(W, H)`: row-major bitset, `wpr = ceil(W/64)` 64-bit words per row (4 for 220 cells), backed by a `LongArray(H * wpr)`. Bit `(x, y)` is word `y*wpr + x/64`, bit `x % 64`.
- `Mask(w, h, wpr)`: the same layout for a piece or offset mask, with an origin `(ox, oy)`.
- Basic operation `andNotShifted(dst, src, dx, dy)`: for each row of `src` inside `dst`, funnel-shift by `dx` bits across word boundaries and clear the bits in `dst`. Also `andShiftedAny` (early exit on the first non-zero word) and `popcount`.
- Per search depth `d` (at most 7), preallocated domains `dom[d][piece][orient]: Grid`. No allocation inside the search. Undo by moving to depth `d - 1`.

### 3.3 Precomputation

```
free      = innerRaster(C ⊖ g) \ outerRaster(⋃ F_k ⊕ g) \ outerRaster(holes ⊕ g)
for each piece i, orientation o:
    shape[i][o] = outerRaster(rotate(P_i, o) ⊕ g_p/2)          # conservative model C
    runs[i][o]  = row runs of shape[i][o]                       # (y, x0, x1) list
    # static anchors: erosion of free by the piece, one row-run at a time
    F[i][o] = ALL
    for (y, x0, x1) in runs[i][o]:
        G = free; n = 1; L = x1 - x0 + 1
        while n < L: s = min(n, L - n); G = G & (G >> s); n += s   # G[q] = free[q .. q+L-1]
        F[i][o] &= shift(G, -x0, -y)
    F[i][o] &= unaryMask(i, o)          # border band rows, motif phase, keep-inside-cloth
for each ordered pair (i, j), i ≠ j, orientations oi, oj:
    # discrete no-fit mask: offsets d = b_j - a_i at which P_j at b_j overlaps P_i at a_i
    NFP[i,oi,j,oj] = OR over row runs (y, x0, x1) of shape[j][oj]:
                     dilateRow(shape[i][oi], x0..x1) shifted by (-x1, -y)
    TOUCH_DOWN[i,oi,j,oj] = NFP shifted by (0, -1)      # j blocks i from moving down
    TOUCH_LEFT[i,oi,j,oj] = NFP shifted by (-1, 0)
```

The run-based erosion and dilation reproduce the brute-force cell-by-cell definitions exactly. I checked both on a flawed 1100 x 700 cloth: identical anchor sets and NFP masks; Python prep time fell from 66 s to 0.22 s [measured]. FFT correlation (as in spectral packing) gives the same masks in O(N log N). At 44,000 cells with pieces of about 90 rows, row-run dilation costs about 0.2 M word operations per NFP (section 9), so FFT brings no gain at our size.

### 3.4 Search

```
solve(instance, budget):
    dom0 = F                                      # static anchors per piece and orientation
    if any piece has no anchor in any orientation: return NO_FIT(cert = "piece i alone")
    return dfs(depth = 0, dom0, placed = [], obligations = [])

dfs(d, dom, placed, obl):
    nodes++; if nodes > budget.nodes or elapsed > budget.time: throw Unresolved
    if all pieces placed: return verifyExact(placed) ? FOUND : error("raster bug")
    i = unplaced piece with the fewest anchors, summed over orientations   # MRV
        (ties: larger area first)
    if count(i) == 0: return FAIL
    for o in orientationOrder(i):
        for a in anchorOrder(dom[i][o]):          # bottom-left first, or ranking-driven
            # forward check
            for j in unplaced \ {i}, oj:
                dom'[j][oj] = dom[j][oj] & ~shift(NFP[i,o,j,oj], a)
                apply symmetry rule (3.5) and print-match rule (5.3)
            if some j has every dom'[j][*] empty: continue
            # normalisation obligations (3.6)
            obl' = []
            for each (k, ok, b, dir) in obl + [(i, o, a, DOWN), (i, o, a, LEFT)]:
                if blocked(k, ok, b, dir, placed + (i,o,a)): continue
                if not exists j unplaced, oj: dom'[j][oj] & shift(TOUCH_dir[k,ok,j,oj], b) ≠ ∅:
                    goto next anchor                # nobody left can block k: prune
                obl'.add((k, ok, b, dir))
            if dfs(d + 1, dom', placed + (i, o, a), obl') == FOUND: return FOUND
    return FAIL

blocked(k, ok, b, dir, placed):
    b2 = b - dir
    return not F[k][ok].get(b2)                   # cloth edge, flaw, band or motif rule stops the move
        or any (m, om, c) in placed, m ≠ k:
               NFP[m,om,k,ok].get(b2 - c)          # an already placed piece stops it
```

**Anchor order.** For FITS, bottom-left-first order found a layout in 6 nodes on every fitting 5 mm instance tried (1100 x 700, 800 and 1000 mm) [measured]. For ranking (section 7), run four times with the cloth mirrored in x, in y, and in both, so the leftover lands in each corner.

**Exact final check.** `verifyExact` converts anchors to millimetres and checks with Clipper2 integer booleans at 0.01 mm. Each piece grown by `g` must lie inside `C`, and must not intersect any flaw or hole. Pieces grown by `g_p/2` must not intersect each other. Border edges must lie inside the band. Print phases must be within tolerance. A failure here is a bug and must never be shown as FITS.

### 3.5 Symmetry breaking

- **Identical pieces** (two sleeves cut from one draft, or two identical facing strips): impose `anchorIndex(s1) < anchorIndex(s2)` using a linear order of (orientation, y, x). When `s1` is placed at `a`, clear every anchor `<= a` from `s2`'s domain, and the reverse when `s2` goes first. This is sound because swapping identical pieces maps a solution to a solution, normalised or not.
- **Mirror pairs** (left and right front halves) are different shapes, so no rule applies. They become one piece in folded mode (section 8).
- **Global symmetry** of the cloth: only a plain rectangle with no border, flaws or print has it. Skip it; it is rare once a border or flaw exists.

### 3.6 Why the normalisation rule is sound

Take any feasible grid layout `L`. While some piece (or rigid group, see 5.3) can move one cell left or one cell down and stay feasible, move it. Feasible means inside its static domain, with every unary constraint still met, and no overlap. Each move lowers the sum of all anchor `x + y`, which is bounded below, so this stops. At the end every piece is blocked to the left and blocked below. Blocked means the move leaves the static domain (cloth edge, flaw, hole, border band rows, motif phase) or overlaps another piece. So if any layout exists, a normalised one exists. The search only needs to look for normalised layouts.

The obligation test prunes a partial layout only when no completion could be normalised:
- piece `k` is placed, and
- it is not blocked in direction `dir` by the static domain or by any placed piece, and
- no unplaced piece has an anchor left in its current domain that would occupy a cell blocking `k`.

Later forward checking only shrinks domains, so the pruned subtree really has no normalised completion.

This does **not** assume pieces are placed in "blocker first" order. That assumption fails for non-convex pieces: a sleeve cap can sit inside the back's neckline, so the blocker can lie above the anchor. The deferred obligation handles that case.

Evidence: zero disagreements with plain DFS on 236 random instances (33 fits, 203 no fits) at 10 mm, plus the six 5 mm instances in the summary table [measured].

### 3.7 Two-level cascade for speed

Soundness does not depend on resolution, so run the cheap checks first:
1. **C at 10 mm** (about 110 x 100 cells, 2 words per row). A fit here is a valid FITS: more conservative, but real.
2. **O at 10 mm.** A no-fit here is a proven NO FIT.
3. **C at 5 mm**, then **O at 5 mm.**
4. If C says no fit and O says fit, the answer is **TIGHT**: offer the join, and optionally re-check at 2.5 mm in the background.

Most clear fits and clear failures end in step 1 or 2 within milliseconds. Only near-threshold cases pay for step 3.

---

## 4. Discretisation soundness

### 4.1 Definitions

Let `h` be the cell size and `cell(x, y) = [xh, (x+1)h] x [yh, (y+1)h]` (closed). Then:
- `outerRaster(X)` = cells that intersect `X`;
- `innerRaster(Y)` = cells contained in `Y`;
- `⊕ r` and `⊖ r` are dilation and erosion by a disc of radius `r`.

Required continuous safety condition for a layout `{(o_i, t_i)}`:
- `rot(P_i, o_i) + t_i ⊆ C ⊖ g` (inside the cloth with a margin `g`);
- `(rot(P_i, o_i) + t_i) ∩ (F ⊕ g) = ∅` (where `F` is all flaws and holes);
- `dist(piece_i, piece_j) ≥ g_p` for `i ≠ j`.

### 4.2 Conservative model C: every FITS is physically safe

- Free cells: `Free = innerRaster(C ⊖ g) \ outerRaster(F ⊕ g)`.
- Piece mask: `S_i = outerRaster(rot(P_i, o) ⊕ g_p/2)`, rasterised with the piece reference point on a cell corner.
- Translations are restricted to grid multiples, `t = h·(x, y)`. Then `outerRaster(Q + t) = outerRaster(Q) + (x, y)` exactly, so one mask per orientation is enough.

**Claim:** if each `S_i + a_i ⊆ Free` and the `S_i + a_i` are pairwise disjoint, the continuous safety condition holds.

**Proof:**
- `rot(P_i) ⊕ g_p/2 + t_i` lies in the union of its outer cells. Those cells are all in `innerRaster(C ⊖ g)`, so they lie inside `C ⊖ g`.
- None of those cells touches `F ⊕ g`.
- Two grown pieces lie in disjoint cell sets. Closed cells that are distinct can share only a boundary, so `dist(piece_i, piece_j) ≥ g_p/2 + g_p/2`, with the shared-boundary case giving exactly `g_p`.

**Implementation rules that keep the proof true in floating point:**
1. Test cell intersection with a margin: treat a cell as hit if its centre is within `r + h/√2` of the polygon, where `r` is the dilation radius. This over-approximates and is safe.
2. Do the guard-band dilation with Clipper2 round joins, not miter joins, so the corners really are `g` away.
3. Rotations of 90° and 180° and mirroring are exact on the grid. Bias grain (45°, which R4 says some cholis use) needs its own rasterisation of the rotated polygon. That is still sound, because outer rasterisation does not care about angle.
4. Align the grid to the grain before rasterising: rotate the cloth plan so the selvedge or border line is horizontal. Otherwise "0°" is not on grain.

### 4.3 What "NO FIT at 5 mm" (model C) proves, and what it does not

It proves: no layout exists with translations on the 5 mm lattice of this cloth frame, rotations in `R`, the outer-rasterised grown pieces, and the inner-rasterised free region.

It does **not** prove that no continuous layout exists. The model loses slack in three places:
1. snapping a continuous translation to the grid moves a piece by up to `h/√2` (3.5 mm);
2. outer rasterisation grows a piece by up to `h√2` (7.1 mm);
3. inner rasterisation shrinks the cloth by up to `h√2` (7.1 mm).

A continuous layout survives into C only if each piece has about `h/√2 + 2h√2` (about 18 mm at `h = 5`) of clearance beyond `g` from flaws, and about `2h/√2 + 2h√2` (about 21 mm) beyond `g_p` from other pieces. These are worst-case bounds; typical loss is about half. I derived them; they are not measured.

### 4.4 Optimistic model O: a certified NO FIT

- Keep the same `Free` cells.
- Use the piece mask `T_i = innerRaster(rot(P_i, o) ⊕ g_p/2 ⊖ h/√2)`.
- Widen the unary constraints by the snap distance: border band rows ±1 cell, print-phase tolerance + `h/2`.

**Claim:** if any continuous safe layout exists, model O has a grid solution. So an O no-fit proves no continuous safe layout exists, for the stated rotation set, guard band and constraints.

**Proof:**
- Snap each translation `t_i` to the nearest grid point `t'_i`, so `|t_i - t'_i| ≤ h/√2`.
- Then `T_i + t'_i ⊆ (P'_i ⊖ h/√2) + t'_i ⊆ P'_i + t_i`, where `P'_i = rot(P_i, o) ⊕ g_p/2`.
- The cells of `T_i + t'_i` are therefore inside `P'_i + t_i`, which lies inside `(C ⊖ g) \ (F ⊕ g)`. Those cells are in `Free`.
- The continuous grown pieces are disjoint, so the cell sets are disjoint.

**How wide the TIGHT band is** [measured]. Test instance: cloth 1100 mm wide, border band 80 mm, back + two front halves + two sleeves on the border, `g = 5`, `g_p = 5`. Cloth height was searched in 5 mm steps:

| Model | First fitting height | Nodes at the last no-fit height |
|---|---|---|
| C at 5 mm | 700 mm (695 is a no fit) | 21,616 |
| O at 5 mm | 615 mm (610 is a no fit) | 687 |

So at 5 mm the TIGHT band covers about 85 mm of cloth length on this order. Two caveats:
- my O-model piece offset was crude (a vertex push, not a true round offset), so treat the width as indicative;
- the band should roughly halve at `h = 2.5 mm` [estimate: every loss term scales with `h`].

Product consequences:
- Never tell a customer "it cannot fit" from model C alone. Say "no safe layout found at 5 mm".
- Say "cannot fit" only when model O proves it.
- TIGHT is where the join earns its place.

### 4.5 Refining a grid layout to continuous coordinates

A grid FITS is already a valid continuous placement. Refinement only improves robustness and the instructions:
1. **Centre each piece in its slack.** With the other pieces fixed, compute the piece's current anchor set (its static domain minus the other pieces' no-fit masks). Take the connected component containing its anchor. Move the piece to the cell of that component with the largest distance transform (Chebyshev centre). Sweep pieces twice. This spreads slack evenly. It is a heuristic and never makes the layout less safe.
2. **Optional sub-cell polish.** For each piece, a 1-D line search in x and then y in 0.5 mm steps, keeping the exact Clipper2 check true. This maximises the minimum clearance.
3. **Exact verification** as in 3.4. Report each piece's slack: the minimum distance from its grown outline to any obstacle, computed as the largest `r` for which the outline grown by `r` still passes, found by binary search on Clipper2 offsets (or with JTS `DistanceOp`).
4. **Express the result as tape offsets** from the border edge and selvedge to the piece reference corners, rounded **inward** to 5 mm (inward means rounding never moves a piece toward an obstacle).

---

## 5. Constraint models

Every constraint is either a **unary filter** (an AND mask on `F[i][o]`, computed once) or a **binary link** (an extra AND mask applied during forward checking).

### 5.1 Grain, nap and rotation set

- Default `R = {0°, 180°}` relative to the warp.
- Add 90° and 270° only when the customer or tailor allows cross-grain for that piece. Prints with no direction often allow it; borders make it irrelevant for pieces tied to the border.
- **Nap or one-way print** (velvet, directional paisley, figures): `R = {0°}` for all pieces, and pieces linked by a print match must share the same orientation.
- **Bias** (45°): extra orientations with their own rasters.
- Search cost grows linearly in `|R|` per piece: more domains to forward-check, not deeper search.

### 5.2 Border band (named edge on the border)

A piece edge `e` (sleeve hem, back hem) with rule "on border band `B`, showing `v` mm of border" becomes a unary filter. For orientation `o`, the anchor is allowed only when the rotated edge segment lies inside `B` at the required depth.

For a straight band along a cloth edge and a hem parallel to it, this leaves 1 to `k` rows times every column: a **1-D slide**. In the test instance each sleeve kept 1,988 anchors, against roughly 21,000 without the rule [measured count; the 21,000 is arithmetic from the grid and the sleeve's bounding box]. MRV therefore places the border-tied pieces first, which is the right order.

Variants:
- "either border": union of the masks for the two bands with matching orientations;
- "border optional, preferred": no filter, scored in ranking;
- "neckline piping strip from border": a separate thin rectangle piece with a band filter.

### 5.3 Print repeat across a seam

Pieces `A` and `B` that meet at a seam must show a continuous print across it. For each mated seam, the draft records `δ_AB`: the required offset between the two pieces' anchors so the print lines up across the seam. The rule is per axis:

`((b_y - a_y)·h - δ_y) mod p_y ∈ [-τ, τ]`, and the same in x for a 2-D repeat.

- Tolerance `τ` defaults to 3 mm. It must be at least `h/2` so that a grid point exists in every residue class. Otherwise the 5 mm grid loses solutions that are matchable in the continuous world.
- Forward check: when `A` is placed at `a`, AND `B`'s domains with a precomputed periodic row and column mask for residue class `a mod p`. That is two masks per link, so the cost is negligible.

**Interaction with normalisation.** Moving one linked piece by one cell can break the phase. So linked pieces (connected components of the print-link graph) normalise **as a rigid group**: the group moves one cell together, which keeps every phase difference. "Blocked" then means some member is blocked. The obligation test (3.6) runs per group, and blockers are pieces outside the group. Fallback if short of time: switch obligations off for grouped pieces. That is sound, just slower.

**Motif centring** ("put the butta centred on the back"): a unary periodic mask on the anchor, giving the residue classes where the motif's phase matches the piece's centre line.

**Print period** comes from R2's autocorrelation or is typed by the tailor. If no period is known, skip the rule and say so in the answer.

### 5.4 Seam allowance

Allowance differs per edge: side inlay up to 1.5 in (38 mm), shoulder 1 in, hem fold 1.5 in, princess seams 0.25 in [page read, via R4 tables]. So it is not one uniform offset. Method:
- offset each draft edge outward by its own allowance;
- intersect consecutive offset lines to get the cut-line vertices;
- clean up with a Clipper2 union, which fixes self-intersections at sharp concave corners;
- validate that every point of the draft is at least `min(SA)` inside the result.

The cutting line is the outer polygon; the stitch line is kept for display. Curves (armhole, neck) are flattened to segments at 1 mm chord error before offsetting.

### 5.5 Flaws, holes and earlier cuts

- Flaws: tailor-marked polygons, or a sticker detected as a blob. Each is grown by `g` and outer-rasterised into blocked cells.
- **Earlier cuts:** use the **planned** polygon of the piece just cut, grown by `g` plus a cutting-error allowance (default 5 mm), as the hole. Union it with the hole found in the new photo. This keeps re-planning reliable even if segmentation misses a clean cut. If the tailor cut exactly to plan, the remaining plan is still valid and no new search is needed: only verify, which is O(1) per piece. Search again only when a new flaw, a deviation or a drag appears.

### 5.6 Keep-out and reserve regions

The same mechanism covers more: the tailor reserves a strip for a waist patti, keeps the pallu motif for later, or marks "do not cut here". Each is a blocked region, or a reserved rectangle added as a pseudo-piece.

---

## 6. The join

### 6.1 Join families (from R4's catalogue, to be confirmed with tailors)

| Family | Panel | Line | Position variable | Notes |
|---|---|---|---|---|
| J1 side piecing | back, front | vertical, inside the side inlay band | `x` from (side − inlay) to side | Hidden under the arm. Matches print at the side seam |
| J4 centre-back seam | back | vertical at the centre | fixed | The two halves are mirror images. Needs a print match |
| J7 two-piece sleeve | sleeve | about vertical, on the underarm side | `x` over the underarm third | Hidden on the underside |
| J8 back yoke | back | horizontal across the upper back | `y` over the yoke range | Visible, so it is a design change and needs approval |

### 6.2 Making the two sub-pieces

For a family `f` and position `s`, clip the draft (the stitch-line polygon) with the half-planes on each side of the line using Clipper2. Add the join allowance (default 10 mm, configurable) on the new edge of each half, plus each half's original edge allowances. Each sub-piece:
- inherits the panel's rotation set, nap and border rules (the hem stays on whichever half holds it);
- gets a **binary link** to its twin: same orientation, and a print-phase match across the join with offset `δ` from the geometry. For plain cloth the link reduces to "same orientation". The join still has to sew back to the original panel shape, and the allowances already guarantee that.

### 6.3 Search over joins, kept complete at a stated resolution

```
joinSearch(instance):
    base = solve(instance); if base == FITS: return base
    options = []
    for panel p in joinablePanels, family f allowed for p:
        S = positions of f at 10 mm steps (or the single fixed position)
        # static monotonicity (cheap, before any search):
        # half A grows with s and half B shrinks, both anchored at their uncut ends, so
        # F(A_s) shrinks as s grows and F(B_s) grows as s grows. Binary search for
        # the largest s with F(A_s) ≠ ∅ and the smallest s with F(B_s) ≠ ∅; drop the rest
        S = S ∩ [sMinB, sMaxA]
        # necessary condition shared by every option on this panel:
        if solve(instance without p) is NO_FIT: skip panel p        # the rest does not fit even without p
        options += [(p, f, s) for s in orderByPreference(S)]        # most hidden first, then balanced halves
    run options on a thread pool (one per big core), each with its own budget:
        result = solve(instance with p replaced by (A_s, B_s))
    return the first FITS in preference order (stop the others),
        else NO_FIT_WITH_JOIN if every option is NO_FIT,
        else UNRESOLVED (report "k of m join positions checked")
```

**What is complete.** "No single join fits" is claimed only for the listed families, at 10 mm steps of the join position, with the same rasterisation (C or O) as the base answer. The certificate states exactly that.

**Cost.** Each option needs new no-fit masks only for the two halves: 2 halves x (n − 1) other pieces x 2 directions x 4 orientation pairs, about 64 masks, roughly 10 ms in Kotlin (section 9). Feasible options usually finish in under 10 nodes. The pre-filters remove most infeasible ones.

**One join only** (scope lock). A second join would multiply the options. Defer it.

---

## 7. Ranking and NO-FIT diagnostics

### 7.1 Choosing among feasible layouts

After the first FITS, keep running the search for up to about 300 ms (or K = 200 layouts), across the four mirrored normalisation corners. Score each layout lexicographically:
1. **Fewest joins** (0 before 1).
2. **Minimum slack ≥ target** (default `g + 5 mm`). Layouts below target come after layouts above it. Slack is reported in mm, after centring (4.5).
3. **Largest reusable leftover rectangle.** Maximal empty rectangle over the free-minus-pieces grid using the histogram stack method, O(W·H) = 44k steps per layout. Report it in cm and in "enough for a patti / a facing / a second sleeve". Leftover shape matters more to tailors than leftover area.
4. **Short instructions:** fewer distinct tape offsets, and pieces aligned to the border or selvedge.

The first layout comes from the normalised search, so it is already packed into one corner, which suits criterion 3. Centring then trades some leftover for slack only inside each piece's own pocket, so the leftover rectangle never shrinks.

This is "best of the layouts we saw", not a proven optimum. Say so. Proven optimality is not needed for the decision.

### 7.2 "How close was it" for NO FIT and TIGHT

Run in this order; stop when the time budget runs out:
1. **Area gap.** Compare the sum of piece areas with the free area. "Short by about X cm², about Y cm of cloth length at this width."
2. **Single-piece failure.** A piece with an empty static domain gives: "the back alone does not fit anywhere: it needs 520 x 410 mm, and the largest clear rectangle is 500 x 600 mm".
3. **Smallest conflicting set.** Deletion filter: start from all pieces; remove each piece in turn, and if the rest is still NO FIT, leave it out. With 5 pieces this takes at most 5 solves on shrinking instances. Result example: "back plus both front halves cannot fit together; the sleeves are not the problem."
4. **Smallest relaxation.** Binary search one scalar at a time. Each is a monotone family, because the smaller piece fits inside the larger one up to translation, so feasibility only improves:
   - shorten the sleeve by `X` mm (redraft, about 6 solves at 5 mm precision over 0 to 60 mm);
   - narrow the side inlay to `Y` mm (only down to the tailor's minimum);
   - allow 90° for a named piece;
   - release the border rule for the sleeves;
   - allow the join (already in 6.3);
   - **never** relax the guard band below the measured error. Show it only as an engineering note.
5. **TIGHT explanation.** "No layout with at least 5 mm safety found on a 5 mm grid. A layout with less margin may exist. Re-checking at 2.5 mm..." The 2.5 mm re-check runs in the background with the same budget.

Present the 1 to 3 cheapest relaxations as buttons: "Shorten sleeves 15 mm", "Use a side join", "Turn sleeves across grain". Each button re-runs the check.

---

## 8. Folded cloth

R4 found that blouses are commonly cut folded: back and front cut on the fold, sleeves cut as a mirrored pair from folded cloth [page read, via R4 S3 and S4]. So the single-layer scope is a real limit. The same engine covers folding:

- **Capture unfolded, compute folded.** Photograph the cloth flat and open. Choose a fold line `ℓ`, usually parallel to the selvedge (lengthwise) or perpendicular to the border, so both halves keep the border at the hem. Then `Free_fold = Free ∩ reflect_ℓ(Free)`, restricted to one side of `ℓ`. A flaw on either layer blocks both. The bottom layer's flaws are known because they were captured before folding.
- **Pieces in folded mode:**
  - a mirror pair (left and right front, or two sleeves) becomes **one** piece; cutting it yields both;
  - a symmetric piece cut "on the fold" (back, or front with centre front on the fold) becomes **its half**, with the symmetry edge tied to the fold line. That is a unary filter like the border rule: the half's straight centre edge must lie on `ℓ`, which gives a 1-D slide along the fold;
  - pieces that are neither (a single patti or facing) cannot be cut folded without cutting two. Either accept the spare, or mark them "cut single, after unfolding". A combined plan (fold, cut the folded set, unfold, cut the rest single) is two sequential solves on the same cloth. Defer it.
- **Choosing the fold line** is one more enumerated variable: fold positions at 5 mm steps across the allowed range, solved in parallel, nearest-to-centre first.
- **Extra error.** The two layers slip against each other. Add a fold guard of +3 mm to `g` [estimate, to measure with a folded test cloth]. Print matching on the fold is automatic for mirrored pieces, since both layers mirror the same print. Nap is mirrored too, which is correct for left and right pieces.
- **Search size goes down:** a blouse becomes about 3 pieces (half back on fold, front pair or half front on fold, sleeve pair) on half the cloth. Folded mode is probably the **faster** case.

Recommendation: model folded mode in the data structures now (a `layer: single | folded(ℓ)` field and `onFold` edges). Ship single-layer for the demo, and add folded mode as the first post-demo feature, or on Sunday if Saturday's tests are green.

---

## 9. Complexity and runtime estimates

### 9.1 Worst case

Deciding whether 2D shapes pack into a container is NP-hard (strongly NP-complete even for rectangles) [memory, unverified]. The raw tree size is about the product of domain sizes, `~(2·10^4)^5 ≈ 3·10^21`. Nothing here changes that worst case. Practical speed comes from:
- MRV with forward checking;
- border-tied pieces having small domains;
- normalisation;
- having only 4 to 7 large pieces.

The time budget and UNRESOLVED are the safety valve. Hard instances are the infeasible ones just below the fit threshold.

### 9.2 Measured node counts (Python prototype, 5 mm unless stated)

| Set | Result |
|---|---|
| Fitting instances (1100 x 700, 800, 1000 mm) | 6 nodes (greedy success) |
| 18 random flawed no-fit instances, 900 to 1150 x 600 to 760 mm | median 52, p90 3,213, max 10,240 nodes |
| Threshold walk, 1100 wide (C model) | 675: 4,916 · 680: 6,139 · 685: 8,058 · 690: 13,660 · 695: 21,616 · 700: fits in 6 |
| 1070 x 750, no flaws | over 20,000 nodes (stopped by budget) |
| 10 mm cross-check, 236 instances | normalised max 886 nodes vs plain max 33,909 |

### 9.3 Per-node cost on a phone (estimate, arithmetic shown)

Per node with 4 unplaced pieces and 2 orientations each:
- Forward checks: 8 masks x (about 180 window rows x 4 words) x about 5 operations per word (two loads, funnel shift, and-not, store) ≈ **29k ops**.
- Emptiness and MRV popcounts: 8 domains x (H x 4 = 800 words) ≈ **6.4k popcounts**. Can be made incremental.
- Obligations: up to 2 per placed piece, early exit on the first non-zero word. Typically ≤ 10k ops, worst about 45k.
- Domain copy into the depth-`d+1` buffers: 8 x 800 words = **6.4k word copies**.
- **Total ≈ 50 to 90k simple ops per node.**

At roughly 3 simple ops per ns on a 2026 flagship big core [estimate: about 3.5 to 4 GHz, superscalar integer pipeline]:
- native C++ or Rust: about 20 to 30 µs per node;
- Kotlin on ART (AOT-compiled, bounds checks, little auto-vectorisation [memory, unverified]): about 2 to 3x slower, so about **50 to 90 µs per node**.

| Case | Nodes | Kotlin (1 core) | Kotlin (4 big cores, root split, about 3x) | Native (1 core) |
|---|---|---|---|---|
| Fits | 6 to 50 | under 5 ms | same | under 2 ms |
| Typical no fit (median) | 50 | 3 to 5 ms | same | about 1 ms |
| p90 no fit | 3,200 | 0.16 to 0.29 s | about 0.1 s | 0.06 to 0.1 s |
| Hard threshold | 21,600 | 1.1 to 1.9 s | about 0.4 to 0.7 s | 0.4 to 0.65 s |
| Unknown tail | 100,000 | 5 to 9 s (UNRESOLVED at 3 s) | 1.7 to 3 s | 2 to 3 s |
| Without normalisation (the same hard instance) | about 125k to 200k+ | 6 to 18 s | 2 to 6 s | 2.5 to 6 s |

Precomputation [estimate]:
- No-fit masks: 20 ordered pairs x 4 orientation pairs = 80 masks, each about 90 runs x 7 doubling steps x 360 words ≈ 0.23M ops, so 18M ops in total ≈ **6 ms native, about 15 to 20 ms Kotlin**.
- Static domains: 10 piece-orientations x 90 runs x 7 x 800 words x 2 ≈ 10M ops ≈ 3 to 10 ms.
- Rasterisation: 10 masks x about 10k cells x about 60 edges, about 6M ops.
- **Total prep under about 50 ms in Kotlin.** Memory: masks 80 x about 10 KB = 0.8 MB, plus depth buffers 7 x 8 x 6.4 KB ≈ 0.36 MB.

The whole cascade (C10, O10, C5, O5) on a typical order is about 0.1 s. Answers that need the join cost up to about 40 options x (10 ms prep + search). On 4 cores that is under 1 s when some option fits early, and up to the budget otherwise.

### 9.4 GPU: cosmetic

A node does microseconds of dependent work. A Vulkan or OpenCL dispatch round trip on Android is about 0.1 to 1 ms [memory, unverified], so dispatching per node is 10 to 100x slower than doing the work on the CPU. Only the precomputation (masks, distance transforms) parallelises well, and it already takes about 20 to 50 ms on the CPU. Batching whole subtrees onto the GPU (one workgroup per first-level branch) would need a GPU-side DFS with irregular control flow. That is days of work for a gain the 4 big CPU cores already give. **Verdict: no GPU for the solver.** Use the GPU and NPU for segmentation (R1). Use multiple CPU cores for the search.

### 9.5 CP-SAT formulation (for comparison and for the oracle)

```
vars:  for each piece i, orientation o: lit u[i,o]; ints x_i ∈ [0, W), y_i ∈ [0, H)
       exactly_one(u[i,·])
       per (i, o): AddAllowedAssignments([x_i, y_i], tuples(F[i][o])).OnlyEnforceIf(u[i,o])
       per pair (i, j), (oi, oj): dx = x_j − x_i, dy = y_j − y_i
            AddForbiddenAssignments([dx, dy], tuples(NFP[i,oi,j,oj])).OnlyEnforceIf(u[i,oi], u[j,oj])
       print links:  (y_j − y_i − δ) mod p ∈ allowed residues  (AddModuloEquality + table)
       border: folded into F
```

Size:
- allowed tuples: about 10 x 20k;
- forbidden offsets: 80 tables x about 36k tuples ≈ **3M tuples**.

CP-SAT would load and solve this on a desktop, probably in seconds [estimate]. The alternative is a Dotted-Board-style cell-covering model ("each cell covered at most once"). That needs one constraint per cell over every placement covering it, about 44k cells x thousands of literals, so ~10^8 to 10^9 literal occurrences. Too large.

On the phone CP-SAT loses three ways:
- there is no Android artifact, and the NDK build of OR-Tools with abseil and protobuf is a multi-day job with a binary of many MB;
- it has no built-in knowledge of our normalisation dominance (it can be added as constraints, but that is not trivial);
- it has no reason to be faster than about 20 to 50k bitset ops per node on a 5-piece instance.

**Verdict:** CP-SAT on desktop (Python `ortools`) as an independent second solver in the test harness. Not on device.

---

## 10. Verification strategy

### 10.1 Oracles

1. **Plain DFS:** no MRV, no normalisation, no symmetry. Run at 10 to 20 mm cells, where it finishes. It is the reference for the production search, and was already used for the 236-instance cross-check above.
2. **Coordinate-set enumerator:** sets of `(x, y)` tuples, as in the toy `check_cut.py`, for 2 to 3 pieces at 20 mm. This guards against bitset shift bugs, because it shares no bit code.
3. **CP-SAT model** (9.5) on desktop at 10 mm: a third, independent complete solver.
4. **Exact polygon checker:** Clipper2 on device and shapely or JTS in the harness. It validates every FITS and shares no raster code.

### 10.2 Property-based tests (jqwik or Kotest property testing on JVM; Hypothesis in the Python harness)

| Property | Statement |
|---|---|
| Soundness | Every FITS passes the exact continuous check: inside `C ⊖ g`, clear of flaws and holes grown by `g`, pairwise distance ≥ `g_p`, border edges in band, print phase within τ, rotations in `R`. |
| C/O consistency | C fits implies O fits. O no-fit implies C no-fit. |
| Monotonicity | Growing the cloth (a superset of free cells), removing a flaw, shrinking a piece (contained up to translation), widening `R`, or widening τ never turns FITS into NO FIT. The reverse operations never turn NO FIT into FITS. |
| Mirror invariance | Mirroring the cloth and all pieces and constraints in x (or y, or rotating 180°) gives the same verdict. This catches direction bugs in normalisation and border filters, because the normalisation corner changes. |
| Differential | Production solver equals plain DFS equals CP-SAT on every instance where the references finish. |
| Timeout honesty | A zero or tiny budget returns UNRESOLVED, never NO FIT. Fault injection: throw inside the search, and the result must be UNRESOLVED. |
| Determinism | Same input gives the same answer and the same first layout, so the video and the tests are reproducible. |
| Join completeness | If NO_FIT_WITH_JOIN, then for every listed (panel, family, s) a direct solve is NO FIT. |
| Planted feasibility | Instances built from a known layout must return FITS (completeness check). |

### 10.3 Synthetic case generator

- **Measurements:** sample bust 30 to 46 in, back length, sleeve length and round, armhole, and shoulder in correlated ranges taken from R4's tables. Draft the pieces with the same code as the app.
- **Cloth:** widths 0.9 to 1.15 m. Length near the fit threshold, which concentrates cases on the hard boundary: binary-search the C threshold, then sample ±60 mm around it.
- **Flaws:** 0 to 6 random blobs (10 to 80 mm), plus holes made by cutting a planned piece out of an earlier feasible layout (the re-plan case).
- **Border:** an 80 mm band on one or both long edges. **Print:** a random period of 30 to 120 mm with τ of 3 mm.
- **Planted:** place pieces at random without overlap first, then define the cloth as their union hull plus random slack. The answer must be FITS.
- **Area-infeasible:** total piece area greater than free area. The answer must be NO FIT, with the cheapest certificate.
- **Paper answer key** (build plan, Fri 18): the 20 real-cloth cases encoded as JSON fixtures and run in CI.

### 10.4 Performance tests

- A fixed benchmark set of 50 instances (including the hard threshold walk), timed on the target phone.
- Fail the build if p95 is over 3 s, or if any instance changes verdict.
- Log the node count and elapsed time with every answer in the app (useful for the deck's "time to answer").

---

## 11. Implementation recommendation (3-day build)

**Language: pure Kotlin**, in a JVM-only Gradle module `:layout-engine` with no Android imports. The same code then runs in desktop JUnit, property tests and the CLI harness, and inside the app. Reasons:
- normalisation brings the hard cases to about 1 to 2 s on one core, and under 1 s with 4 threads (estimate in 9.3);
- JNI or Rust adds a build pipeline (cargo-ndk, ABI splits, crash symbolication) on a 3-day clock;
- keep the bitset kernel behind an interface (`BitKernel`) so a C++ or Rust kernel can replace it later if profiling demands.

**Data structures:**
- `LongArray` row-major bitsets, 4 words per row at 5 mm;
- masks with origin offsets and windowed funnel-shift operations;
- per-depth preallocated domain buffers;
- `IntArray` row runs per piece and orientation;
- polygons as `LongArray` coordinates in 0.01 mm for Clipper2.

**Threads:** `Dispatchers.Default` with a parallelism of 4 for:
- the root split (first-level branches distributed with work stealing);
- C and O run concurrently;
- join options;
- fold positions.

Cancel siblings on the first FITS. Cancel everything on budget. Use `Thread.MAX_PRIORITY`, and watch thermals (R7).

**Minimal library set:**

| Library | Licence | Why |
|---|---|---|
| Clipper2-java 2.0.1b (micycle1) | BSL-1.0 | offsets (seam allowance, guard band), booleans (join clipping, exact verification). Vendor the source or pin the version, because upstream Java is now third-party |
| kotlinx-coroutines | Apache-2.0 | parallel search and cancellation (probably already in the app) |
| kotlinx-serialization-json | Apache-2.0 | instance and fixture files |
| jqwik **or** Kotest property (test only) | EPL-2.0 / Apache-2.0 | property-based tests |
| Python `shapely`, `ortools` (desktop harness only, not shipped) | BSD-3 / Apache-2.0 | independent oracles |

No other runtime dependency. Credit Clipper2 (Angus Johnson; Java port by Michael Carleton) in the licences file.

**Build order (V role, Thu night to Sat):**
1. Bitset kernel, rasterisers (outer and inner), static domains, no-fit masks, with unit tests against brute-force cell loops. (about 4 h)
2. DFS with MRV, forward checking, symmetry, normalisation obligations, budget and UNRESOLVED. Port this document's pseudo-code; diff against the Python prototype's node counts on the same instances. (about 4 h)
3. Exact verifier with Clipper2, plus the C/O cascade and the TIGHT state. (about 3 h)
4. Constraints: border filter, rotation sets and nap, then the print-link group (fallback: obligations off for grouped pieces). (about 3 h)
5. Join: J1 and J4 families, static monotone pre-filter, parallel options. (about 3 h)
6. Ranking (leftover rectangle, slack after centring), tape offsets, diagnostics 1 to 3, then relaxation buttons if time allows. (about 4 h)
7. Generator plus property tests in CI, run all through Saturday. (about 3 h, can overlap)

**Defer:**
- folded mode (data model now, solver mode post-demo);
- 2.5 mm re-check;
- a second join;
- sub-cell polish;
- relaxation search beyond sleeve length;
- bias grain;
- GPU;
- native kernel;
- CP-SAT on device;
- jagua-rs and sparrow.

---

## 12. Risks and open questions

| Risk | Impact | Mitigation |
|---|---|---|
| Kotlin per-node cost is 2 to 3x worse than estimated (ART vectorisation, bounds checks) | Hard cases go UNRESOLVED | Root-split over 4 cores. 10 mm cascade first. Native `BitKernel` as plan B. Profile on day 1 on the actual phone |
| Normalisation bug prunes real solutions (a wrong FITS can't come from this; a wrong NO FIT can) | False NO FIT, the worst product failure after a wrong fit | Differential tests against plain DFS and CP-SAT. Mirror-invariance tests. Show O-proven NO FIT separately |
| Print links weaken normalisation (group pushes) | Slower proofs on printed cloth | Group normalisation. Budget. A clear UNRESOLVED |
| Width of the TIGHT band (about 85 mm here at 5 mm) | Many near-threshold answers are TIGHT, not NO FIT | That is the honest answer. Offer the join. Run the 2.5 mm re-check in the background. Measure the band on the 20 real cases |
| Guard band from R2's measured error exceeds 5 mm | Fewer fits; the TIGHT band moves | Everything takes `g` as a parameter. Report the `g` used with every answer |
| Raster bug turns FITS into an unsafe layout | Ruined cloth | Exact Clipper2 verification on every FITS before display. Zero-wrong-fit gate on the 20 cases |
| Join catalogue unconfirmed by tailors | Wrong join proposals | Families are an allow-list in config. Default to J1 only until interviews confirm |

**Open questions for the team or user:**
1. **Answer wording.** Ship the three-way NO FIT split ("cannot fit, proven" / "no safe layout at 5 mm, tight" / "unresolved")? It changes the scope-lock wording of "three answers".
2. **Clearance between pieces `g_p`.** Is 3 mm (one chalk line) right, or do tailors cut adjacent pieces on a shared line (`g_p = 0`)? It matters a lot near the threshold.
3. **Folded mode timing.** R4 says folded cutting is the norm. Make it a Sunday stretch, or say "single-layer only" in the video?
4. **Join allowance and families.** 10 mm join allowance? J1 only, or J1 plus J4 for the demo?
5. **Ranking default.** Should leftover rectangle beat extra slack, as proposed? Boutiques that reuse offcuts may want the opposite.
6. **Two front halves vs one front on the fold.** Which does the demo's draft generator produce? It changes piece count and search size.

---

## 13. Sources

**Read today (page read):**
- jagua-rs README and repository metadata: https://github.com/JeroenGar/jagua-rs (via `gh api`); paper doi https://doi.org/10.1287/ijoc.2024.1025, arXiv https://arxiv.org/abs/2508.08341 (cited by the README, not opened)
- sparrow README and metadata: https://github.com/JeroenGar/sparrow ; paper https://doi.org/10.48550/arXiv.2509.13329 (cited by the README, not opened)
- PackingSolver README and metadata: https://github.com/fontanf/packingsolver
- Clipper2 archived README (move to PolyClipping, C++ only): https://github.com/AngusJohnson/Clipper2
- New Clipper2 upstream metadata: https://github.com/PolyClipping/Clipper2
- Clipper2-java metadata: https://github.com/micycle1/Clipper2-java
- JTS licence files and metadata: https://github.com/locationtech/jts
- deepnest-next LICENSE and metadata: https://github.com/deepnest-next/deepnest
- libnest2d README (dependencies) and metadata: https://github.com/tamasmeszaros/libnest2d
- SVGnest metadata: https://github.com/Jack000/SVGnest ; Deepnest metadata: https://github.com/Jack000/Deepnest
- OR-Tools metadata and v9.15 release: https://github.com/google/or-tools
- Lastra-Díaz and Ortuño, "A parallel branch-and-bound-and-prune algorithm for irregular strip packing with discrete rotations", arXiv 2503.21009 (abstract): https://arxiv.org/abs/2503.21009

**Snippets only:**
- Toledo et al., "The Dotted-Board Model: A new MIP model for nesting irregular shapes", IJPE 145(2), 2013: https://ideas.repec.org/a/eee/proeco/v145y2013i2p478-487.html , https://repositorio.inesctec.pt/items/75f4ad7f-a16b-4398-9669-e4fef4230ccc/full
- Cui, Rong, Chen, Matusik, "Dense, Interlocking-Free and Scalable Spectral Packing of Generic 3D Objects", ACM TOG 42(4), 2023: https://dspace.mit.edu/handle/1721.1/152166 , https://cdfg.csail.mit.edu/pdf/journal/2023-cui-dense-interlocking-free-and-scalable-spectral-packing-of.pdf
- OR-Tools Linux aarch64 Maven artifact (no Android artifact found): https://central.sonatype.com/artifact/com.google.ortools/ortools-linux-aarch64/
- OR-Tools WASM proof of concept: https://groups.google.com/g/or-tools-discuss/c/W-Rd4aYrIFo

**Project files:**
- `notes/round1-score-sceptic.md` (HideNest, Lectra, PatchUp, the error budget)
- `docs/research/R4-tailoring-domain.md` (folding, allowances, joins catalogue)
- `01_Decision/Round2_Build_Plan.md`
- `05_Experiments/*.py`

**Memory, unverified:** SVGnest method; libnest2d use in Cura; NP-hardness of packing decision; ART vectorisation limits; GPU dispatch latency; Clipper2-java on ART.

**Experiments (measured):** `/private/tmp/claude-501/s/340414835593/scratchpad/r3/`
- `nest.py`: brute-force prep, plain DFS
- `nest2.py`: run-based prep, verified identical to `nest.py`
- `nest3.py`: normalised DFS
- `xcheck.py` and `xcheck2.py`: differential tests, 236 instances, 0 disagreements
- `stats5.py`: random 5 mm node distribution
- `gap.py`: C vs O fit threshold
