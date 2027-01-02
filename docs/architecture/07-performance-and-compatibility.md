# Performance and compatibility

Status: draft v1, 17 Dec 2026. Evidence: [R7](../research/R7-device-platform.md), [R1](../research/R1-on-device-ai-stack.md). Every latency below is a published reference-device figure or a design target. Nothing has been measured on our phones yet; the first measured table replaces this one.

## Platform targets

| Setting | Value | Why |
|---|---|---|
| minSdk | 31 | LiteRT NPU needs API 31; on-device speech recognition also starts there |
| targetSdk | 36 | Meets the Play rule at no cost |
| compileSdk | 37 | The iQOO 16 ships Android 17; CameraX 1.7 Compose artefact needs it |
| ABI | arm64-v8a only | NPU runtimes are arm64 only; halves the APK |
| Page size | 16 KB-safe | The loaner may boot a 16 KB kernel; an unaligned `.so` would fail to load |
| Network | No `INTERNET` permission | See [privacy and security](08-privacy-security.md) |

## Toolchain and library bill of materials

Pin exact versions in `gradle/libs.versions.toml`. "Verify" means confirm the version on the day the repository is created; several were read from search snippets only.

| Component | Version | Licence | Note |
|---|---|---|---|
| Android Gradle Plugin / Gradle / JDK | 9.5.3 / 9.7.1 / 25 | Apache-2.0 | Builds run on Android Studio's bundled JDK, in CI too; the code targets 17. Gradle 9.7 is the newest line the Kotlin 2.4.21 plugin supports, and AGP 9.5 needs 9.6 or later |
| NDK | 28.2 | Apache-2.0 | 16 KB aligned by default. The Mac has 27.1 and 30.0; install 28.2 or verify 30.0 with AGP 9.5.3 |
| Kotlin | 2.4.21 | Apache-2.0 | 2.5.0 came out on 2 Dec 2026; its plugin is listed for AGP up to 9.4.1 and ours is 9.5.3. Revisit after the Final |
| Compose BOM | 2026.12.00 (needs Android platform 37.1; it will not build against 37.0) | Apache-2.0 | |
| AndroidX Tracing | 1.3.0, the version Compose and CameraX bring in. 2.0.5 exists; pinning it would change theirs too | Apache-2.0 | |
| CameraX, with `camera-compose` | 1.7.0, confirmed stable on Google Maven when the repository was created, 17 Dec 2026 | Apache-2.0 | Not 1.8.0-alpha. The live view is the `CameraXViewfinder` composable (0023), currently included only by the debug exit diagnostic |
| Navigation 3 | 1.2.2, newest stable on Google Maven on 18 Dec 2026 | Apache-2.0 | Back stack as state, derived from the order state machine (0023) |
| LiteRT (+ GPU) | 2.5.0, newest stable on Google Maven on 18 Dec 2026 | Apache-2.0 | One `.tflite` per model. 2.5.0 moved Qualcomm compiler plugins into separate SDK packages; the self-test also probes the `CompiledModel` NPU path (0005, amended) |
| Qualcomm QNN LiteRT delegate + runtime | Newest on Maven that supports SM8975 (2.50.0 seen; AI Hub builds with QAIRT 2.51–2.53) | Qualcomm licence; **read the redistribution clause** | Open item: confirm with an AI Hub profile job on the "8 Elite Extreme Gen 6 QRD" |
| OpenCV (`org.opencv:opencv`, Maven Central) | 4.14.0 | Apache-2.0 | 5.x reorganised its modules; not worth the migration now. 5.0.0's bundled C++ library was not 16 KB aligned, so check `libopencv_java*.so` and `libc++_shared.so` in whatever version ships |
| Speech | Recorded clips, about 6 MB per language (estimate); system text-to-speech as fallback | Our own recordings | No engine or voice model is bundled (0022) |
| QR code | OpenCV `QRCodeEncoder` | Apache-2.0 (OpenCV) | No QR library unless the round-trip test fails (0024) |
| Room | 3.0.3 (`androidx.room3`) | Apache-2.0 | Order store and event chain. Room 3 is stable since July 2026 and Room 2.x is in maintenance |
| Clipper2, Java port (`micycle1/Clipper2-java`) | 2.0.1b, pinned; source kept in the repository | BSL-1.0 | Polygon offsets and booleans in `core:geometry`: allowances, guard band, join splits, exact verification. Pure JVM. The original project is archived, so the port is third-party; confirm at repository creation that it pulls in nothing else (decision 0008) |
| kotlinx.serialization, coroutines | Current stable | Apache-2.0 | Canonical plan JSON; structured concurrency |
| Dependency injection | None (constructor injection, one composition root) | — | A DI framework is not worth its tree for an app this size |
| MobileSAM weights | AI Hub TFLite export, float | Apache-2.0; check the AI Hub asset licence, else export from source | About 50 MB |
| MediaPipe tasks-vision + MagicTouch | Only if the fallback model is needed | Apache-2.0 library; model licence unverified | Possible native clash with LiteRT; test before adopting |

Expected APK: 100 to 150 MB (estimate), all models bundled.

## Accelerator policy

One model file, an ordered chain: **NPU (Qualcomm QNN delegate) → GPU (LiteRT GPU) → CPU (XNNPACK)**.

- A self-test at first launch runs the encoder on each available backend, checks the output against a stored reference tensor, and records latency and the share of graph nodes actually delegated. The test itself takes about a second per backend; the first NPU graph compilation can take several seconds more, so it runs behind a progress screen and is cached.
- A backend is used only if its output matches the reference and at least 90% of nodes are delegated. A published MobileSAM result shows why: the same file runs in 33 ms on the 8 Elite Extreme Gen 6 and 403 ms on the 8 Elite Gen 5, most likely because operations fell back to the CPU. An "NPU" label alone proves nothing.
- Ahead-of-time NPU binaries are not shipped. The Gen 6 Hexagon version is not in LiteRT's public module list (it stops at v81), so graphs are compiled on the device and cached.
- Thermal status MODERATE or worse moves one step down the chain and skips optional refinement. The steps are in proposed decision 0034.
- Every inference writes a log record (requested chain, actual backend, delegated nodes, init and run times, peak memory, thermal status) and shows a chip on screen, for example "Outline · NPU · 34 ms".

## Performance budget (design targets)

| Stage | Flagship target | Mid-range target | Basis |
|---|---|---|---|
| Pre-shutter checks (markers, angle, blur) | At most 15 Hz on a 1280×960 analysis stream (at 640 the far tags fall below about 50 px, estimate); stops once locked | Same | Design |
| Still capture and rectification | Under 500 ms | Under 1 s | Design |
| Segmentation encode | About 33 ms on NPU | About 1 s on CPU | Qualcomm AI Hub rows, not ours |
| Segmentation decode, per prompt | About 2 ms | 20 to 80 ms | Same; CPU figure unverified |
| Edge refinement and repeat detection | Under 300 ms | Under 800 ms | Design |
| Layout decision (typical order) | Under 1 s | Under 3 s | [Solver spec](04-solver-spec.md); timeout gives "unresolved" |
| Shutter to verdict | **Under 2 s** | **Under 5 s** | Sum |
| Cold start to capture screen | Under 1.5 s | Under 3 s | Design |
| Peak memory | 600 MB steady; up to 1.5 GB transient during NPU graph preparation | 350 MB steady | AI Hub reports a wide transient range |
| UI | No janky frames on the answer and plan screens | Same | JankStats |

## Running well under HackTracker

HackTracker records battery, temperature, memory, processor load, phone capabilities used and AI agent steps, from handover to freeze. Ten Final points come from it directly, and at earlier 2026 events it also scored "creative phone use". We design for an honest, efficient trace.

| Behaviour | Rule |
|---|---|
| Camera | Bound only on the capture screen; released as soon as the still is taken and in `onPause` |
| Inference | Only on a new photo or a tap. No model runs on the preview stream. One worker thread |
| Models | Warmed once off the main thread; released after 30 s idle, when the app is hidden, or when the phone is hot or short of memory (proposed 0034) |
| Solver | Bounded by a time budget; never a busy loop; cancelled when the user leaves |
| Wake locks, background work | None. Everything completes in the foreground |
| Display | System-managed brightness; dark answer screens on AMOLED |
| Phone features, each with a purpose | Camera (measurement), NPU (reading the cloth), rotation-vector sensor (tilt gate), speaker (instructions), haptics (capture lock and verdict), microphone only if speech input ships |
| Traces | `androidx.tracing` sections named `OLC/...`: `capture` (one judged frame), `preview`, `still`, `rectify`, `colour`, `load`, `encode`, `decode`, `compare`, `solve`, `marking`, `draw`, `card`, so any system monitor sees short, labelled bursts. The run log holds their times (proposed 0034), and test builds show them on the phone check |
| Integrity | The app never queries, throttles or hides from another process |

Open question for the organisers: what counts as an "AI agent step", and does a vision pipeline with a decision engine register as one? See the decision record on LLM use.

## Measuring it ourselves

| Quantity | Tool |
|---|---|
| Battery per 10 captures | `dumpsys batterystats` reset and read, on battery |
| Memory | `dumpsys meminfo <pkg>`, Android Studio profiler |
| Frame timing | JankStats in-app, `dumpsys gfxinfo framestats`, Macrobenchmark |
| CPU, GPU, thermal over a 15-minute session | Perfetto system trace; `getThermalHeadroom()` logged by the app |
| NPU timing on the Final chip before the Final | Qualcomm AI Hub profile job on the SM8975 cloud device (needs a team-owned account) |
| Native library alignment | `zipalign -c -P 16 -v 4` and `llvm-readelf -l` on every `.so`, in CI |

## Devices

**The dev phone (none chosen yet).** Borrow, in order of preference:

1. **An iQOO 15 or iQOO 13, or a vivo X300 / X200.** Same vendor software as the loaner, so the install path, background limits, camera caps and text-to-speech voices can be rehearsed before the Final. Snapdragon 8 Elite class, so the NPU path is exercised now.
2. Any other Snapdragon 8-series flagship (8 Gen 2 or newer). NPU path yes, vendor rehearsal no.
3. Anything else on Android 12 or later. Round 2 then runs on GPU or CPU, which the rules allow, and the NPU is first tried on AI Hub and then on the loaner.

| Slot | Example | What it proves |
|---|---|---|
| Flagship (primary) | As above | NPU path, vendor quirks, shutter-to-verdict target |
| Mid-range | Snapdragon 7 Gen 3 or Dimensity 7300/8300, 8 GB | GPU/CPU fallback, thermals, slower camera stack |
| Low-RAM | 4 GB, Android 13 or 14 | Memory ceiling, model unload, the "any Android phone" claim |

Record per device: SoC, RAM, Android and vendor version, camera hardware level and maximum third-party still size, page size, text-to-speech engines and offline voices, backends that pass the self-test, per-stage latency, peak memory, temperature rise over 10 minutes, battery per 10 captures.

## Known unknowns on the iQOO 16

| Unknown | How it is closed |
|---|---|
| India unit camera and RAM specification; focal lengths and minimum focus distance | In-app probe screen in the first hour: Camera2 level, physical camera ids, maximum still size per id, focal lengths, minimum focus, intrinsics and distortion availability |
| Third-party stills may be capped near 12.5 MP | The capture design needs only the main camera at 12 MP |
| Whether ADB install is allowed and whether the install prompt wants a vivo account | Ask the organisers now; rehearse three install paths on a vivo phone with no account |
| Page size of the loaner | `getconf PAGE_SIZE` in the probe screen; all libraries are 16 KB-safe regardless |
| Which QNN delegate version loads on SM8975 | AI Hub profile job before travel; self-test on the device |
| Offline Hindi voice in the system text-to-speech | Only the fallback now; recorded clips speak (0022). The probe screen still lists engines and voices |
| Gemini Nano / AICore | Not available on the iQOO 16 per Google's device list; not used |
