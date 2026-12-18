plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:geometry"))
    api(project(":core:model"))
    implementation(libs.kotlinx.serialization.json)

    testImplementation(testFixtures(project(":core:model")))
}
