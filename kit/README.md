# Table marker kit (T-401)

[Download the A4 marker kit](marker-kit.pdf). It contains the GUIDE and six vector marker sheets (T0 to T5). The guide shows placement and has fields for the six check bars, eleven required survey distances, and four optional distances.

## Regenerate and verify

Check the committed PDF's A4 pages and all six 100 mm bars in PDF points using only Python's standard library (also run by `scripts/verify.sh` and CI):

```sh
python3 -m unittest discover -s kit -p test_pdf_geometry.py -v
```

This checks vector geometry, not physical printer scale. The test follows the generator's uncompressed PDF drawing format; independent rendering checks below remain macOS-only.

Use Python 3.12+ and the existing desktop OpenCV and NumPy pins from `tools/scenes/requirements.txt` (already credited in `THIRD_PARTY.md`). The generator uses Python standard-library PDF primitives, with OpenCV supplying the tag dictionary. The PDF is byte-for-byte reproducible and requires no Python or OpenCV to print.

From the repository root:

```sh
python3 -m venv .venv
. .venv/bin/activate
python -m pip install -r tools/scenes/requirements.txt
python kit/generate.py kit/marker-kit.pdf
python -m unittest discover -s kit -v
```

The local tests use macOS `swift` and the system PDFKit/CoreGraphics frameworks to read and render the PDF independently. They verify the committed PDF, A4 size, 120 mm centered tag borders, quiet zones, crosshairs, 100 mm bars with 1 mm ticks, guide text, and OpenCV decoding at seven sampling scales with both AprilTag and subpixel refinement. No new packaged libraries are needed.

**Why the crosshair is segmented:** An uninterrupted 0.3 mm stroke failed to decode any of the six tags at 10 or 5 px/mm in direct raster tests, while the no-crosshair control decoded all six. Adjusting the grey level did not fix it. Each centre axis retains its 0.3 mm mid-grey stroke through the tag centre and black outer arms to the sheet edges, with a 1 mm clearance on both sides of each tag boundary crossing. This avoids joining or splitting the perimeter contour. All six segmented tags decode with both refinements at the tested scales (about 0.5 to 10 px/mm). This is not evidence of phone detection or real print size.

## Team handoff: before using the kit on cloth

1. Arrange an A4 printer, matte 100 to 120 gsm A4 sheets, a steel rule, steel tape, flat table, matte mat, cloth, tape and the target phone. Print at **Actual size / 100%**, never Fit to page. Record all six check bars with the steel rule. Reprint any sheet more than 0.5 mm from 100 mm.
2. Tape all four sheet edges flat with the sheets in the GUIDE layout. Check detection on **20 target-phone stills** per the day-one protocol. If any fail, do not use the kit for measurement until resolved. Record the eleven centre-to-centre tape distances, verify the survey RMS is at most 1.0 mm, and capture the anchor photo.
3. For the remaining day-one tests, bring the 1 m steel rule (class II or better), L-square, pins, matte test cotton and two 20 mm AprilTag probe tags. The probe tags and optional CAL sheet are not part of this PDF.

Physical print and phone checks are still pending. In-app PDF delivery and capture/survey integration are outside this kit-only change. See [capture and measurement](../docs/architecture/02-capture-and-measurement.md) for the full procedure.
