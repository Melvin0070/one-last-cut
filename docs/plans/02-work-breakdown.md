# Work breakdown

Status: draft v1, 17 Dec 2026. Tickets grouped by the workstreams in [the build plan](01-roadmap-and-build-plan.md). Each ticket names the stories it delivers ([user stories](../product/03-user-stories.md)), what it depends on, and the check that closes it. Owners: A (Abraham, Android and camera), V (Sriman, vision and layout), P (Melvin, product and field). Pri: M must, S should, F Final.

A ticket is done when its check passes and the definition of done in [the engineering handbook](07-engineering-handbook.md) holds.

## WS0 Foundations (A)

| ID | Ticket | Stories | Depends | Closes when | Pri |
|---|---|---|---|---|---|
| T-001 | Repository, Gradle 9.6 / AGP 9.5.3, version catalogue, module skeleton as in the handbook | — | — | `./gradlew assembleRelease` succeeds; arm64 only; no internet permission in the merged manifest | M |
| T-002 | `core:model` types and sealed results exactly as in the system architecture | all | T-001 | Compiles with no Android import; serialisation round-trip tests pass | M |
| T-003 | A fake for every interface, returning canned data from `testdata` | — | T-002 | The app runs end to end on fakes on an emulator | M |
| T-004 | CI: lint, JVM tests, release assemble, 16 KB alignment check on every `.so`, APK artefact | US-803 | T-001 | A pull request shows all checks; an unaligned library fails the build | M |
| T-005 | `THIRD_PARTY.md` and a check that every dependency in the catalogue is listed | NFR-12 | T-001 | CI fails on an unlisted dependency | M |
| T-006 | Run log: schema, writer, per-order viewer | US-801 | T-002 | Entries from two modules appear in the viewer in order | M |

## WS1 Geometry (V)

| ID | Ticket | Stories | Depends | Closes when | Pri |
|---|---|---|---|---|---|
| T-101 | `Mm`, points, polygons with holes, transforms (translate, turn by 90° steps, mirror) | — | T-002 | Property tests: transforms compose and invert | M |
| T-102 | Polygon offset (outward and inward, per-edge distances) | US-304 | T-101 | Offsets of convex and concave test shapes match the oracle within 0.1 mm | M |
| T-103 | Exact containment and overlap tests for polygons with a clearance | US-402 | T-101 | Agrees with the oracle (Shapely) on 10,000 generated pairs | M |
| T-104 | Conservative rasterisation to bitsets: pieces grown, cloth shrunk, partly covered cells blocked | US-402 | T-101 | Property: any raster-feasible placement is exactly feasible | M |
| T-105 | Largest empty rectangle and minimum clearance of a layout | US-407 | T-104 | Matches brute force on generated cases | M |

## WS2 Decision engine (V)

| ID | Ticket | Stories | Depends | Closes when | Pri |
|---|---|---|---|---|---|
| T-201 | Python reference oracle: brute-force decision on the grid, exact checks with Shapely | US-402, 403 | — | Reproduces the Round 1 grid result (4 intact, 10 join, 108 no fit of 122) | M |
| T-202 | Bit kernel, cautious and generous rasterisers, static anchors and overlap masks; depth-first search with fewest-anchors-first ordering, forward checking, identical-piece rule and the pushed-layout rule (solver spec 4) | US-401 | T-104 | Agrees with the oracle and the plain search on 1,000 generated cases; node counts match the R3 prototype on its cases; zero wrong fits | M |
| T-203 | Rules: grain and turns, border edges, flaws and holes, per-segment guard | US-207, 307, 209 | T-202 | A rule test per rule, each with a case that fits only when the rule is off | M |
| T-204 | Print-repeat rule and matched pairs | US-206, 408 | T-203 | Mating edges land at the same phase within tolerance on test prints | M (rule), S (pairs) |
| T-205 | Fold schemes in `core:planning` (lengthwise, gate, strip then fold, flat): half-pieces on a fold, pairs through two layers, flaw mirroring; NO FIT only from the flat search | US-306 | T-203, T-302 | Each scheme gives the hand-checked answer on six paper cases, including size M on 0.8 m by 44 in (fits by strip then fold, not by one lengthwise fold) | M |
| T-206 | Joins: centre-back, under-arm, inner-sleeve; search over join position; allowance on both sides | US-406 | T-203 | The join-only paper cases are found; intact cases never return a join | M |
| T-207 | Time budget, cancellation, UNRESOLVED; search basis reported | US-401, 403 | T-202 | A case forced over budget returns UNRESOLVED, never NO FIT | M |
| T-208 | Ranking: minimum clearance, then remnant; shortfall diagnostics and smallest relaxations | US-405, 407 | T-202 | For each paper no-fit case the first relaxation offered is the hand-derived one | M |
| T-209 | Option planner: variants and joins solved in parallel, results streamed | US-404 | T-205, T-206, T-208, T-302 | The board for the demo order completes inside the performance budget on the dev phone | M |
| T-210 | Yardage advisor: shortest cloth length for an order at a given width | US-410 | T-205 | Matches the oracle on S, M, L at 36 and 44 in | S |
| T-211 | Motif rule: a chosen point must lie at a named place on a named piece | US-409 | T-203 | Test case passes; board re-runs on a tap | S |
| T-212 | Two-grid cascade (10 mm then 5 mm, cautious and generous side by side), the TOO TIGHT answer, the 2.5 mm background pass, exact verifier on whole micrometres, centring and tape snapping to eighths | US-401, 402, 403, 601 | T-202 | The R3 threshold walk gives FITS, TOO TIGHT and NO FIT at the expected lengths; every spoken distance is a whole eighth and the snapped layout passes verification | M |

## WS3 Drafting and marking (V)

| ID | Ticket | Stories | Depends | Closes when | Pri |
|---|---|---|---|---|---|
| T-301 | Template format and loader; validation of a template file | US-310, FR-11 | T-002 | An invalid template is rejected with the failing field | M |
| T-302 | Plain darted blouse template: half back, half front, sleeve pair; variants | US-301, 302 | T-301, T-102 | Bounding sizes within 5 mm of the reference table for S, M, L | M |
| T-303 | Measurement plausibility checks | US-303 | T-301 | Each rule has a failing example | M |
| T-304 | Per-edge allowances and shop defaults; box mode | US-304, 308 | T-302 | Cut line equals seam line offset per edge; box contains the piece | M |
| T-305 | Marking plan: fold instruction and steps in the cloth frame, rounded to an eighth of an inch | US-601 | T-302 | Following the steps on paper reproduces the placement within 2 mm | M |
| T-306 | Spoken text: template keys and arguments, English and Hindi | US-602 | T-305 | Every step has both languages; numbers read correctly | M |
| T-307 | Princess-cut template | US-309 | T-301 | Reference dimensions pass | S |
| T-308 | Tailor's adjustments: move a drafting point by steps, re-draft, warn over 2 in, record with the order | US-305 | T-302 | A nudge changes the piece and the board re-runs; the event carries the nudge | M |

## WS4 Capture and rectification (A)

| ID | Ticket | Stories | Depends | Closes when | Pri |
|---|---|---|---|---|---|
| T-401 | Marker sheet generator: six A4 PDFs with tags, crosshairs, check bar; setup guide | US-101 | — | Printed at 100%, the bar measures 100 mm | M |
| T-402 | Table survey screen and least-squares solve | US-102 | T-002 | A deliberately wrong distance is rejected; a good survey stores positions | M |
| T-403 | CameraX session: preview, analysis stream, still capture; release on pause | US-805 | T-001 | Camera is unbound within 200 ms of leaving the screen | M |
| T-404 | Live gates and auto-shutter: tags, cloth in frame, incidence angle, steadiness, sharpness, clipping | US-103, 106 | T-403 | Each gate has a recorded failing clip; all-green fires in 0.5 s | M |
| T-405 | Refusal messages with one cause and one action | US-104 | T-404 | Every gate maps to a message in English and Hindi | M |
| T-406 | Tag detection on the still, homography with refinement, per-tag audit | US-105 | T-402 | Synthetic scenes: recovered positions within 0.5 mm; a lifted tag is refused | M |
| T-407 | Metric raster at 0.5 mm per px; frame transforms | — | T-406 | A ruler in a test scene measures true within tolerance | M |
| T-408 | Lens straight-edge check; optional ChArUco calibration | — | T-406 | The check reports deviation in px; calibration only offered on failure | M (check), S (calibration) |
| T-409 | Stale-plan check: rigid alignment of outlines, Same / Slid / Changed | US-703 | T-407, T-501 | A slid cloth passes; a folded corner is refused | M |
| T-410 | Probe screen: SoC, RAM, page size, camera table, backends, voices | US-807 | T-403, T-510 | Screen fills on two different phones | M |
| T-411 | Partial-cloth flag carried through plan, verdict and card | US-107 | T-406 | The flag appears on all three | M |

## WS5 Cloth reading and model runtime (V with A)

| ID | Ticket | Stories | Depends | Closes when | Pri |
|---|---|---|---|---|---|
| T-501 | `ClothReader` manual mode: draggable outline, holes, border edge, flaws | US-204, 205, 208 | T-407 | A full cloth record is produced by hand in under 60 s | M |
| T-502 | Classic mode against the mat: colour segmentation, contour, holes | US-208 | T-407 | Outline within the guard band on plain cloths on the mat | M |
| T-503 | MobileSAM integration: encoder once, decoder per prompt, box prompt from the tag frame | US-201 | T-510 | Mask for the test photos; timings logged | M |
| T-504 | Hole detection and confirmation of existing cut-outs | US-202 | T-503 | Finds the cut-out in every post-cut test photo | M |
| T-505 | Border-band candidates and one-tap confirmation | US-203 | T-503 | Correct band on the bordered test piece | M |
| T-506 | Edge refinement: gradient snap on the 0.5 mm raster; per-segment uncertainty | US-209 | T-503 | Outline error against manual reference falls versus the raw mask; uncertainty widens on a low-contrast edge | M |
| T-507 | Tap prompts to correct the mask | US-204 | T-503 | A wrong region is fixed in one or two taps | M |
| T-508 | Print repeat by autocorrelation with confidence; manual entry; irregular flag | US-206 | T-407 | Within 2 mm on the regular test print; asks on the plain cloth | M |
| T-509 | Flaw sticker detection as a colour threshold, labelled as such | US-205 | T-407 | Finds the sticker; the log says "threshold" | M |
| T-510 | `ml` runtime: LiteRT, backend chain, self-test with reference tensors, delegated-node share, checksum, idle release | US-804 | T-001 | Report on two phones; a corrupted model disables the AI path | M |
| T-511 | Inference log and on-screen backend chip | US-801 | T-510, T-006 | Chip shows backend and ms for each call | M |
| T-512 | Capture-mode switch and the three-way timing harness | US-802 | T-501, 502, 503 | Table for 10 cloths is produced from the log | M |
| T-513 | Cut verification: planned piece versus new hole | US-704 | T-504 | Reports a deliberate 10 mm deviation | S |
| T-514 | QNN delegate on a Snapdragon phone | US-804 | T-510 | NPU passes the self-test with at least 90% of nodes delegated, or the reason is logged | S for R2, M for Final |
| T-515 | Tiled boundary refinement; tap-to-outline flaws | US-210, 211 | T-514 | Measured improvement over T-506 on the same photos | F |

## WS6 Orders and approval (A)

| ID | Ticket | Stories | Depends | Closes when | Pri |
|---|---|---|---|---|---|
| T-601 | Room schema, order state machine, resume after process death | US-806 | T-002 | Killing the app at each step resumes at that step | M |
| T-602 | Event chain with canonical JSON and SHA-256; verification | US-503 | T-601 | Editing any stored payload is detected | M |
| T-603 | Keystore signing of approvals | US-503 | T-602 | Signature verifies; works on a phone without hardware keys, noted in the log | M |
| T-604 | Consent line, intake condition events | US-506, 507 | T-601 | First events of every order | M |
| T-605 | Approval gate on marking instructions; re-approval after a changed plan | US-502, 705 | T-601 | Instructions unreachable without an approval event | M |
| T-606 | Approval card image and PDF with stated basis, short hash and QR; share sheet | US-504 | T-602 | Card opens in another app; the app verifies it | M |
| T-607 | Remote-approval event | US-505 | T-605 | Shown distinctly on the card | M |
| T-608 | Timeline screen; delete one and delete all | US-508, 507 | T-601 | Deletion leaves no file or row | M |

## WS7 App and speech (A)

| ID | Ticket | Stories | Depends | Closes when | Pri |
|---|---|---|---|---|---|
| T-701 | Navigation and screens per the UX spec, on fakes first | all | T-003 | Every Must story reachable | M |
| T-702 | Order entry: measurements in inches with quarter steps, style and options | US-301, 306, 307 | T-701 | Demo order entered in under 60 s | M |
| T-703 | Option board screen with streaming results, shortfalls and relaxations | US-404, 405 | T-209 | Matches the UX spec states | M |
| T-704 | True-cloth preview and side-by-side compare | US-501 | T-407, T-202 | Border visible on the previewed sleeve for the bordered piece | M |
| T-705 | Customer approval screen | US-502 | T-605 | Usable by someone who has never seen the app | M |
| T-706 | Marking guidance screen with large next and repeat | US-601, 603 | T-305 | One-thumb operable; readable at 1 m | M |
| T-707 | Text-to-speech: engine query, offline voice check, bundled fallback | US-602 | T-306 | Speaks both languages in aeroplane mode | M |
| T-708 | Re-check flow after a cut; new-flaw re-run | US-701, 702 | T-504, T-209 | Photo to new board inside the budget | M |
| T-709 | Localisation: English and Hindi strings; text scaling to 200%; 56 dp targets | US-604, 902, 903 | T-701 | Accessibility checklist passes | M |
| T-710 | First-run and kit setup | US-901 | T-402 | Install to first verdict in under 10 minutes | M |
| T-711 | Performance pass: traces, JankStats, model and camera release | US-805 | integration | 15-minute session inside budget | M |
| T-712 | Practice cloth | US-904 | T-701 | Every screen reachable with no camera | S |
| T-713 | Kannada; spoken measurement entry; point guidance and chalk check | US-604, 311, 605, 606 | — | Per the Final runbook | F |

## WS8 Test data and harness (V)

| ID | Ticket | Stories | Depends | Closes when | Pri |
|---|---|---|---|---|---|
| T-801 | Synthetic scene generator: table, tags, cloth polygon with texture, holes, border, known homography, blur and glare | — | — | Renders scenes with ground truth JSON | M |
| T-802 | Golden-scene tests for rectification and reading | — | T-801, T-406 | Run in CI | M |
| T-803 | Paper answer key as data; solver regression test | US-403 | T-202 | Every paper case in CI | M |
| T-804 | Replay harness: recorded stills through the whole pipeline to a verdict | US-402 | integration | The 20 real-cloth stills replay to the recorded verdicts | M |
| T-805 | Generated-case fuzzing against the oracle, nightly | US-402 | T-201, T-202 | Zero disagreements in the unsafe direction | M |

## WS9 Field and submission (P)

| ID | Ticket | Depends | Closes when | Pri |
|---|---|---|---|---|
| T-901 | Portal check: deadline time, video and deck limits; organiser questions sent | — | Written into the demo plan | M |
| T-902 | Kit: print, mat, cloths, tapes, templates | T-401 | Kit photographed on the table | M |
| T-903 | Table survey and steel-rule test | T-406 | Error table and guard band recorded | M |
| T-904 | Three interviews with numbers | — | Sheets filled; quotes cleared | M |
| T-905 | Twenty real-cloth cases, hand-checked | T-902 | Case sheet complete | M |
| T-906 | Full test run and capture-mode comparison | integration | Result tables | M |
| T-907 | One tailor tries the prototype | integration | Observation sheet | M |
| T-908 | Device session on two phones | T-711 | Device table | M |
| T-909 | Deck with measured numbers | T-903, 906 | PDF | M |
| T-910 | Demo video, one continuous take | G4 | Link plays without signing in | M |
| T-914 | Team video, all three on camera | T-910 for the clip | 60 to 120 seconds; link plays without signing in | M |
| T-915 | Bundled sample cloth that runs the whole flow without the kit, labelled as a sample | integration | A judge completes the flow from the APK alone | M |
| T-916 | Repository made public, or organisers added | — | Access confirmed by Sat 19 Dec | M |
| T-911 | README, repository tidy, five links and the optional note submitted | T-909, 910, 914, 915, 916 | Confirmation saved | M |
| T-912 | AI Hub account and SM8975 profile job | T-503 | Delegate version pinned | F |
| T-913 | Install rehearsal on a vivo or iQOO phone with no account | release APK | Three paths timed | F |

## Critical path

T-001 → T-002 → T-406 → **T-903 (guard band)** → T-905 → T-906 → T-909 → T-911.
In parallel and joining at integration: T-104 → T-202 → T-206 → T-209, and T-510 → T-503 → T-506.

Everything else has slack as long as G3 (end to end on Saturday 19 Dec, 13:00) holds.
