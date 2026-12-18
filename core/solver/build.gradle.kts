plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:geometry"))
    api(project(":core:model"))

    testImplementation(testFixtures(project(":core:model")))
}

val solverOraclePython = providers.environmentVariable("OLC_SOLVER_ORACLE_PYTHON")
tasks.test {
    inputs.property("solverOraclePython", solverOraclePython.orElse(""))
    inputs.files(rootProject.file("tools/oracle/oracle.py"), rootProject.file("tools/oracle/requirements.txt"))
}
