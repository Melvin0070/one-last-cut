# Synthetic capture generator (T-801)

Generate a planar, oblique 1280 × 960 PNG and its ground truth. Nothing in
these files is a field measurement or evidence of capture accuracy.

From the repository root, with Python 3.12:

```sh
python3.12 -m venv tools/.venv
tools/.venv/bin/python -m pip install -r tools/scenes/requirements.txt
tools/.venv/bin/python tools/scenes/generate.py /tmp/olc-scene --seed 12
tools/.venv/bin/python -m unittest discover -s tools/scenes -v
```

The output directory must not already exist. Use `--blur 0 --glare 0` for a
clean scene. The seed changes the procedural weave, not the geometry. With
the same pinned dependencies and platform, the same arguments produce the
same PNG and JSON bytes. Regenerate scene pairs rather than editing them.
The generator itself makes no network requests. Its Python packages are not
part of the Android build.

## `truth.json`, version 1

- `table.outer_mm` is the tabletop boundary, including the tag areas.
  Each point is `[x, y]` in millimetres. T0 is the origin, +x points toward
  T1, and +y points toward the far edge, as in the capture survey. The far
  edge projects toward the top, consistent with viewing the table from above.
- `tags` lists 36h11 IDs 0–5 in survey order. IDs 0–2 are near, IDs 3–5 far.
  `center_mm` is the tag centre and `corners_mm` describe the 120 mm black
  square in canonical order (top left, top right, bottom right, bottom left
  in tag coordinates). `sheet_mm` describes the A4 paper footprint. Paper is
  simplified to a white carrier and its outer margin can tuck under cloth.
- `cloth.outer_mm` is the cloth outline. `holes_mm` lists cutouts that show
  the tabletop. `borders_mm` lists fabric band polygons, not cutouts. All
  rings close implicitly.
- `table_mm_to_image_px` is a row-major 3×3 matrix. Compute
  `[u, v, w]ᵀ = H × [x_mm, y_mm, 1]ᵀ` and divide to obtain `(u/w, v/w)` in
  pixels, with x right and y down from the top-left pixel centre. Invert H
  for image-to-table mapping. This is exact continuous scene geometry, not
  a homography fit to detected or rounded pixels. It is solved in exact
  rational arithmetic and rounded once to doubles, so `truth.json` has the
  same bytes on every platform. The tag texel edges
  align to the metric square before interpolation. OpenCV's inclusive
  `fillPoly` can paint a terminal row or column of cloth, border band, or
  tag paper up to one 1 mm paint-raster texel beyond its analytic polygon.
  Those rasterized contours are not a subpixel reference. Black tag squares
  are painted separately and their edges do not have this fill bias.
- `effects` gives the Gaussian blur sigma and the elliptical glare centre
  and sigmas in image pixels. Glare blends toward white with the given
  peak alpha and is applied after blur. Neither effect changes the truth
  geometry.

This fixture models a flat table and cloth. Its homography is a chosen
planar mapping, not a calibrated physical camera pose. It does not model
optical calibration, lifted or occluded tags, or field conditions. `--layout classic`
keeps the cloth clear of the sheets for classic-mode reading. Golden scenes
and their tests are described in `testdata/scenes/README.md` (T-802).
