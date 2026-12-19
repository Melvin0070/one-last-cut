# Opt-in LiteRT CPU adapter

`-Polc.enableLiteRtCpu=true` adds the bundled LiteRT 2.5.0 adapter to `:ml` debug only. It does not connect the app to ML, add models, modify release variants, or change the frozen demo. Inside `:ml`, `bundledLiteRtCpuBinder` takes the trusted tensor contract, then binds a packaged model with its trusted pin and packaged reference fixture. Preflight and fixture checks happen before native loading. Every load uses the authenticated in-memory bytes and checks the Interpreter's input and output ABI by name, type, fixed shape, and byte count. The runtime is application-only, with no external delegates, model lookup, or network path. CPU selection still requires the existing reference comparison.

There is no approved checked-in `.tflite` and reference pair, so the JVM tests exercise the verified-byte and Interpreter boundary with synthetic doubles. They do not establish a successful Android model load, MobileSAM support, delegated coverage, GPU or NPU execution, or either of the handset reports required by #52.

For an opt-in build, run `./gradlew -Polc.enableLiteRtCpu=true :ml:testDebugUnitTest :app:assembleDebug :app:checkDebugOfflineManifest`. Run `tools/check_16kb.py` and `zipalign -c -P 16 4` on the resulting debug APK. Only test on a separate development install, not the frozen demo.
