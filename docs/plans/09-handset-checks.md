# Handset evidence checklist

Use a dedicated arm64 Android test phone with USB debugging and a non-sensitive test scene. Do not use a phone that holds real order data: installing the debug apps can replace an existing debug app. Do not uninstall or clear data to resolve a signing conflict. An Android emulator, passing unit tests, and a successful APK installation do not count as handset evidence.

## Camera preview exit and pause (#34)

1. Open the successful **main** CI run for the commit being tested. Download and extract its `handset-diagnostics-*` artifact. It contains the two APKs, their checksums and the built commit. Do not use PR merge-preview artifacts. Confirm the CI artifact is present and the commit includes preview exit/pause instrumentation; older builds do not return structured samples.
2. Close other camera clients. Check the Android camera access switch, connect the phone over USB, and use `adb devices -l` to identify it. If checking a fresh permission prompt, do it in a **separate, uncounted invocation**. Use the two APKs from step 1, check `sha256sum -c SHA256SUMS` (or `shasum -a 256 -c SHA256SUMS` on macOS) in that directory, and install without clearing app data:

   ```sh
   adb -s HANDSET_SERIAL install -r app-debug.apk
   adb -s HANDSET_SERIAL install -r -t app-debug-androidTest.apk
   adb -s HANDSET_SERIAL shell am instrument -w -r -e olc_trigger exit \
     com.onelastcut.app.test/com.onelastcut.app.DebugPreviewInstrumentation
   ```

   Tap **Start preview**, deny permission, and confirm preview stays off. Tap **Start preview** again, grant permission, and confirm preview does not start automatically. Tap **Exit preview** to end this invocation. A denial can make the entire invocation inconclusive, so do not count its output as a latency trial.
3. Run the collector from the repository root with Python 3.9 or later:

   ```sh
   adb devices -l
   python3 tools/camera_handset.py \
     --artifact /path/to/extracted-handset-diagnostics \
     --commit EXACT_40_CHARACTER_MAIN_COMMIT \
     --serial HANDSET_SERIAL \
     --output camera-evidence.json
   ```

   If `adb` is not on `PATH`, add `--adb /path/to/android-sdk/platform-tools/adb`. Follow each trial prompt and explicitly start the preview. If permission has not yet been granted, grant it and press **Start preview** again. Do not stage a permission denial during a counted trial. Wait for **Camera OPEN** and a visibly updating preview. For an exit trial, tap **Exit preview** or use Back. For a pause trial, press **Home**, wait at least five seconds, then return via Recents, check that preview stayed stopped, and tap **Exit preview** to submit the result. Start a new preview only when the next trial begins.
4. Attach the resulting JSON to #34 and report the manual checks, software/firmware version if relevant, and any anomalies. The collector defaults to five exit and five pause trials and records every outcome, not the best trial. A valid sample above 200 ms fails the preview check. Missing, invalid or unsupported-camera results are inconclusive. Keep the original report when repeating a failed or incomplete run. The JSON records model/API and verified APK checksums, not the ADB serial, photos, or raw logs.

A passing preview report is **not full #34 acceptance**. It measures from observed lifecycle handling to receipt of CameraX `CLOSED` on a real phone. It does not directly timestamp driver release, test production capture, or prove the pending-still case. Leave #34 open until all required evidence and integration are reviewed. Lack of exact 1280 × 960 analysis support is an inconclusive device result, not permission to relax the configured size for acceptance.

## Marker print and table survey (#32, #33)

- Export the bundled A4 PDF from the app and print at **Actual size / 100%**, not Fit to page. Using a steel rule, record all six 100 mm bars separately. Reject any sheet outside ±0.5 mm and report any failed target-phone marker detections. Follow the [kit print and 20-still procedure](../../kit/README.md).
- Take the eleven required tape readings before submitting a survey. Record whether a deliberately wrong reading was refused, then record the corrected readings and the RMS. A real accepted anchor requires three audited stills from the same solved table; record how the rotations were obtained and that the stored survey can be reopened. Do not substitute a synthetic fixture for an anchor. If a build does not offer the audited capture and storage path, mark the integration check blocked rather than filing a pass.
- Post only measurements, build revision, and enough non-sensitive evidence to reproduce the check. Keep photos of people, real customer cloth, and device identifiers out of the issue.
