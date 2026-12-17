# Glossary

Status: draft v1, 17 Dec 2026. Evidence: [R4 tailoring domain](research/R4-tailoring-domain.md) for tailoring and regional terms; product and engineering terms as used in the [system architecture](architecture/01-system-architecture.md), [pattern drafting](architecture/05-pattern-drafting.md) and the [decision log](decisions/decision-log.md).

## Product and engineering terms

| Term | Meaning |
|---|---|
| FITS | Verdict: every piece placed on the cloth, checked exactly with the guard band applied. |
| FITS WITH ONE JOIN | Verdict: fits only if one allowed join is used; needs customer approval before cutting. |
| NO FIT | Verdict: a complete search at the stated grid and turns found no layout. |
| NOT DECIDED | Verdict (`Unresolved` in code): the time budget ran out or the search failed; neither yes nor no. |
| TOO TIGHT | Verdict (`Tight` in code): no safe layout was found on the cautious grid, but the generous grid still finds one, so a layout with less margin or between grid points may exist. |
| Cautious grid, generous grid | The two rasterisations the search runs on. A fit on the cautious grid is safe in the real world; a miss on the generous grid proves no layout exists at any position. |
| Pushed layout | A layout in which every piece is stopped on its left and below. Any layout can be pushed into one, so only these are searched. |
| Piece gap | Clearance kept between two pieces (3 mm by default), separate from the guard band. |
| Search basis | The grid, turns, guard, nodes and time behind a verdict, shown with it. |
| Guard band | Margin added around pieces and inside the cloth edge for measurement doubt; base guard is twice the worst measured error, at least 5 mm. |
| Clearance | Smallest distance between a placed piece and anything it must avoid; the engine prefers the largest. |
| Shortfall | For a miss, the failing rule and by how many mm. |
| Relaxation | The smallest change that turns a miss into a fit (shorter sleeve, border moved, a join allowed). |
| Option board | The list of variants of one order, each with its own verdict, shortfall and relaxation. |
| Variant | One combination of order choices: sleeve length, border placement, fold scheme, join. |
| Remnant | The largest reusable rectangle left after a layout. |
| Image frame | Pixel coordinates of the still as captured. |
| Table frame | Millimetres on the table, fixed by the surveyed markers. |
| Cloth frame | Millimetres from the cloth corner where the reference edges meet; all marking distances use it. |
| Piece frame | A piece's own inches, origin at the top of its fold edge; drafting points use it. |
| Marker kit | Six printed AprilTag sheets, a check bar and the dark mat. |
| Table survey | One-time steel-tape measurement of the marker positions on a table. |
| Homography | The per-photo mapping from image to table frame computed from the markers. |
| Residual | Per-tag size and position error after the homography; the photo's own accuracy audit. |
| Rectified plan | The photo remapped to a metric raster (0.5 mm per pixel) with its residuals and guard. |
| Cloth record | What was read from the photo: outline with uncertainty, cut-outs, borders, flaws, repeat, grain. |
| Uncertain polygon | Outline whose every segment carries its own uncertainty in mm. |
| Capture modes | AI (segmenter plus edge snap), classic (segmentation against the mat), manual (tailor traces). |
| Gates | Live checks before the auto-shutter fires: tags seen, angle, steadiness, sharpness, glare, cloth in frame. |
| Refusal | A stage's stop with one cause and one action, never a degraded answer. |
| Stale plan check | Rigid comparison of a new outline with the planned one: Same, Slid (fine) or Changed (re-photograph). |
| Fold scheme | The way the cloth is folded for cutting: `LENGTHWISE` (one fold, selvedge to selvedge), `GATE` (both selvedges to the centre), `STRIP_THEN_FOLD` (a strip cut across for the sleeves, each part folded), `FLAT` (no fold, whole pieces). Decision 0009. |
| Flat layout | The single-layer layout of whole pieces that every fold scheme unfolds to. NO FIT is decided on it. |
| Fold direction | Lengthwise (selvedge to selvedge, fold along the warp) or crosswise (end to end). A question for the interviews. |
| Box mode | Planning with each piece's bounding rectangle, for tailors who draw their own curves. |
| Curve mode | `envelope` (solver uses a shape that contains any plausible curve) or `drawn` (the template curve). |
| Template | Data file describing a garment: measurements, rules, pieces, joins, variants. |
| Seam line | The line that will be stitched. |
| Cut line | The seam line pushed out by each edge's allowance; where the scissors go. |
| Allowance class | Edge category (side, shoulder, armhole, neck, hem, join, fold) carrying one allowance value. |
| Draft points | Named points of a piece used to speak its marking steps. |
| Reference profile | The allowances R4's size table was computed with; used only by self-checks. |
| Self-check | Validation run on every generated piece against formulas and S/M/L reference sizes. |
| Hidden join | A join placed where it is not seen when worn (centre back, under-arm inlay, under-sleeve). |
| Design change | A visible join offered as a style choice (cuff band, yoke, contrast panel, piping, patti). |
| Match group | Pieces that must show the print at the same phase (a sleeve pair, two back halves). |
| Print repeat | Distance after which a regular print repeats, found by autocorrelation. |
| One-way print | A print or nap that forbids turning a piece upside down. |
| Marking plan | The ordered steps (fold, reference line, anchors, points, allowances, cut) with spoken text. |
| Approval card | Shareable image or PDF of the chosen option, any join, time and short hash. |
| Event chain | Append-only order events, each hashing its payload and the previous event. |
| Backend chain | NPU, then GPU, then CPU for model inference, each self-tested before use. |
| Oracle | Python reference implementation used to check the Kotlin engine on the laptop. |

## Tailoring terms

| Term | Plain explanation |
|---|---|
| Direct drafting | Drawing the pattern with chalk straight on the cloth from measurements, no paper pattern. |
| Inlay | Indian trade word for seam allowance; side inlay is often 1 1/2 in so the blouse can be let out. |
| Margin | Extra allowance left for alteration; also used for inlay. |
| Seam allowance | Cloth between the stitch line and the cut edge. |
| Ease | Extra width beyond the body measurement so the garment can be worn; about 2 in at the bust in set A. |
| Bust, waist, underbust | Rounds of the body, taken over the bra the customer will wear. |
| Shoulder (to shoulder) | Width across the back between shoulder tips; formulas use half. |
| Blouse length | Shoulder to the blouse hem at the waist. |
| Sleeve round | Girth of the arm at the sleeve hem, taken loosely. |
| Armhole (armscye) | The opening for the arm, and its round measurement. |
| Neck depth | How far the neckline drops at centre front or centre back. |
| Sleeve cap | The curved top of the sleeve that is sewn into the armhole. |
| Dart | A stitched wedge that shapes flat cloth to the body; intake is its width. |
| Apex | Bust point; front darts aim at it. |
| Patti | A strip or band, such as the waist band under the bust. |
| Piping | A thin strip, often of border, finishing the neckline. |
| Binding / facing | Strip or shaped piece that finishes a raw edge such as the neck. |
| Yoke | A separate panel across the shoulders or waist. |
| Placket | Strip that carries hooks or buttons at an opening. |
| Lining | Inner layer cut from the same pattern, often plain cotton under zari. |
| Selvedge | The woven, non-fraying long edge of the cloth. |
| Grain / warp | Threads running along the length, parallel to the selvedge; pieces normally run with it. |
| Weft | Threads running across the width. |
| Bias | 45° to the grain; stretches; used for bindings and some cholis. |
| On the fold | A half piece whose centre line lies on the folded edge, opening into a whole piece. |
| Mirrored pair | Two pieces that are reflections, such as left and right sleeves, often cut through two layers at once. |
| Border | The decorated band woven along a sari's selvedges or across the blouse-piece end. |
| Pallu | The heavily decorated end of a sari. |
| Butta | A small repeated motif. |
| Nap | Pile (as on velvet) that looks different from each direction. |
| Blouse piece | The length of cloth, about 0.8 m, sold with a sari for the blouse. |
| Katori | Blouse with shaped cups in the front. |
| Princess cut | Blouse shaped by long seams over the bust instead of darts. |
| Sample | An existing well-fitting blouse the customer gives to copy. |
| Trial | A fitting before final stitching. |
| Staystitch | A line of stitching to stop an edge stretching before assembly. |
| Darzi, karigar | Tailor; skilled craftsman. |
| Kurti / kameez | Tunic; kameez is worn with salwar. |
| Lehenga | Long flared skirt, often cut in gores (tapered panels). |
| Pavadai / langa | Child's long skirt in South India; voni is the half-sari cloth worn with it. |

## Regional vocabulary

**Unverified words must not ship in the interface until a native-speaker tailor confirms them (0016).** Most rows are the R4 researcher's recall. Version 1 speaks English trade words inside Hindi sentences; icons and diagrams carry each term. Status is copied from R4 section 9.

| Concept | Hindi | Tamil | Telugu | Kannada | Status |
|---|---|---|---|---|---|
| Blouse | ब्लाउज़ / चोली | ரவிக்கை (ravikkai) | రవిక (ravika) / జాకెట్ | ರವಿಕೆ (ravike) | memory, unverified |
| Tailor | दर्ज़ी (darzi) | தையல்காரர் (thaiyalkaarar) | టైలర్ / దర్జీ | ದರ್ಜಿ / ಟೈಲರ್ | memory, unverified; "darzi", "karigar" seen in S10 |
| Measurement | नाप | அளவு (alavu) | కొలత (kolatha) | ಅಳತೆ (alate) | memory, unverified |
| Selvedge | संजाफ (sanjaf), गोट (got); किनारा (kinara) | ஓரம் (oram) = edge | not found | not found | Hindi snippet (S18); others memory, unverified |
| Border | बॉर्डर / किनारी (kinari) | கரை (karai) | అంచు (anchu) | ಅಂಚು (anchu) | memory, unverified |
| Pallu | पल्लू / आँचल (aanchal) | முந்தானை (mundhanai) | కొంగు / పమిట (kongu / pamita) | ಸೆರಗು (seragu) | "pallu / aanchal" snippet (S19); rest memory, unverified |
| Grain / warp | ताना (taana) | பாவு (paavu) | పడుగు (padugu) | not found | memory, unverified |
| Weft | बाना (baana) | ஊடை (oodai) | పేక (peka) | not found | memory, unverified |
| Bias | तिरछा (tirchha) / बायस | குறுக்கு / "bias" | "bias" | "bias" | memory, unverified; tailors likely say "bias" |
| Dart | डार्ट / चुन्नट | டார்ட் | డార్ట్ | ಡಾರ್ಟ್ | memory, unverified; almost always English |
| Seam allowance | inlay / margin (मार्जिन) | "inlay" / "margin" | "inlay" / "margin" | "inlay" / "margin" | "inlay" page read (S1, S2); local word not found |
| Seam / stitch | सिलाई | தையல் (thaiyal) | కుట్టు (kuttu) | ಹೊಲಿಗೆ (holige) | memory, unverified |
| Join (piecing) | जोड़ | இணைப்பு / "joint" | జాయింట్ | ಜೋಡಣೆ | memory, unverified; not confirmed anywhere |
| Shoulder | कंधा | தோள் (thol) | భుజం (bhujam) | ಭುಜ (bhuja) | memory, unverified |
| Sleeve | बाँह / आस्तीन | கை (kai) | చేయి / "sleeve" | ತೋಳು (tolu) | memory, unverified |
| Neck | गला | கழுத்து (kazhuthu) | మెడ (meda) | ಕುತ್ತಿಗೆ (kutthige) | memory, unverified |
| Waist | कमर | இடுப்பு (iduppu) | నడుము (nadumu) | ಸೊಂಟ (sonta) | memory, unverified |
| Chest / bust | छाती | மார்பு (marbu) | ఛాతీ (chaati) | ಎದೆ (ede) | memory, unverified |
| Fold | तह | மடிப்பு (madippu) | మడత (madata) | ಮಡಿಕೆ (madike) | memory, unverified |
| Lining | अस्तर | லைனிங் | లైనింగ్ | ಲೈನಿಂಗ್ | memory, unverified; "lining" is common |

English trade words confirmed in Indian sources: inlay (S1, S2), patti (S3), piping, darts, sample, karigar (S10), margin (snippet).
