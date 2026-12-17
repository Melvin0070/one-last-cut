plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:model"))

    testImplementation(testFixtures(project(":core:model")))
}
