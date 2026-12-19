"""Independent Shapely reference for finite grid placement decisions."""
from __future__ import annotations

import argparse
from collections import Counter
from dataclasses import asdict, dataclass
from enum import Enum
import json
from pathlib import Path
from typing import Callable, Iterator

from shapely.errors import ShapelyError
from shapely.geometry import Polygon

__all__ = ["Placement", "Result", "Verdict", "decide", "replay"]


Point = tuple[int, int]


class Verdict(str, Enum):
    FITS_INTACT = "fits_intact"
    FITS_JOIN = "fits_join"
    NO_FIT_ON_GRID = "no_fit_on_grid"
    UNRESOLVED = "unresolved"


@dataclass(frozen=True)
class Piece:
    id: str
    outline: tuple[Point, ...]
    turns: tuple[int, ...]


@dataclass(frozen=True)
class Join:
    id: str
    replace: str
    halves: tuple[Piece, Piece]


@dataclass(frozen=True)
class _Outline:
    vertices: tuple[Point, ...]
    shape: Polygon


@dataclass(frozen=True)
class Problem:
    grid_um: int
    origin: Point
    cloth: _Outline
    blocked: tuple[_Outline, ...]
    guard_um: int
    gap_um: int
    pieces: tuple[Piece, ...]
    joins: tuple[Join, ...]


@dataclass(frozen=True)
class Placement:
    piece_id: str
    turn: int
    x_um: int
    y_um: int


@dataclass(frozen=True)
class Result:
    verdict: Verdict
    placements: tuple[Placement, ...] = ()
    join_id: str | None = None
    reason: str | None = None
    checks: int = 0


def fields(value, required, optional=()):
    if not isinstance(value, dict) or set(required) - value.keys() or value.keys() - set(required) - set(optional):
        raise ValueError(f"expected fields {required}, optional {optional}")
    return value


def array(value):
    if not isinstance(value, list):
        raise ValueError("expected an array")
    return value


def integer(value, minimum=-(1 << 40), maximum=1 << 40):
    # Leave ample room before binary64 can no longer represent integer translations.
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError(f"expected an integer between {minimum} and {maximum}")
    return value


def identifier(value):
    if not isinstance(value, str) or not value.strip():
        raise ValueError("expected a nonempty identifier")
    return value


def point(value) -> Point:
    x, y = array(value)
    return integer(x), integer(y)


def ring(value) -> tuple[Point, ...]:
    points = tuple(map(point, array(value)))
    shape = Polygon(points)
    if shape.is_empty or not shape.is_valid or shape.area <= 0:
        raise ValueError("expected a valid nonempty polygon ring")
    return points[:-1] if points[-1] == points[0] else points


def _outline(vertices: tuple[Point, ...]) -> _Outline:
    return _Outline(vertices, Polygon(vertices))


def parse_piece(value) -> Piece:
    data = fields(value, ("id", "outline", "turns"))
    turns = tuple(map(integer, array(data["turns"])))
    if not turns or len(set(turns)) != len(turns) or set(turns) - {0, 90, 180, 270}:
        raise ValueError("turns must be distinct quarter turns")
    return Piece(identifier(data["id"]), ring(data["outline"]), tuple(sorted(turns)))


def parse_problem(value) -> Problem:
    data = fields(value, ("version", "grid_um", "cloth", "pieces"),
                  ("grid_origin_um", "blocked", "boundary_guard_um", "piece_gap_um", "joins"))
    integer(data["version"], 1, 1)
    pieces = tuple(map(parse_piece, array(data["pieces"])))
    ids = {p.id for p in pieces}
    if not pieces or len(ids) != len(pieces):
        raise ValueError("expected nonempty pieces with unique IDs")
    joins = []
    join_ids = set()
    for value in array(data.get("joins", [])):
        join = fields(value, ("id", "replace", "halves"))
        name, replace = identifier(join["id"]), identifier(join["replace"])
        left, right = map(parse_piece, array(join["halves"]))
        if replace not in ids or name in join_ids or left.id == right.id or {left.id, right.id} & ids:
            raise ValueError("invalid join ID, replacement or half IDs")
        if not (set(left.turns) & set(right.turns)):
            raise ValueError("join halves need a common turn")
        join_ids.add(name)
        joins.append(Join(name, replace, (left, right)))
    return Problem(integer(data["grid_um"], 1), point(data.get("grid_origin_um", [0, 0])),
                   _outline(ring(data["cloth"])), tuple(_outline(ring(p)) for p in array(data.get("blocked", []))),
                   integer(data.get("boundary_guard_um", 0), 0), integer(data.get("piece_gap_um", 0), 0),
                   pieces, tuple(joins))


class Interrupted(Exception):
    pass


@dataclass
class Budget:
    maximum: int | None
    cancelled: Callable[[], bool] | None
    checks: int = 0

    def poll(self):
        if self.cancelled is not None and self.cancelled():
            raise Interrupted("cancelled")

    def candidate(self):
        self.poll()
        if self.maximum is not None and self.checks >= self.maximum:
            raise Interrupted("candidate budget exhausted")
        self.checks += 1


def lattice(lower: int, upper: int, origin: int, step: int) -> range:
    start = lower + (origin - lower) % step
    return range(start, upper + 1, step)


def rotated(outline: tuple[Point, ...], turn: int) -> tuple[Point, ...]:
    return tuple(((x, y), (-y, x), (-x, -y), (y, -x))[turn // 90] for x, y in outline)


def _point_segment_clear(point: Point, start: Point, end: Point, minimum_squared: int) -> bool:
    dx, dy = end[0] - start[0], end[1] - start[1]
    vx, vy = point[0] - start[0], point[1] - start[1]
    length_squared = dx * dx + dy * dy
    projection = vx * dx + vy * dy
    if projection <= 0:
        return vx * vx + vy * vy >= minimum_squared
    if projection >= length_squared:
        return (vx - dx) ** 2 + (vy - dy) ** 2 >= minimum_squared
    cross = dx * vy - dy * vx
    return cross * cross >= minimum_squared * length_squared


def _boundary_clear(a: _Outline, b: _Outline, minimum: int) -> bool:
    # After topology rules out crossings, the closest edge pair has an endpoint minimizer.
    # For interior projections compare cross² / length² by multiplying, not rounding.
    squared = minimum * minimum
    return all(_point_segment_clear(point, vertices[i - 1], end, squared)
               for points, vertices in ((a.vertices, b.vertices), (b.vertices, a.vertices))
               for point in points for i, end in enumerate(vertices))


def separated(a: _Outline, b: _Outline, gap: int) -> bool:
    if gap:
        return not a.shape.intersects(b.shape) and _boundary_clear(a, b, gap)
    return a.shape.relate_pattern(b.shape, "F********")


def anchors(problem: Problem, piece: Piece, budget: Budget, required_turn: int | None
            ) -> Iterator[tuple[Placement, _Outline]]:
    xmin, ymin, xmax, ymax = map(int, problem.cloth.shape.bounds)
    gx, gy = problem.origin
    step = problem.grid_um
    for turn in piece.turns:
        budget.poll()
        if required_turn is not None and required_turn != turn:
            continue
        vertices = rotated(piece.outline, turn)
        left, bottom, right, top = map(int, Polygon(vertices).bounds)
        xs = lattice(xmin - left, xmax - right, gx, step)
        if not xs:
            continue
        for y in lattice(ymin - bottom, ymax - top, gy, step):
            for x in xs:
                budget.candidate()
                placed = _outline(tuple((vx + x, vy + y) for vx, vy in vertices))
                if (problem.cloth.shape.covers(placed.shape)
                        and (not problem.guard_um or _boundary_clear(placed, problem.cloth, problem.guard_um))
                        and all(separated(placed, b, problem.guard_um) for b in problem.blocked)):
                    yield Placement(piece.id, turn, x, y), placed


def search(problem: Problem, pieces: tuple[Piece, ...], budget: Budget,
           join: Join | None = None) -> tuple[Placement, ...] | None:
    placed: list[tuple[Placement, _Outline]] = []

    def dfs(depth):
        budget.poll()
        if depth == len(pieces):
            return tuple(p for p, _ in placed)
        piece = pieces[depth]
        turn = None
        if join is not None and piece.id == join.halves[1].id:
            turn = placed[-1][0].turn
        for placement, shape in anchors(problem, piece, budget, turn):
            if all(separated(shape, previous, problem.gap_um) for _, previous in placed):
                placed.append((placement, shape))
                result = dfs(depth + 1)
                if result is not None:
                    return result
                placed.pop()
        return None

    return dfs(0)


def decide(data: object, *, max_checks: int | None = None,
           cancelled: Callable[[], bool] | None = None) -> Result:
    budget = Budget(max_checks, cancelled)
    try:
        if max_checks is not None:
            integer(max_checks, 0)
        budget.poll()
        problem = parse_problem(data)
        layout = search(problem, problem.pieces, budget)
        budget.poll()
        if layout is not None:
            return Result(Verdict.FITS_INTACT, layout, checks=budget.checks)
        for join in problem.joins:
            pieces = tuple(p for p in problem.pieces if p.id != join.replace) + join.halves
            layout = search(problem, pieces, budget, join)
            budget.poll()
            if layout is not None:
                return Result(Verdict.FITS_JOIN, layout, join.id, checks=budget.checks)
        return Result(Verdict.NO_FIT_ON_GRID, checks=budget.checks)
    except (Interrupted, ValueError, ShapelyError, RecursionError, KeyboardInterrupt) as exc:
        reason = str(exc) or type(exc).__name__
        return Result(Verdict.UNRESOLVED, reason=reason, checks=budget.checks)


ROUND1_TOTALS = {Verdict.FITS_INTACT: 4, Verdict.FITS_JOIN: 10, Verdict.NO_FIT_ON_GRID: 108}


def replay_records(records: list) -> Iterator[tuple[str, object, Verdict]]:
    ids = set()
    for value in records:
        record = fields(value, ("id", "problem", "expected"))
        name = identifier(record["id"])
        expected = Verdict(record["expected"])
        if name in ids or expected == Verdict.UNRESOLVED:
            raise ValueError("replay requires unique case IDs and decided expected verdicts")
        ids.add(name)
        yield name, record["problem"], expected


def round1_preflight(records: list) -> list[tuple[str, object, Verdict]]:
    count = sum(ROUND1_TOTALS.values())
    if len(records) != count:
        raise ValueError(f"Round 1 requires exactly {count} cases, got {len(records)}")
    checked = list(replay_records(records))
    expected_totals = Counter(expected for _, _, expected in checked)
    if expected_totals != ROUND1_TOTALS:
        raise ValueError("Round 1 expected verdict histogram must be 4 intact, 10 join, 108 grid misses")
    for name, problem, _ in checked:
        try:
            parse_problem(problem)
        except (ValueError, ShapelyError) as exc:
            raise ValueError(f"invalid Round 1 problem for {name!r}: {exc}") from exc
    return checked


def replay(data: object, *, round1: bool = False, max_checks: int | None = None) -> dict:
    totals = dict.fromkeys(Verdict, 0)
    cases = []
    records = array(data)
    if not records and not round1:
        raise ValueError("replay requires at least one case")
    validated = round1_preflight(records) if round1 else replay_records(records)
    for name, problem, expected in validated:
        result = decide(problem, max_checks=max_checks)
        totals[result.verdict] += 1
        cases.append({"id": name, "expected": expected, **asdict(result)})
        if result.verdict == Verdict.UNRESOLVED and result.reason == "KeyboardInterrupt":
            break
    matches = len(cases) == len(records) and all(c["expected"] == c["verdict"] for c in cases)
    totals_match = not round1 or totals == {**ROUND1_TOTALS, Verdict.UNRESOLVED: 0}
    return {"ok": matches and totals_match, "totals": totals, "cases": cases,
            "round1_totals_match": totals_match if round1 else None}


def unique_keys(pairs):
    data = dict(pairs)
    if len(data) != len(pairs):
        raise ValueError("duplicate JSON object key")
    return data


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    subcommands = parser.add_subparsers(dest="command", required=True)
    for command in ("solve", "replay"):
        sub = subcommands.add_parser(command)
        sub.add_argument("file", type=Path)
        sub.add_argument("--max-checks", type=int, help="candidate budget per case, including joins")
        if command == "replay":
            sub.add_argument("--round1", action="store_true", help="require the documented Round 1 totals")
    args = parser.parse_args()
    try:
        data = json.loads(args.file.read_text(encoding="utf-8"), object_pairs_hook=unique_keys)
        if args.command == "replay":
            output = replay(data, round1=args.round1, max_checks=args.max_checks)
            success = output["ok"]
        else:
            result = decide(data, max_checks=args.max_checks)
            output, success = asdict(result), result.verdict != Verdict.UNRESOLVED
    except (OSError, ValueError, RecursionError, KeyboardInterrupt) as exc:
        output, success = asdict(Result(Verdict.UNRESOLVED, reason=str(exc) or type(exc).__name__)), False
    print(json.dumps(output, sort_keys=True))
    return 0 if success else 1


if __name__ == "__main__":
    raise SystemExit(main())
