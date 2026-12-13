# Bugeye

**Devtools that live inside your app.** Inspect and mock network calls, check analytics events and flip feature flags on iOS and Android. No proxy, no certificates, no desktop app.

[![Maven Central](https://img.shields.io/maven-central/v/io.github.bugeye-dev/bugeye)](https://central.sonatype.com/artifact/io.github.bugeye-dev/bugeye)
[![Licence: Apache 2.0](https://img.shields.io/badge/licence-Apache_2.0-blue)](LICENSE)
[![Android](https://github.com/bugeye-dev/bugeye/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/bugeye-dev/bugeye/actions/workflows/android.yml)
[![iOS](https://github.com/bugeye-dev/bugeye/actions/workflows/ios.yml/badge.svg?branch=main)](https://github.com/bugeye-dev/bugeye/actions/workflows/ios.yml)

[![A short demo of Bugeye inside an app](docs/assets/demo.gif)](https://bugeye-dev.github.io/bugeye/)

**[Open the session viewer →](https://bugeye-dev.github.io/bugeye/viewer/)** Drop in a `.bugeye` file and read the network log, events and crashes in your browser. Nothing is uploaded.

## Why Bugeye

- **Test error states without the backend.** Mock any call with a status and body, a timeout, going offline or added latency, from the device. "Mock this call" turns a recorded call into a rule.
- **QA shares one file with everything.** A `.bugeye` session holds the network log, events, crashes, flags, mock rules and an optional screenshot, masked by default. Anyone can open it in the [session viewer](https://bugeye-dev.github.io/bugeye/viewer/), right in the browser.
- **No proxy, no certificates, no desktop app.** Bugeye records calls inside the app (OkHttp on Android, `URLSession` on iOS), so there's no proxy to point the device at and no certificate to trust.

## Features

- **Mock rules**: match a call by method, URL, query and headers, then answer it with a status, headers and body, fail it with a timeout, offline or another network error, or let it through with added latency. Rules persist, and import and export as JSON.
- **Share a session**: one `.bugeye` file with the network log, events, crashes, WebView history, launch stats, flags, mock rules and an optional screenshot. The network log also exports as HAR 1.2. Exports are masked by default and go through the system share sheet. Open one in your browser with the [session viewer](https://bugeye-dev.github.io/bugeye/viewer/); nothing is uploaded.
- **Network**: OkHttp calls on Android and `URLSession` calls on iOS, with timing, headers and body, redirect hops and calls still in flight. Search, filter by Failed, Slow or Mocked, copy as cURL, and spot duplicate calls on the Repeats screen (Network menu).
- **Analytics events**: each event with typed properties, and what each destination received.
- **Crashes and freezes**: uncaught exceptions (then passed on to your crash reporter), handled errors, breadcrumbs, and main-thread freezes of 250 ms or more with the main thread's stack.
- **Flags and preferences**: flags you register appear as switches, and your code reads them with `Bugeye.isEnabled`. View and edit SharedPreferences, Preferences DataStore or UserDefaults, live.
- **Your own tools**: add info rows, actions, pickers and forms to Bugeye's Home in a few lines, put your own buttons on matching network calls, and attach app state to shared sessions. Bugeye draws them, so they look like the rest. Your own full screens are experimental.
- **Debug-only and masked**: Android release builds get a small no-op facade, and iOS switches Bugeye off in App Store builds. Secrets are masked in the UI, in copies and in exports.
- **Performance, WebView and links**: live CPU, memory and frame rate, recent freezes and abnormal exits, launch timings and time to full display; each tracked web view's visits and `localStorage` writes; a launcher for your deep links; and how the device reaches a host.

A floating bubble opens it from anywhere. Press and hold the bubble to peek at the latest failures. Bugeye takes your app's accent colour, so it looks at home in your build; if your SwiftUI app sets its colour per view, pass it as `accent`. It opens light; a sun/moon button on its home switches to dark, and setting `appearance` to Auto makes it follow your app's mode.

## Quick start

### Android

```kotlin
dependencies {
    implementation("io.github.bugeye-dev:bugeye-api:0.1.0")      // the facade; safe in release builds
    implementation("io.github.bugeye-dev:bugeye-okhttp:0.1.0")   // optional: BugeyeInterceptor for OkHttp
    debugImplementation("io.github.bugeye-dev:bugeye:0.1.0")     // the tools; debug builds only
}
```

Add `BugeyeInterceptor()` to your `OkHttpClient`. Bugeye starts itself in debug builds; there's nothing to call.

### iOS

Add the Swift package `https://github.com/bugeye-dev/bugeye`, version `0.1.0` (up to next minor), then install it as early as possible:

```swift
import Bugeye

@main struct MyApp: App {
    init() {
        #if DEBUG
        Bugeye.install()
        #endif
    }

    var body: some Scene {
        WindowGroup { ContentView() }
    }
}
```

`URLSession.shared` is captured from then on. Requires iOS 16 or later.

**Full setup:** [docs/setup/android.md](docs/setup/android.md) and [docs/setup/ios.md](docs/setup/ios.md). Each covers install, every option and hook, keeping Bugeye out of release builds, and troubleshooting.

Hand the guide for your platform to your AI assistant: *Integrate Bugeye into this app by following docs/setup/ios.md*

## Screenshots

![Bugeye on iOS: the home screen, the network list and a call's JSON response, in light and dark](docs/assets/screens.png)

## FAQ

**Is it safe in release builds?**

On Android, your code calls only `bugeye-api`, a facade that does nothing without the runtime, and the runtime arrives through `debugImplementation`, so release builds never contain the tools. On iOS, Bugeye switches itself off in App Store builds, but it still runs in TestFlight, Ad Hoc and Enterprise builds, so wrap it in `#if DEBUG` unless testers should have it. Details: [Android](docs/setup/android.md#keep-it-out-of-production), [iOS](docs/setup/ios.md#keep-it-out-of-production).

**Are Android and iOS separate?**

Yes. They're two native libraries that share one version and one data spec. Gradle gets you the Android library from Maven Central, and SwiftPM gets you the iOS library from this repository.

**Does it work with Flutter, React Native or Kotlin Multiplatform?**

Not today: there's no wrapper for them. Open an issue if you need one.

## Spec

Both libraries read and write the same JSON formats, defined in [`spec/`](spec/README.md): JSON Schemas, conformance fixtures, shared redaction test vectors, the HAR 1.2 mapping and a validator.

- `android/`: Android libraries (Kotlin, Jetpack Compose) · `io.github.bugeye-dev:bugeye-api`, `io.github.bugeye-dev:bugeye`, `io.github.bugeye-dev:bugeye-okhttp`, `io.github.bugeye-dev:bugeye-datastore`
- `ios/`: iOS library (Swift, SwiftUI, Swift Package Manager) · module `Bugeye`
- `spec/`: shared data formats used by both

## Reference

The setup guides cover everything here in more depth.

### Android API

```kotlin
class App : Application() {
    override fun onCreate() {
        LaunchTimer.install(this, MainActivity::class.java)   // first line, for launch timings
        super.onCreate()

        Bugeye.configure {
            accent(0xFF2DD4BF.toInt())
            badgeText("QA")
        }
        Bugeye.registerFlags(Flag("new_checkout", "New checkout", summary = "Try the new flow."))
        Bugeye.setLinks(listOf(DevLink("Cart", "myapp://cart")))
    }
}

Bugeye.logEvent("purchase", mapOf("amount" to 19.99, "items" to listOf("a", "b")))
Bugeye.logError(exception)
Bugeye.leaveBreadcrumb("opened cart")
Bugeye.isEnabled("new_checkout")
Bugeye.markFullyDrawn(activity)            // when the first screen is on screen
```

Java uses the same static methods and `BugeyeConfig.Builder`:

```java
Bugeye.configure(new BugeyeConfig.Builder().accent(0xFF2DD4BF).badgeText("QA").build());
Bugeye.logEvent("purchase", properties);
```

For OkHttp add `.addInterceptor(new BugeyeInterceptor())` to the client; for a WebView use
`webView.webViewClient = WebViewTracker.client()`, `WebViewTracker.trackLoad(title, url, url, webView = webView)`
before `loadUrl` and `webView.setLocalStorageTracked(json, key)`
(or `webView.recordLocalStorageWrite(key, value)` if your app writes `localStorage` itself).

Without the `bugeye` runtime, every call into `bugeye-api` that feeds the tools is a no-op, so the
same code runs in release. `bugeye-api` depends only on `androidx.annotation` and the Kotlin
standard library.

The runtime starts itself in the app's main process, and only in debuggable builds. To let a
non-debuggable build (for example a QA variant) start it, set
`<meta-data android:name="dev.bugeye.allowInReleaseBuilds" android:value="true" />` in that
variant's manifest only; putting it in `main` ships the tools to production. There is no manual
start: removing the `dev.bugeye.runtime.launcher.BugeyeStartup` entry from
`androidx.startup.InitializationProvider` (`tools:node="remove"`) turns Bugeye off.

**Redirects through OkHttp.** A redirect hop shows its body as "dropped by OkHttp": OkHttp throws it
away before any interceptor sees it. On OkHttp older than 5.4, a redirect chain that ends in a network
error shows only the original request, failed, without its hops; 5.4 and later keep them.

A sample app is in [`android/sample`](android/sample).

### iOS API

```swift
Bugeye.install { $0.badgeText = "QA" }          // as early as possible
Bugeye.registerFlags([Flag(key: "new_home", title: "New home", defaultEnabled: true)])
Bugeye.setLinks([DevLink(title: "Home", url: "myapp://home")])  // again whenever they change
let tracker = WebViewTracker.attach(to: webConfig.userContentController)  // before creating the web view
WebViewTracker.track(webView, navigationDelegate: appDelegate)  // records navigations, forwards every call
tracker.started(url: url, webView: webView)              // opens the visit for that web view
Bugeye.attach(to: configuration)                         // each custom URLSessionConfiguration
Bugeye.logEvent("purchase", properties: ["amount": 19.99, "items": ["a", "b"]], category: "commerce")
Bugeye.logError(error, outcome: .suppressed)
Bugeye.leaveBreadcrumb("opened cart")
let observation = Bugeye.addFlagsListener { enabled in refresh(enabled) }  // main thread; stops when released
```

`Bugeye.install` does nothing in App Store builds unless the config sets `allowsAppStoreBuilds`.
Only `install`, `open`, `close`, `handleQuickAction` and `WebViewTracker` are `@MainActor`.

**Home Screen quick action.** Bugeye adds "Open Bugeye" to your app's quick actions, after your own; `addQuickAction = false` turns it off. iOS hands the tap to your app, so pass it to `Bugeye.handleQuickAction` from your scene delegate, or from your app delegate without scenes. The code for UIKit and SwiftUI apps is in [Launchers](docs/setup/ios.md#launchers).

A runnable app that uses every feature is in [`ios/Example`](ios/Example).

### Your own tools

Register them at app start. On Android they live in the no-op API, so release builds skip them.

```kotlin
Bugeye.registerInfo("user-id", "User ID", section = "Account") { session.userId }
Bugeye.registerAction("logout", "Log out test user", section = "Account", confirm = "Log out?") { session.logout(); "Signed out" }
Bugeye.registerChoice("env", "Environment", listOf("Prod", "Staging"), current = { env.name }) { env.switchTo(it) }
Bugeye.registerForm("reschedule", "Reschedule order", section = "Orders") {
    text("orderId", "Order ID", required = true)
    dateTime("start", "New time", required = true)
    onSubmit { values -> FormResult.success("Moved", body = api.reschedule(values)) }
}
Bugeye.registerCallAction("reschedule-call", "Reschedule order", form = "reschedule",
    matches = { it.url.contains("/orders/") }) { call -> mapOf("orderId" to orderIdFrom(call.responseBody)) }
Bugeye.registerSessionData("cart", "Cart") { cart.toJson() }   // travels in shared sessions, masked
Bugeye.registerSection("Account", icon = BugeyeIcon.Person)       // a box with an icon on Home
```

```swift
Bugeye.registerInfo("user-id", title: "User ID", section: "Account") { session.userId }
Bugeye.registerAction("logout", title: "Log out test user", section: "Account", confirm: "Log out?") {
    try await session.logout(); return "Signed out"
}
Bugeye.registerForm("reschedule", title: "Reschedule order", section: "Orders",
                    fields: [.text("orderId", label: "Order ID", required: true), .dateTime("start", label: "New time", required: true)]) { values in
    .success("Moved", body: try await api.reschedule(values))
}
Bugeye.registerSection("Account", icon: .person)
```

Your own Compose or SwiftUI screens (experimental): `BugeyeScreens.register(...)` from `src/debug` on Android, `Bugeye.registerScreen(...)` inside `#if DEBUG` on iOS. The rules are in [spec/custom-tools.md](spec/custom-tools.md).

## Contributing

Contributions are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) first: every commit is signed off under the DCO. Everyone taking part follows the [Code of Conduct](CODE_OF_CONDUCT.md).

## Security

Bugeye's promise is that it never runs in, or leaks from, a production app by accident. Report a way around that, or any other vulnerability, privately as described in [SECURITY.md](SECURITY.md).

## Licence

Apache 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE). Bundled fonts keep their own licences, listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
