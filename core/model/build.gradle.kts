plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures`
}

// The canned JSON behind the fakes is shared test data, so it lives with the rest of it.
sourceSets.testFixtures {
    resources.srcDir(rootProject.file("testdata"))
    resources.include("fakes/**")
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.core)

    testFixturesImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlinx.coroutines.test)
}
