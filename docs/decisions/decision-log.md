# Decision log

Status: draft v1, 17 Dec 2026. One entry per decision, newest at the bottom. Status is **Accepted**, **Proposed** (needs a measurement or an answer before it is final) or **Superseded**. To change a decision, add a new entry that supersedes it; do not edit history.

Template: Context (what forced a choice), Decision, Why, Consequences, Revisit when.

| # | Decision | Status |
|---|---|---|
| 0001 | Native Kotlin and Compose, modular, plain-Kotlin core, no DI framework | Accepted |
| 0002 | Offline only in version 1: no internet permission, no account, no server | Accepted |
| 0003 | Six surveyed AprilTag 36h11 markers; a homography per photo | Accepted |
| 0004 | CameraX, main camera, about 12 MP, gated auto-shutter, angled hold | Accepted; thresholds Proposed |
| 0005 | LiteRT with one model file and an NPU → GPU → CPU chain, self-tested and logged | Accepted; amended 18 Dec |
| 0006 | MobileSAM for cloth reading, prompted by the marker frame, with classic edge refinement | Proposed until the outline gate passes; amended 18 Dec |
| 0007 | Guard band from measurement, not assumption | Accepted |
| 0008 | Complete raster search on two grids with exact verification, in plain Kotlin | Accepted (amended 17 Dec after R3) |
| 0009 | Plan for folded cloth and direct drafting | Accepted |
| 0010 | Garments, joins and allowances are template data; plain darted blouse first | Accepted |
| 0011 | Joins are an allow-list; one join per order; customer approval gates cutting | Accepted; list Proposed |
| 0012 | No LLM in the decision or instruction path | Accepted |
| 0013 | Hash-chained order events with a device-key signature; sharing by share sheet | Accepted |
| 0014 | Tape distances are the primary guidance; camera point guidance is Final-only | Accepted |
| 0015 | Detect a changed cloth, not a moved one | Accepted |
| 0016 | English and Hindi first; trade words stay in English | Proposed until interviews |
| 0017 | Print repeat by autocorrelation, labelled as signal processing | Accepted |
| 0018 | A matte dark mat is part of the kit | Proposed until interviews |
| 0019 | Option board instead of a single verdict | Accepted |
| 0020 | One build for demo and real use; nothing staged | Accepted |
| 0021 | Developer tooling: Spotless with ktlint, Kotest property testing, one verify script | Accepted |
| 0022 | Spoken steps from clips the team records; system text-to-speech as the fallback | Accepted; recording waits for the Hindi number words |
| 0023 | Navigation 3 for screens; the CameraX Compose viewfinder for the live view | Accepted |
| 0024 | QR codes drawn with OpenCV's encoder, not a QR library | Proposed until it round-trips on a phone |
| 0025 | Every opening the reading skips or fills is answered by the tailor | Accepted 27 Dec 2026 by Melvin |
| 0026 | Studio orders enter the hash chain through a manual intake, stated as such | Accepted 27 Dec 2026 by Melvin |
| 0027 | A nearly rectangular cloth is squared to its grain: an inner rectangle for FITS, an outer one for NO FIT | Accepted 27 Dec 2026 by Melvin |
| 0028 | One still tolerance in millimetres on the table; an unchecked lens is measured and labelled | Accepted 27 Dec 2026 by Melvin |
| 0029 | Chalk two lines on a photographed cloth, and charge their error to the plan | Accepted 27 Dec 2026 by Melvin |
| 0030 | An installed test model cross-checks the colour reading in an opt-in debug build; it is never the outline, and a disagreement holds the cloth until answered | Accepted 30 Dec 2026 by Melvin |
| 0031 | Marking starts only from a signed approval; the QR code names the signature and a separate file carries it | Accepted 30 Dec 2026 by Melvin |
| 0032 | After a cut, the plan goes on only when every piece still to cut is verified again; otherwise the rest is planned and approved again | Accepted 30 Dec 2026 by Melvin |
| 0033 | The cross-check tries NPU, GPU, then CPU, trusts an accelerator only when it agrees with the phone's own CPU, and can be held to the CPU; a target-37 build declares the NPU | Proposed 30 Dec 2026 |

---

## 0001 Native Kotlin and Compose, modular, plain-Kotlin core

- **Context.** The work is camera, native vision, NPU inference and performance under HackTracker. The team chose native on 17 Dec.
- **Decision.** Kotlin, Jetpack Compose, single activity. Modules as in the system architecture. `core:*` has no Android imports. Constructor injection with one composition root; no DI framework.
- **Why.** Direct access to CameraX, OpenCV, LiteRT and profiling tools. A plain-Kotlin core is tested on the laptop in seconds and lets several people and agents build in parallel against fixed contracts. A DI framework adds a dependency tree and build time for an app with about a dozen services.
- **Consequences.** No iOS. Contracts must be kept stable.
- **Revisit when.** The service graph outgrows hand wiring.

## 0002 Offline only in version 1

- **Context.** Shops have patchy signal; the cloth is private; the Final loaner allows no accounts; HackTracker watches what the app does.
- **Decision.** No `INTERNET` permission in the manifest. Models and voices are bundled. Export only through the share sheet.
- **Why.** "Offline" becomes checkable on the APK. No server cost, no account flow, nothing to fail at the venue.
- **Consequences.** No crash reporting, remote config or cloud backup. APK of 100 to 150 MB. The USD 50 AI credits are not used in the product.
- **Revisit when.** The pilot needs backup or multi-phone shops.

## 0003 Six surveyed AprilTag 36h11 markers; a homography per photo

- **Context.** One ruler cannot fix perspective. Printer scale error (0.5% is 5.5 mm over 1.1 m) is larger than any camera error. Sari prints are full of small squares that a weak dictionary misreads as markers.
- **Decision.** Six 120 mm AprilTag 36h11 tags on A4, four at the corners and two mid-side, outside the cloth. Detected with OpenCV 4.14 `ArucoDetector`, sub-pixel refined. Tag positions are surveyed once with a steel tape (four sides, two diagonals) and stored per table. Each photo gets its own homography; per-tag size and position residuals are the photo's audit.
- **Why.** A homography from surveyed points needs no lens intrinsics and absorbs focus and stabiliser shifts. Six tags tolerate one hidden tag and give a self-check. The 36h11 family with an id whitelist and a layout check makes false detections negligible.
- **Consequences.** A five-minute table survey at setup. Tags must be taped flat, not mounted on board. Residual lens distortion is checked once with a straight edge; calibration only if that fails.
- **Revisit when.** Marker rails for long cloth, or a dot-lattice mat, replace loose sheets.

## 0004 CameraX, main camera, about 12 MP, gated auto-shutter, angled hold

- **Context.** Covering the cloth and the tags from directly overhead needs about 1.27 m above the table, which nobody can hold, and the screen would face the ceiling. Vendors often cap third-party stills near 12 MP.
- **Decision.** CameraX with preview, a 1280×960 analysis stream and still capture; main camera only; flash off. Captured from the table's long edge at an angle. The shutter fires by itself when, for 0.5 s: at least 5 of 6 tags are found, the cloth is inside the tag frame, the steepest viewing angle over the cloth is at most 40°, the phone is steady, the image is sharp and under 1% of cloth pixels are clipped.
- **Why.** 12 MP gives about 0.45 mm per pixel, enough for a 5 mm grid. The 40° gate bounds parallax from cloth that is not perfectly flat. The tailor can see the screen while capturing.
- **Consequences.** A lifted cloth edge is projected outward and reads as extra cloth, the unsafe direction; this drives the guard band (0007). Ultrawide is not used.
- **Revisit when.** The day-one steel-rule test with the angled hold. If worst error exceeds 2.5 mm, tighten the angle gate or shrink the field. CameraX version (1.6.1 or 1.7.0; sources differ) is fixed when the repository is created.

## 0005 LiteRT with one model file and an NPU → GPU → CPU chain

- **Context.** Round 2 runs on any Android phone; the Final runs on a chip whose NPU version is not in LiteRT's public list. Published figures show the same model 12 times slower on one chip than another, most likely from operations falling back to the CPU.
- **Decision.** LiteRT. One `.tflite` per model. Order: Qualcomm QNN delegate, LiteRT GPU, CPU. A self-test at first launch checks each backend's output against a reference tensor and records latency and the share of nodes delegated. A backend is used only if it matches and delegates at least 90%. Graphs are compiled on the device; no ahead-of-time binaries. Every inference is logged.
- **Why.** Least integration effort with a real fallback; Qualcomm publishes NPU numbers for this exact chip through this path. A logged fallback is itself in the rubric.
- **Consequences.** The QNN delegate's redistribution licence must be read. First NPU run is slow while the graph compiles; it is cached.
- **Revisit when.** An AI Hub profile job on the Final chip shows which delegate version loads, or LiteRT's own NPU path lists the chip.
- **Amended 18 Dec 2026.** LiteRT 2.5.0 put its Qualcomm work into the newer `CompiledModel` path (cached QNN contexts, on-device compilation), and Google describes that path as the successor to the delegate. Its supported-chip list still stops at the 8 Elite Gen 5 (SM8850) and does not name the Final's chip. The QNN delegate stays first in the chain. The self-test also tries `CompiledModel` with `Accelerator.NPU` as a probe and records the result, but does not use it for captures. If the probe passes on the loaner at hour 0 and is faster, a one-line switch moves the NPU step to it.

## 0006 MobileSAM for cloth reading, with classic edge refinement

- **Context.** The reviewer called the AI decorative. Licences rule out EdgeSAM (non-commercial) and FastSAM (AGPL). Segmenter masks are about 4 to 5 mm per cell, as coarse as the layout grid.
- **Decision.** MobileSAM (Apache-2.0), float, encoder run once per photo and decoder once per prompt. The tag frame supplies a box prompt, so the usual case needs no taps. The mask's contour is snapped to the strongest image gradient within ±3 mm on the full-resolution raster, and the spread between the 0.3 and 0.7 contours becomes a per-segment uncertainty. Classic segmentation against the mat and manual tracing are the other two capture modes and are timed against it.
- **Why.** Ready, permissively licensed assets with published NPU numbers on the Final chip; a standard prompt interface; a measurable contribution.
- **Consequences.** About 50 MB of model. The AI supplies region and topology; classic vision supplies the edge. EdgeTAM is the upgrade candidate for the Final; MediaPipe's interactive segmenter is the fallback model if MobileSAM cannot be made to work. That fallback ships its own runtime, so it would be a fourth `ClothReader` implementation outside `ModelRuntime`, still writing each inference to the run log.
- **Revisit when.** The outline gate: automatic outline within the guard band of a manual outline on 8 of 10 photos. If it fails, manual tracing becomes the default and the AI assists.
- **Amended 18 Dec 2026.**
  1. **The box prompt is not confirmed.** Qualcomm's MobileSAM card describes its decoder as taking points and masks; it does not mention boxes. Before any reading code depends on the box, inspect the exported decoder's inputs (open item O2 in the cloth-reading spec). If there is no box input, the box becomes its two corners as points, the convention SAM uses internally. If the export takes neither, export the decoder ourselves from the Apache-2.0 source.
  2. **EdgeTAM is tested as a replacement, not only as a Final upgrade.** On the Final's chip its encoder takes 6.2 ms in float and 2.0 ms quantised, against 32.6 ms for MobileSAM (AI Hub cards, 18 Dec). Qualcomm exports it only as encoder, memory encoder and video decoder, with no image decoder. A single photo is the first frame of a video, which has no memory yet, so it should segment through the video decoder with an empty memory. A spike of half a day or less tests that on the ten gate photos. If it matches MobileSAM's outline within 1 mm, EdgeTAM becomes the primary model. If the spike fails or overruns, MobileSAM stays and EdgeTAM is dropped for this Cup.

## 0007 Guard band from measurement, not assumption

- **Context.** A wrong "fits" ruins cloth. Errors come from the survey, the lens, cloth that is not flat, and the outline.
- **Decision.** Base guard = twice the worst error measured for this phone and table on the steel-rule test, never below 5 mm in version 1. Each outline segment adds its own uncertainty from the segmenter. A photo whose tag residuals exceed their limits is refused. Marking error (tape, chalk width) lives in the seam allowance, not the guard band.
- **Why.** The margin is evidence, and it is spent only where there is doubt.
- **Consequences.** Every verdict states its guard band. A phone or table that measures worse gets fewer fits, not wrong ones.
- **Revisit when.** Measured errors allow a 3 mm base on the Final phone with tiled refinement.
- **Amended 17 Dec 2026.** When the worst measured error is above 2.5 mm, first tighten the angle gate or shrink the field and measure again. If it stays between 2.5 and 5 mm, the phone and table are accepted with base guard = twice the worst error, up to 10 mm. Above 5 mm the phone and table are not accepted. A phone and table that have not been measured use a 10 mm base guard and every plan is labelled "accuracy not yet measured". The table survey takes eleven tape distances (two braced quadrilaterals sharing the middle pair of markers) and asks for four more when the check fails, so that a mistyped reading is caught and named.

## 0008 Complete raster search with exact verification, in plain Kotlin

- **Context.** The problem is small (four to six pieces, a cloth of about 220 × 200 cells at 5 mm) but the answer must be exact at a stated resolution. Heuristic nesters give no completeness guarantee.
- **Decision.** Conservative rasterisation (pieces grown by the guard, cloth shrunk, partly covered cells blocked), feasible-anchor maps per piece and turn, depth-first search with bitset collision tests and symmetry breaking, then exact polygon verification of any layout found. A time budget returns UNRESOLVED. Pure Kotlin.
- **Why.** FITS is safe in the real world; NO FIT is a statement about a finished search; the code is testable on the laptop against a brute-force oracle.
- **Consequences.** "No fit" means no fit at 5 mm with the allowed turns, and the screen says so. A layout that exists only between grid points is missed; missed fits are measured and reported.
- **Revisit when.** Typical orders exceed the time budget on a mid-range phone.
- **Confirmed and amended 17 Dec 2026 (after R3).** The research confirmed the design and changed three things.
  1. **Two grids, five answers.** A miss on the cautious grid proves nothing about positions between grid points: on a test order it first fits at 700 mm of cloth length while a layout can exist from 615 mm. So the same search also runs on a generous grid (pieces shrunk by the snap distance), where a miss is a proof for every position. Answers are FITS, FITS WITH ONE JOIN, TOO TIGHT (no safe layout on this grid, not proven impossible), NO FIT (proven) and NOT DECIDED. NO FIT is never said from the cautious grid alone.
  2. **Pushed layouts only.** Any layout can be pushed left and down until every piece is stopped, so only such layouts are searched. In the prototype this cut the search by 99 percent or more and agreed with the plain search on 236 of 236 cases. Without it the hard cases do not finish in time.
  3. **One library.** Clipper2's Java port (Boost licence) for polygon offsets and booleans in `core:geometry`; pinned, source kept in the repository because the original project is archived. No nesting library: none can prove a miss. OR-Tools and Shapely are used on the laptop only, as test references.
  A gap between pieces (3 mm, one chalk line) is separate from the guard band. Detail in [04-solver-spec.md](../architecture/04-solver-spec.md).

## 0009 Plan for folded cloth and direct drafting

- **Context.** Indian tailors draft straight onto folded cloth, cutting back and front on the fold and sleeves as a mirrored pair. The Round 1 design assumed paper patterns on a single layer.
- **Decision.** Two layer modes, `folded` (default) and `single`. Templates carry half-pieces with a fold edge. In folded mode the engine places half-pieces and mirrored pairs under a symmetry constraint, and a flaw on either layer blocks both. The cloth is photographed open, then the plan says where to fold. Marking steps are distances from the fold, selvedge and border. Box mode plans with each piece's draft rectangle.
- **Why.** It is how the work is done; instructions in any other form would not be followed.
- **Consequences.** Cloth photographed already folded is out of scope. Fold direction (selvedge to selvedge or along the length) must come from interviews; both are supported.
- **Revisit when.** Interviews contradict the fold assumptions.
- **Amended 17 Dec 2026 (after the drafting spec).** One global fold is too strict. At size M on a 0.8 m by 44 in piece, back and front stacked on one lengthwise fold need about 33.5 in of fold and the piece has 31.5; yet the order fits when the sleeves come from a strip across the width and back and front sit side by side, each folded on its own centre line. So:
  1. **The flat layout is the truth.** Any way of folding and cutting corresponds to a single-layer layout of whole pieces (a half-piece unfolded about its fold edge, a pair as two mirrored pieces). NO FIT is stated only when the complete search on the flat layout fails. A failure under one fold scheme reads "does not fit with this fold", never NO FIT.
  2. **Fold schemes are variants**, tried simplest first: `LENGTHWISE` (one fold, selvedge to selvedge), `GATE` (both selvedges folded to the centre, two folds), `STRIP_THEN_FOLD` (cut a strip across for the sleeves, fold each part), `FLAT` (no fold; the tailor marks whole pieces from a chalked centre line). The board shows the simplest scheme that fits and says which it is.
  3. A flaw under any layer of a fold blocks that place for every layer.
  4. The scheme list is a hypothesis for the interviews (field kit, question on folding).

## 0010 Garments, joins and allowances are template data

- **Context.** The first buyers convert saris into many garments; published blouse formulas conflict and contain misprints.
- **Decision.** A template is data: pieces as functions of measurements, fold edges, grain, allowed turns, border edges, per-edge allowances, allowed joins. First template: the plain darted blouse. Defaults for allowances are side 1.5 in, shoulder 1.0, armhole 0.5, neck 0.5, hem 1.5, set per shop. Every generated piece is checked against reference dimensions for sizes S, M and L and can be adjusted by the tailor.
- **Why.** New garments without engine changes; a shop's own practice overrides ours.
- **Consequences.** A template format to design and validate. Formulas must be checked against a real blouse before the video.
- **Revisit when.** A tailor's finished blouse disagrees with the generated pieces by more than the tolerance.

## 0011 Joins are an allow-list; one per order; approval gates cutting

- **Context.** No source documents which joins tailors use or what they call them.
- **Decision.** Version 1 searches three joins: centre-back seam (back as two halves), under-arm piecing inside the side allowance, inner-sleeve piecing. One join per order. Design joins that are visible (cuff band, yoke, contrast panel) are offered as design changes, not hidden joins. Marking instructions stay locked until the customer approves the chosen option, with or without a join.
- **Why.** These sit where they are hidden when worn and cost little in grain or print. The gate is the product's promise.
- **Consequences.** The list is a hypothesis until interviews confirm it. Cutting an unseen piece from lining or other cloth, which the domain research ranks as the most likely fix, is not a join: it removes a piece from this cloth. It is not offered in Round 2 and is the first addition if tailors name it.
- **Revisit when.** Three tailors have been asked.

## 0012 No LLM in the decision or instruction path

- **Context.** HackTracker records "AI agent steps" and earlier events scored creative on-device AI. Gemini Nano is not available on the iQOO 16. A cutting instruction with a wrong number costs the customer's cloth.
- **Decision.** Verdicts, shortfalls and instructions are produced by the engine and spoken from templates with exact numbers. Speech output uses the system engine with a bundled voice as fallback. Speech input for measurements, if built, uses on-device recognition with a number grammar and a confirmation step.
- **Why.** An LLM here could only add heat, memory and the chance of a wrong number. The honest AI story is reading the cloth, the uncertainty band and cut verification.
- **Consequences.** We may score lower on anything that counts LLM agent steps. We ask the organisers what counts.
- **Revisit when.** The organisers say agent steps are scored and a vision pipeline does not count. The fallback design is a small on-device function-calling model that turns a spoken what-if into a structured request to the same engine, with numbers always coming from the engine.

## 0013 Hash-chained order events with a device-key signature

- **Context.** The approval record is what a boutique pays for.
- **Decision.** Append-only events per order, each with the SHA-256 of its payload and of the previous event; approvals signed with a non-exportable Keystore key. Cards carry the short hash and a QR code. Sharing through the Android share sheet.
- **Why.** Tamper-evident without a server.
- **Consequences.** The phone's clock is not a trusted time source and the record does not prove who tapped; both limits are stated. Losing the phone loses the records until a backup exists.
- **Revisit when.** Counsel reviews the wording, or a shop needs backup.

## 0014 Tape distances first; camera point guidance at the Final

- **Context.** The tailor cannot see a phone held over the cloth, and holds a tape and chalk.
- **Decision.** Primary guidance is spoken and displayed distances in the cloth frame. For the Final, an optional mode: small sticker tags on the cloth, phone held close, the next point shown on the live view; plus a chalk-check photo on plain cloth.
- **Why.** Tape distances need no extra hardware and match the drafting method. Point guidance is feasible at about 1 to 1.5 mm (estimate) and is a strong demonstration, but not needed to cut.
- **Consequences.** Point guidance must be measured on a rig before it is shown.
- **Revisit when.** After Round 2.

## 0015 Detect a changed cloth, not a moved one

- **Context.** The Round 1 brief promised to notice a dragged cloth. Distances measured from the cloth's own edges stay valid when the cloth slides.
- **Decision.** Before giving instructions after a pause or a new photo, align the current outline rigidly to the planned one. A rigid slide is accepted. A residual above half the guard band means the shape changed (a cut, a fold, a stretch) and a new plan is required.
- **Why.** It tests the thing that actually invalidates the plan.
- **Consequences.** The demo line changes from "we drag the cloth and the phone notices" to "we fold a corner and the phone refuses; we slide the cloth and it rightly does not".
- **Revisit when.** Point guidance ships; that mode does depend on position.

## 0016 English and Hindi first; trade words stay in English

- **Context.** Tailors use English trade words (dart, inlay, patti, piping) inside their own language. Regional terms could not be verified from sources.
- **Decision.** Round 2 ships English and Hindi, with spoken sentences that wrap English trade words and numbers ("border se 12 inch"). Kannada is added for the Final in Bengaluru. Further languages follow pilot cities.
- **Why.** Covers boutique owners and the largest tailoring states; avoids inventing vocabulary.
- **Consequences.** Icons, diagrams and numbers must carry each screen.
- **Revisit when.** Interviews supply the words tailors actually use.

## 0017 Print repeat by autocorrelation

- **Decision.** The repeat is found by autocorrelation of the rectified image inside the cloth, outside the border, with a confidence. Low confidence asks the tailor for the value or for "irregular". It is described as signal processing.
- **Why.** It works on regular prints, needs no model, and is honest.
- **Revisit when.** Irregular prints enter scope.

## 0018 A matte dark mat is part of the kit

- **Context.** Cloth the colour of the table defeats any segmenter. A known background is also the ground truth for timing the AI.
- **Decision.** The kit includes a plain matte dark mat of about 1.5 × 1.3 m. Classic capture mode segments against it.
- **Why.** Cheap, robust, removes the worst reading failures.
- **Consequences.** One more thing on the table; dark cloth on a dark mat still needs the AI or manual mode.
- **Revisit when.** Interviews show shops will not use it; then a dot-lattice mat or AI-only reading.

## 0019 Option board instead of a single verdict

- **Context.** The Round 1 model refused 108 of 122 cases. A 0.8 m blouse piece is tight for long sleeves and larger sizes.
- **Decision.** The engine is run over the order's variants and allowed joins, and reports each with its verdict, shortfall and the smallest relaxation that fits.
- **Why.** A refusal becomes a choice; the product is used on every order.
- **Consequences.** Several solves per order, run in parallel and shown as they finish.

## 0020 One build for demo and real use

- **Decision.** The submitted and demonstrated APK is the product. The probe screen, run log and capture-mode switch are reachable from settings. The flaw sticker in the demo is a tailor-marked flaw found by a colour threshold, and is described as that.
- **Why.** Repositories are checked against HackTracker at the freeze; honesty is also the pitch.

## 0021 Developer tooling

- **Context.** Several people and agents write code at once. Style and module boundaries held only by review will drift, and the test plan needs a property-testing library that nobody had chosen.
- **Decision.**
  1. Spotless runs ktlint 1.8 with the Compose rules. Android lint stays. Neither ships in the app.
  2. Property tests use `io.kotest:kotest-property` as a library inside `kotlin.test` and JUnit 5. The Kotest runner is not used.
  3. `scripts/verify.sh` is the one check before a change is called done. CI runs the same checks and the release build.
  4. `tools/check_module_graph.py` compares module dependencies with the graph in the system architecture.
- **Why.** detekt has no stable release that supports Kotlin 2.4 (2.0 is still alpha). ktlint 2.0 came out on 7 Dec 2026 under new coordinates, and Spotless 8.9 does not mention it. jqwik is in maintenance mode, and from version 1.10 carries an anti-AI usage clause, which rules it out for code written with agents.
- **Consequences.** Spotless brings a dependency tree onto the build machine. An `.editorconfig` change to ktlint rules has no effect; the rules are in `build.gradle.kts`.
- **Revisit when.** detekt 2.0 is stable, or Spotless supports ktlint 2.

## 0022 Spoken steps from clips the team records

- **Context.** Every spoken sentence comes from a template, and its numbers are whole eighths of an inch (0012, FR-08). System text-to-speech needs an offline voice for each language. Whether the loaned phone has an offline Hindi voice is unknown (R42, A22), and it cannot be downloaded at the venue (R7). A general voice also mispronounces trade words like "selvedge" and "patti", and reads Hindi fractions out digit by digit. Tailors say सवा, साढ़े and पौने.
- **Decision.** The `speech` module joins short recorded clips: one per fixed fragment of each template, one per number from 0 to 100, and one per fraction word. A teammate records them in English and Hindi, and Kannada for the Final. Clips are 16 kHz mono 16-bit PCM WAV in `assets/speech/<lang>/`, listed in a manifest that maps template fragments and numbers to files. They are decoded once, joined in memory and played through one `AudioTrack`. Its `PlaybackParams` give the slower Repeat without changing pitch. A template with a missing clip, or a language with no clips, falls back to system text-to-speech, and the run log records which voice spoke. `Speaker` and `SpokenText` do not change.
- **Why.** No engine, model or licence; nothing to download; the same sound on every phone; the tailor's own words for numbers. About 250 clips per language is an estimate: roughly 40 template keys of two or three fragments each, plus 101 numbers and the fraction words. At about 0.7 s a clip that is about 6 MB per language.
- **Consequences.** A recording session per language, about an hour with a script generated from the template files. Clips are re-recorded when a template's wording changes. A test fails when any template fragment or number in range has no clip. Recording waits until the Hindi number and fraction words are confirmed (open item O3 in the drafting spec). Until then system text-to-speech speaks, and recording starts once the interviews settle the words (by 19 Dec). The recording is original work by the team, so nothing needs crediting.
- **Revisit when.** Templates need numbers that are not whole eighths up to 100 inches, or a language arrives that the team cannot record.

## 0023 Navigation 3 and the CameraX Compose viewfinder

- **Decision.** Screens use Navigation 3: the back stack is a list in a view model, derived from the order's state and step. The live view on S07 is CameraX's `CameraXViewfinder` composable from `camera-compose`, not a `PreviewView` inside `AndroidView`.
- **Why.** Which screen may open is decided by the order's state machine, and Back never undoes an event (UX spec 3.2). A back stack we own as state makes those rules plain code and testable on the JVM; a navigation graph with routes would need guarding around them. The Compose viewfinder removes an interop layer from the one screen that runs the camera.
- **Consequences.** `androidx.navigation3` and `androidx.camera:camera-compose` join the catalogue at their stable versions when the app first needs them, each with its `THIRD_PARTY.md` row. `camera-compose` needs compileSdk 37 and AGP 9.2 or later, which the build already meets.
- **Revisit when.** Deep links or several back stacks are needed.

## 0024 QR codes drawn with OpenCV's encoder

- **Context.** The approval card carries a QR code of about 134 characters (data model, section 7). OpenCV is already in the app for the markers.
- **Decision.** The card's QR code is made with OpenCV's `QRCodeEncoder` in byte mode at medium error correction, and drawn into the card and PDF as square modules. No QR library is added.
- **Why.** One fewer dependency to credit and to check for 16 KB alignment, and no second implementation of something we already ship.
- **Consequences.** OpenCV does not run in JVM unit tests, so the check is an instrumented test: encode, decode the image with OpenCV's `QRCodeDetector` and a phone's camera app, and compare the text. If either fails, `com.google.zxing:core` (Apache-2.0, pure Java, no dependencies) is added instead.
- **Revisit when.** The instrumented test fails, or the card needs a code type OpenCV cannot draw.

## 0025 Every opening the reading skips or fills is answered by the tailor

- **Context.** Classic mode fills gaps up to about 4 mm and skips openings up to 4 cm², and the hole check fills a region whose colour differs strongly from the background. None of these reached the tailor, so a piece could be laid over a real slit or cut-out.
- **Decision.** The reading returns every such region. The tailor answers each one, "not a hole" or "damage", before the cloth is used. Until then a region proposed as filled counts as a hole, and `ClassicClothReader` refuses rather than issue a record. `ClothRecord` and `ReadEdit` do not change now. To let a reading session carry unanswered regions, a later contract change would add a pending list to the read result and an edit that answers one.
- **Why.** Colour and size cannot tell a pinhole or motif from a cut. The tailor can, by looking.
- **Consequences.** More taps on cloth with large dark motifs or pinholes. How many on real cloth is not measured. A classic reading with a small gap cannot become a `ClothRecord` until the contract carries it.
- **Revisit when.** Scans of real cloth show how many regions ordinary weave and prints produce.

## 0026 Studio orders enter the hash chain through a manual intake, stated as such

- **Context.** The studio, which is the product flow, saved each order as a plain JSON file. The hash-chained store had no caller, because its only way in is `INTAKE_CAPTURED`: a surveyed photo with a 0.5 mm raster. A cloth size typed from a tape has neither, and nor has the studio's camera estimate, which has no surveyed anchor or device profile. Recording either as `INTAKE_CAPTURED` would invent evidence. Marking and the older files had no event either, and `LogEntry` had no type for where a size came from.
- **Decision.** Additions only; no existing type, field or serialised form changes.
  - `MANUAL_INTAKE`: length along the grain, width, and a source of `TAPE`, `PHOTO_ESTIMATE` or `PHOTO_CORRECTED`; ref `cloth`, and refs `still` and `scan` when there is a photo. An estimate without its photo and scan is rejected. It also confirms the cloth, so no `CLOTH_CONFIRMED` follows.
  - A later `MANUAL_INTAKE` returns the order to READ and drops the board, the choice and the approval. It is rejected once a cut is recorded or a stale-plan check or new flaw is open.
  - `MARKING_PROGRESSED`: the step on screen and whether marking finished. Legal only under a standing approval. It is not a cut, so a studio order whose marking is finished stays in CUTTING.
  - `ORDER_IMPORTED`: may open an order in place of `CONSENT_TICKED`. It keeps the old file as ref `imported` and states the consent and approval times that file claimed. It never grants an approval.
  - `LogEntry.ClothSize`: source, outcome (`ESTIMATED`, `REFUSED`, `SWITCHED_TO_TAPE`, `CONFIRMED`) and cause.
  - Every later artefact states the source. The option's basis carries `captureMode` `MANUAL` and `accuracyMeasured` false, the card document carries `clothSizeSource` with both dimensions, and the receipt prints it.
- **Why.** The approval record is worth keeping for taped orders too, and a chain that names a weak source is honest where one that hides it is not. Separate events keep the surveyed path's guarantees unchanged.
- **Consequences.**
  - An unfinished imported order needs the customer's approval again. A finished one opens as it was saved, on the word of the old file.
  - `residualRmsUm` is required in the basis, so a manual order records 0 there; `accuracyMeasured` false is what says nothing was measured.
  - The approval image is a drawing made from the same outlines as the approval screen, not a capture of that screen, so it does not show the fabric preview.
  - Consent records a retention period, so the new-order screen now states 12 months.
  - The store database moves to version 2, for drafts and deletion receipts.
- **Revisit when.** The studio's photo gets a surveyed anchor and a measured accuracy, when `INTAKE_CAPTURED` can replace the two photo sources; or the studio records cuts.

## 0027 Square a nearly rectangular cloth, with its error charged to the cloth

Accepted 27 Dec 2026 by Melvin.

- **Context.** A photographed outline is a little turned, a little out of square and ragged. The board planner and the fold search accept only an exact rectangle on the axes with a corner at the origin, and a border rule needs the hem depth to the micrometre, so a real cloth is normally refused (audit of 27 Dec, D7).
- **Decision.**
  1. **Two rectangles.** The outline is turned so that the confirmed grain is x. Every outline edge, grown by its own uncertainty, is treated as doubtful. The *inner* rectangle is the largest one square to the grain that avoids all doubtful cloth; the *outer* rectangle contains all of it. The real cloth, wherever its edges are within their uncertainty, contains the inner rectangle and lies in the outer one.
  2. **FITS comes only from the inner rectangle**, with the base guard on all four sides, and only after an exact check on the cloth as measured: each cut lies on the original outline, at least the base guard plus that edge's uncertainty from every edge of the outline and holes, and at least the base guard from every flaw. The turn uses a rational rotation (`c² + s² = d²` in whole numbers), so this check rounds nothing.
  3. **NO FIT comes only from the outer rectangle**, by the completed generous search of 0008. A miss on the inner rectangle proves nothing about the real cloth: it reads NOT DECIDED, "too tight on the squared cloth". Only when squaring gave up nothing do the ordinary answers apply.
  4. **Holes and flaws.** For FITS they are grown by the guard, their uncertainty and the rounding. For NO FIT each is replaced by a box certainly inside it, and ignored when there is none.
  5. **Refusal.** Squaring refuses when the inner rectangle would lose more than 50 mm† along any side, or an eighth of the cloth's size on small pieces. An L-shape or a deep notch needs the general outline. A refusal is not a verdict.
  6. **Borders.** The hem depth may differ from the stated one by the uncertainty of the cloth edge it is measured from, up to 3 mm† (the print-match tolerance). The hem must then stay that far clear of the band's edges.
  7. **Folds** use the inner rectangle, with holes and flaws boxed square to the grain. The result passes the same exact check.
- **Why sound.** A cut that keeps the guard from the inner rectangle's sides has a guard-wide margin that lies wholly inside the real cloth, so it keeps the guard from the real edge. The exact check does not depend on how the rectangle was found. In the other direction, any layout safe on the real cloth is also safe on the outer rectangle, so proving there is none there proves it for the real cloth.
- **Consequences.** Every error costs cloth: about the slant plus twice the uncertainty along each side. Some orders that a general outline could fit read NOT DECIDED. The assumption is that each real edge is within its stated uncertainty and that the cloth lies flat; neither is checked here. The rectangle's sides are not edges the tailor can touch, so marking must chalk them first or convert the distances. The same holds for a fold crease. Border bands and print repeats are not yet carried into the squared frame, so a cloth with either is refused by the record adapter.
- **Revisit when.** Measured edge uncertainties exist, real cloths are refused at 50 mm, or the solver handles tilted outlines quickly enough to search the real one.

## 0028 One still tolerance, in millimetres on the table

Accepted 27 Dec 2026 by Melvin.

- **Context.** The table survey accepts tape readings that fit to 1.0 mm. The still audit then refused any marker corner more than 1.0 px from where the survey puts it. A pixel covers 0.3 to 0.6 mm at our heights, so the audit was two to three times stricter than the survey it relies on, and stricter for a sharper photo. In a synthetic simulation (six markers, Gaussian survey error per axis on each centre, 0.15 px corner noise, 400 tables per row; not phone evidence) the shares refused were:

  | Survey error, 1 σ | Scale | Old rule, all-marker limits only | Old rule as built, with the held-out marker check | Proposed rule |
  |---|---|---|---|---|
  | 0.10 mm | 0.45 mm/px | 0 % | 61 % | 0 % |
  | 0.25 mm | 0.45 mm/px | about a third | 98 % | 1 to 2 % |
  | 0.50 mm | 0.45 mm/px | about nine tenths | 99 % | 40 to 47 % |
  | 1.00 mm | 0.45 mm/px | not run | not run | 92 to 94 % |

- **Decision.**
  1. A marker's place is judged in millimetres on the table, through the photo's own transform: within 1.0 mm in the fit over all six markers, the same figure the survey may be out by, and within 2.0 mm of where the other five put it. A marker beyond that is named.
  2. Pixels judge only the shape of each marker, after its own mean shift is taken out: 1.0 px for a corner and 0.7 px RMS. This is what the detector and a lifted sheet can cause; a survey error cannot.
  3. The four numbers live in one place, `StillTolerance.PROPOSED` in `vision:rectify`, passed in as a parameter so that settings can offer it later. A test keeps the survey's limit and the still's in step.
  4. An audited photo needs lens data from Camera2 (a calibration, or focal length and pixel pitch), a full-frame exposure report and all six markers. When these exist but nobody has run the straight-edge test, the photo is measured on the path `UNCHECKED`, labelled "lens not checked", under the 10 mm guard of decision 0007. When they do not exist, the photo is not audited. The studio says so and offers "Photo estimate, not audited".
  5. A table set up with tape readings only has no stored marker turns. They are then read from the still itself and reported so. Each marker's place, size and flatness are still audited.
  6. A photo the audit refuses is never estimated instead.
- **Why.** Survey error and detector error are different things, and one pixel limit cannot serve both. In the simulation the worst table point between the markers, over 1608 accepted tables, was out by 2.42 mm. That stays inside 2.5 mm, half of 0007's smallest guard. A held-out limit looser than 2.0 mm would break that bound.
- **Consequences.** A careful survey is accepted at any height. A survey with 0.5 mm error per axis is still refused about four times in ten, and the action is to measure the table again. The live gate asks for all six markers and 30 mm of bare mat, where capture architecture 5.3 says five and 20 mm, because the still path accepts nothing less. No accuracy is claimed: all numbers here are synthetic.
- **What sets the final numbers.** The steel-rule test (capture architecture section 8, test 2) with its worst marker centre column, after test 0 gives the real survey residuals. If the worst error is above 2.5 mm, the limits tighten or the guard grows under 0007. Test 1 (straight edge) moves a phone from `UNCHECKED` to cleared, or to refused.
- **Revisit when.** Tests 0 to 2 have been run on the phone, or anchor photos give the table stored turns.

## 0029 Chalk two lines on a photographed cloth, and charge their error to the plan

Accepted 27 Dec 2026 by Melvin. Extends 0025 and 0027 and changes no `core:model` type.

- **Context.** 0027 squares a photographed cloth, but the sides of the squared rectangle are not edges the tailor can touch. 0025 makes the tailor answer every opening the reading skipped, but says only where the box around it lies, not where the damage is.
- **Decision.**
  1. **Two chalk lines first.** Before any piece, the guide has the tailor chalk the top and left sides of the inner rectangle. Each line runs through two marks. A mark is a distance along the cloth's own edge from a corner, then a distance square to that edge, both in eighths of an inch. A 3-4-5 check of the two lines follows where the cloth is big enough.
  2. **The error is charged when planning.** `ChalkFrame.reach` bounds how far a point measured from the two lines can be from its planned place: the edge's uncertainty, its shape within 10 mm† of where the tape should land, the rounding to eighths, and the lines ending up out of square. The inner problem keeps the base guard plus the reach plus the room to round a piece mark. The outer problem keeps the base guard only, so the charge can never cause NO FIT.
  3. **Marking checks the measured cloth again.** The cuts that the rounded marks lead to must keep the base guard plus the reach on the outline as measured. If one does not, no guidance is given.
  4. **Refusal.** When the reach would pass 15 mm†, or no two places on an edge can carry a line, the photo is refused and the tailor uses a tape.
  5. **Damage is an area to avoid, not a missing area.** Its box, grown by the edge uncertainty, is kept clear for FITS. It is never evidence for NO FIT, because the cloth in the box may be sound. An opening without an answer counts as damage. A box the tailor draws by hand is treated the same way, on a taped cloth too: NO FIT needs a proof that ignores the box.
  6. **Fewer outline points.** The traced outline is simplified by up to 0.5 mm, and those 0.5 mm are added to the uncertainty of every edge.
  7. **A measured outline is never overruled by a typed size.** While the order holds an audited outline, only the photo's own sizes can be used. Any other size is refused by name. The tailor puts the photo's sizes back, scans again, or goes on with the tape alone, which removes the photo from the order.
  8. **Photo damage is used only with the photo's own size.** Once an estimate's size is corrected, the photo no longer says how far its damage is from the real edges. The tailor then boxes the damage in by hand, measured from those edges, and confirms that the box covers every damaged opening. A changed box or answer has to be confirmed again.
  9. **On an unedited estimate** a damaged area is also grown by the doubt about the edge the tailor measures from: 2.5 mm towards that edge, and 7.5 mm away from it, because the estimated rectangle may be inset by 5 mm.
  10. **An unaudited estimate never proves NO FIT or TOO TIGHT.** Its size is the inner limit of the edges. A miss on it reads NOT DECIDED.
  11. **The rules hold for saved orders.** An unfinished order whose scan does not meet them goes back to the cloth step when it is opened, and loses its layouts and approval.
- **Not covered.** A misread tape or a slip of the hand stays in the seam allowance (0007). So does the small change in a piece's shape when the lines are not quite square: the reach keeps the piece on the cloth, it does not keep its angles. The uncertainty of 2.5 mm is the segmenter's own geometry, not a measurement on cloth.
- **Consequences.** In the drawn test scenes each side gives up about 18 mm (guard, reach and rounding), so an order that just fits by tape can read NOT DECIDED from a photo.
- **Revisit when.** The chalked lines have been measured on real cloth, or the edge uncertainty has been measured.

## 0030 An installed test model cross-checks the colour reading, and is never the outline

Accepted 30 Dec 2026 by Melvin, for ticket W7 (#300). Extends 0005, 0006 and 0025 and changes no `core:model` type.

- **Context.** 0006 names MobileSAM and is still Proposed. The team's own export exists outside the repository and is not approved, and there is no reference from the team's own cloth. On drawn scenes the model fills in every cut-out, and its edge is up to 4.7 mm from the drawn one, where the colour reading's is up to 2.0 mm. It is a poorer outline than colour, but it fails in other ways, so it can notice what colour gets wrong.
- **Decision proposed.**
  1. **Colour is the only photo outline.** Sizes, squaring, chalk, planning, approval, marking and the check after a cut never see the model's mask. It does not leave `ClothCrossCheck`.
  2. **Installed, never shipped.** The app reads a pair only from its private `no_backup/models/mobilesam` folder, and only in a debug build made with `-Polc.enableLiteRtCpu=true`. A person puts the files there. The manifest must match the tensor layout the app binds, each file must match its SHA-256, and the self-test must pass. A synthetic self-test reference is allowed here only: it shows that the phone computes what the laptop computed and says nothing about cloth. The screen says "test model, not approved".
  3. **It runs on every photo that colour could size**, at the cloth step. It is prompted with the view alone, not with the colour outline, so that the second look is its own. The photo and the colour reading are saved first. The run gets 30 seconds, and one that hangs is given up. If the app was stopped during a run, the model is not run on the next photo until the tailor taps "Scan again".
  4. **Tolerance: the sum of what the two readers say they do not know.** The model states the larger of one mask cell and the widest 0.3 to 0.7 band on any 50 mm of edge, plus 2.5 mm, rounded up to 0.5 mm. Colour states 2.5 mm. If each edge is within its own doubt of the real one, the two can be that far apart and no further. It is 9 mm on the drawn scenes. A band over 10 mm gives no check.
  5. **Three outcomes, each shown and logged** with the backend and the time.
     - *Agrees*: no place is past the tolerance.
     - *Disagrees*: each place as its own numbered, dashed box on the photo, with its position on the cloth, its length, width and depth. The kinds are cloth only the model counts, cloth only colour counts, an opening only the model sees, and a second piece apart from the cloth. A notch counts by its depth, so one narrower than the tolerance is still found. An opening colour found, or skipped and asked about, is not a difference where it really lies and within the tolerance of it. Its bounding box excuses nothing.
     - *Could not check*, with the reason: no model in the build, none installed, files refused, self-test failed, low memory, run failed, no clear outline from the model, no answer in time, or the app was stopped during the run.
  6. **A disagreement holds the cloth until it is answered, in one of three ways.** The tailor retakes the photo; or uses the tape only, which removes the photo and all it said; or says of every numbered place that they looked there and the outline shown is right. There is no single tick for all places. An answer is for the size then shown, and a changed size asks again. A new look at the same photo that could not check keeps the disagreement and its answers. Only a new photo or an agreement clears it, and a new disagreement asks again. A typed tape size is never compared with the photo to answer a place: one number cannot settle several places, and it would be compared with the tailor's own typing. The answers are kept with the scan, so they are in the order's hash chain, and in the run log.
  7. **Agreement changes nothing.** No doubt, guard, label or verdict is any better for it. *Could not check* never holds the cloth.
- **Consequences.** The model can only add caution. A difference inside the tolerance is not reported, so a border or a missing strip narrower than about 9 mm can pass unseen. A native call that crashes takes the app with it, and one that hangs keeps its thread and memory until the app is closed. Neither can be caught. What is saved before the run limits the loss to the check. The box of a place can include up to the tolerance of a harmless strip beside it. Both readers take the 2.5 mm for the photo itself, so the sum counts it twice. Counting it once would give 6.5 mm on the drawn scenes, where the two edges are at most 6.0 mm apart, so both agree either way. The larger one was kept because the two edges are found in different ways and nobody has measured how their errors go together. The architecture's rule that AI is the default mode does not hold.
- **Not covered.** The photo taken after a cut (0032) is not cross-checked, because a disagreement there needs its own answers. GPU and NPU. All thresholds are starting values.
- **Revisit when.** The model and an own-cloth reference are approved, or readings of real cloth on a phone exist.

## 0031 Marking starts only from a signed approval, and the signature travels in its own file

Accepted 30 Dec 2026 by Melvin. Closes open item 1 of the data model. Adds one run-log entry to `core:model`, `LogEntry.ApprovalKey`; no existing type changes.

- **Context.** The data model lets an approval go ahead unsigned when the phone cannot make a key, and labels it. #302 asks that marking never start from an approval that cannot be verified. The QR payload is 134 characters and holds two hashes, not the signature or the public key. The data model also asks for key attestation.
- **Decision.**
  1. **Record, but do not mark.** An approval the phone cannot sign is still recorded, with key level `NONE` and "Not signed" on screen and card. The studio does not start marking from it. The customer approves again once signing works.
  2. **Older approvals are treated the same.** An order approved before signing existed, and not yet finished, needs a new approval.
  3. **The QR payload stays as it is.** It names the signed event by its hash. The phone that holds the order finds the signature and checks it.
  4. **A signature file for other phones.** It carries the signed step, its payload, the signature and the public key, and is shared separately from the card.
  5. **No attestation is requested or stored.**
  6. **A StrongBox that makes a key but cannot sign is given up.** The key is retired and one ordinary Keystore key takes over, on this install for good, even if the fault was passing. The reason is stored with the key, shown on the check screen and written to the run log as `LogEntry.ApprovalKey` (order, key ID, level, cause). An approval left unsigned is logged the same way, with level `NONE`.
  7. **"Verified" is kept for a card that this phone's record confirms and whose approval still stands.** A signature file is only said to match the key inside it, with whether that key is this phone's. An approval the tailor has gone back past is "Signed, but no longer stands".
- **Why.** A label alone lets cloth be cut on a record nobody can check. The signature and key would add over 160 bytes to the code and make its squares smaller on an A5 page. Attestation shows which app made a key, nothing here checks it, and some phones fetch attestation certificates over the network.
- **What a second phone can tell.** That the key with this ID signed this approval step, with its time, layout hash and approval code. It cannot tell whose phone the key is in, who tapped, or whether the picture and sizes match. On the shop's phone the signature covers the approved layout and its recorded plan drawing, not the customer's view of it on the cloth photo, which the studio does not store. The file is evidence only together with a key ID the customer saw on the shop's phone.
- **Main limit of "Signed".** The public key that a record is checked with is stored in the same app-private database as the record. Someone who can write that database can forge a record that verifies, by replacing the key too. The signature shows that a record was not edited without that access. It is not proof against whoever controls the phone. Only a key ID or code noted outside the phone before the change would show it.
- **Consequences.** A phone whose Keystore is broken cannot mark in the studio at all. That is the price of the rule, and the screen says so. A key held in software signs and lets marking start, with a warning. Clearing the app's data destroys the key and the record together, after which old cards can no longer be checked here.
- **Revisit when.** A real phone fails to make a key, or a customer needs to check a card without the shop's phone.

## 0032 After a cut, check the cloth again before the plan goes on

Accepted 30 Dec 2026 by Melvin. Adds three event types to `core:model`. Changes no existing type and no database schema.

- **Context.** Solver spec section 10 says what a cut does to the plan. The studio has neither the surveyed `INTAKE_CAPTURED` nor the `CUT_RECORDED` and `REPLANNED` pair that need one, and a taped order has no photo at all. A photo is also coarser than the 3 mm the pieces are planned apart.
- **Decision.**
  1. **Three events.** `CUT_CHECKED`: these pieces are cut and usable, and the approved plan stands. `REMNANT_INTAKE`: the plan no longer holds. It returns the order from CUTTING to READ, replaces the cloth, drops the board, the choice and the approval, and keeps the cut pieces as done. The next `ORDER_ENTERED` must name the same pieces in `done`. Both need a standing approval and hold `source`, `pieceIds`, the furthest each cut was read from its line, ref `cloth`, and refs `still` and `scan` for a photo. After either, `MANUAL_INTAKE` is refused, because the cloth is cut. `CUT_DISPUTED` is written as soon as a photo shows cloth missing where the plan needs it, or that nothing explains, even if another claimed cut is not found. It stops marking, through a restart too, until another photo clears it or the rest is planned again. A tape cannot clear it.
  2. **The plan holds** only when every piece still to cut is verified again. On a photo each keeps, on top of the reading's uncertainty, the doubt of lining the photos up and the chalk's reach: half a guard from an edge that was there before, and a whole guard from any other new edge.
  3. **Beside a cut the tailor's word is needed.** Pieces can lie 3 mm apart, which a photo cannot resolve. If the edge of a cut is all that leaves a piece unproven, it holds only when the photo finds the cut on its line and the tailor has said that it stayed within 3 mm. This holds for earlier cuts near that piece too, and the photo must not show more than 3 mm plus the doubt. If the photo shows nothing wrong and only this word is missing, the plan is not taken as disputed.
  4. **A cut is on its line** when its furthest edge, plus the doubt, is within the base guard. Anything else is reported with its distance. An off-line cut whose piece is usable, and which leaves every other piece verified, keeps the plan. Solver spec section 10 would search again there; a new layout and a new approval would add no safety.
  5. **A cut in the wrong place, a spoiled piece or a piece without a proven place** leads to a new plan. Cut pieces need no cloth. If one of a pair is cut, the other keeps its turn, and its length if it is a sleeve.
  6. **Only cloth that is certainly gone can prove NO FIT**: a cut on its line, shrunk by the 5 mm† allowance, or a hole that the photo shows. Boxes, slits and doubtful areas only limit FITS. If a later photo shows cloth where an earlier check recorded it as gone, for example after a tape check on the tailor's word, the hole in the photo replaces that area, or the area stops proving anything when the photo shows no separate hole. After a cut, no length left over and no least size is stated, because holes make both untrue.
  7. **Tape.** The tailor measures the length and width again and says whether every cut stayed within 3 mm and nothing else was cut or torn. A photographed cloth is compared at its longest and widest, not with the planned rectangle. Within half a guard, the size counts as the same. Shorter, a taped order is planned again on the new size, with each hole widened to cover a trim at either end. Shorter, a photographed order is undecided, because the tape does not say which edge is gone. Longer is always undecided. A cut past its line is boxed by hand.
  8. **Undecided changes nothing** and is logged. This covers a refused audit, an unreadable outline, a cloth that does not line up, a cloth that matches as well or better turned round, a cut that is not found, and missing cloth that nothing explains, which also locks the plan as in point 1.
- **What one photo from above cannot prove.** That the piece taken away is whole, or is the piece named; a cut in a lower layer; a slit under about 4 mm; a stretched or lifted cloth; a cut nearer to its neighbour than the doubt; that the same cloth was not turned round, when neither its outline nor its holes show it.
- **Consequences.** The check is offered and not forced. An order finished with unchecked cuts says so in the run log. The lining-up doubt is the 95th percentile of the distance left between the outlines, not a bound. If no photo can clear a disputed plan, what is left of the cloth needs a new order. The surveyed events stay for the surveyed path.
- **Revisit when.** Cuts have been checked on real cloth against a rule, or orders are cut from folded cloth.

## 0033 The backend ladder of the cross-check, the "Use CPU" switch and a target-37 build

Proposed 30 Dec 2026 for ticket W8 (#301). Not accepted. Extends 0005 and 0030. Adds two run-log entries to `core:model`, `LogEntry.BackendChoice` and `LogEntry.BackendPath`; no existing type changes.

- **Context.** 0030 runs the installed test model on the CPU. LiteRT can also run it on a GPU, whose arithmetic differs by phone and driver. 0005 already wants every change of backend logged and shown.
- **Decision proposed.**
  1. **Order: NPU, GPU, CPU**, for the encoder and the decoder separately. Every backend always has a step. The NPU's says "not in this build" until an adapter joins the list of openers, and nothing else has to change then. "Not in this build", "not found on this phone", "did not load", "did not run", "too little ran on it", "differs" and "Use CPU is on" are separate outcomes. The runtime is asked whether the phone has a GPU only after a load failed, to name the reason.
  2. **Two comparisons before a GPU or NPU is trusted.** The first is 0005's, with the packaged laptop reference. The second is with this phone's own CPU on the same input: the same limits (cosine 0.995; mask IoU 0.98 and score error 0.02), and the difference between the embeddings or mask values may be at most 10% of the CPU's in length. A cosine and a mask's sign both pass an answer that is right but for its scale, and the cross-check reads the model's doubt from that scale. If the CPU itself gave no passing answer, no accelerator is used. All limits are starting values.
  3. **The path is logged and shown.** The cloth step and the phone check show per model the backend, load and run time, and each step passed over with its reason. The share on the accelerator is shown only as reported: a count, "all" or "not all" without a count, or "not reported". For a photo the path is in the order's `ClothSize` entry. For a self-test asked for on the phone check it is in `BackendPath`, because `BackendReport` cannot tell a missing backend from one that failed.
  4. **"Use CPU"** holds both models to the CPU from the next run. It is kept on the phone, logged at each change, and shown as the user's choice on each run it affected. A native crash in a GPU driver cannot be caught, so this is the way out after one. After a hang the app must be closed and opened too, because a native call that never returns also blocks every later run. A photo taken during a self-test waits for it.
  5. **A target-37 build**, `-Polc.target37=true`, declares `<uses-feature android:name="android.hardware.npu" android:required="false" />`. The default stays at 36 and declares no NPU. A Gradle check fails either build if it has the other's manifest, and both must pass the offline check.
- **Sources for point 5**, read 30 Dec 2026. "Apps targeting Android 17 must declare the FEATURE_NEURAL_PROCESSING_UNIT hardware feature to directly access the NPU" ([Android 17 release notes, Beta 2](https://developer.android.com/about/versions/17/release-notes)). The constant is `"android.hardware.npu"`, added in API 37 ([PackageManager](https://developer.android.com/reference/android/content/pm/PackageManager)). The element with `required="false"` is the example in the [AOSP NPU manager page](https://source.android.com/docs/core/perf/npu-manager). None of them says what happens to an app that targets 37 without it, or whether an app that targets 36 can still open the NPU.
- **Depends on the amendment to 0005 proposed in #287, which is not accepted.** The GPU step here is `CompiledModel` with CPU fallback off, and is eligible when the runtime says that all of the graph ran on the GPU. If that amendment is rejected, the GPU step has to change. The ladder, the comparison and the switch do not.
- **Consequences.**
  - The CPU is loaded and run in every self-test, also when a GPU is used, and the pair is opened again for each photo. All of it counts towards 0030's 30 seconds.
  - The ladder does not weigh speed. An accelerator that is right and slower than the CPU is still used. The times are on screen, and "Use CPU" is the answer until there are phone figures.
  - Targeting 37 brings Android 17's other changes for such apps, among them read-only files for `System.load` and no opt-out of resizing on large screens ([behaviour changes](https://developer.android.com/about/versions/17/behavior-changes-17)). None has been tried on Android 17.
- **Evidence so far.** Fakes for every outcome, and one run on an Android 16 arm64 emulator with software OpenGL, the unapproved pair and a synthetic reference: the encoder was refused by the GPU and ran on the CPU, the decoder ran on the GPU and agreed with the CPU (IoU 0.9966, score error 0.0008, relative error 0.0025). This says nothing about a phone's GPU.
- **Revisit when.** The first phone figures exist for load, share, agreement and time; #289's licence is settled; or #287 is decided.
