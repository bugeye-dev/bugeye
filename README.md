# Bugeye

![Bugeye: in-app devtools for Android and iOS](docs/assets/hero.png)

**In-app devtools for Android and iOS.** Network, crashes, performance and mocks, right on the device.

The on-device tools are free and open source, and will stay that way.

- **Network**: every call with its timing, headers and body. Copy it as cURL, find repeated calls, export HAR.
- **Mock rules**: canned responses, errors and latency, without touching the backend.
- **Activity**: your analytics events and crashes, with stacks and breadcrumbs.
- **Performance and launch stats**: frame rate, freezes, and cold, warm and hot starts.
- **Preferences**: view and edit what the app stores in SharedPreferences or UserDefaults.
- **WebView history, connectivity, links and feature flags**.

A floating bubble opens it from anywhere. Long-press the bubble to peek at the latest failures. Bugeye takes your app's accent colour, so it looks at home in your build.

![Home, network list and a call, in light and dark](docs/assets/screens.png)

- `android/` — Android libraries (Kotlin, Jetpack Compose) · `io.github.bugeye-dev:bugeye-api`, `io.github.bugeye-dev:bugeye`, `io.github.bugeye-dev:bugeye-okhttp`
- `ios/` — iOS library (Swift, SwiftUI, Swift Package Manager) · module `Bugeye`
- `spec/` — shared data formats used by both

## Setup

Full guides, one per platform: [Android](docs/setup/android.md) and [iOS](docs/setup/ios.md). Each covers
install, every option and hook, keeping Bugeye out of release builds, and troubleshooting.

Hand the guide for your platform to your AI assistant: *Integrate Bugeye into this app by following
docs/setup/android.md*

## Android setup

```kotlin
dependencies {
    implementation("io.github.bugeye-dev:bugeye-api:<version>")      // the facade; safe in release builds
    implementation("io.github.bugeye-dev:bugeye-okhttp:<version>")   // optional: BugeyeInterceptor for OkHttp
    debugImplementation("io.github.bugeye-dev:bugeye:<version>")     // the tools; debug builds only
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

### Using it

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
before `loadUrl` and `webView.setLocalStorageTracked(json, key)`.

**Redirects through OkHttp.** A redirect hop shows its body as "dropped by OkHttp": OkHttp throws it
away before any interceptor sees it. On OkHttp older than 5.4, a redirect chain that ends in a network
error shows only the original request, failed, without its hops; 5.4 and later keep them.

## iOS setup

Requires iOS 16 or later.

Add the Swift package. Bugeye switches itself off in App Store builds. It still runs in TestFlight, Ad Hoc and Enterprise builds, so gate it with `#if DEBUG` if testers should not get it.

```swift
import Bugeye

@main struct MyApp: App {
    init() {
        Bugeye.install { $0.badgeText = "QA" }          // as early as possible
        Bugeye.registerFlags([Flag(key: "new_home", title: "New home", defaultEnabled: true)])
    }
}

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

**Home Screen quick action.** Bugeye adds "Open Bugeye" to your app's quick actions, after your own; `addQuickAction = false` turns it off. iOS hands the tap to your app, so pass it on from your scene delegate:

```swift
func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
    if let item = options.shortcutItem { Bugeye.handleQuickAction(item) }  // cold launch
}

func windowScene(_ windowScene: UIWindowScene, performActionFor item: UIApplicationShortcutItem,
                 completionHandler: @escaping (Bool) -> Void) {
    completionHandler(Bugeye.handleQuickAction(item))                      // already running
}
```

A SwiftUI app gets that scene delegate from an app delegate:

```swift
@UIApplicationDelegateAdaptor private var appDelegate: AppDelegate  // in your App

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, configurationForConnecting session: UISceneSession,
                     options: UIScene.ConnectionOptions) -> UISceneConfiguration {
        let configuration = UISceneConfiguration(name: nil, sessionRole: session.role)
        configuration.delegateClass = SceneDelegate.self  // UIResponder, UIWindowSceneDelegate, the two methods above
        return configuration
    }
}
```

Apps without scenes call it from `application(_:performActionFor:completionHandler:)`, and at launch with `launchOptions?[.shortcutItem]`.

A runnable app that uses every feature is in [`ios/Example`](ios/Example).

`Bugeye.install` does nothing in App Store builds unless the config sets `allowsAppStoreBuilds`.
Only `install`, `open`, `close`, `handleQuickAction` and `WebViewTracker` are `@MainActor`.

Licensed under Apache 2.0.
