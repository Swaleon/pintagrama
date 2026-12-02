pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Pintagrama"

// Pure Kotlin/JVM modules (fast unit tests, no Android needed).
include(":core:model")
include(":core:music")
include(":core:io")
include(":core:render")
include(":core:audio")

include(":app")
