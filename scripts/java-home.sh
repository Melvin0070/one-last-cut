# Sourced, not run. Uses Android Studio's JDK when JAVA_HOME is unset, as on a Mac with no separate Java.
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
