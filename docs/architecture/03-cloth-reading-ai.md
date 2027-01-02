# Cloth reading and on-device AI

Status: draft v1, 17 Dec 2026. Evidence: [R1 on-device AI stack](../research/R1-on-device-ai-stack.md), [R2 camera, measurement and classic CV](../research/R2-camera-measurement-cv.md) section 7, [performance and compatibility](07-performance-and-compatibility.md), decisions 0005, 0006, 0007, 0012, 0017 and 0018 in the [decision log](../decisions/decision-log.md), epics E2 and E8 in the [user stories](../product/03-user-stories.md). Contracts are those of the [system architecture](01-system-architecture.md).

**Latency rule for this document.** Every latency is a published figure on a reference device (source named each time) or a design target. Nothing has been measured on our phones. A figure we derived by arithmetic is marked *estimate*.

## 1. The job

`vision:reading` turns a `RectifiedPlan` (metric raster, 0.5 mm per px, table frame) into a `ClothRecord`: what cloth is usable, where it is uncertain, and what rules it carries. `ml` runs neural networks for it and for nothing else.

| Part of the record | How it is produced | Needs a model? | Why |
|---|---|---|---|
| `outline` | Segmenter mask for region and topology, then gradient snap for the edge | Yes in AI mode | The cloth may match the table, carry a busy print, or have fringes; a box-prompted segmenter separates cloth from table without taps. The edge itself is located by classic CV because the mask is too coarse (section 4). |
| `outline` per-segment uncertainty | Spread between the 0.3 and 0.7 probability contours | Yes in AI mode | This is the model's own doubt, spent as margin only where it exists (0006, 0007, US-209). |
| `holes` | Interior holes of the mask, checked against the background colour | Region from the model; check is classic | Existing cut-outs are what make re-reading after a cut work without taps. |
| `borders` | Edge-profile change point (classic) plus point-prompted bands (AI); tailor confirms | Assists | A border band is a strong 1-D signal along a straight edge; the model helps on bands that are not a simple step. The tailor's tap is final. |
| `flaws` | Tailor taps or draws; colour-threshold sticker; Final: tap-to-outline | Only at the Final | The tailor and customer know the flaws. A sticker detector is a threshold and is called one (0020). |
| `repeat` | FFT autocorrelation | No | Signal processing; labelled as such (0017). |
| `grainAxis`, `oneWay` | Grain parallel to the confirmed selvedge; one-way from a toggle | No | Threads are not resolvable at 0.5 mm per px (R2 section 7). |

Decision 0012 holds: no language model anywhere in this path.

## 2. Three implementations of `ClothReader`

```kotlin
class AiClothReader(runtime: ModelRuntime, shared: ReadingStages) : ClothReader
class ClassicClothReader(shared: ReadingStages) : ClothReader      // no ModelRuntime parameter
class ManualClothReader(shared: ReadingStages) : ClothReader       // no ModelRuntime parameter

class ReadingStages(                       // plain classes over OpenCV, shared by all three
    val edge: EdgeRefiner, val holes: HoleChecker, val border: BorderProfiler,
    val repeat: RepeatEstimator, val flaws: StickerFinder, val geometry: PolygonOps)
```

All three return `ReadResult` = `ClothRecord | Refused(cause, action)` with the same types and units; only `captureMode`, `corrections` and the uncertainty values differ. The mode is chosen per capture (default AI; settings switch; forced to CLASSIC or MANUAL when no backend passed the self-test).

**What "AI off" means, exactly.** For a capture in CLASSIC or MANUAL mode:

1. The reader that runs has no reference to `ModelRuntime`; the dependency is absent from its constructor, so it cannot call it.
2. No model file is opened, mapped or hashed during that capture. `ml` writes one log line per capture: `models_opened=0`.
3. No interpreter is held; if one was warm from an earlier AI capture it is released when the mode switch is made.
4. Profiling shows no encoder memory spike (checked once per device in Android Studio, recorded in the device sheet).
5. Results are not hidden or post-filtered: the record is whatever the classic or manual path produced.

The first-launch self-test does open the models; it is logged separately as `selftest` and is not part of any capture.

## 3. AI path, step by step

**What is built (decision 0030).** The model is a cross-check on the colour reading and never the outline: everything below about the AI outline becoming geometry is not built. `ClothCrossCheck` follows this section except where the exported pair or a drawn-scene test showed otherwise:

- The input is 1024 × 1024, channels first, RGB in 0..1. The crop goes to the top-left without rotation, and the rest is filled with the source's mean colour. Black changes the scores.
- The prompt box is the crop less its 30 mm of bare mat. A box on the crop's border gave wrong masks with high scores. A second decode uses the first mask's bounds grown by 20 mm; if the two masks overlap by less than 0.9 there is no check, because the outline is ambiguous.
- Candidates are compared on the decoder's own 256 × 256 grid, without the padding. One that spills outside the box is passed over, and the comparison below shows it if that was wrong. Only the chosen mask is upscaled.
- The model fills cut-outs in, so an opening that colour found and the model covers is not a difference. There is no hole-point decode and no edge snapping (section 4): one uncertainty covers the whole edge.
- The two outlines are compared in millimetres on the table. A place further apart than both stated uncertainties together is a disagreement, which the tailor has to answer.

### 3.1 Preprocessing from the metric raster

1. **Prompt box.** The inner hull of the tag sheets in the table frame, as an axis-aligned rectangle. The capture gate already guarantees the cloth lies inside it with at least 20 mm margin (R2 section 4.2). On a re-read after a cut the box is the previous outline's bounding box grown by 50 mm, clipped to the hull.
2. **Crop and orient.** Crop the raster to the box. Rotate by 90° if needed so the long side maps to the model's long input side.
3. **Resize.** Area interpolation to fit the model input (MobileSAM AI Hub variant: 720 × 1280, R1) keeping aspect, padded bottom and right. For a 1.2 × 1.1 m box the scale is max(1200/1280, 1100/720) = 1.53 mm per input px (*estimate*).
4. **Normalise** as the exported graph expects (mean and scale read from the model manifest, not hard-coded).
5. Keep the affine `rasterToModel` (rotation, scale, offset) to map prompts in and logits out.

### 3.2 Encoder

One encode per photo on the `Inference` dispatcher. The embedding is kept in memory while the reading screen is open; the encoder interpreter is released right after the encode, the decoder stays warm (section 8.5). Published encoder latency: 32.6 ms on the Snapdragon 8 Elite Extreme Gen 6 NPU via TFLite, 402.9 ms on 8 Elite Gen 5 (Qualcomm AI Hub, MobileSAM card); about 1 s on a weak phone's CPU (*estimate* from the published 966 ms SA7255P CPU row).

### 3.3 Prompts

| Prompt | Source | Decodes |
|---|---|---|
| Box | Section 3.1 step 1 | 1 (multimask, if the export exposes it) |
| Hole check point | Centroid of an inconclusive hole (section 3.5) | 0 to n |
| Border points | 8 to 12 points 15 mm inside each straight edge (section 3.6) | up to 48 |
| Tailor tap | Positive or negative point added to the box prompt; re-decode only | 1 per tap |

Published decoder latency: 1.7 ms per prompt on the 8 Elite Extreme Gen 6 NPU (AI Hub). On CPU, 20 to 80 ms per prompt is unverified (R1). Fifty decodes are therefore about 0.1 s on that NPU and 1 to 4 s on a CPU (*estimate*); on CPU the border prompts are capped at 6 per edge.

### 3.4 Mask selection

For each candidate mask: `score = predictedIoU × stability`, where stability is area(p ≥ 0.7) / area(p ≥ 0.3). Discard a candidate if its largest component covers under 5% or over 95% of the box, or if more than 30% of the box perimeter lies inside it (the mask has taken the table). Keep the highest score. If none survives, or the best score is under 0.6 (starting value), refuse: cause "outline ambiguous", action "tap the cloth once, use the mat, or switch to manual". Tailor taps re-run selection with the same rules.

### 3.5 Holes (existing cut-outs)

1. Interior holes of the selected 0.5 mask with area ≥ 4 cm² (400 mm², 1600 raster px at 0.5 mm per px) are candidates (US-202). Smaller ones are returned as skipped regions (below), never dropped.
2. Colour check: the median Lab of the hole interior (eroded by 2 mm) against the background sampled from the ring between the outline and the prompt box. ΔE ≤ 10 means background showing through: confirmed hole. ΔE ≥ 25 suggests a dark motif: proposed as filled.
3. Between the two, one decode with a positive point at the hole centroid. If the returned mask covers the hole with IoU ≥ 0.6 and lies outside the cloth mask, it is a hole; otherwise it is proposed as filled. Holes accepted this way are shown with a "check" marker for the tailor.
4. Each hole is edge-refined like the outline (section 4), with its uncertainty growing the hole outward.
5. Only a hole confirmed by colour is settled without the tailor. Every other candidate, including one proposed as filled, waits for a tap, and stays a hole until then. The colour check cannot tell a printed motif from a real cut-out that shows a floor tile, another cloth or a shadow instead of the mat, and reading a real cut-out as cloth ruins the piece laid over it. The price is one tap per large dark motif.

**Skipped regions (classic mode and the hole check).** Closing by 2 mm fills gaps up to about 4 mm wide, and openings up to 4 cm² are not reported as cut-outs. The segmenter returns each as a `SkippedRegion` in `ClassicMatResult.Outline.skipped`: pixel-edge bounds in the crop's metric frame, area, and whether it was a closed gap or a small hole. The hole check returns its own small openings the same way.

- Not listed: closing that reaches no more than 2.5 mm in from a reported edge. That is the uncertainty an unrefined classic edge already carries.
- Not detectable: a slit so thin that blur leaves no pixel nearer the mat colour than the cloth. The tailor's own check of the cloth stays necessary.
- What the tailor must do: the studio marks and numbers each region on the cloth picture. The tailor either says a region is not a hole or marks it as damage, and cannot go on until every one is answered. Nothing is accepted by default, and a new scan clears the answers. Damage is kept clear by its box grown by 2.5 mm, and an unanswered region counts as damage (decision 0029).
- `ClassicClothReader` refuses with `classic_read.unconfirmed_gaps` while any region is unanswered, because `ClothRecord` has no place to carry one (proposed decision 0025).

### 3.6 Border-band candidates and the one-tap confirmation

1. Straight edges: RANSAC lines on the refined outline; keep segments of at least 300 mm.
2. Classic profile per edge (R2): Lab mean and local standard deviation as a function of distance from the edge, averaged along it; a two-segment least-squares split within 300 mm gives width `w_cv`. Valid if the inner boundary is parallel to the edge within 3 mm along its length.
3. AI candidates: decode each border point; keep masks that are long thin bands parallel to the edge (aspect ratio over 8, width 20 to 200 mm); merge per edge to give `w_ai`.
4. A candidate is shown if either exists. If both exist and agree within 5 mm, the band's inner line is the classic line and the candidate is marked "strong"; if they disagree, both lines are drawn and the tailor picks one.
5. The tailor taps confirm or reject per edge; the width is shown in inches (US-203). Only confirmed bands go into `ClothRecord.borders` with `confirmed = true`. Pallu and cross-borders are the same procedure on the end edges.

### 3.7 Flaws

Tap a point and draw (freehand or polygon) with a note; source `tailor`. Coloured flaw stickers are found by an HSV threshold and morphology, proposed, and accepted by the tailor; source as stated in conflict C5. Each flaw is a forbidden region; the solver grows it by the guard. Tap-to-outline is a Final extension (section 11.2).

## 4. Edge refinement and uncertainty

Applies to the AI outline and holes, and with a different uncertainty source to CLASSIC.

**Contour extraction.** Upsample the decoder's low-resolution logits to the raster crop at 0.5 mm per px through `rasterToModel` (bilinear on logits, then sigmoid). Threshold at 0.5, close by 2 mm, keep the component that overlaps the box centre most, extract outer contour and holes (`RETR_CCOMP`). Also extract the p = 0.3 and p = 0.7 iso-contours. The low-resolution mask size is read from the decoder's output tensor; if it is a quarter of the input, one cell is about 6 mm on the cloth (*estimate*, 4 × 1.53 mm), coarser than the 4 to 5 mm assumed in 0006 (open item O3).

**Gradient snapping on the 0.5 mm raster.**

1. Resample the 0.5 contour every 1 mm. At each sample take the outward normal (smoothed over 5 mm).
2. Gradient image: L channel of Lab, Gaussian σ = 0.5 mm, Sobel. Sample the gradient projected on the normal at 0.25 mm steps over ±3 mm (0006), bilinear.
3. Accept the peak if it has the polarity of the segment's median cloth-to-background contrast, its magnitude is at least 3 times the local noise (median absolute deviation of the gradient in a 10 mm patch), the second peak is under 0.7 of the first, it lies between the 0.3 and 0.7 crossings widened by 1 mm, and it is not at the window limit. Sub-pixel position by a parabola through three samples.
4. Rejected samples keep the 0.5-contour position. Offsets are median-filtered over 5 mm. Peaks at the window limit are counted and logged (`snap_at_limit_pct`).

**Simplification.** Douglas–Peucker with 1 mm tolerance. For every output segment record `dpOut`, the largest outward distance of the dropped points from that segment.

**Uncertainty per segment, in mm.** For each sample, `s` = distance along the normal between the 0.3 and 0.7 crossings. For a segment:

```
u_seg = roundUp0.5( max(0.5, P90(s over samples)) + dpOut + (rejectedShare > 0.5 ? 0.5 : 0) )
```

If `u_seg` exceeds 10 mm on any segment over 50 mm long, the record is still produced but the segment is highlighted and the tailor is asked for a tap or a drag before confirmation. Holes use the same rule with "outward" meaning into the hole.

**Hand-off to the solver.** `UncertainPolygon` carries vertices in mm and one `Mm` per segment. The solver's effective guard on a segment is `baseGuard + u_seg` (0007); reading never adds `baseGuard` itself, so nothing is counted twice. Rasterising at 5 mm with partial cells blocked is the solver's conservatism and is not counted here either (R2 section 5.3).

## 5. Classic path (CLASSIC, against the dark mat)

1. Lab conversion of the raster crop. Mat colour = median Lab in a 30 mm ring just inside the prompt box.
2. Mat check: if the ring's Lab spread (P90 ΔE from its median) exceeds 8, the background is not the mat; refuse: "classic mode needs the mat; lay it or switch mode".
3. Distance map ΔE from the mat colour; Otsu threshold. Contrast check: if the cloth's median ΔE from the mat is under 10, or Otsu's separability η is under 0.5, refuse: "cloth too close to the mat colour; turn the mat over, or use AI or manual". This is the dark-cloth-on-dark-mat case (0018).
4. Close by 2 mm; largest component is the cloth; interior holes over 4 cm² where the mat shows through are cut-outs (no colour ambiguity, because the background is known). Closed gaps and smaller holes are returned as skipped regions for the tailor (section 3.5).
5. Edge refinement as in section 4, with the gradient taken on the ΔE map. Uncertainty per sample is the 10% to 90% transition width of the ΔE profile along the normal; the same P90, `dpOut` and rounding rules apply.
6. Border: classic profile only (section 3.6 step 2). Repeat and flaws as in AI mode.

GrabCut seeded by the tag quad (R1's suggestion for a matless classic mode) is not in version 1 (open item O6).

## 6. Manual path (MANUAL)

The raster is shown with pan and zoom and a 4× loupe under the finger. The tailor starts from a rectangle inset 50 mm from the prompt box and drags its corners to the cloth corners; tapping an edge adds a vertex; long-press removes one. Cut-outs and flaws are drawn as polygons; a border is a line dragged parallel to a chosen edge. No snapping, so the comparison with the AI is clean. Uncertainty per segment is the larger, over its two vertices, of 1 mm and the raster mm per screen pixel at the zoom where the vertex was last placed. `corrections` counts every vertex operation.

## 7. Print repeat (signal processing)

Runs in every mode on the usable region (outline minus holes, flaws and confirmed border bands).

1. Window: the largest axis-aligned square up to 600 mm inside the region, resampled to 1 mm per px. If it is under 250 mm, the result is "no estimate" and the tailor is asked.
2. Plain-cloth test: if the illumination-flattened L channel has a standard deviation under 2 (8-bit units), propose `None`.
3. Flatten illumination by dividing by a 50 mm Gaussian blur; use L, or gradient magnitude when L's standard deviation is under 6. Hann window; normalised autocorrelation as IFFT(|FFT|²), so the zero lag is 1.
4. Peaks: non-maximum suppression with a 5 mm radius, sub-pixel parabolic refinement, lags of 10 mm to half the window.
5. Lattice: `v1` = shortest peak with height ≥ 0.3; `v2` = shortest non-collinear peak with height ≥ 0.3. Predicted points `a·v1 + b·v2` for |a|, |b| ≤ 2 (not both zero) inside the lag range; a hit is a detected peak within 2 mm.
6. Confidence `c = min(h(v1), h(v2)) × hits / predicted`. A single direction (stripe) uses `h(v1)` and the hits along `v1` only.

| Outcome | Condition (starting values) | What the tailor sees |
|---|---|---|
| Regular, accepted | hits ≥ 6 and c ≥ 0.5 | Repeat in mm in both directions and the confidence, a lattice overlay; one tap to accept |
| Ask | 0.2 ≤ c < 0.5, or hits < 6 | Best guess pre-filled; choose: accept, enter the value, irregular, plain |
| Irregular (proposed) | c < 0.2 and not plain | "No repeat found": choose irregular, enter the value, or plain |
| None (proposed) | Plain-cloth test passed | "Plain cloth": confirm |

`Irregular` is set only by the tailor's choice; the app proposes it. With `Irregular`, rules that need print phase (US-408) are reported as unavailable rather than guessed. Repeats over 300 mm are outside what this window can detect and are entered by hand. The screen labels this as "measured by pattern analysis", not AI (0017).

## 8. The `ml` module

### 8.1 Model files and checksums

| `ModelId` | File (assets/models/) | Size (published) | Round |
|---|---|---|---|
| `MOBILESAM_ENC` | `mobilesam_encoder_fp32.tflite` | 26.6 MB | Round 2 |
| `MOBILESAM_DEC` | `mobilesam_decoder_fp32.tflite` | 23.7 MB | Round 2 |
| `EDGETAM_ENC` | `edgetam_encoder_{fp32,w8a8}.tflite` | 33 MB float | Final, if adopted |
| `EDGETAM_DEC` | `edgetam_decoder_fp32.tflite` | 23.7 MB | Final, if adopted |
| `MAGICTOUCH` | `magic_touch.task` (MediaPipe) | Small | Only if the fallback is adopted |

`assets/models/manifest.json` lists per file: SHA-256, input and output tensor names, shapes and types, normalisation, source URL, licence, export tool and version. Hashes are written by `tools/models/pin.py` when the files are fetched; none are fixed yet. Verification streams the file through SHA-256 before the first load after install or update; the result is cached keyed on the APK's `lastUpdateTime` and file size. A mismatch disables that model, logs `checksum_mismatch` and forces CLASSIC.

### 8.2 Backend chain

`NPU_QNN` (Qualcomm QNN LiteRT delegate) → `GPU` (LiteRT GPU delegate) → `CPU` (XNNPACK). Same `.tflite` at every step. The self-test also tries LiteRT `CompiledModel` with `Accelerator.NPU` and records it as a probe; captures do not use it unless decision 0005 is changed after the loaner test. Each model chooses its backend independently (the decoder may run on GPU while the encoder runs on the NPU). The QNN step is skipped when the SoC is not Qualcomm or the delegate fails to load. MediaPipe's segmenter, if adopted, runs outside this chain (conflict C7).

How the cross-check (0030) walks this chain today, what it holds a GPU or NPU against, and the "Use CPU" switch are in proposed decision 0033. In code: `BackendLadder` and `CpuAgreement`.

### 8.3 First-launch self-test with reference tensors

```kotlin
data class BackendTrial(val model: ModelId, val backend: Backend, val loaded: Boolean,
    val nodesDelegated: Int, val nodesTotal: Int, val cosine: Double, val maxAbsErr: Double,
    val maskIoU: Double?, val initMs: Long, val runMs: Long, val passed: Boolean, val reason: FallbackReason?)
data class BackendReport(val trials: List<BackendTrial>, val chosen: Map<ModelId, Backend?>,
    val soc: String, val fingerprint: String, val delegateVersion: String?)
```

- Reference input: one real rectified cloth crop, preprocessed and stored as `ref_input.bin`, plus a fixed box prompt. Reference outputs: produced on the laptop by running the same `.tflite` on CPU in fp32 (`tools/`), stored as `ref_embed.bin` and `ref_mask.bin`.
- Pass: encoder embedding cosine ≥ 0.995 against the reference; decoder mask (p ≥ 0.5) IoU ≥ 0.98 and predicted IoU within 0.02. NPU and GPU run in reduced precision, hence tolerances rather than equality (starting values; set from the first device runs).
- Runs at first launch behind a "Preparing the phone" screen and again when the build fingerprint, app version or delegate version changes. The report is stored and shown on the probe screen (US-807).

### 8.4 The 90% delegated-node rule

A backend is accepted for a model only if the outputs pass **and** `nodesDelegated / nodesTotal ≥ 0.90` (0005). Otherwise the reason `partial_delegation<90%` is recorded and the next backend is tried. CPU is accepted on output match alone. The published 32.6 ms versus 402.9 ms for the same MobileSAM file on two Snapdragon generations (AI Hub) is the reason: a delegate flag says nothing about where the nodes ran. How the node count is read on each backend is open item O1.

### 8.5 Compiled-graph cache and lifecycle

- QNN: delegate context cache, GPU: delegate serialisation, both in `noBackupFilesDir/ml-cache/` under a key of model SHA-256, delegate version and build fingerprint. A key mismatch deletes and rebuilds. The exact API names are to be confirmed when the dependency is pinned. First NPU initialisation is slow while the graph compiles; R1 cites 7.5 s then 0.2 s cached for ResNet-152 on LiteRT's JIT path (Google's page, not our model or phone).
- States: `Released → Loading → Warm → Running → Warm → Released`. Warm on entering the capture screen (load plus one run on the reference input, off the main thread). The encoder is released after its single encode; the decoder stays warm while the reading screen is open; everything is released after 30 s idle or on leaving the capture flow (07). All calls are serialised on the `Inference` dispatcher.

### 8.6 Thermal step-down

Before each encode, read `PowerManager.currentThermalStatus` and `getThermalHeadroom(10)`. At MODERATE or worse, move one step down the chain for that encode and skip optional refinement (section 11.1), per 07. At SEVERE, do not encode: propose CLASSIC or MANUAL to the tailor. Never switch mid-inference. Whether stepping from NPU to GPU actually reduces heat is open item O5.

### 8.7 Inference log record

One `LogEntry` per inference through `RunLog`, JSONL in the order's log, and a chip on screen ("Outline · NPU · 34 ms").

**Who writes it.** The caller of `ModelRuntime.run` writes the entry, because only the caller knows the order, capture, mode and stage, and the result figures exist only after its own post-processing. `ml` logs nothing for a run; it returns what it knows as `InferenceResult.facts` (the Runtime, Device and Fallback groups, `model_sha256`, and `init_ms` and `run_ms` from the Timing group). `vision:reading` adds the Identity and Result groups and the rest of the Timing group (`preprocess_ms`, `postprocess_ms`, `prompts_n`), and records the entry once the stage is finished. The one exception is the self-test: `ml` is its own caller there, so `ml` writes the `selftest` entries. On a `selftest` entry `order_id`, `capture_id` and `mode` are absent, and the Result group is absent. On `encode` and `tile_encode` entries the Result group is absent; `delegate_version` is absent on CPU.

**What each timing covers.** `ml` measures `init_ms` (loading and compiling the graph; 0 once warm) and `run_ms` (the delegate call alone). The caller measures the other two, since that work is the caller's: `preprocess_ms` is the time from the metric raster to the input tensors (section 3.1), and `postprocess_ms` is the time from the output tensors to the stage's finished result, which for a `decode` includes choosing the mask, upscaling it and snapping its edge. So the four figures add up to the whole cost of a stage. The caller also sets `prompts_n`. On a `decode` whose mask was never snapped (rejected first, or the snap was skipped), `edge_uncertainty_mm_p95`, `snap_accept_pct` and `snap_at_limit_pct` are absent.

| Group | Fields |
|---|---|
| Identity | `ts`, `order_id`, `capture_id`, `mode`, `stage` (`selftest`, `encode`, `decode`, `tile_encode`), `model_id`, `model_sha256` |
| Runtime | `runtime_version`, `delegate_version`, `accel_requested` (chain), `accel_actual`, `delegate_status` (`ok` or `failed:<reason>`), `nodes_delegated`, `nodes_total`, `cache_hit` |
| Timing | `init_ms`, `preprocess_ms`, `run_ms`, `postprocess_ms`, `prompts_n` |
| Result | `mask_iou_pred`, `stability`, `edge_uncertainty_mm_p95`, `snap_accept_pct`, `snap_at_limit_pct` |
| Device | `pss_mb_peak`, `thermal_status`, `thermal_headroom`, `battery_pct`, `soc_model`, `device_model`, `page_size` |
| Fallback | `fallback_reason`: `soc_unsupported`, `delegate_load_failed`, `partial_delegation<90%`, `selftest_mismatch`, `checksum_mismatch`, `thermal_moderate`, `thermal_severe`, `user_forced` |

`android.os.Trace` sections `OLC/encode` and `OLC/decode` wrap each call.

## 9. Model cards

**Nothing in these cards has been verified by us yet.** Every row under "verified ourselves" reads "nothing yet" until the device sheet is filled.

| | MobileSAM (primary) | EdgeTAM (Final candidate) | MediaPipe Interactive Segmenter, MagicTouch (fallback) |
|---|---|---|---|
| Licence | Apache-2.0 on the Qualcomm card; AI Hub compiled-asset licence to be read | Apache-2.0 (AI Hub page) | Library Apache-2.0 (unverified); model licence not stated on the task page; read the model card |
| Size | Encoder 6.95 M params, 26.6 MB; decoder 6.16 M, 23.7 MB; float only | Encoder 8.3 M, 33 MB; memory encoder 1.2 M, 4.6 MB; decoder 6.22 M, 23.7 MB; float and w8a8 | Small CNN |
| Input | 720 × 1280; box and point prompts | 1024 × 1024; box and point prompts | 768 × 768 int8; strokes or points, no box |
| Published latency | Encoder 32.6 ms (8 Elite Extreme Gen 6, NPU, TFLite), 43.1 ms (8 Elite Gen 6), 402.9 ms (8 Elite Gen 5 For Galaxy); decoder 1.7 ms (8EE6); CPU 966 ms on SA7255P. Source: huggingface.co/qualcomm/MobileSam | Encoder 6.2 ms float, 2.0 ms w8a8; decoder 2.2 ms float, 2.1 ms w8a8 (8EE6, TFLite). Source: huggingface.co/qualcomm/EdgeTAM README | CPU 208 ms, GPU 581 ms on a Pixel 10. Source: MediaPipe interactive segmenter page |
| Limits | Low-resolution mask; coarse on zari and fringes; float only; box prompt not named on the card (O2) | Exported as encoder, memory encoder and video decoder only, no image decoder; a single photo would run as the first frame with an empty memory, unverified (O9); w8a8 accuracy unknown | No NPU; tap-driven, so zero-tap needs a synthetic centre point; possible native clash with LiteRT; outside the `ModelRuntime` chain |
| Verified ourselves | Nothing yet | Nothing yet | Nothing yet |
| Adopt when | Outline gate passes (0006) | O9 passes: outline within 1 mm of MobileSAM on the 10 photos, w8a8 within 1 mm of float. Then it replaces MobileSAM for Round 2 as well | MobileSAM cannot be made to run or pass the self-test on any backend |

## 10. AI on, classic, manual: comparison protocol

**Set.** The 10 outline-gate photos (US-201), each captured once; all three modes run on the same `RectifiedPlan`, so capture variance is excluded. Conditions: 5 on the mat, 5 on the bare table; at least 2 dark cloths and 2 busy prints. One steel-rule rectangle (R2 test 4) gives an absolute reference; for the others the reference is a careful manual outline traced by a second person at full zoom.

**Procedure.** Mode order randomised per photo. The operator works until they would accept the outline. Timer runs from the reading screen showing to the tailor's confirm. Taps = every touch that changes the record.

**Metrics.** Seconds; taps; outline error = P95 and maximum boundary distance to the reference, in mm; within guard = maximum error ≤ `baseGuard`; holes found / present; confirmed border width error in mm; compute ms; backend; peak PSS. A refused read counts as a failure with its time.

| Mode | Photos read (of 10) | Median s | Median taps | P95 error mm | Max error mm | Within guard (of 10) | Holes found | Border width error mm | Backend | Compute ms | Peak PSS MB |
|---|---|---|---|---|---|---|---|---|---|---|---|
| AI | — | — | — | — | — | — | — | — | — | — | — |
| CLASSIC | — | — | — | — | — | — | — | — | none | — | — |
| MANUAL | — | — | — | — | — | — | — | — | none | — | — |

Split by condition (mat, bare table) in a second table of the same shape. The table is produced by `tools/compare_modes.py` from the exported run logs and the reference polygons; it is the evidence for US-802 and the outline gate. If AI is within guard on fewer than 8 of 10, 0006's fallback applies: MANUAL becomes the default and the AI assists.

## 10a. Cut verification (US-704)

A Should for Round 2; the first Final item only if it did not ship.


After a cut, the new photo is read as usual. The new outline is aligned rigidly to the planned cloth (the stale-plan alignment). Removed region = planned usable cloth minus current cloth (polygon difference). It is matched to the planned piece's `cutLine` by IoU (≥ 0.7). Along the piece boundary, the signed distance from the `cutLine` to the removed region's boundary is sampled every 5 mm; the report gives the largest inward and outward deviation, where it is, and "cut matches plan within X mm" or "cut is 9 mm inside the line on the left sleeve". A deviation over the guard band is reported to the tailor and logged.
**Acceptance:** 12 cuts in cotton with deliberate offsets of 0, 5 and 10 mm (4 each), steel-rule checked: reported deviation within ±(baseGuard / 2) of the measured value on all 12; zero "matches plan" reports when the offset is ≥ the guard band.

## 11. Final-only extensions

### 11.1 Tiled boundary refinement on the NPU (US-211)

Tiles of about 360 × 640 mm, so the model input is near 0.5 mm per px, placed along the coarse outline with 20% overlap: about 7 to 10 tiles for a 1.1 × 1.0 m cloth (*estimate*). Each tile: crop, encode, decode with a box (coarse-mask bounding box within the tile), two positive points 15 mm inside and two negative points 15 mm outside the coarse edge. Logits are blended in overlaps with cosine weights into a boundary band, then section 4 runs unchanged. Runs only when the encoder's backend is `NPU_QNN` and thermal status is below MODERATE. Cost: 9 × 32.6 ms = 0.29 s of encoder time for MobileSAM, or 9 × 2.0 ms for EdgeTAM w8a8 (*estimate* from AI Hub figures). Logged as `tile_encode`.
**Acceptance:** on the 10 photos on the iQOO 16, P95 outline error lower than the Round 2 path on every photo or equal within 0.2 mm, none worse by more than 0.5 mm, maximum error ≤ 3 mm on at least 8 of 10, added latency ≤ 600 ms measured.

### 11.2 Tap-to-outline flaws (US-210)

A tap encodes a 200 × 200 mm crop around it (flaws are smaller than a global mask cell), then decodes with the tap as a positive point. Accept a mask that contains the tap, has area under 0.04 m², and does not touch the crop border; edge-refine; grow by its uncertainty; source `model`; the tailor accepts or edits.
**Acceptance:** on 20 marked flaws (stains, pulls, stickers) on plain and printed cloth, at least 16 accepted without edit, each covering ≥ 98% of the hand-traced flaw with area ≤ 2 times it, under 1 s from tap to outline on the iQOO 16.

## 12. Failure modes

| Failure | Detected by | Handling |
|---|---|---|
| Cloth colour close to table | Mask score < 0.6, or classic contrast check | Refuse with action: tap, mat, or switch mode |
| Mask takes the table | Box-perimeter rule (3.4) | Discard candidate; next candidate or refuse |
| Dark motif read as hole, or hole read as motif | Colour check plus point decode (3.5) | Stays a hole until the tailor answers |
| Slit or small cut-out read as cloth | Skipped regions (3.5) | Shown with a count; the tailor answers each |
| Lifted or fringed edge | Large 0.3–0.7 spread | Wider `u_seg`; > 10 mm asks for a tap |
| Snap jumps to a print edge | Polarity, uniqueness and band rules | Sample rejected; position kept at 0.5 contour |
| Border misread on busy prints | AI and classic disagree | Both lines shown; tailor picks or rejects |
| Repeat wrong on irregular print | Low `c` | Tailor asked; `Irregular` blocks phase rules |
| Model file corrupt | SHA-256 | Model disabled, CLASSIC forced, logged |
| Delegate fails or partially delegates | Self-test | Next backend, reason logged |
| Outputs differ by backend | Self-test tolerance | Backend rejected |
| Thermal limit | Thermal status before encode | Step down or propose CLASSIC |
| Out of memory during NPU graph build | `OutOfMemoryError` or delegate error at init | Next backend; logged `delegate_load_failed` |
| Reading screen left mid-run | Structured concurrency | Cancelled; interpreters released |

## 13. Licence and attribution obligations

MobileSAM and EdgeTAM: keep the Apache-2.0 text and any NOTICE, state our modifications (export, quantisation). Qualcomm AI Hub compiled assets: read the asset licence before shipping; if it restricts redistribution, export our own TFLite from the Apache-2.0 source. QNN delegate and runtime: proprietary Qualcomm licence; read the redistribution clause before the APK is shared. LiteRT and OpenCV: Apache-2.0 notices. MagicTouch: model licence unknown; not shipped until read. EdgeSAM (non-commercial) and FastSAM or YOLO-seg (AGPL-3.0) are not used. All credits appear in `THIRD_PARTY_NOTICES`, the in-app licences screen and the repository README.

## 14. Open items

| # | Item | Owner | Closed by |
|---|---|---|---|
| O1 | How to read delegated and total node counts on QNN and GPU from Kotlin (likely a small JNI shim over the C API) | A | Spike on the dev phone |
| O2 | AI Hub MobileSAM decoder signature: box input (the card names only points and masks), multimask output, mask input, low-resolution mask size. Without a box input, pass the box as its two corner points; without those, export the decoder from source (0006, amended 18 Dec) | A | Inspect the exported file before reading code depends on it |
| O9 | EdgeTAM on a single photo: the video decoder with an empty memory, on the ten gate photos. Pass: outline within 1 mm of MobileSAM; then it becomes primary (0006, amended 18 Dec) | V | A spike of half a day or less |
| O3 | Mask cell may be about 6 mm (*estimate*), not 4 to 5 mm; ±3 mm snap may be too narrow | V | Snap offset distribution and `snap_at_limit_pct` on the 10 photos |
| O4 | All thresholds in sections 3 to 7 are starting values | V | Comparison protocol and the 20-case set |
| O5 | Thermal step-down from NPU to GPU may raise heat | A | Perfetto trace over 15 minutes |
| O6 | Matless classic mode (GrabCut) for shops that refuse the mat | V | Interviews (0018) |
| O7 | Repeats over 300 mm and stripes | V | Test prints |

## 15. Conflicts raised (all settled 17 Dec 2026)

C1 to C6, C8 and C10 are in the revised contracts in 01-system-architecture. C7: the MediaPipe fallback, if ever used, is a separate `ClothReader` with its own runtime (decision 0006). C9: the self-test budget excludes first graph compilation, which gets a progress screen. O8: cut verification is a Should for Round 2 and the first item at the Final if it does not ship.

The system architecture is unchanged by this document. These need a decision record.

| # | Conflict | Proposal |
|---|---|---|
| C1 | `ModelRuntime.run(model, input: Tensor)` takes one tensor; the SAM decoder takes several named inputs and returns masks and IoU scores. No lifecycle calls. | `run(model, inputs: Map<String, Tensor>): InferenceResult` with named outputs; add `warm(model)` and `release(model)`. |
| C2 | `ClothReader.read` is one-shot; taps, border confirmation and hole checks need the cached embedding across calls. | Add `open(plan, hints): ReadSession` with `suspend fun apply(edit: ReadEdit): ReadResult`, or document that `vision:reading` exposes it outside the contract. |
| C3 | `ReadHints` is not defined. | Fields: mode, previous `ClothRecord?`, taps, mat present, planned layout (for cut verification). |
| C4 | `PrintRepeat.Regular(dx, dy, confidence)` cannot express half-drop lattices, stripes or phase; no source field. | `Regular(v1: VecMm, v2: VecMm?, phase: VecMm?, confidence, source: Measured \| Tailor)`. |
| C5 | `Flaw.source` is `tailor \| model`; the sticker threshold is neither (0020). | Add `sticker`. |
| C6 | `ClothRecord`'s frame is not stated; reading works in the table frame, the solver wants the cloth frame, which exists only after edges are confirmed. | Record in table frame plus `tableToCloth: Rigid2D` set at confirmation. |
| C7 | MagicTouch runs through MediaPipe, not LiteRT tensors, so it cannot sit behind `ModelRuntime` as written. | Accept a second runtime adapter or drop the fallback. |
| C8 | No type for cut verification (US-704); `StaleResult` covers only Same, Slid, Changed. | `CutCheck(pieceId, maxInward: Mm, maxOutward: Mm, where: EdgeRef, withinGuard: Boolean)`. |
| C9 | 07 calls the self-test "one-second"; first NPU graph compilation may take several seconds. | State the self-test budget as excluding first compilation, and show a progress screen. |
| C10 | `RectifiedPlan` has `tableBounds` but not the tag-sheet inner hull needed for the box prompt and mat ring. | Add `tagHull: PolygonMm`, or confirm `tableBounds` is that hull. |
