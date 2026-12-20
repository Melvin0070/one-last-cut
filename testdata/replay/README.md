# Replay cases (T-804)

`cases.csv` lists rectified stills in `stills/` and the verdict each must replay to. `ReplayHarnessTest` in `:app` runs every row through the classic mat reader and the flat solver and compares the verdict and proof basis. Nothing is skipped: a refused read, an `Unresolved` or a mismatched proof fails the row.

## What is here now

Only **synthetic** scenes, drawn by `tools/replay/make_synthetic.py` (rerun it; never edit the PNGs). They are top-down crops at 0.5 mm per pixel with an 80 px mat ring, so they enter the pipeline after rectification. Their expected verdicts follow from the drawn geometry:

| Still | Cloth | Order | Why |
|---|---|---|---|
| `synthetic-wide` | 190 x 115 mm | two 60 mm squares, 5 mm guard, 10 mm gap | 5 + 60 + 10 + 60 + 5 = 140 mm fits in 190 |
| `synthetic-narrow` | 40 x 115 mm | same | 40 mm is narrower than one guarded square (70 mm) |
| `synthetic-hole` | 190 x 115 mm, 110 x 75 mm opening at (40, 20) | same | each side strip is 40 mm and the strips above and below are 20 mm, all under the 70 mm a guarded square needs |

## Still required for #82

The 20 real-cloth stills and their recorded verdicts come from the field (people), not from this repo. Add each as a row whose `still` is the rectified crop exported from the phone and whose verdict is the one recorded on the protocol sheet. The raw-still stage (tag detection and warp) needs OpenCV and runs on a device, so it is not in this JVM harness.
