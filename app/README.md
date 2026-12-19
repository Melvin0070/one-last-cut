# Order run log (T-006 app slice)

In the skeleton walk, open an order by accepting consent, then tap **Order run log**. The screen reads the injected `RunLog.forOrder` stream in storage-provided order and independently excludes entries without the current order ID. It shows diagnostic summaries, not raw records, photos, order or capture IDs, or device identifiers. It has no export or network path.

An empty report before intake means no rows were recorded for that order. After **Next: photograph the cloth**, the walk records the actual return values from its canned capture and rectification calls, in that order. These are fixture diagnostics, not camera measurements or permission to cut. An unavailable report is different from an empty one: the viewer removes stale rows and offers a retry by closing and reopening the report.

The debug application injects one `:orders` Room run log per process into the all-fixture graph. Committed diagnostics can survive process death in app-private, disposable cache; non-debug builds and the default test graph keep them in memory. Skeleton order IDs do not resume after restart. Real-order diagnostic retention and deletion, real module writers, and JSONL export are not wired by this app slice.

## Debug CameraX exit diagnostic (T-403)

This is a non-exported, debug-only activity. It hosts the existing `CameraXSession` with the official CameraX Compose viewfinder. The adapter binds preview, analysis and still use cases, but this diagnostic discards analysis frames and never invokes the shutter. It does not measure cloth, show measurement gates, write frames or photos, or change the order walk. The debug manifest alone requests `CAMERA`.

### Run on a physical handset

On a dedicated arm64 test phone with USB debugging, leave the camera privacy switch on, close other camera clients and select the handset explicitly. Use a non-sensitive scene. Install a matched pair of APKs from the same checkout:

```sh
. scripts/java-home.sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
ADB="$ANDROID_HOME/platform-tools/adb"
"$ADB" devices -l
SERIAL=your_handset_serial
"$ADB" -s "$SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk
"$ADB" -s "$SERIAL" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$ADB" -s "$SERIAL" shell am instrument -w \
    com.onelastcut.app.test/com.onelastcut.app.DebugPreviewInstrumentation
```

In another terminal run `"$ANDROID_HOME/platform-tools/adb" -s "$SERIAL" logcat -v monotonic -s DebugCameraPreview:I '*:S'` with the same handset serial. The instrumentation runs in the target process, so no exported launcher or `adb am start` is needed. Its success code means the activity exited, not that the camera closed or met a threshold. Use a new instrumentation invocation for each sample and keep only that invocation's logs.

1. If permission is not yet granted, tap **Start preview**, deny once and verify no preview and no `camera_open`. Tap **Start preview** again and grant permission. Granting must not start preview. Tap **Start preview** explicitly again. If Android no longer prompts, grant it from the app's system permission settings and relaunch.
2. Wait for visibly updating preview and **Camera OPEN** (`camera_open`). Tap **Exit preview** or press system Back. Record `camera_closed: exit_to_closed_ns=…` only if emitted for that exit. The host records elapsed monotonic time from the exit handler, just before requesting teardown, to observing the first error-free `CameraState.CLOSED` for the same rear camera from the same process provider. It does not count initial `CLOSED`. No observed `OPEN`, a CameraX error, or no `CLOSED` within five seconds is inconclusive, not a zero or a pass.
3. Separately exercise **Home** while viewing preview. Verify the camera-use indicator goes out, bring the debug activity back from Recents, and confirm no preview restarts until another **Start preview** press. This is a pause/resume behavior check, not a timed sample. Repeat with permission denied and while leaving during startup to check that neither path yields a sample.

Record the commit, handset model, Android version, exit path, each captured sample (divide nanoseconds by 1,000,000 for milliseconds), and inconclusive runs. Compare the valid samples against the ticket's 200 ms target, not a single best run. This route measures CameraX callback observation, including delivery delay, not an independent platform/driver timestamp. It covers exit with active preview and no still pending, not pause-only latency or pending-still exit, and it does not close #34. Emulator smoke tests are not handset evidence.
