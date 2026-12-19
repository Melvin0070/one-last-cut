"""Synthetic structural checks only. These labels are not P6 evidence or solver runs."""
import json
import subprocess
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

from tools.paper.compare import compare, compare_rows


class PaperComparisonTest(unittest.TestCase):
    def setUp(self):
        self.cases = [{"id": "synthetic", "key": {"5": {"verdict": "join"}, "10": {"verdict": "no_fit"}}}]
        self.rows = [
            {"id": "synthetic", "guard_um": 10000,
             "basis_guard_um": 10000, "verdict": "NO_FIT", "proof": "NONE_ANYWHERE"},
            {"id": "synthetic", "guard_um": 5000, "basis_guard_um": 5000,
             "verdict": "FITS_WITH_JOIN", "proof": "SAFE_LAYOUT",
             "intact": {"verdict": "NO_FIT", "proof": "NONE_ANYWHERE", "basis_guard_um": 5000}},
        ]

    def test_matches_in_key_order_regardless_of_run_order(self):
        result = compare_rows(self.cases, self.rows)
        self.assertEqual([row["guard_um"] for row in result], [5000, 10000])
        self.cases[0]["key"]["5"]["verdict"] = "fit"
        with self.assertRaisesRegex(ValueError, "expected fit"):
            compare_rows(self.cases, self.rows)
        self.rows[1].pop("intact")
        self.rows[1]["verdict"] = "FITS"
        self.assertEqual(len(compare_rows(self.cases, self.rows)), 2)

    def test_requires_exact_nonempty_coverage(self):
        for cases, runs, reason in (
            (self.cases, [], "missing"),
            (self.cases, self.rows[:1], "missing.*5000"),
            (self.cases, [self.rows[0], *self.rows], "duplicate"),
            (self.cases, [{**self.rows[0], "id": "unknown"}, self.rows[1]], "unexpected"),
            ([], [], "no hand keys"),
        ):
            with self.subTest(reason=reason), self.assertRaisesRegex(ValueError, reason):
                compare_rows(cases, runs)

    def test_rejects_duplicate_hand_cases_before_matching(self):
        conflicting = {"id": "synthetic", "key": {"5": {"verdict": "fit"}, "10": {"verdict": "fit"}}}
        for cases in ([conflicting, *self.cases], [*self.cases, conflicting]):
            with self.assertRaisesRegex(ValueError, "duplicate hand case"):
                compare_rows(cases, self.rows)

    def test_rejects_wrong_guard_and_unresolved_or_lattice_only_output(self):
        for overrides, reason in (
            ({"guard_um": 5000}, "guard mismatch"),
            ({"guard_um": 10000.0}, "integer"),
            ({"basis_guard_um": 5000}, "guard mismatch"),
            ({"verdict": "UNRESOLVED", "proof": "INCOMPLETE"}, "not a decided"),
            ({"verdict": "REFUSED"}, "not a decided"),
            ({"verdict": "TIGHT", "proof": "NONE_ON_GRID"}, "not a decided"),
            ({"proof": "NONE_ON_GRID"}, "requires NONE_ANYWHERE"),
        ):
            with self.subTest(overrides=overrides), self.assertRaisesRegex(ValueError, reason):
                compare_rows(self.cases, [{**self.rows[0], **overrides}, self.rows[1]])

    def test_join_requires_separate_same_guard_intact_proof(self):
        for intact in (None, {"verdict": "NO_FIT", "proof": "NONE_ANYWHERE", "basis_guard_um": 10000},
                       {"verdict": "TIGHT", "proof": "NONE_ON_GRID", "basis_guard_um": 5000}):
            with self.subTest(intact=intact), self.assertRaisesRegex(ValueError, "intact"):
                compare_rows(self.cases, [self.rows[0], {**self.rows[1], "intact": intact}])

    def test_cli_missing_or_partial_canonical_key_is_not_success(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            runs = root / "runs.json"
            runs.write_text(json.dumps({"version": 1, "runs": self.rows}), encoding="utf-8")
            manifest = root / "cases.json"
            for exists in (False, True):
                if exists:
                    manifest.write_text(json.dumps({"version": 1, "cases": self.cases}), encoding="utf-8")
                result = subprocess.run([sys.executable, "-m", "tools.paper.compare", str(manifest), str(runs)],
                                        capture_output=True, text=True, check=False, timeout=10)
                self.assertNotEqual(result.returncode, 0)
                output = json.loads(result.stdout)
                self.assertEqual(output["status"], "unresolved")
                self.assertNotIn("matches", output)

    def test_separate_summary_file_and_strict_json(self):
        # Stub only manifest admission here so the file adapter can be tested without a mock corpus.
        with TemporaryDirectory() as directory, patch("tools.paper.compare.read_manifest") as preflight:
            preflight.return_value = {"cases": self.cases}
            manifest, runs = (Path(directory) / name for name in ("cases.json", "runs.json"))
            manifest.touch()
            runs.write_text(json.dumps({"version": 1, "runs": self.rows}), encoding="utf-8")
            self.assertEqual(compare(manifest, runs)["status"], "verdict_summaries_agree")
            preflight.assert_called_once_with(manifest)
            with self.assertRaisesRegex(ValueError, "separate regular file"):
                compare(manifest, manifest)
            runs.write_text('{"version": 1, "version": 1, "runs": []}', encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "duplicate JSON"):
                compare(manifest, runs)
