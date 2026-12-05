plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.bugeye.okhttp"
}

dependencies {
    implementation(project(":bugeye-api"))
    // The host's OkHttp always wins; tests run against 5.x to prove binary compatibility.
    compileOnly(libs.okhttp.compile)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.test)
    testImplementation(libs.okhttp.mockwebserver)
}
