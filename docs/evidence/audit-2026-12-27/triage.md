# One Last Cut triage (read-only), main d59b147, 27 Dec 2026

## Headlines

1. **#281 (tailor studio) orphaned most of Round 2.** `MainActivity` now routes only to `LiveStudio` and the synthetic sample. No code path reaches: the option board and cloth preview (`OptionsRoutes`), marker kit screen, probe screen, run log, orders timeline, practice, re-check flow, first-run, `WalkViewModel`. The app also never calls `AuditedStillRectifier`, the live capture gate, `ManualClothReader`, MobileSAM, holes/border/repeat/flaw code, or `RoomOrderStore` (`AppGraph` still defaults to `FakeOrderStore`, `FakeRectifier`, `FakeCaptureController`, sample cloth reader). JVM tests stay green because they test the orphans. Closed tickets affected: #66 T-701 (every Must story reachable: now false, reopen), #6 (run-log viewer unreachable), #35 (gate unused; its "recorded failing clips" are also absent), #38, #39.
2. **The best unmerged work exists only on this laptop.** `feat/handset-flow` (11 commits, +2205) has never been pushed, and `olc-handset` has an uncommitted handset report (`docs/plans/14-integrated-studio-handset.md`) and regenerated evidence index (786 tests, 0 failures at 3ea57c9; not re-run here).
3. **Round 1 solver corpus is recoverable** from `05_Experiments/` outside the repo (see #143).
4. **Rule risk for the Final:** `../STATE.md` records "Pre-built code allowed: no (original work inside the Cup window)". Confirm the current window before planning what gets built beforehand.
5. CI on main is green again (billing block gone); nightly oracle passed 26 Dec (10000 live, unsafe=0). Repo is public.

Nothing was built or run against the app in this triage; test results cited are from code, CI and the repo's own records.


## A. Branches

| Branch (L=local, R=remote) | Tip | Ahead | PR | Class | Evidence / note |
|---|---|---:|---|---|---|
| `core-pass/20` (R) | 2026-12-20 | 1 | #275 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `core-pass/37` (R) | 2026-12-20 | 1 | #277 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278; SensorJpegDecode replaced by SensorPixels during integration |
| `core-pass/43` (R) | 2026-12-20 | 1 | #276 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `core-pass/62` (R) | 2026-12-20 | 1 | #274 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `dependabot/gradle/minor-and-patch-1240f0f8a7` (R) | 2026-12-19 | 1 | #218 OPEN | UNMERGED-STALE | PR #218: build FAILS (compose-rules 0.7.0 needs ktlint 2). Close or ignore that version |
| `docs/decision-0005-compiled-model` (LR) | 2026-12-26 | 1 | #287 OPEN | UNMERGED-VALUABLE | PR #287: proposed (not accepted) decision amendment, +8/-1. Clean |
| `docs/t143-replay-plan` (R) | 2026-12-20 | 1 | #268 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `docs/workstream-owners` (L) | 2026-12-20 | 1 | #280 MERGED | MERGED-EQUIVALENT | #280 |
| `feat-motif-rule` (R) | 2026-12-20 | 1 | #266 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat-yardage-advisor` (R) | 2026-12-20 | 1 | #256 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/50-51-repeat-sticker` (R) | 2026-12-20 | 2 | #263 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/57-tiled-refine` (R) | 2026-12-20 | 2 | #255 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/app-approval-marking-ui` (R) | 2026-12-20 | 3 | #251 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/app-design-screens` (R) | 2026-12-20 | 6 | #261 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/app-order-entry` (R) | 2026-12-20 | 12 | #231 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/app-setup-checklist` (R) | 2026-12-20 | 3 | #262 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/capture-anchor-handoff` (R) | 2026-12-20 | 8 | #235 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/handset-flow` (LR) | 2026-12-21 | 11 | none | UNMERGED-VALUABLE | NEVER PUSHED. 11 commits, 31 files, +2205/-231: Hindi/localised live studio, language toggle, probe screen, spoken marking guide, PDF approval receipt, cloth texture preview, faster layout check + shortfall reason. Merges clean (main is 3 ahead). |
| `feat/i18n-a11y` (R) | 2026-12-20 | 6 | #239 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/ml-delegate-providers` (LR) | 2026-12-26 | 1 | #286 OPEN | UNMERGED-VALUABLE | PR #286: backend-neutral LiteRT binder, observed delegation. 7 files +453/-273. Clean, CI green |
| `feat/ml-gpu-compiled-model` (LR) | 2026-12-26 | 3 | #288 OPEN | UNMERGED-VALUABLE | PR #288 (stacked on #286): opt-in GPU CompiledModel adapter. 18 files +716/-294 vs main. Clean, CI green |
| `feat/ml-npu-qnn-delegate` (LR) | 2026-12-27 | 6 | #289 OPEN | UNMERGED-VALUABLE | PR #289 (stacked on #288): opt-in QNN NPU adapter + C shim. 23 files +1342/-295 vs main. Clean, CI green (opt-in build not compiled by CI) |
| `feat/ml-runtime` (R) | 2026-12-20 | 2 | #252 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/option-board-ui` (R) | 2026-12-20 | 5 | #257 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/orders-delete` (R) | 2026-12-20 | 6 | #254 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/princess-template` (R) | 2026-12-20 | 2 | #249 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/print-repeat` (R) | 2026-12-20 | 2 | #258 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/probe-screen` (R) | 2026-12-20 | 2 | #270 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/real-planner` (R) | 2026-12-20 | 2 | #260 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/sample-cloth-demo` (R) | 2026-12-20 | 4 | #246 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/studio-decisions` (L) | 2026-12-21 | 3 | none | SUPERSEDED | all 3 patches are inside feat/handset-flow (git cherry); delete only after handset-flow is pushed/merged |
| `feat/studio-guide` (L) | 2026-12-21 | 2 | none | SUPERSEDED | both patches inside feat/handset-flow; same condition |
| `feat/studio-receipt` (L) | 2026-12-21 | 2 | none | SUPERSEDED | both patches inside feat/handset-flow; same condition |
| `feat/t513-cut-verifier` (R) | 2026-12-20 | 1 | #265 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `feat/tailor-studio` (L) | 2026-12-20 | 1 | #281 MERGED | MERGED-EQUIVALENT | identical to squash fd79b7a (#281) |
| `feat/tools-mobilesam-export` (L) | 2026-12-26 | 1 | #282 MERGED | MERGED-EQUIVALENT | identical to squash 2ad32b1 (#282); later extended by #283 |
| `feat/tools-mobilesam-reference` (L) | 2026-12-26 | 1 | #283 MERGED | MERGED-EQUIVALENT | #283 |
| `feat/wire-capture-controller` (L) | 2026-12-20 | 1 | none | MERGED-EQUIVALENT | ancestor of feat/wire-real-modules = #279 |
| `feat/wire-drafter` (R) | 2026-12-20 | 4 | #259 CLOSED | MERGED-EQUIVALENT | ancestor of feat/wire-real-modules = #279 |
| `feat/wire-orders-store` (L) | 2026-12-20 | 1 | none | MERGED-EQUIVALENT | ancestor of feat/wire-real-modules = #279 |
| `feat/wire-preview-renderer` (L) | 2026-12-20 | 1 | none | MERGED-EQUIVALENT | ancestor of feat/wire-real-modules = #279 |
| `feat/wire-reading-checks` (L) | 2026-12-20 | 1 | none | SUPERSEDED | main has RigidStalePlanCheck in vision/rectify and LayoutCutVerifier (#279); merging would add a duplicate copy in vision/reading |
| `feat/wire-real-modules` (L) | 2026-12-20 | 13 | #279 MERGED | MERGED-EQUIVALENT | identical to squash 3b0d821 (#279) |
| `feat/wire-rectify-adapter` (L) | 2026-12-20 | 1 | none | MERGED-EQUIVALENT | ancestor of feat/wire-real-modules = #279 |
| `fix/42-partial-flag` (R) | 2026-12-20 | 1 | #264 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `fix/camera-free-walkthrough` (R) | 2026-12-20 | 1 | #273 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `fix/scenes-golden-truth-portable` (L) | 2026-12-25 | 1 | #284 MERGED | MERGED-EQUIVALENT | #284 (local head is behind the PR head 79f812e; its content is in main) |
| `fix/speech-apex-draft-wording` (LR) | 2026-12-25 | 1 | #285 CLOSED | MERGED-EQUIVALENT | #285 closed, moved into #284 |
| `integration/round2` (L) | 2026-12-20 | 137 | #278 MERGED | MERGED-EQUIVALENT | tree identical to squash 62a3fbc (#278) |
| `test/golden-scenes` (R) | 2026-12-20 | 6 | #253 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `ws5/t-503-mobilesam-integration` (R) | 2026-12-20 | 1 | #267 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `ws5/t-506-edge-refinement-gradient-snap-on` (R) | 2026-12-20 | 1 | #272 OPEN | UNMERGED-VALUABLE | PR #272: refine edges from mask probabilities, +70/-4. Clean merge, never built; was deliberately reverted out of integration as unfinished (9db0318) |
| `ws5/t-508-print-repeat-by-autocorrelation` (R) | 2026-12-20 | 3 | #271 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `ws5/t-509-flaw-sticker-detection-as-a-colo` (R) | 2026-12-20 | 1 | #269 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278 |
| `ws7/practice-recheck` (R) | 2026-12-20 | 2 | #250 CLOSED | MERGED-EQUIVALENT | head is an ancestor of integration/round2 = #278; PracticeScreen.kt later deleted by #281 |

Counts: MERGED-EQUIVALENT 44, UNMERGED-STALE 1, UNMERGED-VALUABLE 6, SUPERSEDED 4

### Worktrees (21 entries + main)

All clean (`status --porcelain` empty) except `olc-handset`. Ignored files are only `build/`, `.gradle/`, `local.properties`, `__pycache__`, `tools/.venv`, `.cxx`, `.gstack` (regenerable; `.gstack` is tool state). Model weights live outside the worktrees in `../model-candidates/`.

| Worktree | Branch | Dirty | Remove without loss? |
|---|---|---|---|
| one-last-cut | main | no | keep (primary) |
| scratchpad/.../778692390142/main-check | detached b863acc | prunable (gone) | yes: `git worktree prune` |
| olc-handset | feat/handset-flow | ` M docs/plans/13-evidence-index.md`, `?? docs/plans/14-integrated-studio-handset.md` | **NO** until committed and pushed |
| olc-integration | detached 3b0d821 (in main) | no | yes |
| olc-capture-controller, olc-orders-store, olc-preview-renderer, olc-rectify-adapter, olc-reading-checks | feat/wire-* | no | yes |
| olc-studio, olc-ml-export, olc-ml-reference, olc-scenes-golden, olc-speech-wording | merged/closed branches | no | yes |
| olc-decisions, olc-guide, olc-receipt | feat/studio-* (local only) | no | yes (branch ref survives; keep branch until handset-flow is safe) |
| olc-ml-delegates, olc-ml-gpu, olc-ml-npu, olc-ml-compiled | open PRs #286-#289, fully pushed | no | yes, though likely wanted until merged |


## B. Closed-unmerged PRs (35)

| PR | Title | Why closed | Work landed? |
|---:|---|---|---|
| #2 | docs(decisions): replace system speech, choose Navigation 3 and OpenCV QR | Superseded by #4 | Yes (#4) |
| #5 | chore(build): bump com.diffplug.spotless from 8.9.0 to 8.12.0 in the minor-and-patch group | Dependabot: no longer needed | n/a (version bump) |
| #231 | feat(app): add quarter-inch order entry | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #235 | feat(capture): expose validated survey anchor handoff | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #239 | feat(app): add Hindi strings, 56 dp targets and 200% text reflow | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #246 | feat(app): run the sample demo on a drafted blouse option board | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278); board path replaced by #281 |
| #249 | feat(drafting): add princess-cut blouse template | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #250 | feat(app): practice cloth path and re-check flow after a cut | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278); PracticeScreen later removed by #281, PracticeViewModel orphaned |
| #251 | feat(app): dark customer approval and marking guidance screens | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278); approval/marking screens still used by the sample demo only |
| #252 | feat(ml): real ModelRuntime over BoundModel, and load time on the backend chip | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #253 | test(testdata): golden-scene tests for rectification and reading | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #254 | feat(orders): add timeline and prototype order deletion | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278); screens/wiring since orphaned or replaced by #281 (see headline 1) |
| #255 | feat(reading): tiled boundary refinement and tap-to-outline flaws | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #256 | feat(planning): bounded yardage advisor over the layout solver | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #257 | feat(app): option board cards and true-cloth preview with compare | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278); screens/wiring since orphaned or replaced by #281 (see headline 1) |
| #258 | feat(solver): enforce print-phase and matched-pair links | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #259 | feat(drafting): verify flat rectangle marking and wire guidance | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #260 | feat(app): wire real option planner and layout solver into AppGraph | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278); board path replaced by #281 |
| #261 | feat(app): apply design system to story, sample solver and kit screens | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #262 | feat(app): add kit checklist and no-printer practice shortcut to setup | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278); screens/wiring since orphaned or replaced by #281 (see headline 1) |
| #263 | test(reading): acceptance tests for print repeat and flaw sticker threshold | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #264 | fix(app): carry partial-cloth flag through cloth, verdict basis and approval | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #265 | feat(reading): compare planned cut lines with the new hole | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #266 | feat(solver): motif placement rule as an anchor filter | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #267 | feat(reading): MobileSAM encode once, decode per prompt, refuse when model missing | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278); segmenter is in main but not wired to the app |
| #268 | docs(plans): list missing historical replay artifacts and substitutes | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #269 | test(reading): cover flaw sticker threshold on printed cloth | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #270 | feat(app): add the device capability probe screen | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278); screens/wiring since orphaned or replaced by #281 (see headline 1) |
| #271 | feat(reading): adapt rectified raster for print-repeat detection | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #273 | fix(app): restore camera-free Must-story walkthrough | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #274 | fix(orders): bind replay marking selection to its approval | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #275 | feat(planning): solve bundled blouse on one flat layer | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #276 | feat(reading): hand off stamped manual cloth records | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278) |
| #277 | feat(rectify): rectify original stills into audited metric rasters | Batch-integrated: merged into integration/round2, then squash-landed | Yes (#278); SensorJpegDecode.kt folded into SensorPixels.kt |
| #285 | fix(speech): word the princess blouse bust point refusals | Moved into #284 (two CI failures could not pass separately) | Yes (#284) |

Nothing from the 35 was lost at landing time. #278 passed only local `verify.sh` (CI was billing-blocked). The one deliberate exclusion was T-506 (#272, still open, not one of the 35).

## C. Open issues (85)

Rule used: a check about a library behaviour is DONE when a test in main proves it; a check about a product behaviour (screen, log, phone, cloth) is not DONE unless the app reaches the code and the check was run. Every DONE with a 'not reachable in app' note is a ticket-level close only; wiring still needs a ticket.

| # | Ticket | Pri | Owner | Class | Evidence / missing |
|---:|---|---|---|---|---|
| 15 | T-204 Print-repeat rule and matched pairs | must | V | DONE | PrintRepeatTest: mating edges at same phase (square, half-drop, stripe); #278. Synthetic prints; app always passes PrintRepeat.None |
| 16 | T-205 Fold schemes in `core:planning` (lengthwise, gate, strip then... | must | V | PARTIAL | fold search + tests (#160 #172 #180 #203 #204); the six hand-checked paper cases incl. size M 0.8 m x 44 in are not encoded as tests |
| 17 | T-206 Joins: centre-back, under-arm, inner-sleeve; search over join... | must | V | PARTIAL | three join families (#159 #167 #237) with authored tests; join-only paper cases J1-J6 not in repo. Not reachable in app |
| 19 | T-208 Ranking: minimum clearance, then remnant; shortfall diagnosti... | must | V | PARTIAL | PaperNoFitRelaxationTest (#240) covers N4, N5, N6 + one authored case; paper N1-N3 missing |
| 20 | T-209 Option planner: variants and joins solved in parallel, result... | must | V | PARTIAL-NEEDS-PHONE | RestrictedFlatOptionPlanner (#175 #203); no dev-phone timing. LiveStudio calls BitLayoutSolver directly, not the planner |
| 21 | T-210 Yardage advisor: shortest cloth length for an order at a give... | should | V | PARTIAL | YardageAdvisorTest (#278); no oracle comparison for S/M/L at 36 and 44 in; not in app |
| 22 | T-211 Motif rule: a chosen point must lie at a named place on a nam... | should | V | PARTIAL | MotifRule + test (#278); no tap-to-rerun on the board; decideWithMotifs has no app caller |
| 23 | T-212 Two-grid cascade (10 mm then 5 mm, cautious and generous side... | must | V | PARTIAL | cascade/verifier (#176 #179 #197 #217); R3 threshold walk (FITS/TOO TIGHT/NO FIT at stated lengths) has no test |
| 28 | T-305 Marking plan: fold instruction and steps in the cloth frame, ... | must | V | PARTIAL-NEEDS-PHONE | tape replay tests (#161 #168 #174 #187); "following on paper within 2 mm" not done |
| 29 | T-306 Spoken text: template keys and arguments, English and Hindi | must | V | DONE | MarkingTextRendererTest, MarkingPlanTextTest, DraftTextTest: every key en+hi (#190 #210 #248). Live studio itself does not speak |
| 30 | T-307 Princess-cut template | should | V | DONE | PrincessDraftTest small/medium/largeReference pass (#278). Caveat: yoke/N-A-O split and lining still undesigned; app cannot select princess |
| 31 | T-308 Tailor's adjustments: move a drafting point by steps, re-draf... | must | V | PARTIAL | TailorNudgeTest (#248); event field EnteredNudge exists only in the orphaned OrderWalk; no nudge UI, board does not re-run in app |
| 32 | T-401 Marker sheet generator: six A4 PDFs with tags, crosshairs, ch... | must | A | HUMAN/PHYSICAL | kit PDF + geometry test (#127 #131 #221); print at 100% and steel-rule the bar |
| 33 | T-402 Table survey screen and least-squares solve | must | A | PARTIAL | solve/reject + Room round-trip tests (#123 #132 #135 #228); TableSurveyScreen and three-still anchor capture not reachable; live ScanSetup keeps a separate scan-table.json |
| 34 | T-403 CameraX session: preview, analysis stream, still capture; rel... | must | A | PARTIAL-NEEDS-PHONE | CameraXSession + release tests (#128 #225); 200 ms unbind never timed on a phone (tools/camera_handset.py ready) |
| 36 | T-405 Refusal messages with one cause and one action | must | A | DONE | CaptureMessagesTest: every gate and camera failure has cause+action en+hi (#222). Not shown by the live camera (gate unused) |
| 37 | T-406 Tag detection on the still, homography with refinement, per-t... | must | A | PARTIAL-NEEDS-PHONE | AuditedStillRectifierTest: <=0.5 mm, lifted tag refused (#181 #229 #233 #278), but corners are injected; OpenCV detector itself only runs on device (STUDIO.md: crashed on ARM emulator). Not used by app |
| 40 | T-409 Stale-plan check: rigid alignment of outlines, Same / Slid / ... | must | A | DONE | RigidStalePlanCheckTest: slid passes, folded corner refused (#279). Not reachable in app |
| 41 | T-410 Probe screen: SoC, RAM, page size, camera table, backends, vo... | must | A | PARTIAL-NEEDS-PHONE | ProbeScreen (#278) is unreachable on main (handset-flow restores it); needs two phones |
| 42 | T-411 Partial-cloth flag carried through plan, verdict and card | must | A | PARTIAL | flag carried in OrderWalk/records (#278, orphaned); no approval card to show it |
| 43 | T-501 `ClothReader` manual mode: draggable outline, holes, border e... | must | V | PARTIAL | ManualClothReader/TableEditor + tests (#191 #278); no draggable-outline UI in app, 60 s untimed |
| 44 | T-502 Classic mode against the mat: colour segmentation, contour, h... | must | V | PARTIAL-NEEDS-PHONE | ClassicMatSegmenter wired via ClothScan (#192 #238 #281); guard-band accuracy on real cloth unmeasured |
| 45 | T-503 MobileSAM integration: encoder once, decoder per prompt, box ... | must | V | PARTIAL-NEEDS-PHONE | MobileSamSegmenter (#278) + export/reference tools (#282 #283); no admitted model asset in the app, no caller, no timings |
| 46 | T-504 Hole detection and confirmation of existing cut-outs | must | V | PARTIAL-NEEDS-PHONE | HoleChecker + tests (#245); no UI/caller, no post-cut photos |
| 47 | T-505 Border-band candidates and one-tap confirmation | must | V | PARTIAL-NEEDS-PHONE | BorderProfiler + tests (#245); no UI/caller, no bordered test piece |
| 48 | T-506 Edge refinement: gradient snap on the 0.5 mm raster; per-segm... | must | V | PARTIAL-NEEDS-PHONE | kernel (#194); probability hand-off is open #272; no error-vs-raw measurement |
| 49 | T-507 Tap prompts to correct the mask | must | V | PARTIAL | tap projection (#201); decoder re-run/reselection and UI missing |
| 50 | T-508 Print repeat by autocorrelation with confidence; manual entry... | must | V | PARTIAL-NEEDS-PHONE | RepeatEstimator + acceptance tests (#189 #212 #278); app never passes raster; 2 mm on a real print unverified |
| 51 | T-509 Flaw sticker detection as a colour threshold, labelled as such | must | V | PARTIAL | FlawStickerAcceptanceTest logs "threshold" (#185 #278); no caller, so no log entry in the product; kit sticker uncalibrated |
| 52 | T-510 `ml` runtime: LiteRT, backend chain, self-test with reference... | must | V | PARTIAL-NEEDS-PHONE | runtime, checksum refusal, idle release (#125 #148 #157 #162 #196 #279; #286-289 open); two-phone report missing; no bundled model |
| 53 | T-511 Inference log and on-screen backend chip | must | V | PARTIAL | run-log chip (#184 #278); RunLogScreen unreachable and no real inference call produces entries |
| 54 | T-512 Capture-mode switch and the three-way timing harness | must | V | PARTIAL-NEEDS-PHONE | timing table + compare_modes (#195 #247); no capture-mode switch in app, no 10 cloths |
| 55 | T-513 Cut verification: planned piece versus new hole | should | V | DONE | PlannedCutVerifierTest reports a deliberate 10 mm deviation (#278, wired in AppGraph by #279). No app screen reaches it |
| 56 | T-514 QNN delegate on a Snapdragon phone | should | V | PARTIAL-NEEDS-PHONE | open PRs #286 #288 #289; needs a Snapdragon phone |
| 57 | T-515 Tiled boundary refinement; tap-to-outline flaws | final | V | PARTIAL-NEEDS-PHONE | TiledBoundary/FlawTapOutline (#278); no same-photo comparison |
| 58 | T-601 Room schema, order state machine, resume after process death | must | A | PARTIAL | RoomOrderStore close/reopen test (#279); app uses FakeOrderStore in AppGraph and JSON TicketFiles in LiveStudio |
| 59 | T-602 Event chain with canonical JSON and SHA-256; verification | must | A | DONE | RoomOrderStoreTest "editing any stored payload is detected at that step" + CanonTest (#279). Store not wired into app |
| 60 | T-603 Keystore signing of approvals | must | A | NOT-STARTED | no AndroidKeyStore anywhere; events stored unsigned (key level NONE) |
| 61 | T-604 Consent line, intake condition events | must | A | PARTIAL | domain rule tested (OrderReplayTest, #224 #279); live app records consent/intake in no event log |
| 62 | T-605 Approval gate on marking instructions; re-approval after a ch... | must | A | DONE | OrderReplayTest marking-selection/approval tests (#227 #170); LiveTicket gates CHECK/MARK on approval and revise() clears it (LiveTicketTest, #281) |
| 63 | T-606 Approval card image and PDF with stated basis, short hash and... | must | A | NOT-STARTED | no card image/PDF/QR/share on main. handset-flow has a PDF receipt only (no QR, no verify) |
| 64 | T-607 Remote-approval event | must | A | PARTIAL | remote-approval provenance (#243); no card renders it, no UI |
| 65 | T-608 Timeline screen; delete one and delete all | must | A | PARTIAL | RoomOrderDeletionTest: no file or row left (#278); timeline screen and delete-all unreachable; live studio only deletes one folder |
| 67 | T-702 Order entry: measurements in inches with quarter steps, style... | must | A | PARTIAL-NEEDS-PHONE | OrderEntryForm live in LiveStudio (#278 #281); <60 s untimed |
| 68 | T-703 Option board screen with streaming results, shortfalls and re... | must | A | PARTIAL | OptionBoardScreen (#278) orphaned by #281; LiveStudio shows a two-row list without relaxations/shortfalls |
| 69 | T-704 True-cloth preview and side-by-side compare | must | A | PARTIAL | ClothPreviewTest (#278); preview/compare orphaned |
| 70 | T-705 Customer approval screen | must | A | PARTIAL-NEEDS-PHONE | LiveStudio CUSTOMER step (#281); untried by a first-time user |
| 71 | T-706 Marking guidance screen with large next and repeat | must | A | PARTIAL-NEEDS-PHONE | LiveStudio MARK step, previous/next (#281); one-thumb and 1 m legibility untested |
| 72 | T-707 Text-to-speech: engine query, offline voice check, bundled fa... | must | A | PARTIAL-NEEDS-PHONE | SystemSpeaker + tests (#234); only the sample demo speaks; aeroplane-mode test missing |
| 73 | T-708 Re-check flow after a cut; new-flaw re-run | must | A | PARTIAL-NEEDS-PHONE | RecheckFlow + test (#278) only reached from orphaned PracticeViewModel; not in LiveStudio |
| 74 | T-709 Localisation: English and Hindi strings; text scaling to 200%... | must | A | PARTIAL | REGRESSED: LiveStudio.kt has zero stringResource calls (hard-coded English). handset-flow fixes (95 calls). Checklist not run |
| 75 | T-710 First-run and kit setup | must | A | PARTIAL-NEEDS-PHONE | first-run (#232 #262) orphaned by #281; 10-minute run never timed |
| 76 | T-711 Performance pass: traces, JankStats, model and camera release | must | A | NOT-STARTED | no tracing/JankStats code; no 15-minute session |
| 77 | T-712 Practice cloth | should | A | PARTIAL | REGRESSED: PracticeScreen deleted by #281; PracticeViewModel orphaned. Only the synthetic sample demo remains |
| 78 | T-713 Kannada; spoken measurement entry; point guidance and chalk c... | final | A | NOT-STARTED | no Kannada, voice entry or chalk check |
| 81 | T-803 Paper answer key as data; solver regression test | must | V | PARTIAL | preflight/replay tooling (#147 #153 #202 #211); no executed paper corpus |
| 82 | T-804 Replay harness: recorded stills through the whole pipeline to... | must | V | PARTIAL | ReplayHarnessTest (#242) with 3 synthetic stills, not 20 real |
| 84 | T-901 Portal check: deadline time, video and deck limits; organiser... | must | P | HUMAN/PHYSICAL | portal check; no record in repo |
| 85 | T-902 Kit: print, mat, cloths, tapes, templates | must | P | HUMAN/PHYSICAL | kit not photographed |
| 86 | T-903 Table survey and steel-rule test | must | P | HUMAN/PHYSICAL | table survey + steel rule |
| 87 | T-904 Three interviews with numbers | must | P | HUMAN/PHYSICAL | three interviews |
| 88 | T-905 Twenty real-cloth cases, hand-checked | must | P | HUMAN/PHYSICAL | 20 real-cloth cases |
| 89 | T-906 Full test run and capture-mode comparison | must | P | HUMAN/PHYSICAL | field test run |
| 90 | T-907 One tailor tries the prototype | must | P | HUMAN/PHYSICAL | tailor trial |
| 91 | T-908 Device session on two phones | must | P | HUMAN/PHYSICAL | two phones (CPH2717 notes in olc-handset are one partial session) |
| 92 | T-909 Deck with measured numbers | must | P | HUMAN/PHYSICAL | deck with measured numbers (no measurements exist) |
| 93 | T-910 Demo video, one continuous take | must | P | HUMAN/PHYSICAL | demo video: probably submitted for Round 2 (team shortlisted) but no link in repo; user to confirm, then close |
| 94 | T-914 Team video, all three on camera | must | P | HUMAN/PHYSICAL | team video: same as #93 |
| 95 | T-915 Bundled sample cloth that runs the whole flow without the kit... | must | P | HUMAN/PHYSICAL | sample path exists (SyntheticSample, #178 #281); needs a judge/fresh-phone run |
| 96 | T-916 Repository made public, or organisers added | must | P | DONE | gh repo view: visibility PUBLIC |
| 97 | T-911 README, repository tidy, five links and the optional note sub... | must | P | HUMAN/PHYSICAL | README/links submission: confirm with user, then close |
| 98 | T-912 AI Hub account and SM8975 profile job | final | P | HUMAN/PHYSICAL | AI Hub account + profile job |
| 99 | T-913 Install rehearsal on a vivo or iQOO phone with no account | final | P | HUMAN/PHYSICAL | install rehearsal on vivo/iQOO |
| 100 | WS0 Foundations | epic | A | DONE | epic: T-001..T-005 ticked, #6 closed |
| 101 | WS1 Geometry | epic | V | DONE | epic: #7-#11 all closed |
| 102 | WS2 Decision engine | epic | V | PARTIAL | epic: children still open |
| 103 | WS3 Drafting and marking | epic | V | PARTIAL | epic: children still open |
| 104 | WS4 Capture and rectification | epic | A | PARTIAL | epic: children still open |
| 105 | WS5 Cloth reading and model runtime | epic | V | PARTIAL | epic: children still open |
| 106 | WS6 Orders and approval | epic | A | PARTIAL | epic: children still open |
| 107 | WS7 App and speech | epic | A | PARTIAL | epic: children still open |
| 108 | WS8 Test data and harness | epic | V | PARTIAL | epic: children still open |
| 109 | WS9 Field and submission | epic | P | PARTIAL | epic: children still open |
| 141 | Field acceptance: Sriman Must tickets | - | - | HUMAN/PHYSICAL | field acceptance checklist; most rows blocked on wiring |
| 143 | WS2 validation: replay Round 1 and R3 historical solver evidence | - | V | PARTIAL | replay never run, BUT the inputs are not lost: ../05_Experiments/check_cut.py + explore_cut.py + adjud/render.py build the 122 positions (asserts 45 / 14 fits at 0 / 1-cell margin, i.e. 4+10 of 122). docs/plans/13-historical-replay-plan.md is wrong to call them unavailable |

Counts: PARTIAL 32, PARTIAL-NEEDS-PHONE 21, HUMAN/PHYSICAL 17, DONE 11, NOT-STARTED 4
- DONE: #15 #29 #30 #36 #40 #55 #59 #62 #96 #100 #101
- PARTIAL: #16 #17 #19 #21 #22 #23 #31 #33 #42 #43 #49 #51 #53 #58 #61 #64 #65 #68 #69 #74 #77 #81 #82 #102 #103 #104 #105 #106 #107 #108 #109 #143
- PARTIAL-NEEDS-PHONE: #20 #28 #34 #37 #41 #44 #45 #46 #47 #48 #50 #52 #54 #56 #57 #67 #70 #71 #72 #73 #75
- NOT-STARTED: #60 #63 #76 #78
- HUMAN/PHYSICAL: #32 #84 #85 #86 #87 #88 #89 #90 #91 #92 #93 #94 #95 #97 #98 #99 #141

## Actions

### Do first
`git -C ../olc-handset add docs/plans && git commit`, then push `feat/handset-flow` (needs user's go-ahead; not done).

### Recommended merge order
1. **feat/handset-flow** (push, open PR, CI). Clean against main and against #272, #287, #289. Restores Hindi on the main screen, probe screen, spoken guide, receipt.
2. **#286** (LiteRT binder).
3. **#288**: after #286 squashes, retarget to main with `git rebase --onto main <old #286 head>`.
4. **#289**: same again after #288. Read the Qualcomm licence note; opt-in build is not compiled by CI.
5. **#287**: needs a person to accept/reject decision 0005 amendment.
6. **#272**: only with a build and tests; it was reverted from integration once.
7. **#218**: close (fails CI).
Then a new ticket, not in any branch: re-wire the orphaned Round 2 screens and real modules into `LiveStudio`, or delete them.

### Safe to delete (content in main)
Remote: all `R` branches classed MERGED-EQUIVALENT in table A.
Local: integration/round2, feat/wire-real-modules, feat/wire-{capture-controller,orders-store,preview-renderer,rectify-adapter,reading-checks}, feat/tailor-studio, feat/tools-mobilesam-{export,reference}, fix/scenes-golden-truth-portable, fix/speech-apex-draft-wording, docs/workstream-owners.
After handset-flow is pushed: feat/studio-{decisions,guide,receipt}.
Worktrees: everything marked "yes" above (`git worktree remove`), then `git worktree prune`.


### Close-now list with the line to post

- #15: PrintRepeatTest: mating edges at same phase (square, half-drop, stripe); #278. Synthetic prints; app always passes PrintRepeat.None
- #29: MarkingTextRendererTest, MarkingPlanTextTest, DraftTextTest: every key en+hi (#190 #210 #248). Live studio itself does not speak
- #30: PrincessDraftTest small/medium/largeReference pass (#278). Caveat: yoke/N-A-O split and lining still undesigned; app cannot select princess
- #36: CaptureMessagesTest: every gate and camera failure has cause+action en+hi (#222). Not shown by the live camera (gate unused)
- #40: RigidStalePlanCheckTest: slid passes, folded corner refused (#279). Not reachable in app
- #55: PlannedCutVerifierTest reports a deliberate 10 mm deviation (#278, wired in AppGraph by #279). No app screen reaches it
- #59: RoomOrderStoreTest "editing any stored payload is detected at that step" + CanonTest (#279). Store not wired into app
- #62: OrderReplayTest marking-selection/approval tests (#227 #170); LiveTicket gates CHECK/MARK on approval and revise() clears it (LiveTicketTest, #281)
- #96: gh repo view: visibility PUBLIC
- #100: epic: T-001..T-005 ticked, #6 closed
- #101: epic: #7-#11 all closed
