# Vision, capture and ML audit: main @ d59b147, PRs #272 and #286-#289 (27 Dec 2026)

Method: reading only. No Gradle, emulator or phone run by me. I also inspected the published LiteRT 2.5.0 and Qualcomm 2.53.0 AARs from the Gradle cache (javap/nm/strings) and ran one small numeric simulation. "Author's claim" means PR text I did not reproduce. "Unverified" means exactly that.

Path prefixes: APP = app/src/main/kotlin/com/onelastcut/app; CAP, RECT, READ = vision/{capture,rectify,reading}/src/main/kotlin/com/onelastcut/vision/{capture,rectify,reading}; ML = ml/src/main/kotlin/com/onelastcut/ml.

## 1. What is real

| Piece | State | Evidence |
|---|---|---|
| Still capture | Real CameraX, reachable | APP/OrderCamera.kt:66 uses CAP/CameraXSession.kt:205-240 |
| Live gates, auto-shutter | Library code, unreachable. The app passes `analyze = {}`. The only gate source always returns null | OrderCamera.kt:66; CAP/CameraCaptureController.kt (`UnavailableGateEvidence`) |
| Tag detector, live | Hand-written `KitCorners`, not OpenCV | APP/ClothScan.kt:64; APP/KitCorners.kt:28 |
| Tag detector, library | Real OpenCV 4.14 ArucoDetector, 36h11 | RECT/StillTagDetector.kt:102-107. Only reached through `rectifyOriginalStill` |
| Homography, live | `Matrix.setPolyToPoly` from 4 tag centres; the other 2 only checked. No refinement | ClothScan.kt:79-97 |
| Homography, library | Normalised all-corner fit plus bounded LM, per-tag audit. Sound on reading | RECT/CornerProjectiveFit.kt:111-172; RECT/StillCornerAudit.kt |
| `AuditedStillRectifier` | Complete, **no production caller** | grep over non-test sources |
| Manual reader, borders, repeat, hole check, edge refine, tiles | Implemented and unit-tested, **no production caller** | READ/* |
| Cut verify, stale check | Constructed in `AppGraph` for the fixture/walk path only | APP/AppGraph.kt:62-66 |
| MobileSAM | Not bundled. No .tflite tracked. `emptyMap()` binders: every run fails by design | ML/DeviceModelRuntime.kt:9-18 |
| AI reader | **Does not exist.** `MobileSamSegmenter` has no caller; nothing turns its mask into a `ClothRecord` | grep |

`AppGraph` still wires FakeCaptureController, FakeRectifier, BundledSampleClothReader for *every* capture mode, Canned.survey, FakePreviewRenderer and FakeOrderStore (AppGraph.kt:42-70).

**Reading modes in the live app:** tape entry, and a classic-against-mat estimate that accepts plain rectangles only. Both fill two text fields. Neither produces a `ClothRecord`. AI: none.

**Model files on this Mac** (outside the repo): `../model-candidates/mobilesam-2026-12-25/`, encoder 28,162,576 B, decoder 20,605,296 B, source Apache-2.0, manifest `"approval": "none"`. Checked on one random image on a laptop, never on cloth (tools/models/README.md:5). LiteRT is a debug-only opt-in; a release APK has no model runtime.

## 2. Findings

### P0
No P0 found in the live flow: a bad scan mostly refuses, and the tailor must confirm both dimensions and "no holes" (APP/LiveStudio.kt:192-195). One becomes P0 on wiring:

- **P0 when wired: HoleChecker drops a real hole.** `mask.trace(...) ?: continue` (READ/HoleChecker.kt:111) discards a detected hole whose outline cannot be traced, with no refusal and no log entry. The classic segmenter correctly refuses in the same case (READ/ClassicMatSegmenter.kt:104). Also, a hole showing something other than the mat (deltaE >= 25) is auto-filled as cloth (HoleChecker.kt:92). Fix both before any reader uses it.

### P1: live code
1. **The scan measures a shrunken photo.** APP/LiveOrders.kt:145 halves until the long side is <= 1500, so 4000x3000 becomes 1000x750, and that preview goes to the scanner (:278-279, :290). That is roughly 1.5-2 mm per pixel by my estimate, against a 0.6 mm tag-side tolerance (ClothScan.kt:94), then upsampled to 0.5 mm. Expect needless refusals and soft edges. Decode full resolution for scanning.
2. **Small cut-outs and slits vanish.** Gaps up to about 4 mm are closed (ClassicMatSegmenter.kt:39,79) and holes <= 4 cm2 skipped (:98) without telling the caller, so `rectangularBounds` sees no holes and accepts. Only the confirm line catches it. Return the skipped regions and refuse or show them.
3. **No lens check in the live scan.** No distortion, intrinsics or incidence check, no measured error, and a fixed 10 mm guard (APP/LivePlanning.kt:64). It is labelled "Accuracy not yet measured".
4. **The scan is not in the run log.** LiveOrders/LiveStudio contain no RunLog use, so mode and fallback to tape are unrecorded, against the no-silent-fallback rule. A corrupt saved table also silently becomes "no table" (LiveOrders.kt:209-214).

### P1: blockers to wiring the audited pipeline
5. **Audit and survey tolerances contradict each other.** The survey accepts residuals up to 1.0 mm (CAP/TableSurvey.kt:78-81,141); the still audit refuses any corner over 1.0 px or RMS over 0.7 px (RECT/StillCornerAudit.kt:56-57). My simulation (6 tags, 0.15 px corner noise, 400 trials each, head-on view):

   | Tag-centre error, SD per axis | Refused at 0.45 mm/px | at 0.6 mm/px |
   |---|---|---|
   | 0.10 mm | 0% | 0% |
   | 0.25 mm | 34% | 10% |
   | 0.50 mm | 89% | 75% |

   A tape-surveyed table will often be refused. Decide by decision record: a better survey (solve centres from several photos plus measured distances), or limits in mm that feed the guard. Do not just loosen them.
6. **Nothing can supply the required sensor evidence.** The rectifier refuses ASSUMED intrinsics (RECT/StillRectificationGeometry.kt:70), while the capture controller always reports ASSUMED and distortion UNAVAILABLE (CameraCaptureController.kt, `store`). `SensorEvidenceSource` has no implementation, there is no Camera2Interop, and `checkStraightEdge` has no caller. No undistortion path exists.
7. **Photo saving probably fails on a phone.** APP/PrivateStillSaver.kt:86 publishes with `Files.createLink`; to my knowledge Android's SELinux policy denies hard links to apps, and :104-109 maps that to STORAGE_UNAVAILABLE. JVM tests cannot show it. No production caller yet; the live path uses AtomicFile. **Unverified on device.**
8. **Fragile camera sizes.** Analysis must be exactly 1280x960 or binding fails (CameraXSession.kt:213,324). The still picks the highest 4:3 size, but the saver caps at 16 MP and 6144 px (PrivateStillSaver.kt:123-125), so a phone offering larger stills is refused.
9. **All six tags required** (StillTagDetector.kt:107; StillCornerAudit.kt:58), though the spec and decisions allow five of six.
10. **Stale check looser than its spec.** Uncertainty of both reads is subtracted first, then worst deviation may reach the full guard (RECT/RigidStalePlanCheck.kt:57,211). With 10 mm guard and 2.5 mm bands, a local 15 mm change (under 5% of the boundary) can still be Same or Slid.
11. **The segmenter cannot run the exported model.** NHWC input (READ/MobileSamSegmenter.kt:125) against NCHW `[1,3,1024,1024]` (tools/models/README.md:13); different tensor names (:22-27); black padding where the README requires mean colour (:67); two prompt slots, so any tap fails; four mask candidates against `MAX_CANDIDATES = 3` (READ/ModelMaskAdmission.kt:77). It refuses rather than lying, but a runtime failure is reported as `ContractMismatch` (:131), which misleads.

### P2
- `AuditedStillRectifier` drops the LINEAR_FALLBACK flag and print scale (RECT/AuditedStillRectifier.kt:107-118) although StillRectification.kt:88 says to log it: a silent fallback.
- Mask admission caps at 6 M px, classic at 8.1 M px (ModelMaskAdmission.kt:13; ClassicMatSegmenter.kt:41). A full table can pass one and fail the other.
- Classic uncertainty is a constant, unmeasured 2.5 mm (READ/ClassicClothReader.kt:90).
- HoleChecker allocates full-size arrays per hole.

I found no unit, half-pixel, winding or reflection error. Horizon and conditioning checks are present. Guard derivation follows decision 0007 (AuditedStillRectifier.kt:120-156).

## 3. ML runtime and PRs

**Sound:** pinned SHA-256 of the exact bytes handed to native code; refusal on wrong backend, identity or layout; delegation rechecked; serialised access; no hidden CPU fallback.

**Problems**
- P1: thermal step-down never happens. `run` calls `ready.invoke(inputs)` with the default Normal (ML/BoundModelRuntime.kt:64; BoundModel.kt:165). Device facts for thermal, headroom, memory and battery are null (OneLastCutApp.kt:43-46).
- P1: `release()` only asks for idle expiry, a no-op until 30 s idle (BoundModelRuntime.kt:91-94; ModelSession.kt:120,139), and nothing ticks `expireIdle`. The decoder stays loaded.
- P1: the encoder is released after each encode and #289 sets no `cache_dir`/`model_token`, so the graph is likely rebuilt for every photo. Both options exist in the 2.53.0 library. #288 could likewise use `GpuOptions.serializationDir` and `modelCacheKey`.
- P2: a refused run reports `actual = requested.last()` (CPU) though nothing ran (BoundModelRuntime.kt:121). `cacheHit` really means "handle was warm" (:80). Self-test timings are not kept.

**API check against the real packages**
- `CompiledModel.create(AssetManager, String, Options)`, `disableAutoFallbackToCpu()`, `isFullyAccelerated()` and `Accelerator.GPU` exist in LiteRT 2.5.0.
- The TfLite C functions I looked for, and #289's plugin, `HasCapability` and `GetApiVersion` entry points, are exported by the arm64 libraries. `backend_type`, `htp_precision`, `skel_library_dir` are present as strings. I found nothing invented.
- The 2.53.0 delegate names SM8975, and qnn-runtime ships V85 libraries. That SM8975 is V85, and that the loaned iQOO 16 uses SM8975, are **not verified**.
- LiteRT 2.5.0 also has `Accelerator.NPU` with `QualcommOptions`. It may replace the C shim; I did not check what libraries it needs. #289's node counting is stronger evidence for a delegated-share claim.

| PR | Verdict |
|---|---|
| #286 delegate providers | Ready. Merge first. CI green |
| #287 decision 0005 | Docs only, independent. Marked not accepted: needs a team decision. It proposes `ok:fully_accelerated`, which #288 does not log |
| #288 GPU | Mergeable after #286, as a debug opt-in. Author's emulator claim: encoder 52/775 nodes on GPU, so refused to CPU; decoder 385/385 |
| #289 NPU | Mergeable after #288 as an experiment. Never run on a Snapdragon phone. Qualcomm's licence needs a person. Keeps only V81/V85 |
| #272 edge refinement (draft) | Not ready: untested by its own description, no caller. Its red CI is **not a code failure**: GitHub refused to start the jobs over a billing or spending limit on 20 Dec. CI ran again on 26 Dec, so re-run it |

They are stacked (286 -> 288 -> 289). The repo squash-merges, so rebase and retarget each child after its parent lands. CI runs plain `./gradlew build` (.github/workflows/ci.yml:74): **the opt-in CPU, GPU and NPU code, including the C shim, is never compiled in CI.** Add a job per flag.

## 4. Tests

JVM coverage is broad (geometry, audit, readers, runtime state machine, golden scenes). Gaps:
- Scenes and replay stills are synthetic (testdata/replay has 3 small cases). No real cloth, printed tag or lens is represented.
- The real OpenCV detector is only exercised by an instrumentation test (StillTagInstrumentation.kt); CI assembles app androidTest but runs no device.
- No test covers model file -> mask -> ClothRecord, because that path does not exist.

**Only a phone can settle:** camera sizes, reported intrinsics and distortion mode; tag detection on real prints; lens straightness and the measured guard; hard-link save; NPU attach, node count, latency; real OpenCL coverage; thermal and memory; 16 KB pages. An ordinary Android phone covers the first four now; only the NPU items need a Snapdragon, and final numbers need the iQOO.

## 5. Raising the AI and phone score (20 points)

In order of value:
1. **Ship one real AI reading.** Align the segmenter to the export; box prompt -> probabilities -> contour -> holes -> `refineEdges` -> `ClothRecord` -> tailor confirms. Start with LiteRT CPU in the main app so it works on any phone; GPU and NPU then become speed-ups.
2. **Capture the reference cloth photo** (own cloth, permission recorded). It unblocks the self-test and any model approval.
3. **Full-resolution scan through `AuditedStillRectifier`**, after items 5-6 above.
4. **Prove the NPU on screen:** "Outline, NPU, N ms, x/y nodes", plus an AI / classic / tape comparison on the same cloth. Cache the compiled graph and set `htp_performance_mode`.
5. **Tap to fix the outline.** Re-export with more prompt slots and measure the padding effect first.
6. **Live capture guidance:** implement the gate source (tags, tilt, blur, glare), auto-shutter, haptics, gravity sensor for tilt.
7. **Photo after the cut**, checked by the existing cut verifier.
8. **Thermal-aware backend choice** from PowerManager, logged.
9. Offline spoken measurements, if an on-device recogniser is present; otherwise say so and keep the keypad.
10. An AI Hub profile job on SM8975 before the Final (issue #98), if that device is offered there. Needs an account, so a person.

## 6. Suggested order
Merge #286 -> CI jobs for the flags -> #288 -> #289. In parallel: fix live findings 1, 2, 4; decide 5; build 6 with a phone; then AI reader (11 plus section 5.1).
