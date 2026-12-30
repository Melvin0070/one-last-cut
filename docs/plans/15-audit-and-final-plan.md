# Audit and plan for the Final

Status: 27 Dec 2026, on `main` at `d59b147`. Written from five read-only audits (core, vision and model runtime, app, GitHub triage, rules and phone research) and one full run of `scripts/verify.sh --force` (940 tests, 0 failures). Evidence labels: **ran** (reproduced on a laptop), **read** (traced in source), **sourced** (a page was read on 27 Dec), **unverified**.

Nothing here was measured on a phone or on cloth.

## 1. Where the project stands

| Layer | Verdict | Why |
|---|---|---|
| `core:solver`, `core:geometry`, `core:drafting` | Keep | No unsound verdict found. Every fit is rechecked exactly and NO FIT needs a completed search (read) |
| `core:planning` | Repair | Three planners that do not share a path; the one the app uses refuses folds, joins, borders and cloth that is not an exact rectangle (read, ran) |
| `vision:*` | Keep, then wire | The audited pipeline (OpenCV AprilTag, refined homography, capture gate, manual reader, holes, borders) has no caller in the app (read) |
| `ml` | Keep, then finish | The runtime and backend chain are sound. No model file is in the repository and no reader calls it (read) |
| `orders`, `speech` | Keep, then wire | Room store, hash chain and spoken text are tested and unused by the studio (read) |
| `app` | Repair | The tailor studio is the product. About 47% of app code is unreachable since #281 (read) |

The short version: the parts are sound and the product does not use most of them. The work is integration, then three screens.

### What the app does today

The studio (`LiveStudio`) takes a real camera still or tape measurements, drafts a blouse, solves it and re-verifies the layout. It does not use the order store, the hash chain, the run log, the audited rectifier, the capture gate, any cloth reader, the option planner or the guidance builder.

Claims the code does not support today, so nobody should make them:

- "On-device AI reads the cloth." No model runs.
- "Signed approval." Keystore signing exists nowhere; approval is a timestamp in JSON.
- "After every cut, a new answer." There is no re-photo, stale-plan check or cut verification in the studio.

## 2. Findings that block a credible demo

| # | Finding | Evidence | Fix |
|---|---|---|---|
| D1 | Marking is one tap per outline point: 348 taps for a size M blouse, in decimal millimetres | ran | Marking rewrite: a few tape distances per piece from the fold and the border, in eighths of an inch, spoken (section 4, W3) |
| D2 | The studio never says NO FIT or TOO TIGHT; the planner turns both into Unresolved | read, ran | #290 reports them. Before trusting NO FIT, restore every sleeve turn (D3) |
| D3 | The live planner searches sleeves at one turn only, so its NO FIT would be false | read | Search all turns with `pairOf`; the solver already supports it |
| D4 | The live scan measures a photo shrunk to about 1000 × 750 px and then holds it to a 0.6 mm tolerance | read | Decode at full resolution for scanning |
| D5 | Holes up to 4 cm² and slits up to about 4 mm disappear without a flag | read | Return skipped regions; show or refuse |
| D6 | The screen times out during marking and sends the tailor back to the check | read | Keep the screen on while marking |
| D7 | A photographed cloth is normally refused: the planner wants an exact rectangle with a corner at the origin | read | A squaring step with its error charged to the guard band (needs a decision record) |
| D8 | The survey accepts 1.0 mm but the still audit refuses over 1.0 px; a 0.25 mm tag error is refused 34% of the time in simulation | ran | One tolerance, set by a decision record, then by the steel-rule test |
| D9 | The MobileSAM code does not match the exported model (layout, tensor names, padding, prompt slots) | read | Fix against the candidate pair in `model-candidates/` |
| D10 | A 65,536-cell cap refuses 5 mm on 1.5 m cloth | ran | Faster mask building, then raise the cap |

Full lists, with file and line, are in [the audit reports](../evidence/audit-2026-12-27/): `core.md`, `vision-ml.md`, `app.md`, `triage.md` and `rules-and-phone.md`.

## 3. Rules and the phone

Sourced from the event site and terms on 27 Dec unless marked.

| Fact | Consequence |
|---|---|
| Final rubric: working solution on the iQOO 16 30, use of AI and the phone 20, HackTracker 10, innovation and track fit 15, business viability 15, pitch 10 | Sixty points are decided on the phone |
| Terms, updated 22 Dec: work must be "built within the hackathon window"; "Carrying in a completed product is not allowed"; repositories are checked against the HackTracker record | **Open question for the organisers.** The window is not defined and nothing says whether building between Round 2 and the Final is allowed. Ask in writing before relying on a finished app |
| HackTracker records battery, heat, memory, CPU and GPU load, frame rate, phone features used and AI-agent steps. The formula is not public | Use the phone's features on purpose and keep the app cool and smooth; ask what counts as an agent step |
| The sponsor's page asks for local LLMs, on-device AI and pushing "performance, camera and sensors" | The demo must show AI running on the phone with the backend and time on screen |
| The Final phone's chip is reported as SM8975 (unverified until the probe screen runs on it) | The QNN delegate 2.53.0 (#289) is the NPU path; released LiteRT does not list the chip |
| Android 17: an app targeting API 37 must declare `android.hardware.npu`; others report QNN failing on this chip below that (unverified) | Build and test a target-37 variant |
| Not found on the iQOO 16: Gemini Nano, a usable vivo AI SDK, ToF, UWB | Bundle every model |
| An iQOO community post describes phone-only "red light" periods (not in the terms) | Thresholds and switches editable in the app; rehearse a phone-only fix |
| Final dates and venue are not announced | — |

## 4. Work, in order

Each item is one branch and one pull request. Items in the same wave do not touch the same module unless noted.

### Wave 0: unblock (27 Dec)

| ID | Work | State |
|---|---|---|
| W0.1 | Push and merge `feat/handset-flow` (bilingual studio, honest shortfall, spoken guide, PDF receipt) | #290 merged |
| W0.2 | Merge the model-runtime stack: #286, then #288 | Both merged |
| W0.3 | Stop the hole checker dropping holes it cannot trace | #292 merged |
| W0.4 | Delete the 44 merged branches and their worktrees | Needs the owner's yes |

### Wave 1: one honest path through the real modules

| ID | Work | Module | Closes |
|---|---|---|---|
| W1 | One planner: all sleeve turns, NO FIT and TOO TIGHT reported, joins and yardage reachable, ranking by clearance | `core:planning`, `app` | D2, D3 |
| W2 | Studio on the contracts: orders through `OrderStore` and the hash chain, every fallback in the run log. Needs a manual-intake event for tape-only orders (decision record) | `orders`, `app` | — |
| W3 | Marking rewrite: fold and border distances in eighths of an inch, spoken, large next and repeat, volume keys, haptic tick, screen kept on | `core:drafting`, `app` | D1, D6 |
| W4 | Capture rewrite: live gate with level and height coach, auto-shutter, haptics; full-resolution audited rectification | `vision:capture`, `vision:rectify`, `app` | D4, D8 |
| W5 | Cloth squaring with its error charged to the guard; border and fold tolerances | `core:planning`, `core:solver` | D7 |
| W6 | Skipped holes and slits returned and shown | `vision:reading`, `app` | D5 |

Wave 1 as merged on 27 Dec, and what each left open:

| ID | Merged | Still open |
|---|---|---|
| W1 | #316 | Joins (no blouse piece qualifies yet); results are not streamed to the screen |
| W2 | #314, decision 0026 | The database migration and the import of old orders have not run on a phone; approvals made before W9 are unsigned |
| W3 | #315 | Flat layouts only: folds, borders and joins are refused; no dart height on the front |
| W4 | #317, decision 0028 | No audited size has been accepted on any device; the auto-shutter has not been seen firing; stock OpenCV crashes on the emulator |
| W5 | #313, decision 0027 | Used by the studio for audited photos (decision 0029). Nobody has chalked a squared rectangle on real cloth; border and fold tolerances have no caller |
| W6 | #312, decision 0025 | Answers are asked for on the cloth screen. Openings from the live scan have not been checked on a phone |

Wired after wave 1, for a photographed cloth in the studio:

- An audited photo is planned on its measured outline, squared and checked as in decision 0027. An unaudited estimate stays a plain rectangle and is labelled "not audited" from the layouts to the receipt.
- Every skipped opening is shown and must be answered before the cloth is used. Damage is kept clear and recorded.
- Marking starts by chalking two lines (decision 0029).
- Refused by name and logged: cloth too far from a rectangle, edges too uneven to chalk from, more than 24 openings, a typed size that differs from the audited outline, damage the photo cannot place until it is boxed in, and a scan saved by an earlier version. Suggestions for a refused order are not offered on sizes from a photo.
- An unaudited estimate never reads "no fit". A hand-drawn box never causes one.

All of this was tested on drawn scenes. None of it is phone evidence.

### Wave 2: AI and the phone

| ID | Work | Module |
|---|---|---|
| W7 | One real AI reading end to end on CPU: fix the MobileSAM binding, approve the model and its reference, add the AI reader, show AI, classic and tape side by side | `ml`, `vision:reading`, `app` |
| W8 | GPU then NPU as speed-ups, with backend, time and delegated share on screen and a CPU switch; a CI job per opt-in flag; a target-37 variant with the NPU declaration | `ml`, `app`, CI |
| W9 | Keystore-signed approval card with QR, share sheet | `orders`, `app` |
| W10 | After a cut: new photo, stale-plan check, cut verification, re-plan with cut pieces fixed | `vision:rectify`, `core:planning`, `app` |
| W11 | Customer approval screen rewrite: option board with previews on the customer's own cloth | `app` |
| W12 | Performance pass: traces, frame timing, thermal step-down that fires, idle release | `ml`, `app` |

**W7, status 30 Dec 2026.** The code runs the exported MobileSAM pair end to end on a laptop CPU. In the studio it cross-checks the colour reading and holds the cloth when the two disagree; it is never the outline (proposed decision 0030). Tested on drawn scenes only. Still open, and only people can close them: approving the model, making the reference from the team's own cloth ([slot](../../tools/models/README.md#open-the-reference-from-the-teams-own-cloth)), and the first run on a phone ([steps](../../ml/README.md#installing-a-mobilesam-pair-for-a-test)).

### Wave 3: finish

| ID | Work |
|---|---|
| W13 | Delete unreachable app code once W2, W3, W4 and W11 have taken what they need |
| W14 | Compose UI tests for the studio; a `LiveOrders` state test |
| W15 | Drafting self-checks from the spec (shoulder seams, cap against armhole) |
| W16 | Team release key; release APK checked and installed over a previous build |

### Kept for the Final, because they need the iQOO 16

NPU delegated share and timings on the real chip; camera table, lens data and the steel-rule error on its main camera; guard band from that error; thermal and battery session; the HackTracker run; the 20 real-cloth cases under venue light.

## 5. What only people can do

1. Ask the organisers, in writing: may the same repository keep developing between Round 2 and the Final, what on-site work is expected, what counts as a HackTracker agent step, and whether ADB install is allowed on the loaner.
2. Decide: merge the Qualcomm NPU adapter (#289) after reading the Qualcomm licence; accept or reject the decision 0005 amendment (#287); the survey tolerance (D8).
3. Approve the MobileSAM candidate and supply one photo of the team's own cloth, with permission recorded, as its reference.
4. Any Android phone, soon: camera sizes, lens data, printed-tag detection. A Snapdragon phone for the NPU.
5. Create the team release key and keep it out of the repository.
6. The physical work that has not started: printed and measured marker sheets, table survey, steel-rule test, twenty real-cloth cases, three interviews.

## 6. GitHub state

- Open issues: 85. Eleven have library-level code that meets the ticket's check but no caller in the app; they stay open until wave 1 wires them. Seventeen need a person or a phone.
- Branches: 44 are already in `main`, 4 are superseded, 1 is stale (#218, fails to build).
- #272 (edge refinement) is untested and has no caller. Its red CI was a billing block on 20 Dec, not a code failure.
