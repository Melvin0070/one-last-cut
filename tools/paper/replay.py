"""Run finite-grid oracle diagnostics without grading or replacing the paper hand key."""
import argparse
import json
from dataclasses import asdict
from pathlib import Path

from shapely.errors import ShapelyError

from tools.oracle.oracle import Verdict, decide, integer
from tools.paper.preflight import GUARDS, NON_ORACLE_CONSTRAINTS, read_manifest


PROOF = {
    Verdict.FITS_INTACT: "layout_witness",
    Verdict.FITS_JOIN: "layout_witness",
    Verdict.NO_FIT_ON_GRID: "none_on_grid",
    Verdict.UNRESOLVED: "incomplete",
}
COMPLETE = "oracle_diagnostics_complete"
INCOMPLETE = "oracle_diagnostics_incomplete"
DEFAULT_MAX_CHECKS = 100_000


def replay(manifest: Path, *, max_checks: int = DEFAULT_MAX_CHECKS) -> dict:
    integer(max_checks, 0)
    cases = read_manifest(manifest)["cases"]
    runs = []
    complete = True
    interrupted = False
    for case in cases:
        problem = case["oracle_v1"]
        constraints = case["constraints"]
        unsupported = any(constraints[name] is not None for name in NON_ORACLE_CONSTRAINTS)
        for guard_key, guard_um in GUARDS:
            row = {"id": case["id"], "guard_um": guard_um, "hand_key": case["key"][guard_key], "oracle": None}
            runs.append(row)
            if problem is None:
                row["not_run"] = "unsupported_constraints" if unsupported else "not_transcribed"
                complete = False
                continue
            if interrupted:
                row["not_run"] = "interrupted"
                continue
            row["lattice"] = {name: problem[name] for name in ("grid_um", "grid_origin_um")}
            row["piece_gap_um"] = problem["piece_gap_um"]
            result = decide({**problem, "boundary_guard_um": guard_um}, max_checks=max_checks)
            oracle = asdict(result)
            oracle["verdict"] = result.verdict.value
            oracle["placements"] = list(oracle["placements"])
            oracle["proof"] = PROOF[result.verdict]
            if result.verdict == Verdict.FITS_JOIN:
                # A positive join witness does not prove an intact layout impossible between anchors.
                oracle["intact_search"] = "none_on_grid"
            elif result.verdict == Verdict.UNRESOLVED:
                complete = False
                interrupted = result.reason == "KeyboardInterrupt"
            row["oracle"] = oracle
    return {"version": 1, "status": COMPLETE if complete else INCOMPLETE, "runs": runs}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("--max-checks", type=int, default=DEFAULT_MAX_CHECKS,
                        help="maximum candidates per guard, including joins (default: %(default)s)")
    args = parser.parse_args()
    try:
        output = replay(args.manifest, max_checks=args.max_checks)
    except (OSError, ValueError, ShapelyError, RecursionError, RuntimeError, KeyboardInterrupt) as exc:
        output = {"status": "unresolved", "reason": str(exc) or type(exc).__name__}
    print(json.dumps(output, sort_keys=True))
    return 0 if output["status"] == COMPLETE else 1


if __name__ == "__main__":
    raise SystemExit(main())
