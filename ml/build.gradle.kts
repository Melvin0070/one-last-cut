plugins {
    alias(libs.plugins.android.library)
}

val enableLiteRtCpu = providers.gradleProperty("olc.enableLiteRtCpu").map { it.toBooleanStrict() }.orElse(false)

android {
    namespace = "com.onelastcut.ml"
    if (enableLiteRtCpu.get()) {
        sourceSets.named("debug") {
            kotlin.directories.add("src/litertCpu/kotlin")
            manifest.srcFile("src/litertCpu/AndroidManifest.xml")
        }
    }
}

dependencies {
    api(project(":core:model"))

    if (enableLiteRtCpu.get()) {
        // The Interpreter classes use only these two artifacts. Do not expose the CompiledModel dependency tree.
        debugImplementation(libs.litert.runtime) { isTransitive = false }
        debugImplementation(libs.litert.api) { isTransitive = false }
    }

    testImplementation(testFixtures(project(":core:model")))
    testImplementation(libs.kotlinx.coroutines.test)
}
