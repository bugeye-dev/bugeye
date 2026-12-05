plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.bugeye.api"

    defaultConfig {
        val bugeyeVersion = providers.gradleProperty("VERSION_NAME").get().removeSuffix("-SNAPSHOT")
        buildConfigField("String", "BUGEYE_VERSION", "\"$bugeyeVersion\"")
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        // LaunchTimer reads the clock when it loads.
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    api(libs.androidx.annotation)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
