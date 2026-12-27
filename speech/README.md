# Marking text coverage (#29)

`renderMarkingText` takes an existing `SpokenText` and returns both languages or a typed refusal. It does not accept geometry or verify a plan. Distances must already be nonnegative whole eighth-inch counts. It uses integer quotient and remainder, reduced fractions, and separate Hindi whole and fraction phrases (for example, `12 और तीन बटा आठ इंच`). The Hindi copy is provisional pending the O3 tailor interviews in the drafting spec. No audio or device validation is implied.

## Implemented mappings

| Source | Keys | Arguments |
|---|---|---|
| Verified flat references | `mark.reference.flat_square` | none |
| Verified flat anchors | `anchor.flat_border_selvedge`, `anchor.flat_polygon_square` | `piece`, `name`, `along`, `across` |
| Verified flat points | `mark.corner`, `mark.flat_polygon.seam_vertex`, `mark.flat_polygon.cut_vertex` | `piece`, `name`, `along`, `across`, `point` |
| Verified flat rectangle allowances | `allowance.flat_rectangle.minus_along`, `allowance.flat_rectangle.plus_along`, `allowance.flat_rectangle.minus_across`, `allowance.flat_rectangle.plus_across` | `piece`, `name`, `fromPoint`, `toPoint`, `offset` |
| Verified flat line closure and cuts | `mark.flat_polygon.close_seam`, `mark.flat_polygon.close_cut`, `cut.flat_polygon`, `cut.flat_rectangle` | `piece`, `name` |
| `TemplateDrafter.tapeGuide` marks | `tape.mark.upper`, `tape.mark.centre`, `tape.mark.lower` | `name`, `mark`, `point`, `along`, `across` |
| `TemplateDrafter.tapeGuide` lines | `tape.join.neck`, `tape.join.armhole`, `tape.join.cap`, `tape.join.dart`, `tape.join.dart_open`, `tape.join.straight` | `name` |
| `TemplateDrafter.tapeGuide` allowances | `tape.allowance` | `name`, `offset`, `edge1` and up |
| Drafting §8.2 worked examples (not producer coverage) | `fold.lengthwise` | `width` |
| Drafting §8.2 worked examples (not producer coverage) | `anchor.fold_reference`, `anchor.selvedge_reference` | `piece`, `name`, `along`, `across` |
| Drafting §8.2 worked examples (not producer coverage) | `point.along_border` | `length` |

`piece`, `point`, `fromPoint` and `toPoint` are positive counts; `name` is a catalogued term. All other fields are distances. `anchor.fold_reference` requires zero `across` so no nonzero measurement is silently discarded. The illustrative `anchor.selvedge_reference` in `testdata/fakes/marking.json` is not the §8.2 schema: its term-only `piece` argument is refused rather than inferred.

The `tape.*` keys live in `TapeTextRenderer.kt`. They measure from the left and top edges of the plan on screen, because the studio does not know which edge is a border or a selvedge. Their Hindi halves and quarters are सवा, साढ़े, डेढ़, ढाई and पौने (UX spec, section 8.4); other eighths are said as `बटा आठ`. Older keys keep their wording.

## What remains before #29 can close

- #28 must supply the verified plans and stable argument schemas for the remaining geometry. `fold.gate`, `fold.strip_then_fold`, `reference.cross_line`, `mark.curve_point`, `mark.dart_apex`, `mark.dart_intake`, `mark.notch`, and `mark.split` explicitly return `PendingGuidance`. The fixture-only `allowance.side` and `cut.piece` also return `PendingGuidance`; neither identifies a verified seam or cut path on its own.
- Once those plans exist, audit their emitted steps against the renderer and test every supported key and term in both languages. Folded geometry, curve and dart reconstruction, joins, and other remaining guidance are not established by this text module. Sixteenth-inch and millimetre tape modes are not emitted by `VerifiedFlatMarking` and are refused, not converted. Revisit those modes if a verified producer adopts them.
- T-707 owns playback and offline voice checks. The provisional Hindi phrasing is not a claim about a tailor's preferred vocabulary or speech hardware.
