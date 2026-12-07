pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // The libraries under test, published by `./gradlew publishToMavenLocal` in the parent build.
        mavenLocal {
            content { includeGroup("io.github.bugeye-dev") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "bugeye-compat-check"

include(":app")
