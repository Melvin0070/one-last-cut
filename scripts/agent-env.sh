#!/usr/bin/env bash
# Claude Code SessionStart hook: gives every later shell command a JDK.
cd "$(dirname "$0")/.." || exit 0
. scripts/java-home.sh
if [ -n "${CLAUDE_ENV_FILE:-}" ] && [ -n "${JAVA_HOME:-}" ]; then
  printf 'export JAVA_HOME=%q\n' "$JAVA_HOME" >> "$CLAUDE_ENV_FILE"
fi
exit 0
