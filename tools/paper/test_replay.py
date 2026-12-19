"""Executable replay contracts. Synthetic rectangles and locators are not P6 evidence."""
import copy
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from tools.paper.replay import replay


def rect(width, height):
    return [[0, 0], [width, 0], [width, height], [0, height]]


class PaperReplayTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        root = Path(directory.name)
        self.manifest = root / "cases.json"
        (root / "sheet.txt").write_text("Synthetic unit test source\n", encoding="utf-8")
        # A 20 mm square just fits with a 5 mm guard, but not a 10 mm guard.
        self.problem = {
            "version": 1, "grid_um": 5000, "grid_origin_um": [0, 0],
            "cloth": rect(30000, 30000), "blocked": [],
            "pieces": [{"id": "piece", "outline": rect(20000, 20000), "turns": [0]}],
            "piece_gap_um": 0, "joins": [],
        }
        self.cases = [self.case(f"{group}{n}") for group, count in (("F", 8), ("J", 6), ("N", 6))
                      for n in range(1, count + 1)]

    def case(self, name):
        def source(locator):
            return {"file": "sheet.txt", "locator": f"{name} {locator}"}

        return {
            "id": name,
            "input_source": source("geometry"),
            "key": {
                "5": {"verdict": "fit", "source": source("guard 5 witness")},
                "10": {"verdict": "no_fit", "source": source("guard 10 shortfall")},
            },
            "constraints": dict.fromkeys(("fold", "joins", "border", "repeat", "other")),
            "oracle_v1": copy.deepcopy(self.problem),
        }

    def resolve(self, **kwargs):
        self.write_manifest()
        return replay(self.manifest, **kwargs)

    def write_manifest(self):
        self.manifest.write_text(json.dumps({"version": 1, "cases": self.cases}), encoding="utf-8")

    def cli(self, *flags):
        self.write_manifest()
        process = subprocess.run([sys.executable, "-m", "tools.paper.replay", str(self.manifest), *flags],
                                 capture_output=True, text=True, check=False, timeout=10)
        return process.returncode, json.loads(process.stdout)

    def test_entire_corpus_preflighted_before_search(self):
        last = self.cases.pop()
        with patch("tools.paper.replay.decide") as decide:
            with self.assertRaisesRegex(ValueError, "20 paper cases"):
                self.resolve()
            self.cases.append(last)
            del last["key"]["10"]
            with self.assertRaisesRegex(ValueError, "N6.*10"):
                self.resolve()
            decide.assert_not_called()
        code, report = self.cli()
        self.assertNotEqual(code, 0)
        self.assertEqual(report["status"], "unresolved")
        self.assertNotIn("runs", report)

    def test_stable_complete_matrix_preserves_exact_guard_key_and_witness(self):
        expected_ids = [case["id"] for case in self.cases]
        self.cases.reverse()
        code, report = self.cli()
        self.assertEqual(code, 0)
        self.assertEqual(report["status"], "oracle_diagnostics_complete")
        self.assertEqual([(row["id"], row["guard_um"]) for row in report["runs"]],
                         [(name, guard) for name in expected_ids for guard in (5000, 10000)])
        five, ten = report["runs"][:2]
        self.assertEqual(five["hand_key"], self.cases[-1]["key"]["5"])
        self.assertEqual(ten["hand_key"], self.cases[-1]["key"]["10"])
        self.assertEqual(five["oracle"]["verdict"], "fits_intact")
        self.assertEqual(five["oracle"]["proof"], "layout_witness")
        self.assertEqual(five["oracle"]["placements"],
                         [{"piece_id": "piece", "turn": 0, "x_um": 5000, "y_um": 5000}])
        self.assertEqual(ten["oracle"]["verdict"], "no_fit_on_grid")
        self.assertEqual(ten["oracle"]["proof"], "none_on_grid")
        self.assertNotIn("ok", report)
        self.assertNotIn("match", ten)

    def test_off_grid_layout_cannot_become_physical_no_fit(self):
        # The anchor (5000,5000) is feasible, but anchors congruent to (1,1) mod 5000 miss it.
        case = self.cases[0]
        case["oracle_v1"]["grid_origin_um"] = [1, 1]
        row = self.resolve()["runs"][0]
        self.assertEqual(row["hand_key"]["verdict"], "fit")
        self.assertEqual(row["oracle"]["verdict"], "no_fit_on_grid")
        self.assertEqual(row["oracle"]["proof"], "none_on_grid")
        self.assertEqual(row["oracle"]["placements"], [])
        self.assertEqual(row["lattice"], {"grid_um": 5000, "grid_origin_um": [1, 1]})

    def test_oracle_witness_does_not_rekey_a_hand_no_fit(self):
        self.cases[0]["key"]["5"]["verdict"] = "no_fit"
        row = self.resolve()["runs"][0]
        self.assertEqual(row["hand_key"], self.cases[0]["key"]["5"])
        self.assertEqual(row["oracle"]["verdict"], "fits_intact")
        self.assertNotIn("match", row)

    def test_join_witness_and_intact_grid_failure_stay_distinct(self):
        case = self.cases[8]
        case["key"]["5"]["verdict"] = "join"
        case["constraints"]["joins"] = {"file": "sheet.txt", "locator": "J1 legal split"}
        problem = case["oracle_v1"]
        problem["cloth"] = rect(30000, 41000)
        problem["piece_gap_um"] = 1000
        problem["grid_um"] = 1000
        problem["pieces"][0]["outline"] = rect(30000, 20000)
        problem["joins"] = [{"id": "split", "replace": "piece", "halves": [
            {"id": half, "outline": rect(20000, 15000), "turns": [0]} for half in ("left", "right")
        ]}]
        row = self.resolve()["runs"][16]
        self.assertEqual(row["guard_um"], 5000)
        self.assertEqual(row["piece_gap_um"], 1000)
        self.assertEqual(row["oracle"]["verdict"], "fits_join")
        self.assertEqual(row["oracle"]["proof"], "layout_witness")
        self.assertEqual(row["oracle"]["intact_search"], "none_on_grid")
        self.assertEqual(row["oracle"]["join_id"], "split")
        self.assertEqual(row["oracle"]["placements"], [
            {"piece_id": "left", "turn": 0, "x_um": 5000, "y_um": 5000},
            {"piece_id": "right", "turn": 0, "x_um": 5000, "y_um": 21000},
        ])

    def test_untranscribed_and_unsupported_runs_cannot_count_as_complete(self):
        case = self.cases[0]
        case["oracle_v1"] = None
        self.cases[1]["oracle_v1"] = None
        self.cases[1]["constraints"]["fold"] = {"file": "sheet.txt", "locator": "F2 fold"}
        code, report = self.cli()
        self.assertNotEqual(code, 0)
        self.assertEqual(report["status"], "oracle_diagnostics_incomplete")
        self.assertEqual(len(report["runs"]), 40)
        for row, reason in zip(report["runs"][:4], ["not_transcribed"] * 2 + ["unsupported_constraints"] * 2):
            self.assertIsNone(row["oracle"])
            self.assertEqual(row["not_run"], reason)
        self.assertEqual(report["runs"][4]["oracle"]["verdict"], "fits_intact")
        self.cases[1]["oracle_v1"] = copy.deepcopy(self.problem)
        with patch("tools.paper.replay.decide") as decide:
            with self.assertRaisesRegex(ValueError, "F2.*not represented"):
                self.resolve()
            decide.assert_not_called()

    def test_budget_exhaustion_preserves_unresolved_not_a_grid_miss(self):
        code, report = self.cli("--max-checks", "0")
        self.assertNotEqual(code, 0)
        self.assertEqual(report["status"], "oracle_diagnostics_incomplete")
        self.assertEqual(len(report["runs"]), 40)
        first = report["runs"][0]["oracle"]
        self.assertEqual(first["verdict"], "unresolved")
        self.assertEqual(first["proof"], "incomplete")
        self.assertEqual(first["reason"], "candidate budget exhausted")
        self.assertEqual(first["placements"], [])


if __name__ == "__main__":
    unittest.main()
