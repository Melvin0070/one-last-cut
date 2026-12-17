# User stories

Status: draft v1, 17 Dec 2026. Each story traces to a use case in [users and use cases](02-users-and-use-cases.md) and is numbered so tickets in [the work breakdown](../plans/02-work-breakdown.md) can cite it.

Lengths the tailor reads are shown in inches to an eighth (centimetres optional). Millimetres in these stories are the internal values and appear on screen only in the basis line, the run log and the probe screen.

Roles: **tailor** (cutting master, P2), **owner** (P1), **customer** (P3), **judge**. Priority: **M** must for the Round 2 prototype, **S** should for Round 2 if it passes its test, **F** Final, **L** later. Thresholds marked † are starting values, replaced by measured ones in [the test plan](../plans/03-test-plan.md).

## E1. Capture and measurement

| ID | Story | Acceptance criteria | Pri |
|---|---|---|---|
| US-101 | As a tailor I print and lay out the marker kit once, so the phone can measure my table. | The app serves the six marker sheets as a PDF. A printed 100 mm check bar is verified on first capture; a sheet printed at the wrong scale is refused with the percentage error. | M |
| US-102 | As a tailor I record the distances between markers once, so measurements do not depend on my printer. | Eleven tape distances are entered, each shown on a drawing of the six markers; the app solves marker positions and refuses the survey if its residual exceeds 1.0 mm†. The survey is stored per table. | M |
| US-103 | As a tailor I am guided to a good photo, so I do not have to judge it. | Live indicators for markers found (5 of 6 minimum), cloth inside the marker frame, viewing angle ≤ 40°†, steadiness, sharpness and glare. The shutter fires by itself after 0.5 s of all-green, with a vibration. | M |
| US-104 | As a tailor I am told why a photo was refused, so I can fix it. | Each refusal names one cause and one action ("marker 3 is hidden: move the cloth corner"). No measurement is produced from a refused photo. | M |
| US-105 | As a tailor I see how accurate this photo is, so I know what the answer rests on. | Every plan shows the marker residual in mm and the guard band chosen from it. If the residual exceeds the limit the photo is refused. | M |
| US-106 | As a tailor I can capture with the phone held at an angle from the table edge, so I can see the screen. | A photo taken from the long edge at arm's height passes the gates and measures within the guard band on the steel-rule test. | M |
| US-107 | As a tailor with a cloth longer than the table I can capture the part I will cut from. | A partial capture is labelled "partial" on every later screen and on the approval card. | M |
| US-108 | As a tailor I can capture long cloth in several photos. | Two or more photos sharing markers are merged into one plan with a stated seam error. | L |

## E2. Reading the cloth

| ID | Story | Acceptance criteria | Pri |
|---|---|---|---|
| US-201 | As a tailor I get the cloth outline with no taps. | On the test set the automatic outline is within the guard band of a careful manual outline on at least 8 of 10 photos†. Time from photo to outline is logged. | M |
| US-202 | As a tailor I see existing cut-outs found for me. | Holes larger than 4 cm² inside the cloth are outlined and removed from the usable area. | M |
| US-203 | As a tailor I confirm which edge carries the border. | A candidate border band is drawn along each edge that has one; one tap confirms or rejects each; the band's width is shown in inches. | M |
| US-204 | As a tailor I can fix a wrong outline quickly. | Dragging a vertex or adding a positive or negative tap updates the outline in under 1 s. Corrections are recorded. | M |
| US-205 | As a tailor I mark flaws with the customer. | Tap or draw to add a flaw region; each has a note and is excluded from every layout with the guard band around it. | M |
| US-206 | As a tailor I get the print repeat measured. | For regular prints the repeat is shown in mm in both directions with a confidence. Below the confidence limit the app asks for the value or for "irregular print". | M |
| US-207 | As a tailor I set grain, one-way print and nap. | Defaults: grain along the selvedge, turning by 180° allowed. Marking "one-way" removes the 180° turn from the search and says so on the answer. | M |
| US-208 | As a tailor I can read the cloth without the AI. | Classic and manual capture modes produce the same downstream data. With AI off, model files are never opened; the log shows the mode. | M |
| US-209 | As the product I widen the margin where the outline is uncertain. | Each outline segment carries an uncertainty in mm from the model; the solver uses it locally. On a case with a low-contrast edge, the answer differs from the fixed-margin answer in the safe direction. | M |
| US-210 | As a tailor I tap a flaw and the phone outlines it. | One tap produces a flaw outline the tailor accepts or edits. | F |
| US-211 | As a tailor I get edges sharp enough for a 3 mm margin on the Final phone. | Tiled NPU refinement lowers outline error against the Round 2 path on the same photos, measured. | F |

## E3. The order and its pieces

| ID | Story | Acceptance criteria | Pri |
|---|---|---|---|
| US-301 | As a tailor I enter the measurements I already take, in inches. | Plain darted blouse from: bust, waist, shoulder, blouse length, sleeve length, sleeve round, armhole, front and back neck depth. Quarter-inch steps by default, eighths allowed. Centimetres available. | M |
| US-302 | As a tailor I see the drafted pieces before any check. | Back and front as half-pieces on a fold edge, two sleeves, with seam lines and cut lines. Each piece's bounding size is shown and matches the reference table in the drafting spec within 5 mm for sizes S, M and L. | M |
| US-303 | As a tailor I am warned about an implausible measurement. | Values outside plausible ranges or inconsistent pairs (waist larger than bust plus 6 in) are flagged before drafting. | M |
| US-304 | As an owner I set my shop's allowances once. | Per-edge allowances (side, shoulder, armhole, neck, hem) are saved per shop; defaults 1.5, 1.0, 0.5, 0.5, 1.5 in. | M |
| US-305 | As a tailor I can adjust a piece. | Any dimension of a drafted piece can be nudged; the change is recorded with the order. | M |
| US-306 | As a tailor I am shown a way to fold that works, and can say which ways I use. | The engine tries the ways of folding from simplest: one fold selvedge to selvedge; both selvedges folded to the centre; a strip cut across for the sleeves and each part folded; flat with no fold. The plan shows the fold lines and paired pieces as mirrors, and names the way it used. The shop can switch any of them off. "Does not fit" is said only when the flat layout has been searched completely; a miss under one fold says "not with this fold". | M |
| US-307 | As a tailor I say where the border should go. | Any of: sleeve hem, back hem, neck piping strip, none. Each becomes a rule that the named edge lies on the border band. | M |
| US-308 | As a tailor I can use only the outer rectangle of each piece. | Box mode plans with each piece's draft rectangle, for tailors who draft their own curves. | M |
| US-309 | As a tailor I can order other blouse styles. | Princess cut and katori as templates with their own pieces. | S (princess), L (katori) |
| US-310 | As a tailor I can order other garments. | Kurti, lehenga from a sari, pavadai as template files with no engine change. | L |
| US-311 | As a tailor I can speak the measurements. | On-device speech recognition fills the fields; every value is shown for confirmation before use. | F |

## E4. The decision and the option board

| ID | Story | Acceptance criteria | Pri |
|---|---|---|---|
| US-401 | As a tailor I get a verdict before the first cut. | One of FITS, FITS WITH ONE JOIN, TOO TIGHT, NO FIT, NOT DECIDED, with the grid size, turns allowed, guard band and time taken. Typical order in under 3 s†. | M |
| US-402 | As a tailor I can trust FITS. | Every FITS layout passes exact polygon containment and non-overlap with the guard band applied. On the 20-case real-cloth set, wrong fits = 0. | M |
| US-403 | As a tailor I can trust NO FIT. | NO FIT is returned only when a finished search on the generous grid finds nothing, which proves that no layout exists at any position. A finished search on the cautious grid that finds nothing, while the generous grid still fits, returns TOO TIGHT: no safe layout found, a finer check is running. A timeout or a fault returns NOT DECIDED. On the paper answer key, the engine agrees with every hand-checked answer. | M |
| US-404 | As a tailor I see what else this cloth can make. | The option board lists the order's variants (sleeve lengths, border placements, ways of folding, each allowed join) with a verdict each. A miss shows the failing rule and the shortfall. | M |
| US-405 | As a tailor I am offered the smallest change that fits. | For NO FIT and TOO TIGHT the board proposes relaxations in order of least change: shorten the sleeve by the least amount, move the border rule, allow a named join. | M |
| US-406 | As a tailor I get one hidden join when it rescues the order. | Allowed joins (centre-back seam, under-arm piecing, inner-sleeve piecing) are searched with seam allowance added on both sides and print continuity kept. The proposal names where the join sits when worn. | M |
| US-407 | As a tailor I get the layout that is most forgiving to cut. | Among fitting layouts the engine prefers the largest minimum clearance, then the largest reusable remnant. Clearance is shown in the shop's unit. | M |
| US-408 | As a tailor I get matching print on paired pieces. | Left and right sleeves are placed at the same print phase when the repeat is known; if impossible it is reported as a relaxation. | S |
| US-409 | As a customer I can ask for a motif in a particular place. | Tapping a motif and choosing "centre on back" adds a rule; the board re-runs. | S |
| US-410 | As a tailor I learn how much cloth an order needs before any is bought. | Yardage advisor: from measurements, style, cloth width and repeat, the shortest length that fits and the way of folding it assumes. No camera. | S |

## E5. Approval and records

| ID | Story | Acceptance criteria | Pri |
|---|---|---|---|
| US-501 | As a customer I see each option on my own cloth. | Each piece is rendered with the pixels it would be cut from; border and motifs are recognisable. Two options can be compared side by side. | M |
| US-502 | As a customer I approve the option, and any join, before cutting. | Every chosen option needs an approval, with or without a join. A join is drawn on the piece with its position when worn. Approve or refuse is one tap (no signature in version 1); the result is recorded with the time. Marking instructions are locked until an approval exists. | M |
| US-503 | As an owner I have a record nobody can quietly change. | Events are hash-chained; the approval is signed by a device key. The app can verify a card against the record and reports any mismatch. | M |
| US-504 | As an owner I send the approval card to the customer. | The card (cloth photo, chosen option, join, time, short hash, shop name) is shared as an image or PDF through the Android share sheet. No network permission is needed by the app. | M |
| US-505 | As an owner I record a remote approval. | "Approved remotely" with a note is its own event type and is shown as such on the card. | M |
| US-506 | As an owner I have the cloth's condition at intake on record. | The intake photo and marked flaws are the first events in the order's chain and appear on the card. | M |
| US-507 | As a customer I am told what is kept, and can have it deleted. | A one-line notice is shown and ticked before the first photo. Delete one order and delete all are in settings and remove files and rows. | M |
| US-508 | As an owner I see an order's history. | A timeline: intake, reading, plan, approval, each cut, each re-plan. | M |

## E6. Marking guidance and voice

| ID | Story | Acceptance criteria | Pri |
|---|---|---|---|
| US-601 | As a tailor I get marking instructions the way I draft. | For each piece: how to fold, then the starting corner as distances from the fold, selvedge and border, then the piece's drafting points. Inches to the nearest eighth. | M |
| US-602 | As a tailor I hear the instructions. | Each step is spoken in English or Hindi with trade words kept in English ("border se 12 inch"); the Hindi wording is a draft until interviews confirm it. Works offline. "Next" and "repeat" are large buttons and the volume keys. | M |
| US-603 | As a tailor I see the plan clearly at arm's length. | Plan view with pieces numbered in cutting order, the current piece highlighted, high contrast, readable at 1 m. | M |
| US-604 | As a tailor I use the app in my language. | English and Hindi in Round 2; Kannada for the Final. Icons and numbers carry the meaning; no screen depends on a paragraph of text. | M (EN, HI), F (KN) |
| US-605 | As a tailor I am guided point by point through the camera. | With sticker tags on the cloth, holding the phone close shows the next point to chalk; position error within 1.5 mm† on the test rig. | F |
| US-606 | As a tailor I check my chalk before cutting. | On plain cloth, a photo of the chalked outline is compared with the plan and the deviation reported. | F |

## E7. After every cut

| ID | Story | Acceptance criteria | Pri |
|---|---|---|---|
| US-701 | As a tailor I re-check after each cut with one photo. | The new photo is read; removed areas are matched to planned pieces and marked done; the remaining pieces are re-solved on the remaining cloth. Photo to answer under 2 s on a flagship and 5 s on a mid-range phone†. | M |
| US-702 | As a tailor I re-check when I find a new flaw. | Adding a flaw re-runs the engine without a new photo. | M |
| US-703 | As a tailor I am stopped if the plan is stale. | Before any instruction after a pause, the current outline is aligned to the plan's; if the shape differs by more than half the guard band the app asks for a new photo. A rigid slide of the cloth does not trigger it. | M |
| US-704 | As a tailor I am told if a cut strayed. | The cut-out is compared with the planned piece; deviation over the guard band is reported with where and by how much. Round 2 if time allows; otherwise the first item at the Final. | S |
| US-705 | As an owner I must re-approve a changed plan. | If a re-plan changes the option or adds a join, instructions lock until a new approval. | M |

## E8. Trust, transparency and performance

| ID | Story | Acceptance criteria | Pri |
|---|---|---|---|
| US-801 | As a judge I can see what the phone actually did. | A run log per order: capture checks, residual, guard band, capture mode, model, backend used and share of nodes delegated, timings, solver nodes, verdict. Viewable in the app. | M |
| US-802 | As a judge I can compare AI on and off. | The same cloth captured in AI, classic and manual modes shows seconds, taps and outline error for each. | M |
| US-803 | As a tailor the app works with no signal. | The manifest has no internet permission. Every feature works in aeroplane mode from a fresh install. | M |
| US-804 | As a tailor on a modest phone I still get the same answer. | Backend falls from NPU to GPU to CPU with the reason logged; the verdict for a given input is identical on every backend and device. | M |
| US-805 | As the team we stay cool and light under HackTracker. | Camera bound only on the capture screen; no inference on preview frames; models released when idle; 15-minute session within the budgets in the performance doc. | M |
| US-806 | As a tailor I never lose an order to a crash. | Every step is saved as it completes; reopening the app resumes the order at the last step. | M |
| US-807 | As the team we know the phone at the Final in the first hour. | A probe screen lists SoC, RAM, page size, camera capabilities, backends that pass the self-test and speech voices. | M |

## E9. Setup and accessibility

| ID | Story | Acceptance criteria | Pri |
|---|---|---|---|
| US-901 | As a first-time user I reach my first verdict quickly. | From install to a verdict on a practice cloth in under 10 minutes with the kit already printed, through a language choice and a short guided setup (kit, table survey, first capture). | M |
| US-902 | As a tailor with chalk on my hands I can operate it. | Touch targets at least 56 dp; the cutting flow is usable with one thumb; no gesture is required that a button does not also do. | M |
| US-903 | As a user with weaker eyesight I can read it. | Text scales with the system setting to 200% without clipping; verdicts are distinguished by word and shape as well as colour. | M |
| US-904 | As a tailor I can try it with no kit. | A built-in practice cloth lets every screen be explored without a camera. | S |

## Story map by release

| Release | Stories |
|---|---|
| Round 2 prototype (20 Dec) | All M, plus S where the test passes: US-309 (princess), 408, 409, 410, 704, 904 |
| Final (26–27 Dec) | F: US-210, 211, 311, 604 (Kannada), 605, 606, plus anything S not yet done |
| Pilot (from Jan 2027) | L: US-108, 309 (katori), 310, and the Later items in the PRD |
