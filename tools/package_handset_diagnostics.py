#!/usr/bin/env python3
"""Stage and verify the handset diagnostic pair from one CI checkout."""

import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET

from check_16kb import main as check_elf_alignment

APP = "com.onelastcut.app"
RUNNER = f"{APP}.DebugPreviewInstrumentation"
ANDROID = "{http://schemas.android.com/apk/res/android}"
OUTPUTS = Path("app/build/outputs/apk")
APK_PATHS = (
    OUTPUTS / "debug/app-debug.apk",
    OUTPUTS / "androidTest/debug/app-debug-androidTest.apk",
)
STAGING = Path("app/build/handset-diagnostics")


def command(*args: str | Path) -> str:
    return subprocess.check_output(args, text=True)


def check_manifest(analyzer: Path, apk: Path, *, test: bool) -> None:
    manifest = ET.fromstring(command(analyzer, "manifest", "print", apk))
    package = f"{APP}.test" if test else APP
    if manifest.get("package") != package:
        raise ValueError(f"{apk}: expected package {package}")
    if any(
        node.tag.startswith("uses-permission")
        and node.get(f"{ANDROID}name") == "android.permission.INTERNET"
        for node in manifest
    ):
        raise ValueError(f"{apk}: requests android.permission.INTERNET")
    application = manifest.find("application")
    if application is None or application.get(f"{ANDROID}debuggable") != "true":
        raise ValueError(f"{apk}: expected a debuggable application")
    instrumentation = manifest.findall("instrumentation")
    if test:
        if (
            len(instrumentation) != 1
            or instrumentation[0].get(f"{ANDROID}targetPackage") != APP
            or instrumentation[0].get(f"{ANDROID}name") != RUNNER
        ):
            raise ValueError(f"{apk}: expected runner {RUNNER} targeting {APP}")
    elif instrumentation:
        raise ValueError(f"{apk}: unexpected instrumentation in app APK")


def signer(apksigner: Path, apk: Path) -> str:
    output = command(apksigner, "verify", "--print-certs", apk)
    digests = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$", output, re.M)
    if len(digests) != 1:
        raise ValueError(f"{apk}: expected exactly one verified signer")
    return digests[0]


def provenance() -> dict:
    built = command("git", "rev-parse", "HEAD").strip()
    if built != os.environ["GITHUB_SHA"]:
        raise ValueError("Checkout HEAD does not match GITHUB_SHA")
    source = os.environ.get("PR_HEAD_SHA") or built
    if not re.fullmatch(r"[0-9a-f]{40}", source):
        raise ValueError("Expected a full source commit SHA")
    if os.environ["GITHUB_EVENT_NAME"] == "pull_request":
        # The parent IDs are in the raw commit even in CI's depth-one checkout.
        headers = command("git", "cat-file", "commit", "HEAD").split("\n\n", 1)[0]
        parents = [line.removeprefix("parent ") for line in headers.splitlines() if line.startswith("parent ")]
        if len(parents) != 2 or parents[1] != source:
            raise ValueError("Expected the exact PR head as the checkout's second parent")
    elif source != built:
        raise ValueError("Expected the source commit to match the checkout outside a PR")
    return {
        "schema_version": 1,
        "built_commit": built,
        "source_commit": source,
        "repository": os.environ["GITHUB_REPOSITORY"],
        "event": os.environ["GITHUB_EVENT_NAME"],
        "ref": os.environ["GITHUB_REF"],
        "run_id": os.environ["GITHUB_RUN_ID"],
        "run_attempt": os.environ["GITHUB_RUN_ATTEMPT"],
    }


def main() -> None:
    metadata = provenance()
    sdk = Path(os.environ["ANDROID_HOME"])
    build_tools = sdk / "build-tools/36.0.0"
    analyzer = sdk / "cmdline-tools/latest/bin/apkanalyzer"
    STAGING.mkdir(parents=True)
    apks = [Path(shutil.copyfile(path, STAGING / path.name)) for path in APK_PATHS]

    if check_elf_alignment([str(apk) for apk in apks]):
        raise ValueError("Native library alignment check failed")
    for index, apk in enumerate(apks):
        command(build_tools / "zipalign", "-c", "-P", "16", "4", apk)
        check_manifest(analyzer, apk, test=index == 1)
    app_signer, test_signer = (signer(build_tools / "apksigner", apk) for apk in apks)
    if app_signer != test_signer:
        raise ValueError("App and instrumentation APK signatures have different signers")

    sums = []
    for apk in apks:
        with apk.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        sums.append(f"{digest}  {apk.name}\n")
    (STAGING / "SHA256SUMS").write_text("".join(sums), encoding="utf-8")
    (STAGING / "provenance.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    print(f"Verified {STAGING} for source commit {metadata['source_commit']}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, KeyError, ValueError, ET.ParseError, subprocess.CalledProcessError) as exc:
        sys.exit(f"Handset diagnostics packaging failed: {exc}")
