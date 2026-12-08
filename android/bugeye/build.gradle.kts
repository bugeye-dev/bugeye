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
            it.maxHeapSize = "1g"
            it.systemProperty("bugeye.spec.dir", rootProject.projectDir.resolve("../spec").canonicalPath)
            // Opt-in: set BUGEYE_EXPORT_DIR or -Pbugeye.export.dir to write documents for validate.py.
            val exportDir = providers.environmentVariable("BUGEYE_EXPORT_DIR")
                .orElse(providers.gradleProperty("bugeye.export.dir")).orNull
            if (!exportDir.isNullOrEmpty()) it.systemProperty("bugeye.export.dir", exportDir)
            // Opt-in: set BUGEYE_SAMPLE_DIR or -Pbugeye.sample.dir to write the sample session there.
            val sampleDir = providers.environmentVariable("BUGEYE_SAMPLE_DIR")
                .orElse(providers.gradleProperty("bugeye.sample.dir")).orNull
            if (!sampleDir.isNullOrEmpty()) it.systemProperty("bugeye.sample.dir", sampleDir)
        }
    }
}

dependencies {
    api(project(":bugeye-api"))

    implementation(libs.core.ktx)
    implementation(libs.androidx.startup)
    implementation(libs.dynamicanimation)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi.core)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    debugImplementation(libs.compose.ui.test.manifest)
}

// The HAR streaming test needs a heap far smaller than its output, so it runs on its own.
afterEvaluate {
    val unitTests = tasks.named<Test>("testDebugUnitTest")
    unitTests.configure { filter.excludeTestsMatching("*.HarStreamingHeapTest") }
    val heapTest = tasks.register<Test>("harStreamingHeapTest") {
        description = "Streams a gigabyte of traffic as HAR inside a 192 MB heap."
        group = "verification"
        testClassesDirs = unitTests.get().testClassesDirs
        classpath = unitTests.get().classpath
        maxHeapSize = "192m"
        filter.includeTestsMatching("*.HarStreamingHeapTest")
    }
    tasks.named("check") { dependsOn(heapTest) }
}
