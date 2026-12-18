# Drafting template files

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
- A measurement has `label` (text key), `range` (two finite nonnegative numbers,
  increasing), `step` (positive and no wider than the range), `required` (boolean),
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
- Optional piece fields: `optional` (defaults false), `copies` (defaults one),
  `fold` (the straight edge with class `FOLD`), `pair_of` (ID reserved for a
  generated mirrored twin), `border_capable` (list of non-fold edge IDs),
  `match_group` (ID) and `marks` (list of `{"dart": {"centre": [x, y], "intake":
  expr, "length": expr}}`; omit dart length for an open length).
- A join has `worn` (text key), optional `match_group` and `requires` (condition
  with allowance-class names additionally in scope), and `split`. A fold split
  is `{"fold": "piece_id"}`; a parallel split is `{"parallel": {"edges":
  {"piece_id": "edge_id"}, "offsets": [expr, ...], "side": "inside"}}` (`outside`
  is also valid). No join is selected or applied by the loader.
- Variants may specify `sleeve_length` (`from_order`), `border` (choice IDs such as
  `none` or `sleeve_hem`), `fold_schemes` (`lengthwise`, `gate`,
  `strip_then_fold`, `flat`, in try order), and `curve_mode` (`envelope` by default,
  or `drawn`).

Unknown fields and references are errors. IDs for pieces, edges and text keys
may contain `.` or `-`; measurement and derived names must be expression
identifiers. The YAML-like example in architecture 05 is illustrative, not an
accepted file. Its `neck_seam_length` notation is not part of the closed v1
expression grammar. A binding depending on evaluated seam geometry needs a
separate representation before it can be added, not an arbitrary function call.
