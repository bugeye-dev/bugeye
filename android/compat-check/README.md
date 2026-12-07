# Compatibility check

A tiny View-based app that consumes the published Bugeye libraries the way an older host project would:
AGP 8.7, Kotlin 2.1, compileSdk 35, minSdk 21, a JDK 17 toolchain, OkHttp 4.12, DataStore 1.0 and no Compose. It proves
that the library metadata is readable by those tools, that the AAR metadata allows compileSdk 35, and
that `BugeyeInterceptor` works on OkHttp 4.x at runtime.

It resolves `io.github.bugeye-dev:*` from `mavenLocal()`, so publish first. From the `android/` directory:

```sh
./gradlew publishToMavenLocal
cd compat-check && ./gradlew assembleDebug assembleRelease testDebugUnitTest
```

The first run downloads Gradle 8.9 and a JDK 17 toolchain.
