plugins {
    alias(libs.plugins.android.library)
}

fun optIn(name: String) = providers.gradleProperty(name).map { it.toBooleanStrict() }.getOrElse(false)

val enableLiteRtNpu = optIn("olc.enableLiteRtNpu")

// The NPU adapter binds the whole chain, so it brings the GPU adapter with it.
val enableLiteRtGpu = optIn("olc.enableLiteRtGpu") || enableLiteRtNpu

// The GPU adapter binds next to the CPU one, so it brings the CPU adapter with it.
val enableLiteRtCpu = optIn("olc.enableLiteRtCpu") || enableLiteRtGpu

android {
    namespace = "com.onelastcut.ml"
    if (enableLiteRtNpu) {
        // The shim is the only native code we build. It exists in every variant of an NPU opt-in build.
        ndkVersion = "27.1.12297006"
        defaultConfig.ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild.cmake {
            path = file("src/litertNpu/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    if (enableLiteRtCpu) {
        sourceSets.named("debug") {
            kotlin.directories.add("src/litertCpu/kotlin")
            if (enableLiteRtGpu) kotlin.directories.add("src/litertGpu/kotlin")
            if (enableLiteRtNpu) kotlin.directories.add("src/litertNpu/kotlin")
        }
    }
}

dependencies {
    api(project(":core:model"))

    if (enableLiteRtCpu) {
        // Name each artifact; do not take the published dependency tree.
        debugImplementation(libs.litert.runtime) { isTransitive = false }
        debugImplementation(libs.litert.api) { isTransitive = false }
    }
    if (enableLiteRtGpu) {
        debugImplementation(libs.litert.gpu) { isTransitive = false }
    }
    if (enableLiteRtNpu) {
        debugRuntimeOnly(libs.qnn.litert.delegate) { isTransitive = false }
        debugRuntimeOnly(libs.qnn.runtime) { isTransitive = false }
    }

    testImplementation(testFixtures(project(":core:model")))
    testImplementation(libs.kotlinx.coroutines.test)
}
