# Bugeye

In-app developer tools for Android and iOS: network inspector, API mocking, analytics event viewer, crash log, feature flags and more.

- `android/` — Android libraries (Kotlin, Jetpack Compose) · `dev.bugeye:bugeye-api`, `dev.bugeye:bugeye`, `dev.bugeye:bugeye-okhttp`
- `ios/` — iOS library (Swift, SwiftUI, Swift Package Manager) · module `Bugeye`
- `spec/` — shared data formats used by both

## Android setup

```kotlin
dependencies {
    implementation("dev.bugeye:bugeye-api:<version>")      // the facade; safe in release builds
    implementation("dev.bugeye:bugeye-okhttp:<version>")   // optional: BugeyeInterceptor for OkHttp
    debugImplementation("dev.bugeye:bugeye:<version>")     // the tools; debug builds only
}
```

Without the `bugeye` runtime, every call into `bugeye-api` that feeds the tools is a no-op, so the
same code runs in release. `bugeye-api` depends only on `androidx.annotation` and the Kotlin
standard library.

The runtime starts itself in the app's main process, and only in debuggable builds. To let a
non-debuggable build (for example a QA variant) start it, set
`<meta-data android:name="dev.bugeye.allowInReleaseBuilds" android:value="true" />` in that
variant's manifest only; putting it in `main` ships the tools to production. There is no manual
start: removing the `dev.bugeye.runtime.launcher.BugeyeStartup` entry from
`androidx.startup.InitializationProvider` (`tools:node="remove"`) turns Bugeye off.

Licensed under Apache 2.0.
