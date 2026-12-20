"""Regenerate the golden scenes under testdata/scenes. Never edit their outputs by hand."""

import argparse
import json
from pathlib import Path
import shutil
import subprocess
import sys

import cv2
import numpy as np

ROOT = Path(__file__).resolve().parents[2]
GOLDEN = ROOT / "testdata" / "scenes"
# name -> generator options. Clean isolates geometry; default adds the generator's blur and glare.
SCENES = {
    "clean-seed12": ["--seed", "12", "--blur", "0", "--glare", "0"],
    "default-seed12": ["--seed", "12"],
    "classic-clean-seed12": ["--seed", "12", "--blur", "0", "--glare", "0", "--layout", "classic"],
    "classic-default-seed12": ["--seed", "12", "--layout", "classic"],
}


def detect(png: Path):
    """Desktop OpenCV detection with the still detector's AprilTag refinement settings."""
    gray = cv2.imread(str(png), cv2.IMREAD_GRAYSCALE)
    params = cv2.aruco.DetectorParameters()
    params.cornerRefinementMethod = cv2.aruco.CORNER_REFINE_APRILTAG
    params.cornerRefinementMaxIterations = 30
    params.cornerRefinementMinAccuracy = 0.1
    params.aprilTagQuadDecimate = 0
    dictionary = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_APRILTAG_36h11)
    corners, ids, _ = cv2.aruco.ArucoDetector(dictionary, params).detectMarkers(gray)
    if ids is None:
        sys.exit(f"no tags detected in {png}")
    tags = sorted(
        ({"id": int(i), "corners_px": np.asarray(c, dtype=float).reshape(4, 2).tolist()} for i, c in zip(ids.ravel(), corners)),
        key=lambda t: t["id"],
    )
    return {
        "schema_version": 1,
        "detector": f"opencv-python {cv2.__version__} ArucoDetector DICT_APRILTAG_36h11 CORNER_REFINE_APRILTAG",
        "corner_order": "OpenCV native: decoded top-left first, clockwise in the y-down image",
        "tags": tags,
    }


# Bytes are only reproducible on the same platform and wheels (see README), so CI on another OS
# compares geometry exactly and pixels or detected corners within small codec and float tolerances.
MAX_PIXEL_DIFF = 2
MAX_CORNER_DIFF_PX = 0.05


def differences(fresh: Path, golden: Path):
    problems = []
    if (fresh / "truth.json").read_bytes() != (golden / "truth.json").read_bytes():
        problems.append("truth.json")
    a = cv2.imread(str(fresh / "scene.png")).astype(int)
    b = cv2.imread(str(golden / "scene.png")).astype(int)
    if a.shape != b.shape or np.abs(a - b).max() > MAX_PIXEL_DIFF:
        problems.append("scene.png pixels")
    fa = json.loads((fresh / "detections.json").read_text(encoding="utf-8"))["tags"]
    fb = json.loads((golden / "detections.json").read_text(encoding="utf-8"))["tags"]
    if [t["id"] for t in fa] != [t["id"] for t in fb] or any(
        np.abs(np.array(x["corners_px"]) - np.array(y["corners_px"])).max() > MAX_CORNER_DIFF_PX for x, y in zip(fa, fb)
    ):
        problems.append("detections.json corners")
    return problems


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="fail if regenerated files differ from the checked-in ones")
    args = parser.parse_args()
    for name, options in SCENES.items():
        target = GOLDEN / name
        staging = GOLDEN / f".{name}.tmp"
        shutil.rmtree(staging, ignore_errors=True)
        subprocess.run([sys.executable, str(Path(__file__).with_name("generate.py")), str(staging), *options], check=True)
        (staging / "detections.json").write_text(
            json.dumps(detect(staging / "scene.png"), indent=2, allow_nan=False) + "\n", encoding="utf-8"
        )
        if args.check:
            problems = differences(staging, target)
            shutil.rmtree(staging)
            if problems:
                sys.exit(f"{name} differs from the golden files: {'; '.join(problems)}")
            print(f"{name} matches")
            continue
        shutil.rmtree(target, ignore_errors=True)
        staging.rename(target)
        print(f"wrote {target.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
