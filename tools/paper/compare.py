"""Compare supplied production verdict/proof summaries with separate paper keys; diagnostic only."""
import argparse
import json
import stat
from pathlib import Path

from shapely.errors import ShapelyError

from tools.oracle.oracle import array, fields, integer, unique_keys
from tools.paper.preflight import GUARDS, MAX_BYTES, file_identity, read_manifest


EXPECTED = {
    "FITS": ("fit", "SAFE_LAYOUT"),
    "FITS_WITH_JOIN": ("join", "SAFE_LAYOUT"),
    "NO_FIT": ("no_fit", "NONE_ANYWHERE"),
}


def check_guard(row, guard):
    actual = integer(row["basis_guard_um"])
    if actual != guard:
        raise ValueError(f"guard mismatch: requested {guard} µm, basis reports {actual} µm")


def compare_rows(cases, runs):
    """Match already preflighted keys against exact run coverage, without checking layout geometry."""
    keys = {}
    for case in cases:
        name = case["id"]
        if not isinstance(name, str) or not name:
            raise ValueError("hand case ID must be a nonempty string")
        for label, guard in GUARDS:
            pair = (name, guard)
            if pair in keys:
                raise ValueError(f"duplicate hand case: {name}")
            keys[pair] = case["key"][label]["verdict"]
    if not keys:
        raise ValueError("no hand keys")
    matched = {}
    for row in array(runs):
        fields(row, ("id", "guard_um", "basis_guard_um", "verdict", "proof"), ("intact",))
        name = row["id"]
        guard = integer(row["guard_um"])
        pair = (name, guard)
        if not isinstance(name, str) or pair not in keys:
            raise ValueError(f"unexpected case or guard: {pair!r}")
        if pair in matched:
            raise ValueError(f"duplicate run: {name} at {guard} µm")
        try:
            check_guard(row, guard)
            kind = row["verdict"]
            if not isinstance(kind, str) or kind not in EXPECTED:
                raise ValueError(f"not a decided production verdict: {kind!r}")
            verdict, proof = EXPECTED[kind]
            if row["proof"] != proof:
                raise ValueError(f"{kind} requires {proof}")
            if verdict != keys[pair]:
                raise ValueError(f"expected {keys[pair]}, got {verdict}")
            if kind == "FITS_WITH_JOIN":
                try:
                    intact = fields(row.get("intact"), ("verdict", "proof", "basis_guard_um"))
                    check_guard(intact, guard)
                    if intact["verdict"] != "NO_FIT" or intact["proof"] != "NONE_ANYWHERE":
                        raise ValueError("requires NO_FIT with NONE_ANYWHERE")
                except ValueError as exc:
                    raise ValueError(f"invalid intact result: {exc}") from exc
            elif "intact" in row:
                raise ValueError("intact summary is only expected for FITS_WITH_JOIN")
        except ValueError as exc:
            raise ValueError(f"{name} at {guard} µm: {exc}") from exc
        matched[pair] = row
    missing = [f"{name} at {guard} µm" for name, guard in keys if (name, guard) not in matched]
    if missing:
        raise ValueError("missing runs: " + ", ".join(missing))
    return [matched[pair] for pair in keys]


def compare(manifest: Path, solver_output: Path) -> dict:
    cases = read_manifest(manifest)["cases"]
    info = solver_output.stat()
    if not stat.S_ISREG(info.st_mode) or file_identity(info) == file_identity(manifest.stat()):
        raise ValueError("solver output must be a separate regular file")
    with solver_output.open("rb") as stream:
        raw = stream.read(MAX_BYTES + 1)
    if len(raw) > MAX_BYTES:
        raise ValueError("solver output exceeds 2 MiB")
    data = fields(json.loads(raw.decode("utf-8"), object_pairs_hook=unique_keys), ("version", "runs"))
    integer(data["version"], 1, 1)
    return {"status": "verdict_summaries_agree", "matches": compare_rows(cases, data["runs"])}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path, help="reviewed independent paper cases.json")
    parser.add_argument("solver_output", type=Path, help="separate production verdict/proof summaries")
    args = parser.parse_args()
    try:
        output = compare(args.manifest, args.solver_output)
    except (OSError, ValueError, ShapelyError, RecursionError, RuntimeError) as exc:
        print(json.dumps({"status": "unresolved", "reason": str(exc) or type(exc).__name__}))
        return 1
    print(json.dumps(output, sort_keys=True))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
