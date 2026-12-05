buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        // AGP 9 built-in Kotlin only guarantees an older KGP; pin ours.
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.compose) apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
