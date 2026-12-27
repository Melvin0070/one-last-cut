"""Hand-derived examples only. None are Round 1 evidence."""
import copy
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

from tools.oracle.oracle import decide, replay


def rectangle(x, y, w, h):
    return [[x, y], [x + w, y], [x + w, y + h], [x, y + h]]


def piece(name, w, h, turns=None):
    return {"id": name, "outline": rectangle(0, 0, w, h),
            "turns": [0] if turns is None else turns}


def case(w, h, pieces, **options):
    return {"version": 1, "grid_um": 10, "cloth": rectangle(0, 0, w, h),
            "pieces": pieces, **options}


class OracleTest(unittest.TestCase):
    def test_intact_precedes_working_join(self):
        join = {"id": "split", "replace": "panel",
                "halves": [piece("left", 10, 10), piece("right", 10, 10)]}
        result = decide(case(20, 10, [piece("panel", 20, 10)], joins=[join]))
        self.assertEqual(result.verdict, "fits_intact")
        self.assertIsNone(result.join_id)

    def test_explicit_join_and_exhaustive_negative(self):
        # The 20x10 panel cannot fit on 10x20 cloth, but two 10x10 halves can stack.
        problem = case(10, 20, [piece("panel", 20, 10)])
        self.assertEqual(decide(problem).verdict, "no_fit_on_grid")
        problem["joins"] = [
            {"id": "bad", "replace": "panel",
             "halves": [piece("a", 15, 10), piece("b", 5, 10)]},
            {"id": "split", "replace": "panel",
             "halves": [piece("left", 10, 10), piece("right", 10, 10)]},
        ]
        result = decide(problem)
        self.assertEqual((result.verdict, result.join_id), ("fits_join", "split"))
        self.assertEqual([(p.x_um, p.y_um) for p in result.placements], [(0, 0), (0, 10)])
        self.assertEqual(result, decide(copy.deepcopy(problem)))
        problem["joins"].pop()
        self.assertEqual(decide(problem).verdict, "no_fit_on_grid")

    def test_off_grid_fit_is_not_a_continuous_negative(self):
        problem = case(10, 10, [piece("p", 10, 10)])
        problem["cloth"] = rectangle(1, 0, 10, 10)
        self.assertEqual(decide(problem).verdict, "no_fit_on_grid")
        problem["grid_origin_um"] = [1, 0]
        self.assertEqual(decide(problem).placements[0].x_um, 1)

    def test_cloth_that_slides_sideways_bounds_the_squared_rectangles(self):
        # The cloth of SquaredPlanningTest: 200 mm deep everywhere, 20 mm out of square, read to 1 mm.
        # The 5 mm guard and that 1 mm make 6 mm. The grid starts at the inner rectangle's corner.
        def sliding(pieces, **options):
            return {"version": 1, "grid_um": 5_000, "grid_origin_um": [1_000, 21_000],
                    "cloth": [[0, 0], [600_000, 20_000], [600_000, 220_000], [0, 200_000]],
                    "boundary_guard_um": 6_000, "piece_gap_um": 3_000, "pieces": pieces, **options}

        # Two 178 mm panels fit only one lower than the other, so a miss on the 178 mm deep inner
        # rectangle, which also needs its guard, is not a proof.
        staggered = decide(sliding([piece("left", 100_000, 178_000),
                                    piece("right", 100_000, 178_000)]))
        self.assertEqual(staggered.verdict, "fits_intact")
        self.assertLess(staggered.placements[0].y_um, staggered.placements[1].y_um)
        # The layout the app returns, alone on the lattice, is safe on the measured cloth.
        chosen = sliding([piece("panel", 400_000, 150_000)],
                         grid_um=10_000_000, grid_origin_um=[11_000, 31_000])
        self.assertEqual(decide(chosen).verdict, "fits_intact")
        # 230 mm is deeper than the cloth is anywhere.
        self.assertEqual(decide(sliding([piece("tall", 100_000, 230_000)])).verdict,
                         "no_fit_on_grid")

    def test_turns_use_local_origin_not_normalized_bounds(self):
        result = decide(case(10, 20, [piece("p", 20, 10, [0, 90])]))
        p, = result.placements
        self.assertEqual((p.turn, p.x_um, p.y_um), (90, 10, 0))

    def test_join_halves_cannot_turn_independently(self):
        # Both halves need to stand vertically, which requires opposite turn choices.
        join = {"id": "split", "replace": "panel",
                "halves": [piece("left", 20, 10, [0, 90]), piece("right", 10, 20, [0, 90])]}
        problem = case(30, 20, [piece("panel", 40, 10)], joins=[join],
                       blocked=[rectangle(10, 0, 10, 20)])
        self.assertEqual(decide(problem).verdict, "no_fit_on_grid")
        self.assertEqual(decide(problem, max_checks=0).verdict, "unresolved")

    def test_concave_cloth_and_blocker_check_whole_polygon(self):
        problem = case(20, 20, [piece("p", 20, 20)])
        problem["cloth"] = [[0, 0], [20, 0], [20, 20], [12, 20],
                            [12, 12], [8, 12], [8, 20], [0, 20]]
        self.assertEqual(decide(problem).verdict, "no_fit_on_grid")
        problem["cloth"] = rectangle(0, 0, 20, 20)
        problem["blocked"] = [rectangle(4, 4, 1, 1)]
        self.assertEqual(decide(problem).verdict, "no_fit_on_grid")

    def test_backtracking_releases_only_pocket_for_large_piece(self):
        problem = case(30, 20, [piece("small", 10, 10), piece("large", 20, 20)])
        problem["cloth"] = [[0, 0], [30, 0], [30, 10], [20, 10], [20, 20], [0, 20]]
        result = decide(problem)
        self.assertEqual([p.x_um for p in result.placements], [20, 0])

    def test_clearance(self):
        pieces = [piece("small", 10, 10), piece("large", 20, 10)]
        self.assertEqual(decide(case(30, 10, pieces, piece_gap_um=1)).verdict,
                         "no_fit_on_grid")
        self.assertEqual(decide(case(40, 10, pieces, piece_gap_um=10)).verdict,
                         "fits_intact")
        self.assertEqual(decide(case(10, 10, [piece("p", 10, 10)],
                                     boundary_guard_um=1)).verdict, "no_fit_on_grid")

    def test_guard_rejects_distance_that_rounds_up_to_threshold(self):
        n = 2**30
        # The sole anchor's minimum distance is 2n/sqrt(n²+1), strictly less than 2.
        problem = case(20, n + 20, [piece("p", 1, 1)], grid_origin_um=[0, 0],
                       blocked=[[[0, 0], [1, n], [-1, n]]], boundary_guard_um=2)
        problem["grid_um"] = 2 * n
        problem["cloth"] = rectangle(-10, -10, 20, n + 20)
        problem["pieces"][0]["outline"] = rectangle(2, -1, 1, 1)
        result = decide(problem)
        self.assertEqual(result.checks, 1)
        self.assertEqual(result.verdict, "no_fit_on_grid")

    def test_budget_stops_before_feasible_join(self):
        join = {"id": "split", "replace": "panel",
                "halves": [piece("left", 10, 10), piece("right", 10, 10)]}
        problem = case(10, 20, [piece("panel", 20, 10)], joins=[join])
        result = decide(problem, max_checks=2)
        self.assertEqual(result.verdict, "unresolved")
        self.assertEqual(result.checks, 2)
        self.assertEqual(result.placements, ())
        self.assertEqual(decide(problem, max_checks=3).verdict, "fits_join")

    def test_piece_gap_rejects_distance_that_rounds_up_to_threshold(self):
        n = 2**30
        pieces = [piece("p", 1, 1), piece("q", 1, 1)]
        pieces[0]["outline"] = rectangle(2, -1, 1, 1)
        pieces[1]["outline"] = [[0, 0], [1, n], [-1, n]]
        problem = case(20, n + 20, pieces, piece_gap_um=2)
        problem["grid_um"] = 2 * n
        problem["cloth"] = rectangle(-10, -10, 20, n + 20)
        self.assertEqual(decide(problem).verdict, "no_fit_on_grid")

    def test_invalid_and_interrupted_are_not_negative(self):
        problem = case(20, 10, [piece("p", 10, 10)])
        for bad in ({"grid_um": True}, {"grid_um": 0}, {"pieces": []},
                    {"cloth": [[0, 0], [10, 10], [10, 0], [0, 10]]},
                    {"joins": [{"id": "bad", "replace": "missing", "halves": []}]},
                    {"unsupported_rule": []}):
            with self.subTest(bad=bad):
                self.assertEqual(decide({**problem, **bad}).verdict, "unresolved")
        self.assertEqual(decide(problem, max_checks=0).verdict, "unresolved")

        def interrupt():
            raise KeyboardInterrupt

        self.assertEqual(decide(problem, cancelled=interrupt).verdict, "unresolved")
        self.assertEqual(decide(case(10, 10, [piece("a", 10, 10), piece("b", 10, 10)]),
                                max_checks=1).verdict, "unresolved")

    def test_replay_checks_per_case_not_just_totals(self):
        records = [
            {"id": "tiny-fit", "problem": case(10, 10, [piece("p", 10, 10)]),
             "expected": "fits_intact"},
            {"id": "tiny-miss", "problem": case(10, 10, [piece("p", 20, 20)]),
             "expected": "no_fit_on_grid"},
        ]
        self.assertTrue(replay(records)["ok"])
        records[0]["expected"], records[1]["expected"] = (
            records[1]["expected"], records[0]["expected"])
        self.assertFalse(replay(records)["ok"])

    def round1_shaped_examples(self):
        # Synthetic metadata for exercising the gate, not recovered Round 1 cases.
        return [
            {"id": f"synthetic-{i}", "problem": case(10, 10, [piece("p", 10, 10)]),
             "expected": "fits_intact" if i < 4 else "fits_join" if i < 14 else "no_fit_on_grid"}
            for i in range(122)
        ]

    def test_round1_rejects_invalid_corpus_before_deciding_any_case(self):
        for defect, diagnostic in (
            ("incomplete", "122"), ("histogram", "histogram"),
            ("missing field", "expected fields"), ("duplicate ID", "unique"),
            ("invalid verdict", "verdict"), ("invalid problem", "synthetic-121"),
        ):
            with self.subTest(defect=defect), patch("tools.oracle.oracle.decide", wraps=decide) as decision:
                records = self.round1_shaped_examples()
                if defect == "incomplete":
                    records.pop()
                elif defect == "histogram":
                    records[-1]["expected"] = "fits_intact"
                elif defect == "missing field":
                    del records[-1]["problem"]
                elif defect == "duplicate ID":
                    records[-1]["id"] = records[0]["id"]
                elif defect == "invalid verdict":
                    records[-1]["expected"] = "unresolved"
                else:
                    records[-1]["problem"]["grid_um"] = 0
                try:
                    with self.assertRaisesRegex(ValueError, diagnostic):
                        replay(records, round1=True)
                finally:
                    decision.assert_not_called()

    def test_round1_requires_actual_per_case_matches_even_when_totals_match(self):
        records = self.round1_shaped_examples()
        for record in records[4:14]:
            record["problem"] = case(10, 20, [piece("panel", 20, 10)], joins=[
                {"id": "split", "replace": "panel",
                 "halves": [piece("left", 10, 10), piece("right", 10, 10)]},
            ])
        for record in records[14:]:
            record["problem"] = case(10, 10, [piece("p", 20, 20)])
        self.assertTrue(replay(records, round1=True)["ok"])
        records[0]["expected"], records[-1]["expected"] = (
            records[-1]["expected"], records[0]["expected"])
        report = replay(records, round1=True)
        self.assertTrue(report["round1_totals_match"])
        self.assertEqual(len(report["cases"]), 122)
        self.assertEqual(report["cases"][0]["verdict"], "fits_intact")
        self.assertFalse(report["ok"])

    def test_cli_reports_missing_replay_and_accepts_tiny_replay(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "cases.json"
            command = [sys.executable, "-m", "tools.oracle.oracle", "replay", str(path)]
            missing = subprocess.run(command + ["--round1"], capture_output=True, text=True)
            self.assertNotEqual(missing.returncode, 0)
            self.assertEqual(json.loads(missing.stdout)["verdict"], "unresolved")
            path.write_text(json.dumps([
                {"id": "only", "problem": case(10, 10, [piece("p", 10, 10)]),
                 "expected": "fits_intact"},
            ]), encoding="utf-8")
            completed = subprocess.run(command, capture_output=True, text=True)
            self.assertEqual(completed.returncode, 0, completed.stdout + completed.stderr)
            self.assertTrue(json.loads(completed.stdout)["ok"])
            incomplete = subprocess.run(command + ["--round1"], capture_output=True, text=True)
            self.assertNotEqual(incomplete.returncode, 0)
            error = json.loads(incomplete.stdout)
            self.assertEqual(error["verdict"], "unresolved")
            self.assertIn("122", error["reason"])


if __name__ == "__main__":
    unittest.main()
