pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "one-last-cut"

include(
    ":app",
    ":core:model",
    ":core:geometry",
    ":core:solver",
    ":core:drafting",
    ":core:planning",
    ":vision:capture",
    ":vision:rectify",
    ":vision:reading",
    ":ml",
    ":orders",
    ":speech",
)
