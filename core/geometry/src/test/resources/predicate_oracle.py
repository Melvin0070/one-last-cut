"""Read one TSV batch of WKT pairs; emit covers, interior overlap and clearance checks."""
import sys

import shapely

assert shapely.__version__ == "2.2.0", shapely.__version__
with open(sys.argv[1], encoding="ascii") as batch:
    for index, line in enumerate(batch):
        a_wkt, b_wkt, clearance = line.rstrip("\n").split("\t")
        a, b = shapely.from_wkt([a_wkt, b_wkt])
        assert a.is_valid and b.is_valid, (index, a_wkt, b_wkt)
        gap = int(clearance)
        covers = a.covers(b)
        overlap = a.relate_pattern(b, "T********")
        guarded = covers and a.boundary.distance(b.boundary) >= gap
        separated = not overlap and a.distance(b) >= gap
        print(*(int(value) for value in (covers, overlap, guarded, separated)))
