plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.bugeye.api"
}

dependencies {
    api(libs.androidx.annotation)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
