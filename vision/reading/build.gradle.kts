plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.onelastcut.vision.reading"
}

dependencies {
    api(project(":ml"))
    api(project(":core:geometry"))
    api(project(":core:model"))

    testImplementation(testFixtures(project(":core:model")))
    testImplementation(libs.kotlinx.coroutines.test)
}
