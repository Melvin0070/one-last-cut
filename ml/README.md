# `:ml`

## Backend providers (T-514, in progress)

`LiteRtBinder` takes one opener per backend and runs them in decision 0005 order: `NPU_QNN`, `GPU`, `CPU`. A backend with no opener is reported as unavailable; no other backend's opener stands in for it. Each opener returns a `LiteRtInterpreter`, which reports what the loaded graph actually has: the runtime build, the delegate's own build (none on CPU), the options in effect, and how many nodes the delegate took.

What the provider refuses, each with a logged reason:

- a GPU or NPU interpreter with no delegate build, and a CPU interpreter that reports one;
- a delegate that took under 90% of the nodes, at self-test or on any later capture;
- a delegate that cannot report its node counts. It is never eligible, because a delegate flag says nothing about where the nodes ran (spec 8.4).

**Status, 26 Dec 2026: no GPU or NPU adapter exists.** Only the CPU opener below is real. The GPU and NPU cases are tested on the JVM with synthetic interpreters, which shows the chain's rules and nothing about any phone. Three things are still needed before a delegate can run:

1. The delegate libraries. `com.google.ai.edge.litert:litert-gpu` 2.5.0 is a 6.2 MB Apache-2.0 package. Qualcomm's `qnn-runtime` and `qnn-litert-delegate` 2.53.0 are 84 MB and 0.7 MB, under the "Qualcomm AI Hub Model License", whose redistribution terms have not been read (decision 0005). None is added.
2. A way to read delegated and total node counts (spec open item O1). The 2.5.0 Java `Interpreter` class has no method for it (checked with `javap` on the published classes). Until it is solved, a real delegate would load, run and be passed over for `partial_delegation`. Two routes, neither chosen:
   - Keep the `Interpreter` and delegates of decision 0005 and add a small JNI shim over the C API. That is a native build step.
   - Move the GPU and NPU steps to `CompiledModel`, whose 2.5.0 class has `isFullyAccelerated()` and `isNonCpuFullyAccelerated()`. Those give a yes or no, not counts: "yes" meets the 90% rule, "no" cannot be told from 89%. Its Qualcomm runtime package (`litert-npu-runtime-qualcomm`, 0.6 MB, Apache-2.0) is far smaller than Qualcomm's own; what else it needs on the phone was not checked. Decision 0005 keeps `CompiledModel` as a probe only, so this route needs that decision amended, and `InferenceFacts` records counts, which a yes or no does not fill.
3. A Snapdragon phone, and the approved model pair with its reference tensors.

LiteRT's GPU delegate must be created and run on the same thread, so the binder's dispatcher has to be single-threaded.

## Opt-in LiteRT CPU adapter

`-Polc.enableLiteRtCpu=true` adds the bundled LiteRT 2.5.0 adapter to `:ml` debug only. It does not connect the app to ML, add models, modify release variants, or change the frozen demo. Inside `:ml`, `bundledLiteRtCpuBinder` takes the trusted tensor contract, then binds a packaged model with its trusted pin and packaged reference fixture. Preflight and fixture checks happen before native loading. Every load uses the authenticated in-memory bytes and checks the Interpreter's input and output ABI by name, type, fixed shape, and byte count. The runtime is application-only, with no external delegates, model lookup, or network path. CPU selection still requires the existing reference comparison.

There is no approved checked-in `.tflite` and reference pair, so the JVM tests exercise the verified-byte and Interpreter boundary with synthetic doubles. They do not establish a successful Android model load, MobileSAM support, delegated coverage, GPU or NPU execution, or either of the handset reports required by #52.

For an opt-in build, run `./gradlew -Polc.enableLiteRtCpu=true :ml:testDebugUnitTest :app:assembleDebug :app:checkDebugOfflineManifest`. Run `tools/check_16kb.py` and `zipalign -c -P 16 4` on the resulting debug APK. Only test on a separate development install, not the frozen demo.
