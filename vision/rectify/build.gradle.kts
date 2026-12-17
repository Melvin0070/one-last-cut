plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.onelastcut.vision.rectify"
}

dependencies {
    api(project(":core:geometry"))
    api(project(":core:model"))

    testImplementation(testFixtures(project(":core:model")))
}
