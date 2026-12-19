# Staged production verdict comparison (T-803 / #81)

`compare` checks supplied production verdict summaries against a **separately reviewed, independent** [P6 paper key](../../testdata/paper/README.md). It does not invoke a solver. Run from the repo root in the same Python environment as paper preflight:

```sh
tools/.venv/bin/python -m tools.paper.compare path/to/cases.json path/to/production-summary.json
tools/.venv/bin/python -m unittest tools.paper.test_compare
```

The first input must pass existing paper preflight, including all 20 cases and both guard judgments. Before invoking the tool, review the key against the executed paper sources and confirm that the supplied run artifacts use the corresponding losslessly transcribed inputs. Preflight cannot authenticate either. Do not create either input from the other, from the field slot IDs, or from oracle replay.

The second input is a separate JSON object with exactly `version` (integer `1`) and `runs` (array). This is a diagnostic adapter format, not a production model or run log schema. Use the final result for the full reviewed case scope. An intact-only result is not a final no-fit when legal joins are in scope, and a single-option result is not a verdict for unsearched options. For each of the 40 case/guard pairs, supply:

| Field | From the production run |
|---|---|
| `id` | Paper case ID associated with the input |
| `guard_um` | Requested guard, integer `5000` or `10000` |
| `basis_guard_um` | Actual `SearchBasis.guard`, in integer µm |
| `verdict` | Production `VerdictKind` name |
| `proof` | Production `Proof` name |
| `intact` | Required only for `FITS_WITH_JOIN`: object with the separate intact result's `verdict`, `proof`, and `basis_guard_um` (e.g. from `JoinSearchResult.intact`) |

The admission rule requires `FITS` or `FITS_WITH_JOIN` with `SAFE_LAYOUT`, or `NO_FIT` with `NONE_ANYWHERE`, matching the corresponding hand verdict. A join also requires an intact `NO_FIT` with `NONE_ANYWHERE` at the same guard. `TIGHT`, `UNRESOLVED`, a grid miss, and missing, extra, duplicate or mismatched rows all fail. The reported guard must equal the requested guard. Production can report the maximum per-segment guard, so a run whose effective maximum differs is outside this comparison's supported scope. Do not relabel it to get a match.

Exit 0 (`verdict_summaries_agree`) means only that the supplied labels, proof tags, guards and coverage agree. It does not independently verify witnesses, proof soundness, active rules, or that the rows came from the production solver. Keep the original run inputs and artifacts separately. There is no L4 JVM or CI pass here. #81 still needs the executed and independently reviewed paper records, lossless runnable inputs for every case, and JVM checks for exact layout and proof validity at both guards.
