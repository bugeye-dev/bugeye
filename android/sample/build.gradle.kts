plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
}

android {
    namespace = "dev.bugeye.sample"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "dev.bugeye.sample"
        minSdk = 23 // The newest Compose needs 23; the libraries themselves support 21.
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":bugeye-api"))
    implementation(project(":bugeye-okhttp"))
    implementation(project(":bugeye-datastore"))
    debugImplementation(project(":bugeye"))

    implementation(libs.sample.core.ktx)
    implementation(libs.sample.datastore.preferences)
    implementation(platform(libs.sample.compose.bom))
    implementation(libs.sample.compose.ui)
    implementation(libs.sample.compose.material3)
    implementation(libs.sample.activity.compose)
    implementation(libs.okhttp.test)

    androidTestImplementation(libs.sample.test.ext.junit)
    androidTestImplementation(libs.sample.test.runner)
    androidTestImplementation(libs.sample.uiautomator)
}
