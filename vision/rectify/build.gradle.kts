plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.onelastcut.vision.rectify"
    defaultConfig {
        testInstrumentationRunner = "com.onelastcut.vision.rectify.StillTagInstrumentation"
        ndk { abiFilters += "arm64-v8a" }
    }
}

dependencies {
    api(project(":core:geometry"))
    api(project(":core:model"))

    implementation(libs.opencv)

    testImplementation(testFixtures(project(":core:model")))
}
