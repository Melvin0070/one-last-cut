plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.onelastcut.vision.capture"
    buildFeatures { compose = true }
}

dependencies {
    api(project(":core:model"))
    api(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    api(libs.androidx.camera.lifecycle)
    implementation(libs.kotlinx.coroutines.core)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)

    testImplementation(libs.robolectric)
    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage)
    testImplementation(testFixtures(project(":core:model")))
}
