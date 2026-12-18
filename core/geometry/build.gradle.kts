plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:model"))

    testImplementation(libs.kotest.property)
    testImplementation(testFixtures(project(":core:model")))
}

val offsetOraclePython = providers.environmentVariable("OLC_OFFSET_ORACLE_PYTHON")
tasks.test {
    inputs.property("offsetOraclePython", offsetOraclePython.orElse(""))
}
