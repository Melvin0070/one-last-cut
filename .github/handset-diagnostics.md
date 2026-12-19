# Handset diagnostics CI artifact

In the private repository, open **Actions → CI**, select the successful run for the intended commit, and download `handset-diagnostics-<run_id>-<run_attempt>` from its artifacts. For physical evidence against `main`, use a `push` run on `refs/heads/main`, not the pull request preview. Keep both APKs from the same download.

| File at the ZIP root | Meaning |
| --- | --- |
| `app-debug.apk` | Debug app (`com.onelastcut.app`) |
| `app-debug-androidTest.apk` | Instrumentation package (`com.onelastcut.app.test`) targeting the debug app |
| `SHA256SUMS` | SHA-256 checksums for both exact APKs. Run `sha256sum -c SHA256SUMS` from the extracted directory (macOS: `shasum -a 256 -c SHA256SUMS`). |
| `provenance.json` | Schema v1 records `built_commit` (full checkout SHA), `source_commit` (full PR head SHA, or the checkout SHA on `main`), `repository`, `event`, `ref`, `run_id`, and `run_attempt`. A PR run builds GitHub’s test merge commit, so its two commit fields differ. |

CI assembles the two APKs in one Gradle invocation and verifies 16 KB page alignment, packaged manifests (including no `INTERNET` permission), and matched verified signers on the exact staged files. These are ordinary debug signatures, not a shared signing identity across runs or with a local build. A device can reject an in-place update when the existing app has a different signer. CI packaging does not run instrumentation on a handset and is not evidence of physical validation. The separate `apk` artifact remains for normal build outputs.
