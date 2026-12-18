# Product requirements

Status: draft v1, 17 Dec 2026. Owner: P (product). Read [concept v2](01-concept-v2.md) first. Stories are in [user stories](03-user-stories.md); this document sets scope, the requirements that cut across stories, the measures of success and the release slices.

## Goal

A tailor working on cloth the customer brought knows, before the first cut and after every cut, which versions of the order that cloth can still make, and the customer has approved one of them.

## Objectives and how we will know

| Objective | Measure | Target | Measured by |
|---|---|---|---|
| Never mislead | Wrong fits on the real-cloth test set | 0 | 20-case set, hand-checked |
| Be useful on tight cloth | Missed fits (a layout existed, the phone said no) | Reported; under 2 of 20 | Same set |
| Be faster than tracing | Capture time, AI against manual, same cloths | AI at most half the manual time | 10 cloths, three modes |
| Be faster than the eye on hard cases | Time to a verdict against a tailor working by hand | Reported, not targeted | Timed trial |
| Measure well enough | Worst error over 1 m on flat matte cotton | ≤ 2.5 mm, so a 5 mm guard band holds | Steel-rule test |
| Be quick | Shutter to verdict | Under 2 s flagship, under 5 s mid-range | Run log |
| Be light on the phone | 15-minute session | Within the budget in [performance and compatibility](../architecture/07-performance-and-compatibility.md) | Device test |
| Matter to a shop | Tailor interviews completed with numbers | 3 before the Round 2 deck | Field sheets |
| Be bought (pilot) | Shops that would pay Rs 299 a month after two weeks | 2 of 3 | Pilot |

Numbers are reported as measured. Misses and refusals are reported separately. Nothing unmeasured is quoted.

## Scope

### In, for the Round 2 prototype

- Flat cloth on a table inside a six-marker frame, photographed hand-held from the table edge.
- Cloth: plain or regular-print matte cotton for all measured tests; one real bordered sari piece for the video.
- Order: plain darted sari blouse from measurements (half back and half front on the fold, two sleeves), sleeve-length variants, border-placement choices, per-edge allowances; box mode.
- Fold schemes: one lengthwise fold, gate fold, strip then fold, and flat (decision 0009 as amended).
- Rules: grain and allowed turns, border edges, print repeat, seam allowance, flaws, existing cut-outs, guard band from measured error and edge uncertainty.
- Joins: centre-back seam, under-arm piecing, inner-sleeve piecing; one join per order.
- Answers: fits, fits with one join, no fit at the stated resolution, unresolved.
- Option board with shortfalls and smallest relaxations.
- True-cloth preview; approval card with a hash-chained record; intake condition record.
- Marking instructions from the fold, selvedge and border, on screen and spoken, in English and Hindi.
- Re-plan from a new photo after each cut or a newly marked flaw; stale-plan check.
- Capture modes AI, classic and manual, timed; backend log; probe screen.
- Offline, no account, no internet permission.

### Should, for Round 2 if each passes its test

Cut verification; yardage advisor; motif placement and matched sleeves; princess-cut template; practice cloth.

### Final only

NPU path proven on the iQOO 16 with its log; tiled edge refinement; tap-to-outline flaws; Kannada; spoken measurement entry; close-range point guidance with sticker tags; chalk check.

### Out of version 1, and said so if asked

| Out | Reason |
|---|---|
| Brocade and irregular prints under the repeat rule | No reliable repeat; the rule is switched off and labelled |
| Glossy silk under glare in measured tests | Capture gate refuses; stated limit |
| Cloth photographed already folded | Flaws on the hidden layer cannot be seen |
| Automatic detection of weak fabric | Found by touch and light; the tailor marks it |
| Drape, stretch, bias behaviour, whether a join looks good | Human judgement; the customer approves |
| Body measurement from photos | Others do it; we take the tailor's numbers |
| An LLM anywhere in the decision or instruction path | Numbers must be exact; see the decision log |
| Cloud sync, accounts, payments in the app | Pilot sells by UPI link outside the app |

## Cross-cutting functional requirements

| ID | Requirement |
|---|---|
| FR-01 | **Verification rule.** No layout, instruction or preview is shown unless it passed exact containment and overlap checks with the guard band applied. |
| FR-02 | **Completeness rule.** NO FIT is returned only when a finished search on the generous grid finds nothing, which proves that no layout exists at any position for the stated turns and guard. A finished search on the cautious grid that finds nothing returns TOO TIGHT, not NO FIT. Running out of time, or any fault, returns NOT DECIDED. |
| FR-03 | **Refusal rule.** A photo that fails a capture gate, a survey with too large a residual, or a plan that no longer matches the cloth produces a refusal with one cause and one action, never a degraded answer. |
| FR-04 | **Stated basis.** Every verdict carries its resolution, turns allowed, guard band, measurement residual, capture mode and whether the cloth was partial. The same line appears on the approval card. |
| FR-05 | **Determinism.** The same cloth record and order give the same verdict on every phone and backend. Accelerators change speed only. |
| FR-06 | **Approval gate.** Every chosen option needs the customer's approval, with or without a join. Marking instructions are locked until the chosen option has an approval event. A re-plan that changes the option or adds a join locks them again. |
| FR-07 | **No silent fallback.** Any fallback (backend, capture mode, grid) is logged and visible on screen. |
| FR-08 | **Units.** Everything the tailor reads (distances, shortfalls, clearances, deviations) is in inches to the nearest eighth by default, centimetres optional. Millimetres are internal and appear only in the basis line, the run log and the probe screen. |
| FR-09 | **Everything editable.** Anything the phone read or drafted can be corrected by the tailor, and the correction is recorded. |
| FR-10 | **Resume.** Each step is persisted when it completes; an order resumes where it stopped. |
| FR-11 | **Templates as data.** Garments, joins and allowances are template data. Adding a garment needs no engine change. |

## Non-functional requirements

| ID | Area | Requirement |
|---|---|---|
| NFR-01 | Safety of answers | Zero wrong fits on the acceptance sets; any wrong fit blocks release until fixed or the cloth type leaves scope |
| NFR-02 | Accuracy | Guard band = 2 × worst measured error for the phone and table, plus local edge uncertainty; never below 5 mm in version 1 |
| NFR-03 | Performance | Budgets in the performance doc; solver bounded by a time budget and cancellable |
| NFR-04 | Offline | No internet permission; all models and voices bundled; works from a fresh install in aeroplane mode |
| NFR-05 | Privacy | As in [privacy and security](../architecture/08-privacy-security.md): app-private storage, user-initiated export only, delete one or all |
| NFR-06 | Compatibility | Android 12 (API 31) and later, arm64; identical answers on NPU, GPU and CPU; 16 KB page-size safe |
| NFR-07 | Reliability | No data loss on crash or process death; camera and models released on pause |
| NFR-08 | Accessibility | 56 dp targets; text scaling to 200%; verdicts distinguishable without colour; one-thumb cutting flow; spoken steps |
| NFR-09 | Localisation | All strings externalised; English and Hindi complete; numbers and trade words kept as tailors say them |
| NFR-10 | Efficiency under HackTracker | Camera only on the capture screen; no inference on preview; no wake locks or background work |
| NFR-11 | Integrity of records | Hash-chained events; device-key signature on approvals; verification available in the app |
| NFR-12 | Licensing | Only licences that allow commercial use; every library and model credited in `THIRD_PARTY.md` |
| NFR-13 | Testability | Solver, geometry and drafting run on the JVM with no Android dependency; vision runs against synthetic scenes |

## Release slices

| Slice | Date | Contents | Exit criteria |
|---|---|---|---|
| **R2** Round 2 prototype | 20 Dec 2026 | All Must; Should items that passed | Zero wrong fits on 20 real-cloth cases; error table; AI on/off table; release build on a phone, offline; APK, demo video, team video, repository and deck submitted |
| **F** Final | 26–27 Dec 2026 | NPU path on the iQOO 16; Final-only items in runbook order | Same test set on the loaner; device session inside budget; judge-run demo twice without help |
| **P** Pilot | From Jan 2027 | Languages by pilot city; more templates; long cloth; training mode; backup | Pilot pass criteria in [business and pilot](06-business-and-pilot.md) |

## Dependencies and assumptions

| Dependency | Risk if missing | Owner |
|---|---|---|
| A dev phone, ideally iQOO or vivo with a Snapdragon 8-series | No NPU or vendor rehearsal before the Final | A |
| Printed marker kit, steel rule, matte dark mat, test cloths | No measured error, no test set | P |
| Three tailor or boutique interviews | Impact and business slides rest on assumptions | P |
| A Qualcomm AI Hub account owned by the team | No NPU profile for the Final chip before travel | V |
| Organisers able to open the repository by 20 Dec | The code cannot be scored | A |
| Organisers' answers on installing to the loaner | Lost hours at the Final | P |

## Open questions

| # | Question | Needed by | Who answers |
|---|---|---|---|
| 1 | Which joins do tailors accept, and what do they call them? | Before the join list is final | Interviews |
| 2 | How is the blouse piece folded: selvedge to selvedge or along its length? | Before fold-mode instructions are final | Interviews |
| 3 | Will a shop use a dark mat and taped markers on its cutting table? | Pilot design | Interviews |
| 4 | Round 2 deadline time (format answered 18 Dec: see the demo plan) | 19 Dec | Portal, mentor |
| 5 | What HackTracker counts as an AI agent step | Before the Final | Organisers |
| 6 | Does the deck show a price? | Deck draft | Team; recommended yes, labelled untested |
| 7 | Do our drafting formulas match a real tailor's blouse? | Before the video | One tailor with one finished blouse |
