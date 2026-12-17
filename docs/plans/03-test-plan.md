# Test plan

Status: draft v1, 17 Dec 2026. Owners: V for automated tests, P for physical tests. Field sheets are in [field kit and interviews](06-field-kit-and-interviews.md). Thresholds marked † are starting values; the first measurement replaces them.

## What we are protecting against

| Failure | Definition | Severity | Policy |
|---|---|---|---|
| **Wrong fit** | The phone showed a layout that does not fit the real cloth under the rules | S0 | Target zero. One wrong fit blocks release until fixed, or that cloth type leaves scope and the deck says so |
| **Missed fit** | A layout existed at the stated resolution and the phone said NO FIT | S1 | Counted and reported. A bug if the oracle finds it at the same grid; a stated limit if it exists only between grid points |
| **False NO FIT** | A search that did not finish, or a miss on the cautious grid only, presented as NO FIT | S0 | Never |
| **Wrong instruction** | A marking distance that does not reproduce the verified placement | S0 | Zero |
| **Silent degradation** | A fallback or refusal the user was not told about | S1 | Zero |
| **Refusal** | The phone declined to answer and said why | — | Acceptable; counted separately from misses |

Results always report wrong fits, missed fits, refusals and unresolved cases as four separate numbers.

## Levels

| Level | What | Where it runs | When |
|---|---|---|---|
| L1 Unit | Geometry, drafting, rules, canonical JSON, hashing | JVM | Every commit |
| L2 Property | Invariants on generated inputs | JVM | Every commit |
| L3 Oracle | Kotlin solver against the Python brute-force reference with exact polygon checks | JVM + Python | Every pull request on `core:solver`; long fuzz nightly |
| L4 Paper key | The hand-checked paper cases as data | JVM | Every commit |
| L5 Golden scenes | Synthetic photos with known ground truth through rectification and reading | JVM where OpenCV allows, else instrumented | Every pull request on `vision:*` |
| L6 Replay | Recorded real stills through the whole pipeline to a verdict | Instrumented | Before each gate |
| L7 On-device | Backends, camera lifecycle, speech, storage, resume | Phone | Before each gate |
| L8 Physical | Protocols P1–P10 below | Table, cloth, phone | Gates G1, G4 and at the Final |
| L9 Usability | One tailor uses the prototype | Shop or table | Sat 19 Dec |

## Automated tests by module

### `core:geometry`
- Transforms compose and invert. Offsets match the oracle within 0.1 mm on convex and concave shapes, including per-edge distances.
- Exact containment and overlap agree with Shapely on 10,000 generated pairs.
- **Conservative rasterisation (the soundness property):** for any generated cloth, piece and guard, every placement the raster accepts is accepted by the exact test with the guard applied. Never the reverse requirement.

### `core:solver`
| Property | Statement |
|---|---|
| Soundness | Every FITS and FITS WITH JOIN layout passes exact containment, non-overlap and every rule, with the guard band |
| Completeness at resolution | On generated cases small enough for brute force, NO FIT is returned only when the oracle finds no placement on the same grid and turn set |
| Honest timeout | A case forced over budget, or an exception inside the search, returns NOT DECIDED (`Unresolved`), never NO FIT or TOO TIGHT |
| Proof levels | A fit on the cautious grid implies a fit on the generous grid; NO FIT is returned only from a finished generous-grid search; a cautious miss with a generous fit returns TOO TIGHT (solver spec 3) |
| Tape snapping | Every spoken distance is a whole eighth (or a stated sixteenth) and the snapped layout passes exact verification |
| Determinism | Same problem, same verdict and same layout, across runs, thread counts and devices |
| Monotonicity | On the same grid: removing a flaw, enlarging the cloth by whole cells, shrinking a piece or allowing an extra turn never changes FITS into NO FIT |
| Join discipline | A join is proposed only when no intact layout exists; the joined halves carry allowance on both sides; print phase is continuous across the join |
| Fold symmetry | Under any fold, paired pieces are exact mirrors about the fold line; a flaw under any layer blocks that place for every layer |
| Fold soundness | Every layout found under a fold scheme, unfolded, is a valid flat layout; no fixture is NO FIT when its flat search finds a layout |
| Stated basis (FR-04) | Golden text test: every verdict renders its basis line with grid, turns, guard, gap, reading mode, proof level and "accuracy not yet measured" where it applies |
| No silent fallback (FR-07) | Each fallback (NPU to GPU to CPU, AI to classic to manual, fine to coarse grid) is forced in a test and must appear in the run log and on screen |
| Units (FR-08) | Lint over the string resources: no millimetre value outside the basis line, run log and probe screen; inch values are whole eighths |
| Everything editable (FR-09) | For each automatic reading (outline, border, repeat, flaw) a test replaces it by hand and gets the same data type and a recomputed board |
| Templates as data (FR-11) | A second template file loads and drafts with no code change; an invalid file is rejected with the failing rule |
| Localisation (NFR-09) | Pseudo-locale run: no clipped or hard-coded string on any screen; every spoken key exists in English and Hindi |
| Licences (NFR-12) | The build fails if a dependency or model file is missing from `THIRD_PARTY.md` |
| Rule isolation | For each rule there is a case that fits only when that rule is off |
| Ranking | Among fitting layouts the one returned has the largest minimum clearance; ties by remnant |
| Diagnostics | For each paper no-fit case, the first relaxation offered is the hand-derived one |

The oracle is independent code in another language. A disagreement in the unsafe direction (Kotlin says FITS, oracle says no) fails the build.

### `core:drafting`
- Generated pieces for sizes S, M and L are within 5 mm† of the reference dimensions in the drafting spec.
- Cut line equals seam line offset by the per-edge allowance; box mode contains the piece.
- Implausible measurements are rejected, one failing example per rule.
- **Marking round trip:** following the generated steps from the stated reference edges reproduces the placement within 2 mm† (computed, then repeated once on paper by P).
- Every spoken step exists in each shipped language and reads numbers correctly.

### `vision:capture`, `vision:rectify`
- Synthetic scenes: tag layout, cloth polygon with texture, known homography, blur, glare, a hidden tag, a lifted tag. Recovered positions within 0.5 mm†; the lifted tag and the mis-scaled print are refused; five of six tags suffice.
- Each gate has a recorded failing clip and a passing clip.
- Camera unbinds within 200 ms of leaving the capture screen.

### `vision:reading`, `ml`
- Golden scenes: outline error against ground truth, per mode; holes found; border band found on bordered scenes; repeat within 2 mm† on regular prints and "ask" on plain.
- Uncertainty widens on a synthetic low-contrast edge and nowhere else.
- Self-test: each backend's output matches the reference tensor; a corrupted model file disables the AI path and falls back.
- Cross-backend: the cloth record from NPU, GPU and CPU differs by less than the edge tolerance, and the verdict is identical.
- With AI off, no model file is opened (asserted through the runtime's file access log).

### `orders`
- Editing any stored payload, reordering events or changing a time is detected by verification.
- Killing the process at each step resumes at that step with no orphan files.
- Delete one and delete all leave no row or file.
- Hashes of a fixed fixture are identical across two phones.
- Instructions are unreachable without an approval event; a changed plan re-locks them.

### `app`
- Every Must story is reachable on fakes (smoke test).
- Accessibility: 56 dp targets, 200% text scale without clipping, verdicts distinguishable in greyscale.
- Aeroplane mode from a fresh install: full flow.

## Physical protocols

| ID | Protocol | Method | Record | Pass |
|---|---|---|---|---|
| P1 | Table survey | Eleven tape distances between marker centres (two braced blocks); least-squares solve; four more if the check fails | Distances, residuals | Residual ≤ 1.0 mm† |
| P2 | Lens check | Steel rule across the frame at centre and near each edge; fit a line to its edge in the raw still | Max deviation in px | ≤ 1 px†, else calibrate |
| P3 | **Measurement error** | Probe tags on the steel rule at graduations 100 and 900; 10 placements, three holds (near overhead at 1.1 to 1.3 m; tilted 20 to 25° from the long edge; ultrawide for reference only), three repeats each | Error per reading; worst, median | Worst ≤ 2.5 mm gives a 5 mm base guard. Between 2.5 and 5 mm: tighten the hold and repeat, else guard = twice the worst, up to 10 mm. Above 5 mm the phone and table are not accepted (decision 0007) |
| P4 | Lifted edge | Raise one cloth edge by 3 mm on a spacer; capture (5 mm is the separate wrinkle case in the capture spec) | Apparent shift in mm | Within the guard band; documents the unsafe direction |
| P5 | Capture modes | Same 10 cloths in AI, classic and manual | Seconds, taps, outline error against a careful manual reference | Reported. Outline gate: AI within the guard band on 8 of 10† |
| P6 | **Layout answers** | 20 real-cloth cases: 8 fit, 6 fit only with a join, 6 no fit; each hand-checked with transparent templates | Verdict, time, wrong fit, missed fit, refusal | Wrong fits = 0 |
| P7 | Re-plan | Cut one piece, add a flaw sticker, new photo | New verdict, time from photo to answer | Correct; under 5 s† |
| P8 | Stale plan | Slide the cloth; then fold a corner | Outcome each time | Slide accepted; fold refused, every time in 10 trials |
| P9 | Marking | Mark three pieces from spoken distances; lay the template | Deviation in mm | Within the seam allowance; reported |
| P10 | Device session | 15 minutes of repeated orders, on battery, on every phone the team has (two is the target) | Per-stage latency, peak memory, thermal status, battery change, frames | Inside the budget in the performance doc |
| P11 | Offline | Fresh install in aeroplane mode | Full flow completes | Yes |
| P12 | Formula check | One tailor's finished blouse against our generated pieces for the same measurements | Differences per dimension and per drafting point | Shoulder point, armhole depth and top allowance within 5 mm (drafting spec V1). A difference over 1 in means a formula was read wrongly and the template is corrected |

P3 and P6 are the two results the whole submission rests on. They are run by P with a second person reading the rule, and photographed.

## Usability trial (L9)

One cutting master, 30 minutes, the real kit. Tasks: take in a cloth, enter an order, read the board, follow the marking steps for one piece. Record time per task, where help was needed, and whether the folded-mode instructions matched how they cut. Three questions afterwards: what was unclear, what they would not trust, whether they would use it on a customer's cloth.

## Exit criteria

| Release | Criteria |
|---|---|
| **R2** | L1–L5 green in CI. Zero unsafe-direction disagreements with the oracle on at least 10,000 generated cases. P1–P3, P5–P8, P10 (at least one phone, two if a second can be borrowed; the deck says how many), P11 run and recorded. Wrong fits = 0 on P6. Every number in the deck traced to a sheet |
| **Final** | The R2 set re-run on the iQOO 16: P3, P6, P8, P10. NPU self-test result logged. Each Final-only feature has passed its own test or is switched off |
| **Pilot entry** | P12 done with two tailors. Usability trial repeated in a shop. No S0 or S1 open |

## Defects

| Severity | Meaning | Response |
|---|---|---|
| S0 | Wrong fit, false NO FIT from a timeout, wrong instruction, data loss | Stop. Fix or remove the affected scope before anything else |
| S1 | Missed fit that the oracle finds; silent fallback; refusal with no cause | Fix before the gate |
| S2 | Wrong but safe (over-refusal, slow, unclear message) | Fix if time allows; listed in the limits |
| S3 | Cosmetic | Backlog |

Every S0 gets a regression case added to the paper key or the golden scenes before it is closed.

## Test data

- `testdata/paper/`: the paper answer key as data.
- `testdata/scenes/`: generator settings and golden outputs; regenerated by script, not by hand.
- `testdata/field/`: filled sheets, the 20 stills, interview notes with names removed unless the person agreed to be quoted.
- Invented order details only. No real customer names, phone numbers or branded cloth in any file or video.

## Traceability

| Objective in the PRD | Tests |
|---|---|
| Never mislead | Soundness property, oracle comparison, P6, P9 |
| Useful on tight cloth | Completeness property, missed-fit count in P6 |
| Faster than tracing | P5 |
| Measures well enough | P1–P4 |
| Quick | Run-log timings in P6, P7, P10 |
| Light on the phone | P10 |
| Works with how tailors cut | Fold-symmetry property, marking round trip, usability trial, P12 |
| Record cannot be quietly changed | `orders` tamper tests |

The solver's algorithm-specific tests (node-count bounds, symmetry-breaking equivalence, discretisation corner cases) are listed in [the solver spec](../architecture/04-solver-spec.md).
