plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:solver"))
    api(project(":core:drafting"))
    api(project(":core:geometry"))
    api(project(":core:model"))

    testImplementation(testFixtures(project(":core:model")))
}
