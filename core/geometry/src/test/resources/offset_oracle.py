"""Compare integer JVM offsets to Shapely in micrometres (tools/oracle requirements)."""
import json
import sys
from math import hypot

from shapely.geometry import MultiPoint, Polygon
from shapely.ops import unary_union


def reference(rings, distance):
    polygon = Polygon(rings[0], rings[1:])
    assert polygon.is_valid
    if isinstance(distance, int):
        return polygon.buffer(distance, quad_segs=256)

    outward = all(d >= 0 for d in distance)
    assert outward or all(d <= 0 for d in distance)
    # Orient by material side, but retain each distance's original segment association.
    pieces = []
    start = 0
    for index, ring in enumerate(rings):
        counterclockwise = Polygon(ring).exterior.is_ccw
        left_is_material = counterclockwise == (index == 0)
        side = -1 if left_is_material == outward else 1
        widths = distance[start:start + len(ring)]
        start += len(ring)
        shifts = []
        for i, (a, width) in enumerate(zip(ring, widths)):
            b = ring[(i + 1) % len(ring)]
            dx, dy = b[0] - a[0], b[1] - a[1]
            length = hypot(dx, dy)
            shift = (-dy * side * abs(width) / length, dx * side * abs(width) / length)
            shifts.append(shift)
            if width:
                # Overlap nominally coincident seams/end caps by the documented 2 µm grid overlap
                # to avoid numerical spurs at the seam.
                pad = 2 if not outward else 0
                ax, ay = a[0] - dx * pad / length, a[1] - dy * pad / length
                bx, by = b[0] + dx * pad / length, b[1] + dy * pad / length
                bx_back, by_back = dy * side * pad / length, -dx * side * pad / length
                pieces.append(Polygon([
                    (ax + bx_back, ay + by_back), (bx + bx_back, by + by_back),
                    (bx + shift[0], by + shift[1]), (ax + shift[0], ay + shift[1]),
                ]))
        for i, b in enumerate(ring):
            a, c = ring[i - 1], ring[(i + 1) % len(ring)]
            cross = (b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0])
            if cross * side < 0:
                hull = MultiPoint([b, *[(b[0] + x, b[1] + y) for x, y in (shifts[i - 1], shifts[i])]]).convex_hull
                if isinstance(hull, Polygon):
                    pieces.append(hull)
    bands = unary_union(pieces)
    return polygon.union(bands) if outward else polygon.difference(bands)


def topology(geometry):
    if geometry.is_empty:
        return []
    parts = [geometry] if geometry.geom_type == 'Polygon' else geometry.geoms
    return sorted(len(p.interiors) for p in parts)


count, maximum = 0, 0.0
for line in sys.stdin:
    count += 1
    case = json.loads(line)
    expected = reference(case['input'], case['distance'])
    parts = [Polygon(rings[0], rings[1:]) for rings in case['actual']]
    assert all(p.is_valid for p in parts), case
    actual = unary_union(parts)
    assert topology(actual) == topology(expected), case
    if not expected.is_empty:
        error = actual.boundary.hausdorff_distance(expected.boundary)
        maximum = max(maximum, error)
        assert error <= 100, f'{error} µm: {case}'
print(f'Shapely offsets agree within 100 µm: {count} comparisons, max error {maximum:.3f} µm')
