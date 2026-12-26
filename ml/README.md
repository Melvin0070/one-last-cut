# `:ml`

## Backend providers (T-514, in progress)

`LiteRtBinder` takes one opener per backend and runs them in decision 0005 order: `NPU_QNN`, `GPU`, `CPU`. A backend with no opener is reported as unavailable; no other backend's opener stands in for it. Each opener returns a `LiteRtInterpreter`, which reports what the loaded graph actually has: the runtime build, the delegate's build (none on CPU), the options in effect, and where the nodes ran.

Where the nodes ran is one of three reports: node counts, "fully accelerated", or "not fully accelerated". The last two come from a runtime that gives a yes or no and no counts.

What the provider refuses, each with a logged reason:

- a GPU or NPU interpreter with no delegate build, and a CPU interpreter that reports one;
- a delegate that took under 90% of the nodes, or reports "not fully accelerated", at self-test or on any later capture;
- a delegate that reports nothing about its nodes. It is never eligible, because a delegate flag says nothing about where the nodes ran (spec 8.4).

A run on a backend that reported "fully accelerated" logs 0 of 0 nodes; the log has no field for a yes without counts. Decision 0005's proposed amendment (26 Dec) covers this and is not accepted.

**Status, 27 Dec 2026: GPU and NPU adapters exist in opt-in debug builds.** Nothing has run on a phone, and the NPU adapter has never attached to an NPU.

## Opt-in LiteRT GPU adapter

`-Polc.enableLiteRtGpu=true` adds `bundledLiteRtGpuBinder` to `:ml` debug only, together with the CPU adapter below, and `com.google.ai.edge.litert:litert-gpu` 2.5.0 (one native library, Apache-2.0). The app does not call it. It follows the proposed amendment to decision 0005, which is not accepted:

- The GPU step is `CompiledModel` with `Accelerator.GPU` and CPU fallback disabled. A graph the GPU cannot take whole fails to load and the chain moves to CPU.
- `CompiledModel` loads an asset by name, not from memory. The adapter first compares the asset's bytes with the authenticated buffer, then loads the same asset.
- `CompiledModel` addresses tensors by signature name (`args_0`, `output_0`), not by the tensor names the `Interpreter` reports. `CompiledModelAsset` carries the mapping.
- The GPU library reports no version. The delegate build in the log is the pinned package name passed in by the caller, and says so.
- The opt-in app manifest allows the phone's `libOpenCL.so` and no other vendor library.

Checked on an Android 16 arm64 emulator on 26 Dec 2026, with the unapproved candidate MobileSAM pair and a synthetic reference, through a probe that is not in the repository. The emulator has no OpenCL, so LiteRT used OpenGL:

| Model | GPU step | Chosen | Against the laptop reference |
|---|---|---|---|
| Encoder | Refused at load: the GPU took 52 of 775 nodes | CPU | cosine 1.000 |
| Decoder | Fully accelerated, 385 of 385 nodes | GPU | mask IoU 0.997, score error 0.0008 |

This shows the adapter and the chain work together. It says nothing about the iQOO 16's GPU, where OpenCL may take a different share of the encoder, and it is not a self-test record: the model is not approved and the reference is not a cloth.

## Opt-in NPU adapter

`-Polc.enableLiteRtNpu=true` adds `bundledLiteRtNpuBinder` to `:ml` debug, with the GPU and CPU adapters, Qualcomm's `qnn-litert-delegate` and `qnn-runtime` 2.53.0, and a C shim built with the NDK (27.1.12297006, CMake 3.22.1). The app does not call it. This is the NPU step decision 0005 chose: Qualcomm's delegate under the `Interpreter` runtime.

Why a shim: LiteRT 2.5.0's Java `Interpreter` has no `Delegate` type and no `addDelegate`, so Qualcomm's Java class cannot load against it, and it has no method for node counts (spec open item O1). `src/litertNpu/cpp/olc_qnn_shim.c` goes through the C API that `libLiteRt.so` exports:

- It finds LiteRT and the delegate with `dlsym` at run time, so nothing from either package is linked or copied into the build. Its declarations mirror LiteRT's public C headers. It needs no Qualcomm header: the delegate is created through the TFLite external-delegate plugin entry points with key and value strings.
- It adds three delegates in order: a counter, Qualcomm's, a counter. The counters replace nothing; each reads the execution plan. Delegated nodes are the nodes before, less the nodes Qualcomm's delegate left in the plan. If the delegate's own nodes were not recognised, the count would come out low, never high.
- Nodes the delegate leaves run on LiteRT's CPU kernels in the same interpreter. The 90% rule decides whether that run is eligible.
- The shim is built in every variant of an NPU opt-in build, not only debug.

Qualcomm's terms (both read, 26 Dec 2026): the delegate is under the "Qualcomm AI Hub Model License" and the runtime bundles the "Qualcomm AI Stack License". Both allow the libraries in object code only inside the app, never on their own, so they stay a Maven dependency and are never committed here. A person should confirm the listed prohibited uses do not cover this app before any build with them is given to anyone.

Packaging, in `app/build.gradle.kts`:

- `qnn-runtime` holds every backend and Hexagon generation, 248 MB. The opt-in keeps the HTP libraries for V81 and V85 and drops the rest. V85 for the Final's chip is our reading of the package, not something Qualcomm states; read `Build.SOC_MODEL` on the loaner. The debug APK is 123 MB, of which `libQnnHtpPrepare.so` is 92 MB unpacked.
- Native libraries are extracted on install, because the Hexagon side opens its skel library by file path.
- The manifest allows the phone's `libOpenCL.so` and `libcdsprpc.so` and no other vendor library.
- The skel libraries are 32-bit Hexagon images, which `tools/check_16kb.py` names and skips; the Android linker never maps them.

Checked on an Android 16 arm64 emulator on 27 Dec 2026, with the unapproved candidate MobileSAM pair and a synthetic reference, through a probe that is not in the repository:

| Check | Result |
|---|---|
| Shim with no accelerator | Counts 775 nodes for the encoder and 385 for the decoder, the totals LiteRT logs; tensor names, shapes and sizes match the contract |
| Qualcomm's delegate | Loads, reports API 0.24.0, reports no FP16 capability ("No Snapdragon SOC detected") |
| Chain | NPU refused as delegate unavailable; encoder chose CPU, decoder chose GPU, as in the GPU check above |

Not checked, because it needs a Snapdragon phone: that the delegate attaches, the delegated count, the option values `backend_type htp` and `htp_precision 1`, the skel path, and any output. Still needed: that phone, and the approved model pair with its reference tensors.

LiteRT's GPU delegate must be created and run on the same thread, so the binder's dispatcher has to be single-threaded.

## Opt-in LiteRT CPU adapter

`-Polc.enableLiteRtCpu=true` adds the bundled LiteRT 2.5.0 adapter to `:ml` debug only. It does not connect the app to ML, add models, modify release variants, or change the frozen demo. Inside `:ml`, `bundledLiteRtCpuBinder` takes the trusted tensor contract, then binds a packaged model with its trusted pin and packaged reference fixture. Preflight and fixture checks happen before native loading. Every load uses the authenticated in-memory bytes and checks the Interpreter's input and output ABI by name, type, fixed shape, and byte count. The runtime is application-only, with no external delegates, model lookup, or network path. CPU selection still requires the existing reference comparison.

There is no approved checked-in `.tflite` and reference pair, so the JVM tests exercise the verified-byte and Interpreter boundary with synthetic doubles. They do not establish a successful Android model load, MobileSAM support, delegated coverage, GPU or NPU execution, or either of the handset reports required by #52.

For an opt-in build, run `./gradlew -Polc.enableLiteRtCpu=true :ml:testDebugUnitTest :app:assembleDebug :app:checkDebugOfflineManifest`. Use `-Polc.enableLiteRtGpu=true` for the GPU build and `-Polc.enableLiteRtNpu=true` for the NPU build, which needs the NDK and CMake versions named above. Run `tools/check_16kb.py` and `zipalign -c -P 16 4` on the resulting debug APK. Only test on a separate development install, not the frozen demo.
