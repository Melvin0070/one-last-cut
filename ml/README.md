# `:ml`

## Backend providers (T-514, in progress)

`LiteRtBinder` takes one opener per backend and runs them in decision 0005 order: `NPU_QNN`, `GPU`, `CPU`. A backend with no opener is reported as unavailable; no other backend's opener stands in for it. Each opener returns a `LiteRtInterpreter`, which reports what the loaded graph actually has: the runtime build, the delegate's build (none on CPU), the options in effect, and where the nodes ran.

Where the nodes ran is one of three reports: node counts, "fully accelerated", or "not fully accelerated". The last two come from a runtime that gives a yes or no and no counts.

What the provider refuses, each with a logged reason:

- a GPU or NPU interpreter with no delegate build, and a CPU interpreter that reports one;
- a delegate that took under 90% of the nodes, or reports "not fully accelerated", at self-test or on any later capture;
- a delegate that reports nothing about its nodes. It is never eligible, because a delegate flag says nothing about where the nodes ran (spec 8.4).

A run on a backend that reported "fully accelerated" logs 0 of 0 nodes; the log has no field for a yes without counts. Decision 0005's proposed amendment (26 Dec) covers this and is not accepted.

**Status, 26 Dec 2026: a GPU adapter exists in an opt-in debug build; there is no NPU adapter.** Nothing has run on a phone.

## Opt-in LiteRT GPU adapter

`-Polc.enableLiteRtGpu=true` adds `bundledLiteRtGpuBinder` to `:ml` debug only, together with the CPU adapter below, and `com.google.ai.edge.litert:litert-gpu` 2.5.0 (one native library, Apache-2.0). The app tries it before the CPU for the installed pair ("The ladder", below). It follows the proposed amendment to decision 0005, which is not accepted:

- The GPU step is `CompiledModel` with `Accelerator.GPU` and CPU fallback disabled. A graph the GPU cannot take whole fails to load and the chain moves to CPU.
- `CompiledModel` loads an asset or a file by name, not from memory. The adapter first compares its bytes with the authenticated buffer, then loads the same asset or file.
- `CompiledModel` addresses tensors by signature name (`args_0`, `output_0`), not by the tensor names the `Interpreter` reports. `CompiledModelAsset` carries the mapping. For an installed file, `readSignature` asks the `Interpreter` for it.
- The GPU library reports no version. The delegate build in the log is the pinned package name passed in by the caller, and says so.
- The opt-in app manifest allows the phone's `libOpenCL.so` and no other vendor library.

Checked on an Android 16 arm64 emulator on 26 Dec 2026, with the unapproved candidate MobileSAM pair and a synthetic reference, through a probe that is not in the repository. The emulator has no OpenCL, so LiteRT used OpenGL:

| Model | GPU step | Chosen | Against the laptop reference |
|---|---|---|---|
| Encoder | Refused at load: the GPU took 52 of 775 nodes | CPU | cosine 1.000 |
| Decoder | Fully accelerated, 385 of 385 nodes | GPU | mask IoU 0.997, score error 0.0008 |

This shows the adapter and the chain work together. It says nothing about the iQOO 16's GPU, where OpenCL may take a different share of the encoder, and it is not a self-test record: the model is not approved and the reference is not a cloth.

## The ladder

Proposed decision 0033. Each model goes from NPU to GPU to CPU, and `ModelInstall.Ready.ladder` gives every step with its outcome, times and reported share. An accelerator must pass the packaged reference and then agree with this phone's own CPU (`CpuAgreement`). `openModelFolder(cpuOnly = true)` opens no accelerator and the ladder says that this was asked for. An NPU adapter joins by adding an opener to `bundledOpeners()`.

In the app, "Phone check" has "Test the AI model" and the "Use CPU" switch, so the ladder can be read without a photo. On 30 Dec 2026 that ran on an Android 16 arm64 emulator (software OpenGL, unapproved pair, synthetic reference):

| Model | GPU step | Used | Load, run |
|---|---|---|---|
| Encoder | Did not load: 52 of 775 nodes | CPU | 73 ms, 940 ms |
| Decoder | All nodes; IoU 0.9966 and relative error 0.0025 against the CPU | GPU | 430 ms, 9,469 ms |

With the emulator's other renderer neither model loaded on the GPU and both ran on the CPU. The times are the emulator's and say nothing about a phone. **Still to check on a phone:** that the GPU loads at all, its share, its agreement with the CPU, the times, and that a photo finishes within 30 seconds.

`-Polc.target37=true` makes the app target Android 17 and declare the NPU. It can be combined with either LiteRT property. It has not been installed on Android 17.

## Installing a MobileSAM pair for a test

**Nothing is approved. Whatever is installed this way is shown as "test model, not approved".** See decision 0030.

`openModelFolder` opens `/data/data/com.onelastcut.app/no_backup/models/mobilesam`. It answers *not in this build*, *missing*, *refused* with the reason, or *ready*. It refuses a manifest whose image layout, normalisation, prompt labels or slots, candidate order, tensor names or shapes differ from `MobileSamAbi`, and a reference made for other files. Each file's SHA-256 is compared with the manifest before it is loaded, and the self-test runs before the first check. The pair is opened for each photo and closed after it, in one place, `InstalledClothModel.withPair`. `-Polc.enableLiteRtGpu=true` in step 2 below gives a build that also tries the GPU.

The pair only cross-checks the colour reading. Its outline is never a size or a plan. A pair that loads can still give no check, when its outline is ambiguous or too vague, and the screen says so. Decision 0030 has the rules.

A run is given up after 30 seconds, a starting value nobody has measured on a phone. A native crash or hang cannot be caught. After one that stopped the app, the model is skipped until "Scan again" is tapped.

**Memory.** The files are not mapped. The app keeps the verified bytes of both, and LiteRT gets a direct copy of each, so the 49 MB export takes about 98 MB, plus about 64 MB for tensors and 16 bytes per pixel of the view. The app checks for that much free heap before it starts and otherwise says there is not enough memory. Nobody has measured it on a phone.

The folder holds the export and its reference tensors, in one directory:

```
manifest.json  mobilesam_encoder_fp32.tflite  mobilesam_decoder_fp32.tflite
reference.json ref_input.bin ref_embed.bin ref_point_coords.bin ref_point_labels.bin ref_mask.bin ref_scores.bin
```

1. Make the reference tensors with `tools/models/make_reference.py` ([how](../tools/models/README.md)). `--synthetic` is enough for a first run on a phone. It proves the arithmetic, not the model's outline.
2. Build and install the opt-in debug app on a development phone, not the frozen demo: `./gradlew -Polc.enableLiteRtCpu=true :app:installDebug`.
3. Put all ten files in one folder outside the repository, then:

```sh
PACK=/path/to/that/folder
adb shell rm -rf /data/local/tmp/mobilesam
adb push "$PACK" /data/local/tmp/mobilesam
adb shell run-as com.onelastcut.app mkdir -p no_backup/models/mobilesam
adb shell 'run-as com.onelastcut.app cp /data/local/tmp/mobilesam/* no_backup/models/mobilesam/'
adb shell run-as com.onelastcut.app ls -l no_backup/models/mobilesam
adb shell rm -rf /data/local/tmp/mobilesam
```

4. Take a photo of a cloth in the studio with the table set up. The cloth step first saves the colour reading, then says whether the model agrees with the colour reading, disagrees and where, or could not check and why.

To remove it: `adb shell run-as com.onelastcut.app rm -r no_backup/models/mobilesam`.

These steps have not been run on a phone.

## NPU: not started

Qualcomm's libraries are needed on either route. `com.google.ai.edge.litert:litert-npu-runtime-qualcomm` 2.5.0 holds only a compiler plugin and a dispatch library; Google's guide fetches Qualcomm's runtime separately, one set per Hexagon version. Qualcomm's `qnn-runtime` and `qnn-litert-delegate` 2.53.0 on Maven Central are 84 MB and 0.7 MB, under the "Qualcomm AI Hub Model License", whose redistribution terms have not been read (decision 0005). None is added. Still needed:

1. The licence read and a decision on which route the NPU takes.
2. On the delegate route, a way to read node counts (spec open item O1): the 2.5.0 Java `Interpreter` has no method for it, so it needs a small JNI shim.
3. A Snapdragon phone, and the approved model pair with its reference tensors.

LiteRT's GPU delegate must be created and run on the same thread, so the binder's dispatcher has to be single-threaded.

## Opt-in LiteRT CPU adapter

`-Polc.enableLiteRtCpu=true` adds the bundled LiteRT 2.5.0 adapter to `:ml` debug only. It adds no model, changes no release variant and does not touch the frozen demo. The studio then looks for an installed pair, as described below. Inside `:ml`, `bundledLiteRtCpuBinder` takes the trusted tensor contract, then binds a packaged model with its trusted pin and packaged reference fixture. Preflight and fixture checks happen before native loading. Every load uses the authenticated in-memory bytes and checks the Interpreter's input and output ABI by name, type, fixed shape, and byte count. The runtime is application-only, with no external delegates, model lookup, or network path. CPU selection still requires the existing reference comparison.

There is no approved checked-in `.tflite` and reference pair, so the ordinary JVM tests exercise the verified-byte and Interpreter boundary with synthetic doubles. `LocalModelPairTest` runs a real pair on a laptop when it is pointed at one ([how](../tools/models/README.md)). They do not establish a successful Android model load, MobileSAM support, delegated coverage, GPU or NPU execution, or either of the handset reports required by #52.

For an opt-in build, run `./gradlew -Polc.enableLiteRtCpu=true :ml:testDebugUnitTest :app:assembleDebug :app:checkDebugOfflineManifest`. Use `-Polc.enableLiteRtGpu=true` for the GPU build. Run `tools/check_16kb.py` and `zipalign -c -P 16 4` on the resulting debug APK. Only test on a separate development install, not the frozen demo.
