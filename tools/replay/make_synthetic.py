"""Writes the synthetic replay stills. Standard library only; rerun instead of editing the PNGs.

These are drawn scenes for exercising the harness, not field stills. Their expected verdicts follow from the
drawn geometry (see testdata/replay/README.md), not from a person's measurement.
"""

import pathlib
import struct
import zlib

MAT = (0x23, 0x23, 0x23)
CLOTH = (0xA5, 0x54, 0x25)
MARGIN_PX = 80  # At 0.5 mm/px; wider than the segmenter's 60 px mat ring.
OUT = pathlib.Path(__file__).resolve().parents[2] / "testdata" / "replay" / "stills"

# name: (cloth width mm, cloth height mm, holes as (x, y, w, h) mm inside the cloth)
SCENES = {
    "synthetic-wide": (190, 115, []),
    "synthetic-narrow": (40, 115, []),
    "synthetic-hole": (190, 115, [(40, 20, 110, 75)]),
}


def png(path, width, height, pixel):
    rows = bytearray()
    for y in range(height):
        rows.append(0)
        for x in range(width):
            rows.extend(pixel(x, y))

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body))

    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    path.write_bytes(
        b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(bytes(rows), 9))
        + chunk(b"IEND", b"")
    )


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for name, (w_mm, h_mm, holes) in SCENES.items():
        w_px, h_px = 2 * w_mm, 2 * h_mm
        holes_px = [(2 * x, 2 * y, 2 * w, 2 * h) for x, y, w, h in holes]

        def pixel(x, y):
            cx, cy = x - MARGIN_PX, y - MARGIN_PX
            if not (0 <= cx < w_px and 0 <= cy < h_px):
                return MAT
            for hx, hy, hw, hh in holes_px:
                if hx <= cx < hx + hw and hy <= cy < hy + hh:
                    return MAT
            return CLOTH

        png(OUT / f"{name}.png", w_px + 2 * MARGIN_PX, h_px + 2 * MARGIN_PX, pixel)


if __name__ == "__main__":
    main()
