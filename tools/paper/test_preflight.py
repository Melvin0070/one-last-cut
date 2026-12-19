"""Structural intake tests only. All records and source files here are synthetic."""
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


class PreflightTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.path = self.root / "cases.json"
        (self.root / "sheet.txt").write_text("Unit test placeholder\n", encoding="utf-8")
        self.cases = [self.case(f"{group}{n}") for group, count in (("F", 8), ("J", 6), ("N", 6))
                      for n in range(1, count + 1)]

    def source(self, locator):
        return {"file": "sheet.txt", "locator": locator}

    def case(self, name):
        return {
            "id": name,
            "input_source": self.source(f"{name} dimensions and outlines"),
            "key": {
                "5": {"verdict": "fit", "source": self.source(f"{name} key_5")},
                "10": {"verdict": "no_fit", "source": self.source(f"{name} key_10")},
            },
            "constraints": {k: None for k in ("fold", "joins", "border", "repeat", "other")},
            "oracle_v1": None,
        }

    def run_tool(self, *, write=True, raw=None):
        if write:
            self.path.write_text(raw if raw is not None else json.dumps({"version": 1, "cases": self.cases}),
                                 encoding="utf-8")
        result = subprocess.run([sys.executable, "-m", "tools.paper.preflight", str(self.path)],
                                capture_output=True, text=True, check=False)
        return result.returncode, json.loads(result.stdout)

    def assert_rejected(self, match, **kwargs):
        code, output = self.run_tool(**kwargs)
        self.assertNotEqual(code, 0)
        self.assertEqual(output["status"], "unresolved")
        self.assertIn(match, output["reason"])
        self.assertNotIn("cases", output)

    def test_missing_and_partial_corpora_emit_no_manifest(self):
        self.assert_rejected("cases.json", write=False)
        self.cases.pop()
        self.assert_rejected("20")

    def test_exact_stable_ids_not_verdict_quotas_and_order_is_deterministic(self):
        self.cases.reverse()
        code, output = self.run_tool()
        self.assertEqual(code, 0)
        self.assertEqual(output["status"], "structural_only")
        cases = output["cases"]
        self.assertEqual([case["id"] for case in cases], [case["id"] for case in reversed(self.cases)])
        self.assertEqual(cases[0]["key"], self.cases[-1]["key"])
        self.cases[0]["id"] = " F1"
        self.assert_rejected("ID")
        self.cases[0]["id"] = "F1"
        self.assert_rejected("duplicate")

    def test_both_guard_rows_must_be_distinct_decided_source_records(self):
        key = self.cases[0]["key"]
        del key["10"]
        self.assert_rejected("10")
        key["10"] = {"verdict": "unresolved", "source": self.source("F1 key_10")}
        self.assert_rejected("verdict")
        key["10"]["verdict"] = "no_fit"
        key["10"]["source"] = key["5"]["source"]
        self.assert_rejected("distinct")
        key["10"]["source"] = self.cases[1]["key"]["10"]["source"]
        self.assert_rejected("distinct")

    def test_missing_or_escaping_source_and_duplicate_json_keys_are_refused(self):
        self.cases[0]["input_source"]["file"] = "missing.txt"
        self.assert_rejected("missing.txt")
        self.cases[0]["input_source"]["file"] = "../sheet.txt"
        self.assert_rejected("relative")
        self.assert_rejected("duplicate JSON", raw='{"version":1,"version":1,"cases":[]}')
        self.assert_rejected("2 MiB", raw=" " * (2 * 1024 * 1024 + 1))
        (self.root / "empty.txt").touch()
        self.cases[0]["input_source"]["file"] = "empty.txt"
        self.assert_rejected("nonempty")
        (self.root / "manifest-alias").symlink_to(self.path)
        self.cases[0]["input_source"]["file"] = "manifest-alias"
        self.assert_rejected("separate file")

    def test_hardlinked_key_alias_does_not_make_a_distinct_locator(self):
        key = self.cases[0]["key"]
        os.link(self.root / "sheet.txt", self.root / "sheet-alias.txt")
        key["10"]["source"] = {**key["5"]["source"], "file": "sheet-alias.txt"}
        self.assert_rejected("distinct")

    def test_hardlinked_manifest_cannot_be_a_source(self):
        self.cases[0]["input_source"]["file"] = "manifest-hardlink.json"
        self.path.touch()
        os.link(self.path, self.root / "manifest-hardlink.json")
        self.assert_rejected("separate file")

    def test_non_oracle_constraints_are_retained_not_flattened(self):
        case = self.cases[0]
        for name in case["constraints"]:
            case["constraints"][name] = self.source(f"F1 {name} record")
        code, output = self.run_tool()
        self.assertEqual(code, 0)
        self.assertEqual(output["cases"][0], case)
        case["oracle_v1"] = self.oracle_problem()
        self.assert_rejected("not represented")

    def oracle_problem(self):
        square = [[0, 0], [100000, 0], [100000, 100000], [0, 100000]]
        return {"version": 1, "grid_um": 1000, "grid_origin_um": [0, 0], "cloth": square, "blocked": [],
                "pieces": [{"id": "piece", "outline": square, "turns": [0]}], "piece_gap_um": 0, "joins": []}

    def test_optional_oracle_problem_is_validated_not_run_or_used_as_key(self):
        case = self.cases[0]
        case["oracle_v1"] = self.oracle_problem()
        code, output = self.run_tool()
        self.assertEqual(code, 0)
        self.assertEqual(output["cases"][0], case)
        case["oracle_v1"]["cloth"] = [[0, 0], [1, 1], [2, 2]]
        self.assert_rejected("polygon")
        case["oracle_v1"] = self.oracle_problem()
        case["oracle_v1"]["boundary_guard_um"] = 10000
        self.assert_rejected("boundary_guard_um")

    def test_join_key_requires_preserved_join_constraints(self):
        case = self.cases[0]
        case["key"]["5"]["verdict"] = "join"
        self.assert_rejected("joins")
        case["constraints"]["joins"] = self.source("F1 join rules")
        case["oracle_v1"] = self.oracle_problem()
        self.assert_rejected("joins")
        problem = case["oracle_v1"]
        piece = problem["pieces"][0]
        problem["joins"] = [{"id": "split", "replace": "piece", "halves": [dict(piece, id="left"),
                                                                             dict(piece, id="right")]}]
        self.assertEqual(self.run_tool()[0], 0)


if __name__ == "__main__":
    unittest.main()
