#!/usr/bin/env bash
# The check to pass before saying a change is done. CI runs the same checks plus the release build.
#   scripts/verify.sh          skips when nothing changed since the last pass
#   scripts/verify.sh --force  always runs
set -euo pipefail
cd "$(dirname "$0")/.."
. scripts/java-home.sh

stamp=build/verify.stamp
base=$(git rev-parse --verify -q origin/main || echo none)

# Prose cannot break the build, except the two documents the checks read.
changed=$({
  [ "$base" = none ] && git ls-files || git diff --name-only "$base"
  git ls-files --others --exclude-standard
} | sort -u | grep -vE '^(docs/|\.claude/|[^/]*\.md$)|/README\.md$' || true)
for spec in THIRD_PARTY.md docs/architecture/01-system-architecture.md; do
  if [ "$base" != none ] && ! git diff --quiet "$base" -- "$spec"; then
    changed+=$'\n'"$spec"
  fi
done

fingerprint=$(printf '%s\n' "$base" "$changed" | while IFS= read -r file; do
  printf '%s ' "$file"
  if [ -f "$file" ]; then git hash-object "$file"; else echo absent; fi
done | git hash-object --stdin)

if [ "${1:-}" != --force ]; then
  [ -z "$changed" ] && exit 0
  [ "$(cat "$stamp" 2>/dev/null)" = "$fingerprint" ] && exit 0
fi

python3 tools/check_module_graph.py
python3 -m unittest discover -s kit -p test_pdf_geometry.py -v
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s vision/reading/tools -p 'test_*.py' -v
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest tools.models.test_abi tools.models.test_fixture
./gradlew check --console=plain -q
mkdir -p build
echo "$fingerprint" > "$stamp"
echo "verify: passed"
