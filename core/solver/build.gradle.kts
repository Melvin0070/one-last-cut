plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:geometry"))
    api(project(":core:model"))

    testImplementation(testFixtures(project(":core:model")))
}

val solverOraclePython = providers.environmentVariable("OLC_SOLVER_ORACLE_PYTHON")
val solverOracleCases = providers.environmentVariable("OLC_SOLVER_ORACLE_CASES")
tasks.test {
    inputs.property("solverOraclePython", solverOraclePython.orElse(""))
    inputs.property("solverOracleCases", solverOracleCases.orElse(""))
    inputs.files(rootProject.file("tools/oracle/oracle.py"), rootProject.file("tools/oracle/requirements.txt"))
    filter.isFailOnNoMatchingTests = true
    if (solverOracleCases.isPresent) {
        doNotTrackState("Nightly oracle runs must execute against the current Python environment")
        testLogging.showStandardStreams = true
    }
}
