plugins {
    alias(libs.plugins.android.library)
}

fun optIn(name: String) = providers.gradleProperty(name).map { it.toBooleanStrict() }.getOrElse(false)

val enableLiteRtGpu = optIn("olc.enableLiteRtGpu")

// The GPU adapter binds next to the CPU one, so it brings the CPU adapter with it.
val enableLiteRtCpu = optIn("olc.enableLiteRtCpu") || enableLiteRtGpu

android {
    namespace = "com.onelastcut.ml"
    testFixtures { enable = true }
    sourceSets.named("release") { kotlin.directories.add("src/noLitert/kotlin") }
    sourceSets.named("debug") {
        kotlin.directories.add(if (enableLiteRtCpu) "src/litertCpu/kotlin" else "src/noLitert/kotlin")
        // Each combination has its own list of backends to try.
        if (enableLiteRtCpu) {
            kotlin.directories.add(if (enableLiteRtGpu) "src/litertGpu/kotlin" else "src/litertCpuOnly/kotlin")
        }
    }
    if (enableLiteRtGpu) {
        // The GPU library reports no version, so the log names the package this build pinned.
        buildFeatures { buildConfig = true }
        defaultConfig { buildConfigField("String", "LITERT_GPU", "\"${libs.litert.gpu.get()}\"") }
    }
}

dependencies {
    api(project(":core:model"))
    implementation(libs.kotlinx.serialization.json)

    if (enableLiteRtCpu) {
        // Name each artifact; do not take the published dependency tree.
        debugImplementation(libs.litert.runtime) { isTransitive = false }
        debugImplementation(libs.litert.api) { isTransitive = false }
    }
    if (enableLiteRtGpu) {
        debugImplementation(libs.litert.gpu) { isTransitive = false }
    }

    testImplementation(testFixtures(project(":core:model")))
    testImplementation(libs.kotlinx.coroutines.test)
}
