#!/usr/bin/env python3
"""Fail if a module depends on another module that the architecture does not allow.

The allowed arrows are the mermaid graph under "## Modules" in docs/architecture/01-system-architecture.md.
Test fixtures are exempt: the fakes may be used anywhere.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPEC = ROOT / "docs/architecture/01-system-architecture.md"


def allowed() -> dict[str, set[str]]:
    section = SPEC.read_text(encoding="utf-8").split("## Modules", 1)[1]
    graph = section.split("```mermaid", 1)[1].split("```", 1)[0]
    edges: dict[str, set[str]] = {}
    for source, targets in re.findall(r"^\s*(\w+)\s*-->\s*(.+)$", graph, re.MULTILINE):
        edges.setdefault(source, set()).update(t.strip() for t in targets.split("&"))
    return edges


def declared() -> dict[str, set[str]]:
    edges = {}
    for build in ROOT.glob("**/build.gradle.kts"):
        module = build.parent
        if module == ROOT or "build" in module.relative_to(ROOT).parts:
            continue
        text = re.sub(r"testFixtures\(project\([^)]*\)\)", "", build.read_text(encoding="utf-8"))
        edges[module.name] = {path.split(":")[-1] for path in re.findall(r'project\("(:[^"]+)"\)', text)}
    return edges


def main() -> int:
    spec, modules = allowed(), declared()
    if not spec or not modules:
        sys.exit("Found no module graph to check")
    bad = [(m, d) for m, deps in sorted(modules.items()) for d in sorted(deps - spec.get(m, set()))]
    for module, dependency in bad:
        print(f"FAIL {module} -> {dependency}: not an arrow in {SPEC.relative_to(ROOT)}")
    if not bad:
        print(f"{len(modules)} modules follow the architecture graph")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
