# MobileSAM self-export (T-503, decision 0006)

Qualcomm's published MobileSAM pair was refused: its decoder takes one point, returns one mask with the channel last, and its redistribution terms are unclear ([asset intake](../../docs/plans/12-mobilesam-asset-intake.md)). This tool exports the pair ourselves from the Apache-2.0 source so the decoder takes both box corners in one call and lays out its outputs the way `:ml` binds them.

**Status, 25 Dec 2026: one export run on a Mac laptop, nothing pinned.** With the versions in `requirements.txt` on Python 3.12, the tool wrote an encoder of 28,162,576 bytes and a decoder of 20,605,296 bytes. The layout check passed. On one random image and one box, the two-corner prompt matched the source's box path exactly, and the converted files differed from the source by at most 4.5e-6 (embedding) and 3.0e-5 (mask logits and scores) on the laptop's CPU interpreter. That is one run on one input: it is not a result on cloth, on a phone, or on the GPU or NPU, and whether a second run gives the same bytes is unchecked.

## What it produces

In a scratch directory outside the repository: `mobilesam_encoder_fp32.tflite`, `mobilesam_decoder_fp32.tflite` and `manifest.json`. The manifest records the source commit, the weights' SHA-256, tool versions, each file's SHA-256, the tensor names the converter chose and the role each one plays, and two measured gaps: converted file against source, and our two-corner prompt against the source's own box path. It is marked `"approval": "none"`.

| Tensor | Shape | Notes |
|---|---|---|
| `image` | `[1, 3, 1024, 1024]` | RGB in `[0, 1]`; normalisation is inside the graph |
| `image_embeddings` | `[1, 256, 64, 64]` | Encoder output, decoder input |
| `point_coords` | `[1, P, 2]` | Encoder input pixels, x then y. Slots 0 and 1 are the box's top-left and bottom-right |
| `point_labels` | `[1, P]` | 2 and 3 for the box corners; 1 positive tap, 0 negative tap, -1 unused slot |
| `masks` | `[1, 4, 256, 256]` | Raw logits. Candidate 0 is the single-mask token, 1 to 3 the multimask tokens |
| `scores` | `[1, 4]` | Predicted IoU, clamped to `[0, 1]` in the graph |

`--points` defaults to 2, the box alone. Tap prompts (T-507) need more slots; padding unused slots with label -1 adds tokens the source never sees with a box, so its effect on the mask must be measured before a tap export is adopted.

This differs from the cloth-reading spec in two places that need the spec updated when an export is approved: the input is 1024 × 1024 (the source's size), not the 720 × 1280 of Qualcomm's variant, and the spec's file sizes are Qualcomm's.

## Run it

Needs Python 3.11 or later with wheels for the pinned packages, and a MobileSAM checkout at the commit in `export_mobilesam.py`.

```sh
python3 -m venv tools/.venv
tools/.venv/bin/python -m pip install --only-binary=:all: -r tools/models/requirements.txt
tools/.venv/bin/python -m tools.models.export_mobilesam --source /path/to/MobileSAM --out /path/outside/the/repo
python3 -m unittest tools.models.test_abi
```

The tool refuses when the source is at another commit, when `--out` is inside a git repository, when the two-corner prompt disagrees with the source's box path, when the converted files disagree with the source, or when the layout check fails.

## After an export

1. Review the manifest and the source and weight licences; record the sign-off (plan 12, step 1).
2. Produce the reference tensors from a real, cleared cloth crop with `make_reference.py`, below. The random sample here is not a reference fixture.
3. Only then pin the files, add the `THIRD_PARTY.md` rows for the model, and add its binders to `deviceModelRuntime`.

## Reference tensors (plan 12, steps 3 and 4)

`make_reference.py` runs an exported pair on one cloth crop on the laptop CPU and saves what the first-launch self-test compares each phone backend against (cloth-reading spec 8.3).

**Status, 25 Dec 2026: run on a drawn pattern only; no cloth reference exists.** With `--synthetic` on the export above, the tool wrote all six tensors, a second pass from the crop gave identical bytes, and the candidate with the highest score covered 27% of the input where the drawn rectangle covers 24.5%. That shows the tool and the pair run together. It says nothing about cloth.

```sh
tools/.venv/bin/python -m tools.models.make_reference --pair /path/to/export --out /path/outside/the/repo \
    --crop crop.png --box X0 Y0 X1 Y1 --provenance crop.json
tools/.venv/bin/python -m tools.models.make_reference --pair /path/to/export --out /path/outside/the/repo --synthetic
python3 -m unittest tools.models.test_fixture
```

`--crop` is the rectified crop of a real, non-customer cloth, with permission to keep and share it. `--box` is the prompt box in crop pixels. `--provenance` is a JSON file a person fills in; every field is required and the tool cannot check that they are true:

| Field | Holds |
|---|---|
| `cleared_by`, `permission` | Who cleared the cloth and crop, and the permission they gave |
| `captured_on` | Capture date |
| `calibration_revision`, `rectification_revision` | The revisions that produced the crop |
| `table_to_crop` | The table-to-crop transform |

It writes `ref_input.bin`, `ref_embed.bin`, `ref_point_coords.bin`, `ref_point_labels.bin`, `ref_mask.bin`, `ref_scores.bin` (little-endian float32, shapes as in the table above) and `reference.json`: one entry per tensor with its SHA-256 and the tensor name it has in each model, both model hashes, the crop's hash and provenance, the preprocessing, the runtime versions, and how the second pass compared. `reference.json` is marked `"approval": "none"`, and `"usable_as_reference": false` for a synthetic run.

Preprocessing, revision 1: RGB in `[0, 1]`, area interpolation so the long side is 1024, aspect kept, anchored top-left, the rest filled with the source's mean colour. The source pads after normalising, which is the same thing; black padding would differ from it. The phone's preprocessing (spec 3.1) must match this revision when it is written, and the spec's step 4 should say so.

The tool refuses when `--out` is inside a git repository, when a model file's hash differs from the export manifest, when the files' own tensors do not bind to the roles the manifest records, when a provenance field is missing, when the box is not inside the crop, when an output is not finite, the embedding is all zero, no candidate has a foreground pixel or a score is outside `[0, 1]`, and when the second pass misses the self-test limits (cosine 0.995, mask IoU 0.98, score error 0.02).

The self-test compares all four candidates. Whether the weakest candidate is stable enough across backends to hold that limit is unknown until a phone runs it.

## Run a pair through the app's own reader on a laptop

`LocalModelPairTest` in `:vision:reading` runs the app's folder check, self-test, preprocessing, prompts, mask choice, opening search and uncertainty on the drawn scenes in `testdata/scenes`. Only the interpreter differs: `serve_model.py` runs the same `.tflite` on the laptop's CPU, because LiteRT's Android library has no laptop build. The test does not exist for an ordinary build or in CI. Gradle includes it only when both properties are set:

```sh
./gradlew :vision:reading:testDebugUnitTest --tests '*LocalModelPairTest*' \
    -Polc.modelFolder=/path/to/pair-and-reference -Polc.modelPython="$PWD/tools/.venv/bin/python"
```

The folder holds the export's three files and the reference tensors together, as [`:ml` lists them](../../ml/README.md#installing-a-mobilesam-pair-for-a-test). `-Polc.modelScenes=/path` points it at other scenes from `tools/scenes`.

Result on 30 Dec 2026, unapproved export of 25 Dec, reference from a drawn pattern, Mac laptop. **These are synthetic scenes. They are not evidence about cloth, a camera or a phone.**

| Scene | Reading | IoU with the drawn cloth | Edge off by at most | States | Cut-outs found |
|---|---|---|---|---|---|
| `classic-clean-seed12` | AI | **refused**: 0.75 mm² of colour over 6.5 mm outside the edge | | | |
| | Colour | 0.9942 | 2.03 mm | ±2.5 mm | 2 of 2 |
| `classic-default-seed12` | AI | **refused**: 2.0 mm² of colour over 6.5 mm outside the edge | | | |
| | Colour | 0.9937 | 2.00 mm | ±2.5 mm | 2 of 2 |

The colour check refuses both (decision 0030, point 5). The outlines it refused had an IoU of 0.9936 and 0.9945, and were off by up to 4.72 and 4.61 mm against a stated ±6.5 mm. The colour in question is faint, 10 to 15 from the mat's, and reaches 7.0 and 7.25 mm from the AI edge. The test passes on this refusal and prints it; any other refusal fails it.

## Open: the reference from the team's own cloth

**Empty until a person does it.** No tool or agent may fill this in, and a synthetic reference must not take its place.

1. Photograph a cloth the team owns on the surveyed table, with nobody's customer data in the picture.
2. Take the rectified crop the app reads and write `crop.json` with the fields above.
3. Run `make_reference.py --crop ... --box ... --provenance crop.json`. `reference.json` must then say `"usable_as_reference": true`.
4. A team member reviews the crop, the box and the drawn mask, and records the approval in decision 0006 and in this table.

| Cloth | Cleared by | Captured on | `reference.json` SHA-256 | Approved by |
|---|---|---|---|---|
| none yet | | | | |
