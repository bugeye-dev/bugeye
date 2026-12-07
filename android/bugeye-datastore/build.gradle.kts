plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.bugeye.datastore"
}

dependencies {
    implementation(project(":bugeye-api"))
    // The host's DataStore always wins; tests run against the newest to prove binary compatibility.
    compileOnly(libs.datastore.preferences.core.compile)

    testImplementation(libs.junit)
    testImplementation(libs.datastore.preferences.core.test)
}
