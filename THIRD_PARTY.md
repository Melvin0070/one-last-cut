# Third-party components

Every library, build plugin and model this repository uses. Add the row in the commit that adds the dependency: `./gradlew checkThirdParty` fails if a catalogue entry is missing here or its version differs.

## In the app

| Name | Id | Version | Licence | URL | Used for |
|---|---|---|---|---|---|
| LiteRT Android implementation | `com.google.ai.edge.litert:litert` | 2.5.0 | Apache-2.0 and bundled notices | https://ai.google.dev/edge/litert | Opt-in debug-only local CPU Interpreter |
| LiteRT Android API | `com.google.ai.edge.litert:litert-api` | 2.5.0 | Apache-2.0 and bundled notices | https://ai.google.dev/edge/litert | Opt-in debug-only Interpreter and tensor ABI types |
| LiteRT Android GPU accelerator | `com.google.ai.edge.litert:litert-gpu` | 2.5.0 | Apache-2.0 and bundled notices | https://ai.google.dev/edge/litert | Opt-in debug-only GPU step through `CompiledModel` |
| Qualcomm QNN delegate for LiteRT | `com.qualcomm.qti:qnn-litert-delegate` | 2.53.0 | Qualcomm AI Hub Model License (proprietary; object code only inside the app, never on its own) | https://softwarecenter.qualcomm.com/api/download/software/licenses/ai_model_hub/v1/LICENSE.pdf | Opt-in debug-only NPU step through the `Interpreter` |
| Qualcomm QNN runtime | `com.qualcomm.qti:qnn-runtime` | 2.53.0 | Qualcomm AI Stack License, bundled in the package (proprietary; object code only inside the app, never on its own) | https://central.sonatype.com/artifact/com.qualcomm.qti/qnn-runtime/2.53.0 | Opt-in debug-only Hexagon NPU libraries the delegate loads |
| Kotlin coroutines (core) | `org.jetbrains.kotlinx:kotlinx-coroutines-core` | 1.11.0 | Apache-2.0 | https://github.com/Kotlin/kotlinx.coroutines | Structured concurrency; `Flow` in the module contracts |
| Kotlin coroutines (Android) | `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.11.0 | Apache-2.0 | https://github.com/Kotlin/kotlinx.coroutines | Main dispatcher |
| kotlinx.serialization (core) | `org.jetbrains.kotlinx:kotlinx-serialization-core` | 1.13.0 | Apache-2.0 | https://github.com/Kotlin/kotlinx.serialization | Serialisable contract types |
| kotlinx.serialization (JSON) | `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.13.0 | Apache-2.0 | https://github.com/Kotlin/kotlinx.serialization | Reading the canned documents |
| Compose BOM | `androidx.compose:compose-bom` | 2026.12.00 | Apache-2.0 | https://developer.android.com/develop/ui/compose/bom | Versions of the Compose libraries below |
| Compose UI | `androidx.compose.ui:ui` | from the BOM | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/compose-ui | User interface |
| Compose Material 3 | `androidx.compose.material3:material3` | from the BOM | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/compose-material3 | User interface |
| AndroidX Activity Compose | `androidx.activity:activity-compose` | 1.13.0 | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/activity | Single activity hosting Compose; brings AndroidX Lifecycle |
| AndroidX Room runtime | `androidx.room3:room3-runtime` | 3.0.3 | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/room3 | Private run-log database using Android framework SQLite |
| CameraX Core | `androidx.camera:camera-core` | 1.7.0 | Apache-2.0 and bundled BSD-3-Clause | https://developer.android.com/jetpack/androidx/releases/camera | Preview, analysis and still use cases |
| CameraX Camera2 | `androidx.camera:camera-camera2` | 1.7.0 | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/camera | Platform camera backend |
| CameraX Lifecycle | `androidx.camera:camera-lifecycle` | 1.7.0 | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/camera | Lifecycle-scoped use case binding |
| CameraX Compose | `androidx.camera:camera-compose` | 1.7.0 | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/camera | Live order camera and debug diagnostic |
| Camera Viewfinder Compose | `androidx.camera.viewfinder:viewfinder-compose` | 1.7.0 | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/camera-viewfinder | Live and diagnostic CameraX viewfinder UI |
| Camera Viewfinder Core | `androidx.camera.viewfinder:viewfinder-core` | 1.7.0 | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/camera-viewfinder | Live and diagnostic CameraX viewfinder surface support |

| OpenCV (Android AAR) | `org.opencv:opencv` | 4.14.0 | Apache-2.0 and bundled third-party notices | https://github.com/opencv/opencv/tree/4.14.0 | Full sensor-grid AprilTag 36h11 detection in `vision:rectify`. [Packaged notices](vision/rectify/src/main/assets/licenses/opencv-android-4.14.0.txt). |
| Clipper2-java | `com.github.micycle:clipper2` | 2.0.1b | BSL-1.0 | https://github.com/micycle1/Clipper2-java | Vendored Java sources for polygon offsets and booleans, with a local patch exposing the offset cleanup status |

The Kotlin standard library (Apache-2.0) comes with the compiler at the Kotlin version below.

## Build and test only

| Name | Id | Version | Licence | URL | Used for |
|---|---|---|---|---|---|
| Android Gradle Plugin (application) | `com.android.application` | 9.5.3 | Apache-2.0 | https://developer.android.com/build | Builds the app |
| Android Gradle Plugin (library) | `com.android.library` | 9.5.3 | Apache-2.0 | https://developer.android.com/build | Builds the Android modules |
| Kotlin Gradle plugin | `org.jetbrains.kotlin.jvm` | 2.4.21 | Apache-2.0 | https://github.com/JetBrains/kotlin | Compiles Kotlin |
| Compose compiler plugin | `org.jetbrains.kotlin.plugin.compose` | 2.4.21 | Apache-2.0 | https://github.com/JetBrains/kotlin | Compiles composables |
| Serialization compiler plugin | `org.jetbrains.kotlin.plugin.serialization` | 2.4.21 | Apache-2.0 | https://github.com/JetBrains/kotlin | Generates serialisers |
| kotlin-test for JUnit 5 | `org.jetbrains.kotlin:kotlin-test-junit5` | 2.4.21 | Apache-2.0 | https://github.com/JetBrains/kotlin | Unit tests; brings JUnit 5 (EPL-2.0) |
| Kotest property | `io.kotest:kotest-property` | 6.2.7 | Apache-2.0 | https://github.com/kotest/kotest | Generated JVM tests via kotlin-test, without the Kotest runner |
| Coroutines test | `org.jetbrains.kotlinx:kotlinx-coroutines-test` | 1.11.0 | Apache-2.0 | https://github.com/Kotlin/kotlinx.coroutines | Unit tests |
| Spotless | `com.diffplug.spotless` | 8.9.0 | Apache-2.0 | https://github.com/diffplug/spotless | Runs the formatter; build machine only |
| ktlint | `com.pinterest.ktlint:ktlint-cli` | 1.8.0 | MIT | https://github.com/pinterest/ktlint | Kotlin format and lint rules |
| Compose rules for ktlint | `io.nlopez.compose.rules:ktlint` | 0.6.10 | Apache-2.0 | https://github.com/mrmans0n/compose-rules | Compose lint rules |
| AndroidX Room compiler | `androidx.room3:room3-compiler` | 3.0.3 | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/room3 | Generates and validates DAOs and database schema |
| AndroidX Room Gradle plugin | `androidx.room3` | 3.0.3 | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/room3 | Exports Room schema history |
| Kotlin Symbol Processing | `com.google.devtools.ksp` | 2.3.16 | Apache-2.0 | https://github.com/google/ksp | Runs the Room compiler |
| Robolectric | `org.robolectric:robolectric` | 4.18.1 | MIT | https://robolectric.org | Host-side tests with native SQLite |
| JUnit Vintage | `org.junit.vintage:junit-vintage-engine` | 6.1.3 | EPL-2.0 | https://junit.org | Runs Robolectric on the JUnit Platform |
| JUnit 4 | `junit:junit` | 4.13.2 | EPL-1.0 | https://junit.org/junit4/ | Robolectric runner and annotations |

Gradle 9.7.1 (Apache-2.0, https://gradle.org) runs the build; its wrapper is checked in.

### Desktop oracle only

| Name | Id | Version | Licence | URL | Used for |
|---|---|---|---|---|---|
| Shapely | `shapely` | 2.2.0 | BSD-3-Clause | https://shapely.readthedocs.io/ | Polygon topology predicates in the reference oracle |
| NumPy | `numpy` | 2.5.5 | BSD-3-Clause and bundled notices | https://numpy.org/ | Shapely runtime dependency |
| GEOS | Shapely wheel bundle | wheel-specific | LGPL-2.1-or-later | https://libgeos.org/ | Native geometry engine used by Shapely, not shipped in Android |

## Models

None yet.

## Desktop scene generator only

| Name | Id | Version | Licence | URL | Used for |
|---|---|---|---|---|---|
| NumPy | `numpy` | 2.4.6 | BSD-3-Clause; bundled terms: 0BSD, MIT, Zlib, CC0-1.0 | https://pypi.org/project/numpy/2.4.6/ | Synthetic scene arrays, seeded cloth texture and projection tests |
| OpenCV (headless Python wheel) | `opencv-python-headless` | 4.14.0.94 | MIT (wheel packaging), Apache-2.0 (OpenCV), and bundled licenses per the complete notice below | https://pypi.org/project/opencv-python-headless/4.14.0.94/ | Synthetic AprilTag rendering, perspective warping, effects, PNG and marker validation |

The OpenCV 4.14.0.94 wheel bundles third-party components that vary by platform,
including FFmpeg (LGPL-2.1 per wheel notice), libavif, WebP, and OpenSSL. This
list is not exhaustive. See the complete `cv2/LICENSE-3RD-PARTY.txt` in the
installed wheel or its [release-pinned copy](https://github.com/opencv/opencv-python/blob/2ba8bf62f2f1215ab620416b041c9659005fa25c/LICENSE-3RD-PARTY.txt).

## Bundled typefaces

Onest and Anek Devanagari variable fonts from Google Fonts, SIL Open Font License 1.1. Copyright notices and full licences ship in `app/src/main/assets/licenses/`.

- https://github.com/google/fonts/tree/main/ofl/onest
- https://github.com/google/fonts/tree/main/ofl/anekdevanagari

## Desktop model export only

Used by `tools/models/` on a development machine. Nothing in this section ships in the app, and no model is pinned: "Models" above stays empty until an export is approved.

| Name | Id | Version | Licence | URL | Used for |
|---|---|---|---|---|---|
| MobileSAM source and weights | `ChaoningZhang/MobileSAM` at `f706ad9c4eb7f219c00d9050e46328518ffb65d2`, `weights/mobile_sam.pt` | commit-pinned | Apache-2.0 | https://github.com/ChaoningZhang/MobileSAM | Source model for the export; the prompt embedding follows its vendored segment-anything code (Apache-2.0, Meta Platforms) |
| PyTorch | `torch` | 2.16.0 | Apache-2.0, Apache-2.0 WITH LLVM-exception, BSD-2-Clause, BSD-3-Clause, BSL-1.0, ISC, MIT and Zlib, per the wheel metadata | https://pypi.org/project/torch/2.16.0/ | Loads and traces the source model |
| timm | `timm` | 1.0.32 | Apache-2.0 | https://pypi.org/project/timm/1.0.32/ | Layers the MobileSAM encoder imports |
| LiteRT Torch | `litert-torch` | 0.12.0 | Apache-2.0 | https://pypi.org/project/litert-torch/0.12.0/ | Converts the traced modules to `.tflite`; brings its own dependency tree |
| LiteRT Python runtime | `ai-edge-litert` | 2.5.0 | Apache-2.0 | https://pypi.org/project/ai-edge-litert/2.5.0/ | Reads back the converted files on the laptop CPU |
| NumPy | `numpy` | 2.4.6 | BSD-3-Clause; bundled terms: 0BSD, MIT, Zlib, CC0-1.0 | https://pypi.org/project/numpy/2.4.6/ | Compares converted outputs with the source |
| Pillow | `pillow` | 13.0.0 | MIT-CMU | https://pypi.org/project/pillow/13.0.0/ | Reads and resizes the cloth crop for the reference tensors |
