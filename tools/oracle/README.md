# Finite-grid placement oracle (T-201)

This desktop-only reference enumerates allowed turns and lattice translations. It uses Shapely/GEOS for polygon topology on the original outlines, not raster cells or production solver code. It checks guard and gap thresholds exactly by comparing squared distances on integer vertices, without rounding, square roots, or tolerance adjustments. GEOS topology itself is not symbolic arithmetic.

Run from the repo root with Python 3.14:

```sh
python3.14 -m venv tools/.venv
tools/.venv/bin/python -m pip install -r tools/oracle/requirements.txt
tools/.venv/bin/python -m unittest tools.oracle.test_oracle
tools/.venv/bin/python -m tools.oracle.oracle solve problem.json --max-checks 100000
tools/.venv/bin/python -m tools.oracle.oracle replay /path/to/round1.json --round1
```

## Version 1 input

`solve` reads one JSON object. Example: a 20×10 panel cannot fit intact on a 10×20 cloth on the listed turn. The explicit two-square option fits at anchors `(0,0)` and `(0,10)`.

```json
{
  "version": 1,
  "grid_um": 10,
  "cloth": [[0,0],[10,0],[10,20],[0,20]],
  "pieces": [{"id":"panel","outline":[[0,0],[20,0],[20,10],[0,10]],"turns":[0]}],
  "joins": [{"id":"split","replace":"panel","halves":[
    {"id":"left","outline":[[0,0],[10,0],[10,10],[0,10]],"turns":[0]},
    {"id":"right","outline":[[0,0],[10,0],[10,10],[0,10]],"turns":[0]}
  ]}]
}
```

- All coordinates and distances are integer micrometres, bounded in magnitude by `2^40`. `grid_um` is positive. Rings can be concave, must be valid and nonempty, and need not repeat the first vertex. `blocked` (default `[]`) lists polygons for holes, flaws or reserved regions.
- Optional `grid_origin_um` defaults to `[0,0]`. Turns are distinct members of `[0,90,180,270]`, counterclockwise around the piece's local `(0,0)`. Anchors translate that rotated origin, not the bounding box. Piece IDs are unique and list order is respected; within each piece the search tries ascending turn, then ascending y, then x.
- `boundary_guard_um` and `piece_gap_um` default to zero. Pieces must be covered by the cloth. The uniform guard is the minimum distance to the cloth boundary and every blocker; the gap is the minimum distance between pieces. Contact at the specified minimum is allowed; at zero distance, interiors must still be disjoint.
- Each optional join replaces exactly one intact piece with two caller-supplied cut outlines (allowances already included). The search keeps both halves on the same turn. It does not infer whether a split or allowance is legal. It searches the intact order first, then each explicit join in list order and never combines joins.
- This is a narrow reference format, not a serialisation of `core:model`. It does not model border, repeats/phase, general links, folding or per-segment guards. Encode different geometry explicitly where it represents the same constraints. Do not drop an unsupported constraint to make a case parse. Unknown fields are rejected.

JSON output includes verdict, placements in search order, join ID if applicable, candidate checks and any unresolved reason. `no_fit_on_grid` means no layout for the given lattice, listed turns and supplied join options only. It is never proof of no layout between anchors. Invalid inputs, cancellation, candidate budget exhaustion and reported geometry failures produce `unresolved` and a nonzero CLI status. The optional budget applies across the intact order and joins; an omitted budget does not limit candidate checks.

## Round 1 evidence and replay

The work breakdown and issue #12 record the aggregate Round 1 result: 4 intact, 10 join, and 108 grid misses across 122 cases. The underlying 122 inputs and per-case answer key are unavailable in the repository and no authoritative source was recovered. **The Round 1 replay has not been run. T-201's acceptance criterion remains open.** The tiny unit tests are hand-derived and are not Round 1 evidence.

When authentic inputs and the original answer key are supplied, convert them without altering the lattice, geometry, turn sets, clearances, or permitted joins. Use a JSON array of `{"id":"original-case-id","problem":{...},"expected":"fits_intact"}` records, with the original per-case verdict mapped to `fits_intact`, `fits_join`, or `no_fit_on_grid`. Keep conversion provenance with the supplied corpus. `replay` requires individual verdict matches and reports each case. Before searching, `--round1` validates the 122 records, unique case IDs, declared verdict totals, and every problem. Missing or invalid input exits nonzero with an `unresolved` diagnostic. A valid corpus still has to match the original answer for every case and produce the documented computed totals with zero unresolved. The tool checks inputs and results, not provenance.
