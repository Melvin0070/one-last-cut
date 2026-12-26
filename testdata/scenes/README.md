# Golden scenes (T-802)

Synthetic stills, their exact truth and desktop tag detections. Written only by
`tools/scenes/golden.py`; never edit them by hand. Nothing here is a field
measurement or evidence of capture accuracy on a phone.

| Scene | Generator options | Used by |
|---|---|---|
| `clean-seed12` | capture layout, no blur, no glare | `GoldenSceneRectifyTest` |
| `default-seed12` | capture layout, blur 0.85 px, glare 0.45 | `GoldenSceneRectifyTest` |
| `classic-clean-seed12` | classic layout (cloth clear of the A4 sheets), clean | `GoldenSceneReadingTest` |
| `classic-default-seed12` | classic layout, blur and glare | `GoldenSceneReadingTest` |

`detections.json` holds tag corners from desktop OpenCV with the still detector's
AprilTag refinement settings, in OpenCV's native corner order. The on-device
detector needs Android OpenCV, so JVM tests start from these corners.

Regenerate after a generator change, from the repository root:

```sh
tools/.venv/bin/python tools/scenes/golden.py          # rewrite
tools/.venv/bin/python tools/scenes/golden.py --check  # what CI runs
```

`--check` compares `truth.json` exactly: the generator computes it without
platform floating-point routines, so its bytes are the same everywhere. Pixels
and corners are compared within small tolerances, because OpenCV's rendering
and detection are only byte-reproducible on one platform.
The JVM test bounds are regression ceilings recorded with the values observed
when they were added, not accuracy claims.
