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
2. Produce the reference tensors from a real, cleared cloth crop on the laptop CPU (plan 12, steps 3 and 4). The random sample here is not a reference fixture.
3. Only then pin the files, add the `THIRD_PARTY.md` rows for the model, and add its binders to `deviceModelRuntime`.
