plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.onelastcut.speech"
}

dependencies {
    api(project(":core:model"))

    testImplementation(testFixtures(project(":core:model")))
}
