# Thimbleclock: paired reading-log totals (partial #54)

Run locally with Python 3.9+ and an existing capture log from **one** device/install and run-log namespace:

```sh
python3 vision/reading/tools/thimbleclock_log_triptych.py --format flat /local/path/to/log.jsonl
```

`flat` reads the §11 JSONL format in `docs/architecture/06-data-model.md`. Alternatively, use `--format room-payload` with one existing `run_log_entry.payload` JSON object per line from an authorized local Room snapshot (not the database file itself). The Room encoding is private and may change. Neither path creates, exports or repairs app records. Do not combine independent devices, installs, or overlapping dumps, and keep the input and output local: reports include order and capture IDs. Record provenance and adherence to the capture protocol are the operator's responsibility.

For each `(order_id, capture_id)`, the report shows valid recorded `READING` seconds/taps and marks incomplete groups. `AI` is the literal log mode for the model path. A capture contributes to the paired medians only with exactly one valid row in each of `AI`, `CLASSIC`, and `MANUAL`. A duplicate, even identical, is ambiguous. Missing/invalid measurements are not zero-filled; explicit zero timing or taps is accepted. A `READING` missing usable identity is counted separately and blocks all paired medians, since it could be an unmatchable retry. Non-reading events, including session markers, inference, and capture/rectify refusals, do not count as reads. No comparable captures means `paired_medians: null`. Bad JSON, duplicate JSON members, mixed encodings and unknown record kinds fail without printing a partial report.

## What this cannot measure

§03.10 requires the same rectified plan in all three modes, randomized mode order, reading screen to confirm (or refusal), condition splits and reference geometry. The grouping here checks shared IDs, not that the same plan was used or that the protocol was followed. `LogEntry.Reading` provides the recorded total and taps, but no outcome to count or time refusals separately, no phase timestamps, and no reference or mat/bare-table label. `LogEntry.Inference` measures model calls only. It is neither all-mode compute timing nor a trustworthy substitute for an unrecorded read. `Session` START/STOP does not identify reading phases.

Main has Room persistence and an order log viewer, but production collection/export of the comparable reading records was not verified. Full #54 evidence still needs the actual three-mode flows (#43/#44/#45), capture-side logging/export and accepted/refused outcomes, phase/condition/reference evidence as applicable, and the ten real cloths. No 10-cloth evidence, quality, backend, PSS or protocol pass is claimed here.

```sh
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s vision/reading/tools -p test_thimbleclock_log_triptych.py
```

The test inputs are synthetic contract checks only, not readings or performance evidence.

## Mode table (`compare_modes.py`)

Builds the section 03.10 table and its mat/bare split from the same run log plus an operator-written reference JSONL. Each reference line has: `order_id`, `capture_id`, `reference` (the second person's trace as `[[x_mm, y_mm], ...]`), `base_guard_mm`, `condition` (`mat` or `bare`), and `modes` with each of `AI`, `CLASSIC` and `MANUAL` set to `{"outline": [...]}` or `"refused"`. `synthetic: true` marks fixtures, and the report then says SYNTHETIC FIXTURE.

```sh
python3 vision/reading/tools/compare_modes.py --format flat log.jsonl references.jsonl
```

Columns: photos read, refused (a refusal keeps its time in the medians), median seconds and taps, P95 error (median across photos of each photo's P95 symmetric boundary distance, sampled every 1 mm), max error, within guard (max error at or below `base_guard_mm`) and guard misses. Captures without a complete log triple or a complete reference are listed as skipped, never filled. The log carries no outlines, so outlines come from the reference file. Holes, border width, backend, compute ms and PSS columns are not produced yet.

```sh
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s vision/reading/tools -p 'test_*.py'
```
