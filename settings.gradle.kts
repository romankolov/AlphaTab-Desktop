@file:Suppress("UnstableApiUsage")

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Compose Multiplatform's AndroidX transitive artifacts (lifecycle, savedstate, ...)
        google()
        mavenCentral()
    }
}

rootProject.name = "AlphaTab-Desktop"

include(":core-desktop")
include(":sample-desktop")
