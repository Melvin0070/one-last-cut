# Pattern drafting (`core:drafting`)

Status: draft v1, 17 Dec 2026. Evidence: [R4 tailoring domain](../research/R4-tailoring-domain.md) (source ids S1 to S5 below refer to it). Governed by decisions 0009, 0010, 0011, 0014 and 0016. Contracts: [system architecture](01-system-architecture.md). Nothing here has been checked against a real tailor's blouse; section 11 lists what must be.

## 1. Scope and stance

`core:drafting` turns an `Order` into `List<Piece>` and, after the solver has placed them, supplies the drafting points from which `GuidanceBuilder` builds a `MarkingPlan`. It is plain Kotlin with no Android imports.

Three rules run through the whole module:

1. **Formulas only from R4.** Every formula below names its source set (A = S1 dartless, B = S2 katori, C = S3 plain darted, D = S4 princess, F = allowance table). Where R4 has nothing, the item is marked *convention (ours)* or *open*, never filled with a guess presented as fact.
2. **Unsourced shape errs towards more cloth.** Where a curve's exact shape is unsourced, the polygon the solver sees is a superset of any plausible drawn curve (section 3.3). A FITS verdict then survives whatever curve the tailor chalks inside it.
3. **Templates are data** (0010). The engine knows points, edges, curves, allowances, folds, pairs, joins and variants. It knows nothing about blouses.

## 2. Template format

### 2.1 Model

Indicative Kotlin; this is the in-memory form after parsing the template file.

```kotlin
data class Template(
    val id: String, val version: Int, val units: Unit,                 // INCH for all v1 templates
    val measurements: List<MeasurementSpec>,
    val rules: List<PlausibilityRule>,
    val derived: Map<String, Expr>,                                    // named intermediate values
    val pieces: List<PieceSpec>,
    val joins: List<JoinSpec>,
    val variants: VariantSpec,
)
data class MeasurementSpec(val key: String, val label: TextKey, val range: ClosedRange<Double>,
                           val step: Double, val required: Boolean, val use: Use)     // DRAFT | CHECK_ONLY
data class PlausibilityRule(val expr: Expr, val severity: Severity, val field: String, val message: TextKey)
data class PieceSpec(
    val id: String, val name: TextKey, val optional: Boolean, val copies: Int,
    val points: Map<String, PointExpr>,                                // (x, y) in the piece's seam frame
    val edges: List<EdgeSpec>,                                         // closed loop, in order
    val fold: String?, val pairOf: String?,                            // edge id on the fold; mirrored twin
    val grain: Axis, val turns: Set<Turn>,
    val borderCapable: Set<String>, val matchGroup: String?,
    val marks: List<MarkSpec>,                                         // darts, notches, guide lines
)
data class EdgeSpec(val id: String, val from: String, val to: String,
                    val shape: Shape, val allowanceClass: AllowanceClass)   // LINE | CONCAVE(ctrl) | CONVEX(ctrl...)
enum class AllowanceClass { SIDE, SHOULDER, ARMHOLE, NECK, HEM, JOIN, FOLD, NONE }
```

Expressions are a closed arithmetic language: numbers and fractions, measurement keys, derived keys, `+ − × /`, `min`, `max`, and `band(x, table)` for stepped tables. No loops, no calls out. Parsing rejects any unknown identifier, so a template cannot reference a measurement it does not declare.

### 2.2 Worked example: `blouse.plain_darted` v1

Readable notation (YAML-like). Seam frame per piece: origin at the top of the fold edge, x across the body away from the fold, y downwards, inches.

```yaml
template: blouse.plain_darted
version: 1
units: inch
measurements:          # ranges are engineering placeholders (S to L widened), not sourced
  B:   { label: bust,             range: [28, 48],  step: 0.25, required: true }
  W:   { label: waist,            range: [22, 46],  step: 0.25, required: true }
  SH:  { label: shoulder,         range: [11, 18],  step: 0.25, required: true }
  BL:  { label: blouse_length,    range: [11, 20],  step: 0.25, required: true }
  SL:  { label: sleeve_length,    range: [3, 24],   step: 0.25, required: true }
  SG:  { label: sleeve_round,     range: [8, 20],   step: 0.25, required: true }
  FND: { label: front_neck_depth, range: [3, 10],   step: 0.25, required: true }
  BND: { label: back_neck_depth,  range: [2, 10],   step: 0.25, required: true }
  AH:  { label: armhole,          range: [12, 24],  step: 0.25, required: false, use: CHECK_ONLY }
rules:
  - { error: "W <= B + 6",          field: W,   why: US-303 }
  - { error: "SH < B / 2",          field: SH,  why: "shoulder point must lie inside the chest line (derived)" }
  - { error: "SH / 2 - 2 >= 0.5",   field: SH,  why: "neck point must clear the fold (derived)" }
  - { error: "FND < BL",            field: FND }
  - { error: "BND < BL",            field: BND }
  - { error: "SL >= B / 8 + 1 / 2", field: SL,  why: "hem must sit at least 1 in below the cap (derived)" }
  - { warn:  "SG / 2 <= B / 6 + 1", field: SG,  why: "sleeve wider at hem than at under-arm" }
  - { warn:  "B >= 30 and B < 45",  field: B,   why: "outside S3 bust-point table; no apex guidance" }
derived:
  armB:   B/6 + 1/2          # A: back armhole depth (1-4)
  armF:   B/6 + 1/4          # A: front armhole depth (1-3)
  chestX: B/4 + 1/2          # A: chest half width at seam (7-4, 6-3)
  waistX: W/4 + 1            # A: back waist half width (13-2); front adopted the same, corroborated by B front C
  shX:    SH/2 + 1/2         # A: shoulder point from centre (1-5)
  neckX:  shX - 5/2          # A: front shoulder strap 2 1/2 (8-4); back made equal (seams must match)
  frontL: BL + 3/2           # B: front = back length + 1 1/2
  capH:   B/8 - 1/2          # A: sleeve cap height (1-4)
  slvHalf: B/6 + 1           # B: sleeve width, read as half width (see 3.2)
  hemHalf: SG/2              # B: sleeve hem SG/2, half width
  apexX:  band(B, [30:3.25, 33:3.5, 36:3.75, 39:4, 42:4.25, 45:none])   # C
  fDart:  band(B - W, [0:1, 4.01:2, 6.01:3])                            # D (princess), borrowed
pieces:
  back:
    fold: cb
    grain: warp
    turns: [0, 180]
    points: { CBN: [0, BND], NP: [neckX, 0], SP: [shX, 0], CP: [chestX, armB], WP: [waistX, BL], CBW: [0, BL] }
    edges:
      - { id: neck,     CBN -> NP,  shape: concave(ctrl: [neckX, BND]), class: NECK }
      - { id: shoulder, NP -> SP,   shape: line,                         class: SHOULDER }
      - { id: armhole,  SP -> CP,   shape: concave(ctrl: [shX, armB]),   class: ARMHOLE }
      - { id: side,     CP -> WP,   shape: line,                         class: SIDE }
      - { id: hem,      WP -> CBW,  shape: line,                         class: HEM }
      - { id: cb,       CBW -> CBN, shape: line,                         class: FOLD }
    border_capable: [hem]
    marks: [ { dart: { centre: [waistX/2, BL], intake: 3/4, length: 9/2 } } ]   # A (17-16, 18-19)
  front:
    fold: cf
    grain: warp
    turns: [0, 180]
    points: { CFN: [0, FND], NP: [neckX, 0], SP: [shX, 0], CP: [chestX, armF], WP: [waistX, frontL], CFW: [0, frontL] }
    edges: same ids and classes as back, cf on the fold
    border_capable: [hem]
    marks: [ { dart: { centre: [apexX, frontL], intake: fDart, length: open } } ]
  sleeve:
    pair_of: sleeve_r          # sleeve_r is generated as the mirror image
    grain: warp
    turns: [0, 180]            # variant border.sleeve_hem widens this to [0, 90, 180, 270]
    points: { UL: [0, capH], CT: [slvHalf, 0], UR: [2*slvHalf, capH],
              HR: [slvHalf + hemHalf, SL], HL: [slvHalf - hemHalf, SL] }
    edges:
      - { id: cap,     UL -> UR via CT, shape: convex, class: ARMHOLE }
      - { id: under_r, UR -> HR, shape: line, class: SIDE }
      - { id: hem,     HR -> HL, shape: line, class: HEM }
      - { id: under_l, HL -> UL, shape: line, class: SIDE }
    border_capable: [hem]
    match_group: sleeve
  binding:                     # optional; R4 "1 to 1.5 in x neck length + 1", memory, unverified
    optional: true
    rect: { w: 3/2, h: "neck_seam_length(front) * 2 + neck_seam_length(back) * 2 + 1" }
    class: NONE
    turns: [0, 90, 180, 270]
    border_capable: [long_edge]
  patti:                       # optional waist band; B front C: 2 1/2 wide x (W/4 + 1), 4 pieces
    optional: true
    copies: 4
    rect: { w: 5/2, h: W/4 + 1 }
    class: NONE
    turns: [0, 180]
joins: [cb_seam, underarm_piecing, inner_sleeve_piecing]    # section 7
variants:
  sleeve_length: from_order        # values the tailor marks acceptable; solver adds "shorten by N mm"
  border: [none, sleeve_hem, back_hem, neck_piping]          # US-307
  fold_schemes: [lengthwise, gate, strip_then_fold, flat]    # FoldScheme; order is the try order, simplest first
  curve_mode: envelope             # default until section 11 item V3 passes
```

## 3. The plain darted blouse, piece by piece

### 3.1 Drafting points

M worked values use bust 36, waist 30, shoulder 14, blouse length 14, sleeve length 8, sleeve round 11, back neck depth 5.5, front neck depth 7 (the last two are example inputs, not references).

**Half back, on the fold (centre back = fold edge).**

| Point | Meaning | x | y | M (in) | Source |
|---|---|---|---|---|---|
| CBN | Back neck at centre back | 0 | BND | (0, 5.5) | measurement |
| NP | Neck point on shoulder line | SH/2 − 2 | 0 | (5, 0) | derived from A 1-5 and A 8-4 |
| SP | Shoulder point | SH/2 + 1/2 | 0 | (7.5, 0) | A 1-5 |
| CP | Chest line at side | B/4 + 1/2 | B/6 + 1/2 | (9.5, 6.5) | A 7-4, A 1-4 |
| WP | Waist at side | W/4 + 1 | BL | (8.5, 14) | A 13-2 |
| CBW | Waist at centre back | 0 | BL | (0, 14) | A 1-2 (read as in 3.2) |
| Dart | Waist dart centred on the waist line | (W/4 + 1)/2 | BL | 4.25; intake 3/4, length 4 1/2 | A 17-16, 18-19 |

**Half front, on the fold (centre front = fold edge).** Same construction with FND for the neck, armhole depth B/6 + 1/4 (A 1-3, M 6.25), and length BL + 1 1/2 (B, M 15.5). Waist half width W/4 + 1 (A gives it for the back only; we adopt it for the front, corroborated by B's front C band of W/4 + 1). The waist dart sits at the bust-point offset from the fold (C table: 3.75 in at M) with intake from D's B − W table (2 in at M). Dart length and apex height are *open*: no source gives them for this style, so the app marks the dart's centre line and intake at the waist and the tailor finishes it.

**Sleeve pair.** Full sleeve, symmetric about its centre line. Cap top CT at (B/6 + 1, 0); under-arm points at x = 0 and x = 2(B/6 + 1), y = B/8 − 1/2 (A; M: 4); hem at y = SL, half width SG/2 either side of the centre (B; M: 5.5). M seam-line width 14 in, height 8 in.

**Neck binding (optional).** Strip 1 1/2 in wide by the total neck seam length plus 1 in. *Memory, unverified* in R4; width at the top of R4's 1 to 1.5 in range so the strip errs towards more cloth. Straight grain in v1 (see conflict C2).

**Waist patti (optional).** Four strips 2 1/2 in by W/4 + 1 (B front C, sourced). Under a fold scheme two placements cut four strips; flat takes four (section 6).

### 3.2 Conflicts between sources and the readings we adopt

| Item | Readings found | Adopted | Why |
|---|---|---|---|
| Back armhole depth | A: B/6 + 1/2; B: B/6 − 1/2; C: AH/2 below shoulder; D: AH/2 − 1 | A | R4's S/M/L reference table is computed from A; one coherent set beats a mix. AH is kept as a check (section 5). |
| Shoulder point | A: SH/2 + 1/2; B: SH/2 − 1/2; C: SH/2 − 1 1/2; D: SH/2 + 1/4 | A | Same reason. The 2 in spread across sources is the largest single risk; item V1. |
| Neck width | Not given by any source | Derived: shoulder point minus A's 2 1/2 in front strap; back made equal | Shoulder seams must be the same length to be sewn; this is construction, not a new formula. |
| Shoulder slope | Not given | 0 (shoulder on the top line) | A drop only removes cloth, so 0 is the superset. Item V2. |
| "BL + 1/2" in A 1-2 | (a) the 1/2 is top allowance; (b) the 1/2 is length ease | (a): seam height = BL | Under (a) the shop's shoulder allowance replaces it. The two readings differ by 12.7 mm, more than tolerance; item V1. |
| Front length | A: not given; B: back + 1 1/2 | B | Only source. Front hem kept straight (superset); the extra length at the side is taken by the bust dart, which no source quantifies. |
| Sleeve cap height | A: B/8 − 1/2; B: B/8 − 3/4 | A | Matches the reference table. |
| Sleeve width | B: B/6 + 1; R4's table reads it as the full width (M: 7 in at seam); C: 16 in blank | Half width: seam width 2(B/6 + 1) | A 7 in seam width cannot pass an 11 in sleeve round. B's hem of SG/2 is also a half width, and the C blank of 16 in matches 14 in plus C's 1/2 in allowances. This changes the cloth estimate in R4 section 3.4; conflict C9. |
| Front neck shaping | C: "1/4 in inward shaping" | Applied to the curve only, not to the neck point | Too terse to place a point; item V4. |
| S3 back neck depth | 5.5 in standard vs 8 in in its own worked example | Measured value only; no default | Known misprint in S3. |
| Bust-point bands | C: 30-32, 33-35, ... 42-44 | Half-open bands [30, 33), [33, 36), ...; outside 30-45 no apex guidance | C leaves gaps for fractional busts. |
| Front dart intake | D (princess): B − W under 4: 1; over 4: 2; over 6: 3 | Borrowed, with ≤ 4 → 1, (4, 6] → 2, > 6 → 3 | No plain-darted source; marking only, it does not change the outline. |

### 3.3 Curves as polylines

Curve shapes are *convention (ours)*: no source gives armhole, neckline or cap curves (R4 3.3).

- **Drawn curves.** Neck and armhole are quadratic Béziers between their sourced end points with the control point at the inner corner (neck: (neckX, BND); armhole: (shX, armB)), so each leaves the shoulder square and meets the fold or chest line square. The cap is two quadratic Béziers meeting at CT with horizontal tangent there.
- **Flattening.** Adaptive subdivision until the sagitta is at most 0.5 mm. Vertices of convex runs (the cap) are pushed outward by 0.5 mm so the polygon contains the curve; chords of concave runs (neck, armhole) already lie outside the curve.
- **Two curve modes.** `envelope` (default in v1): the solver polygon uses the chord for neck and armhole (concave, so the chord holds every scooped curve) and a flat top at y = 0 for the cap (the only superset of an unknown convex cap). `drawn`: the solver polygon uses the flattened curves. Marking uses the drawn curve in both modes. `drawn` becomes default only after item V3.
- Every polyline vertex keeps its edge id, so allowances and border rules follow the curve.

## 4. Seam line and cut line

| Edge class | Default (in) | Shop setting | Notes |
|---|---|---|---|
| SIDE | 1 1/2 | yes | Indian "inlay" convention (A, B, C); sleeve under-arm seams use this class |
| SHOULDER | 1 | yes | A front strap "+1 seam" |
| ARMHOLE | 1/2 | yes | C; sleeve cap uses this class |
| NECK | 1/2 | yes | 0010 default; sources say 1/4 |
| HEM | 1 1/2 | yes | A, B |
| JOIN | 1/2 | yes | *engineering call*: no source; the smallest 0010 default |
| FOLD | 0 | no | |
| NONE | 0 | no | strips sized as cut |

Defaults are decision 0010 (an engineering call in R4 F, not a standard). Offset method in `core:geometry`: the cut region is the union of the seam polygon, one outward strip per edge of that edge's allowance width, and a bevel at each convex corner (convex hull of the two strip ends). This handles unequal neighbours (1/2 in armhole beside 1 1/2 in side) without the long mitres of line intersection, and never yields less cloth than the per-edge rule. `cutLine` is that region's boundary; `seamLine` is the polygon itself. Fold edges carry 0 and stay on the fold.

## 5. Self-checks

### 5.1 Reference sizes and bounding dimensions

Sizes from R4 3.4. The reference run uses S1's own allowances (side 1 1/2, hem 1 1/2, top 1/2 at shoulder and cap), because R4's table was computed that way; shop allowances then shift the result by known amounts. Inches.

| Dimension | S | M | L | Formula | Note |
|---|---|---|---|---|---|
| Back height (cut) | 15.5 | 16 | 16.5 | BL + 2 | |
| Back width at chest (cut) | 10 | 11 | 12 | B/4 + 2 | |
| Back armhole depth (seam) | 5.83 | 6.5 | 7.17 | B/6 + 1/2 | |
| Back hem half width (cut) | 9 | 10 | 11 | W/4 + 2 1/2 | |
| Front height (cut) | **17** | 17.5 | 18 | BL + 3 1/2 | R4 prints 16.5 for S; its own formula gives 17 |
| Front width (cut) | 10 | 11 | 12 | B/4 + 2 | |
| Sleeve height (cut) | 9 | 10 | 10.5 | SL + 2 | |
| Sleeve cap height (seam) | 3.5 | 4 | 4.5 | B/8 − 1/2 | |
| Sleeve width (cut), R4 | 9.3 | 10 | 10.7 | B/6 + 4 | Not used: impossible, see 3.2 |
| Sleeve width (cut), adopted | 15.7 | 17 | 18.3 | 2(B/6 + 1) + 3 | Warning only, ± 25 mm, until V5 |

Sizes: S bust 32, waist 26, shoulder 13, length 13.5, sleeve 7, round 10; M 36, 30, 14, 14, 8, 11; L 40, 34, 15, 14.5, 8.5, 12.5.

Tolerance: 5 mm on every row except the adopted sleeve width (US-302). These run as JVM unit tests on every template change and at app start.

### 5.2 Checks on every generated piece

| Check | Fails as |
|---|---|
| Seam polygon simple, counter-clockwise, area > 0 | `Invalid` with `FieldError(piece id, "geometry")` |
| Cut region contains the seam polygon; each edge's offset equals its allowance within 0.1 mm | `Invalid` |
| Fold edge straight, allowance 0, on x = 0 | `Invalid` |
| Every point finite and inside a 60 × 60 in box | `Invalid` |
| Bounding box within 5 mm of the closed forms in 5.1 evaluated at the order's measurements (any size, not only S/M/L) | `Invalid`: the code drifted from the formula |
| Front and back shoulder seams equal length | `Invalid` (construction) |
| Sleeve cap seam length ≥ front plus back armhole seam length (drawn curves) | warning (derived) |
| Drafted armhole round within 1 in of AH, when AH is given | warning (derived) |
| Tailor nudge (US-305) moves a point by more than 2 in | warning, recorded with the order |

`Drafter.draft` collects every error and returns them together as `Invalid(errors)`, each a `FieldError(field or piece id, reason key)`; the table's `Invalid` rows are such entries. Warnings travel in `Drafted.warnings` (conflict C7).

## 6. Fold schemes, box mode

Order option `foldSchemes: Set<FoldScheme>` (contract; decision 0009 and its amendment of 17 Dec 2026). The enum is `LENGTHWISE`, `GATE`, `STRIP_THEN_FOLD`, `FLAT`.

- `LENGTHWISE`: one fold, selvedge to selvedge, along the warp at half width.
- `GATE`: both selvedges folded to the centre, two folds, so two pieces can each sit on a fold side by side.
- `STRIP_THEN_FOLD`: a strip is cut across the width for the sleeves and folded in half so both sleeves are cut as a pair; the remainder is folded on its own, by `LENGTHWISE` or `GATE`.
- `FLAT`: no fold. Half-pieces are unfolded about their fold edge into whole pieces, pairs become two mirrored pieces, and the tailor marks from a chalked centre line.

Rules:

- The flat layout is the superset of every fold layout. NO FIT is declared only when the complete flat search fails. A miss under one scheme reads "does not fit with this fold".
- Schemes are tried simplest first: `LENGTHWISE`, `GATE`, `STRIP_THEN_FOLD`, `FLAT`.
- A flaw under any layer blocks that place for every layer.
- Building the scheme-specific problems (strip depth, remainder, gate widths) lives in `core:planning`, not here. Drafting only supplies half-pieces, pairs and copies, and this table defines what each means under a scheme and which words the instructions use.

| | `LENGTHWISE` | `GATE` | `STRIP_THEN_FOLD` | `FLAT` |
|---|---|---|---|---|
| Fold pieces (back, front) | Half piece, fold edge on the one fold; they stack along the length | Half piece, fold edge on one of the two folds; two can sit side by side | Taken from the remainder, folded by `LENGTHWISE` or `GATE` as chosen | Reflected across the fold edge into one whole piece, `foldEdge = null` |
| Pairs (sleeves) | One placement through both layers gives both | Same, on either fold side | Cut from the folded strip, one placement through both layers | Two pieces, the second mirrored, two placements |
| Copies (patti ×4) | Two placements, each through both layers | Two placements, or one per fold side | Two placements in the remainder, or in the strip if it fits | Four placements |
| Flaws | A flaw on either layer blocks both | A flaw on any of the layers blocks that place for all | Same, for strip and remainder separately | Only where it lies |
| Instruction words | "on the fold"; "through both layers"; "fold selvedge to selvedge" | "fold both selvedges to the centre"; "on the left fold", "on the right fold" | "cut a strip across, this deep"; "fold the strip in half"; then the remainder's words | "centre line"; distances from the centre line both ways |

Crosswise folding (end to end) is not a version 1 scheme: a fold piece on it would run its length across the grain, which the template forbids by default (turn 90). It stays interview item V6.

**Worked check (hand arithmetic, to be confirmed by the solver fixtures).** Size M on a 0.8 m × 44 in piece (31.5 in × 44 in), with the section 5.1 sizes.

- `LENGTHWISE`: back 16 in plus front 17.5 in is 33.5 in of fold needed on the one lengthwise fold, against 31.5 in available. It fails, so the order reads "does not fit with this fold".
- `STRIP_THEN_FOLD`: cut a sleeve strip 10 in deep across the width. Two 17 in sleeves take 34 in, within the 44 in width. The remaining 31.5 − 10 = 21.5 in is gate-folded with back and front side by side (22 + 22 = 44 in), and 16 in and 17.5 in both fit within 21.5 in. It fits.

**Box mode** (US-308). Each piece is replaced by the axis-aligned bounding rectangle of its cut region in the piece frame, keeping fold edge, pair, grain, turns and border edges. Instructions give the rectangle's anchor corner and its two sides only. Joins split rectangles the same way they split pieces.

## 7. Join catalogue

**Hypothesis until three tailors confirm it (0011; R4 section 5: no source documents joins).** Data, per template, one join per order.

```yaml
joins:
  cb_seam:                                   # R4 J4, memory, unverified
    kind: hidden
    applies_to: back
    split: along the fold edge cb
    result: back_l + back_r as a mirrored pair; cb edge becomes class JOIN on both
    under_fold: one placement through both layers, anywhere (no longer tied to the fold); under `FLAT`, two placements
    match_group: back                        # print phase kept across the seam
    worn: join.worn.centre_back              # "a seam down the centre of the back"
  underarm_piecing:                          # R4 J1, memory, unverified; inlay is sourced (A, B)
    kind: hidden
    applies_to: [back, front]                # solver picks one; both sides of that piece, mirrored
    split: line parallel to edge side, s outside the seam line; s: [1/2]   # placeholder
    result: main piece cut at seam + s + JOIN; strip from seam + s − JOIN to seam + SIDE
    requires: "SIDE >= s + JOIN + 1/4"
    gain_per_side: SIDE − s − JOIN           # 1/2 in with defaults
    worn: join.worn.side_inlay               # "inside the side seam, under the arm; not seen when worn"
  inner_sleeve_piecing:                      # R4 J7, memory, unverified
    kind: hidden
    applies_to: sleeve
    split: line parallel to under_l (or under_r), u inside the seam line; u: [3/2, 5/2]   # placeholders
    result: main sleeve + under-strip, both mirrored pairs, JOIN on both new edges
    match_group: sleeve
    worn: join.worn.under_sleeve             # "on the underside of the sleeve, beside the under-arm seam"
design_changes:                              # shown as design choices, never as hidden joins
  cuff_band:      { from: J3, sleeve shortened by band height h (tailor enters); band rect hem width + 2 SIDE, border-capable }
  neck_piping:    { from: J5, the binding piece cut on the border }
  waist_patti:    { from: J6, the patti pieces, any cloth or contrast }
  back_yoke:      { from: J8, back split across at yoke depth y (tailor enters); JOIN on both edges }
  contrast_panel: { from: J9, a named piece moved to other cloth and removed from this problem }
```

Lining substitution (R4 J2, ranked first in R4) is not a join and is not in v1: it moves an inner piece to other cloth. It fits the `contrast_panel` mechanism later.

A join turns one `Piece` into two, each with JOIN allowance on the new edge, the split recorded in both pieces' draft points so the marking plan can say where to stitch. The card names the join by its `worn` phrase.

## 8. Marking instructions

### 8.1 From placement to steps

1. **Fold step** (any scheme but `FLAT`): the scheme, and the fold's distance from each selvedge or from the end.
2. **Reference line.** Distances run from the fold, the selvedge and the border. If no straight reference crosses the length (border along the selvedge, ragged end), the first step chalks a cross line square to the fold at a stated distance from the end corner; all along-length distances are then from that line.
3. **Per piece, in cutting order:** the anchor corner (the cut-line bounding corner nearest the origin) as two distances in the cloth frame; then the drafting points in the piece frame from that corner, seam line first; then one allowance step per edge class ("add 1 1/2 in at the side"); then the cut.
4. **Rounding.** Every distance is rounded to the nearest 1/8 in (half up, worst error 1.6 mm). The rounded layout is verified again by the solver's exact check; it cannot fail while minimum clearance ≥ guard ≥ 5 mm, but if it does, guidance is refused. The reported clearance is the post-rounding value. Marking error lives in the seam allowance (0007).

**What is built for the flat blouse** (`TemplateDrafter.tapeGuide`, #296). Each mark has two distances, both from the edges of the cloth: along the grain from the left edge of the plan, and across from its top edge. The marks are the template's named points, the dart marks, and the deepest point of each curve; each curve is then one joining step. The allowances follow as distances outside the stitching line. Size M takes 74 steps; its cut outlines have 348 vertices.

Solved layouts sit so close to the guard that rounding alone breached it in all 254 size M layouts tried. So a whole piece may first slide by at most 2 mm, keeping its shape, and then every mark is rounded to the nearest eighth (at most 1.587 mm on each axis). The cutting outline redrawn from the rounded marks must pass the exact check with the full guard and gap; if no slide passes, guidance is refused. This assumes the tailor draws the curve through the marks; how far a hand-drawn curve strays is not measured.

```kotlin
data class MarkingStep(
    val index: Int, val pieceId: PieceId?, val kind: StepKind,        // FOLD, REFERENCE, ANCHOR, POINT, CURVE, DART, ALLOWANCE, CUT
    val from: List<Reference>,                                         // FOLD, SELVEDGE, BORDER, REFERENCE_LINE, PIECE_CORNER, POINT(id)
    val distances: List<Eighths>,                                      // value class over Int: 1/8 in units
    val textKey: String, val args: Map<String, SpokenArg>,
)
data class DraftPoint(val id: String, val at: PointMm, val edges: Set<String>, val textKey: String)   // contract; piece seam frame
```

The earlier proposal `(id, at, edge: String?, kind: PointKind)` maps onto the contract shape as follows. `edges` is the set of edge ids the point lies on: one for a point on an edge, two for a corner, empty for an interior mark such as a dart apex. `textKey` replaces `kind` and selects the spoken phrase, one key per kind of point:

| `textKey` | Point |
|---|---|
| `mark.corner` | Corner where two edges meet (`edges` has both) |
| `mark.curve_point` | Point on a curved edge, measured to shape the curve |
| `mark.dart_apex` | Dart apex or the end of a dart centre line (`edges` empty) |
| `mark.dart_intake` | Dart intake at the waist edge |
| `mark.notch` | Notch or match mark on an edge |
| `mark.split` | End of a join split line (section 7) |

Numbers render per locale from `Eighths`: English "twelve and three eighths inch"; Hindi digits with fraction words still open (O3). Trade words stay English (0016).

### 8.2 Worked examples (size M, shop defaults; distances illustrative, not a solved layout)

**Example 1: fold and back anchor.** Steps `fold.lengthwise {width: 22}` and `anchor.fold_reference {piece: 1, name: back, along: 1 1/4, across: 0}`.

- EN: "Fold the cloth selvedge to selvedge, right side inside. The fold is 22 inches from the selvedge. Piece 1, back, on the fold. Along the fold, from the chalk line, measure 1 and a quarter inch. Mark the top corner."
- HI (Devanagari for speech): "कपड़े को सेल्वेज से सेल्वेज मिलाकर फ़ोल्ड कीजिए, सीधी तरफ़ अंदर। फ़ोल्ड सेल्वेज से 22 इंच पर है। पीस 1, बैक, फ़ोल्ड पर। फ़ोल्ड के साथ, चॉक लाइन से सवा 1 इंच नापिए। टॉप कॉर्नर का निशान लगाइए।"
- HI (screen): "Kapde ko selvedge se selvedge milakar fold kijiye ... Piece 1, back, fold par. Fold ke saath, chalk line se 1 1/4 inch naapiye. Top corner mark kijiye."

**Example 2: sleeve pair with the hem on a selvedge border.** Variant `border.sleeve_hem` turns the sleeve 90° so its hem lies along the border. Steps `anchor.selvedge_reference {piece: 3, name: sleeves, along: 18 1/2, across: 1/4}` and `point.along_border {length: 17}`.

- EN: "Piece 3, sleeves, through both layers. Along the selvedge, from the chalk line, measure 18 and a half inches. From the selvedge, measure a quarter inch in. This is the hem corner. The hem runs along the border for 17 inches."
- HI: "पीस 3, स्लीव, दोनों लेयर एक साथ। सेल्वेज के साथ, चॉक लाइन से साढ़े 18 इंच नापिए। सेल्वेज से पाव इंच अंदर। यह हेम का कॉर्नर है। हेम बॉर्डर के साथ 17 इंच चलेगा।"

Hindi strings are drafts for a native-speaker tailor (0016); "सवा", "साढ़े", "पाव" are open item O3.

## 9. Further garments in the same format

| Garment | Pieces | Fold / pairs | Border edges | Joins | Formula status | Format needs |
|---|---|---|---|---|---|---|
| Princess-cut blouse (US-309) | back with dart; front panels split L-A-M and N-A-O; yoke; plackets 1 1/2 and 2 1/2; sleeves; lining | back and centre front on fold; side panels paired | sleeve hem, back hem | as blouse | Sourced, D (S4); princess seams 1/4 in | none new; a JOIN-like class at 1/4 for princess seams |
| Kurti / kameez | front, back, 2 sleeves, neck facing, optional side panels | front and back on fold; sleeves paired | hem, sleeve hem | side panels as design change | Measurement list sourced (S5, 11 items); formulas not in R4 | none new; needs S5 re-read |
| Lehenga skirt from a sari | n gores, waistband | gores paired | hem (border straight on a sari) | border cut and applied as design change | None sourced | `copies` from an expression (gore count); straight-hem rule for border gores |
| Pavadai (child's langa) | gathered skirt rectangles, bodice, waistband | skirt panels as copies | skirt hem | none | None sourced | rectangles only; bodice could reuse the blouse with child ranges |

## 10. Open items

| # | Item | Owner |
|---|---|---|
| O1 | Plausibility ranges are placeholders; replace with tailor-supplied extremes | V |
| O2 | Front dart length and apex height; bust dart at the side for the 1 1/2 in front length | V, tailor |
| O3 | Hindi number words for fractions (सवा, साढ़े, पौने, पाव) versus English fractions inside Hindi | A, interviews |
| O4 | Join placeholders s and u, and the JOIN allowance default | V, interviews |
| O5 | Whether the binding strip is ever cut on the bias in practice | interviews |
| O6 | Neck width as a measurement instead of derived, if tailors take it | interviews |

## 11. To validate with a real tailor before the formulas are trusted

- **V1.** Draft size M from this spec on paper, lay a tailor's finished M blouse (opened at the seams) on it: shoulder point, armhole depth, top allowance reading, within 5 mm. Decision 0010's revisit trigger.
- **V2.** Shoulder slope: measure the drop on three tailors' pieces.
- **V3.** Trace a tailor's chalked armhole, neck and cap; check `envelope` contains them and measure how much cloth `drawn` would save.
- **V4.** Front neck shaping and front neck width.
- **V5.** Sleeve width at the under-arm on three real sleeves; settles the B/6 + 1 reading.
- **V6.** Crosswise (end to end) folding, and whether crosswise-folded cloth ever carries back or front on the fold.
- **V7.** Whether a border sleeve hem is cut across the grain (the 90° variant).
- **V8.** Every row of the join catalogue: used, called what, accepted by customers, asked first.
- **V9.** Shop allowances in practice, per edge.
- **V10.** The Zarapkar book (R4 3.3) against sets A to D.
- **V11.** A sari blouse usually opens at the front with hooks. Confirm whether the front is drafted on the fold and then slashed, or cut as two halves with an extension, and how wide the extension and the placket strips are. Until then the front is planned on the fold and the placket strips are optional pieces.

## Conflicts raised, and how they were settled (17 Dec 2026)

| # | Raised | Ruling |
|---|---|---|
| C1 | No JOIN allowance class | `AllowanceClass` (with `JOIN`) and `EdgeAllowances(byClass)` are in `core:model`. |
| C2 | Turns cannot express bias grain | Version 1 uses straight-grain binding. No change. |
| C3 | `DraftPoint`, `EdgeRef` undefined | The contract defines both: `DraftPoint(id, at, edges, textKey)` and `EdgeRef(pieceId, edgeId)`. Section 8.1 uses those shapes. |
| C4 | The option planner needs a drafter, the solver module cannot import one | New module `core:planning` holds the planner, variants, fold schemes and join splits; it depends on `core:solver` and `core:drafting`. |
| C5 | `Order` lacked fold, curve mode, sleeve lengths, optional pieces, nudges | `OrderOptions` is now defined with these fields. |
| C6 | Copies and the meaning of `mirrorOf` | Every copy is its own piece. A pair is one placement through two layers under a fold and two placements when flat. |
| C7 | `DraftResult` carried one error and no warnings | `Drafted(pieces, warnings)` or `Invalid(errors)`. |
| C8 | Cloth frame needs a cross line when border and selvedge are parallel | Accepted: the marking plan starts with a chalked cross line at a stated distance from the cut end. |
| C9 | R4's sleeve width cannot be right | The reading here is adopted; R4 section 3.4 carries a correction note. The reference table for US-302 is section 5.1 of this document. The fit of a 0.8 m piece was rechecked by hand and led to the fold-scheme amendment of decision 0009; the solver's fixture set must include it. |
| C10 | Shoulder default differs from the S1 profile | Self-checks use the S1 profile; shop defaults then add a known 1/2 in. No change. |
