# R4: Tailoring domain research for One Last Cut

Written 17 Dec 2026. Researcher: tailoring-domain agent. No code. Every cited fact carries a tag: **[page read]** (I fetched and read the page), **[snippet]** (search-result summary only), **[memory, unverified]** (my own knowledge, not checked). Source IDs (S1, S2, ...) resolve to URLs in the Sources section.

How the research was done, honestly: about 42 lookups against a budget of 25. Aside was not installed, so I used gstack's headless `$B`. It was contended (the first call landed on another agent's tab), so I did not touch it again and switched to WebFetch for every page read. Two PDFs (CBSE Basic Pattern Development, NIOS) were saved to the session's tool-results folder by WebFetch as binary; I did not open them, and their text is NOT used. Reddit is blocked for the search tool and Quora never surfaced, so no forum threads were read. This matters for section 6.

---

## 1. Summary and implications for the product

### What the evidence supports

1. **Direct drafting on the cloth is the standard Indian method, and the formulas are point-to-point tape distances.** A course text describes sari blouses, cholis, kameez, kalidar kurtas, salwar and churidar as cut by direct drafting, often on the final cloth [snippet, S7]. Every textbook formula I could read is a chain of "mark X inches from point A" instructions measured from a fold or an edge (S1, S2, S3, S4). So the app's tape-offset output (from the border and selvedge) is the tailor's own mental model, not an add-on. The engine can emit its answer in the same "point 1 to point 2" language.
2. **Paper patterns are not universal, even at the top end.** A Mumbai master tailor profiled by Open magazine makes paper cut-outs per client and a trial blouse before the real one [page read, S10]. So "no paper patterns" (the reviewer's claim) is true of the typical neighbourhood tailor [snippet, S7] but false of a good boutique tailor. Boutiques are our first buyer; this is helpful.
3. **Blouse pieces are cut folded, in mirrored pairs.** Sewguide: back and front cut on the fold; sleeve cloth kept folded with both layers aligned; sleeves marked on one folded piece and cut back-armhole first, then front [page read, S3]. The princess-cut guide says to fold right sides together so every piece cuts as a mirror pair [page read, S4]. The reviewer's concern is confirmed (still from hobby blogs, so test with tailors).
4. **A typical attached blouse piece is only about 0.8 m, which is borderline.** About 0.8 m is the stated norm [page read, S8; S9]. 0.8 m "comfortably" gives a short or elbow sleeve; full sleeves, princess-cut backs and larger sizes "generally need 1 m or more" [page read, S9]. Textbook cloth requirements are 0.75 to 1.0 m at 36 in [page read, S3, S1] and about 1.2 m by the katori formula [page read, S2]. So the "does it fit before the first cut" check is a real, frequent question, not a rescue edge case.
5. **Where the border ends up is decided by the tailor's first cut, and most customers do not specify it** [page read, S9]. That is the dispute surface the approval photo protects.
6. **Border uses are well established**: sleeve hem, back hem, and a thin strip as neckline piping [page read, S11]. Border strips are also recut for sleeve ends or piping [snippet from same article search].

### What the evidence does not support (weak or missing)

- **No source documents how tailors join short cloth** or what they call it (section 5). The joins list below is a hypothesis built from design logic plus indirect evidence. It must be validated with tailors before the engine allows any join.
- **No direct evidence of frequency** of short cloth, mismatched borders or mis-cut blouses (section 7). Consumer-commission cases found are about delay, misfit and spoilage, not layout.
- Regional-language vocabulary is mostly **[memory, unverified]**.

### Design implications (decisions for the product)

| # | Implication | Why |
|---|---|---|
| 1 | The layout engine needs a **layer mode**: `single` and `folded` (mirrored pair on a fold axis). Folded mode halves the pieces the solver places (cut one half-back on the fold) but forces symmetry: border and print land mirrored on both sides, and flaws on either layer matter. Sleeves are the case where tailors cut a mirrored pair together [page read, S3]. | Reviewer kill-shot 5; sources S3, S4. |
| 2 | Express pieces as **half-pieces with a fold edge** plus full pieces. Template schema should carry `fold_edge: centre_back / centre_front / none`. | Back and front are drafted as half-pieces on the fold [page read, S1, S2, S3]. |
| 3 | Emit instructions in the tailor's grammar: "from the cut top edge, mark X in along the fold; down Y" (point-to-point from fold and selvedge). The border and selvedge are just two more fold-like reference edges. | Section 3 formulas. |
| 4 | **Seam allowance is per edge and per trade convention, not one number.** Indian blouse trade uses "inlay" for seam allowance, with generous side inlay of 1.5 in so the blouse can be let out later [page read, S1, S2]; textbooks for kameez use 0.25 to 0.5 in [page read, S5]; sewguide blouse uses 0.5 in at the side [page read, S3]. The sources disagree, so make allowances per edge, with boutique-configurable defaults. | Disagreement between S1/S2 and S3/S5. |
| 5 | Treat **side inlay as consumable but not free**: the 1.5 in is also the first place a hidden join will sit. A join inside the inlay band is invisible when the garment is worn. | Derived; to test (section 9). |
| 6 | Piece list v0: back (half, on fold), front (half, or princess parts, or katori cups), sleeve x2, plus optional neck facing/binding, waist patti, lining. Facings and patti are the **cheap, flexible** pieces: they can be cut from offcuts or border strips. | S3, S2. |
| 7 | **Heirloom intake step**: the product value is also condition-at-intake. A Bengaluru consumer forum said a tailor was "duty bound" to examine a silk sari before accepting it [snippet, S13]. A timestamped intake photo plus declared flaws is dispute evidence. | Section 7. |
| 8 | Order-template schema should generalise as **piece-list + fold/axis + border-edge rules + allowance table** so kurti, salwar, lehenga-from-sari, pavadai and cushion covers are new templates, not new code (section 8). | |

---

## 2. Blouse workflow

### 2.1 How a sari blouse is cut in India (what the sources show)

Source quality note: most formula sources are textbook-derived blog pages (textilelearner, sewguide) or e-PG Pathshala (a UGC/INFLIBNET course chapter, the best I could read). I could not read the CBSE, NIOS, NIMI or Zarapkar text. Treat everything in section 3 as "published convention", not as one authoritative system.

Typical sequence, assembled from S3, S4, S1, S2, S10 (order of cutting in S3 and S4 differs slightly, which is itself a finding):

1. **Intake.** Tailors may ask for a "sample" (an existing well-fitting blouse to copy); without one a trial is needed and the job takes longer [page read, S10]. Measurements are taken over the bra the customer will wear [page read, S9, S10].
2. **Measurements** (section 3.1). Open magazine says a tailor takes about 10 measurements from shoulder to midriff, including back width at top, middle and bottom [page read, S10].
3. **Cloth prep.** Straighten the grain, fold. S3 says: back and front cut on a fold (centre back and centre front on the fold); sleeve cloth kept folded with both layers aligned. S4 says: fold right sides together so every piece is a mirror pair, then cut each piece.
4. **Draft directly on the (folded) cloth** with chalk, using point-to-point formulas from a corner of the cloth (back and front share the shoulder and neck setup; the front adds bust width, darts and a longer length) [page read, S3].
5. **Cut order** (S3): back, front, sleeves (cut through back armhole first, open, cut the front armhole line), then bias strip and placket, then yoke pieces, then patti (belt) pieces. S3 also recommends staystitching all edges of the back before cutting.
6. **Stitch**: darts, shoulders, side seams, sleeves, neck binding, hooks. Not in scope of the product.
7. **Trial** before final stitch [page read, S10: master tailor does a first trial blouse then the client's]. 

### 2.2 Where things go wrong (evidence level noted)

| Failure | Evidence | Level |
|---|---|---|
| Too tight or too loose even when a sample was copied | Open magazine lists fit problems | [page read, S10] |
| Excess darts (pointed cups), armholes cut wrongly, backs cut too low, inconsistent tailors | same | [page read, S10] |
| Delay | commission cases (section 7), Outlook | [snippet, S14, S20] |
| Border or motif lands where the customer did not want it ("decided by the tailor's first cut") | mysilklove | [page read, S9] |
| Cloth not enough for full sleeves or princess cut | mysilklove | [page read, S9] |
| Silk with limited seam allowance: do not gamble; use a cheap-cotton trial for fabric above about Rs 5,000 | wedding blouse/fit-guide search | [snippet] |
| Inconsistent formulas and inconsistent printed values inside the same textbook page | my own check of S1/S2: front formula bust/6 − 1/2 prints 5 3/4 where 5 1/2 results; S3 neck depth 5.5 in vs 8 in in the worked example | [page read, S1, S2, S3] |

### 2.3 Styles

| Style | Pieces (from sources) | Notes |
|---|---|---|
| **Plain darted blouse** | back (cut 1 on fold, vertical waist dart), front (bust dart at side/underbust + waist dart; sewguide describes bust, waist and armhole darts and a patti/underbust band), 2 sleeves, neck binding | S3, S4 |
| **Dartless sari blouse** | back with one waist dart; front in 3 parts A, B, C (A upper, B shaped middle, C waist yoke/band), sleeves; dartless fitting is done with curves and seams | [page read, S1] |
| **Princess cut** | back with a dart; front split along L-A-M and N-A-O into panels, centre front on fold, yoke, two plackets (1.5 in and 2.5 in wide), lining cut from the same patterns | [page read, S4] |
| **Katori (cup) blouse** | back 1 on fold, Front A x2, Front B (cups) x4, Front C (waistband/yoke) x4, sleeve x2, neck bias strip | [page read, S2]. S2 itself says katori drafting is "not an easy task" in its text. |
| **Lining** | cut from the same patterns as the outer fabric in S4 (voile); in the zari-blouse advice, line the inside face with plain cotton to avoid irritation and snagging | [page read, S4, S9] |

Note on "Bombay cut choli": NIMI textbook exercise describes it as a short-sleeved, midriff-baring choli drafted from a basic block [page read, S6]. So block-based drafting also appears in ITI curricula. The textbook page gives no formulas.

---

## 3. Measurements and drafting formulas

### 3.1 Measurements and trade terms (English first)

| English | Notes | Source |
|---|---|---|
| Blouse length (shoulder tip to waist/hem) | standard 14 in | [page read, S3] |
| Bust / chest round | measured over the bra | [page read, S3, S9] |
| Waist round | where the blouse ends | [page read, S3, S4] |
| Shoulder to shoulder (shoulder width) | formulas use half of it | [page read, S3, S1] |
| Sleeve length | to hem | [page read, S3] |
| Sleeve round (girth) | measured loosely | [page read, S3, S1] |
| Armhole (armscye) | around the full armhole | [page read, S3, S4] |
| Front and back neck depth | back standard 5.5 in in S3; 7 in in katori example S2 | [page read, S3, S2] |
| Underbust round | for patti/band | [page read, S3] |
| Front/back bust width (front bust, back measure) | S4 | [page read, S4] |
| Distance between bust apexes; shoulder to apex | S4 | [page read, S4] |
| Upper chest | mysilklove's list: eight measurements | [page read, S9] |

Eight-measurement set used by a sari retailer: full bust, upper chest, blouse waist, shoulder width, blouse length, sleeve length, sleeve round, armhole round [page read, S9].

### 3.2 Reference formula set v0 (sourced, inches)

These are the formulas I could actually read. Where two sources disagree, both are shown. All are for direct drafting and give points measured from the top corner. "Inlay" = seam allowance. Let B = bust, W = waist, SH = shoulder-to-shoulder, BL = back length, SL = sleeve length, SG = sleeve girth, AH = armhole.

**A. Dartless blouse (S1, page read; typo-prone, so numbers re-derived against the worked example)**

| Piece | Formula | Notes |
|---|---|---|
| Back cut height | BL + 1/2 (+ 1 1/2 hem) | 1-2, 2-3 |
| Armhole depth | B/6 + 1/2 | 1-4 |
| Chest line, half width | B/4 + 1/2 (+ 1 1/2 side inlay) | 7-4 |
| Shoulder point from centre | SH/2 + 1/2 | 1-5 |
| Waist/hem half width | W/4 + 1 (+ 1 1/2 inlay) | 13-2 |
| Front armhole depth | B/6 + 1/4 | 1-3 |
| Front chest, half width | B/4 + 1/2 (+ 1 1/2 inlay) | 6-3 |
| Front shoulder strap | 2 1/2 + 1 seam | 8-4 |
| Back waist dart | length 4 1/2, intake 3/4, at midpoint of waist line | 17-16, 18-19 |
| Sleeve length | SL + 1/2 (+ 1 1/2 hem) | 1-2 |
| Sleeve cap height | B/8 − 1/2 | 1-4 |

**B. Katori blouse (S2, page read)**

| Piece | Formula |
|---|---|
| Back armhole depth | B/6 − 1/2 |
| Back half shoulder | SH/2 − 1/2 (reduced for neck widening) |
| Back waist half width | W/4 + 1 |
| Back neck drop | 7 (worked example) |
| Back dart | length 3 1/2, intake 3/4 |
| Front length | back length + about 1 1/2 (example: 14 back, 15 1/2 front) |
| Front A height-style offset | B/3 − 1/2 (1-2) |
| Cup (Front B) | B/6 + 1 1/2 (1-2); B/12 + 1/2; B/8 − 1/4; B/12 + 1/4; B/12 − 1/2 |
| Waistband (Front C) | W/4 + 1 (1-2), band width 2 1/2, W/4 + 1/2 |
| Sleeve cap | B/8 − 3/4; width B/6 + 1; hem SG/2 |
| Side inlay | 1 1/2; shoulder 1; hem fold 1 1/2 |
| Cloth requirement | 2 x BL + 2 x SL + 4 (at 36 in width) |

**C. Plain darted blouse (S3, page read)**

| Item | Formula |
|---|---|
| Bodice cut width (back and front, on fold) | B/2 + 6 |
| Bodice cut length | BL + 1/2 |
| Back chest quarter | B/4 along chest line |
| Shoulder point | SH/2 − 1 1/2 |
| Shoulder to chest-line drop | AH/2 |
| Waist quarter | W/4 |
| Bust-point offset from centre fold (by bust) | 30-32 in: 3.25; 33-35: 3.5; 36-38: 3.75; 39-41: 4; 42-44: 4.25 |
| Sleeve blank | width 16, length SL + 2 |
| Neck, front | 1/4 in inward shaping |
| Fabric | minimum about 3/4 m (32 in bust), maximum about 1 m |

**D. Princess cut (S4, page read)**

| Item | Formula |
|---|---|
| Back length | BL + 1 |
| Back width at chest | back measure + 1 1/2 |
| Shoulder point | SH/2 + 1/4 |
| Armhole depth | AH/2 − 1 |
| Back waist | W/4 + 1 1/2 |
| Back dart | 4 1/2 from fold, length 4 (to 6 for long blouses), width 1 |
| Front A-C | shoulder to apex + 1/2 |
| Front A-B | apex distance/2 − 1/2 |
| Waist dart intake Z (= B − W) | under 4: 1; over 4: 2; over 6: 3 |
| Seam allowance on princess seams | 1/4 |

**E. Ease embedded in the formulas (derived by me from A)**

Chest line: four quarter-widths of (B/4 + 1/2) around the body give B + 2 in total ease at the seam line. Waist/hem: four quarters of (W/4 + 1) give W + 4 in. Armhole depth, shoulder and sleeve are fixed fractions. So the trade's built-in ease is about 2 in at the bust. This is a derivation from S1, not a quoted rule.

**F. Seam allowances (conflict table)**

| Edge | S1/S2 (blouse textbook blogs) | S3 sewguide (blouse) | S4 (princess) | S5 (e-PG kameez) |
|---|---|---|---|---|
| Side / inlay | 1 1/2 | 1 1/2 | 1/2 | 1/2 |
| Shoulder | 1 (front strap) | 1/2 | not stated | 1/4 |
| Armhole | not stated | 1/2 | 1/4 (unconfirmed) | 1/4 |
| Neckline | not stated | 1/4 | 1/4 (unconfirmed) | 1/4 |
| Hem | 1 1/2 | 1/2 | not stated | 1 1/2 |

[page read, S1, S2, S3, S4, S5]. The 1.5 in side inlay is the Indian blouse convention (so the blouse can be altered); the 1/4 to 1/2 in values are garment-textbook values. **Default for the app: side 1.5, shoulder 1.0, armhole 0.5, neck 0.5, hem 1.5, all configurable; the boutique chooses.** (My engineering call, not a sourced standard.)

### 3.3 Which formulas are sourced vs trade convention

- **Sourced (published, but inconsistent between sources):** A, B, C, D, F above; e-PG Pathshala kameez set [page read, S5].
- **Not found / trade convention:** sleeve cap curve shape, exact neckline curve, how much a tailor widens for a heavier cloth, tailor-specific ease for padded bras, lining allowances, patti widths other than S2/S3/S4 examples. Zarapkar's system of cutting (K.R. Zarapkar, institute founded 1933, "Saree Blouse" listed in its contents) is widely used [snippet, S17] but I could not read its formulas; **the team should buy the book** (about Rs 250 to 500, [memory, unverified]) and check S1 to S4 against it.
- **Known source errors:** S1 and S2 have misprints; S3 mixes 5.5 in and 8 in neck depth. Do not generate pieces from one source blindly; the app must run a self-check on every generated polygon (see 3.4) and let the boutique tweak.

### 3.4 Typical finished piece dimensions for sanity checks

Sizes I chose for the table (not a standard): **S** bust 32, waist 26, shoulder 13, back length 13.5, sleeve length 7, sleeve girth 10. **M** bust 36, waist 30, shoulder 14, back length 14, sleeve length 8, girth 11. **L** bust 40, waist 34, shoulder 15, back length 14.5, sleeve length 8.5, girth 12.5. All computed from formula set A (S1) with inlays and hem included; the sleeve values are the least certain (see note). Inches, with cm in brackets. These are bounding boxes of the cut piece, not areas.

| Piece | S | M | L | Basis |
|---|---|---|---|---|
| Back, half piece (on fold): height | 15.5 (39) | 16 (41) | 16.5 (42) | BL + 2 |
| Back, half piece: chest-line width incl. inlay | 10 (25) | 11 (28) | 12 (30.5) | B/4 + 2 |
| Back, full width if cut on fold (2 x half) | 20 (51) | 22 (56) | 24 (61) | derived |
| Back armhole depth | 5.8 (14.8) | 6.5 (16.5) | 7.2 (18.2) | B/6 + 1/2 |
| Back hem half width incl. inlay | 9 (23) | 10 (25) | 11 (28) | W/4 + 2.5 |
| Front, half piece: height (back + 1.5, + 0.5 + 1.5) | 16.5 (42) | 17.5 (44) | 18 (46) | derived; katori front is back + 1.5 |
| Front, half piece: width incl. inlay | 10 (25) | 11 (28) | 12 (30.5) | same as back |
| Sleeve, one: height (SL + 2) | 9 (23) | 10 (25) | 10.5 (27) | S1 |
| Sleeve cap height | 3.5 (9) | 4 (10) | 4.5 (11.5) | B/8 − 1/2 |
| Sleeve underarm width incl. 2 x 1.5 inlay | 9.3 (24) | 10 (25) | 10.7 (27) | B/6 + 1 + 3 (S2 reading) |
| Neck binding strip | about 1 to 1.5 in wide x neck length + 1 | | | convention, [memory, unverified] |
| Waist patti (S2 front C) | 2.5 in wide x (W/4 + 1) each, 4 pieces | | | [page read, S2] |
| Cloth consumption, 36 in wide cloth (S2 formula 2BL + 2SL + 4) | 45 in (1.14 m) | 48 in (1.22 m) | 50 in (1.27 m) | [page read, S2] |
| Cloth, S3 range, 36 in wide | 0.75 m (32 in bust) to about 1 m (most sizes) | | | [page read, S3] |

> Correction, 17 Dec 2026: the sleeve width in the table above reads source B's B/6 + 1 as the whole width. It is a half width (a 7 in sleeve cannot pass an 11 in sleeve round), so each cut sleeve at M is about 17 in wide, not 10, and the front height for S is 17 in, not 16.5. With that, the bounding area at M is about 1,080 sq in, 78 percent of the cloth, not 68. See architecture/05-pattern-drafting.md, sections 3.2 and 5.1.

**Area sanity check for a 0.8 m x 44 in blouse piece (31.5 x 44 in = 1,386 sq in):** M back (22 x 16 = 352 bounding) + front (22 x 17.5 = 385) + 2 sleeves (2 x 10 x 10 = 200) = about 940 sq in bounding area, about 68 percent of the cloth. That matches the claim that 0.8 m "comfortably" gives a short sleeve and that a bigger size or full sleeve gets tight [page read, S9]. A full-width back at size L (24 in on the fold) is wider than half of a 44 in cloth folded selvedge to selvedge (22 in), which is a realistic point where tailors piece or turn the cloth; this is derived, not sourced.

**Sleeve caveat.** S1 gives a garbled sleeve entry and S2 gives a different cap-height (B/8 − 3/4). S3 gives a 16 in wide blank. Treat the sleeve underarm width as plus or minus 1 in until checked against a real tailor's sleeve.

---

## 4. The cloth

| Fact | Value | Source / level |
|---|---|---|
| Standard sari length | about 5.5 m (6 yards); some 6.3 m; "lehenga-style" saree 4.3 m x 1.10 m | [page read, S8; snippet, S9] |
| Standard sari width | about 1.10 to 1.15 m (44 to 45 in); other guides 44 to 48 in | [page read, S8; snippet] |
| Attached blouse piece | about 0.8 m; not counted in the draping length, so total up to about 6.3 to 6.5 m | [page read, S8, S9; snippet] |
| Blouse piece width | not stated in S9; same loom width as the sari is the natural assumption | [memory, unverified] |
| How it is marked | often a change in colour, pattern or texture at one end | [snippet, wedding-saree guide] |
| Kanjivaram / Paithani blouse piece | border motif or contrast panel usually sits at one end; whether it lands centred on the back, split across a shoulder seam, or removed is "decided by the tailor's first cut" | [page read, S9] |
| Cut-piece fabrics | widths 36, 44, 58 in | [memory, unverified]; S1 and S2 use 36 in; S8 does not list |
| Lehenga fabric | about 3 m; choli about 1 m; dupatta 2.5 m (retailer defaults) | [page read, S8] |
| Salwar kameez defaults | kameez about 2.5 m, bottom 2.5 m, dupatta 2.5 m | [page read, S8] |
| Voni (half-sari upper cloth) | about 2 to 2.5 m | [snippet, S23] |

**Where borders sit on a sari** (pallu, border, body) [memory, unverified, standard structure]: two long borders run along both selvedges (warp direction); the pallu (aanchal) is the heavily woven end piece; the blouse piece may be woven as part of the end with a contrast band. "Pallu / aanchal" as end-piece synonyms are confirmed by saree glossaries [snippet, S19].

**Conventional blouse border use** [page read, S11]: border at sleeve hem, back hem (older blouses), a thin strip as neckline piping, border strips as patchwork across the back, and big borders as sleeves on broad-bordered silks. So the app's "named edges must sit on the border band" rule should offer: sleeve hem, back hem, neckline piping strip, plus a "no border" option.

**Running border vs motif (butta):** I found no tailoring source defining how tailors place butta motifs on blouse pieces beyond "the first cut decides" [page read, S9]. Treat as a rule to elicit from tailors (checklist item 8).

**One-way prints / nap:** not covered by any source read. From general knowledge, one-way prints and velvet nap force all pieces to run the same direction, which removes the 180-degree rotation option [memory, unverified]. In the engine, rotation allowed = {0, 180} for symmetric prints and {0} only for one-way prints; the boutique marks which.

**How grain is respected in practice:** none of S1 to S4 states a grain direction at all [page read, S5 states "does not specify"]. Convention: length along warp (parallel to selvedge) [memory, unverified]. One course-text snippet says the traditional choli is cut on the bias and gathered at centre front [snippet, S7]; that is a different garment (Gujarati/Rajasthani choli) from the darted sari blouse, but the team should ask. The engine should support `grain: warp | bias(45)` per piece, with warp as default.

---

## 5. Joins catalogue

**Evidence status: no source I found describes how tailors join short cloth, and none gives local names for it.** My two relevant searches returned only generic sewing pages. The list below is therefore a design hypothesis with indirect evidence, marked per row. The product should treat this list as a **configurable allow-list and test every row in tailor interviews**.

| # | Join | Where it sits | Visible when worn? | Status of evidence | Notes for the engine |
|---|---|---|---|---|---|
| J1 | **Side/under-arm piecing** (extra strip in the side inlay band) | under the arm, inside the 1.5 in side inlay | No (arm down hides it) | [memory, unverified]; the generous side inlay is [page read, S1, S2] | Highest-priority join: invisible, strong, near-free for the grain. Check it keeps the print aligned at the side seam. |
| J2 | **Lining substitution** on non-visible pieces (inner yoke, inside of katori cups, under-collar facing, inner back) | inside | No | [page read, S4: princess lining is cut from the same patterns]; [page read, S9: line the zari with plain cotton] | Zero risk to look. Lets the face fabric go to visible pieces. Check bulk and weight mismatch. |
| J3 | **Sleeve extension band / cuff (patti)** from border strip or contrast | sleeve hem | Yes, as a design feature | [page read, S11: border strips for sleeve ends]; "contrast cuffs" [snippet] | Must be presented as a design choice, not a hidden join. Customer approval needed. |
| J4 | **Centre-back seam** (back cut as two halves instead of on the fold) | centre back | Slightly (a seam down the spine) | [memory, unverified] | Costs 1 seam allowance on width; needs print repeat match; often hidden by a dart or back opening. |
| J5 | **Neckline binding / piping from border strip** | neckline | Yes, design | [page read, S11: "piping of sorts"] | Cheap, uses leftover border. |
| J6 | **Waist patti / belt strip** (S2, S3 patti) | hem band | Yes, design | [page read, S2, S3] | Already a separate piece in katori/darted styles, so it can be cut from any contrast scrap. |
| J7 | **Sleeve in two pieces (inner and outer)** | underarm side of the sleeve | No (underside) | [memory, unverified] | Same logic as J1. |
| J8 | **Back yoke panel** (cross seam across the upper back) | across back | Yes, design | [memory, unverified] | Princess/yoke styles already have yoke pieces [page read, S4]. |
| J9 | **Contrast sleeves/back from lining or complementary fabric** | sleeves/back | Yes | [snippet] "contrast panels or matching panels (invisible)" | Treat as customer-approved design change. |

**Acceptable vs invisible, my proposed ranking for v0 engine [memory, unverified, to test]:** (1) J2 lining substitution, (2) J1 and J7 under-arm/inner-sleeve piecing, (3) J4 centre-back, (4) J3, J5, J6, J8 design joins with customer approval. The scope lock says "one approved join in one panel"; J1 (or J4) is the natural first.

**Local names for the practice:** none found. English trade words observed in Indian sources: "patti" (strip/belt) [page read, S3], "inlay" [page read, S1, S2], "piping" [page read, S10], "margin" (extra allowance, a Meesho listing says "2 inc margin for alterable blouse") [snippet]. Ask tailors for the Hindi/Tamil/Telugu/Kannada word for "joining a piece" in interviews.

**Customer consultation convention:** the "first cut decides the border" statement and the advice to "ask for a quote before they cut" and to "tell the tailor where you want the motif" [page read, S9] imply the conversation before cutting is already expected by informed customers, but it is rarely done.

---

## 6. Heirloom and upcycling practice

**What converts, and into what** [snippet, sari-upcycling guides]: Kanjivaram, pure silk, Banarasi and Chanderi saris into lehengas (blouse customised with sequins/borders), jackets, kurtas, tops, skirts; the pallu or border reused for a crop top or blouse; borders as lehenga borders or dupatta; saree borders used "so you get to use each inch". Traditionally, old saris become quilts, cushion covers, swaddles, frocks and skirts for girls, dishcloths [snippet, search summary of a Malaysian news piece].

**Fabric weakness and inspection.** The reviewer's notes record that shattered or brittle silk is a known problem and that established practice is to inspect and test before any cut [snippet, S22]. I could not re-read those two pages (one now returns 404). From general knowledge, to be validated with a real restorer: fold lines and the pallu end age worst; silk weighted with metal salts or old dyes shatters; test by gentle pull and by holding up to light for thin patches; stains (oil, perspiration, ironing burns) and zari tarnish or loose zari are checked [memory, unverified]. The product implication is already in the build plan: tailor marks weak areas, a sticker stands in for it.

**Named businesses (what I could confirm):**

| Business | What | Evidence |
|---|---|---|
| **LataSita** (Kolkata) | jackets, kimonos, shrugs, kurtas, dresses from used, gifted or unworn saris; price Rs 2,500 to Rs 25,000; 30 to 40 orders a month; founder cites superstition about wearing used clothes as an obstacle | [snippet, S15] (page returned 403) |
| **Secret Garden Seamstress** (Delhi, founder Saras Kaushik) | upcycles heirloom textiles into dresses, skirts, co-ords; made a dress from a grandmother's silk sari; no mention of taking customers' saris or pricing | [page read, S16] |
| A Delhi-area designer (surname Sood in the snippet) who invites customers to send old saris | label not captured | [snippet] |
| Aza / Utsav / Libas / Koskii etc. publish "reuse old saree" blogs | marketing content, no prices | [snippet] |

**What boutiques charge for conversion:** **not found.** The only price points are LataSita's finished-garment range above and the Bengaluru award that refunded a Rs 21,975 sari plus Rs 10,000 [snippet, S13] (this is a price of cloth, not of service). Hand this gap to the market-research agent (r5-market-business).

**Opportunity framing.** Boutiques that take heirloom cloth carry the downside of a ruined irreplaceable piece. A pre-cut fit check plus a recorded condition photo and customer approval is a defensible value proposition. This is a judgement, not a sourced finding.

---

## 7. Failure and dispute evidence

**Headline: I found no direct evidence of how often cloth turns out short, borders are mismatched, or blouses are mis-cut.** Forum searches were not possible for Reddit (blocked in the search tool) and Quora results did not surface. What exists is consumer-commission reporting, which is about delay, misfit and spoilage.

| Case | What went wrong | Award | Level |
|---|---|---|---|
| Ahmedabad, tailor, 2025 | wedding blouse not delivered on time, "deficiency in service" | Rs 7,000 | [snippet, S14] |
| Bengaluru couple v tailor, order 13 Jan 2022 | Mysore silk sari given for stitching of falls was burnt in places; tailor said it was already burnt; forum said the tailor was "duty bound" to examine it before accepting | refund Rs 21,975 plus Rs 5,000 damages and Rs 5,000 costs (Udayavani lists a different refund figure, Rs 31,975: sources disagree) | [snippet, S13] |
| Kochi tailor, Apr 2025 | shirt stitched in wrong size | about Rs 12,000 to 12,350 | [snippet, S14] |
| Vadodara boutique | garments stitched improperly before a wedding | Rs 5,000 | [snippet, S14] |
| Noida boutique, Jul 2024 | ill-fitted wedding dresses | Rs 10,000 | [snippet, S14] |
| Uttar Pradesh tailor | ill-fitting clothes | not captured | [snippet, S14] |
| Bhopal, 2020 | customer gave 2 m of cloth for underwear, tailor stitched shorter; police sent him to court | not captured | [snippet, S14] |
| Ernakulam, Jun 2025 | **not a tailor case**: a seller's sari discoloured on first use | Rs 36,500 total | [page read, S12] |

Other anecdotes: a Meesho buyer wrote "There is no extra cloth" on a blouse listed as alterable [snippet]; Outlook describes bad fit and delays rolling into months as typical [snippet, S20, page returned 410]; Open magazine says "Tailors are whimsical" and advises keeping two tailors, one for occasions [page read, S10]. Quora and YouTube comments not reached.

**Reading the evidence.** The cost of a disputed order in India is in the range Rs 5,000 to Rs 12,000 in damages, plus the value of the cloth if it is destroyed. Short cloth, border mismatch and wrong cuts are plausible but undocumented as dispute categories. The reviewer's point (kill-shot 6) stands: frequency is unknown. The Bengaluru reasoning (tailor must inspect before accepting) is the most useful legal anchor for an intake-condition record.

---

## 8. Other order types that reuse the engine

Ranking by how common I believe they are in a tailor's shop and how constrained the layout is. **Frequency ranks are [memory, unverified]**; the fabric defaults come from a retailer page [page read, S8] and from S5.

| Rank | Order | Cloth source | Layout constraint | Typical cloth | Template needs |
|---|---|---|---|---|---|
| 1 | **Sari blouse** (in scope) | blouse piece or customer sari | high: border, grain, motif, 0.8 m limit | 0.8 to 1.2 m x 44 in | as in sections 3 and 5 |
| 2 | **Kurti / kameez (women)** | customer cloth, 2 to 2.5 m | medium: long pieces, print direction, border at hem | kameez about 2.5 m [page read, S8] | front, back, 2 sleeves, neck facing, optional side panels; e-PG measurement list (11 items) [page read, S5] |
| 3 | **Salwar / churidar / palazzo** | 2 to 2.5 m bottom [page read, S8] | low to medium: long legs, grain along length, often cut from offcut | | 2 legs, gussets, waistband |
| 4 | **Lehenga skirt from a sari** | 5.5 m sari, heirloom | high: wide flare, border at hem, pallu section as a feature | lehenga fabric about 3 m [page read, S8] | panels (gores), waistband, border-at-hem rule, flare count |
| 5 | **Child's frock / pavadai (langa)** | old sari | medium: smaller pieces, many choices from one sari | voni about 2 to 2.5 m [snippet, S23] | circular or gathered skirt, bodice, waist |
| 6 | **Men's kurta** | 2.5 to 3 m | medium | | front, back, sleeves, collar band, placket |
| 7 | **Cushion covers / dupatta / simple rectangles** | leftover | very low: rectangle packing | | rectangles |

Recommended schema: `order_template { id, pieces[ {name, fold_edge, count, polygon_fn(measurements), grain, allowed_rotations, border_edges[], allowance{edge: value}} ], joins_allowed[], cloth_min_width, notes }`. Piece polygons are parameter functions of measurements, so each of the above (blouse styles included) is a template file, not code.

---

## 9. Vocabulary the app should speak

**Verification status is low in this table.** Searches for Tamil, Telugu and Kannada tailoring glossaries returned nothing usable; I verified only what is marked. Everything else is my recall and needs a native-speaker tailor to confirm before it appears in the UI. English trade words (darts, cutting, inlay, margin, patti, piping, sample, trial) are widely used by tailors in all four languages [page read, S10 uses "darts", "cups", "arm holes", "piping", "sample", "karigar"; S1, S2 use "inlay"]. **Recommendation: ship English with an icon-and-diagram for each term and add local words only after interviews.**

| Concept | Hindi (Devanagari) | Tamil | Telugu | Kannada | Status |
|---|---|---|---|---|---|
| Blouse | ब्लाउज़ / चोली | ரவிக்கை (ravikkai) | రవిక (ravika) / జాకెట్ | ರವಿಕೆ (ravike) | [memory, unverified] |
| Tailor | दर्ज़ी (darzi) | தையல்காரர் (thaiyalkaarar) | టైలర్ / దర్జీ | ದರ್ಜಿ / ಟೈಲರ್ | [memory, unverified]; "darzi" and "karigar" appear in Open [page read, S10] |
| Measurement | नाप | அளவு (alavu) | కొలత (kolatha) | ಅಳತೆ (alate) | [memory, unverified] |
| Selvedge | संजाफ (sanjaf), गोट (got); also किनारा (kinara) | ஓரம் (oram) = edge | not found | not found | Hindi [snippet, S18]; others [memory, unverified] |
| Border | बॉर्डर / किनारी (kinari) | கரை (karai) | అంచు (anchu) | ಅಂಚು (anchu) | [memory, unverified]; a search to confirm returned nothing |
| Pallu (end piece) | पल्लू / आँचल (aanchal) | முந்தானை (mundhanai) | కొంగు / పమిట (kongu / pamita) | ಸೆರಗು (seragu) | "pallu / aanchal" [snippet, S19]; rest [memory, unverified] |
| Grain / warp | ताना (taana) | பாவு (paavu) | పడుగు (padugu) | not found | [memory, unverified] |
| Weft | बाना (baana) | ஊடை (oodai) | పేక (peka) | not found | [memory, unverified] |
| Bias | तिरछा (tirchha) / बायस | குறுக்கு / "bias" | "bias" | "bias" | [memory, unverified]; tailors likely say "bias" |
| Dart | डार्ट / चुन्नट | டார்ட் | డార్ట్ | ಡಾರ್ಟ್ | [memory, unverified]: almost always the English word |
| Seam allowance | inlay / margin ("मार्जिन") | "inlay" / "margin" | "inlay" / "margin" | "inlay" / "margin" | "inlay" [page read, S1, S2]; local word not found |
| Seam / stitch | सिलाई | தையல் (thaiyal) | కుట్టు (kuttu) | ಹೊಲಿಗೆ (holige) | [memory, unverified] |
| Join (piecing) | जोड़ | இணைப்பு / "joint" | జాయింట్ | ಜೋಡಣೆ | [memory, unverified]; word not confirmed anywhere |
| Shoulder | कंधा | தோள் (thol) | భుజం (bhujam) | ಭುಜ (bhuja) | [memory, unverified] |
| Sleeve | बाँह / आस्तीन | கை (kai) | చేయి / "sleeve" | ತೋಳು (tolu) | [memory, unverified] |
| Neck | गला | கழுத்து (kazhuthu) | మెడ (meda) | ಕುತ್ತಿಗೆ (kutthige) | [memory, unverified] |
| Waist | कमर | இடுப்பு (iduppu) | నడుము (nadumu) | ಸೊಂಟ (sonta) | [memory, unverified] |
| Chest/bust | छाती | மார்பு (marbu) | ఛాతీ (chaati) | ಎದೆ (ede) | [memory, unverified] |
| Fold | तह | மடிப்பு (madippu) | మడత (madata) | ಮಡಿಕೆ (madike) | [memory, unverified] |
| Lining | अस्तर | லைனிங் | లైనింగ్ | ಲೈನಿಂಗ್ | [memory, unverified]; "lining" is common |

Voice instructions in the app should speak the English words with a local-language wrapper ("border se 12 inch") rather than rely on rare local nouns.

---

## 10. Assumptions to test with tailors (interview checklist)

Keep it to 15 minutes; get numbers. Run it with: (a) a neighbourhood tailor, (b) a boutique tailor, (c) a boutique owner who does upcycling.

1. Do you draft on the cloth with chalk, paper pattern, or copy a sample blouse? What share of customers?
2. For a sari blouse, how do you fold the cloth? Selvedge to selvedge, or fold the length? Do you cut the back on the fold? Sleeves as a mirrored pair?
3. Order of cutting? Which piece first? Which piece do you place against the border?
4. Show the measurements you take. Which ones, in which order, and what names do you use (Hindi/Tamil/Telugu/Kannada)? Do you add ease? How much?
5. Seam allowances at side, shoulder, armhole, neck, hem. Do you leave extra inlay for the customer to alter?
6. Where does the border go on your blouses (sleeve hem, back, neck)? Who decides? Do you show the customer?
7. How long is the blouse piece you usually receive? Last time, was it enough? What did you do when it was not?
8. Joins: do you join pieces when cloth is short? Where (under arm, sleeve, centre back, yoke)? What do you call it? Which do customers accept? Do you ask first?
9. Cloth with motifs (butta) or print repeat: how do you place it? Do you match across seams?
10. One-way prints, velvet, zari: any rule that forbids turning a piece upside down?
11. Lining: which pieces do you line, and do you ever use lining where the face fabric is short?
12. Old saris: how do you check them? What do you refuse? What do you charge to convert a sari into a blouse, lehenga, kurta, child's frock?
13. Number of orders per month with customer's own cloth; number short or flawed in the last three months; the cost of the last ruined or disputed order.
14. If a phone said before cutting "this fits, or fits with a join under the arm", and showed the customer a photo, would you use it? What would you pay?
15. What do you call "selvedge", "grain", "dart", "border", "join" in your language? (Write the word and the script.)

---

## Sources

IDs used above. "Page read" means I fetched the page via WebFetch (browse fell back, see top).

- **S1** Textile Learner, Dartless saree blouse drafting. https://textilelearner.net/?p=658 [page read]
- **S2** Textile Learner, Katori blouse drafting. https://textilelearner.net/?p=661 [page read]
- **S3** Sewguide, How to stitch a sari blouse. https://sewguide.com/stitch-a-sari-blouse/ [page read]
- **S4** Sewguide, Princess cut blouse. https://sewguide.com/princess-cut-blouse/ [page read]
- **S5** e-PG Pathshala (INFLIBNET), Prototype development: women's kameez. https://ebooks.inflibnet.ac.in/hsp07/chapter/prototype-development-womens-kameez [page read]
- **S6** NIMI CITS Dress Making, choli blouse exercise. https://nimi.co.in/cits_ebooks1/Dress_Making/Dress_Making_Trade_Practical_(Volume_2)/files/basic-html/page169.html [page read; no formulas]
- **S7** CBSE Basic Pattern Development course text (direct drafting statement; PDF not readable, wording taken from search summaries) https://www.selfstudys.com/sitepdfs/juX3BDp5oFppROu63kN0 and https://cbseacademic.nic.in/ecbse/pdfs/Basic%20Pattern%20Development.pdf [snippet]. PDF links: noted only, not opened. NIOS PDF https://nios.ac.in/media/documents/OBE_indian_knowledge_tradition/Level_C/Vocational_Skills/Pre-Voc_(Level-C)_ch-7-final.pdf: noted only.
- **S8** Utsav Fashion, default fabric dimensions. https://help.utsavfashion.com/support/solutions/articles/14000005655-what-are-the-fabric-dimensions-of-saree-salwar-lehenga- [page read]
- **S9** Silk Love, The blouse piece problem. https://mysilklove.com/blogs/all-for-silk-love/the-blouse-piece-problem-what-nris-should-decide-before-ordering-a-saree-from-india-2026 [page read]
- **S10** Open magazine, In pursuit of the perfect blouse. https://openthemagazine.com/special/in-pursuit-of-the-perfect-blouse/ [page read]
- **S11** South India Fashion, saree border on blouses. https://www.southindiafashion.com/?p=49511 [page read]
- **S12** SCC Online, Ernakulam saree discolouration case. https://www.scconline.com/blog/?p=353245 [page read; not a tailor case]
- **S13** Bengaluru couple v tailor: https://www.inkl.com/news/bengaluru-couple-sues-tailor-for-spoiling-sari-wins-case (403 on fetch) and https://www.udayavani.com/english-news/consumer-court-directs-shop-to-compensate-retd-judges-wife-for-burnt-mysore-silk-saree [snippet]
- **S14** Commission reports [snippet]: https://www.tribuneindia.com/news/trending/ahmedabad-tailor-slapped-with-rs-7000-penalty-for-failing-to-deliver-wedding-blouse-on-time ; https://www.onmanorama.com/news/kerala/2025/04/12/kochi-tailor-fined-faulty-stitching.amp.html ; https://www.tribuneindia.com/news/india/boutique-asked-to-pay-rs-5-000-fine-to-woman-for-stitching-garments-improperly-before-wedding-event-605318 ; https://www.businesstoday.in/india/story/noida-woman-wins-rs-10000-compensation-over-ill-fitted-wedding-dresses-heres-what-the-boutique-owner-did-wrong-439175-2024-07-28 ; https://www.deccanherald.com/india/court-orders-tailor-in-uttar-pradesh-to-compensate-for-ill-fitting-clothes-1143710.html ; https://gulftoday.ae/News/2020/07/19/Tailor-faces-court-for-stitching-short-underwear-in-India
- **S15** LataSita upcycling studio, YourStory. https://yourstory.com/smbstory/latasita-kolkata-upcycle-sarees-durga-puja-classic-fashion [snippet; 403 on fetch]
- **S16** Secret Garden Seamstress, Homegrown. https://homegrown.co.in/amp/story/homegrown-creators/the-art-of-reimagining-old-textiles-this-delhi-based-label-is-giving-old-clothes-a-new-life [page read]
- **S17** Zarapkar System of Cutting listing. https://www.exoticindiaart.com/book/details/zarapkar-system-of-cutting-ihk022 [snippet]
- **S18** Shabdkosh, selvedge in Hindi. https://www.shabdkosh.com/dictionary/english-hindi/selvedge/selvedge-meaning-in-hindi [snippet]
- **S19** Saree glossaries (pallu / aanchal). https://hutsandlooms.com/blogs/news/glossary-of-saree-terms-every-buyer-should-know ; https://ranasaree.com/glossary [snippet]
- **S20** Outlook, blouse market piece. https://www.outlookindia.com/amp/story/outlook-spotlight/women-s-blouses-triyah-is-redefining-the-category--news-56231 [snippet; 410 on fetch]
- **S22** Silk damage and inspection (cited in round1-score-sceptic.md): https://silksilky.com/blogs/silksilky-living/upcycle-old-silk-garments ; https://www.wanderingsilk.org/post/2016/09/20/our-upcycling-process [snippet; second page now 404]
- **S23** Langa voni. https://www.wikipedia.com/wiki/Langa_oni [snippet]
- Project files read: `notes/round1-score-sceptic.md` (kill-shots 5, 6), `01_Decision/Round2_Build_Plan.md`.

### Open gaps for other agents or follow-up

- Boutique conversion prices and tailor charges (r5-market-business).
- Zarapkar book formulas: buy and cross-check S1 to S4.
- Grain, butta placement, nap and local-language terms: only interviews will settle these.
- Forum evidence (Reddit, Quora, YouTube comments): needs a browser session that can reach them.
