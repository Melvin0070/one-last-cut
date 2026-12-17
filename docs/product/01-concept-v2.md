# One Last Cut: concept v2

Status: draft v1, 17 Dec 2026. Supersedes the Round 1 brief as the product definition. Same track (Productivity), same problem, same user; the product is wider and the claim is narrower. Evidence: research files [R1](../research/R1-on-device-ai-stack.md)–[R7](../research/R7-device-platform.md).

## The product in one paragraph

A tailor photographs the customer's cloth once. The phone measures it, reads its border, print and flaws, drafts the garment from the measurements the tailor already takes, and shows **every version of the order that this exact cloth can still make**: as asked, with shorter sleeves, with the border on the back, or with one hidden join. The customer sees each option drawn on her own cloth and approves one before anything is cut. The tailor then marks the cloth the way they always have, from the fold and the border, with the phone speaking the distances. After every cut, a new photo gives a new answer.

It never shows a layout it cannot verify. "No fit" is said only when a finished search proves that no layout exists at any position; when no safe layout is found but one might exist with less margin it says "too tight"; a search that runs out of time says "not decided".

## What changed since Round 1, and why

| Round 1 brief | Concept v2 | Evidence that forced it |
|---|---|---|
| A rescue after a bad cut | **The conversation before the first cut**, on every customer-cloth order | A standard blouse piece is about 0.8 m: enough for short sleeves, tight for full sleeves, princess cuts and larger sizes. Where the border lands is "decided by the tailor's first cut" and customers rarely say (R4) |
| One verdict: fits or not | **An option board**: each variant marked fits, fits with a join, or misses by so many millimetres | The Round 1 model refused 108 of 122 cases. A refusal with no alternative is a dead end; a list of what does fit is a sale |
| Single-layer cloth, paper patterns | **Plans the way tailors cut**: cloth folded, back and front on the fold, sleeves as a mirrored pair, drafted straight onto the cloth | Direct drafting on folded cloth is the documented Indian method (R4) |
| Instructions as an overlay | **Instructions in drafting grammar**: "from the fold, 4 inches along the border; mark 11 down" | Published blouse formulas are all point-to-point tape distances from a fold or edge (R4) |
| A fixed safety margin | **A measured margin per photo and per edge**: marker residual plus the segmenter's own edge uncertainty | Raw segmentation masks are about as coarse as the 5 mm grid (R1) |
| An approval photo | **An approval card**: the option drawn on the real cloth, hash-chained, shareable on WhatsApp | No product found has one; it is what a boutique would pay for (R5, R6) |
| "Nothing checks a cut before it is made" | A narrow, defensible claim (below) | HideNest, Lectra, Gerber, Smart Tailor (R6) |

## Who it is for

First: design and upcycling boutiques, and bridal and blouse specialists, working on cloth the customer brought. Later, free: neighbourhood tailors and tailoring schools. Details in [users and use cases](02-users-and-use-cases.md) and [business and pilot](06-business-and-pilot.md).

## The three moments

| Moment | What happens | What the phone contributes |
|---|---|---|
| **1. Intake** | Cloth on the table between the markers, one photo with the customer present. Flaws are marked together | A measured plan of the cloth and a timestamped condition record |
| **2. Decide** | Measurements and style go in. The option board appears. The customer chooses and approves | A complete search under the cloth's rules; each option previewed with the cloth's own pixels |
| **3. Cut** | The tailor marks from the fold, selvedge and border, hearing the distances. After each cut, a new photo | Fold-aware instructions; a re-check of what is left; a check of each cut piece against the plan |

## Wedge bets

Each bet is a thing that existing tools do not do, tied to the rubric line it earns. Priorities: **Must** for the Round 2 prototype, **Should** for Round 2 if it passes its test, **Final** for the 30-hour build, **Later** for the pilot.

| # | Bet | What it is | Priority | Earns |
|---|---|---|---|---|
| W1 | Option board | Runs the solver over the order's variants and reports, for each, fits / fits with a join / misses by N mm, plus the smallest change that would fit | Must | Impact, innovation |
| W2 | Approval card | The chosen option and any join shown on the real cloth; customer taps to approve; hash-chained record; shared as an image or PDF | Must | Business viability |
| W3 | True-cloth preview | Each piece filled with the pixels it would be cut from, so the customer sees where the border and motifs land | Must | Impact, demo |
| W4 | Fold-aware planning | Half-pieces on a fold edge and mirrored pairs; four ways of folding tried from the simplest; NO FIT only from the flat layout, which covers every way of folding; a flaw under any layer counts | Must | Feasibility, workflow fit |
| W5 | Self-auditing measurement | Redundant markers give a per-photo residual; the guard band is set from it; the photo is refused above a limit. Every answer states its resolution and error | Must | Technical merit |
| W6 | Edge-uncertainty guard band | The segmenter's doubt about an edge widens the margin there and only there | Must | Use of AI |
| W7 | Intake condition record | Flaws marked with the customer at intake, timestamped in the same chain as the approval | Must | Business viability |
| W8 | Cut verification | After a cut, the new photo is compared with the plan: "left sleeve is 9 mm inside the line" | Should | Use of AI |
| W9 | Yardage advisor | No camera: "how much cloth of this width does this order need?" The same solver, used on every order where cloth is bought | Should | Daily use, free tier |
| W10 | Motif placement | Tap a motif on the cloth: "centre this on the back". Paired pieces get matching print | Should | Innovation |
| W11 | NPU tiled edge refinement | Boundary re-read in tiles, affordable only on the NPU; measured against the Round 2 edge | Final | Use of AI and the phone |
| W12 | Tap-to-outline flaws | A tap on a flaw outlines it with the segmenter, replacing the demo sticker | Final | Use of AI |
| W13 | Marker kit as tools | Fiducials on pattern weights and on a strip for the tailor's L-scale, so the kit is things a tailor already uses | Final / Later | Phone readiness |
| W14 | More garments | Kurti, lehenga from a sari, child's pavadai as template files, not code | Later | Market |
| W15 | Leftover ledger and training mode | The reusable remnant recorded per order; a practice mode for tailoring schools | Later | Channel |

Decided against, with reasons recorded in the decision log: an on-device LLM in the decision or instruction path (numbers must be exact; Gemini Nano is not on the iQOO 16), body measurement from photos (others do it), and automatic detection of weak fabric (found by touch and light, not by a top-down photo).

## Where the AI is necessary

The decision is exact geometry and we say so. The phone's AI does three jobs that a person would otherwise do by hand on every photo:

1. **Reads the cloth with no taps.** The marker frame gives the segmenter its prompt; it returns the outline, the border band and the holes where pieces were cut. This repeats after every cut.
2. **Tells the solver how far to trust each edge.** Where the model is unsure, the margin widens. This changes answers and can be measured.
3. **Checks each cut against the plan.** Only possible because re-capture is automatic.

Print repeat is found by autocorrelation and is labelled signal processing, not AI. The same capture is timed three ways: AI, classic computer vision, and manual tracing.

## The claim

**Say:** On an Android phone, offline, a tailor photographs a customer's one-off cloth and gets a verdict before the first cut under woven-cloth rules (grain, a border that named edges must keep, print repeat across a seam, per-edge seam allowance, fold), a set of verified alternatives, one hidden join the customer approves, marking instructions in tape distances, and a re-check after every cut. We found no product that combines these.

**Credit:** HideNest (photo, defect marking and layout on iPhone, for leather), Lectra and Gerber (grain, motif matching and defect maps in factories), Smart Tailor (blouse pieces from measurements), PacCAM and Fabricaide (does it still fit the stock I have).

**Never say:** first to lay out around defects on a phone; first to match print repeat; guarantees a fit; saves X% of fabric; legally valid approval; no competitor on Android. Counter-examples are in [R6](../research/R6-competitive-prior-art.md).

## Positioning lines

1. "Before you cut the family sari, the phone shows what it can still become."
2. "Factories have Lectra. The masterji has chalk. We put the rule book in his pocket, offline."
3. "It will say 'no fit' before it draws a pretty wrong layout. The join happens only if the customer says yes."

## Judge objections, answered

| Objection | Answer |
|---|---|
| Doesn't HideNest do this? | It lays out pieces around marked defects on photographed leather, on iPhone. No woven-cloth rules, no fold, no join or approval, no re-check after a cut |
| Isn't this Lectra? | Same rules, factory machines, production runs. Ours is one customer's cloth on a shop table |
| A good tailor does this by eye | For simple cases, yes. We claim the hard ones (border plus repeat plus a tight blouse piece) and the approval record. The pilot measures whether that matters |
| The AI is decorative | The decision is geometry. The AI reads the cloth with no taps, sets the margin where it is unsure, and checks each cut. Here are the three capture modes timed side by side |
| Tailors fold the cloth and draft on it | So does the plan. Folded mode, half-pieces on the fold, instructions from the fold |
| How often is cloth short? | We do not know yet. A 0.8 m blouse piece is tight for full sleeves and larger sizes, and the border decision arises on every order. Interview numbers go here when we have them |
| Is it accurate enough to cut from? | Measured error on this phone is X mm over one metre; the margin is twice that plus the edge uncertainty; wrong fits on the 20-case real-cloth set: N. (Filled from measurement, not estimate) |
| Will anyone pay? | Untested. The check is free; the approval record is priced below the cost of one disputed order. Stop rule stated |

## What must be true

| Assumption | Test | Kills the idea if |
|---|---|---|
| The camera measures a 1 m cloth within a margin that still leaves layouts | Steel-rule test, day one of the build | Worst error forces a margin that makes ordinary orders fail |
| Automatic reading matches a careful manual outline | 10 photos, three capture modes | It needs more correction than tracing by hand |
| Zero wrong fits on real cloth | 20-case set against hand-checked answers | Any wrong fit that cannot be fixed or scoped out |
| Tailors fold and draft as the sources say, and accept the joins we offer | Interviews with three tailors | They reject fold-mode instructions or every join |
| A boutique values the approval record | Two-week pilot | Fewer than two of three would pay |
