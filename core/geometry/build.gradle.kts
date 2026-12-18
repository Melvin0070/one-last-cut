plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:model"))

    testImplementation(libs.kotest.property)
    testImplementation(testFixtures(project(":core:model")))
}
