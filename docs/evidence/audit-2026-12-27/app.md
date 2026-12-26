# App layer audit: app/, orders/, speech/, build, CI, unmerged studio branches

Base: `main` at d59b147, `feat/handset-flow` at 3ea57c9. Read-only. No Gradle was run by me and nothing ran on a device or emulator.
Evidence types: **read** = code path read; **ran** = I executed it; **unverified** = inference.
Paths are relative to the repo root. `A/` = `app/src/main/kotlin/com/onelastcut/app/`. `H:` = the olc-handset worktree, same relative path.

## Verdict in one paragraph

`main` holds one real, thin product (the "tailor studio") and about 3,700 lines of unreachable app code beside it. The studio is honest and never draws a layout it has not re-verified, but it bypasses most of the repo: no order store, hash chain, run log, AI reader, OpenCV rectifier, option planner, guidance builder, stale check or cut verifier. The biggest demo problem is marking: every polygon vertex is one tap, and a size M blouse has **348** of them, in decimal millimetres. `feat/handset-flow` fixes much of the rest and should be merged first. Keep the design system, order entry, TicketFiles and LivePlanning ideas and the `orders` store. Rewrite marking and capture screens. Rewire the studio onto the domain contracts. Delete the dead flows.

---

## 1. The real journey on main

`MainActivity` is the only activity (`app/src/main/AndroidManifest.xml:21-28`). It shows `LiveStudio`, or a sample walkthrough when `demo` is true (`A/MainActivity.kt:84-109`).

### Flow A: tailor studio. This is the product.

State: `LiveTicket.step` in `A/LiveOrders.kt:25-34`. UI: `A/LiveStudio.kt`.

| # | Screen | What runs | Real? |
|---|---|---|---|
| 1 | "Your orders" landing | `StudioLanding` (`A/Studio.kt:122`), JSON files listed by `TicketFiles.list` | Real, but not the Room store |
| 2 | New order + consent tick (`A/LiveStudio.kt:307-325`) | `create(name)` only | Consent is **not recorded**: `LiveTicket` has no consent field on main |
| 3 | Photo | CameraX still through `CameraXSession` (`A/OrderCamera.kt:56-88`); analysis is `{}` | Real camera, no capture gates |
| 4 | Cloth | `ClothScanner.read` (`A/ClothScan.kt:42`): app-local tag reader `KitCorners`, `android.graphics.Matrix` homography, `ClassicMatSegmenter` | Real classic CV, only for a plain rectangle with a surveyed marker table. Otherwise typed mm |
| 5 | Sizes | `OrderEntryForm` + real template validation (`A/OrderEntry.kt:82-125`) | Real |
| 6 | Layouts | `LivePlanning.solve`: real `TemplateDrafter`, real `BitLayoutSolver`, own re-verification (`A/LivePlanning.kt:67-140`) | Real, two options at most |
| 7 | Customer review | sets `approved = currentTimeMillis()` (`A/LiveOrders.kt:61-68`) | Local JSON. Not chained, not signed |
| 8 | Before marking | checkbox | Real gate |
| 9 | Mark | one outline vertex per tap (`A/LiveStudio.kt:365-393`) | Real geometry. **No speech on main** |
| 10 | Done | text only | No cut record, re-check or card |

### Flow B: "Video demo"

`SyntheticSampleViewModel` + `SampleScreen`. Real drafter and `planFlatFirstFold` on four invented cloth/sleeve cases (`A/SyntheticSample.kt`). Approval is a rehearsal. The marking screen speaks through system TTS, but its distances are hard-coded placeholders unrelated to the layout shown (`A/MarkingGuidance.kt:134-175`, labelled as such in code). This is the only use of `AppGraph` reachable from the launcher (`A/MainActivity.kt:105`, speaker).

### Flow C: OrderWalk and story/practice screens. Dead.

`OrderWalk` drives the full 17-event contract (`A/OrderWalk.kt:84-177`), but with `FakeCaptureController`, `FakeRectifier`, canned survey, `FakePreviewRenderer`, `FakeOrderStore` and bundled cloth (`A/AppGraph.kt:40-70`). Nothing launches it.

Unreachable from the launcher (read: usage search over `app/src/main`): BitmapPreviewRenderer, ClothPreview, FirstRunViewModel, KitChecklist, MarkerKitScreen, MarkerKitViewModel, OptionBoardPresenter, OptionBoardScreen, OptionsRoutes, OptionsViewModel, OrderRunLog, OrderWalk, OrdersTimeline, OrdersTimelineScreen, PhoneProbe (except `soc`), PracticeViewModel, PrivateStillSaver, ProbeScreen, RecheckFlow, RunLogScreen, StoryNavigationViewModel, SurveyStorageAdapter, WalkViewModel. That is 3,701 of 7,885 main lines (47%). handset-flow makes ProbeScreen reachable and reuses `OptionBoardPresenter.tone`.

Worth salvaging before deletion: `OptionBoardPresenter` (five-verdict language and basis line), `BitmapPreviewRenderer`, `RecheckFlow`, `OrdersTimeline`, `RunLogScreen`, and `OrderWalk` as the reference for event order.

---

## 2. Architecture

- **Two disconnected architectures.** The contract in `docs/architecture/01-system-architecture.md` (AppGraph, `OrderStore`, `OptionPlanner`, `GuidanceBuilder`) is not what ships. `LiveOrders` never touches `AppGraph`. This is the root cause of most P1s.
- **DI.** `AppGraph` is a clean constructor graph, but defaults are fakes and `app/build.gradle.kts:43-44` ships model test fixtures in release. `openOrderStore` and `openSurveyStore` have no app caller.
- **Navigation.** One enum in a ViewModel plus `rememberSaveable` booleans. Works, but the specified Navigation 3 stack (decision 0023) is absent.
- **State holder.** `LiveOrders` mixes persistence, scanning, solving and UI state, uses one global `busy` flag, and turns every exception into one sentence (`A/LiveOrders.kt:189-204`). The cause is lost and nothing is logged.
- **Threading.** IO on `Dispatchers.IO`, solving on `Default`. Good. `entry.checked()` runs template validation on the main thread several times per recomposition (`A/LiveStudio.kt:122,216`, `A/OrderEntryForm.kt:32`).
- **Resume.** Each step is saved atomically. After process death the user lands on the order list and must reopen the order; it then resumes at its step.
- **Camera lifecycle.** Careful: unbinds on pause, dispose and after each still (`vision/capture/.../CameraXSession.kt:84-120`). It binds an analysis stream nobody uses (`A/OrderCamera.kt:66`).
- **Model lifecycle.** Not applicable: no model is loaded in the product.

Blocks a production-grade build: P1-1 to P1-9 below, no release signing config, and no UI or device tests.

---

## 3. Findings

### P0

**P0-1. Marking cannot be finished in a demo or a shop.**
`MarkPoint` flattens every vertex of every cut outline and advances one per tap, with a disk write each time (`A/LiveStudio.kt:136-137,366-367`; `A/LiveOrders.kt:344-350`). `CurveMode.DRAWN` (`A/LivePlanning.kt:50`) turns curves into many vertices.
**Ran:** the compiled handset-flow classes on the laptop with size M: front 78, back 78, sleeve 96, sleeve 96, **total 348**. The geometry code that sets this count is the same on main. handset-flow keeps the same loop.
Distances are decimal millimetres to three places (`A/LiveStudio.kt:381-382,395`); the handset doc records "404.446 mm from the left". That breaks FR-08 and the spec's "his units, his edges".
Fix: mark the piece anchor and draft points (corners, notches, dart ends) in eighths of an inch from fold or selvedge, then "draw the curve through these". `FlatGuidanceBuilder` and `renderMarkingText` exist for anchors and corners, but curve, dart and notch steps still return `PendingGuidance` (`speech/README.md`).

**P0-2. main never says NO FIT or TOO TIGHT.**
Anything that is not a verified fit becomes "Undecided" (`A/LivePlanning.kt:75-77`), with no shortfall or relaxation. The core pitch is absent from the product flow. Not unsound, only uninformative. **Fixed by handset-flow** (`H:A/LiveDecision.kt`, `H:A/LiveRectangle.kt`).

**P0-3. The best version of the app exists only on this laptop.**
`feat/handset-flow`, `feat/studio-decisions`, `feat/studio-guide` and `feat/studio-receipt` have no remote branch (`git branch -a`). Two files in olc-handset are uncommitted. Push and open a PR first.

I found no crash on the main path by reading. That is not proof; there is no UI test of it.

### P1

| ID | Finding | Evidence |
|---|---|---|
| P1-1 | **No AI in the product.** `graph.models` is used only by dead `OrderWalk`. No `.tflite` file is in the repo. The live reader is classic segmentation | `A/OrderWalk.kt:89`, `A/ClothScan.kt:128` |
| P1-2 | **Approval is a timestamp in a JSON file.** No chain, signature or shown-image hash. `RoomOrderStore` is good but unwired | `A/LiveOrders.kt:61-68,92-97` |
| P1-3 | **Keystore signing does not exist anywhere.** The store writes `KeyLevel.NONE` and `verify` returns `Ok` with an `UNSIGNED_APPROVAL` warning. An unkeyed chain can be recomputed by anyone able to edit the database. T-603 is open. Any "signed approval" claim is false today | `orders/.../RoomOrderStore.kt:102-105,307-315,415-418` |
| P1-4 | **No approval card, QR or share sheet** on main. handset-flow saves a PDF through the file picker, with a 48-bit comparison code, and says plainly that it is not a signed event | `H:A/StudioReceipt.kt:18,44-45`, `H:A/LiveReceipt.kt:41-74` |
| P1-5 | **Nothing after the first cut.** No cut record, re-photo, stale check or cut verification in the studio. The PRD goal is "before the first cut and after every cut" | `A/LiveOrders.kt:344-350`; `RecheckFlow` is dead |
| P1-6 | **Screen timeout interrupts marking.** No keep-screen-on anywhere (searched). Timeout triggers `onPause`, which moves MARK back to CHECK and requires reconfirmation. The recheck is deliberate; without keep-screen-on it will fire constantly while the tailor chalks | `A/MainActivity.kt:114-117`, `A/LiveOrders.kt:366-372` |
| P1-7 | **Capture has no guidance.** No live tag outlines, tilt, blur, glare or auto-shutter, although `CameraCaptureController` and the gate classes exist in `vision:capture`. The preview is a small card in a scrolling page, not the full-screen landscape view specified | `A/OrderCamera.kt:66,101-105` |
| P1-8 | **Camera measurement is at risk on a real phone (unverified).** Photos are downsampled until the long side is at most 1500 px by powers of two, so a 4032 px still becomes 1008 px before tag reading. The scan then rejects a tag side off by more than 0.6 mm or a centre off by more than 1 mm. No lens correction. Passing evidence is a synthetic scene only. Failure falls back to typed sizes | `A/LiveOrders.kt:145-149`, `A/ClothScan.kt:89-96`, `ClothScanTest` |
| P1-9 | **Scope is one rectangle and one garment.** Holes and uneven edges are refused. main has no flaw entry; no borders, prints, folds or joins. Only one shorter sleeve can be compared | `A/ClothScan.kt:133-134`, `A/LivePlanning.kt:69,108-111` |
| P1-10 | **Studio text is hard-coded English on main** in LiveStudio, LiveOrders, OrderCamera, ScanSetup and Studio, so a Hindi phone shows a mix. **Fixed by handset-flow**, with an in-app toggle | `A/LiveOrders.kt:25-34`, `A/LiveStudio.kt` throughout |
| P1-11 | **Consent is not stored** on main. handset-flow stores `consentAt` | `A/LiveStudio.kt:309-322`, `A/LiveOrders.kt:40-52` |
| P1-12 | **No run log in the product**, so no backend, timing or fallback evidence can be shown (FR-07) | `LiveOrders` never records |
| P1-13 | **An app update can lock saved orders.** `open` replays every stored fit and throws if any no longer verifies, so a change to drafting, guard, gap or grid makes the order unopenable; the UI then offers only delete | `A/LiveOrders.kt:255-272`, `A/LivePlanning.kt:117-121` |
| P1-14 | **No team signing key in use.** Gradle has no release signing config; `scripts/release.sh` signs from env vars. The only packaged handset APK is debug-signed. An APK signed with another key cannot update an install; uninstalling loses orders | `scripts/release.sh:17-25`, `H:build/release/*.txt` |

### P2

- **Recheck race.** If the app pauses and resumes while `confirm()` is saving, `commit` sees `paused == false` and opens MARK without a new check (`A/LiveOrders.kt:243-248`). Fixed in handset-flow (`afterSave`).
- **Creation time can change.** `created` has a clock default and defaults are not encoded, so a save in the same millisecond drops it and later loads use the current time (`A/LiveOrders.kt:43,94`). Fixed in handset-flow.
- **Setup flag.** `setup` survives process death while the order does not; the next order opened lands on marker setup (`A/LiveStudio.kt:57-61`).
- **Unreadable orders** show a permanent message with no way to delete them (`A/LiveOrders.kt:80-90,219`).
- **OutOfMemoryError** in decoding or scanning is not caught (`catch (Exception)`, `RuntimeException`). There is a heap check before the crop.
- **Camera permission** denied twice gives text only, no button to app settings (`A/OrderCamera.kt:96-100`).
- **No "delete everything"** in the studio, which the privacy doc promises.
- **Store edge case.** Re-adding bytes whose document was pruned returns the pruned row and does not rewrite the file (`RoomOrderStore.kt:506`).
- **Store recovery** (`recover()`) has no live caller. Order deletion does not touch the run-log database (documented).
- **Three databases plus a JSON store** (`olc-orders.db`, `run-log.db`, `survey-prototype.db`, `tape-orders/`), and an unused `OrderJournal` prototype.
- **`release.sh`** passes passwords as `pass:` arguments, visible in the process list. `versionCode` is always 1.
- **`verify.sh`** exits 0 silently when nothing differs from origin/main (line 29). Use `--force` for a baseline.
- **CI** has no emulator job. Actions are pinned by SHA and permissions are read-only. Good.

### Checked and sound

- **No unverified layout is shown in the studio.** `layouts` is only filled from `replay`/`verified`, which re-runs containment and separation (`A/LivePlanning.kt:115-140`), again on every open.
- **No UI path to marking without approval** (`A/LiveOrders.kt:338-346`, and checks in `open`). Editing cloth or sizes clears it (`revise`).
- **Photo integrity:** SHA-256 checked on open; path traversal blocked.
- **Offline:** CAMERA is the only real permission in the merged manifests I read; a Gradle task fails the build on INTERNET (`app/build.gradle.kts:62-80`).
- **Backup** is off, with extraction rules excluding every domain.
- **Platform:** minSdk 31, targetSdk 36, compileSdk 37.1, arm64 only, 16 KB alignment checked in CI and in `release.sh`.
- **`RoomOrderStore`:** canonical bytes, transactional head check, append-only triggers, replayed transitions, deep verification, crash recovery. The strongest part of this layer.

---

## 4. UX and what a judge sees

**On main, in three minutes:** a polished painted home screen, an English form, a plain camera card, two mm fields, nine measurement fields with no "fill sample" button, then yellow shapes on a white rectangle in a 192 dp drawing. "Approve this layout" is stacked above "Choose another", and then 348 "Next point" taps. No voice, no NO FIT, no AI and no card. "Video demo" shows the better story, but on invented cloth.

Blunt points against `docs/product/05-ux-spec.md`:

- **The hero moment is missing.** The customer should see her own cloth with the pieces on it. main shows flat colours; handset-flow adds a real texture, only after a successful marker scan.
- **Answer screens are light.** The spec wants dark, large numerals readable at 1 m. Marking numbers on main use `titleMedium`, 18 sp (`A/LiveStudio.kt:381`). handset-flow uses a dark card at 28 sp. The unused-in-product rehearsal screen has the right 88 sp treatment (`A/ApprovalAndMarkingScreens.kt:238-242`).
- **Verdicts** have no shape or haptic, only a text pill.
- **Basis line** is partial: size, guard and gap, but no grid, turns or photo error.
- **Too much typing.** 17 numbers to set up the table, then 11 or 12 per order.
- **Units are mixed:** cloth in mm, body in inches, marking in mm.
- **No customer handover:** the tailor can approve alone and nothing marks the change of hands.
- **Touch targets:** main buttons are 56 dp, but text buttons and the consent row on main have no 56 dp minimum. handset-flow raises the rows.
- **Accessibility:** `PlanDrawing` has no description on main; handset-flow adds one. Large text unpins the action bar at 1.6x and above, which is sensible.
- **Keyboard:** main has no `imePadding`; handset-flow adds it.

Good: consistent type and colour, real Devanagari font, calm honest copy, clear delete dialog.

---

## 5. Tests

- `:app` debug unit tests on disk: 154, 0 failures (results dated 25 Dec; I did not run them). `verify.sh` passed today according to `verify-main.log` in this folder.
- About 100 of those test unreachable code (OptionBoardPresenter 18, OrderRunLog 8, RecheckFlow 8, BitmapPreviewRenderer 7, FirstRun 7, SurveyStorageAdapter 7, OrderWalk 6 and so on).
- The product has 5: LivePlanning 2, LiveTicket 1, ClothScan 2. **`LiveOrders` as a ViewModel and `LiveStudio` have none.**
- There are **no Compose UI tests** (no compose test rule in the repo's app tests) and no `ui-test` dependency. The "navigation" tests drive ViewModels. The one androidTest is a camera diagnostic.
- `orders` is well covered with native SQLite, reopen and tamper cases. No process-kill or device test.
- `LocalisationTest` checks key parity, so it could not see hard-coded strings.
- Flake risk: `WalkNavigationTest` polls with `Thread.sleep(20)` for up to 60 s; `PracticeClothTest` and `FlatSolveRunLogTest` use real-time timeouts. All are bounded.
- Add first: a Compose test of new order to approval to marking; `LiveOrders` tests for pause during save, failed save and reopen; a screenshot test per screen in English, Hindi and 200% text.

---

## 6. Phone capability

| Capability | Today | Worth doing |
|---|---|---|
| Camera | Still capture, highest quality mode | Full-screen landscape, live tag overlay, auto-shutter, tap focus, torch, full-resolution tag reading |
| Tilt and motion sensors | None | Level bubble and steadiness gate. Cheap and visible |
| NPU / GPU | Adapters in open PRs #286, #288, #289; not in the app | Run the cloth reader, show backend and time |
| Haptics | None | The verdict patterns in the spec. Very cheap |
| Text to speech | Demo only on main; studio in handset-flow | Offline voice check at setup, recorded clips as fallback |
| Speech recognition | None | On-device "next / repeat" and spoken sizes. Must be proven offline on the phone |
| Volume keys | Demo rehearsal only | Next / repeat in real marking |
| Keep screen on | None | Required (P1-6) |
| Share sheet | Text report in the probe screen only | Card image or PDF through `FileProvider` |
| Keystore / StrongBox | None | Sign approvals; show key level on the card |
| Biometric prompt | None | Optional shop-owner lock. Lower value |
| NFC | None | Optional tag on the cloth bag to reopen its order. Good moment, needs tags |
| Shortcuts, widget | None | "New order" shortcut only. Low value |
| Per-app language | main none; handset-flow has its own toggle | `localeConfig`, so system settings list it too |
| Predictive back | Default at target 36, plain `BackHandler` | Low value |
| Edge to edge | Yes | Done |
| High refresh | No explicit setting | Measure before touching |

Best return: keep screen on, haptics, tilt gate, volume keys, Keystore signature with share card, then on-device AI with a visible timing.

---

## 7. Unmerged branches

`git cherry` shows every commit of the three studio branches is patch-equivalent to one in handset-flow.

| Branch | Adds | Quality | Action |
|---|---|---|---|
| `feat/studio-decisions` (3 commits) | `LiveDecision`, `LiveRectangle`: area/width/length lower bounds, fast column search, parallel options | Good. The bounds are sound lower bounds by my reading, and any found layout is still re-verified | Contained. Close |
| `feat/studio-guide` (2) | `LiveGuide`: Hindi/English speech, repeat, auto-read, upcoming points | Good lifecycle and refusal handling. Still vertex by vertex, in mm | Contained. Close |
| `feat/studio-receipt` (2) | PDF receipt, cloth texture | Clean and candid about limits. Not the T-606 card | Contained. Close |
| `feat/handset-flow` (11) | All of the above, plus tape-only orders, damage rectangle, consent time, full Hindi, language toggle, probe screen, practice order, side-by-side compare, `imePadding`, two state fixes | Best app state so far. 2,205 insertions across 31 files | **Merge first** |

Conflicts: none expected. main has moved only in files that handset-flow does not touch since fd79b7a (compared file lists).

**Ran**, handset-flow classes on the laptop JVM, both options: 1800 x 1300 mm 64 to 272 ms; 720 x 1200 mm about 0.9 s (8 in TOO TIGHT, 6 in fits with 29 mm left); 1000 x 900 mm about 2.4 s. The phone will be slower.

Before merging:
1. Push the branch. Commit or drop the two docs changes. The regenerated evidence index lists **no `:app` results**, so app tests at this commit are unproven.
2. Run `scripts/verify.sh --force` in that worktree.
3. Merge handset-flow as one PR, then close the three studio branches.
4. Then rebuild marking (P0-1).

Known gaps it leaves: P0-1, P1-1 to P1-3, P1-5 to P1-8, P1-12, P1-13; P1-4 and P1-9 only in part. `scanMessage` maps English sentences to resources (`H:A/LiveStudio.kt:585-598`); use an enum. Its handset run was on a OnePlus with a MediaTek chip, not an iQOO 16.

---

## 8. Keep, repair, rewrite

| Part | Judgement |
|---|---|
| `orders/` store, canonical JSON, replay | **Keep.** Add Keystore signing, wire it |
| `speech/` | **Keep.** Add curve and dart wording, clips |
| Design system, theme, fonts | **Keep.** Add dark answer surfaces |
| Order entry | **Keep.** Add sample fill, steppers, voice |
| `LivePlanning` / `LiveRectangle` verification | **Keep** as a fast path behind `OptionPlanner` |
| `LiveOrders` + `TicketFiles` | **Repair.** Split up; move onto `OrderStore`, survey store and run log |
| `ClothScan` + `KitCorners` | **Repair or replace** with `vision:rectify` once OpenCV is checked on arm64. STUDIO.md says it was avoided because the emulator crashed |
| Capture screen | **Rewrite** on `CameraCaptureController` |
| Marking screen | **Rewrite** around draft points in inches |
| Customer approval screen | **Rewrite**: cloth texture, equal buttons, handover |
| OrderWalk, story, practice, FirstRun screens | **Delete** after salvaging the pieces named in section 1 |
| Build, CI, release scripts | **Keep.** Add team key, versionCode, UI tests |

One constraint to design for: `OrderStore` requires an `INTAKE_CAPTURED` event with a survey, still and raster (`orders/.../OrderReplay.kt:168,224-230`), so tape-only orders cannot enter it. The studio avoided the store for this reason (`A/LiveOrders.kt:72`). It needs a decision record for a manual-intake event before the rewiring starts.

Suggested order: push and merge handset-flow; keep screen on, haptics, volume keys; marking rewrite; decision on manual intake; store wiring with Keystore signing and share card; guided capture; AI reader with visible backend; post-cut re-check; delete dead code.

## Not checked

Real camera accuracy, Hindi copy quality with a native speaker, TTS voices on the iQOO 16, frame rate, memory and heat, R8 behaviour at runtime, and whether app tests pass on handset-flow.
