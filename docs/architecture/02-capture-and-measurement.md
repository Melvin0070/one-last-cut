# Capture and measurement

Status: draft v1, 17 Dec 2026. Evidence: [R2 camera, measurement and classic CV](../research/R2-camera-measurement-cv.md) (main source), [R7 device and platform](../research/R7-device-platform.md) §3.3 and §6.3, [decision log](../decisions/decision-log.md) 0003, 0004, 0007, 0014, 0015, 0018, [user stories](../product/03-user-stories.md) E1 and E7. Contracts from [the system architecture](01-system-architecture.md).

Scope: `vision:capture`, `vision:rectify`, the stale-plan check (`StalePlanCheck`, implemented in `vision:rectify` on top of `core:geometry`), and the interfaces of the Final-only point guidance. Every number marked † is a starting threshold or an estimate from R2, not a measurement; the day-one protocol (section 8) replaces them.

## 1. Design in one paragraph

Six AprilTag 36h11 tags are taped flat around the cloth. Their centres are surveyed once with a steel tape, so no measurement depends on printer scale. The tailor holds the phone at an angle from the table's long edge; live gates on a 1280×960 analysis stream decide when the view is good and fire the shutter. The still gets its own homography from 24 tag corners to the surveyed layout, an audit of every tag's size and position, and either a refusal or a metric raster at 0.5 mm per px in the table frame. The base guard band is twice the worst error measured on the steel-rule test for this phone, table and posture, never below 5 mm. Before instructions are given after a pause, the new outline is aligned rigidly to the planned one: a slide is accepted, a change of shape is refused.

## 2. Marker kit

| Item | Specification |
|---|---|
| Tag family | AprilTag 36h11 (`DICT_APRILTAG_36h11`, minimum Hamming distance 11). Chosen over 4×4 because sari prints and checks are full of black-and-white squares (R2 §2.1) |
| Table tags | Ids 0 to 5, sheets T0 to T5. Detector whitelist is exactly {0..5}; any other id is ignored |
| Final sticker tags | Ids 20 to 39, 40 mm, removable label paper, sheets S1 to S3 (section 9 only) |
| Tag size | 120 mm outer black border, 8 cells of 15 mm |
| Sheet | A4 portrait, one tag centred, white quiet zone ≥ 20 mm round the tag |
| Sheet furniture | Large human-readable id ("T3"); crosshair through the tag centre, 0.3 mm mid-grey over the tag and black in the quiet zone, extended to all four sheet edges; a 100 mm check bar with 1 mm ticks; the line "Print at 100 %. This bar must measure 100 mm." |
| Placement | T0, T1, T2 along the near long edge (tailor's side), T3, T4, T5 along the far edge; T1 and T4 at the middles. All 30 to 50 mm clear of the cloth so every cloth point is interpolated inside the tag hull |
| Mat | Matte dark cotton or felt, about 1.5 × 1.3 m, under the cloth and inside the tag ring (0018, Proposed). Reversible white back for dark cloth |
| Optional | CAL sheet: ChArUco 7 × 5, 28 mm squares, glued to a flat board; used only if the lens check fails |

The app serves the kit as one PDF from the `kit` module (US-101), with a GUIDE page carrying the layout drawing and the eleven distances to record (and the four optional ones).

**Print instructions.** Matte 100 to 120 gsm paper. "Actual size / 100 %", never "Fit to page": A4-to-Letter fitting scales by about 6 %, which is 66 mm over 1.1 m (estimate, 1100 × 0.06). Measure each check bar with the steel rule; reject a sheet off by more than 0.5 mm.

**What not to do.**
- Do not mount tags on foam board or card: 5 mm of height moves the frame by about 3.6 mm at the periphery (estimate, 5 × 0.92 / 1.27).
- Do not leave any sheet edge loose; tape all four sides. A curled sheet fails the per-tag size check.
- Do not laminate or use glossy paper (glare under tube lights).
- Do not move a sheet after the survey. A moved sheet fails the position check and needs a new survey.
- Do not trust the printed size for anything longer than one tag.

## 3. One-time table survey (US-102)

**Distances.** Eleven steel-tape readings between tag centres, in mm, hooking the tape on the crosshairs. They form two braced quadrilaterals that share the middle pair T1–T4:

| # | Pair | Role |
|---|---|---|
| d1 | T0–T1 | left quad, near side |
| d2 | T1–T4 | left quad right side; shared with the right quad (cross distance of the middle pair) |
| d3 | T4–T3 | left quad, far side |
| d4 | T3–T0 | left quad, left side |
| d5 | T0–T4 | left quad diagonal |
| d6 | T1–T3 | left quad diagonal |
| d7 | T1–T2 | right quad, near side |
| d8 | T2–T5 | right quad, right side |
| d9 | T5–T4 | right quad, far side |
| d10 | T1–T5 | right quad diagonal |
| d11 | T2–T4 | right quad diagonal |

Why not along-edge distances alone: they cannot fix a middle tag's offset across the table. For three nearly collinear points, a tape error e on the long distances moves the middle point sideways by about sqrt(2 × L × e); with L = 600 mm and e = 0.5 mm that is sqrt(2 × 600 × 0.5) ≈ 24 mm (estimate). So each middle tag gets a cross distance (T1–T4) and diagonals to its neighbours.

**Solve.** Gauge fixed by the table frame: T0 = (0, 0), T1 = (x1, 0), with y towards the far side. Unknowns x1 and (x, y) for T2, T3, T4, T5: nine unknowns from eleven distances. Gauss–Newton least squares, initialised from a rectangle (T0–T1 and T3–T0 for the left quad, T1–T2 for the right). Two redundant distances, one per quad, so the residuals show which quad holds a bad reading.

```kotlin
data class SurveyInput(val distancesMm: Map<TagPair, Double>, val checkBarsMm: Map<Int, Double>)
fun solveSurvey(input: SurveyInput): SurveyResult  // Solved(centres, rmsMm, perDistanceResidualMm) | Refused(cause, action)
```

**Acceptance.** RMS of distance residuals ≤ 1.0 mm†. Otherwise refuse, naming the quad whose residuals are large ("Re-measure the left group: T0–T1, T1–T4, T4–T3, T3–T0, T0–T4, T1–T3"). If it still fails, the app asks for four more distances (T0–T2, T3–T5, T0–T5, T2–T3), making all 15 pairs with six redundant, and names the single reading that disagrees by leave-one-out. A check-bar reading off by more than 0.5 mm refuses with the percentage ("Sheet T4 is printed at 99.2 %; reprint at 100 %").

**Anchor photo.** The first gated photo after the survey does not place any tag; it only measures each tag's in-plane rotation θᵢ (median over three stills). These are then fixed. A survey is saved once, after its anchor photo is accepted, and is immutable after that. Rotations are needed so that each tag's four corners have world coordinates: cornerᵢₖ = centreᵢ + R(θᵢ)·(±60, ±60) mm.

**Stored per table** (Room, `orders`): survey id, creation time, the eleven readings (plus the four optional ones if asked for) and check-bar readings as typed, solved centres for T0..T5, θ₀..θ₅, survey RMS and per-distance residuals, anchor-photo hash, tag size 120 mm. Measured profiles are not part of the survey; they are separate append-only rows (section 7.2, 06 `measured_profile`).

## 4. Lens check and calibration

The homography absorbs focal length, principal point, OIS shift and focus breathing; only residual non-linear distortion hurts (R2 §3.2).

- At session start read `DISTORTION_CORRECTION_AVAILABLE_MODES`. If HIGH_QUALITY is available, request it through Camera2Interop (FAST is documented as possibly equal to OFF). Log the mode returned in each `CaptureResult`.
- **Straight-edge test**, once per phone (protocol test 1): the 1 m steel rule through the centre, near each edge and on both diagonals; fit a line to the rule's edge in the raw still (sensor orientation); record the maximum deviation.
- Deviation ≤ 1 px (about 0.45 mm†): no calibration. Above: ChArUco calibration, 20 to 30 views at 0.4 to 0.6 m, same lens and zoom 1.0, model k1, k2, p1, p2, in sensor orientation at the output size. Corner points are then undistorted before the homography; the raster is not re-undistorted twice.
- Re-run the test whenever the device, the camera id or the zoom ratio changes. The ultrawide is not used in version 1.

## 5. Capture session (`vision:capture`)

### 5.1 CameraX configuration

| Setting | Value | Note |
|---|---|---|
| Library | CameraX 1.6.1 unless the repository decision fixes another (0004) | |
| Camera | Default back (main), zoom ratio 1.0, flash off, no Extensions | Multi-frame HDR and night can warp locally |
| Preview | 4:3, matched to analysis aspect | |
| ImageAnalysis | YUV_420_888, 1280×960, `STRATEGY_KEEP_ONLY_LATEST`, processed at ≤ 15 Hz on the Camera dispatcher | Only the Y plane is used for tags |
| ImageCapture | `CAPTURE_MODE_MAXIMIZE_QUALITY`, JPEG 95, highest 4:3 size offered (≈ 12 MP expected; vendors cap third-party stills, R7 §3.3) | In-memory callback; pixels kept in sensor orientation, `rotationDegrees` stored |
| Focus and metering | Continuous AF; `FocusMeteringAction` (AF + AE) at the cloth centroid once tags lock | |
| Exposure compensation | −0.3 EV, stepping to −0.7 EV while the glare gate fails† | Clipped highlights grow the outline outward (unsafe) |
| Metadata read | `DISTORTION_CORRECTION_MODE`, `LENS_FOCUS_DISTANCE`, exposure time, ISO, OIS mode, focal length, `LENS_INTRINSIC_CALIBRATION` if present | Logged with every still |
| Lifetime | Bound only while the capture screen is visible; unbound after the still is taken and on `onPause`; never held while speech plays (R7 §6.3) | Principle 5 |

**Intrinsics for incidence only.** `LENS_INTRINSIC_CALIBRATION` if present, scaled to the analysis size; else f_px = focal_mm × width_px / `SENSOR_INFO_PHYSICAL_SIZE`.width with the principal point at the centre; else a 24 mm-equivalent assumption. The source used is logged.

### 5.2 Analysis stream, per processed frame

1. Detect tags on the Y plane (`ArucoDetector`, whitelist 0..5, `CORNER_REFINE_SUBPIX`).
2. If ≥ 4 tags: homography H_a from their corners to the survey; layout consistency: every detected tag maps within 2 mm† of its surveyed centre, else it is discarded as a false or moved detection.
3. Pose from H_a and K (below); incidence over the evaluation hull.
4. Warp a 10 mm/px table-frame thumbnail of the tag hull; cloth mask by Lab distance from the mat's median colour (sampled in a ring inside the hull); exposure, glare and coverage on it.
5. Sharpness inside tag regions; gyro rate from the sensor listener.

Budget: 1 to 5 under 60 ms per frame on a mid-range phone (estimate, to be measured). No model runs on preview frames.

### 5.3 Pre-shutter gates

Order is also the priority for what is said: only the first failing gate is spoken, at most once every 3 s; all failing gates show as chips.

| # | Gate | Method | Start threshold† | Cause shown and spoken | Action |
|---|---|---|---|---|---|
| C1 | Markers | Whitelisted tags passing the layout check; apparent size √area | ≥ 5 of 6 found, each ≥ 50 px across | "Marker T3 is hidden" / "Markers too small" | "Move the cloth or your hand off T3" / "Come closer" |
| C2 | Coverage | Cloth mask inside the tag hull, margin in table mm | ≥ 20 mm on all sides | "Cloth reaches past the markers on the left" | "Pull the cloth in", or "Mark as partial" (US-107) |
| C3 | Viewing incidence | Max angle between camera ray and table normal over the evaluation hull | ≤ 40° | "Angle too steep at the far edge" | "Raise the phone" or "Step closer to the table" |
| C4 | Tilt (coaching only) | Rotation vector: optical axis to vertical | ≤ 30°, never blocks | "Phone tilted a lot" | "Point the phone more downward" |
| C5 | Exposure | Median Y of cloth | 60 to 200 | "Too dark" / "Too bright" | "Turn on the light" / "Move out of direct light" |
| C6 | Glare | Share of cloth pixels with Y ≥ 250; largest clipped blob | < 1 %; no blob > 15 × 15 mm | "Shine on the cloth" | "Tilt the phone a little" or "Shade the light" |
| C7 | Stillness | Gyro magnitude over the last 300 ms | < 0.5°/s | "Moving" | "Hold still" |
| C8 | Sharpness | Variance of the Laplacian in tag regions, normalised by tag contrast; or 10–90 % edge width across tag borders | var > 100 (rule of thumb, unverified); edge width ≤ 2.5 px | "Blurred" | "Hold still; wipe the lens" |

**Viewing incidence.** With K known, M = K⁻¹H_a; λ = 1/‖m₁‖; r₁ = λm₁, r₂ = λm₂, r₃ = r₁ × r₂, t = λm₃; R re-orthonormalised by SVD; camera centre C = −Rᵀt in table mm, sign chosen so C_z > 0. For a table point P, θ(P) = atan(‖C_xy − P‖ / C_z). Because ‖C_xy − P‖ is convex in P, the maximum over a convex region is at a vertex, so θ is evaluated at the vertices of the convex hull of the cloth mask. Without a cloth mask (no mat, or dark cloth), the hull of the tags' inner corners is used instead: an upper bound, so the gate stays conservative.

**Auto-shutter rule.** C1, C2, C3, C5, C6, C7 and C8 all pass on every processed frame for 0.5 s continuous; then a vibration and a click sound, and `takePicture`. Any failing frame resets the timer. A manual shutter button is always present; a manual still is still audited by `rectify` and carries `manualShutter = true` in the log. In partial mode C2 is relaxed on the declared edges only (section 6.6).

**Still post-check in `capture`.** None beyond reading the result metadata; the audit belongs to `rectify`. `capture()` returns `Refused(cause, action)` only for camera errors, user cancel, or a gate timeout (no lock in 60 s: "The phone cannot see the markers; check the lighting and that all six sheets are in view").

## 6. Rectification (`vision:rectify`)

### 6.1 Detection and correspondence
- Full-resolution still, grey, sensor orientation. `ArucoDetector` with `DICT_APRILTAG_36h11`, `CORNER_REFINE_APRILTAG` (fallback `SUBPIX`, 5×5 window), refinement defaults (30 iterations, 0.1 accuracy). OpenCV 4.14.0, pinned (R2 D1).
- Duplicate ids: keep the instance consistent with the layout. Fewer than 5 of 6 tags: refuse.
- If a calibration exists, undistort the 2-D corner points only.
- Correspondences: 4 corners × up to 6 tags = 24 image points ↔ world corners from section 3.

### 6.2 Estimation and refinement
1. **Centre-only homography H_c** from projective tag centres (intersection of each tag's diagonals) to surveyed centres. It does not use printed size, so through H_c each tag's four edge lengths measure the print scale sᵢ.
2. **Corner homography H** with `findHomography(USAC_MAGSAC, 1 px)`, then Levenberg–Marquardt on inliers minimising reprojection in px. Points are normalised (OpenCV does this internally per R2, unverified; our own check recomputes the residual explicitly).
3. All tags must be inliers; an outlier tag is a refusal naming it, not a silent drop.

### 6.3 Per-photo audit and refusal thresholds (US-104, US-105)

| Measure | Definition | Refuse above† | Cause and action |
|---|---|---|---|
| Print scale | sᵢ: tag edge lengths through H_c / 120 mm | All tags off in the same sense by > 0.5 % | "Markers printed at 94.1 %; reprint at 100 %" |
| Per-tag size | Each of the four edge lengths through H vs 120.0 mm | > 0.5 % (0.6 mm) on any edge | "Marker T2 is not flat; tape its edges down" |
| Per-tag position | ‖H(detected centre) − surveyed centre‖ | > 1.0 mm | "Marker T4 has moved; put it back or re-survey" |
| Held-out marker | A marker's centre vs where the other five put it | > 2.0 mm, and a corner > 1.0 px out | "Marker T3 does not agree with the other markers" |
| Marker shape | Corner error after the marker's own mean shift is removed: worst corner, and RMS over all corners | > 1.0 px, > 0.7 px | "Marker T3 does not agree…" / "Photo not consistent; retake" |
| Incidence | Max θ over the cloth hull from H and K | > 40° | "Angle too steep; retake from closer" |

Marker shape replaced a plain 0.7 px RMS and 1.0 px corner limit, which refused tables that the survey accepts (decision 0028, proposed). The limits are `StillTolerance.PROPOSED` and are set by section 8, tests 0 and 2.

`MeasurementAudit` carries: per-tag sᵢ, four edge errors in mm, centre residual in mm, RMS px, tags used, max incidence, intrinsics source, distortion mode. No raster is produced from a refused still (US-104).

### 6.4 Output rasters
- **Vision raster**: the still warped into the table frame at 0.5 mm per px over `tableBounds` (the hull of tag inner corners plus 10 mm), about 2940 × 2740 px for a 1.47 × 1.37 m field (estimate). `warpPerspective` with INTER_LINEAR, since the source is about 0.45 mm per px and the scale change is near 1. All edge work runs on the in-memory raster at capture time. The stored copy is a content-addressed blob (JPEG quality 90, 06 section 2.6), for display, re-check and audit; it is `RectifiedPlan.imageRef`. Coarser copies for models and the repeat search are made by `reading` with INTER_AREA.
- **Layout grid**: not a raster from `rectify`. The 5 mm grid is built by `core:solver` by conservative rasterisation of the confirmed `ClothRecord` polygons in the cloth frame. `rectify` only guarantees that the raster's mm scale is exact (`mmPerPx` = 0.5).

### 6.5 Coordinate frames

| From → to | Transform | Owner |
|---|---|---|
| Image px → table mm | H (3×3 projective), estimated per still | `rectify` |
| Table mm → image px | H⁻¹ | `rectify`, preview overlays |
| Table mm → raster px | u = (x − x_min)/0.5, v = (y_max − y)/0.5; pixel centres at half-integers; far side at the top of the screen | `rectify` |
| Table mm → cloth mm | Euclidean isometry (rotation, translation, and a reflection flag when the confirmed edges form a left-handed pair), from the confirmed reference corner and selvedge direction | `reading` (after confirmation); used by `solver`, guidance |
| Cloth mm → table mm | inverse of the above; re-estimated after a Slid result | stale-plan check |

`ClothRecord` geometry is held in the table frame of its photo; the cloth frame is derived from it.

### 6.6 Partial capture (US-107)
The tailor declares partial and names the edges where the cloth runs past the tags. On those edges the coverage gate is waived; the usable cloth is clipped to the tag hull minus 20 mm, the clip line is marked as a non-physical edge that no piece may use as fold, selvedge or border, and `RectifiedPlan.partial = true`. Nothing outside the tag hull is ever measured (extrapolation error grows quickly, R2 §2.2).

## 7. Error budget and the guard band

### 7.1 Budget (R2 §5.2; position error on the cloth plane, main camera near nadir at 12 MP; all estimates until section 8 is run)

| # | Source | Size, mm | Basis | Direction |
|---|---|---|---|---|
| 1 | Tag corner localisation | 0.02 to 0.09 (0.2 with mild blur) | 0.05 to 0.2 px sub-pixel (unverified) × 0.448 mm/px; 24 points | random |
| 2 | Surveyed tag positions | 0.5 to 1.0 | steel tape ±0.5 to 1 per reading (unverified), least squares | systematic per table; either |
| 2b | Printer scale trusted instead | 2.2 to 11 | 0.2 to 1 % × 1100 | not used |
| 3 | Residual distortion, HAL-corrected | 0.7 to 2.2 | guess 0.1 to 0.3 % of 0.74 m radius | radial, either |
| 3b | After calibration | 0.1 to 0.2 | 0.2 to 0.5 px × 0.448 | either |
| 4 | Rolling shutter at the 0.5°/s gate | ≤ 0.3 | 0.00873 rad/s × 0.025 s × 1270 mm (readout unknown) | random |
| 5 | Tag paper lift 0.1 mm | 0.07 | 0.1 × 0.92/1.27 | either |
| 6 | Resampling | 0.1 | ≤ 0.25 px at 0.5 mm/px | random |
| A | Camera chain RSS (1 = 0.2, 2 = 1.0, 3b = 0.3, 4 = 0.3, 6 = 0.1) | ≈ 1.1; sum ≈ 1.9 | √(0.04 + 1 + 0.09 + 0.09 + 0.01) | |
| A' | Uncalibrated (3 = 2.0) | ≈ 2.3; sum ≈ 3.6 | √(0.04 + 1 + 4 + 0.09 + 0.01) | |
| 7 | Cloth thickness 0.5 mm | 0.3 | 0.5 × r/H, r/H = 0.587 | outward: **unsafe** |
| 8 | Lifted edge 3 mm | 1.8 (oblique far edge up to 4.7) | 3 × 0.587; 3 × tan 57° | outward: **unsafe** |
| 9 | Interior wrinkle 5 mm × 50 mm | 1.3 to 2.9 | hidden length 8h²/(3w); displacement 5 × 0.587 | mostly cloth under-measured: safe |
| 10 | Outline, full-res refined / unrefined | 0.5 to 0.9 / 1.4 to 2.9 | 1 to 2 px at 0.45 / 1.44 mm/px | either |
| B | Camera + flat matte cotton, edges smoothed (8 → 0.6, 10 → 0.7) | ≈ 1.5; worst ≈ 2.5 to 3 | √(1.1² + 0.3² + 0.6² + 0.7²) | |
| 11–14 | Tape reading, tape class, chalk width, handling | 0.5 to 5+ | R2 rows 11 to 14 | marking chain: in the seam allowance, not the guard |

The 40° gate exists for row 8: at 40°, a lift of h mm moves the edge outward by up to 0.84 h.

### 7.2 Base guard band (0007)
- From the protocol: e_max = maximum |error| over test 2 (steel rule) and test 3 in its flat state, for the posture chosen.
- Base guard = 2 × e_max, rounded up to the 5 mm grid, minimum 5 mm: e_max ≤ 2.5 mm gives 5 mm; 2.5 < e_max ≤ 5 mm first triggers a tighter posture or a 35° gate and a re-run (0004), and only if that fails gives 10 mm with a decision record; e_max > 5 mm: measurement is not offered on that phone and table.
- Stored as a measured profile keyed by (device model, camera id, posture) within a survey, with the raw sheet; posture is NEAR_NADIR or TILTED. The profile hangs off the survey, so the survey id is not part of the key. `RectifiedPlan.baseGuard` = that profile's guard. In every build, a phone and table with no measured profile use a 10 mm base guard and the plan is labelled "accuracy not yet measured"; nothing is refused for that reason (the accuracy test itself needs captures).
- Per-segment outline uncertainty is added by `reading`; marking error is not added (R2 §5.3). The 5 mm conservative rasterisation is not counted as guard.

## 8. Day-one measurement protocol (owner P; repeat in hours 0 to 4 on the Final phone)

Equipment: 1 m steel rule (EU class II or better), steel tape, L-square, matte cotton about 1.1 × 1.0 m, the kit, two 20 mm 36h11 probe tags with crosshairs, pins.

| Test | Steps | Pass | Fail action |
|---|---|---|---|
| 0 Kit and survey | Measure every check bar; verify the grey crosshair does not reduce detection (20 stills); survey; anchor photo | Bars within 0.5 mm; detection 20/20; RMS ≤ 1.0 mm | Reprint; re-measure the quad the residuals name; remove crosshair from inside the tag |
| 1 Lens | Straight edge through centre, four edges, two diagonals | max deviation ≤ 1 px | ChArUco calibration, then repeat |
| 2 Optics chain | Probe tags on graduations 100 and 900; 10 rule placements × 3 postures (near-nadir 1.1–1.3 m; tilted 20–25° from the long edge; ultrawide 0.8 m for reference only) × 3 re-held repeats = 90; error = measured − 800.0 | e_max ≤ 2.5 mm for the chosen posture | Tighten incidence gate or shrink field; re-run |
| 3 Cloth chain | 8 pin points from the selvedge corner by L-square; states: flat, one edge lifted 3 mm, one 5 mm wrinkle | flat state within e_max of test 2 + 0.5 mm† | Check edge smoothing instruction; check outline refinement |
| 4 Outline | Cotton rectangle measured at 4 sections each way vs app widths: AI, classic, refined and unrefined | within the base guard | Feed to the 0006 outline gate |
| 5 End to end | 5 tape offsets marked by a tailor, measured with the rule | reported only | Not fed into the guard |

**Sheet** (one row per measurement, kept as CSV in `testdata/protocol/`): date, phone model, camera id, distortion mode, intrinsics source, table survey id, survey RMS, test, posture, placement, repeat, true mm, measured mm, error mm, max incidence, RMS px, worst tag centre mm, worst tag size %, ISO, exposure, note. Summary per test and posture: median, 95th percentile and maximum |error|; chosen posture; resulting guard. Only these measured numbers may be quoted in the deck.

## 9. Stale-plan detection (`StalePlanCheck`, US-703, 0015)

**When.** Before the first instruction after any of: app resumed, the guidance screen re-entered, more than 10 minutes† since the plan's photo, or a new photo (US-701). The check needs a fresh photo; it never uses an old one.

**Input.** `planned`: the outline of the plan, minus pieces recorded as cut (prepared by the caller). `now`: the new `ClothRecord`. `guard`: the plan's base guard.

**Alignment.**
1. Resample both boundaries (outline and holes) at 2 mm.
2. Initialise from centroid and principal axis; try both axis directions (0° and 180°).
3. Rigid ICP, point-to-line, rotation and translation only, to convergence (≤ 30 iterations, Δ < 0.05 mm). Fallback on failure to converge: ECC `MOTION_EUCLIDEAN` on the distance transforms at 2 mm per px.
4. Residual r = 95th percentile of the symmetric boundary distance after alignment, excluding boundary within the segment uncertainty band of either record.

**Outcomes.**

| Result | Rule† | Effect |
|---|---|---|
| Same | r ≤ guard/2 and every boundary point moved ≤ guard/2 | Instructions stand |
| Slid | r ≤ guard/2, motion larger | Instructions stand (they are in the cloth frame); overlay transformed; the table-to-cloth transform updated and logged |
| Changed | r > guard/2 | "The cloth has changed shape since the plan; take a new photo"; re-plan; re-approval if the option or join changes (US-705) |

A new cut or flaw always re-plans regardless.

**In the studio** (decision 0032) `RigidStalePlanCheck.register` lines a photo taken after a cut up with the planned outline, holes and marked cuts, and `checkRemnant` in `core:planning` judges the cut and every piece still to cut. A cut that leaves them all verified does not re-plan. The result of this section is written to the run log beside it. The 10-minute and app-resume triggers are not built.

## 10. Final-only extension (Final; interfaces only, 0014)

Not built for Round 2. Shown only after its rig test (US-605: point error ≤ 1.5 mm†).

```kotlin
// Final only
data class StickerSet(val tags: Map<Int, PointMm>, val sizeMm: Double = 40.0)  // ids 20..39, centres in the cloth frame
interface StickerRegistrar { fun register(plan: RectifiedPlan, still: Still): StickerResult }   // StickerSet | Refused
interface PointGuide { fun guide(stickers: StickerSet, target: PointMm): Flow<GuideFrame> }      // per analysis frame
data class GuideFrame(val targetPx: PointPx?, val stickersSeen: Int, val estErrorMm: Double, val refusal: Refusal?)
interface ChalkCheck { fun check(plan: RectifiedPlan, pieces: List<Piece>, layout: Layout): ChalkCheckResult } // plain cloth only
```

- **Stickers**: two or three per piece region, placed near the piece; registered by the overview photo (about 0.7 to 1 mm, estimate) and stored in the cloth frame, so they move with the cloth.
- **Close range**: phone at about 0.4 m, per-frame homography from the visible stickers, target dot drawn on the live view. Fewer than two stickers seen: the dot is greyed and "Show me two stickers" is said. Estimated 1 to 1.5 mm with two stickers, 1.5 to 3 mm with one (estimates).
- **Chalk check**: a fresh overview photo, chalk lines found by a thin bright-ridge filter on L, compared with planned cut lines; deviations above the guard band are drawn and spoken. Plain cloth only (US-606).

## 11. Failure modes

| Failure | Detected by | Handling |
|---|---|---|
| Sheet printed at wrong scale | check bar at survey; print-scale audit | Refuse with the percentage |
| Sheet curled or lifted | per-tag size | Refuse naming the tag |
| Sheet moved after survey | per-tag position | Refuse; offer re-survey |
| Tag hidden by hand or cloth | C1 | Name the tag; 5 of 6 allowed |
| Print motif decoded as a tag | id whitelist, layout check | Detection discarded, logged |
| Cloth past the tags | C2 | Pull in, or partial mode |
| Lifted edge at a steep angle | C3, protocol test 3 | Gate; spoken "smooth the edges" before capture |
| Glare on silk or zari | C6 | Tilt or shade; measured scope excludes glossy cloth |
| Dark cloth on dark mat | cloth-mask contrast in analysis | "Turn the mat over"; incidence on tag hull |
| HAL without distortion control | metadata at start | Logged; lens check decides calibration |
| Still capped below 12 MP | capture size | Logged; mm/px recomputed; refuse below 8 MP† |
| No lock for 60 s | capture timer | Refused with lighting and view advice |
| No measured profile | rectify | 10 mm base guard; plan labelled "accuracy not yet measured"; suggest the protocol |
| Camera error or thermal SEVERE | CameraX callbacks, ADPF | Unbind; tell the user to retry. Proposed 0034 keeps the camera at SEVERE and judges 5 frames a second |

**Run log** (`RunLog.record`, per order, US-801): capture start and end; gate states at the shutter (values and thresholds) and time to lock; manual or auto shutter; still size, ISO, exposure, focus distance, OIS, distortion mode, intrinsics source; tags used and ids discarded; H_c scale, per-tag size and position residuals, RMS px, max incidence; refusal cause if any; survey id and profile key; base guard; raster size and time to rectify; stale-check result, residual, rotation and translation.

## 12. Open items

1. Survey redundancy: settled. Eleven distances in two braced quadrilaterals; four optional extra readings if the RMS fails (section 3). Open only: whether two redundant distances are enough in practice (test 0).
2. Whether the grey crosshair inside the tag affects detection (test 0).
3. Posture: near-nadir or tilted; decides whether the 40° gate is livable for a 1.1 × 1.0 m cloth.
4. Coverage gate without the mat (0018 still Proposed).
5. The pause rule for the stale check (10 minutes is a guess).
6. Laplacian and edge-width thresholds: tune on 20 sharp and 20 shaken frames.
7. Final: commit to point guidance (about a day) or only the chalk check (about half a day).

## 13. Conflicts raised (all settled 17 Dec 2026)

Items 1 to 7 are in the revised contracts in 01-system-architecture. Item 8: 1280×960 at up to 15 Hz. Item 9: fixed when the repository is created. Item 10: decision 0007 as amended. Open item 1 is accepted: the survey takes eleven distances, plus four optional ones on failure, not six.

1. `Still` is not defined. `rectify` needs: JPEG ref, `rotationDegrees`, capture metadata, intrinsics source, partial flag and declared edges, manual-shutter flag.
2. `TableSurvey` is not defined, and `Rectifier.rectify(still, table)` has no input for the measured profile, though 0007 makes the guard per phone and table. Propose `TableSurvey` carries profiles keyed by device, camera and posture.
3. `MeasurementAudit` is only described as "rms px"; this design needs the fields in 6.3.
4. `RectifiedPlan` carries no homography or survey id; needed for sticker registration, overlays and the log.
5. `StaleResult` is not defined; Slid needs the rigid transform and the residual.
6. `ClothRecord` does not state its frame; this design assumes the table frame of its photo.
7. `CaptureController` has no way to start in partial or Final close-range mode; propose `start(config)`.
8. Analysis size: 0004 and R2 say 1280×960, R7 §6.3 says 640×480. At 640 the far tags drop below 50 px (estimate, 84 px at 1280 halves to 42). This design uses 1280×960 at ≤ 15 Hz.
9. CameraX version: R2 says 1.7 is alpha only; R7 cites 1.7.0 features. 0004 leaves it open.
10. Guard above 2.5 mm: 0004 says tighten the gate; R2 allows a 10 mm guard up to 5 mm. Section 7.2 does both in order; the architect should confirm.
