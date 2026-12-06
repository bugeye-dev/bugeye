plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "dev.bugeye.runtime"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        // Written into every export: VERSION_NAME without -SNAPSHOT.
        val bugeyeVersion = providers.gradleProperty("VERSION_NAME").get().removeSuffix("-SNAPSHOT")
        buildConfigField("String", "BUGEYE_VERSION", "\"$bugeyeVersion\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Small on purpose: the streaming export test would run out of memory if it built the whole HAR.
            it.maxHeapSize = "192m"
            it.systemProperty("bugeye.spec.dir", rootProject.projectDir.resolve("../spec").canonicalPath)
            // Opt-in: set BUGEYE_EXPORT_DIR or -Pbugeye.export.dir to write documents for validate.py.
            val exportDir = providers.environmentVariable("BUGEYE_EXPORT_DIR")
                .orElse(providers.gradleProperty("bugeye.export.dir")).orNull
            if (!exportDir.isNullOrEmpty()) it.systemProperty("bugeye.export.dir", exportDir)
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
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi.core)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    debugImplementation(libs.compose.ui.test.manifest)
}
