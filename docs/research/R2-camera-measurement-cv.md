# R2: Camera, measurement and classic CV

One Last Cut, pre-development research. Written 17 Dec 2026 by the computer-vision and camera-metrology researcher. Inputs: `01_Decision/Round2_Build_Plan.md`, `notes/round1-score-sceptic.md` (kill-shots 2 and 3), web and source checks listed under Sources.

Evidence tags: **[page read]** I opened the page or source file. **[snippet]** search-result summary only. **[memory, unverified]** from prior knowledge, not checked today. Every derived number says "estimate" and shows its arithmetic.

---

## 1. Summary and recommendation

**The camera is not the problem. How the marker positions are known, cloth edges that lift, and the resolution the outline is traced at are the problem.**

Decisions to take now:

| # | Decision | Recommendation |
|---|---|---|
| D1 | Fiducial family and library | OpenCV `ArucoDetector` with `DICT_APRILTAG_36h11` (minimum Hamming distance 11), `CORNER_REFINE_APRILTAG` or `CORNER_REFINE_SUBPIX`. One library (OpenCV, Apache-2.0) for markers, homography, calibration and classic CV. Maven Central has `org.opencv:opencv` 4.14.0 and 5.1.0. Pin **4.14.0** for the 3-day build. 5.x reorganised modules (`calib`, `geometry`, `features`) and is not worth the migration risk this week. |
| D2 | Marker layout | **Six** 120 mm tags on A4 sheets: four at the corners and two at the middles of the long sides, all outside the cloth. Six rather than four buys tolerance to one hidden marker (a hand or a cloth corner) and a per-photo self-check. It does not buy accuracy. |
| D3 | How marker world positions are known | **Measure them once with the tailor's steel tape** (4 sides + 2 diagonals between printed crosshairs), then tape the sheets to the table permanently. Do **not** trust printer scale for anything over the length of a single marker. A 0.5 % printer scale error is 5.5 mm over 1.1 m (estimate: 1100 × 0.005). This is the largest error source nobody has costed yet. |
| D4 | Lens | Use the **main camera**, leave the HAL's distortion correction on (the documented default), and verify residual distortion with a straight-edge test on Day 1. Run a one-off ChArUco calibration only if the residual exceeds 1 px. You do not need intrinsics for the planar map: the per-photo homography absorbs focal length, principal point, OIS shift and focus breathing. Only the non-linear distortion matters. |
| D5 | Capture | CameraX **1.6.1** (latest stable) with Preview + ImageAnalysis (1280×960) + ImageCapture (`CAPTURE_MODE_MAXIMIZE_QUALITY`, flash off, no Extensions). Accept the ~12 MP binned still: 0.45 mm/px over the field is enough. 50 MP needs Camera2 maximum-resolution mode, which vendors often do not expose to third-party apps. |
| D6 | Pre-shutter gates | Auto-shutter once these hold for 0.5 s: all 6 markers found (5 of 6 allowed), cloth inside the marker hull with 20 mm margin, **maximum viewing incidence over the cloth ≤ 40°**, gyro rate < 0.5°/s, marker-edge sharpness, clipped pixels in cloth < 1 %. Thresholds in section 4. |
| D7 | Guard band | Expect a worst camera-chain error of about 1.5 to 2.5 mm on flat matte cloth (estimate). After the cloth test that is about 2.5 to 3 mm. Guard = 2 × worst measured, so plan for **5 mm per side**, one grid cell. If the measured worst exceeds 2.5 mm, shrink the field or go to the measured-rectangle protocol below. |
| D8 | Cloth moved | Tape offsets from border and selvedge are **relative to the cloth**, so a cloth that slides rigidly does not invalidate them. Detect **deformation**, not motion: rectify the new photo, align the outline rigidly to the plan (ECC or ICP), and refuse if the residual after alignment exceeds half the guard band. |
| D9 | AI-off baseline and mat | Include a **plain matte dark mat** (black or charcoal cotton or felt, about 1.5 × 1.3 m) in the kit. Colour or chroma segmentation against it is the AI-off baseline and the ground truth for timing the AI. Roadmap: a printed dot-lattice mat, where the cloth is wherever the dots are missing, independent of cloth colour. |
| D10 | Marking guidance | Keep tape offsets as the primary path. For the Final, the wow feature is **close-range AR "dot guidance"**: two or three 40 mm sticker tags placed on the cloth, registered by the overview photo; at 0.4 m the per-frame homography puts a target dot on screen and the tailor chalks dots, then joins them with the scale as they already do. Feasible at about 1 to 1.5 mm (estimate). Add a **chalk-check photo** on plain cloth as the verification beat. Second-screen mirroring is a fallback, not a feature. |

Corrections to the sceptic's arithmetic (kill-shots 2 and 3):

- Coverage 1.44 × 1.08 × height for a 24 mm-equivalent 4:3 lens is right. But the field must include the markers and a framing margin, about 1.47 × 1.37 m rather than 1.1 × 1.0 m, so the nadir height is **1.27 m**, not 0.9 to 1.0 m (estimate, section 5.1). The phone would be about 2.05 m above the floor. A tailor cannot hold that from directly overhead.
- The ultrawide (15 mm equivalent on the iQOO 16 per one spec page [snippet]) brings the height to 0.79 m for the same field and gives **the same nominal mm/px**, because the field fills the short axis in both cases. It costs lens sharpness and steeper viewing angles (43° vs 30° at the cloth corner), which multiply the parallax of lifted cloth.
- The practical capture is therefore **main camera, slightly oblique, from the table's long edge at about 1.0 to 1.1 m above the table**, gated by the 40° incidence rule. The tailor can see the screen while capturing. This answers kill-shot 3 for the capture step.
- The 1-degree-tilt row (4.4 mm: 0.25 × tan 1° / 1 × 1000) is right but irrelevant once a 2-D target is in frame. The sceptic's 1 to 3 mm for "four markers plus calibration" agrees with my 1.2 mm RSS and 2.1 mm worst case, except that it leaves out how the marker positions are known (D3).
- The wrinkle row is right in size. What it misses is the direction. A wrinkle in the interior **hides** cloth, so the cloth is measured short, which is safe. A **lifted edge** near the periphery is projected **outward**, so the cloth is measured long. That is the unsafe direction for a wrong "fits", and it should drive the guard band.

---

## 2. Fiducial design and marker kit

### 2.1 Library and API status (verified 17 Dec 2026)

| Item | Finding | Tag |
|---|---|---|
| OpenCV on Maven Central | `org.opencv:opencv` versions 4.9.0 to 4.14.0, 5.0.0, 5.0.0.1, 5.1.0; latest 5.1.0, metadata updated 10 Nov 2026 | [page read] https://repo1.maven.org/maven2/org/opencv/opencv/maven-metadata.xml |
| ArUco and ChArUco location | In the main repository's `objdetect` module since 4.7.0 (no longer opencv_contrib). Classes: `ArucoDetector`, `CharucoDetector`, `DetectorParameters`, `RefineParameters` | [page read] source `modules/objdetect/include/opencv2/objdetect/aruco_detector.hpp` on branches 4.x and 5.x via GitHub API; [snippet] https://opencv.org/opencv-4-7-0/ |
| Corner refinement modes | `CORNER_REFINE_NONE` (default), `SUBPIX`, `CONTOUR`, `APRILTAG` (AprilTag 2 approach); `cornerRefinementMaxIterations = 30`, `cornerRefinementMinAccuracy = 0.1` | [page read] same header, 4.x and 5.x |
| Dictionaries | `DICT_4X4_50`: min Hamming 4. `DICT_5X5_50`: 8. `DICT_6X6_50`: 13. `DICT_APRILTAG_36h11`: 11, 587 codes | [page read] `aruco_dictionary.hpp`, 5.x |
| OpenCV 5.x layout | Modules on 5.x: `calib`, `core`, `dnn`, `features`, `geometry`, `objdetect`, `stereo`, `java`, among others. `findHomography` now lives in `modules/geometry` | [page read] GitHub contents and code search, opencv/opencv |
| OpenCV 5.1 | Released Nov 2026; improved Java bindings among the changes | [snippet] https://phoronix.com/news/OpenCV-5.1-Released |
| OpenCV licence | Apache-2.0 | [page read] GitHub API, opencv/opencv |
| docs.opencv.org | Blocked to the headless browser (Cloudflare) and to WebFetch (403). I read the source headers instead. | method note |

Alternatives:

| Option | Verdict | Licence |
|---|---|---|
| AprilTag C library (AprilRobotics/apriltag) via JNI | Very good detector, but a second native library for no gain: OpenCV already decodes the 36h11 family and has the AprilTag-style corner refinement. | GitHub reports "NOASSERTION". The repository's LICENSE file is BSD-2-clause-style [memory, unverified]. Repo active (pushed 13 Dec 2026) [page read] |
| ML Kit | No fiducial-marker API (barcode, text, face and others only) [memory, unverified]. A QR code as a fiducial works, but its corners are less precise than a square tag's. | Proprietary |
| Pure-Kotlin detectors (BoofCV, Java) | BoofCV has square fiducials and calibration in pure Java [memory, unverified]. A viable fallback if the native OpenCV AAR causes trouble; otherwise slower and one more dependency. | Apache-2.0 [memory, unverified] |
| Custom target (concentric circles, checker strip) | Better sub-pixel accuracy is possible, but you write and test your own detector. Not this week. | n/a |

Published comparisons: Kalaitzakis et al. (2021, J. Intell. Robot. Syst.) compared ARTag, AprilTag, ArUco and STag on accuracy, detection rate and cost [snippet] https://link.springer.com/10.1007/s10846-020-01307-9. TopoTag's benchmark reports AprilTag 36h11 recall 100 % and ArUco 36h12 99.47 % [snippet] https://arxiv.org/pdf/1908.01450. A 2026 study reports AprilTag detection at 100 % up to 60° viewing angle and 56 % at 70° [snippet] https://arxiv.org/pdf/2606.27566. My recollection is that AprilTag is the most accurate and slowest and ArUco the fastest [memory, unverified]. None of this matters at our scale: our tags will be 70 to 240 px wide, viewed at under 50°.

**Why 36h11 and not 4×4.** Sari prints and checked cottons are full of black-and-white squares. A 4×4 dictionary with Hamming distance 4 will eventually decode a print motif as a marker. 36h11 with an expected-ID whitelist plus a geometric consistency check (the detected markers must fit the stored layout within 2 mm after the homography) makes false positives practically impossible. The cost is smaller cells: 36h11 is 8 cells across including the black border (estimate, from 6×6 bits + 1 border cell per side). A 120 mm tag gives 15 mm cells, and 84 px across in a 1280-wide preview (estimate: 120 / 1.427 mm/px), about 10 px per cell. That is plenty.

### 2.2 Size, count and placement

- **Size.** 120 mm black square (outer border) centred on an A4 sheet, with at least a 20 mm white quiet zone (estimate: 120 + 2 × 20 = 160 mm < 210 mm sheet width).
- **Count.** Six: four corners plus the two long-side middles. Any four non-collinear tags give a homography. Six tolerate one occluded tag and leave redundancy for the self-check.
- **Placement.** Outside the cloth, 30 to 50 mm clear of its edge, so that every cloth point is *interpolated* inside the marker hull, never extrapolated. Homography error grows quickly outside the hull. A study of homography ground-plane mapping derives error growing about quadratically with distance [snippet] https://arxiv.org/pdf/2604.10805.
- **What more markers buy.** With 16 corners at 0.05 to 0.2 px each, random corner noise already contributes under 0.1 mm (section 5). More tags reduce that further, by roughly 1/√N, but it is already negligible. What they do buy: (1) robustness to occlusion; (2) a **per-photo self-check**, where every tag's rectified size must equal its printed size and its rectified position must equal its surveyed position; (3) the ability to estimate one radial distortion term from the photo if the lens is uncorrected; (4) a path to multi-shot mosaics for long cloth.
- **L-strip or border tape (roadmap).** "Marker rails": A4 sheets in landscape with two tags each, taped end to end along both long edges of the cutting table, one tag every 250 mm. Any photo that sees two tags on each rail is registered. This gives long cloth (2.5 m and up) by mosaicking two or three shots in the same table coordinates, and keeps tags in view for close-range AR at the edges. Rail positions are surveyed once: a few overlapping photos, solve tag positions up to similarity from tag size and coplanarity (the MarkerMapper approach [memory, unverified]), then one long steel-tape distance sets the scale.

### 2.3 Homography estimation and conditioning

1. Detect on the **full-resolution still**, not the preview, with `CORNER_REFINE_APRILTAG` (or `SUBPIX` with a 5×5 window). Undistort the corner points first, only if a calibration exists and the HAL did not already correct the image (section 3).
2. Correspondences: 4 corners × 6 tags = 24 image points ↔ surveyed world points in mm.
3. `findHomography` with `USAC_MAGSAC` (or RANSAC, 1 px threshold), then a Levenberg–Marquardt refinement on the inliers. OpenCV normalises the points internally (Hartley-style) [memory, unverified]. If you implement DLT yourself, normalise both point sets to zero mean and √2 mean distance first.
4. Report: RMS reprojection in px; **per-tag rectified edge lengths versus 120.0 mm** (flags paper not flat on the table, wrong printer scale or uncorrected distortion); per-tag centre residual against the survey in mm. Refuse the photo if any tag's edge lengths are off by more than 0.5 % or its centre by more than 1.0 mm (starting thresholds, estimate).
5. Rectify to a fixed metric raster: 0.5 mm/px for vision (about 2940 × 2740 px for 1.47 × 1.37 m), 5 mm/px for the layout grid. Use INTER_AREA when downsampling.

### 2.4 Printable kit a shop can produce on A4

Print at a photocopy or print shop on **matte 100 to 120 gsm paper, "Actual size / 100 %", never "Fit to page"**. Fit-to-page between A4 and Letter scales by about 6 % [snippet] https://support.papercut.com/hc/en-us/articles/8931159406991-Paper-Size-Tolerance. That would be 66 mm over 1.1 m (estimate: 1100 × 0.06), and the per-tag size check catches it.

| Sheet | Content |
|---|---|
| T1 to T6 (6 sheets) | One 120 mm 36h11 tag (IDs 0 to 5), large human ID label, **crosshairs at the tag centre extended to the sheet edges** (so the steel tape can hook between centres), a 100 mm check bar with 1 mm ticks, and "Print at 100 %; this bar must measure 100 mm". |
| CAL (1 sheet, optional) | ChArUco board, 7 × 5 squares of 28 mm, 4X4 or 5X5 ArUco family for the inner markers [design choice]. Glue it to a flat board such as a clipboard or a mount board. Used only if the Day-1 straight-edge test fails. |
| S1 to S3 (Final only) | Three sheets of 40 mm 36h11 sticker tags (IDs 20 to 39) for on-cloth AR anchors. Removable label paper. |
| GUIDE | One-page setup: tape all four sides of each sheet flat; positions T0..T5; the 6 tape distances to record. |

Do not mount the tags on foam board. Tags 5 mm above the table shift the world frame by 5 mm × (r/H) at the periphery: about 3.6 mm at r = 0.92 m, H = 1.27 m (estimate: 5 × 0.92 / 1.27 = 3.6). Paper at 0.1 mm is negligible.

**Table survey (once per table, about 5 minutes).** Record steel-tape distances between tag centres: T0–T2, T3–T5 (long sides), T0–T3, T2–T5 (short sides), and the diagonals T0–T5 and T2–T3. Solve positions by least squares (trilateration). The residual tells you the quality of the survey: refuse it if the RMS exceeds 1.0 mm. Mid-side tags T1 and T4 are placed from the first photo by the homography of the four corners, then held fixed.

---

## 3. Calibration

### 3.1 What Camera2 provides (documented behaviour)

From the `CaptureRequest.DISTORTION_CORRECTION_MODE` reference [page read] https://developer.android.com/reference/android/hardware/camera2/CaptureRequest:

- OFF means no correction. FAST and HIGH_QUALITY mean the device applies its own correction; FAST "may be the same as OFF" if correction would slow capture.
- The correction applies to processed outputs (YUV, JPEG, DEPTH16), not RAW.
- "This control will be on by default on devices that support this control." The key is optional and may be null.
- When correction is on, metadata coordinates follow `activeArraySize`; when off, `preCorrectionActiveArraySize`. The mapping between them is only a linear scaling.
- `LENS_DISTORTION` documents the lens's distortion parameters where available. `LENS_INTRINSIC_CALIBRATION` gives intrinsics [snippet], defined, as I remember it, in pre-correction active-array pixel coordinates [memory, unverified].

Consequences:

1. **On a device that supports the control, the main-camera JPEG and YUV are already distortion-corrected by default.** Applying `LENS_DISTORTION` again would double-correct. At start-up, read `DISTORTION_CORRECTION_AVAILABLE_MODES` and the mode in the `CaptureResult`, and log both.
2. On devices without the control, the output may be uncorrected. Main lenses are usually mild, ultrawides are not. A developer reports Samsung S10/S20 ultrawide Camera2 captures as fisheye-distorted, with the mode apparently unsupported, while the stock app straightened them [snippet] https://forum.developer.samsung.com/t/camera2-ultra-wide-lens-image-distortion-correction/21597.
3. Trustworthiness of `LENS_INTRINSIC_CALIBRATION` across vendors: no survey found. A 2023 study of 14 smartphones found most have less stable internal orientation than a DSLR [snippet] https://api.crossref.org/works/10.3390%2FS23020728. Treat the HAL's values as a starting guess and test them.
4. vivo and iQOO specifically: no public data found on which keys the iQOO 16 HAL populates. One developer reports vivo locking high-resolution modes inside its own camera app [snippet] https://community.latenode.com/t/how-to-access-full-resolution-photos-from-vivo-x60-pro-using-camera2-api/28635. **Hour-0 task at the Final:** dump `CameraCharacteristics` for every camera ID on the loaner.

### 3.2 Do we need the one-off ChArUco calibration?

**Only if the straight-edge test fails.** Reasoning:

- **Planar homography needs no intrinsics.** H = K [r1 r2 t] up to scale, so K, OIS lens shift, focus breathing and the principal point are absorbed into the 8 parameters estimated from the markers in every photo. Intrinsics (K) are needed only for metric pose: viewing incidence, AR in 3-D, tilt.
- **Only residual non-linear distortion hurts.** Test: lay the 1 m steel rule across the frame through the centre and near each edge, then fit a line to the detected edge of the rule in the *raw* still. If the maximum deviation is ≤ 1 px (about 0.45 mm), skip calibration. Otherwise calibrate.
- **If calibrating**: ChArUco A4 board, 20 to 30 views, filling the frame corners, at 0.4 to 0.6 m with the same lens and the same zoom ratio. Model k1, k2, p1, p2 (k3 off). Expect an RMS reprojection error of 0.2 to 0.5 px [memory, unverified]. Calibrate in **sensor orientation**, before any EXIF rotation, and at the exact output size used, or scale K accordingly. Distortion coefficients barely change with focus distance on phone lenses [memory, unverified]; verify with the straight-edge test at working distance afterwards.
- **OIS and autofocus.** Both move the principal point and focal length slightly from shot to shot. The homography absorbs both. They matter only for the AR pose path, where per-frame marker pose also absorbs them.

### 3.3 Ultrawide: avoid or allow?

**Avoid for Round 2; allow later behind the same gates.** For our field it gives no gain in mm/px (section 5.1). It has heavier distortion that the HAL may or may not correct, softer corners, and steeper incidence: 43° at the cloth corner against 30° for the main camera at nadir, so 1.6 times the parallax from lifted cloth (estimate: tan 43.2° / tan 30.4° = 0.94 / 0.59). Its one advantage is ergonomic: a lower hold height. The oblique main-camera capture gets the same ergonomics.

If used: select it through `setZoomRatio(0.6)` on the logical camera or through its physical ID. Re-run the straight-edge test, because distortion correction is often applied differently per physical lens.

---

## 4. Capture pipeline and pre-shutter checks

### 4.1 Stack

| Choice | Decision | Why |
|---|---|---|
| API | **CameraX 1.6.1** (stable, 6 May 2026); 1.7 is alpha only (alpha03, Aug 2026) | [snippet] https://developer.android.com/jetpack/androidx/releases/camera. 1.6.0 made `SessionConfig` stable [snippet]. |
| Use cases | Preview + ImageAnalysis (YUV 1280×960, `STRATEGY_KEEP_ONLY_LATEST`) + ImageCapture | Marker and quality checks on analysis frames; final homography on the still. |
| Still | `CAPTURE_MODE_MAXIMIZE_QUALITY`, JPEG quality 95, **flash off**, no CameraX Extensions (HDR or Night) | Multi-frame and AI processing can warp locally or hallucinate detail; Extensions also change the stream setup. |
| Resolution | Highest size CameraX offers, typically ~12 MP binned | CameraX picks from the guaranteed stream-configuration tables, so stills are often capped below the sensor's full resolution (A52: 8 MP of 16; 64 MP sensor capped at 3024²) [snippet] https://groups.google.com/a/android.com/g/camerax-developers/c/UhxcMLK89lQ, https://forum.developer.samsung.com/t/unable-to-get-64mp-image-using-camerax/20262. |
| 50 MP | Not needed. Camera2 with `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION` only if the HAL advertises it [memory, unverified]. | 0.45 mm/px is already below the other error terms. Quad-Bayer remosaic at 50 MP resolves less than its pixel count suggests, with worse noise [memory, unverified]. |
| Metadata | Read the CaptureResult through Camera2Interop: `DISTORTION_CORRECTION_MODE`, `LENS_FOCUS_DISTANCE`, exposure time, ISO, OIS mode | Log with every photo so error-test results can be traced to settings. |
| Orientation | Keep pixels in sensor orientation for detection and undistortion; apply EXIF or `rotationDegrees` only to the world frame | Calibration is defined in sensor coordinates. A rotated JPEG plus unrotated K is a classic bug. |
| Exposure | Meter on the cloth; exposure compensation −0.3 to −0.7 EV on white or zari cloth | Clipped highlights bloat the cloth outline outward, the unsafe direction. |

**Glare on silk and zari.** In a nadir shot the overhead tube light reflects straight back into the lens from glossy cloth. Mitigation, in order: no flash; tilt the phone 10 to 20° so the specular lobe leaves the frame (the oblique capture already does this); diffuse light such as a white bedsheet over the tube light; matte tags. Glossy silk and zari stay out of measured scope, as the build plan already says.

**Rolling shutter.** Hand rotation during sensor readout skews the image non-projectively, which no homography fixes. At 1°/s over a 25 ms readout at H = 1.27 m: 0.55 mm (estimate: 0.01745 × 0.025 × 1270). At 0.5°/s: 0.28 mm. Hence the gyro gate. The readout time of the iQOO 16 sensor is not known [unverified].

### 4.2 Pre-shutter checks (starting thresholds, all estimates to tune on Day 1)

Run on each analysis frame. Show each check as a chip, play a sound when all pass, auto-capture after 0.5 s of all-green, and say what fails out loud ("move back", "hold still").

| Check | Method | Start threshold |
|---|---|---|
| Markers | `ArucoDetector` on the Y plane, whitelist IDs 0 to 5, layout consistency | ≥ 5 of 6, every tag ≥ 50 px across |
| Coverage | Cloth mask (chroma against the dark mat at preview resolution) inside the hull of the detected tags | ≥ 20 mm margin in world units on all sides |
| Viewing incidence | Pose from the homography plus the HAL's intrinsics (or a 24 mm-equivalent assumption); angle between camera ray and table normal at every cloth-hull vertex | max ≤ 40° (lifted-edge parallax ≤ 0.84 × lift height) |
| Tilt (sensor) | `TYPE_ROTATION_VECTOR` or gravity: angle between the optical axis and vertical | ≤ 30°, coaching only; the incidence check above is the real gate |
| Stillness | Gyro magnitude over the last 300 ms | < 0.5°/s (0.0087 rad/s) |
| Blur | Variance of the Laplacian inside the tag regions, normalised by tag contrast; or the 10–90 % edge width across the tag border | Laplacian var > 100 on 8-bit gray as a first guess [memory, unverified, common rule of thumb]; edge width ≤ 2.5 px. Tune on 20 sharp and 20 shaken frames. |
| Glare and clipping | Fraction of cloth-mask pixels with Y ≥ 250 | < 1 %; also no clipped blob larger than 15 × 15 mm |
| Exposure | Median Y of the cloth | 60 to 200 |
| Still-image check (after capture) | Full-res tag detection, homography RMS, per-tag size and position residuals | RMS ≤ 0.7 px; per-tag size within 0.5 %; centre within 1.0 mm. Else "photo rejected, retake". |

---

## 5. Error budget

### 5.1 Viewing geometry (estimates)

24 mm-equivalent 4:3 lens: the full-frame diagonal is 43.27 mm, so the 4:3 equivalent frame is 34.62 × 25.96 mm. Coverage = (34.62/24) H × (25.96/24) H = **1.442 H × 1.082 H**, HFOV 71.6°, VFOV 56.8°. For the 15 mm ultrawide: 2.308 H × 1.731 H, HFOV 98.2°.

Field to cover = cloth 1.1 × 1.0 m + tags and gap 2 × 0.15 m + about 5 % margin = **1.47 × 1.37 m**.

| Setup | Hold height above table | Px across 1.83 m captured width | mm/px | Incidence at cloth corner (r = 0.743 m) | Incidence at tag corner (r = 0.92 m) |
|---|---|---|---|---|---|
| Main, nadir | max(1.47/1.442, 1.37/1.082) = **1.27 m** | 4080 (12 MP) | **0.448** | atan(0.743/1.27) = **30.4°** | 36.0° |
| Main, nadir, 50 MP | 1.27 m | 8160 | 0.224 | 30.4° | 36.0° |
| Main, preview 1920 | 1.27 m | 1920 | 0.951 | | |
| Main, analysis 1280 | 1.27 m | 1280 | 1.427 | | |
| Ultrawide, nadir | max(1.47/2.308, 1.37/1.731) = **0.79 m** | 4080 | 0.448 (same) | atan(0.743/0.79) = **43.2°** | 49.3° |
| Main, oblique from edge (eye at 0.8 m above table, field from 0.15 m to 1.45 m out) | 0.8 m | 4080 | 0.25 (near) to 0.84 (far, along depth) | 10.6° (near) to 57.4° (cloth far edge) | 61.1° |

Oblique arithmetic: pixel angle ≈ 71.6° / 4080 = 0.000306 rad. Far cloth edge at 1.25 m out: range √(0.8² + 1.25²) = 1.48 m, giving 1.48 × 0.000306 = 0.45 mm across and 0.45 / cos 57.4° = 0.84 mm along. Full oblique from eye height breaks the 40° gate, so the recommended hold is **between**: main camera at about 1.0 to 1.1 m above the table, arms forward over the near half, tilted 15 to 25°. Day 1 should find the posture that passes the incidence gate for a 1.1 × 1.0 m cloth.

### 5.2 Budget table (estimates unless measured; position errors in mm on the cloth plane)

| # | Source | Basis and arithmetic | Main nadir, 12 MP | Direction |
|---|---|---|---|---|
| 1 | Tag corner localisation | 0.05 to 0.2 px sub-pixel [memory, unverified] × 0.448 mm/px; 24 points interpolated inside the hull | 0.02 to 0.09; 0.2 under mild blur | random |
| 2 | Tag world positions | Steel tape ±0.5 to 1 mm per reading [memory, unverified]; 6 distances by least squares | **0.5 to 1.0** | systematic per table |
| 2b | Same, if printer scale is trusted instead | 0.2 to 1 % scale [unverified] × 1100 mm | 2.2 to 11 | systematic; **do not use** |
| 3 | Residual lens distortion | HAL-corrected, uncalibrated: guess 0.1 to 0.3 % of field radius 0.74 m | 0.7 to 2.2 | systematic, radial |
| 3b | Same, after one-off calibration | 0.2 to 0.5 px RMS reprojection × 0.448 | 0.1 to 0.2 | |
| 4 | Rolling shutter under hand motion | 0.5°/s gate: 0.00873 × 0.025 × 1270 | ≤ 0.3 | random per photo |
| 5 | Tag paper lift (0.1 mm) | 0.1 × 0.92/1.27 | 0.07 | |
| 6 | Rectification resampling | ≤ 0.25 px at 0.5 mm/px raster | 0.1 | |
| **A** | **Camera chain, RSS** (1 = 0.2, 2 = 1.0, 3b = 0.3, 4 = 0.3, 6 = 0.1) | √(0.04 + 1 + 0.09 + 0.09 + 0.01) | **≈ 1.1** | worst case by sum ≈ 1.9 |
| A' | Camera chain, uncalibrated (3 = 2.0) | √(0.04 + 1 + 4 + 0.09 + 0.01) | ≈ 2.3 | worst case ≈ 3.6 |
| 7 | Cloth thickness (0.5 mm) parallax | 0.5 × r/H = 0.5 × 0.587 | 0.3 (UW 0.47) | outward at periphery |
| 8 | **Lifted or curled edge**, 3 mm | 3 × 0.587 | **1.8** (UW 2.8; oblique far edge 3 × tan 57° = 4.7) | **outward = unsafe** |
| 9 | Interior wrinkle, 5 mm high, 50 mm wide | displacement 5 × 0.587 = 2.9 at the corner; hidden length ≈ 8h²/(3w) = 8 × 25 / 150 = 1.3 | 1.3 to 2.9 | mostly cloth under-measured = safe |
| 10 | Outline segmentation | 1 to 2 px. At a 1024-px mask over 1.47 m (1.44 mm/px): 1.4 to 2.9. At full-res edge refinement (0.45 mm/px): 0.5 to 0.9 | **0.5 to 0.9 if refined**, 1.4 to 2.9 if not | either |
| **B** | **Camera + cloth, flat matte cotton**, edges smoothed by hand (8 = 1 mm lift → 0.6; 10 = 0.7) | √(1.1² + 0.3² + 0.6² + 0.7²) | **≈ 1.5** | worst case ≈ 2.5 to 3 |
| 11 | Tape reading when marking | ±0.5 to 1 | | marking chain |
| 12 | Tape accuracy | EU class II steel ±(0.3 + 0.2 L) mm → ±0.5 at 1 m [memory, unverified]; cloth tapes worse | 0.5 to 2 | |
| 13 | Chalk line width | 1 to 3 mm (sceptic, trade knowledge, unverified); ±0.5 to 1.5 about the line centre | 0.5 to 1.5 | |
| 14 | Cloth shift or bias stretch during marking | handling; unbounded on bias | 1 to 5+ | |

Literature anchor: a lab paper reports 0.052 mm RMS over about 24 × 18 cm with an industrial camera and a rigid ceramic checkerboard (sceptic, [page read] https://www.ncbi.nlm.nih.gov/pmc/articles/PMC11945749/). That is about 1/4600 of the field (estimate: 0.052 / 240). Our camera chain at about 1.1 mm over 1.47 m is about 1/1300 of the field (estimate: 1.1 / 1470). That is a reasonable phone-and-paper discount from a lab rig. No published study found that measures phone homography in mm on a 1 m-plus field [snippet, one search].

### 5.3 What guard band is realistic

- **The guard band covers rows A + 7 to 10**: what the photo gets wrong about the cloth. Estimate: 1.5 mm typical, 2.5 to 3 mm worst, so **guard = 2 × 2.5 to 3 = 5 to 6 mm per side**. Round to the 5 mm grid: 5 mm if the measured worst is ≤ 2.5 mm, 10 mm (two cells) if it is ≤ 5 mm, and shrink the field or refuse if it is worse.
- **Rows 11 to 14 (marking)** happen after the decision. They belong to the seam allowance and to the tape-offset rounding (round offsets *inward* to the nearest 5 mm), not to the guard band. Say so in the deck. Otherwise the guard band silently grows to 10 mm or more and the product refuses everything.
- Rasterising the outline at 5 mm, counting a cell as cloth only if it is fully inside, is already conservative by up to one cell. Do not double-count it as guard.

---

## 6. Moved-cloth detection and re-registration

**Key point: tags are on the table, instructions are on the cloth.** Rectification puts every photo into the same table coordinates, which cancels the phone's pose. What is left is cloth motion: rigid slide or rotation (harmless to tape-offset instructions, which are measured from the border and selvedge) or deformation (harmful: skew, a corner folded back, stretch).

| Option | Works on | 3-day cost | Verdict |
|---|---|---|---|
| Cloth-to-tag offset (outline centroid and angle against the plan) | all cloth | hours | **Use** as the first, cheap motion signal |
| Rigid alignment of outline masks: ECC (`findTransformECC`, `MOTION_EUCLIDEAN`) on the distance transform of the mask at 2 mm/px, or ICP on contour points | plain and printed | half a day | **Use** for the deformation residual |
| ORB or AKAZE + RANSAC (Euclidean) on the rectified texture | prints | half a day | optional refinement on prints; fails on plain cloth |
| XFeat (CVPR 2024, real-time on a laptop CPU, 64-D descriptors) [snippet] https://arxiv.org/abs/2404.19174; Apache-2.0 [page read, GitHub API] | prints, low texture | 1 to 2 days with an ONNX or LiteRT export; no official mobile export at the time of the README [snippet] | roadmap |
| SuperPoint + LightGlue (LightGlue Apache-2.0 [page read, GitHub API]; SuperPoint weights carry a non-commercial licence [memory, unverified]) | everything | heavy | no |
| Phone motion sensors | phone, not cloth | n/a | no (the sceptic is right) |

**Recommended flow (3-day build).** Re-photo → rectify → new outline → align the plan outline to the new outline (centroid + principal-axis initialisation, then ECC or ICP) → compute the **residual** (95th-percentile boundary distance after alignment).

- Residual ≤ guard/2 (2.5 mm): "cloth moved but unchanged". Instructions stay valid; transform the overlay.
- Residual > guard/2: "cloth has shifted shape; re-planning". Re-run the layout on the new outline.
- A new cut or flaw always re-plans anyway.

This also implements the plan's "cloth dragged" test with a measurable pass criterion.

---

## 7. Classic-CV components

All of these run on the rectified metric raster, so lengths are in mm with no perspective.

**Cloth outline and existing cut-outs (AI-off baseline).** On the dark matte mat: convert to Lab; the cloth is pixels far from the mat colour in L or chroma (Otsu on the distance to the mat's median Lab, sampled from a ring just inside the tag hull); morphological close of 2 mm; largest component = cloth. Cut-outs = interior holes (the mat shows through); notches = concavities of the outer contour. Then **refine the boundary at full resolution**: search along contour normals for the maximum gradient, giving sub-pixel edges at 0.45 mm/px. This refinement should also post-process the AI segmenter's mask (tell the AI researcher), because a 1024-px mask alone costs 1.4 to 2.9 mm (row 10). Failure case: very dark cloth on the dark mat. Detect it from the preview statistics and ask the tailor to turn the mat over (white back side) or lay a white sheet.

**Should the kit include a mat?** Yes. It is cheap, it makes the AI-off path real, it controls glare from glossy tables and it hides wood grain. Specify matte, not glossy vinyl. Roadmap: a printed dot-lattice mat (white dots at 20 mm pitch on black). The cloth is where dots are missing, whatever its colour, and the visible dots add dense metric references around the cloth edge (Cricut-style mats are the precedent [memory, unverified]).

**Print repeat (regular prints).**
1. Take a window of about 400 × 400 mm at 1 mm/px inside the cloth, away from the border band (from the step below).
2. Flatten illumination: divide by a 50 mm Gaussian blur. Use the L channel, or the gradient magnitude for low-contrast prints.
3. Autocorrelation through the FFT (Wiener–Khinchin: IFFT of |FFT|²), mean-subtracted and normalised, with a Hann window.
4. Peaks: non-maximum suppression with a 5 mm radius and sub-pixel parabolic refinement.
5. Lattice: v1 = shortest strong peak; v2 = shortest non-collinear strong peak. Accept if at least 6 integer combinations a·v1 + b·v2 land within 2 mm of detected peaks and the peak height ratio is ≥ 0.3 (starting value, estimate). This handles half-drop repeats (v2 ≈ ½v1 + v⊥) naturally.
6. Phase, meaning where the motif sits (needed for matching across a seam): cross-correlate a one-repeat template with the strip on each side of the proposed seam.
7. On low confidence, refuse and ask for manual entry. The build plan already has this fallback.

**Border band along the selvedge.**
1. Find the straight selvedge segment: RANSAC line on the outline; the tailor confirms which edge.
2. Build features as a function of distance d from that line: Lab mean and a texture energy (local standard deviation or Gabor magnitude), **averaged along the edge direction**. Averaging over 1 m of edge gives high SNR.
3. Change-point detection on the 1-D profile (largest step in a piecewise-constant fit, or a two-segment least-squares split within the first 300 mm) gives the inner boundary of the band. Validate that the boundary is parallel to the selvedge within 3 mm along its length.
4. Pallu and cross-borders: repeat for the end edges.

**Grain direction.** Thread pitch is 0.25 to 0.42 mm (estimate: 25.4 / 100 and 25.4 / 60 threads per inch). The Nyquist limit at 0.448 mm/px is 0.9 mm, so **threads are not resolvable** in the overview photo. Define the lengthwise grain as parallel to the selvedge line, which is its trade definition, and show it. Roadmap: a close-up "grain check" photo at 10 cm with a sticker tag in view, FFT of the weave to get the thread angle relative to the tag, which flags off-grain prints and skewed weft.

---

## 8. Marking guidance options

| Option | How | Accuracy (estimate) | Ergonomics | 3-day / Final feasibility |
|---|---|---|---|---|
| **Tape offsets** (current plan) | "Back piece: corner at 120 mm from the selvedge, 45 mm inside the border" on screen and spoken; tailor marks with the tape and L-square | Rows 11 to 14: about 1 to 3 mm, plus handling | Matches how tailors already work; phone can lie on the table | **Round 2 primary** |
| **Close-range AR dot guidance** | 2 or 3 sticker tags (40 mm) on the cloth near the piece; the overview photo registers them into the plan (≤ 1 mm, row A). At 0.4 m the main camera sees 0.58 × 0.43 m at 0.45 mm/px in a 1280 preview. Per-frame homography from the visible stickers projects target dots. The tailor puts the chalk tip on each dot, then joins dots with the scale | Sticker registration about 0.7 to 1 mm. Per-frame jitter: 0.3 px × 0.45 = 0.14 mm per corner, roughly doubled by extrapolating 300 mm from tags 200 mm apart. Total ≈ **1 to 1.5 mm**. With one sticker in view: about 1.5 to 3 mm (estimate: 0.14 × 300/40 × ~2) | One hand holds the phone, one chalks. Dots, not traced lines. The hand must not cover the stickers | **Feasible for the Final** as the wow: the detector already exists; about 1 day of overlay and UX on top. Gate: if fewer than 2 stickers are visible, grey the dots out and say "show me two stickers" |
| AR from the table tags only | Table tags at 1.3 m spacing are out of view at chalk distance in the middle of the cloth | n/a in the interior | | Only near the edges, with marker rails |
| ARCore world tracking | VIO drift of 1 to 2 % of travel [memory, unverified] means 10 to 20 mm over 1 m | Not metrology | | No. Use only as a smoothing prior between tag sightings |
| Second-screen mirroring | Overhead phone casts to a tablet or TV | Same as the photo | Needs a second device and a stand; the build plan dropped the stand | Fallback only |
| **Chalk-check photo** | After marking, a fresh overview photo; detect chalk lines on plain cloth (thin bright ridge filter on L); compare to plan lines; highlight deviations > guard | about 1 to 2 mm on plain cloth | One extra photo | **Do it in the Final** on plain cloth only; it closes the "never unverified" loop |

**Recommendation:** tape offsets for Round 2. For the Final: AR dot guidance with stickers, plus the chalk-check photo on plain cloth. The tailor can see the screen in both because the phone is held at chest height, which answers kill-shot 3 for marking too.

---

## 9. Measurement protocol (Day 1 on any phone; repeat in Hours 0 to 4 on the iQOO 16)

Equipment: 1 m steel rule (EU class II or better, mm graduations), steel tape, L-square, matte cotton test cloth, the kit, a tripod or stool for a fixed-pose reference shot, flaw stickers.

**Test 0. Survey and print check.** Measure the 100 mm bar on every tag sheet (reject if off by more than 0.5 mm). Survey the six tag distances. Record the survey RMS.

**Test 1. Straight-edge distortion.** Steel rule across the frame through the centre, the four edges and both diagonals. Fit lines on the raw still; record the maximum deviation in px. Decision: calibrate or not.

**Test 2. Optics chain (steel rule).** Put two small 20 mm 36h11 "probe" tags with crosshairs on the rule, centred on graduations 100 and 900 mm (alignment ±0.3 mm by eye with a loupe, estimate), so the measurement is automatic and not limited by hand-picking. Ten placements of the rule: 2 along each long edge, 2 along each short edge, 2 diagonals, 1 through the centre, 1 near a tag. Three capture poses: main near-nadir at about 1.1 to 1.3 m; main tilted 20 to 25°; ultrawide at 0.8 m. Three repeats per pose with the phone re-held. That is 10 × 3 × 3 = 90 measurements. Error = measured distance − 800.0 mm. Also record the per-tag size and position residuals and the logged camera settings.

**Test 3. Cloth chain.** Matte cotton about 1.1 × 1.0 m. Mark 8 points with pins or fine crosses at steel-rule positions relative to the selvedge corner (use the L-square). Measure them from the photo relative to the detected selvedge corner. Run three cloth states: flat, one edge deliberately lifted 3 mm, one 5 mm interior wrinkle.

**Test 4. Outline.** Cut a cotton rectangle and measure it with the steel rule at 4 sections each way (e.g. 800 × 600 mm). Compare with the app's outline widths at the same sections: AI path, AI-off path, and with and without full-res refinement.

**Test 5. End to end.** The app gives tape offsets for 5 points; a tailor marks them; measure the actual positions with the steel rule. Report separately; do not feed this into the guard band.

**Report:** median, 95th percentile and maximum of |error| per test and pose; the guard band chosen = 2 × max of Tests 2 + 3 (flat state) for the chosen pose. Report the lifted-edge state separately as the reason for the incidence gate. Quote only measured numbers in the deck, as the build plan already requires.

---

## 10. Risks and open questions

| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| Tags printed with fit-to-page or a scaled printer | High | 5 to 66 mm scale error | 100 mm check bar, per-tag size check, steel-tape survey; refuse on mismatch |
| Tag sheets lifting or curling | Medium | 0.5 to 3 mm | Tape all four sides; per-tag size and position check refuses the photo |
| Oblique capture with lifted cloth edges | High | Wrong "fits" (outward error) | 40° incidence gate; smooth edges by hand; guard from Test 3 |
| Segmenter mask at low resolution | High | 1.4 to 2.9 mm | Full-res boundary refinement |
| iQOO 16 HAL quirks (distortion keys missing, still capped, vivo processing) | Medium | Hours lost at the Final | Hour-0 characteristics dump; straight-edge test; ChArUco sheet in the bag |
| Dark cloth on the dark mat | Medium | AI-off outline fails | Reversible mat; detect from preview |
| 36h11 cells too small in shaky preview | Low | Slow lock | 120 mm tags; analysis at 1280×960 |
| Glare on silk and zari | High on those fabrics | Outline and print errors | Out of scope for measured tests (plan already says so); tilt, diffuse light, clipping check |
| OpenCV 5.x API moves | Low if pinned | Build breaks | Pin 4.14.0 |
| ARCore not available on the Indian iQOO 16 | Unknown | Only matters if ARCore is used | Do not depend on it. The ARCore list shows "iQOO 16 – Supports Depth API" only in the section following the vivo app-store (China distribution) heading, while the global section lists iQOO 15R and 15T [page read] https://developers.google.com/ar/devices. Check with `ArCoreApk.checkAvailability` on the loaner. |

**Marker-free and lower-friction references, ranked for the roadmap** (accuracy over a 1.1 m field, then shop practicality):

| Rank | Reference | Accuracy over 1.1 m (estimate) | Practicality |
|---|---|---|---|
| 1 | Surveyed paper tags or marker rails taped to the cutting table | 1 to 2 mm | High once set up; zero per-order effort |
| 2 | Calibration or cutting mat with printed grid and tags at its border | 1 to 2 mm if the print is accurate (unverified) | Medium: a cost, and the cloth hides the grid. Boutiques may already own one |
| 3 | Tailor's 1 m steel rule or L-square with clip-on tags at known graduations | 1 to 2 mm along the rule; 2 to 4 mm across it (needs ≥ 2 non-collinear rule placements or an L-square for the 4-point requirement) | High: every shop has one. Good wedge for a "no printing" mode |
| 4 | A4 sheet as the only reference | ISO 216 tolerance ±2 mm on 297 mm [snippet] https://www.cl.cam.ac.uk/~mgk25/iso-paper.html; real sheets range 208–212 × 295–299 mm [snippet]. 0.7 % scale, extrapolated to 1.1 m: ±7 mm (estimate: 2/297 × 1100 = 7.4) | High, but too inaccurate for fits |
| 5 | ARCore plane + Depth API | cm-level. One study: mean absolute error 23 to 30 cm on a room scene against LiDAR [snippet] https://arxiv.org/pdf/2204.01693; Google recommends 0.5 to 5 m [snippet] | High, but useless for mm |
| 6 | Dual-camera stereo | Baseline of about 1 to 2 cm, so depth error at 1 m is cm-level [memory, unverified] | n/a |
| 7 | ToF | About 1 % of range, i.e. about 10 mm at 1 m [memory, unverified]; no ToF on the iQOO 16 per spec leaks [snippet] | n/a |

**Open questions**
1. Does the team accept a one-time **table survey with a steel tape** as part of setup (D3)? It is the single biggest accuracy lever.
2. Which capture posture wins on Day 1 (near-nadir main at about 1.1 to 1.3 m, or tilted main)? It decides whether the 40° gate is livable for a 1.1 × 1.0 m cloth or whether the field must shrink.
3. Is a dark mat acceptable to the tailors interviewed, or do they cut on a white sheet? Most tailors' tables are wooden or covered with cloth [unverified].
4. Who owns the full-res boundary refinement: the vision role (classic CV) or the AI role (post-processing the segmenter)? It is about 2 mm of the budget.
5. Do we commit to AR dot guidance for the Final (about 1 day) or only the chalk-check photo (about half a day)?
6. iQOO 16 main-camera focal length is inferred as 24 mm equivalent, not stated [snippet]. Confirm from `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` and the sensor size on the loaner.

---

## 11. Sources

Method: 12 web searches, 6 page reads through gstack's headless browser (`$B`; Aside not installed), 4 GitHub API or Maven reads. docs.opencv.org returned a Cloudflare challenge in the browser and HTTP 403 to WebFetch, so OpenCV API facts come from the source headers on GitHub instead. No files downloaded.

| Source | Used for | Tag |
|---|---|---|
| https://repo1.maven.org/maven2/org/opencv/opencv/maven-metadata.xml | OpenCV Maven versions (4.14.0, 5.1.0) | page read |
| GitHub opencv/opencv `modules/objdetect/include/opencv2/objdetect/aruco_detector.hpp` (4.x, 5.x), `aruco_dictionary.hpp` (5.x), module list (5.x) | ArUco API, refinement modes, dictionary Hamming distances, 5.x module layout | page read (GitHub API) |
| GitHub API licence fields: opencv/opencv, cvg/LightGlue, verlab/accelerated_features, AprilRobotics/apriltag | Licences | page read |
| https://developer.android.com/reference/android/hardware/camera2/CaptureRequest | DISTORTION_CORRECTION_MODE semantics and default | page read |
| https://developers.google.com/ar/devices | vivo and iQOO ARCore and Depth support; iQOO 16 entry | page read |
| https://developer.android.com/jetpack/androidx/releases/camera | CameraX 1.6.1 stable, 1.7 alphas | snippet |
| https://groups.google.com/a/android.com/g/camerax-developers/c/UhxcMLK89lQ ; https://forum.developer.samsung.com/t/unable-to-get-64mp-image-using-camerax/20262 | CameraX still-size caps | snippet |
| https://community.latenode.com/t/how-to-access-full-resolution-photos-from-vivo-x60-pro-using-camera2-api/28635 | vivo locks high-res modes | snippet |
| https://forum.developer.samsung.com/t/camera2-ultra-wide-lens-image-distortion-correction/21597 | Ultrawide distortion via Camera2 | snippet |
| https://www.gizchina.com/iqoo/iqoo-16-camera-details-officially-confirmed-ahead-of-september-29-launch ; https://www.tilifony.com/mobiles/vivo/iqoo-16/camera | iQOO 16: 50 MP OV50Q 1/1.3", OIS; UW 15 mm | snippet |
| https://opencv.org/opencv-4-7-0/ | ArUco moved to objdetect in 4.7 | snippet |
| https://phoronix.com/news/OpenCV-5.1-Released | OpenCV 5.1 | snippet |
| https://link.springer.com/10.1007/s10846-020-01307-9 | Kalaitzakis fiducial comparison exists | snippet |
| https://arxiv.org/pdf/1908.01450 | TopoTag benchmark recalls | snippet |
| https://arxiv.org/pdf/2606.27566 | AprilTag detection vs viewing angle | snippet |
| https://arxiv.org/abs/2404.19174 ; https://github.com/verlab/accelerated_features | XFeat | snippet |
| https://arxiv.org/pdf/2604.10805 | Homography ground-plane error vs distance | snippet |
| https://api.crossref.org/works/10.3390%2FS23020728 | Smartphone calibration stability | snippet |
| https://www.ncbi.nlm.nih.gov/pmc/articles/PMC11945749/ | Lab planar-measurement accuracy (via the sceptic's note) | page read by sceptic, not re-read |
| https://support.papercut.com/hc/en-us/articles/8931159406991-Paper-Size-Tolerance ; https://www.cl.cam.ac.uk/~mgk25/iso-paper.html | A4/Letter difference, ISO 216 tolerance | snippet |
| https://arxiv.org/pdf/2204.01693 ; https://developers.google.com/ar/develop/unity/depth/overview | ARCore depth accuracy | snippet |
| Memory, unverified | Sub-pixel corner accuracy, Laplacian threshold, tape classes, VIO drift, ToF accuracy, BoofCV, MarkerMapper, SuperPoint licence, Hartley normalisation in OpenCV, quad-Bayer resolution | memory, unverified |
