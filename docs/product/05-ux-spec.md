# UX specification

Status: draft v1, 17 Dec 2026.

Screens, states, flows, copy and rules for the One Last Cut Android app (Kotlin, Jetpack Compose). Build from this together with the [PRD](04-prd.md), the [user stories](03-user-stories.md) and the [system architecture](../architecture/01-system-architecture.md). Visual mock-ups come later and must not contradict it. No tailor has been interviewed yet; items that interviews could change are listed in section 14.

## 1. Who the interface is for

The operator is the cutting master (P2): chalk on his hands, tape round his neck, cloth on the table, working in inches. He reads numbers and diagrams more readily than paragraphs. The phone is often propped at the table edge, not held. At one moment, approval, the screen is turned to the customer (P3), who may read English better than he does, or the reverse. The owner (P1) uses the records and the card.

## 2. Design principles

| # | Principle | What it means on screen |
|---|---|---|
| 1 | **A number and a diagram, not a sentence** | Every answer is a figure with its unit and a drawing of where it applies. Text is a label, never an explanation the tailor must read to act |
| 2 | **His units, his edges** | Inches to the eighth by default. Distances are always "from the fold / selvedge / border", the edges he chalks from |
| 3 | **One thing to do next** | Each screen has one primary action, bottom right, within thumb reach. Secondary actions are smaller and never compete |
| 4 | **Hands busy, eyes away** | Large targets (56 dp minimum), speech for marking, hardware keys for next and repeat, no gesture without a button |
| 5 | **Readable at arm's length** | Answer screens are dark with large high-contrast numerals, readable at 1 m from a propped phone |
| 6 | **Refuse plainly** | A refusal names one cause and one action. Never a degraded answer, never an error code alone |
| 7 | **Show the basis** | Every verdict carries one line saying what it rests on: grid, margin, photo error, capture mode, partial or full cloth |
| 8 | **The customer decides the irreversible** | Nothing cuttable is shown to the tailor until the customer has approved; joins are drawn, named and placed on the body before she taps |
| 9 | **Nothing is lost** | Every step is saved as it completes; reopening returns to the same screen with the same data |
| 10 | **Correctable everywhere** | Anything the phone read or drafted has an edit control on the same screen; edits are recorded and counted |

## 3. Information architecture

### 3.1 Screen list

| ID | Screen | Reached from | Order state |
|---|---|---|---|
| S01 | Language | First launch | none |
| S02 | Kit: print and check | S01, Settings | none |
| S03 | Table survey | S02, Settings | none |
| S04 | First verdict (practice) | S03 | none (practice order) |
| S05 | Home: orders | Launch | any |
| S06 | Customer notice | S05 "New order" | Intake |
| S07 | Capture | S06, S16, S15 | Intake, Cutting |
| S08 | Cloth reading | S07 | Read |
| S09 | Order entry | S08 | Read → Ordered |
| S10 | Pieces review | S09 | Ordered |
| S11 | Option board | S10 | Decided |
| S12 | Option detail and compare | S11 | Decided |
| S13 | Customer approval | S12 "Show customer" | Decided → Cutting |
| S14 | Approval card | S13, S18 | Cutting |
| S15 | Marking guidance | S14 "Start marking" | Cutting |
| S16 | Re-check result | S07 (re-check mode) | Cutting |
| S17 | Cut verification | S16 | Cutting |
| S18 | Order timeline | S05, any order screen | any |
| S19 | Yardage advisor | S05 | none (no cloth) |
| S20 | Settings | S05 | none |
| S21 | Run log | S18, S20 | any |
| S22 | Probe | S20 | none |
| C1 | Refusal panel (component) | any stage | unchanged |
| C2 | Verdict badge (component) | S04, S11, S12, S14, S16 | n/a |

### 3.2 Navigation and the order state machine

The order state machine in the system architecture decides which screens can open. The Mermaid below shows screens as nodes and states as groups.

```mermaid
flowchart TB
  subgraph Setup[First run, once per shop]
    S01[S01 Language] --> S02[S02 Kit] --> S03[S03 Table survey] --> S04[S04 First verdict]
  end
  S04 --> S05
  S05[S05 Home: orders] -->|New order| S06
  S05 -->|How much cloth?| S19[S19 Yardage]
  S05 --> S20[S20 Settings] --> S21[S21 Run log] & S22[S22 Probe] & S02 & S03
  S05 -->|open order| S18[S18 Timeline]
  subgraph Intake
    S06[S06 Customer notice] --> S07[S07 Capture]
  end
  subgraph Read
    S08[S08 Cloth reading]
  end
  subgraph Ordered
    S09[S09 Order entry] --> S10[S10 Pieces]
  end
  subgraph Decided
    S11[S11 Option board] <--> S12[S12 Option detail]
    S12 -->|Show customer| S13[S13 Customer approval]
  end
  subgraph Cutting
    S14[S14 Approval card] -->|Start marking| S15[S15 Marking] -->|piece cut| S07b[S07 Capture, re-check] --> S16[S16 Re-check] --> S17[S17 Cut verification]
    S16 -->|plan unchanged| S15
  end
  S07 -->|photo accepted| S08 --> S09
  S10 -->|Check this cloth| S11
  S11 -->|change order| S09
  S13 -->|approved| S14
  S13 -->|refused| S11
  S16 -->|option changed or join added| S11
  S16 -->|all pieces cut| S18
  S16 -->|nothing fits, tailor stops| S18
  S18 --> S14 & S21
```

Navigation rules (there is no bottom bar; order screens carry a top bar with the order label, state and a timeline button):

1. Back never undoes an event. It moves to the previous screen of the same state; leaving a state needs that state's own action (for example "Change order" on S11, which returns the order to Ordered and records it).
2. S15 cannot be opened unless the order is in Cutting. Any link to it from an order in another state lands on the screen for that state with the lock reason shown.
3. Opening an order resumes at the screen for its current state and step (FR-10).

## 4. The verdict language

Five verdicts, each with a word, a shape and a colour, so that none relies on colour (US-903). Shapes differ in outline as well as fill so they read in greyscale and at small sizes.

| Verdict | Word (EN) | Word (HI) | Shape | Colour role | Haptic on arrival |
|---|---|---|---|---|---|
| Fits | FITS | फ़िट है | Filled circle with a tick | verdict-fit (green) | one short pulse |
| Fits with one join | FITS WITH 1 JOIN | 1 जोड़ से फ़िट | Circle with a tick, crossed by a stitched line | verdict-join (blue) | two short pulses |
| Too tight | TOO TIGHT | बहुत तंग | Hollow triangle with an exclamation mark | verdict-tight (amber) | one long pulse |
| No fit | NO FIT | फ़िट नहीं | Filled square with a cross | verdict-nofit (red) | one long pulse |
| Unresolved | NOT DECIDED | तय नहीं | Hollow dashed circle with a question mark | verdict-open (grey) | none |

"Unresolved" is the engine's word; the screen says NOT DECIDED because the tailor does not say "unresolved". TOO TIGHT and NO FIT are different claims: NO FIT is a proof that no layout exists at any position; TOO TIGHT means none was found with the safety margin on the grid used (solver spec, section 1). Both offer the smallest change that fits and the allowed joins. Marking is never unlocked from TOO TIGHT. The Hindi words are drafts (decision 0016).

Under every verdict, wherever it appears, one line states the basis (FR-04). It is never hidden behind a tap.

| Field | Example | Shown as |
|---|---|---|
| Search grid | 5 mm grid | always |
| Turns allowed | turns 0° 180° (or "no turning" when one-way) | always |
| Margin (guard band) | margin 6 mm | always |
| Photo error | photo error 1.2 mm | always |
| Capture mode | AI read / classic read / hand traced | always |
| Partial | PART OF CLOTH | only when partial, in bold |

Copy: `5 mm grid · turns 0° 180° · margin 6 mm · photo error 1.2 mm · AI read`

At 200% text scale the line wraps; it is never truncated. Tapping it opens the run log entry for that verdict (S21).

Secondary figures beside a verdict:

| Verdict | Figure | Copy |
|---|---|---|
| FITS | smallest clearance | `Room to spare: ⅜ in` |
| FITS WITH 1 JOIN | where the join sits | `Join: under the left arm` |
| TOO TIGHT | what it means and what is running | `No safe layout found · checking finer` then `May fit with less margin` or NO FIT |
| NO FIT | shortfall and rule | `Short by 1⅝ in · sleeve length` |
| NOT DECIDED | why | `Ran out of time` |

## 5. The refusal pattern (C1)

One cause, one action. A refusal is a panel that replaces the answer area of the current screen (not a pop-up), with an icon, a cause line, an action line, one primary button that performs or starts the action, and at most one secondary button. The cause names the specific thing ("marker T3"), using the names T0 to T5 printed on the kit. On S07 the affected marker or region is also highlighted on the live view. Nothing measured from a refused input is shown (FR-03).

| Stage | Cause | Cause line (EN) | Action line (EN) | Primary button | Secondary |
|---|---|---|---|---|---|
| Survey | Residual too large | `Distances don't agree` | `Left block does not agree. Measure four more.` then `Measure T3–T0 again` (names the one reading) | `Re-enter T3–T0` | `Show diagram` |
| Survey | Check bar off-scale | `Sheet printed at 97%` | `Reprint at 100% (no "fit to page")` | `Share PDF again` | `I have a kit` |
| Capture | Tag hidden | `Marker T3 is hidden` | `Move the cloth corner off marker T3` | (auto-retries) | `Use 5 markers` only if 5 visible |
| Capture | Angle too steep | `Phone too low` | `Raise the phone or step back` | (auto-retries) | none |
| Capture | Shake | `Phone moving` | `Hold still; rest elbows on the table` | (auto-retries) | none |
| Capture | Blur | `Photo not sharp` | `Tap the cloth to focus; more light` | (auto-retries) | none |
| Capture | Exposure | `Too dark` / `Too bright` | `Add light` / `Move the lamp away` | (auto-retries) | none |
| Capture | Glare | `Shine on the cloth` | `Block the light or turn the lamp` | (auto-retries) | none |
| Capture | Cloth outside frame | `Cloth goes past the markers` | `Pull the cloth inside, or take part of it` | `Take part only` | none |
| Rectify | Tag size or position inconsistent | `Marker T5 is lifted or moved` | `Flatten and re-tape marker T5` | `Take photo again` | `Re-survey table` |
| Reading | Low contrast | `Cloth edge hard to see` | `Put the dark mat under it, or trace by hand` | `Trace by hand` | `Try classic read` |
| Reading | Outline ambiguous | `Not sure where the cloth ends` | `Tap once on the cloth` | `Tap the cloth` | `Trace by hand` |
| Drafting | Implausible value | `Bust 63 in looks wrong` | `Check bust` | `Fix bust` | `It's correct` (recorded) |
| Drafting | Inconsistent pair | `Waist is more than bust + 6 in` | `Check waist and bust` | `Fix waist` | `It's correct` |
| Solver | Budget exceeded | NOT DECIDED badge: `Ran out of time` | `Try again with more time, or a coarser grid` | `Try longer` | `Use a coarser grid` (the result shows `Checked on a coarser grid`; the grid size is in the basis line) |
| Stale plan | Shape changed | `The cloth has changed since the photo` | `Take a new photo before marking` | `Take photo` | none |
| Model | Checksum mismatch | `AI reader is damaged` | `Using classic read for now` | `Continue` | `Details` (S21) |
| Model | No backend passes | `AI reader can't run on this phone` | `Using classic read; AI mode is off` | `Continue` | `Details` (S22) |
| Approval gate | Not approved | `Waiting for the customer's OK` | `Show the customer, or record her reply` | `Show customer` | `Record reply` |

Capture refusals clear themselves when the cause goes; the panel then shrinks to the gate strip. Model refusals are the only ones that let work continue, because the fallback is real and logged (FR-07); the top bar then shows `Classic read` until AI is restored.

## 6. Screens

Each screen lists: purpose; content; primary action; states; stories; key copy. Layout sketches are schematic: they fix order and grouping, not proportions.

### S01 Language

Purpose: choose the interface language before anything else. Content: two large tiles, `English` and `हिन्दी` (Kannada added for the Final), each written in its own script, with a speaker button that plays a sample sentence. Primary action: tap a tile. States: none. Stories: US-604. Copy: title `Language / भाषा`.

### S02 Kit: print and check

Purpose: get a correctly printed marker kit on the table. Content: a diagram of the table with six markers named T0 to T5 (T0, T1, T2 along the near long edge, T3, T4, T5 along the far edge, each left to right) and the dark mat; a share button for the marker PDF; a check step that photographs the printed 100 mm bar. The same check captures the camera profile (UC-01).

Primary: `Check print`. States: checking (`Measuring the bar…`); passed (`Print is correct`); refused (check bar off-scale, section 5); no printer (secondary link `No printer?` explains a supplied kit and opens S19, which needs no kit). Stories: US-101, US-901. Copy: `Print at 100%. Turn off "fit to page".`

### S03 Table survey

Purpose: record the tape distances between the six markers once per table. Markers are named T0, T1, T2 along the near long edge (left to right) and T3, T4, T5 along the far edge (left to right). Content: a diagram of the six markers; the tailor enters eleven tape distances one at a time, each shown highlighted on the diagram, in the shop unit (millimetres or inches; this is a tape reading and the app converts). Left block: T0–T1, T1–T4, T4–T3, T3–T0, then diagonals T0–T4 and T1–T3. Right block: T1–T2, T2–T5, T5–T4, then diagonals T1–T5 and T2–T4. A "how to measure" picture shows the tape from centre dot to centre dot. If the check fails, the screen says which block does not agree (`Left block does not agree`) and asks for four more distances (T0–T2, T3–T5, T0–T5, T2–T3), then names the one reading to re-measure. Result: `Survey good` or a refusal naming the distance to re-measure. Primary: `Save table`. States: entering (`Distance 4 of 11`), solving (under 1 s, no spinner shown), saved, refused. Stories: US-102. Copy: field labels are the marker pair (`T0–T1`); hint `Centre dot to centre dot`.

### S04 First verdict

Purpose: reach a verdict in under ten minutes from install (US-901). Content: choice of `Use practice cloth` (built in, no camera, US-904) or `Photograph a cloth`; then the normal flow with a fixed sample order (size M, elbow sleeve), ending on S11 with a banner `Practice order. Not saved as a customer order.` Primary: `Try it`. Stories: US-901, US-904.

### S05 Home: orders

Purpose: find an order and start a new one. Content: a list of order rows; each shows the order label, the garment, a state chip and the next action. A large `New order` button at the bottom; `How much cloth?` beside it.

State chips, in the shop's words: `NEW`, `CLOTH READ`, `ORDER ENTERED`, `OPTIONS READY`, `WAITING FOR OK`, `APPROVED` (state Cutting, no piece cut yet), `CUTTING n of N`, `DONE`, `STOPPED`. Empty state: a drawing of the table and `No orders yet` with `New order` and `Try practice cloth`. Stories: US-508, US-806.

### S06 Customer notice

Purpose: record the customer's agreement before the first photo (US-507, privacy doc). Content: one sentence, large, in the customer's chosen language (toggle at top); an order label field (first name or number); a tick. Primary: `Agreed, take photo` (enabled once ticked). Copy:

- EN: `We will photograph your cloth and note its marks. It stays on this phone, unless we share an approval card. We delete it when you ask, but a shared card stays with whoever has it.`
- HI: `हम आपके कपड़े की फ़ोटो लेंगे और उसके दाग़ नोट करेंगे। यह इसी फ़ोन में रहेगा, सिवाय मंज़ूरी कार्ड के अगर हम उसे साझा करें। आप कहें तो हम इसे मिटा देंगे, पर साझा किया गया कार्ड जिसके पास है, उसी के पास रहेगा।`

### S07 Capture

Purpose: get one measured photo without the tailor judging it. Landscape, held from the table's long edge. Camera runs only here (US-805). Content: live view with marker outlines; a gate strip of seven blocking indicators; a lock ring; a manual shutter button.

```
+------------------------------------------------------------+
| [live view: cloth, markers T0-T5 boxed green/red]            |
|                                                            |
|  MARKERS 6/6  CLOTH IN  ANGLE OK  LIGHT OK  NO SHINE       |
|  STILL  SHARP     (each: tick-in-circle when met, hollow)  |
|  Tilt: raise the near edge a little   (coaching, never blocks) |
|                                  ( lock ring fills 0.5 s ) |
| [Part of cloth]   [Hand trace]       (o) shutter  [  Back  ] |
+------------------------------------------------------------+
```

Gates, in priority order: C1 markers (≥ 5 of 6), C2 cloth inside the frame, C3 viewing angle (≤ 40°), C4 tilt (coaching text only, never blocks), C5 exposure (`Too dark` / `Too bright`), C6 under 1% glare, C7 steady, C8 sharp (US-103, thresholds from decision 0004). When C1, C2, C3, C5, C6, C7 and C8 are all met the ring fills over 0.5 s, then the shutter fires by itself with the lock haptic. A manual shutter button is always present, smaller than the auto-shutter indicator. A manual photo goes through exactly the same rectification audit and refusals as an automatic one and is recorded as manual. There is no way to accept a refused photo: no `Take anyway`, no override. States: searching (indicators hollow); one gate failing for more than 3 s (refusal panel with that one cause; if several fail, the first in strip order); capturing (`Hold…`); processing (`Measuring…`, under 2 s target); refused after capture (rectify refusals); accepted → S08. Re-check mode (from S15) is the same screen with title `Photo after cut` and the cut pieces outlined on the live view. Partial: `Part of cloth` sets the order partial and labels every later screen and the card (US-107). Stories: US-103, US-104, US-105, US-106, US-107, US-208, US-805.

### S08 Cloth reading

Purpose: everyone sees and agrees what the phone read before any order. Dark surface. Content: the rectified cloth (top-down, measured) with overlays, and a row of six check items worked through in order. Each item shows what was read and a one-tap confirm or fix.

```
+--------------------------------------+
| Cloth  42 x 31½ in  [Photo check passed] |
|  [rectified cloth, outline drawn,    |
|   border band hatched, holes, flaws] |
|  ✓ Outline      [Fix]                |
|  ? Border: bottom edge, 3¼ in [Yes][No]
|  ✓ Holes: 1 cut-out                  |
|  + Marks: 0   [Add mark]             |
|  ? Repeat: 4⅛ in across, 6 in down   |
|  ✓ Grain along selvedge  [One-way]   |
|                       [ Cloth OK ]   |
+--------------------------------------+
```

| Item | Read by | Tailor's control | Copy |
|---|---|---|---|
| Outline | AI, classic or hand | `Fix`: corner handles plus arrow nudge buttons (⅛ in per press), add-a-tap, `Trace by hand` | `Outline` |
| Border | candidate band per edge | `Yes` / `No` per edge; width shown in inches | `Border on this edge? 3¼ in wide` |
| Holes (existing cut-outs) | AI or classic, over 4 cm² | remove or add | `Cut-outs: 1` |
| Marks (flaws) | tailor, with customer | `Add mark`: tap for a circle, or draw; note field with quick chips `stain`, `hole`, `weak`, `burn`, `other` | `Marks on the cloth` |
| Repeat | autocorrelation | accept, type a value, or `No regular repeat` | `Print repeats every 4⅛ in across, 6 in down` |
| Grain and direction | default along selvedge | `One-way print` toggle | `One-way: pieces won't be turned` |

The header shows overall size, a `Photo check passed` chip (the photo error figure is in the basis line) and the capture mode. Low edge certainty is drawn as a wider, softer outline on that segment, with a legend `Wider line: less sure here, more margin left`. Primary: `Cloth OK` (enabled when border and repeat are answered). States: reading (`Reading the cloth…` with the photo visible; target under 2 s); refused (reading refusals); edited (a small `Edited 2×` note in the header; FR-09). Marks added here are the intake condition record and are timestamped (US-506). Stories: US-201 to US-209, US-506.

### S09 Order entry

Purpose: the order the engine will check. Three short sections on one scrolling screen, each collapsible once filled.

1. **Style**: tiles with a line drawing: `Plain blouse (darts)`; `Princess cut` when its template passes (S).
2. **Measurements** in the order tailors take them: bust, waist, shoulder, blouse length, sleeve length, sleeve round, armhole, front neck, back neck. A custom number pad with `¼ ½ ¾` keys and a unit toggle; quarter-inch steps (US-301). Each field shows a small body diagram with the measured line. Implausible values are flagged inline under the field with the drafting refusal copy, before drafting (US-303).
3. **Choices**: sleeve (`Short`, `Elbow`, `¾`, `Full`, or the measured length); border goes on (multi-select: `Sleeve hem`, `Back hem`, `Neck piping`, `None`); ways of folding the shop uses (all on by default, set once in shop settings and shown here as one line: `One fold`, `Both edges to centre`, `Strip for sleeves`, `No fold`); `Box only (I draft my own curves)`; joins allowed (three switches, on by default, each with a body diagram: `Centre back`, `Under the arm`, `Inside sleeve`); motif placement (S) as `Centre a motif` which opens a tap-on-cloth picker.

Primary: `Draw pieces`. States: incomplete (button disabled, missing field outlined and named: `Add armhole`); flagged value; restored from a draft. Measurements can be copied from a previous order of the same customer (`Same as last time`). Stories: US-301, US-303, US-306, US-307, US-308, US-309, US-409.

### S10 Pieces review

Purpose: the tailor sees the drafted pieces as he would draft them, before any check. Content: back (half, fold edge marked), front (half, fold edge marked), sleeve pair (shown as a mirrored pair), each with seam line (solid) and cut line (dashed), the fold edge drawn as a double line, and the bounding size in inches. Allowances shown per edge on tap. Each piece has `Adjust`: steppers for length and width at named points (⅛ in per press), no dragging required (US-305, US-902). Primary: `Check this cloth`. States: drafting failed (drafting refusal naming the field); adjusted (`Adjusted` tag on the piece, recorded). Stories: US-302, US-304, US-305, US-306, US-308.

### S11 Option board

Purpose: every version of this order this cloth can make. Dark surface. Content: the order as asked at the top with a large verdict badge and the basis line; below, variant rows that arrive as each solve finishes; then the smallest changes that fit.

```
+--------------------------------------+
| AS ASKED: full sleeve, border on hem |
|  [■×] NO FIT   Short by 1⅝ in        |
|        sleeve length                 |
|  5 mm grid · 0°180° · margin 6 mm · …  |
|--------------------------------------|
| OTHER WAYS THIS CLOTH CAN GO         |
|  [●✓] Elbow sleeve        ⅜ in spare |
|  [◐✓] Full sleeve + join  under arm  |
|  [●✓] Border on back      ¼ in spare |
|  [◌?] No fold             checking…  |
|--------------------------------------|
| SMALLEST CHANGE THAT FITS            |
|  Shorten sleeve by 1¾ in             |
|              [Change order] [ Open ] |
+--------------------------------------+
```

Each row: badge, a short name built from the choices that differ from "as asked", and the key figure from section 4. A miss under one folding scheme reads `Does not fit with one fold` (naming that scheme), never `NO FIT`; `NO FIT` appears only when the flat (no fold) search is complete. Rows are ordered: FITS, then FITS WITH 1 JOIN, then NOT DECIDED, then NO FIT by smallest shortfall. A thumbnail of the layout appears on rows that fit; rows that do not fit never show a layout (FR-01). Primary: tap a row → S12. States: computing (as-asked badge shows `Checking…` with a progress count `3 of 7 done`; rows fill in; nothing is guessed); all no fit (header reads `This cloth can't make this order as asked` and the relaxations section moves to the top); not decided (retry buttons from section 5); fallback active (`Checked on a coarser grid` as the status on each affected row, with the grid size in its basis line). Stories: US-401 to US-407, US-404, US-408.

### S12 Option detail and compare

Purpose: show one option on the customer's own cloth. Two views, switched by a two-segment control:

- `On the cloth`: the rectified cloth with the pieces placed, numbered in cutting order, the fold line, the border band and marks; remnant outlined (`Left over: 14 x 9 in`).
- `As the blouse`: the cut pieces filled with their own pixels, arranged as a flat front view and a flat back view of the blouse, so the border on the sleeve hem and the motif on the back are visible where they will be worn (US-501, W3).

A join, if any, is drawn as a stitched line on the piece and on the body diagram, with `Join: under the left arm. Hidden when the arm is down.` Compare: `Compare` picks a second option; the two show side by side in landscape, one above the other in portrait, with views in step. Primary: `Show customer`. Secondary: `Back to options`. States: rendering (pieces appear as outlines first, then fill). Stories: US-501, US-502, US-406, US-408, US-409.

### S13 Customer approval (customer-facing)

See section 7.

### S14 Approval card

Purpose: the record the shop keeps and shares. Content: the card as it will be shared (section 7.4), a chain status line, and actions. Primary: `Start marking` (only if approved). Secondary: `Share card`, `Share as PDF`. States: approved in shop; awaiting remote reply (card watermarked `NOT YET APPROVED`; primary is `Record her reply`, which offers `Approved remotely` or `Refused` with a note field, recorded as its own event, US-505); refused (returns to S11). Chain status copy: `Record intact` or `Record changed after event 5` (US-503). Stories: US-502 to US-506.

### S15 Marking guidance

Purpose: the tailor marks the cloth the way he always does, hearing each distance. Dark surface, works propped in either orientation, one thumb. A stale-plan check runs before the first step and after any pause of more than 10 minutes (untested starting value); a rigid slide passes silently, a changed shape shows the stale-plan refusal (US-703).

```
+--------------------------------------+
| Piece 1 of 4 · BACK (on fold) · 2/7  |
|  [plan: cloth, fold, piece 1 bright, |
|   others dim, arrow from fold]       |
|                                      |
|        4⅜ in                         |
|   from FOLD, along BORDER            |
|                                      |
| [Add mark]               [Box only]  |
| [  Repeat  ]        [    Next     ]  |
+--------------------------------------+
```

Sequence: first the fold (for `One fold`: `Fold selvedge to selvedge. Fold on your left.` with a diagram; the other schemes have their own fold diagram), then for each piece the starting corner as distances from fold, selvedge and border, then the piece's drafting points (US-601). The large number is the distance to the eighth; the reference edge words are capitalised and match the colour-and-pattern of that edge on the plan (fold: double line; selvedge: solid; border: hatched). In box mode each piece is one step: its rectangle's corner and size. At the end of a piece: `Cut piece 1, then take a photo` with `Take photo` as primary. Controls: `Next` (largest, bottom right), `Repeat` (bottom left), volume-down = next and volume-up = repeat when enabled. `Add mark` records a newly found flaw and re-runs the engine without a photo (US-702). Locked state (not approved, or approval invalidated): the refusal panel for the approval gate replaces the whole body. Stories: US-601 to US-603, US-702, US-703, US-705, US-902.

### S16 Re-check result

Purpose: after a cut, say whether the order still exists. Content: the new photo with removed areas matched to planned pieces (`Piece 1 found, marked cut`); the verdict for the remaining pieces with its basis line. Outcomes and copy:

| Outcome | Header | Primary |
|---|---|---|
| Same plan still fits | `Still fits. Next: piece 2` | `Continue marking` |
| Fits, but layout moved | `Still fits, pieces moved` | `Continue marking` (new steps) |
| Needs a different option or a join | `Plan must change. Customer must OK it again.` | `See options` (S11); marking locks (US-705) |
| Nothing fits | `The rest no longer fits` | `See options` (relaxations); `Stop this order` |
| All pieces cut | `All pieces cut` | `Finish` |
| Cut not found | `Can't find the cut` + refusal pattern | `Take photo again` |

Target under 5 s from shutter (US-701). Stories: US-701, US-704, US-705.

### S17 Cut verification (Should)

Purpose: early warning before stitching. Content: the planned piece outline over the hole it left; deviations over the margin highlighted on the edge where they occur. Copy: `Piece 1 matches within ⅛ in` or `Piece 1: ⅜ in inside the line at the armhole`. Primary: `OK`. Stories: US-704.

### S18 Order timeline

Purpose: the order's history and records. Content: vertical list of events, newest at the bottom, each with an icon, time and one line: `Notice agreed`, `Photo taken (AI read)`, `Marks: 2`, `Order entered`, `Options checked`, `Approved in shop`, `Piece 1 cut`, `Plan changed`, `Approved again`. Tapping an event opens its snapshot. Actions: `Check record` (chain verification), `Share card`, `Export PDF`, `Run log`, `Delete order`. Stories: US-503, US-506, US-508, US-806.

### S19 Yardage advisor (Should)

Purpose: how much cloth to buy, no camera. Content: measurements (or `From an order`), style and choices as in S09, cloth width chips (`36 in`, `44 in`, `58 in`, other), repeat (`None` or a value), border (yes or no). Result, large: `1.1 m of 44-inch cloth, with one fold`. It assumes the simplest folding scheme that fits and names it, with the basis line. Primary: `Share`. Copy: lengths in metres rounded up to 0.05 m, because cloth is sold by the metre. Stories: US-410.

### S20 Settings

| Group | Items | Copy |
|---|---|---|
| Shop | shop name (on card), table survey, kit check | `Shop name on cards` |
| Language | app language; customer language (default same) | `Customer sees` |
| Units | inches (eighths) or centimetres | `Inches` / `Centimetres` |
| Allowances | side, shoulder, armhole, neck, hem; defaults 1½, 1, ½, ½, 1½ in | `Inlay` |
| Cutting | ways of folding: four switches (`One fold`, `Both edges to centre`, `Strip for sleeves`, `No fold`), all on by default, at least one stays on; box only | `Ways of folding` |
| Capture mode | AI read, classic read, hand trace | `How the cloth is read` |
| Voice | speak steps on/off, speed, volume keys as next/repeat | `Speak each step` |
| Records | keep for (default 12 months), delete one order, delete all | `Delete all orders` |
| For judges and support | run log, probe, third-party licences, limits of the record | `Run log`, `Phone check` |

Delete flow: a screen stating the count and that it cannot be undone, plus `Cards already shared on WhatsApp are not deleted.` Confirm with a typed or held button (`Hold to delete 23 orders`). Stories: US-208, US-304, US-507, US-604, US-801, US-807.

### S21 Run log

Purpose: what the phone actually did, per order. Content: grouped by step; each entry lists capture gates passed, residual, guard band, capture mode, model, backend and share of nodes delegated, timings, solver nodes and resolution, verdict, any fallback with its reason. A three-column comparison block appears when the same cloth was captured in AI, classic and hand modes: seconds, taps, outline error (US-802). Action: `Export log` (share sheet). Plain monospace numbers, no charts. Stories: US-801, US-802, US-804.

### S22 Probe

Purpose: know the phone in the first hour. Content: SoC, RAM, page size, Android version, camera capabilities (still size, focus modes), each backend with pass/fail, latency and delegated share, speech voices installed, airplane-mode check (`No internet permission`). Action: `Run self-test again`, `Export`. Stories: US-803, US-804, US-807.

## 7. The customer-facing moment (S13)

### 7.1 What changes when the phone is turned

`Show customer` switches to customer mode. The tailor's top bar, the basis details beyond its single line, run-log links and edit controls disappear. The language switches to the customer language from S06. Text grows one step; the preview fills the screen. A thin band across the top reads `For the customer` so the tailor can see at a glance which mode the phone is in.

### 7.2 Layout

```
+--------------------------------------+
| For the customer           [EN | हि] |
|  [As the blouse: front | back]       |
|  [pieces filled with her cloth;      |
|   border on sleeve hems; join drawn] |
|  Elbow sleeve · border on sleeves    |
|  Join: under the left arm (hidden)   |
|  [●✓] FITS WITH 1 JOIN               |
|  basis line                          |
|  I agree this cloth is cut this way. |
| [  Not this one  ]   [  I approve  ] |
+--------------------------------------+
```

### 7.3 Rules

1. The approve button is enabled only after both front and back views have been on screen; if there is a join, after the join has been shown highlighted for at least 2 seconds.
2. Approve and refuse are equal in size, separated by at least 24 dp, and one tap each (US-502). Approve is on the right.
3. Consent line: EN `I agree this cloth is cut this way.` HI `मैं सहमत हूँ कि यह कपड़ा इसी तरह काटा जाए।` With a join, a second line: EN `I agree to one join under the left arm.` HI `मैं बाईं बाँह के नीचे एक जोड़ के लिए सहमत हूँ।`
4. After approve: a full-screen confirmation `Approved, 4:12 pm` with the approval haptic, then the card (S14) in tailor mode.
5. After refuse: `Not approved. Choose another option.` and back to S11 with that option marked `Refused`.
6. `Share for approval` (customer not present) creates the card watermarked `NOT YET APPROVED`; marking stays locked. It is a proposal card with its own QR and short hash (06-data-model, section 4); the approval card is issued after her reply is recorded.

### 7.4 Approval card contents

| Element | Note |
|---|---|
| Shop name, order label | from settings and S06 |
| Cloth photo with the chosen option drawn | pieces numbered, fold line, border band |
| "As the blouse" front and back thumbnails | from S12 |
| Choices | style, sleeve, border placement, fold scheme |
| Join | name, position when worn, drawn; or `No join` |
| Intake marks | each mark circled and noted, from S08 |
| Verdict badge and basis line | including `PART OF CLOTH` when partial |
| Approval | `Approved in shop` / `Approved remotely: <note>` / `Refused`, with date and time |
| Record | short hash, QR of the full hash, app version |
| Limits, one line | `Recorded on this phone. Time is the phone's clock.` |

### 7.5 As built in the studio (27 Dec 2026)

The studio's plain blouse has no join and no "As the blouse" view yet, so rules 7.3.1 and 7.3.3 apply in this form:

- `Show the customer` opens a hand-over screen. The choices appear only after `I am the customer`, and an order reopened while it waits for an answer starts there too. After an answer, `Hand the phone back to the tailor` comes before any tailor screen.
- The customer sees every sleeve the planner returned. A refused or undecided one keeps its card, its reason and its basis line, and has no layout to open.
- `I approve` is enabled only when the layout has been drawn on this screen and the customer has ticked the consent line. The tick is the deliberate step: unlike a press-and-hold, it works the same with TalkBack and at large text.
- The pieces lie on the customer's own photo, untinted and cut to the measured outline, when the photo can be placed on the plan. Otherwise the picture says that it shows the entered size.
- The customer may change the language on any of these screens. On the consent screen the choice is recorded as shown again, in the new language. The tailor's language returns with the phone.

## 8. Voice

### 8.1 Pattern

Each spoken step is: **piece** (when it changes) → **distance** → **reference edges** → **verb**. One instruction per utterance, under about six seconds. Numbers come only from the engine through templated strings (decision 0012). The displayed text and the spoken text say the same thing. Speech is the team's own recorded voice, joined from clips: one per fixed fragment of a template, one per number and one per fraction word (decision 0022). A missing clip falls back to the system voice, and the run log says which voice spoke. Spoken templates stay separate from screen strings so their fragments match the recordings.

### 8.2 When the app speaks unprompted, and when not

| Speaks | Does not speak |
|---|---|
| On arriving at each marking step (S15) | Anywhere in customer mode |
| The stale-plan stop on S15 | On the option board or verdicts |
| A capture gate stuck for more than 5 s, cause only, if voice is on | On data entry screens |
| `Piece n is cut` on re-check, and a changed-plan stop | Refusals other than capture and stale plan |
| | When the phone is in silent mode, unless the tailor turned voice on for marking |

### 8.3 Controls

`Next` and `Repeat` are the two largest buttons on S15. Volume keys map to them when enabled. `Repeat` replays the current step at 0.85× speed, at the same pitch. Speaking a step never advances it; only the tailor does. Spoken `next` and `repeat` commands are a Final item with speech input (US-311).

### 8.4 Example utterances

| # | English | Hindi (Devanagari; romanised gloss for the team) |
|---|---|---|
| 1 | `Fold selvedge to selvedge. Keep the fold on your left.` | `सेल्वेज से सेल्वेज मिलाकर फ़ोल्ड कीजिए। फ़ोल्ड बाईं तरफ़ रखिए।` (selvedge se selvedge milaakar fold kijiye. fold baayin taraf rakhiye.) |
| 2 | `Back piece. From the fold, four and three-eighth inches along the border. Mark.` | `बैक पीस। फ़ोल्ड से, बॉर्डर के साथ, चार और तीन बटा आठ इंच। निशान लगाइए।` (back piece. fold se, border ke saath, chaar aur teen bata aath inch. nishaan lagaiye.) |
| 3 | `From that mark, eleven inches down. Mark.` | `उस निशान से ग्यारह इंच नीचे। निशान लगाइए।` (us nishaan se gyaarah inch neeche.) |
| 4 | `Sleeves, both layers together. Sleeve hem on the border.` | `दोनों स्लीव, दोनों परत साथ। स्लीव का हेम बॉर्डर पर।` (dono sleeve, dono parat saath. sleeve ka hem border par.) |
| 5 | `Stop. The cloth has changed. Take a new photo.` | `रुकिए। कपड़ा बदल गया है। नई फ़ोटो लीजिए।` (rukiye. kapda badal gaya hai. nayi photo lijiye.) |

Halves and quarters in Hindi use the spoken forms tailors use for money and measures: `साढ़े चार` (4½), `सवा चार` (4¼), `पौने पाँच` (4¾). Eighths are said as `बटा आठ` until interviews confirm a trade word (section 14).

## 9. Visual direction

A workshop tool: restrained, high contrast, flat, no decoration. No brand identity beyond the name in the top bar of S05.

| Aspect | Rule |
|---|---|
| Surfaces | Dark (near-black, not pure black) for answer screens: S08, S11, S12, S13, S15, S16, S17. Light for entry and records: S02, S03, S06, S09, S10, S14, S18 to S22 |
| Type | System sans (Roboto; Noto Sans Devanagari and Kannada). Tabular numerals everywhere a number is shown |
| Type scale (sp) | Marking distance 64; verdict word 32; screen title 24; figures in rows 22; body 18; labels 16; nothing below 14 |
| Fractions | Single-glyph eighths (⅛ ¼ ⅜ ½ ⅝ ¾ ⅞) beside the whole number, at the same size as the number |
| Colour roles | `surface`, `on-surface`, `accent` (current piece, primary button: one colour), four verdict roles, `edge-fold`, `edge-selvedge`, `edge-border`, `mark` (flaw). Contrast at least 7:1 for text and numbers on answer screens, 4.5:1 elsewhere |
| Cloth pixels | Never tinted, filtered or recoloured. Overlays sit on top with outlines and hatching, not fills |
| Touch targets | 56 dp minimum; `Next` on S15 at least 72 dp tall and half the screen width |
| Reach | In the cutting flow (S07 re-check, S15, S16), every action sits in the bottom 40% of the screen, primary on the right; a left-hand setting mirrors it |
| 200% text | Layouts reflow to one column; the option board becomes stacked cards; numbers and verdict words wrap but are never truncated or ellipsised; the marking distance keeps its own full-width line |
| Orientation | S07 landscape. S15, S16, S12 both. Others portrait |

## 10. Motion and haptics

Only where they carry meaning; all motion respects the system "remove animations" setting, and every meaning is also shown statically.

| Event | Motion | Haptic |
|---|---|---|
| Capture gates all met | lock ring fills over 0.5 s | none until the shutter |
| Shutter fires (capture lock) | ring closes, brief flash of the frame outline | one firm click |
| Verdict arrives | badge appears without animation | per verdict, section 4 |
| Marking step advances | number cross-fades, 150 ms | light tick |
| Stale plan or locked | panel appears without animation | two strong pulses |
| Customer approves | none | one firm pulse |

No spinners longer than 2 s without a progress count. No celebratory animation anywhere.

## 11. Localisation

| Rule | Detail |
|---|---|
| Languages | English and Hindi for Round 2; Kannada for the Final; others by pilot city |
| Strings | All in resources (`values`, `values-hi`, `values-kn`); no screen string built by concatenation. Spoken templates live in the `speech` module as fragments with numbered arguments, each fragment matched to a recorded clip (decision 0022) |
| Trade words | Kept in English and transliterated in Hindi and Kannada script: border, fold, dart, inlay, patti, piping, selvedge, sleeve, piece (decision 0016) |
| Numerals | Western digits in every language, as on the tailor's tape |
| Units | Inches to the nearest eighth by default; centimetres to one decimal as an option; metres for cloth length in the yardage advisor; millimetres only in the basis line, the run log and the probe |
| Input | Measurements in quarter-inch steps (US-301); distances displayed to the eighth (FR-08) |
| Dates and times | Locale format; 12-hour with am/pm in English and Hindi |
| Plurals and gender | Android plurals; Hindi polite imperative (`-इए` forms) throughout |
| Testing | Pseudo-locale with 40% longer strings must pass at 200% text scale with no clipping |

## 12. Accessibility checklist

- [ ] Touch targets ≥ 56 dp; S15 `Next` ≥ 72 dp tall; one-thumb cutting flow with a left-hand option.
- [ ] Every gesture (drag a vertex, pinch the plan) has a button equivalent (US-902).
- [ ] Verdicts distinguishable by word and shape in greyscale; edges by line pattern (fold double, selvedge solid, border hatched) (US-903).
- [ ] Text scales to 200% with no clipping or truncation of numbers; contrast 7:1 on answer screens, 4.5:1 elsewhere.
- [ ] TalkBack labels on all controls; the marking number is announced with its reference edges; badges announce word and figure.
- [ ] Every spoken step is also on screen and every on-screen step can be spoken; haptics are never the only signal.
- [ ] Nothing times out on the tailor; no step auto-advances; works with system animations off.

## 13. The interface must never

1. Show a layout, preview or thumbnail that has not passed exact verification with the guard band (FR-01).
2. Show marking instructions before an approval event, or after a re-plan that needs a new one (FR-06).
3. Say NO FIT for a search that did not finish (that is NOT DECIDED) or for a miss on the cautious grid alone (that is TOO TIGHT) (FR-02).
4. Hide which capture mode, backend or grid produced an answer, or fall back without saying so (FR-07).
5. Show a verdict without its basis line, or drop `PART OF CLOTH` from any screen or card of a partial order.
6. Produce any measurement from a refused photo, or offer any way to accept a refused photo.
7. Give an instruction against a plan whose cloth has changed shape.
8. Use a paragraph where a number and a diagram will do.
9. Tint or alter the cloth's pixels in a preview the customer approves.
10. Let a speech, LLM or any generated sentence carry a number that did not come from the engine.
11. Speak to the customer, or show the tailor's technical detail in customer mode.
12. Auto-advance a marking step, or approve on the customer's behalf.
13. Present a join as anything but a join, or hide where it sits when worn.
14. Claim the card is legal proof, or that the fit is guaranteed.
15. Ask for an account, a network connection or a permission other than camera (and microphone only when speech input is turned on).

## 14. Open questions for tailor interviews

| # | Question | What it would change |
|---|---|---|
| 1 | Do you fold selvedge to selvedge or along the length, and which side is the fold on? | Utterance 1, the fold diagram, the default fold edge |
| 2 | Do you say eighths of an inch? Do you use "soot" or another word for ⅛ in? | Display and spoken fractions; whether eighths are needed at all |
| 3 | Which joins do you and your customers accept, and what do you call them? | The join switches on S09, join names on cards |
| 4 | Would you show the customer the phone, or would the owner? | Who operates S13; whether customer mode needs its own language toggle |
| 5 | Where do you keep the phone while cutting: in hand, propped, on a stand? | Orientation, reach rules, volume-key mapping |
| 6 | Hindi screens: Devanagari for trade words, or Latin script? Numerals: Western or Devanagari? | Localisation rules in section 11 |
| 7 | Which measurements do you take, in what order, and with what names? | Field order and labels on S09 |
| 8 | Would you mark flaws on the phone with the customer present? | Whether marks are on S08 or a separate intake screen |
| 9 | Would you rather hear every point, or only the starting corner and draft the rest yourself? | Default between full steps and box mode |
| 10 | Would the customer sign with a finger, or is a tap enough? | Approval control on S13 |
| 11 | Is "room to spare" or "margin" the word you use for clearance? | Row copy on S11 |
| 12 | Would the customer want the card on WhatsApp, printed, or both? | Card format and sharing defaults |

## 15. Conflicts raised, all settled as this spec has them (17 Dec 2026)

The last column is now the decision. The use cases, stories, PRD, state machine and privacy document were changed to match. Since then these changed: "Folded or single layer" became the ways of folding in decision 0009; there is no Approved state (approval moves Decided to Cutting); S07 has a manual shutter that cannot bypass a refusal; S03 takes eleven distances over markers T0 to T5.

| # | Conflict | Sources | What this spec does until decided |
|---|---|---|---|
| 1 | When the consent line is ticked: before the first photo, or after it is taken | US-507 and privacy doc (before) vs UC-02 (after) | Before, on S06 |
| 2 | Whether every option needs customer approval or only one with a join | FR-06 and US-502 (every option) vs UC-07 trigger (join only) | Every option |
| 3 | After a cut leaves no fit: `Stopped`, or a new board with joins and relaxations | State machine (Cutting → Stopped) vs UC-09 (offer relaxations and joins) | Board first; `Stopped` only when the tailor chooses `Stop this order` |
| 4 | Units of shortfalls, clearance and cut deviation | FR-08 (inches default) vs concept, US-404, US-704 (mm) | Inches on screen; mm only in the basis line, run log and probe |
| 5 | Precision of measurement entry | US-301 (quarter-inch steps) vs FR-08 and US-601 (eighths) | Enter in quarters, display distances in eighths |
| 6 | Voice commands for next and repeat | UC-08 (button or voice) vs US-602 (buttons) and US-311 (speech input, Final) | Buttons and volume keys in Round 2; voice at the Final |
| 7 | Approval by tap or signature | US-502 (one tap) vs privacy doc ("tap or signature") | Tap only; signature is open question 10 |
| 8 | Hindi as Must while its decision is Proposed | US-602, US-604 (Must) vs decision 0016 (Proposed until interviews) | Build Hindi; treat wording as draft |
| 9 | Setup in "three screens" | US-901 vs UC-01 and US-102 (print, place, check, camera profile, survey) | Language picker plus three screens (S02, S03, S04) |
| 10 | Lining as an order option | UC-04 (lining is a choice) vs no story, no template piece, and joins list excluding lining substitution (0011; R4 ranks it first) | No lining option in Round 2 |

## 16. Traceability: Must stories to screens

| Story | Screen(s) | Story | Screen(s) |
|---|---|---|---|
| US-101 | S02 | US-402 | S11, S12 (FR-01 rule) |
| US-102 | S03 | US-403 | S11 (NOT DECIDED state) |
| US-103 | S07 | US-404 | S11 |
| US-104 | S07, C1 | US-405 | S11 (smallest change) |
| US-105 | S07, S08, C2 basis line | US-406 | S09, S11, S12, S13 |
| US-106 | S07 | US-407 | S11, S12 |
| US-107 | S07, all later screens, S14 | US-501 | S12, S13 |
| US-201 | S08 | US-502 | S13, S15 lock |
| US-202 | S08 | US-503 | S14, S18 |
| US-203 | S08 | US-504 | S14 |
| US-204 | S08 | US-505 | S14 |
| US-205 | S08, S15 | US-506 | S08, S14, S18 |
| US-206 | S08 | US-507 | S06, S20 |
| US-207 | S08 | US-508 | S05, S18 |
| US-208 | S07, S08, S20, S21 | US-601 | S15 |
| US-209 | S08 (wider line), C2 basis | US-602 | S15, section 8 |
| US-301 | S09 | US-603 | S15 |
| US-302 | S10 | US-604 | S01, S20, section 11 |
| US-303 | S09, C1 | US-701 | S07 re-check, S16 |
| US-304 | S10, S20 | US-702 | S15 `Add mark` |
| US-305 | S10 | US-703 | S15, C1 |
| US-306 | S09, S10 | US-705 | S16, S15 lock |
| US-307 | S09 | US-801 | S21 |
| US-308 | S09, S10, S15 | US-802 | S21 |
| US-401 | S11, C2 | US-803 | S22 |
| US-804 | S21, S22 | US-805 | S07 |
| US-806 | S05, S18 | US-807 | S22 |
| US-901 | S01–S04 | US-902 | S10, S15, section 12 |
| US-903 | C2, section 9 | | |

Should stories with a home: US-309 (S09), US-408 (S11, S12), US-409 (S09, S12), US-410 (S19), US-704 (S17), US-904 (S04).
