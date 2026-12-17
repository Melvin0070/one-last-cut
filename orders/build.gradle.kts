plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.onelastcut.orders"
}

dependencies {
    api(project(":core:model"))

    testImplementation(testFixtures(project(":core:model")))
}
