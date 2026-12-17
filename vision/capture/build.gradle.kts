plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.onelastcut.vision.capture"
}

dependencies {
    api(project(":core:model"))

    testImplementation(testFixtures(project(":core:model")))
}
