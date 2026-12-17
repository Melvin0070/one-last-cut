# Users and use cases

Status: draft v1, 17 Dec 2026. Personas are composites built from [R4](../research/R4-tailoring-domain.md) and [R5](../research/R5-market-business.md). No tailor has been interviewed yet; every behaviour marked (H) is a hypothesis on the interview checklist in [the field kit](../plans/06-field-kit-and-interviews.md).

## Personas

### P1. Boutique owner: the buyer

Runs a design or upcycling studio in a metro. Thirty to forty orders a month, many on cloth the customer brought: a mother's Kanjivaram, an unworn gifted sari. Sells on Instagram, talks to customers on WhatsApp Business, takes UPI. Employs one or two cutting masters. Speaks English with customers.

- **Wants:** never to ruin a cloth she cannot replace; to show the customer the result before committing; proof of what was agreed.
- **Fears:** the phone call after a blouse comes out with the border in the wrong place; a consumer complaint.
- **Pays for:** the approval record. One dispute costs Rs 7,000 to Rs 32,000 in reported awards.
- **Success:** every customer-cloth order has a signed option before the first cut.

### P2. Cutting master (masterji): the operator

Twenty-five years at the table. Drafts straight onto folded cloth with chalk and an L-scale, from eight to ten measurements, in inches. May copy a sample blouse. Reads numbers and diagrams easily; long text less so (H). Uses his own mid-range Android phone. Hindi, or the regional language, with English trade words: dart, inlay, patti, piping.

- **Wants:** to keep his method; an answer in his own units and reference edges; hands free.
- **Fears:** a gadget that slows him down or second-guesses his draft.
- **Success:** the phone confirms what he suspected in under a minute and catches the case he would have missed.

### P3. Customer: the approver

Brings an irreplaceable cloth and a picture of the blouse she wants. Does not know whether 0.8 m is enough for elbow sleeves in her size, or where the border will end up. Often not in the shop when cutting starts.

- **Wants:** to see it on her own cloth; to be asked before anything irreversible.
- **Success:** she approved exactly what she received.

### P4. Neighbourhood tailor: the free user

Home-based, self-employed, median earnings about Rs 6,000 a month. Blouse stitching at Rs 80 to Rs 350. Solves most cases by eye. Will not pay, may not print markers (H).

- **Wants:** a quick answer on the odd tight case; how much cloth to tell the customer to buy.
- **Uses:** the yardage advisor and the free check.

### P5. Tailoring instructor: the channel

Teaches drafting and cutting at a silai school or ITI. Every exercise is a layout on real cloth.

- **Wants:** a way to show why a layout fails without spoiling cloth.
- **Uses:** the free check as a teaching aid; later a training mode.

### Not for

Factory cutting rooms (Lectra and Gerber serve them), leather workers (HideNest), home sewists working from PDF patterns (the projector-sewing apps).

## Jobs to be done

| When… | I want to… | So that… |
|---|---|---|
| a customer hands me cloth I cannot replace | know before I cut whether her order fits on it | I never discover it after an irreversible cut |
| the order does not fit as asked | see what does fit and what the smallest change is | I can offer her a choice instead of a refusal |
| the border or a motif could land in several places | show her each on her own cloth | the first cut is her decision, not my guess |
| I must add a join | have her approve it before it exists | it is an agreed design choice, not a hidden repair |
| I have cut one piece or found a new flaw | know whether the rest still fits | I stop before making it worse |
| a customer asks how much cloth to buy | give an exact length for her size and style | she does not buy short |
| a customer disputes the result | show what she approved and the cloth's condition at intake | I am not blamed for what was agreed or already there |

## Journey: one customer-cloth order

| Step | Today | With One Last Cut |
|---|---|---|
| Intake | Cloth handed over; condition not recorded | One photo between the markers; flaws marked with the customer; timestamped |
| Measure | Eight to ten measurements in a book | Same measurements typed or spoken once; a sample blouse can still be used |
| Decide | Tailor judges by eye, later, alone | Option board in under a minute; customer sees each option on her cloth |
| Agree | Verbal, or nothing | Customer taps approve; card sent on WhatsApp |
| Mark | Chalk from the fold | Same, with the starting point and distances spoken |
| Cut | Irreversible; errors found afterwards | Photo after each cut; the rest re-checked; each piece compared with the plan |
| Deliver | Dispute is word against word | The approval card and intake record exist |

## Use cases

Format: actor, trigger, main flow, the alternatives that matter, and the result. Priorities match [the PRD](04-prd.md).

### UC-01 Set up the table kit (once per shop)
- **Actor:** P2. **Trigger:** first launch.
- **Flow:** print the marker sheet from the app or use a supplied kit → place the markers at the table corners → the app measures a printed check bar to confirm the print scale → a one-off capture confirms the phone's camera profile.
- **Alternatives:** printer scaled the sheet → the check bar fails and the app says by how much. No printer → order or borrow a kit; the yardage advisor still works.
- **Result:** the shop can take measured photos. **Priority:** Must.

### UC-02 Take in a cloth
- **Actor:** P2 with P3 present. **Trigger:** new order.
- **Flow:** the customer's consent line is shown and ticked → cloth flat between the markers → hold the phone from the table edge; the screen shows markers found, viewing angle, steadiness, blur and glare → the phone vibrates when the view is good and takes the photo → the measured plan appears.
- **Alternatives:** a marker hidden, glare on silk, cloth wrinkled or hanging off the table → refused with the reason and what to change. Cloth longer than the table → capture the part that will be used and say so; the plan is labelled partial.
- **Result:** a measured photo with its error figure. **Priority:** Must.

### UC-03 Confirm what the phone read
- **Actor:** P2. **Trigger:** plan shown.
- **Flow:** outline, border band and existing cut-outs are drawn on the plan → the tailor confirms which edge carries the border and which way the grain and any one-way print run → marks flaws by tapping or drawing, with the customer → the print repeat is shown as a distance, or asked for.
- **Alternatives:** outline wrong → drag a corner or add a tap; or switch to classic or manual capture. Repeat not found → enter it, or mark the print as irregular (the repeat rule is then off and the screen says so).
- **Result:** a cloth record everyone has seen. **Priority:** Must.

### UC-04 Enter the order
- **Actor:** P2 or P1. **Trigger:** cloth confirmed.
- **Flow:** choose the garment and style (plain darted blouse first) → enter measurements in inches → choose sleeve length, where the border should go → the pieces are drawn for review; any piece can be adjusted.
- **Alternatives:** a measurement is implausible → flagged before drafting. Shop uses its own allowances → set once in settings, per edge.
- **Result:** an order the engine can check. **Priority:** Must.

### UC-05 Check before the first cut
- **Actor:** P2. **Trigger:** order entered.
- **Flow:** the engine searches → the verdict for the order as asked: fits, fits with one join, no fit, or unresolved → the option board lists the variants, each with its verdict and, for a miss, by how much and which rule → the search resolution and measurement error are shown.
- **Alternatives:** unresolved → retry with a longer budget or a coarser grid, clearly labelled. Nothing fits → the smallest relaxations are listed (shorter sleeve by N mm, border on back only, allow a join).
- **Result:** a verified set of choices. **Priority:** Must.

### UC-06 Choose with the customer
- **Actor:** P1 and P3. **Trigger:** option board shown.
- **Flow:** tap an option → each piece is shown filled with the cloth it would be cut from; the border and motifs are visible on sleeve, back and front → compare two options side by side → pick one.
- **Alternatives:** customer wants a motif centred on the back → tap the motif; the board re-runs with that rule (Should).
- **Result:** a chosen option. **Priority:** Must.

### UC-07 Approve the chosen option, and any join
- **Actor:** P3. **Trigger:** an option is chosen. Every option needs approval before cutting, with or without a join.
- **Flow:** the option is shown on the cloth; if it needs a join, the join is drawn on the piece with where it sits when worn (under the arm, centre back) → the customer taps approve or refuse on the shop's phone → the approval card is created and can be shared.
- **Alternatives:** customer not present → share the card on WhatsApp; the tailor records her reply as "approved remotely" with a note; cutting stays blocked until then. Refused → back to the board without that join.
- **Result:** a hash-chained approval tied to the photo and plan. **Priority:** Must.

### UC-08 Mark and cut
- **Actor:** P2. **Trigger:** option approved.
- **Flow:** the plan says how to fold and where the fold sits → for each piece: the starting corner as distances from the fold, selvedge and border, then the piece's own drafting points → spoken step by step; "next" and "repeat" by a large button or the volume keys (by voice at the Final) → the tailor drafts and cuts.
- **Alternatives:** the cloth is moved before marking → UC-11. The tailor prefers his own draft → box mode gives only the rectangle each piece must stay inside.
- **Result:** pieces marked where the plan put them. **Priority:** Must.

### UC-09 Re-check after a cut or a new flaw
- **Actor:** P2. **Trigger:** a piece is cut, a slip happens, or a weak patch is found.
- **Flow:** new photo → the phone finds what was removed, matches it to the plan and marks those pieces done → re-solves for the remaining pieces on the remaining cloth → new verdict and board.
- **Alternatives:** the cut went outside its line → the remaining pieces are re-planned around what is actually left. Now no fit → the board returns with relaxations and joins; a new approval is needed for any change. The order is marked stopped only when the tailor chooses to stop it.
- **Result:** the tailor always knows whether the order still exists. **Priority:** Must. This is the case the product is named for.

### UC-10 Verify a cut piece
- **Actor:** P2. **Trigger:** after a cut.
- **Flow:** the difference between the planned piece and the hole it left is measured → "matches within ⅛ in" or "⅜ in inside the line on the armhole side".
- **Result:** early warning before stitching. **Priority:** Should.

### UC-11 The phone cannot vouch for the view
- **Actor:** P2. **Trigger:** the cloth's shape has changed (a corner folded, an edge lifted, a cut not in the plan), a marker has moved, or a new photo disagrees with the plan. Cloth that has only slid is followed, not refused (decision 0015).
- **Flow:** before giving any instruction the phone compares the current view with the plan photo → if they differ beyond the margin it stops and asks for a new photo.
- **Result:** no instruction is ever given against a stale plan. **Priority:** Must.

### UC-12 How much cloth to buy
- **Actor:** P4, P1, P3. **Trigger:** a customer has no cloth yet.
- **Flow:** enter measurements, style, cloth width and print repeat → the shortest length that fits and the way of folding it assumes → shareable line: "1.1 m of 44-inch cloth".
- **Result:** the right amount bought. **Priority:** Should. No camera needed.

### UC-13 Keep, show and delete records
- **Actor:** P1. **Trigger:** a question about an old order, or a request to delete.
- **Flow:** open the order → timeline of intake, plan, approval, cuts → verify the card against the record → export as PDF → delete one order or all.
- **Result:** the shop controls its records. **Priority:** Must.

### UC-14 Work without the AI
- **Actor:** P2, or a judge. **Trigger:** the model is unavailable, wrong, or switched off for comparison.
- **Flow:** choose classic or manual capture → classic uses colour and edges inside the marker frame; manual is dragging corners on the measured photo → everything downstream is unchanged → the capture time and mode are logged.
- **Result:** the product never depends on the model being right, and its value is measurable. **Priority:** Must.

### UC-15 A judge runs it
- **Actor:** a judge, with the team. **Trigger:** demo.
- **Flow:** judge picks one of two cloths and a size → one photo; the phone reads it unaided → verdict and option board → judge plays the customer and approves or refuses the join → one piece is cut → judge sticks a flaw anywhere on what is left → new photo, new answer → the team marks from the spoken distances and checks against a transparent template → a corner of the cloth is folded over; the phone must refuse (and when the cloth is only slid, it must carry on) → one capture is repeated with the AI off.
- **Result:** an unrehearsable proof. **Priority:** Must. Script in [demo, video and deck](../plans/05-demo-video-deck.md).

### UC-16 Practise without cutting
- **Actor:** P5 and learners. **Trigger:** a class exercise.
- **Flow:** photograph practice cloth → learners propose a layout by dragging pieces → the phone says which rule each placement breaks.
- **Result:** layout taught without waste. **Priority:** Later.

## Edge cases the design must answer

| Case | Behaviour |
|---|---|
| Cloth larger than the camera's field | Partial plan, labelled; or two captures stitched by the markers (Later) |
| Cloth already folded when photographed | Not supported in version 1: flaws on the hidden layer cannot be seen. The app asks for the cloth opened flat, then plans the fold |
| Glossy silk, zari glare | Capture gate refuses on glare; advice to diffuse the light. Measured tests are on matte cloth; glossy cloth is stated as a limit |
| Irregular print or brocade | Repeat rule off, stated on the answer; everything else works |
| One-way print or nap | Tailor marks it; the 180° turn is removed from the search |
| Tailor's own drafting differs from our formulas | Per-shop allowances; adjustable pieces; box mode |
| Very large size where the back on the fold exceeds half the cloth width | The board shows it as a miss by N mm and offers the centre-back seam |
| Customer changes her mind after approval | A new option needs a new approval; the old one stays in the timeline |
| Lining, and using lining where the face cloth is short | Not an order option in version 1; listed for later with the other joins tailors confirm |
| Phone runs hot or is slow | Lower accelerator, longer wait, same answer; never a different answer |
