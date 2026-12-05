plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
}

android {
    namespace = "dev.bugeye.runtime"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.all {
            // The shared redaction vectors live in the repository's spec directory.
            it.systemProperty("bugeye.spec.dir", rootProject.projectDir.resolve("../spec").canonicalPath)
        }
    }
}

dependencies {
    api(project(":bugeye-api"))

    implementation(libs.core.ktx)
    implementation(libs.androidx.startup)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
