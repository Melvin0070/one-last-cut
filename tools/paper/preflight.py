"""Validate paper-key intake structure without authenticating sources or running a solver."""
import argparse
import json
import os
import stat
from pathlib import Path, PurePosixPath

from shapely.errors import ShapelyError

from tools.oracle.oracle import array, fields, integer, parse_problem, unique_keys


CASE_IDS = tuple(f"{group}{n}" for group, count in (("F", 8), ("J", 6), ("N", 6)) for n in range(1, count + 1))
CONSTRAINTS = ("fold", "joins", "border", "repeat", "other")
NON_ORACLE_CONSTRAINTS = ("fold", "border", "repeat", "other")
GUARDS = (("5", 5000), ("10", 10000))
MAX_BYTES = 2 * 1024 * 1024


def file_identity(info):
    return info.st_dev, info.st_ino


def source(value, manifest, manifest_id):
    ref = fields(value, ("file", "locator"))
    name, locator = ref["file"], ref["locator"]
    if not isinstance(locator, str) or not locator.strip() or locator != locator.strip():
        raise ValueError("source requires a nonblank, trimmed locator")
    if not isinstance(name, str) or "\\" in name or "\x00" in name:
        raise ValueError("source file must be a canonical relative path")
    relative = PurePosixPath(name)
    if relative.is_absolute() or name in ("", ".") or ".." in relative.parts or name != relative.as_posix():
        raise ValueError("source file must be a canonical relative path")
    path = (manifest.parent / name).resolve(strict=True)
    if not path.is_relative_to(manifest.parent):
        raise ValueError(f"source {name!r} must be a separate file within the manifest directory")
    info = path.stat()
    identity = file_identity(info)
    if identity == manifest_id:
        raise ValueError(f"source {name!r} must be a separate file within the manifest directory")
    if not stat.S_ISREG(info.st_mode) or info.st_size == 0:
        raise ValueError(f"source {name!r} must be a nonempty regular file")
    return identity, locator


def check_case(case, manifest, manifest_id, key_refs):
    fields(case, ("id", "input_source", "key", "constraints", "oracle_v1"))
    source(case["input_source"], manifest, manifest_id)
    keys = fields(case["key"], tuple(guard for guard, _ in GUARDS))
    for guard, _ in GUARDS:
        entry = fields(keys[guard], ("verdict", "source"))
        if entry["verdict"] not in ("fit", "join", "no_fit"):
            raise ValueError(f"guard {guard} needs a decided hand verdict (fit, join, no_fit)")
        ref = source(entry["source"], manifest, manifest_id)
        if ref in key_refs:
            raise ValueError("case/guard hand verdicts need distinct source locators")
        key_refs.add(ref)

    constraints = fields(case["constraints"], CONSTRAINTS)
    for ref in constraints.values():
        if ref is not None:
            source(ref, manifest, manifest_id)
    has_joins = constraints["joins"] is not None
    if not has_joins and any(entry["verdict"] == "join" for entry in keys.values()):
        raise ValueError("a join hand verdict requires source rules for joins")

    problem = case["oracle_v1"]
    if problem is not None:
        if any(constraints[name] is not None for name in NON_ORACLE_CONSTRAINTS):
            raise ValueError("active constraints not represented by oracle v1")
        if isinstance(problem, dict) and "boundary_guard_um" in problem:
            raise ValueError("oracle_v1 must omit boundary_guard_um; the two guard keys supply it")
        # Explicit inputs prevent an omitted setting from silently taking an oracle default.
        fields(problem, ("version", "grid_um", "grid_origin_um", "cloth", "blocked", "pieces", "piece_gap_um", "joins"))
        parsed = parse_problem(problem)
        if bool(parsed.joins) != has_joins:
            raise ValueError("oracle v1 joins must agree with the declared presence of allowed joins")


def read_manifest(manifest):
    manifest = manifest.resolve(strict=True)
    if not manifest.is_file():
        raise ValueError(f"{manifest} is not a regular file")
    with manifest.open("rb") as stream:
        manifest_id = file_identity(os.fstat(stream.fileno()))
        raw = stream.read(MAX_BYTES + 1)
    if len(raw) > MAX_BYTES:
        raise ValueError("manifest exceeds 2 MiB")
    data = fields(json.loads(raw.decode("utf-8"), object_pairs_hook=unique_keys), ("version", "cases"))
    integer(data["version"], 1, 1)
    records = array(data["cases"])
    if len(records) != len(CASE_IDS):
        raise ValueError(f"expected exactly 20 paper cases, got {len(records)}")
    by_id = {}
    key_refs = set()
    for case in records:
        name = case.get("id") if isinstance(case, dict) else None
        if name not in CASE_IDS:
            raise ValueError(f"invalid paper case ID: {name!r}")
        if name in by_id:
            raise ValueError(f"duplicate paper case ID: {name}")
        try:
            check_case(case, manifest, manifest_id, key_refs)
        except (OSError, ValueError, ShapelyError) as exc:
            raise ValueError(f"{name}: {exc}") from exc
        by_id[name] = case
    return {"status": "structural_only", "version": 1, "cases": [by_id[name] for name in CASE_IDS]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    args = parser.parse_args()
    try:
        output = read_manifest(args.manifest)
        status = 0
    except (OSError, ValueError, ShapelyError, RecursionError, RuntimeError) as exc:
        output = {"status": "unresolved", "reason": str(exc) or type(exc).__name__}
        status = 1
    print(json.dumps(output, sort_keys=True))
    return status


if __name__ == "__main__":
    raise SystemExit(main())
