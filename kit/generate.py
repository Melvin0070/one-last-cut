"""Generate the T0 to T5 setup kit as an uncompressed, deterministic vector PDF."""

import argparse
from pathlib import Path

import cv2

PAGE_W = 210
PAGE_H = 297
TAG_SIDE = 120
CELLS = 8
CELL = TAG_SIDE / CELLS
TAG_X = (PAGE_W - TAG_SIDE) / 2
TAG_Y = (PAGE_H - TAG_SIDE) / 2
MM_TO_PT = 72 / 25.4


class Page:
    """PDF drawing with a top-left mm origin and text sizes in points."""

    def __init__(self):
        self.commands = []

    def rect(self, x, y, w, h, gray=0):
        self.commands.append(f'{gray:g} g {x:g} {PAGE_H-y-h:g} {w:g} {h:g} re f')

    def line(self, x1, y1, x2, y2, width=0.3, gray=0):
        self.commands.append(
            f'{gray:g} G {width:g} w {x1:g} {PAGE_H-y1:g} m {x2:g} {PAGE_H-y2:g} l S'
        )

    def text(self, x, y, value, pt=11):
        escaped = value.replace('\\', '\\\\').replace('(', '\\(').replace(')', '\\)')
        self.commands.append(
            f'BT /F1 {pt/MM_TO_PT:.6f} Tf 0 g {x:g} {PAGE_H-y:g} Td ({escaped}) Tj ET'
        )

    def stream(self):
        operators = '\n'.join(self.commands)
        return f'q\n{MM_TO_PT:.10f} 0 0 {MM_TO_PT:.10f} 0 0 cm\n{operators}\nQ\n'.encode('ascii')


def marker_sheet(dictionary, tag_id):
    page = Page()
    pixels = cv2.aruco.generateImageMarker(dictionary, tag_id, CELLS, borderBits=1)
    for row in range(CELLS):
        for col in range(CELLS):
            if pixels[row, col] == 0:
                page.rect(TAG_X + col * CELL, TAG_Y + row * CELL, CELL, CELL)

    cx, cy = PAGE_W / 2, PAGE_H / 2
    right, bottom = TAG_X + TAG_SIDE, TAG_Y + TAG_SIDE
    # Leave 1 mm on each side of the perimeter. Otherwise the black stroke
    # joins the contour from outside and the grey stroke can split it inside.
    gap = 1
    page.line(0, cy, TAG_X-gap, cy)
    page.line(right+gap, cy, PAGE_W, cy)
    page.line(cx, 0, cx, TAG_Y-gap)
    page.line(cx, bottom+gap, cx, PAGE_H)
    page.line(TAG_X+gap, cy, right-gap, cy, gray=0.55)
    page.line(cx, TAG_Y+gap, cx, bottom-gap, gray=0.55)

    page.text(18, 37, f'T{tag_id}', pt=50)
    page.text(18, 47, 'TABLE MARKER  /  APRILTAG 36h11')
    page.text(124, 37, 'ONE LAST CUT', pt=15)

    # Align the centre tick with the survey axis to avoid an extra mark between ticks.
    for mm in range(101):
        x = 55 + mm
        height = 6 if mm % 10 == 0 else 4 if mm % 5 == 0 else 3.5
        page.line(x, 258-height, x, 258)
    page.line(55, 258, 155, 258)
    page.text(54, 264, '0')
    page.text(151, 264, '100 mm')
    page.text(15, 276, 'Print at 100 %. This bar must measure 100 mm.')
    page.text(115, 276, 'A4 portrait. Do not fit to page.')
    return page


def guide_sheet():
    page = Page()
    page.text(15, 20, 'ONE LAST CUT  /  TABLE SETUP')
    page.text(15, 35, 'GUIDE', pt=32)
    page.text(15, 48, '1   Print T0 to T5 on matte 100 to 120 gsm A4 paper at Actual size / 100 %.')
    page.text(15, 55, '     Turn off Fit to page. Measure each bar with a steel rule and record it below.')
    page.text(15, 62, '     Reprint any sheet whose bar is more than 0.5 mm from 100 mm.')
    page.text(15, 73, '2   Place tags 30 to 50 mm clear of the cloth. Keep all cloth inside the tag ring.')
    page.text(15, 80, '     Tape all four edges flat. Do not mount on card, laminate or use glossy paper.')

    page.text(15, 93, 'Far long edge')
    for y, labels in ((102, ['T3', 'T4', 'T5']), (136, ['T0', 'T1', 'T2'])):
        for x, label in zip((29, 105, 181), labels):
            page.rect(x-7, y-5, 14, 10, gray=0.88)
            page.text(x-2.5, y+1.3, label)
    page.rect(49, 109, 112, 20, gray=0.94)
    page.text(97, 121, 'Cloth')
    page.text(15, 150, "Near long edge (tailor's side). T1 and T4 sit at the middles.")

    page.text(15, 163, '3   Hook a steel tape at the crosshair centres and record each distance in mm.')
    page.text(15, 170, '     Do not use the printed size for distances between sheets. If a tag moves, re-survey.')
    pairs = [(0, 1), (1, 4), (4, 3), (3, 0), (0, 4), (1, 3), (1, 2), (2, 5), (5, 4),
             (1, 5), (2, 4), (0, 2), (3, 5), (0, 5), (2, 3)]
    page.text(15, 181, 'Required survey distances (mm)', pt=13)
    page.text(138, 181, 'Optional (mm)', pt=13)
    page.text(138, 187, 'Only if the app asks.', pt=10)
    for i, (a, b) in enumerate(pairs):
        col, row = divmod(i, 6) if i < 11 else (2, i - 11)
        page.text((15, 76, 138)[col], 195 + 8 * row, f'd{i+1}   T{a} to T{b}  _______')

    page.text(15, 251, 'Check bar measurements (mm)', pt=13)
    for i in range(6):
        row, col = divmod(i, 3)
        page.text(15 + 60 * col, 263 + 8 * row, f'T{i}  _______')
    return page


def pdf(pages):
    # A fixed object order and no metadata timestamps make the committed PDF reproducible.
    refs = ' '.join(f'{4 + 2*i} 0 R' for i in range(len(pages)))
    objects = [
        b'<< /Type /Catalog /Pages 2 0 R >>',
        f'<< /Type /Pages /Kids [{refs}] /Count {len(pages)} >>'.encode('ascii'),
        b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>',
    ]
    for page in pages:
        contents = len(objects) + 2
        objects.append((
            f'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {PAGE_W*MM_TO_PT:.6f} '
            f'{PAGE_H*MM_TO_PT:.6f}] /Resources << /Font << /F1 3 0 R >> >> '
            f'/Contents {contents} 0 R >>'
        ).encode('ascii'))
        stream = page.stream()
        objects.append(f'<< /Length {len(stream)} >>\nstream\n'.encode('ascii') + stream + b'endstream')

    result = bytearray(b'%PDF-1.4\n')
    offsets = []
    for i, obj in enumerate(objects, start=1):
        offsets.append(len(result))
        result.extend(f'{i} 0 obj\n'.encode('ascii') + obj + b'\nendobj\n')
    xref = len(result)
    size = len(offsets) + 1
    result.extend(f'xref\n0 {size}\n0000000000 65535 f\r\n'.encode('ascii'))
    for offset in offsets:
        result.extend(f'{offset:010d} 00000 n\r\n'.encode('ascii'))
    result.extend(f'trailer\n<< /Size {size} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n'.encode('ascii'))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    dictionary = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_APRILTAG_36h11)
    args.output.write_bytes(pdf([guide_sheet(), *(marker_sheet(dictionary, i) for i in range(6))]))


if __name__ == '__main__':
    main()
