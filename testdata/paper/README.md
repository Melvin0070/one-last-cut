# P6 paper key intake (T-803)

**No executed P6 corpus is checked in.** [Field kit §§3.1–3.3](../../docs/plans/06-field-kit-and-interviews.md#31-how-the-cases-are-built) describes planned constructions, not observed outcomes. The IDs identify those case slots, not verdicts. Do not infer a verdict from an ID, require a verdict histogram at either guard, copy one guard's answer to the other, or use phone/oracle output to fill the hand key.

## Field bundle, version 1

Place an anonymised `cases.json` and its referenced source files in the same directory tree. Preserve the executed, independently keyed record sheets, photos and hand-check notes. Use `[case ID]/row/column` or an equally precise locator for each source. A source is exactly `{"file": "relative/path", "locator": "specific row/cell/region"}`; it must resolve to a nonempty regular file inside the bundle and cannot be the manifest. Preflight checks references, not the contents of scans, correctness of a locator or authenticity of the key. Verify those against the originals before using the bundle as evidence.

The top-level object has `version` (integer `1`) and `cases` (exactly one each of `F1`–`F8`, `J1`–`J6`, `N1`–`N6`). Every case has exactly these fields:

| Field | Value |
|---|---|
| `id` | Exact, case-sensitive field-kit ID. Keep the ID when the actual outcome differs from the plan. |
| `input_source` | Source for the real cloth, order/template revision, outlines, exclusions, allowed turns, gap and coordinate/measurement basis. Retain the original dimensions, cut outlines and annotated run sheets rather than reconstructing them from the plan. |
| `key` | Object with keys `"5"` and `"10"` (mm). Each value is an object with `verdict` (`fit`, `join`, or `no_fit`) and `source`. Use a distinct source cell/locator for each of the 40 judgments. Preserve the witness/placement and slack for fits, intact failure and legal join witness for joins, and the shortfall/proof for no-fit in the source records. Missing, refused and unresolved are not hand verdicts. |
| `constraints` | Object with exactly `fold`, `joins`, `border`, `repeat`, `other`. Each is a source reference to the actual active rule, or `null` **only** when confirmed absent. Keep fold axis/layers and pair rules, join options/allowances and matching requirements, named border edges, repeat vectors/phase, and any other rules not represented by oracle v1 (such as segment guards) in the cited records. |
| `oracle_v1` | `null` if not transcribed or not representable without loss. Otherwise the [existing v1 problem](../../tools/oracle/README.md#version-1-input), with `version`, `grid_um`, `grid_origin_um`, `cloth`, `blocked`, `pieces`, `piece_gap_um`, and `joins` all explicit, and **no** `boundary_guard_um`. Replay sets it independently to 5000 and 10000 µm. |

An oracle transcription is only permitted if `fold`, `border`, `repeat` and `other` are all `null`. When joins are enabled, transcribe **all** legal single-join options with the correct allowances and turns, and only if the oracle's explicit replacement halves and same-turn semantics fully model them. Otherwise retain the source and leave `oracle_v1` null. Preflight validates oracle syntax and whether joins are present, not equivalence with the source. Nothing here turns a finite-grid `no_fit_on_grid` into a physical `no_fit` proof.

Different locators on one scan are allowed. Hardlinks and symlinks to the same file do not make a reused locator distinct or make the manifest an acceptable source.

## Run from the repository root

```sh
python3.14 -m venv tools/.venv
tools/.venv/bin/python -m pip install -r tools/oracle/requirements.txt
tools/.venv/bin/python -m unittest tools.paper.test_preflight tools.paper.test_replay
tools/.venv/bin/python -m tools.paper.preflight path/to/bundle/cases.json
tools/.venv/bin/python -m tools.paper.replay path/to/bundle/cases.json --max-checks 100000
```

Preflight bounds the manifest to 2 MiB, refuses missing or malformed inputs with a nonzero exit and `status: unresolved`, and emits no partial manifest on failure. On success it emits `status: structural_only` and the preserved case records in stable ID order. Paths remain relative to the input bundle.

### Desktop diagnostic replay

Replay validates the entire 20-case, two-guard bundle before searching. For a valid bundle, report version 1 lists all 40 rows in stable case order, 5 mm then 10 mm. Each run uses the exact guard for that row and the transcribed geometry, turns, grid origin, step, piece gap and explicit join options without defaults or coarsening. The candidate budget defaults to 100,000 and resets per guard, not per join. Keep the input bundle with the report to inspect outlines, turn sets, join options and original source records.

- `hand_key` is the unchanged hand verdict and source locator. `oracle` is a separate diagnostic. There is no match/pass field, no automatic comparison and no inferred hand key.
- `layout_witness` includes oracle anchors and turns for the transcribed problem. It does not authenticate the transcription, reproduce the paper witness or establish production solver safety. A join witness includes its option ID and `intact_search: none_on_grid`, not a proof that an intact layout is physically impossible.
- `no_fit_on_grid` with `proof: none_on_grid` is complete only for the reported lattice and supplied options. The oracle is not a physical no-fit prover. Budget exhaustion produces `unresolved` with `proof: incomplete`, never a grid miss.
- A null transcription yields no oracle result. Replay reports it as `unsupported_constraints` for an active fold, border, repeat or other rule, or `not_transcribed` otherwise. The latter includes joins that cannot be transcribed losslessly into the explicit v1 format.
- Exit 0 and `status: oracle_diagnostics_complete` mean all 40 oracle searches produced a decided grid result. Missing, unsupported or unresolved runs return nonzero with `oracle_diagnostics_incomplete` and keep the diagnostic rows. Invalid bundles return nonzero with `unresolved` and no run rows. Neither status certifies the hand key, the field results or an L4 JVM pass.

**Still required for #81:** collect and independently verify the real 20 cases and both guard columns against the executed P6 records. Define a lossless mapping into runnable solver inputs and expected proof/guard semantics, including cases oracle v1 cannot represent. Add the L4 JVM regression to CI and require it to exercise every case at both guards with no skipped, refused or unresolved results counted as matches. Compare valid layouts and proof basis as well as the expected verdicts. No solver or CI integration is included here.
