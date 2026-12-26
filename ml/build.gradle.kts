plugins {
    alias(libs.plugins.android.library)
}

fun optIn(name: String) = providers.gradleProperty(name).map { it.toBooleanStrict() }.getOrElse(false)

val enableLiteRtGpu = optIn("olc.enableLiteRtGpu")

// The GPU adapter binds next to the CPU one, so it brings the CPU adapter with it.
val enableLiteRtCpu = optIn("olc.enableLiteRtCpu") || enableLiteRtGpu

android {
    namespace = "com.onelastcut.ml"
    if (enableLiteRtCpu) {
        sourceSets.named("debug") {
            kotlin.directories.add("src/litertCpu/kotlin")
            if (enableLiteRtGpu) kotlin.directories.add("src/litertGpu/kotlin")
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

    testImplementation(testFixtures(project(":core:model")))
    testImplementation(libs.kotlinx.coroutines.test)
}
