# R1: On-device AI stack for One Last Cut

Researcher: on-device AI. Written 17 Dec 2026. Scope: runtime, segmentation model, pipeline, other AI jobs, packaging and licences. No code.

Evidence tags: **[page read]** = I opened the page (via WebFetch, see Method). **[snippet]** = search-result summary only. **[memory, unverified]** = from training data, not checked this session. Every latency number below is a vendor or Qualcomm AI Hub measurement on a reference device, not ours. Nothing here has been measured on our phones yet.

---

## 1. Summary and recommendation

**Chip.** The iQOO 16 uses the **Snapdragon 8 Elite Extreme Gen 6** (announced at IMC 2026; India model pairs it with iQOO's Q4 gaming chip) [snippet, several outlets: https://cxotoday.com/media-coverage/iqoo-16-announced-at-imc-2026-with-snapdragon-8-elite-extreme-gen-6/ , https://www.91mobiles.com/hub/iqoo-16-snapdragon-8-elite-gen-6-india-launch-soon-specs/ , https://www.gizbot.com/mobile/news/iqoo-16-dual-chip-setup-confirmed-for-india-snapdragon-8-elite-extreme-gen-6-q4-gaming-chip-130023.html]. Our notes are correct. Part number: Gen 6 = SM8950 per ServeTheHome, Extreme = SM8975 per one outlet [snippet, unverified; https://www.servethehome.com/qualcomm-unveils-snapdragon-8-elite-gen-6-and-elite-extreme-gen-6-next-gen-flagship-mobile-chips/]. The NPU is reported as architecturally very close to the 8 Elite Gen 5 [snippet, same source]. Read `Build.SOC_MODEL` on the loaner at hour 0.

**Runtime: LiteRT, one `.tflite` per model, with an ordered accelerator chain.**
1. **NPU:** Qualcomm's QNN delegate for LiteRT (`com.qualcomm.qti:qnn-litert-delegate` + `com.qualcomm.qti:qnn-runtime`, Maven Central, newest seen 2.50.0 / 2.49.0) [snippet]. This is the path for which Qualcomm AI Hub **publishes measured numbers on the 8 Elite Extreme Gen 6** (TFLite assets built with QAIRT 2.51) [page read, https://huggingface.co/qualcomm/MobileSam]. Second NPU option: LiteRT `CompiledModel` with `Accelerator.NPU`, but Google's Qualcomm support list stops at the **8 Elite Gen 5 (SM8850)**; Gen 6 is not listed [page read, https://developers.google.com/edge/litert/next/qualcomm].
2. **GPU:** LiteRT GPU (`com.google.ai.edge.litert:litert-gpu`) [page read, https://developers.google.com/edge/litert/next/npu].
3. **CPU:** LiteRT CPU (XNNPACK).
Same model file at every step. Each run logs which step actually executed it.

**Segmentation model.**
- **Primary: MobileSAM** (Apache-2.0 [page read, Qualcomm card]). Ready TFLite/ONNX/QNN assets on Qualcomm AI Hub; encoder 32.6 ms and decoder 1.7 ms on the 8 Elite Extreme Gen 6 NPU via TFLite [page read]. Standard SAM prompt interface: a **box prompt comes free from the four corner markers**, so the happy path needs no taps.
- **Upgrade candidate for the Final: EdgeTAM** (Apache-2.0 [page read, https://aihub.qualcomm.com/models/edgetam]). Encoder 6.2 ms float / 2.0 ms w8a8 on the same chip via TFLite [page read, https://huggingface.co/qualcomm/EdgeTAM/blob/main/README.md]. SAM 2 lineage, and it can track the cloth across preview frames (drag detection). Risk: Qualcomm's export is split for video (memory encoder + video decoder); single-still prompting through that split is unverified.
- **Fallback model: MediaPipe Interactive Segmenter (MagicTouch)**. One Gradle line, `setImage` once then `segment(strokes)` per tap, CPU/GPU only, 208 ms CPU / 581 ms GPU on a Pixel 10 [page read, https://developers.google.com/edge/mediapipe/solutions/vision/interactive_segmenter]. Licence not stated on the page; check the model card before shipping.
- **AI-off baseline: classic CV** (marker-quad-seeded GrabCut plus colour clustering) and **manual tracing**. Both are timed against the AI.
- **Excluded:** EdgeSAM. Its licence is **S-Lab License 1.0, non-commercial only** [page read, https://raw.githubusercontent.com/chongzhou96/EdgeSAM/master/LICENSE]. FastSAM and YOLO-seg are excluded too: Ultralytics AGPL-3.0 [memory, unverified].

**What makes the AI necessary, not decorative** (answers kill-shot 4):
1. **Zero-tap capture.** Marker quad, then box prompt, then cloth mask, holes (existing cut-outs) and border band. Re-run on every new photo after a cut.
2. **Uncertainty-aware guard band (new).** Read the per-edge confidence from the mask logits (distance between the 0.3 and 0.7 logit contours, in mm) and pass it to the solver as a local guard band. The model's doubt shrinks usable cloth only where the edge is doubtful. This changes the answer and can be measured.
3. **Cut verification (new).** After each cut, diff the new mask against the plan and say "cut matches plan within X mm" or "cut is 9 mm inside the line on the left sleeve". Geometry on top of AI output, but impossible without automatic re-capture.

**3-day verdict (Round 2):** MobileSAM TFLite from AI Hub; LiteRT GPU, then CPU, on whatever phone we have; add the QNN delegate if that phone is Snapdragon. Print repeat by FFT autocorrelation, labelled honestly as signal processing. Android system TTS for speech. No LLM, no ASR.
**30-hour Final:** the same build. Hours 0–4: prove the QNN-delegate NPU path on the iQOO 16 and log it. Then optionally switch to EdgeTAM w8a8 and NPU tiling for sharper edges.

---

## 2. Runtime comparison

| | **LiteRT + Qualcomm QNN delegate** (recommended) | **LiteRT CompiledModel, `Accelerator.NPU`** | **ONNX Runtime Mobile + QNN EP** | **ExecuTorch + Qualcomm backend** | **QNN / AI Engine Direct used directly** | **MediaPipe Tasks** |
|---|---|---|---|---|---|---|
| Version / coordinates | `com.google.ai.edge.litert:litert` (docs show 2.3.0 in quickstart; release table lists 2.4.1 as latest) [snippet, https://developers.google.com/edge/litert/android]; `com.qualcomm.qti:qnn-litert-delegate:2.50.0`, `com.qualcomm.qti:qnn-runtime:2.49.0` newest seen [snippet, https://central.sonatype.com/artifact/com.qualcomm.qti/qnn-litert-delegate/2.50.0] | `litert`, `litert-gpu`; NPU libs as Maven packages since 2.3.0 [page read, https://developers.google.com/edge/litert/next/npu] | `com.microsoft.onnxruntime:onnxruntime-android-qnn` (javadoc shows 1.27.0) [snippet]; Qualcomm plugin `com.qualcomm.qti:onnxruntime-android-qnn:2.6.0` [snippet]; AI Hub assets reference ORT 1.28 / 1.30 [page read] | `org.pytorch:executorch-android-qnn` (1.4.1 docs pin `qnn-runtime:2.51.0`; latest 1.5.x or 1.6 unclear) [snippet, https://docs.pytorch.org/executorch/stable/using-executorch-android.html] | QAIRT SDK 2.51 (AI Hub build) [page read]; `qnn-runtime` AAR or SDK libs | `com.google.mediapipe:tasks-vision:latest.release` [snippet] |
| NPU on 8 Elite Extreme Gen 6 | **Yes, evidenced.** AI Hub TFLite profiles run on NPU on "Snapdragon 8 Elite Extreme Gen 6" [page read]. Maven delegate version needed for Gen 6 not confirmed (AI Hub used QAIRT 2.51; Maven shows 2.50) | **Not listed.** Supported: SM8850, SM8750, SM8650, SM8550, SM8475, SM8450 [page read]. HTP runtime modules v65 to v81 [page read]. May work if Gen 6 reuses the Gen 5 HTP; unverified | Yes per AI Hub ONNX rows on Gen 6 [page read]; ORT docs still say "tested with QNN 2.22" on old SoCs [snippet, https://onnxruntime.ai/docs/execution-providers/QNN-ExecutionProvider.html] | Likely (pins QNN 2.51) but needs an AOT export with a Gen 6 SoC target; unverified | Yes (AI Hub QNN_DLC rows on Gen 6) [page read] | **No NPU.** CPU or GPU delegate only [snippet] |
| Fallback on any phone | Yes: delegate fails to load, then GPU delegate, then XNNPACK. Same file | Yes: `CompiledModel.Options(Accelerator.NPU, Accelerator.GPU)` uses the next option if the NPU is missing [page read] | Yes: CPU EP or XNNPACK EP. NNAPI EP is a dead end (NNAPI deprecated) | XNNPACK flavour is a separate AAR and a separate `.pte` per backend [snippet] | **No.** Qualcomm only; you write the fallback yourself | Yes, CPU/GPU on any phone |
| Compilation | On-device: the delegate builds the HTP graph at init; can cache (QNN context) [memory, unverified] | AOT (LiteRT AOT compiler, per SoC, shipped as Play AI Pack) or on-device JIT; JIT caches only via C++ `CompilerCacheDir`; recompiles when plugin version, build fingerprint, model or options change [page read] | On-device at session init; optional EP context-cache file [memory, unverified] | AOT per SoC on a Linux host with the QNN SDK [snippet] | AOT context binary per SoC (fastest init), or DLC | None |
| Min API / ABI | arm64-v8a [memory, unverified] | API 31+, arm64-v8a only [page read] | arm64-v8a for QNN [memory, unverified] | arm64-v8a only for QNN AAR [snippet] | arm64-v8a | API 24+ [memory, unverified] |
| 3-day integration effort | **Low.** Interpreter API plus `addDelegate`, ~1 day incl. fallback chain | Low in Kotlin, but beta [snippet]; Qualcomm needs `useLegacyPackaging = true` and a copied `device_targeting_configuration.xml` [page read] | Medium. Different tensor API, larger AAR, ONNX encoder slower on Gen 6 than TFLite (MobileSAM 108.8 ms vs 43.1 ms on 8 Elite Gen 6) [page read] | **High.** PyTorch export toolchain, SDK version lock, AOT per SoC | **High.** JNI/C++, SoC-specific, no fallback | **Lowest**, but no NPU, so it does not score the NPU line |
| Known pitfalls | Delegate licence is the "Qualcomm AI Hub Model License" [snippet]: check redistribution. A Google blog says the LiteRT QNN Accelerator replaces the old TFLite QNN delegate [snippet, https://developers.googleblog.com/unlocking-peak-performance-on-qualcomm-npu-with-litert/]. Expect deprecation, but it still works today. Partial delegation silently runs ops on CPU: **log the partition count** | Gen 6 absent from list; JIT first run slow (ResNet-152 init 7.5 s, then 0.2 s cached, per the page) [page read]; Google Tensor has no JIT [page read] | QNN EP docs stale; two competing Maven artifacts (Microsoft vs Qualcomm plugin) | Version lock between exporter and runtime [snippet] | Proprietary SDK download, licence acceptance | Bundles its own TF Lite internals; possible native-lib clash with LiteRT [memory, unverified] |
| 16 KB page size | Not verified for QNN libs. Check with APK Analyzer | Not verified | Not verified | Not verified | Not verified | Not verified |

**NNAPI:** confirmed deprecated in **Android 15**. Google says it expects most devices to use the CPU backend in future and recommends migrating performance-critical work to alternatives such as the TF Lite GPU runtime [page read, https://developer.android.com/ndk/guides/neuralnetworks]. In practice the replacement is LiteRT with vendor NPU accelerators (Qualcomm, MediaTek) plus the GPU delegate [page read, https://developers.google.com/edge/litert/next/npu]. Do not use the ORT NNAPI EP or the TFLite NNAPI delegate.

**16 KB pages:** Google Play blocks app updates without 16 KB page-size support from **1 Feb 2027** [snippet, https://developer.android.com/guide/practices/page-sizes]. Sideloaded demo builds are not blocked. But if the loaner runs a 16 KB kernel, a non-aligned `.so` fails to load at runtime. Hour-0 check on the loaner: `adb shell getconf PAGE_SIZE`. Check every `.so` in our APK for `LOAD` segment alignment 0x4000 (`llvm-readelf -l`) or with Android Studio's APK Analyzer, and run `zipalign -c -P 16`.

**Surprise worth knowing:** the *same* MobileSAM TFLite encoder takes **402.9 ms on the 8 Elite Gen 5 (For Galaxy)** but **32.6 ms on the 8 Elite Extreme Gen 6**. The ONNX encoder takes **347 ms on Gen 5** and **92 ms on Extreme Gen 6**. QNN_DLC takes 34 ms and 28 ms [page read, https://huggingface.co/qualcomm/MobileSam]. My reading: on Gen 5 some encoder ops fall off the NPU through the TFLite/ONNX paths. Op coverage varies by SoC and runtime, so **an NPU flag is not proof the model ran on the NPU**. We must log delegated vs CPU node counts.

---

## 3. Segmentation model comparison

Latency columns: AI Hub per-device numbers where I read them; otherwise "not looked up". "8EE6" = Snapdragon 8 Elite Extreme Gen 6 QRD; "8E6" = 8 Elite Gen 6; "8E5G" = 8 Elite Gen 5 For Galaxy.

| Model | Licence, commercial? | Size | Input | Encoder latency (NPU) | Decoder latency (NPU) | CPU / GPU | Ready assets | Edge quality on thin or textured edges | Verdict |
|---|---|---|---|---|---|---|---|---|---|
| **MobileSAM** (TinyViT + SAM decoder) | Apache-2.0 on Qualcomm card [page read]; upstream links to SAM licence (Apache-2.0) [memory, unverified]. **Yes** | Enc 6.95M params / 26.6 MB; dec 6.16M / 23.7 MB (float) [page read] | 720×1280 (AI Hub variant) [page read] | TFLite: **32.6 ms 8EE6**, 43.1 ms 8E6, 402.9 ms 8E5G; QNN_DLC 28.4 ms 8EE6 [page read] | TFLite **1.7 ms 8EE6**, 2.6 ms 8E6 [page read] | CPU 966 ms (TFLite, SA7255P, an automotive chip) [page read]; phone GPU not published | TFLite, ONNX, QNN_DLC, float only [page read] | SAM masks are 256×256 logits upsampled [memory, unverified]. Coarse on zari edges and fringes; needs edge snapping | **Primary** |
| **EdgeTAM** (SAM 2 lineage, RepViT) | Apache-2.0 [page read, AI Hub]. **Yes** | Enc 8.3M / 33 MB; mem-enc 1.2M / 4.6 MB; dec 6.22M / 23.7 MB [page read] | 1024×1024 [page read] | TFLite float **6.2 ms 8EE6**, w8a8 **2.0 ms** [page read] | TFLite float 2.2 ms, w8a8 2.1 ms 8EE6 [page read] | Not published | TFLite, ONNX, QNN_DLC; float and w8a8 [page read] | SAM 2 mask decoder, same low-res mask issue [memory, unverified] | **Final upgrade**; verify the still-image prompt path first |
| SAM 2 / 2.1 tiny | Apache-2.0 [memory, unverified] | ~39M (tiny) [memory, unverified] | 1024 | AI Hub page exists [snippet, https://huggingface.co/qualcomm/Segment-Anything-Model]; not looked up | Not looked up | Not looked up | AI Hub | Better than MobileSAM [memory, unverified] | Heavier than EdgeTAM for no clear gain |
| SAM (ViT-B) | Apache-2.0 [memory, unverified] | ~90M+ | 1024 | AI Hub page exists [snippet]; not looked up | Not looked up | Slow on CPU | AI Hub | Good | Too heavy for the CPU fallback |
| EdgeSAM | **S-Lab 1.0, non-commercial** [page read] | ~10M [memory, unverified] | 1024 | Not on AI Hub per search [snippet] | | | Authors' ONNX/CoreML | Good | **Excluded: licence** |
| EfficientSAM (Meta) | Apache-2.0 [memory, unverified] | ~10M (Ti) | 1024 | Not looked up | | | No AI Hub asset found | Good | No advantage over MobileSAM |
| EfficientViT-SAM (MIT-HAN) | Apache-2.0 [memory, unverified] | L0 ~35M | 512–1024 | Not looked up | | | ONNX/TensorRT from authors | Good | Not mobile-NPU packaged |
| RepViT-SAM | Apache-2.0 [memory, unverified] | ~10M | 1024 | Not looked up | | | No AI Hub asset found | Similar to MobileSAM | No asset advantage |
| TinySAM | Apache-2.0 [memory, unverified] | ~10M | 1024 | Not looked up | | | No AI Hub asset found | Similar | No asset advantage |
| SAM 3 on-device variants | SAM 3 uses Meta's own licence [memory, unverified]; no confirmed on-device variant found | Large | | Not looked up | | | | Text-promptable ("border") would be attractive | Not for this build |
| FastSAM / YOLO-seg | AGPL-3.0 (Ultralytics) [memory, unverified]; commercial needs enterprise licence | 23–68 MB | 640–1024 | AI Hub FastSam-X page exists [snippet, https://huggingface.co/qualcomm/FastSam-X]; not looked up | n/a (one-shot) | | AI Hub | Coarse at 640 | **Excluded: licence and edge quality** |
| MediaPipe Interactive Segmenter (MagicTouch) | Not stated on task page [page read]; model card at `litert-community/MediaPipe-InteractiveSegmenter-MagicTouch`; check it | Small (MobileNetV3-like CNN) [page read] | 768×768, int8 [page read] | No NPU | n/a | **CPU 208 ms, GPU 581 ms, Pixel 10** [page read] | `.task` bundle | Tap/stroke-driven, confidence mask at input size [page read]; not looked up on cloth | **Fallback model** |
| ML Kit Subject Segmentation | Google ML Kit terms, proprietary; unbundled via Play services [memory, unverified] | n/a | n/a | No control over backend; cannot log NPU | | | Play services | Built for "subjects" (people, pets), not flat cloth [memory, unverified] | Reject |
| U²-Net / BiRefNet-lite (salient object) | Apache-2.0 / MIT [memory, unverified] | 4–170 MB | 320–1024 | Not looked up | | | Community ONNX | Salient object = cloth on a plain table works; fails on patterned tables | Not needed; SAM with a box prompt covers it |
| **Classic CV:** GrabCut seeded by marker quad, k-means colour clustering, Canny edge snap | OpenCV Apache-2.0 [memory, unverified] | n/a | Full res | n/a | n/a | GrabCut ~0.5–2 s at 2 MP on CPU [memory, unverified] | n/a | Sharp on high-contrast edges; fails when cloth colour ≈ table, or on printed cloth | **AI-off baseline**, plus used for edge refinement |

**Boundary quality: an engineering point that decides the guard band.** A rectified field about 1.2 m wide fed at 1280 px gives ~0.94 mm per input pixel. SAM-family decoders emit 256×256 low-res logits [memory, unverified], so the raw mask is ~4–5 mm per cell, the same size as our 5 mm layout grid. Raw SAM masks are therefore **not** good enough for the guard band on their own. Two remedies:
- **(a) Round 2:** upsample the logits, then snap the 0.5 contour to the strongest image gradient within ±3 mm on the full-res rectified image. Classic CV; the AI supplies topology and region, the CV supplies the edge.
- **(b) Final, NPU-only:** tile the cloth boundary into 2×2 or 3×3 crops, re-encode each crop, and decode with prompts sampled from the coarse mask. With 2–6 ms (EdgeTAM w8a8) or 33 ms (MobileSAM) per encode on the 8EE6, nine tiles cost 20–300 ms. That is affordable only on the NPU, which is a real accuracy reason for the NPU, not just speed. On the CPU fallback we use (a) and widen the guard band. Log which was used.

---

## 4. Recommended pipeline

```
Still photo (full res, hand-held)  ──►  marker detection + homography (CV, owned by R2)
        │
        ▼
Rectified plan image (e.g. 0.5 mm/px, cropped to marker quad)
        │
        ├─► Capture gate (CV): blur = Laplacian variance, glare = % saturated px, markers all found.
        │     Reject photo with a reason before any AI runs.
        │
        ▼
ENCODE ONCE  (MobileSAM encoder, 720×1280; ~33 ms NPU 8EE6 per AI Hub, ~1 s CPU on a weak phone [estimate])
        │
        ▼
DECODE PER PROMPT  (~2 ms NPU each; cheap enough for 10–30 prompts)
   1. Cloth:     box = marker quad inset 2 cm  → best-of-3 multimask by predicted IoU
   2. Cut-outs:  holes in cloth mask with area > 4 cm² (geometry, no extra decode)
                 + one negative-point decode per hole to confirm it is table, not a dark motif
   3. Border:    sample 8–12 points 1.5 cm inside each cloth edge; decode each; keep masks that are
                 long thin bands parallel to that edge (aspect ratio > 8, width 2–20 cm);
                 merge per edge; tailor confirms with one tap ("this edge has the border")
   4. Tap prompts (optional): tailor tap = positive/negative point, re-decode only
        │
        ▼
Edge refinement: logits → 0.5 contour → gradient snap (±3 mm) → polygon (Douglas-Peucker 1 mm)
Uncertainty: per-vertex band = distance between 0.3 and 0.7 contours (mm) → solver guard band
        │
        ▼
Print repeat (signal processing, not AI): FFT autocorrelation of grey rectified image inside the
mask, excluding the border band; peak → repeat vector (mm) + confidence; low confidence → ask the tailor
        │
        ▼
Plan JSON → layout solver (R3)
```

**Quantisation.**
- Round 2: **float** for both encoder and decoder. MobileSAM is only published as float [page read], the HTP runs it as fp16 [memory, unverified], and the decoder is tiny.
- Final: try **EdgeTAM w8a8 encoder plus float decoder**. Accept it only if the outline error against the float model on our 10 test photos stays within 1 mm. Never quantise the decoder first: it carries the edge.

**Expected latency and memory (reference-device numbers, not ours).**

| Stage | iQOO 16 (8EE6), NPU | Mid-range Android, GPU/CPU |
|---|---|---|
| Encoder | 32.6 ms MobileSAM, or 6.2 / 2.0 ms EdgeTAM float / w8a8 [page read] | ~1 s CPU, based on the 966 ms SA7255P CPU row [page read]; GPU unknown; **measure on Thursday** |
| Decoder | ~1.7–2.2 ms each [page read] | 20–80 ms CPU [memory, unverified] |
| Model init, first run | Unknown. Delegate builds the HTP graph; cache it | <1 s CPU/GPU [memory, unverified] |
| Peak memory | AI Hub reports a range of 4–1435 MB for the MobileSAM TFLite encoder on 8EE6 and 0–117 MB for EdgeTAM w8a8 [page read]. The upper bound likely includes graph preparation. **Budget ≤1.5 GB transient, release the encoder after each photo** | Model weights ~50 MB float plus activations; measure |

**Honest AI-off switch.** Three capture modes in Settings, chosen per capture and written in the plan JSON:
1. `AI`: segmenter as above.
2. `CLASSIC`: GrabCut seeded by the marker quad plus the same edge snap. No neural network is loaded. Proves what the network adds over classic CV.
3. `MANUAL`: tailor drags polygon corners on the rectified image. The fallback in the plan.

The timed test reports all three: seconds per capture, taps per capture, and outline error against a steel-rule or manual reference. When `AI` is off, the model files are never opened. Check this with a log line and with the absence of the encoder's memory spike in Android Studio's profiler. Do not fake "off" by hiding results.

**Logging which backend ran** (one JSONL record per inference, also shown as a chip on screen, e.g. "Outline · NPU (QNN) · 34 ms"):
`ts, capture_id, mode(AI|CLASSIC|MANUAL), model_id, model_sha256, runtime(litert x.y.z), accel_requested[chain], accel_actual, delegate_status(ok|failed:<reason>), nodes_delegated/nodes_total, init_ms, preprocess_ms, encode_ms, decode_ms[n], postprocess_ms, prompts_n, mask_iou_pred, edge_uncertainty_mm_p95, pss_mb_peak, thermal_status, thermal_headroom, battery_pct, Build.SOC_MODEL, Build.MODEL, page_size`
- **Fallback reasons:** `soc_unsupported`, `delegate_load_failed`, `partial_delegation<90%`, `thermal_severe`, `user_forced`.
- Add `android.os.Trace` sections (`OLC/encode`, `OLC/decode`) so Perfetto and any system monitor see clean, bounded AI bursts.
- **HackTracker hygiene:** inference runs only on a new photo or a tap. No background loops, no idle preview inference (except EdgeTAM drag-tracking, if adopted, at ≤5 fps and only on the capture screen). One worker thread. Release the interpreter when leaving the capture flow.

---

## 5. Other AI jobs

| Job | Approach | Necessary or decorative? | 3-day (Round 2) | 30-hour Final |
|---|---|---|---|---|
| Border / motif band | SAM point prompts plus band-shape filter (above); tailor confirms the edge | Necessary: the border rule needs the band polygon | **Yes**, inside the segmenter work | Improve with tiled encode |
| Print-repeat estimation | FFT autocorrelation on the rectified image inside the mask. Learned alternatives (self-similarity on DINO features) are not worth it | Necessary for the repeat rule. **Label it signal processing, not AI** | **Yes** (already in plan); manual entry fallback | Add confidence and refuse on irregular prints |
| Glare / blur capture gate | Laplacian variance, saturated-pixel fraction, marker visibility | Necessary (bad photos break everything); not AI | **Yes**, 2–3 hours | Same |
| Fabric-type gating (silk vs cotton) | Would need a labelled dataset or a zero-shot CLIP-class model | Weak: the tailor knows the fabric | **No** | **No**; ask the tailor instead (one chip) |
| Flaw / anomaly detection | PatchCore-style anomaly on plain cloth, or SAM prompt on the flaw sticker | Out of scope per plan; a colour-sticker detector is a threshold and should be called one | **No** (sticker = colour threshold, say so) | Only "tap the flaw, SAM outlines it" (one decode). Cheap and honest |
| Cloth-drag re-registration | ORB/AKAZE matching of the new photo against the previous plan inside the mask | Necessary | **Yes** (classic) | EdgeTAM mask tracking in preview as an upgrade |
| Cut verification (new) | Polygon diff of the post-cut mask against the planned piece | Necessary and differentiating | Stretch, ~half a day | **Yes** |
| Offline TTS | Android `TextToSpeech`, checking `isLanguageAvailable` for hi-IN, ta-IN etc. On vivo/iQOO the default engine may be vivo's, not Google's [memory, unverified]: query engines and prefer `com.google.android.tts`. Sherpa-ONNX (Apache-2.0 [memory, unverified]) Indic voices: Hindi exists via community packs; Tamil/Kannada not found [snippet, https://k2-fsa.github.io/sherpa/onnx/tts/pretrained_models/vits.html]. AI4Bharat Indic-TTS / IndicF5 / Indic Parler: licences not checked | Useful (tailor's hands are busy), not a scoring AI claim | **Yes**, system TTS, English + Hindi, templated sentences | Add Sherpa-ONNX only if system TTS lacks an offline voice on the loaner |
| Offline ASR for measurements | `SpeechRecognizer.createOnDeviceSpeechRecognizer` (API 31+) [memory, unverified] plus a number grammar ("saadhe chaudah" = 14.5). Whisper-tiny, Vosk, IndicConformer via Sherpa-ONNX are heavier | Six numbers are faster on a keypad; voice is a nice-to-have | **No** | Maybe: on-device recogniser, English digits only, with a keypad confirm. Low priority |
| On-device LLM (explain the failing rule; parse speech) | **Gemini Nano via ML Kit GenAI Prompt API:** supported list includes **iQOO 13 and iQOO 15** (Nano 4) and many vivo X-series, **but not iQOO 16** [page read, https://developers.google.com/ml-kit/genai]. Gemma 3n via LiteRT-LM is a multi-GB download [memory, unverified] | **Decorative here.** Rule explanations are deterministic templates with exact numbers; an LLM can only add hallucinated numbers, heat and memory | **No** | **No**. If a judge asks: "templated, because a wrong number in a cutting instruction costs the customer's sari." At most, feature-detect AICore and paraphrase a fixed template into the tailor's language, with numbers injected after generation |

---

## 6. Packaging and licences

**Bundling.** Put models in APK assets for both rounds: no network at the venue, and the app is sideloaded.
- MobileSAM float: ~50 MB.
- EdgeTAM float: ~61 MB; w8a8 roughly ¼ of that [estimate].
- MagicTouch: small.
- QNN runtime AAR: carries HTP libs for several Hexagon versions; size not checked, expect tens of MB [memory, unverified]. Use arm64-v8a only.

Expect a 100–150 MB APK [estimate]. Fine for sideload; above Play's 200 MB base-module limit only if we add more [memory, unverified].

For production later: Play AI Packs (on-demand) for per-SoC AOT models, plus `ModelSelector` / `NpuCompatibilityChecker` [page read, https://developers.google.com/edge/litert/next/npu].

**Licence obligations** (credit everything in `THIRD_PARTY_NOTICES` and the repo README; Cup rules require attribution):

| Component | Licence | Obligation |
|---|---|---|
| MobileSAM weights (AI Hub asset) | Apache-2.0 [page read]; SAM upstream Apache-2.0 [memory, unverified] | Keep the licence text and NOTICE, state modifications (our export or quantisation) |
| EdgeTAM | Apache-2.0 [page read] | Same |
| AI Hub "deployable" assets | Some pages cite an "AI Model Hub License" for compiled assets [snippet, https://aihub.qualcomm.com/compute/models/sam] | **Read before shipping**; if it restricts redistribution, export our own TFLite from the Apache-2.0 source |
| Qualcomm QNN delegate / runtime | "Qualcomm AI Hub Model License" on Maven [snippet]; proprietary | Read the redistribution clause; fine for a hackathon demo is likely but **unverified** |
| LiteRT | Apache-2.0 [memory, unverified] | Notice |
| MediaPipe tasks-vision + MagicTouch | Library Apache-2.0 [memory, unverified]; model licence **not stated** [page read] | Check the HF model card |
| OpenCV | Apache-2.0 (4.5+) [memory, unverified] | Notice |
| Sherpa-ONNX (if used) | Apache-2.0 [memory, unverified]; each voice has its own licence | Check per voice |
| **Excluded** | EdgeSAM (S-Lab non-commercial) [page read]; FastSAM/YOLO (AGPL-3.0) [memory, unverified] | Do not ship |

---

## 7. Risks and open questions

| # | Risk / question | Impact | Mitigation / how to close |
|---|---|---|---|
| 1 | Which Maven `qnn-runtime` / `qnn-litert-delegate` version supports Gen 6? AI Hub used QAIRT 2.51; Maven newest seen 2.50 / 2.49 [snippet] | NPU path may not load on the iQOO 16 | Before the Final, submit a profile job on AI Hub's "Snapdragon 8 Elite Extreme Gen 6 QRD" with our exact `.tflite` and the matching delegate. Pin that version. Hour 0 on the loaner: run the self-test screen |
| 2 | LiteRT `CompiledModel` NPU does not list Gen 6 [page read] | Second NPU route unavailable | Keep it as a probe only; the QNN delegate is primary |
| 3 | Partial delegation (Gen 5 shows a 12× slower encoder via TFLite/ONNX than via QNN_DLC) [page read] | "NPU" badge while mostly on CPU | Log delegated node ratio; if <90%, try QNN_DLC through the delegate or the EdgeTAM asset |
| 4 | Is the loaner a 16 KB page-size device? Are QNN `.so` files 16 KB aligned? | Native load crash at the Final | `getconf PAGE_SIZE` at hour 0; check alignment in CI this week |
| 5 | SAM low-res mask vs 5 mm grid | Wrong fits at edges | Edge snap plus uncertainty band; measure outline error against the steel rule (Thu gate) |
| 6 | EdgeTAM still-image path through Qualcomm's video split is unverified | Final upgrade slips | Prototype only after the MobileSAM path passes; keep MobileSAM |
| 7 | Border detection by point prompts on busy saris (motif band vs body print) | Border rule wrong | One-tap tailor confirm; scope is regular prints only |
| 8 | AI Hub asset licence and Qualcomm runtime licence | Repo/licence audit flag | Read both; fall back to self-exported TFLite from Apache source |
| 9 | Round 2 phone is unknown. Snapdragon? Which GPU? | Latency claims | Team: tell me the phone model(s) for Round 2 so I can check AI Hub for that SoC |
| 10 | System TTS on OriginOS may not ship offline Hindi | Spoken output only in English | Check `getEngines()` and voices on any vivo/iQOO phone available this week |
| 11 | MediaPipe tasks-vision plus LiteRT in one APK: possible native symbol clash [memory, unverified] | Build failure | Add MediaPipe only if the fallback is needed; test early |

**Questions for the team:**
1. Which phone(s) are we using for Round 2? Snapdragon or not?
2. Do we have a Qualcomm AI Hub account? It is free with sign-up [memory, unverified]. The user must create it; I will not.
3. Do we accept a ~120 MB APK?
4. Who on the team takes the edge-snap plus uncertainty-band work (V or A)?

---

## 8. Sources

Read with WebFetch [page read]:
- https://developers.google.com/edge/litert/next/qualcomm (supported SoC list, AOT and on-device)
- https://developers.google.com/edge/litert/next/npu (Gradle, AOT, JIT, AI Packs, fallback, API 31, arm64, pitfalls)
- https://huggingface.co/qualcomm/MobileSam (licence, sizes, per-chip latency including Gen 6)
- https://huggingface.co/qualcomm/EdgeTAM/blob/main/README.md (per-chip latency, w8a8, QAIRT 2.51, ORT 1.30)
- https://aihub.qualcomm.com/models/edgetam (licence, input, Gen 6 QRD in device list)
- https://developers.google.com/ml-kit/genai (vivo/iQOO device lists; iQOO 16 absent)
- https://developers.google.com/edge/mediapipe/solutions/vision/interactive_segmenter (MagicTouch, setImage/segment, Pixel 10 latency)
- https://developer.android.com/ndk/guides/neuralnetworks (NNAPI deprecated in Android 15)
- https://raw.githubusercontent.com/chongzhou96/EdgeSAM/master/LICENSE (S-Lab 1.0, non-commercial)

Search snippets only [snippet]:
- iQOO 16 chip: https://cxotoday.com/media-coverage/iqoo-16-announced-at-imc-2026-with-snapdragon-8-elite-extreme-gen-6/ , https://www.91mobiles.com/hub/iqoo-16-snapdragon-8-elite-gen-6-india-launch-soon-specs/ , https://www.gizbot.com/mobile/news/iqoo-16-dual-chip-setup-confirmed-for-india-snapdragon-8-elite-extreme-gen-6-q4-gaming-chip-130023.html , https://www.servethehome.com/qualcomm-unveils-snapdragon-8-elite-gen-6-and-elite-extreme-gen-6-next-gen-flagship-mobile-chips/
- LiteRT versions: https://developers.google.com/edge/litert/android , https://developers.google.com/edge/litert/overview , https://developers.googleblog.com/unlocking-peak-performance-on-qualcomm-npu-with-litert/
- Qualcomm Maven: https://central.sonatype.com/artifact/com.qualcomm.qti/qnn-litert-delegate/2.50.0 , https://central.sonatype.com/artifact/com.qualcomm.qti/qnn-runtime/2.49.0 , https://docs.qualcomm.com/bundle/publicresource/80-63442-10/topics/tutorial_java_application.md
- ORT: https://onnxruntime.ai/docs/execution-providers/QNN-ExecutionProvider.html , https://central.sonatype.com/artifact/com.microsoft.onnxruntime/onnxruntime-android-qnn , https://central.sonatype.com/artifact/com.qualcomm.qti/onnxruntime-android-qnn/2.6.0
- ExecuTorch: https://docs.pytorch.org/executorch/stable/using-executorch-android.html , https://central.sonatype.com/artifact/org.pytorch/executorch-android-qnn
- AI Hub other models: https://huggingface.co/qualcomm/Segment-Anything-Model , https://huggingface.co/qualcomm/FastSam-X , https://aihub.qualcomm.com/compute/models/sam
- EdgeSAM mirrors: https://awesome.ecosyste.ms/projects/github.com%2Fchongzhou96%2FEdgeSAM
- 16 KB: https://developer.android.com/guide/practices/page-sizes , https://android-developers.googleblog.com/2025/05/prepare-play-apps-for-devices-with-16kb-page-size.html
- TTS: https://k2-fsa.github.io/sherpa/onnx/tts/pretrained_models/vits.html , https://github.com/CodeBySonu95/VoxSherpa-TTS

**Method.** About 26 lookups: 13 searches and 11 page reads, plus 2 failed attempts. The `browse` skill was tried first. Aside is not installed, and gstack's shared headless browser was in use by other agents: the active tab belonged to another agent's session, and my `newtab` hit `ERR_ABORTED`. Per the brief I fell back to WebFetch for all page reads. One blank tab I opened may remain in that browser; I could not tell it apart from the other agents' tabs, so I did not close anything. No files downloaded.
