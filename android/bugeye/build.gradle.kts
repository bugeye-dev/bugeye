plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
}

android {
    namespace = "dev.bugeye.runtime"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        // Written into every export (HAR creator, session manifest): VERSION_NAME without -SNAPSHOT.
        val bugeyeVersion = providers.gradleProperty("VERSION_NAME").get().removeSuffix("-SNAPSHOT")
        buildConfigField("String", "BUGEYE_VERSION", "\"$bugeyeVersion\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.all {
            // Small on purpose: the streaming export test would run out of memory if it built the whole HAR.
            it.maxHeapSize = "192m"
            // The shared redaction vectors live in the repository's spec directory.
            it.systemProperty("bugeye.spec.dir", rootProject.projectDir.resolve("../spec").canonicalPath)
            // Where the export cross-check test writes its documents for spec/tools/validate.py;
            // set BUGEYE_EXPORT_DIR or -Pbugeye.export.dir to turn it on.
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
}
