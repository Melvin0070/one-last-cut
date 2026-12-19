plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.onelastcut.ml"
}

dependencies {
    api(project(":core:model"))

    testImplementation(testFixtures(project(":core:model")))
    testImplementation(libs.kotlinx.coroutines.test)
}
