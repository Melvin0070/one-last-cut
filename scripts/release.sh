#!/usr/bin/env bash
# Builds the release APK and checks it before anyone shares it. Uploads nothing.
#   scripts/release.sh               signs with the team keystore named by OLC_KEYSTORE,
#                                    OLC_KEYSTORE_PASS, OLC_KEY_ALIAS (and OLC_KEY_PASS if it differs)
#   scripts/release.sh --debug-key   signs with ~/.android/debug.keystore, for a rehearsal only
# Writes build/release/one-last-cut-<version>-<commit>.apk and a report beside it.
set -euo pipefail
cd "$(dirname "$0")/.."
. scripts/java-home.sh

sdk=${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' local.properties 2>/dev/null)}
tools="$sdk/build-tools/36.0.0"
for tool in zipalign apksigner aapt2; do
  [ -x "$tools/$tool" ] || { echo "release: $tools/$tool not found" >&2; exit 1; }
done

if [ "${1:-}" = --debug-key ]; then
  keystore="$HOME/.android/debug.keystore"; storepass=android; alias=androiddebugkey; keypass=android
  signer="debug keystore (rehearsal only, not for submission)"
else
  : "${OLC_KEYSTORE:?set OLC_KEYSTORE, or pass --debug-key for a rehearsal}"
  : "${OLC_KEYSTORE_PASS:?set OLC_KEYSTORE_PASS}" "${OLC_KEY_ALIAS:?set OLC_KEY_ALIAS}"
  keystore=$OLC_KEYSTORE; storepass=$OLC_KEYSTORE_PASS; alias=$OLC_KEY_ALIAS; keypass=${OLC_KEY_PASS:-$OLC_KEYSTORE_PASS}
  signer="team keystore $(basename "$keystore")"
fi

if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
  echo "release: the working tree has changes; a shared APK must come from a commit" >&2
  exit 1
fi
commit=$(git rev-parse --short=9 HEAD)

./gradlew :app:clean :app:assembleRelease :app:checkReleaseOfflineManifest --console=plain -q

unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
version=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
out=build/release
mkdir -p "$out"
apk="$out/one-last-cut-$version-$commit.apk"
aligned="$out/aligned.tmp.apk"

# Align before signing: apksigner keeps the alignment, zipalign after signing would break the signature.
"$tools/zipalign" -f -P 16 4 "$unsigned" "$aligned"
"$tools/apksigner" sign --ks "$keystore" --ks-pass "pass:$storepass" --ks-key-alias "$alias" \
  --key-pass "pass:$keypass" --out "$apk" "$aligned"
rm -f "$aligned" "$apk.idsig"

# Every check runs on the exact file that gets shared.
"$tools/zipalign" -c -P 16 4 "$apk"
python3 tools/check_16kb.py "$apk"
"$tools/apksigner" verify "$apk"
permissions=$("$tools/aapt2" dump permissions "$apk")
if grep -q 'android.permission.INTERNET' <<<"$permissions"; then
  echo "release: $apk requests android.permission.INTERNET" >&2
  exit 1
fi
sha=$(shasum -a 256 "$apk" | cut -d' ' -f1)

report="$apk.txt"
{
  echo "One Last Cut release check"
  echo "file: $(basename "$apk")"
  echo "commit: $(git rev-parse HEAD)"
  echo "built: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "signed with: $signer"
  echo "sha256: $sha"
  echo "bytes: $(wc -c <"$apk" | tr -d ' ')"
  echo "zipalign -c -P 16 4: passed"
  echo "tools/check_16kb.py (ELF LOAD alignment): passed"
  echo "apksigner verify: passed"
  echo "android.permission.INTERNET: absent"
  echo "certificate:"
  "$tools/apksigner" verify --print-certs "$apk" | grep -E '^Signer #1 certificate (DN|SHA-256 digest)' | sed 's/^/  /'
  echo "permissions:"
  sed 's/^/  /' <<<"$permissions"
} >"$report"
cat "$report"
