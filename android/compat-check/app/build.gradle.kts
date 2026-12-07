import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val bugeyeVersion = Properties()
    .apply { rootDir.resolve("../gradle.properties").inputStream().use { load(it) } }
    .getProperty("VERSION_NAME")

android {
    namespace = "dev.bugeye.compat"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.bugeye.compat"
        minSdk = 21
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            // Proves an older host (AGP 8.7, Kotlin 1.9 metadata reader) can shrink a build with our artifacts.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("io.github.bugeye-dev:bugeye-api:$bugeyeVersion")
    implementation("io.github.bugeye-dev:bugeye-okhttp:$bugeyeVersion")
    implementation("io.github.bugeye-dev:bugeye-datastore:$bugeyeVersion")
    debugImplementation("io.github.bugeye-dev:bugeye:$bugeyeVersion")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // The oldest DataStore bugeye-datastore supports.
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
