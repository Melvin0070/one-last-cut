"""Render an offline synthetic capture and its exact planar geometry."""

import argparse
from fractions import Fraction
import json
import math
from pathlib import Path

import cv2
import numpy as np


TABLE = [(-180, -180), (1380, -180), (1380, 1220), (-180, 1220)]
TABLE_IMAGE = [(47, 923), (1240, 901), (1181, 76), (93, 40)]
WIDTH, HEIGHT = 1280, 960
CLOTH = [(105, 100), (1060, 100), (1100, 285), (1090, 940), (170, 940), (100, 810)]
HOLES = [[(560, 350), (640, 340), (660, 410), (585, 430)],
         [(800, 690), (865, 700), (840, 755)]]
BORDERS = [[(105, 100), (1060, 100), (1070, 146), (105, 146)]]
TAG_SIZE = 120
# Classic mode needs a prompt box whose 30 mm ring is bare tabletop, so this cloth stays clear of every A4 sheet.
LAYOUTS = {
    "capture": (CLOTH, HOLES, BORDERS),
    "classic": (
        [(225, 265), (975, 265), (985, 520), (970, 775), (290, 775), (220, 700)],
        HOLES,
        [[(225, 265), (975, 265), (976, 300), (224, 300)]],
    ),
}


def box(cx, cy, width, height):
    x, y = cx - width // 2, cy - height // 2
    return [(x, y), (x + width, y), (x + width, y + height), (x, y + height)]


def homography(source, target):
    """Exact 3x3 map from four integer points to four integer points, with the last entry 1."""
    # A floating-point solve rounds differently per CPU and wheel build, which changed truth.json's last digits
    # between a laptop and CI. Rationals are exact, so each entry is rounded once, the same way everywhere.
    rows = []
    for (x, y), (u, v) in zip(source, target):
        rows.append([Fraction(n) for n in (x, y, 1, 0, 0, 0, -u * x, -u * y, u)])
        rows.append([Fraction(n) for n in (0, 0, 0, x, y, 1, -v * x, -v * y, v)])
    for col in range(8):
        pivot = next(r for r in range(col, 8) if rows[r][col])
        rows[col], rows[pivot] = rows[pivot], rows[col]
        rows[col] = [value / rows[col][col] for value in rows[col]]
        for r in range(8):
            if r != col and rows[r][col]:
                rows[r] = [a - rows[r][col] * b for a, b in zip(rows[r], rows[col])]
    h = [row[8] for row in rows] + [Fraction(1)]
    return [h[0:3], h[3:6], h[6:9]]


def render(seed, blur, glare, layout="capture"):
    cloth_outer, holes, borders = LAYOUTS[layout]
    # Raster texel edges are on integer mm and centres are at half-integer mm.
    origin = np.array(TABLE[0])
    xmax, ymax = np.array(TABLE[2]) - origin
    scene = np.full((ymax, xmax, 3), (64, 93, 126), dtype=np.uint8)

    def fill(rings, target, color):
        for ring in rings:
            cv2.fillPoly(target, [np.array(ring, dtype=np.int32) - origin], color)

    mask = np.zeros(scene.shape[:2], dtype=np.uint8)
    fill([cloth_outer], mask, 1)
    fill(holes, mask, 0)
    y, x = np.indices(mask.shape, sparse=True)
    # A regular dyed repeat and seeded weave are independent of the photo effects.
    motif = 12 * np.cos(2 * np.pi * x / 46) * np.cos(2 * np.pi * y / 46)
    weave = np.random.default_rng(seed).integers(-6, 7, size=mask.shape)
    cloth = mask != 0
    border = np.zeros_like(mask)
    fill(borders, border, 1)

    dictionary = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_APRILTAG_36h11)
    tags = []
    for tag_id, (cx, cy) in enumerate((x, y) for y in (0, 1040) for x in (0, 600, 1200)):
        square = box(cx, cy, TAG_SIZE, TAG_SIZE)
        corners = [square[i] for i in (3, 2, 1, 0)]
        sheet = box(cx, cy, 210, 297)
        fill([sheet], scene, (245, 245, 245))
        marker = cv2.aruco.generateImageMarker(dictionary, tag_id, TAG_SIZE)
        x0, y0 = np.array(square[0]) - origin
        # Paint the canonical top row on the far side so photo tags are not mirrored.
        scene[y0 : y0 + TAG_SIZE, x0 : x0 + TAG_SIZE] = marker[::-1, :, None]
        tags.append({"id": tag_id, "center_mm": (cx, cy), "corners_mm": corners, "sheet_mm": sheet})

    # The A4 margins can sit beneath the cloth, but the black tag squares stay clear.
    scene[cloth] = np.array([113, 158, 42]) + (motif + weave)[cloth, None]
    scene[cloth & (border != 0)] = (38, 198, 228)

    table_to_image = np.array(homography(TABLE, TABLE_IMAGE), dtype=float)
    raster_to_table = np.array([[1, 0, origin[0] + 0.5], [0, 1, origin[1] + 0.5], [0, 0, 1]])
    photo = cv2.warpPerspective(
        scene, table_to_image @ raster_to_table, (WIDTH, HEIGHT), borderValue=(26, 26, 26)
    )
    if blur:
        photo = cv2.GaussianBlur(photo, (0, 0), blur, borderType=cv2.BORDER_REFLECT_101)
    center = (790, 410)
    sigma = (88, 34)
    if glare:
        py, px = np.ogrid[:HEIGHT, :WIDTH]
        alpha = glare * np.exp(-0.5 * (((px - center[0]) / sigma[0]) ** 2 + ((py - center[1]) / sigma[1]) ** 2))
        photo = np.rint(photo + (255.0 - photo) * alpha[:, :, None]).astype(np.uint8)
    truth = {
        "schema_version": 1,
        "synthetic": True,
        "seed": seed,
        "image": {"file": "scene.png", "width_px": WIDTH, "height_px": HEIGHT},
        "table": {"outer_mm": TABLE},
        "tag_family": "36h11",
        "tags": tags,
        "layout": layout,
        "cloth": {"outer_mm": cloth_outer, "holes_mm": holes, "borders_mm": borders},
        "table_mm_to_image_px": table_to_image.tolist(),
        "effects": {
            "blur_sigma_px": blur,
            "glare": {"center_px": center, "sigma_px": sigma, "peak_alpha": glare},
        },
    }
    return photo, truth


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output_dir", type=Path, help="new directory for scene.png and truth.json")
    parser.add_argument("--seed", type=int, default=0, help="nonnegative texture seed (default: 0)")
    parser.add_argument("--blur", type=float, default=0.85, help="Gaussian sigma in image px, 0 to 20 (default: 0.85)")
    parser.add_argument("--glare", type=float, default=0.45, help="peak white blend, 0 to 1 (default: 0.45)")
    parser.add_argument("--layout", choices=sorted(LAYOUTS), default="capture", help="cloth placement (default: capture)")
    args = parser.parse_args()
    if args.seed < 0:
        parser.error("--seed must be nonnegative")
    if not (math.isfinite(args.blur) and 0 <= args.blur <= 20):
        parser.error("--blur must be between 0 and 20 px")
    if not 0 <= args.glare <= 1:
        parser.error("--glare must be between 0 and 1")
    photo, truth = render(args.seed, args.blur, args.glare, args.layout)
    try:
        args.output_dir.mkdir(parents=True)
    except FileExistsError:
        parser.error("output directory already exists")
    if not cv2.imwrite(str(args.output_dir / "scene.png"), photo):
        parser.exit(1, "failed to write scene.png\n")
    (args.output_dir / "truth.json").write_text(
        json.dumps(truth, indent=2, allow_nan=False) + "\n", encoding="utf-8"
    )


if __name__ == "__main__":
    main()
