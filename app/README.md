# Must-story navigation rehearsal (T-701)

Launcher opens Home. **New demo order** walks S06–S16; **Settings → Language / भाषा → English preview** walks setup S01–S04. Settings also reaches S21 Run log and S22 Phone check. Order screens reach S18 Timeline. S17 Cut verification and S19 Yardage are Should stories and are not added here.

Screens are explicitly labelled fake placeholders, not completed story implementations. No camera, measurements, geometry preview, card, export, record chain, voice or cutting distances are produced. Demo notice gates intake; front and back rehearsal gates demo response; proposal cards stay locked; changed plans clear demo approval. Back stays within current stage or returns Home without undoing progress; Resume restores process-local step. Rotation preserves ViewModel state; process death does not. Hindi localisation and real order persistence remain separate work. These screens do not create domain approvals or touch real customer records. Existing `WalkViewModel` fixture integration remains unchanged.

`MustStoryNavigationTest` uses Robolectric to traverse every Must-story screen from Home through the same offered actions rendered by `StoryScreen`, and checks notice, approval, proposal, changed-plan, Back and Resume boundaries. The route table and strings describe future integrations honestly; they do not claim those integrations ran.

## Public synthetic solver demo

Launch One Last Cut, choose **Try practice cloth → Start sample solver**, acknowledge **Demo consent**, and select **Run layout solver**. The same two 550 × 550 mm panels are tried on 1300 × 650 mm and 600 × 650 mm cloth. The wide sample has room for two panels with the stated guard and gap. The narrow sample has less total area than the two panels, regardless of the grid. These are independent expectations, not the source of the displayed verdicts.

The result rows show what the bundled solver actually returned. Only a verified FIT enables a separate **Demo approval rehearsal**. NO FIT, TOO TIGHT and NOT DECIDED do not offer approval. Neither demo response can produce a cutting action, a customer record or a card. No camera, AI, network or disk-backed demo evidence is involved. The table marker kit is available through **Settings → Save marker PDF** and the setup Kit screen.

## Internal skeleton order run log (T-006 app slice)

In the skeleton walk, open an order by accepting consent, then tap **Order run log**. The screen reads the injected `RunLog.forOrder` stream in storage-provided order and independently excludes entries without the current order ID. It shows diagnostic summaries, not raw records, photos, order or capture IDs, or device identifiers. It has no export or network path.

An empty report before intake means no rows were recorded for that order. After **Next: photograph the cloth**, the walk records the actual return values from its canned capture and rectification calls, in that order. These are fixture diagnostics, not camera measurements or permission to cut. An unavailable report is different from an empty one: the viewer removes stale rows and offers a retry by closing and reopening the report.

The debug application injects one `:orders` Room run log per process into the all-fixture graph. Committed diagnostics can survive process death in app-private, disposable cache; non-debug builds and the default test graph keep them in memory. Skeleton order IDs do not resume after restart. The studio has its own run log for real orders, deleted with each order; see `StudioStore`. JSONL export is not wired.

`FlatSolveRunLog` is an app-side caller for the bundled, single-threaded `BitLayoutSolver`. It runs the exact prepared flat problem, returns the solver's verdict unchanged, and enqueues one `SOLVE` row for a completed call, including `UNRESOLVED`. It takes the order and variant from the caller and leaves the capture ID unset unless the caller supplies the actual source capture. It does not log polygons, layouts or refusal text. A solve cancelled before reporting does not publish a verdict. The app test runs the real solver and reads the current-order viewer after reopening the same Room file. It uses authored geometry and disposable order IDs only.

The internal canned fixture walk is not reachable from the launcher and does not use this caller. The public synthetic demo uses it with a fresh in-memory log and no capture ID. Before a live flow can use it, that flow must supply active-order context, a supported prepared problem and a run log tied to the order's deletion lifecycle. This proves one concrete producer to the viewer, not the two-module acceptance check for #6.

### Binding capture and solve to a real order (remaining T-006 work)

Bind at the app's real intake and solve call sites, not at the viewer and not by swapping components into `OrderWalk`. The active order must come from the real `OrderStore` after consent, and the app must inject the same lifecycle-managed `RunLog` into both producer call sites and the viewer. Before enabling durable logging for real orders, order deletion must stop new diagnostics for that order and remove its committed rows without letting queued writes recreate them. `DurableRunLog.delete` queues the deletion behind earlier writes; the studio uses it (decision 0026).

1. **Real intake:** around the gated `CaptureController.capture()` call, assign an order-local attempt number at invocation and record the returned result once, before retrying or advancing. For a `Still`, record `meta.gatesAtShutter` and `meta.captureId`, not a later emission from `gates`. For a `Refused`, preserve the returned refusal; it has no shutter snapshot or capture ID. Use unavailable readings (empty, `ready = false`) and no capture ID, never the latest preview gates. Leave `autoShutterMs` unset until the producer measures it. Rethrow coroutine cancellation rather than translating it into a refusal. Leave camera start/stop, lifecycle and refusal decisions with their current owners.
2. **Real solve:** only after the accepted input is rectified, read and prepared as a supported flat `Problem`, call `FlatSolveRunLog.decide` at the actual solver attempt boundary. Pass the active order, actual variant and capture ID from that same preparation, not from whatever photo the UI last showed. Return the verdict unchanged, including `Unresolved`. Do not treat a log row as approval or a reason to proceed after any upstream refusal. For a sequential intake and solve, both calls enqueue on the same writer in completion order, independent of wall-clock timestamps.
3. **Acceptance:** drive the real intake module and real solver through those call sites against one disposable order. Wait for committed rows, close the writer, reopen the same database, then read the existing viewer for that order. Assert `CAPTURE_GATE` before `SOLVE` even with descending timestamps, verify the shared capture provenance in storage and isolate an unrelated order. Exercise a real intake refusal separately and assert no solve is issued for it. A mock transport test can exercise adapter behavior but is not real capture evidence.

The CameraX preview diagnostic does not shutter and `CameraXSession` is transport, not a gated `CaptureController` (#34, #35). Camera `Ready` is not a passed measurement gate. The still-corner audit is internal, not a `Rectifier` that emits a metric plan (#37, #38), and the app has no live preparation path from captured cloth to the solver. The synthetic solver demo cannot serve as that path. None of this design requires changing shared log entries or the viewer.

## Debug CameraX preview stop diagnostic (T-403)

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
```

Follow the [handset checklist](../docs/plans/09-handset-checks.md) for evidence collection. For a direct, same-process manual run, launch the non-exported activity through instrumentation. Use a fresh invocation for each measurement:

```sh
MODE=exit # or pause
"$ADB" -s "$SERIAL" shell am instrument -w -r -e olc_trigger "$MODE" \
    com.onelastcut.app.test/com.onelastcut.app.DebugPreviewInstrumentation
```

1. **Uncounted permission preflight:** If permission is not granted, run the diagnostic separately. Tap **Start preview**, deny once, and confirm that no preview starts. Request again and grant permission (or grant it in system settings if there is no prompt). Confirm that granting does not start the preview. Exit the preflight and launch a fresh invocation before collecting any sample.
2. **Exit or Back (`exit`):** Tap **Start preview**. Wait for both visibly updating preview and **Camera OPEN**. Tap **Exit preview** or press system Back.
3. **Home pause (`pause`):** Tap **Start preview**. Wait for both visibly updating preview and **Camera OPEN**. Press the real system Home button or gesture. Return through Recents after the camera-use indicator goes out, verify the preview does not restart, and tap **Exit preview** or press Back to finish the invocation. The app uses Android's `onUserLeaveHint` to distinguish user-initiated pauses. It does not independently verify which physical button or gesture was used.

The instrumentation returns one structured result per invocation. Use `olc_elapsed_ns` only with `olc_sample_status=sample`, the selected `olc_trigger`, and `olc_workload=preview`. An `inconclusive` result has an `olc_reason` instead of a duration. Once recorded, the first outcome cannot be replaced by a subsequent run or cleanup exit. Instrumentation success alone does not mean the camera closed or met a threshold.

Elapsed time starts at the Exit/Back handler or the activity's pre-pause callback, before CameraX teardown, and ends when the same run observes error-free `CameraState.CLOSED`. Initial `CLOSED`, shutdown without a ready and open preview, and timeouts are not samples. This measures CameraX callback observation, not an independent platform or driver timestamp. It does not cover pending stills, close #34, or turn emulator smoke tests into handset evidence.
