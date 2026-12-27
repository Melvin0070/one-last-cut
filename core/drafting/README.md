# Drafting template files

## T-305 verified flat marking (partial)

The drafting-only replay can mark a template's straight-edged flat pieces, including shaped seam and cut outlines.
It re-drafts the order to establish straight-edge provenance, checks that the exact cut ring matches the solver input,
and independently checks the placed cut against the guarded cloth, holes, flaws and the other pieces. A bare `Piece`
cannot establish that its edges are straight rather than envelope chords, so the piece-only `FlatGuidanceBuilder`
accepts only rectangular seam and cut rings with corner-only marks. Its caller must supply every piece in the intended
layout. It does not derive an order or select a subset of pieces.

For shaped pieces, use the approved square selvedge and cross border. Their extents must cover the work area, and cloth
must cover the rectangle from the reference origin to the marking extent without holes. Flaws do not interrupt measuring
but the cut must not touch them. Edge guards and the gap between pieces must be positive. Mark the measuring corner
from the approved edges and measure each numbered point from it along the two cloth axes. Chalk both closed loops
through the points in the specified order, using a straightedge, before cutting anything. Where both outlines share a
vertex, their labels designate the same physical mark. The cut loop already includes allowances.

Only exact eighth-inch distances are emitted. For a trusted straight draft, the measuring corner can move to the nearest
1/8 inch on each axis (half-up, using 3175 µm per eighth). Every seam and cut offset from that corner must already be an
exact eighth. The two outlines move together without changing allowances, dimensions or shape. Both the original and
replayed layouts must independently pass the reference, work-area and geometry checks, including gaps between replayed
pieces. For `FlatGuidanceBuilder`, the same rigid replay applies to rectangles with an additional 2 mm Euclidean
limit on anchor movement; the original and replayed cuts must also retain the exact base guard from raw flaws.
One-way cloth permits turn zero only. All marks are made before any cut. No post-snap solver proof is reported.

This can mark a separately supplied flat layout for the optional bundled blouse waist patti strips when their dimensions
are already on the tape. A full plain darted blouse is still refused: neither the envelope chords nor the padded DRAWN
packing rings are true curve instructions, and the renderer must not omit the front/back darts. Folds, curves, darts,
pairs, joins, and border or print matching are not supported. This does not add a blouse workflow or establish paper
acceptance for #28.

T-301 takes a JSON document as text using `TemplateLoader.load`. It returns a parsed
`Template` or `Invalid(field, reason)`. Paths are relative to the document root
(`$` for a document-level failure); array indices are zero-based. The loader does
not draft an order or certify any geometry. Numeric literals in expressions are
in inches; generated geometry must cross the unit boundary before using the
shared model.

## Version 1

- Required root fields: `template` (stable identifier), `version` (`1`), `units`
  (`"inch"`), `measurements` and `pieces` (keyed objects). `rules`, `derived`, `joins`
  and `variants` can be omitted.
- A measurement has `label` (text key), `range` (two increasing numbers within
  0 to 1000 inches), `step` (at least 1/64 inch and no wider than the range), `required` (boolean),
  and optionally `use` (`DRAFT`, default, or `CHECK_ONLY`). A rule has `field` (a
  measurement key), `message` (text key) and exactly one of `error` or `warn`
  (condition string). Conditions are comparisons (`<`, `<=`, `==`, `!=`, `>=`, `>`)
  optionally joined with `and`.
- Expressions are JSON numbers or strings. Strings accept named measurements and
  derived values, parentheses, unary minus, `+`, `-`, `*`, `/`, two-argument `min`
  and `max`, and `band(x, [lower:value, ...])`. Band lower bounds are strictly
  increasing and inclusive; a value may be `none`. Derived values may refer
  forward but not cyclically. Rules may use check-only keys; construction may not.
- A piece has `name`, `grain` (`warp` or `weft`), `turns` (unique degrees from
  `0`, `90`, `180`, `270`), and either `points` and `edges` or `rect`. Each point is
  `[x, y]`, and each edge has `id`, `from`, `to`, `class` (shared allowance class)
  and `shape`: `"line"`, `{"concave": [x, y]}` or `{"convex": [[x, y], ...]}`.
  Edges must form an ordered closed loop. A `rect` specifies `w`, `h` and `class`,
  producing `top`, `right`, `bottom` and `left` edges.
- Optional piece fields: `optional` (defaults false), `copies` (1 to 64, defaults one),
  `fold` (the straight edge with class `FOLD`), `pair_of` (ID reserved for a
  generated mirrored twin), `border_capable` (list of non-fold edge IDs),
  `match_group` (ID) and `marks` (list of `{"dart": {"centre": [x, y], "intake":
  expr, "length": expr}}`; omit dart length for an open length).
- A join has `worn` (text key), optional `match_group` and `requires` (condition
  with allowance-class names additionally in scope; using a name shared by a
  measurement or derived key and an allowance class is rejected), and `split`. A fold split
  is `{"fold": "piece_id"}`; a parallel split is `{"parallel": {"edges":
  {"piece_id": "edge_id"}, "offsets": [expr, ...], "side": "inside"}}` (`outside`
  is also valid). No join is selected or applied by the loader.
- Variants may specify `sleeve_length` (`from_order`), `border` (choice IDs such as
  `none` or `sleeve_hem`), `fold_schemes` (`lengthwise`, `gate`,
  `strip_then_fold`, `flat`, in try order), and `curve_mode` (`envelope` by default,
  or `drawn`).

Unknown fields, duplicate JSON keys (including equivalent escapes) and unknown
references are errors. The loader limits input to 262,144 UTF-16 code units,
JSON nesting to 32 levels below the root, expressions to 1,024 code units and
128 tokens, and derived dependency chains to 64 entries. These are file parser
limits, not a substitute for geometry checks on drafted pieces.

IDs for pieces, edges and text keys
may contain `.` or `-`; measurement and derived names must be expression
identifiers. The YAML-like example in architecture 05 is illustrative, not an
accepted file. Its `neck_seam_length` notation is not part of the closed v1
expression grammar. The bundled binding uses a separate checked calculation,
not an arbitrary function call in the template.

## Pre-draft checks

`MeasurementValidator.validate(template, measurements)` takes the order's `Mm`
values. It reports missing required fields, non-finite values, and values outside
inclusive ranges before evaluating the template's predicates. A false predicate
reports its configured error or warning; a predicate with unavailable inputs is
skipped, and invalid arithmetic needed by a predicate produces a field error.
The template's step describes entry increments, not rounding or quantization of
supplied measurements. This pass does not need a drafted piece; any checks on
seam lengths, nudges, and generated geometry belong to the drafting pass.

## T-302 plain darted blouse (partial)

`templates/blouse.plain_darted.v1.json` supplies the envelope outline for the
half-back, half-front, mirrored sleeves and optional patti. Draft the selected
sleeve length, not every acceptable alternative. Border-capable edges are
identified on the pieces, and selecting the sleeve-hem border permits quarter
turns for the sleeve pair. Fold layouts, joins, allowance defaults and box mode
were outside T-302. Callers must supply each allowance class used by an
active piece; explicit zero is accepted, and `FOLD` and `NONE` may be omitted.
ENVELOPE remains the default. Explicit DRAWN orders use flattened neck and
armhole scoops and the supported symmetric two-quadratic sleeve cap for
packing. With `TemplateDrafter.bundledPlainDartedBlouse()`, both modes produce
the same nominal marks without shrinking the envelope or using the padded
solver boundary for marking. The sampled marks use `curve:<edge>:<index>` IDs,
scoped to each piece. Named points, including the sleeve peak `CT`, keep their
IDs. The mirror reflects the positions, not the IDs. Generic templates keep
their existing behavior: sampled curve marks are emitted only in DRAWN mode.

Use `TemplateDrafter.bundledPlainDartedBlouse()` to enable the bundled v1 front
waist dart rule. Loading JSON via the generic constructor does not enable that
rule, even if the template IDs match. In both curve modes the bundled front
has three points on the straight waist seam: the centre at the sourced bust
offset and two intake endpoints. The intake is 1 in for B − W ≤ 4 in, 2 in for
4 in < B − W ≤ 6 in, and 3 in above 6 in. Comparisons use the existing
floating-point endpoint tolerance for unit conversion, not measurement-step
rounding. Outside the sourced bust interval [30, 45) in, the points are omitted
and the existing `draft.no_apex` warning applies. No apex, dart length or
centre line is inferred. The centre point uses the drafting label key
`mark.dart_centre`, distinct from `mark.dart_intake` at the endpoints. This
does not add a spoken phrase or integrate marking into the app. Neither outline
nor allowances change. The expression grammar and its inclusive `band` are
unchanged. The bundled drafter also supports the optional `binding`: a
straight-grain, 1.5 in strip sized with a conservative upper bound on the two
nominal neck curves plus 1 in. Neck piping remains unsupported: the drafter
does not assign a binding edge to a cloth border.

The reference values are from architecture 05 §5.1, not physical measurements.
The exact formula results are checked within 5 mm. For S, §4's perpendicular
strips and bevel produce 392.941 mm versus the exact 47/3 in (397.933333 mm),
a 4.992333 mm difference. The table displays that exact value rounded to
15.7 in (398.780 mm), a 5.839 mm difference from the generated piece. Section 5.1
explicitly treats the displayed adopted sleeve width as a warning with ±25 mm
pending V5, checked separately. The reference formula adds 3 in horizontally,
whereas the actual inlay lies perpendicular to sloping edges. Geometry and the
printed reference values are unchanged. A literal 5 mm limit on every printed
bounding dimension is not met, so this work does not close #25.

## T-304 shop allowances and conservative boxes (drafting only)

Select `ShopAllowanceProfile.standard()` for decision 0010 and architecture
05 §4 values, or `ShopAllowanceProfile.custom(allowances)` for a shop's own
values. Call `profile.applyTo(order)` to produce the order to store or draft.
Only missing entries are filled, and a custom profile does not inherit the
standard profile. An explicit zero or invalid value is not overwritten. An
ordinary draft still rejects missing active classes and invalid values.
`FOLD` and `NONE` remain fixed at zero. Shop persistence/UI is not implemented here.

For `boxMode`, the engine validates the original draft and computes the same
per-edge allowance union as in shaped mode. It then replaces both outlines
with the axis-aligned bounds of that cut in integer micrometres. The four box
corners replace curve and dart marks. A folded half keeps its fold ID on the
entire left side, still at x = 0. Copies, pairing, grain, allowed turns and match
group are unchanged. The optional binding is already rectangular.

A declared border edge is retained only if its exact straight allowance
segment equals a whole box side and the original cut boundary covers that
side. Unselected capabilities that fail this check are omitted with a warning
on the piece spec. A requested non-`none` choice must resolve to a unique
active `<piece>_<edge>` declaration and survive boxing for the piece and any
twin. Unsupported or ambiguous choices return `Invalid`; a typical tapered
sleeve hem is shorter than the box side and is not remapped. Other choice IDs
have no structured target in the current template format. Boxing with allowed
joins is refused rather than guessing a split. This does not wire up box
placement, user-facing instructions or verdicts. A packing miss with the larger
box is not evidence that the shaped piece cannot fit.

## Tape guide for the flat blouse (#296)

`TemplateDrafter.tapeGuide(order, problem, fit)` turns a verified flat layout of the bundled blouse into a short
`MarkingPlan`. It re-drafts the order and refuses if the layout does not place that draft. Each piece may slide by at
most 2 mm (`TAPE_SLIDE_LIMIT_UM`) before its marks are rounded to the nearest eighth, at most 1587 µm per axis
(`TAPE_ROUNDING_LIMIT_UM`). `markedCuts` are the outlines those rounded marks lead to, and they passed the exact guard
and gap check. Folds, borders, joins, box mode, print repeats and cloth that is not a rectangle are refused.

## T-307 princess-cut blouse

`templates/blouse.princess.v1.json` reuses the plain darted back and sleeve outlines and splits the half front along
the princess line L-A-M into a centre panel (`front_centre`, on the `cf` fold) and a side panel (`front_side`, with a
generated mirrored twin `front_side_r`). Sourced from R4 set D (S4): apex A at (AD/2 - 1/2, SA + 1/2) from the centre
front neck line, back dart 4 1/2 from the fold, 1 wide and 4 long, front waist dart intake from B - W (bands as in
architecture 05 §3.2), and princess seams in the `JOIN` allowance class, which the shop sets to S4's 1/4.

Conventions (ours, not sourced): L sits on the straight armhole chord halfway between SP and CP, and the princess seam
is two straight lines L-A and A-M. Straight chords hold any scooped seam the tailor chalks inside them on the centre
panel but not on the side panel, so treat the side-panel princess edge as an open item alongside V1 to V5. The
`N-A-O` second split, yoke and lining from S4 are not drafted. `SA` (shoulder to apex) and `AD` (apex distance) are
required inputs with no defaults; their ranges are placeholders like O1.

S4 Method 2 specifies two placket blanks: `placket_hook` at 1 1/2 inches and `placket_bar` at 2 1/2 inches, both
one inch longer than the drafted front bodice. These are cut dimensions, so no additional edge allowance is added.
They are optional per architecture 05 V11. Selecting them adds only the blanks and does not change the centre-front
fold or prescribe how to open it.
