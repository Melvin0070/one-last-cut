#!/usr/bin/env bash
# Claude Code SessionStart hook: gives every later shell command a JDK and the Android SDK.
cd "$(dirname "$0")/.." || exit 0
. scripts/java-home.sh
if [ -n "${CLAUDE_ENV_FILE:-}" ]; then
  for var in JAVA_HOME ANDROID_HOME; do
    if [ -n "${!var:-}" ]; then
      printf 'export %s=%q\n' "$var" "${!var}" >> "$CLAUDE_ENV_FILE"
    fi
  done
fi
exit 0
