# Sourced, not run. Fills in JAVA_HOME and ANDROID_HOME from Android Studio's usual places when they are unset,
# so a fresh worktree builds without a local.properties.
if [ -z "${JAVA_HOME:-}" ]; then
  for jdk in \
    "/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
    "$HOME/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
    "/opt/android-studio/jbr" \
    "$HOME/android-studio/jbr" \
    "/c/Program Files/Android/Android Studio/jbr"; do
    if [ -d "$jdk" ]; then
      export JAVA_HOME="$jdk"
      break
    fi
  done
fi
if [ -z "${ANDROID_HOME:-}" ] && [ ! -f local.properties ]; then
  for sdk in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" "${LOCALAPPDATA:-/nonexistent}/Android/Sdk"; do
    if [ -d "$sdk" ]; then
      export ANDROID_HOME="$sdk"
      break
    fi
  done
fi
