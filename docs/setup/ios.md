# Bugeye setup: iOS

This guide covers everything you need to add Bugeye to an iOS app. You can hand it to an AI coding
assistant as is: the last section has step-by-step instructions written for one.

Version in this guide: `0.1.0`. The API may still change before 1.0.

## What you get

Bugeye adds a debug panel inside your app. Everything below works on the device, with no server and no
account.

**Capture**

- **Network.** Every `URLSession` call you route through it: method, URL, status, timing, request and
  response headers in order, bodies up to 1 MiB (binary too), redirect hops and calls still in flight.
  Search, filter by Failed, Slow or Mocked, copy as cURL, and spot duplicate calls on the Repeats screen (Network menu).
- **Activity.** Analytics events you pass to `Bugeye.logEvent`, with typed properties, what each
  destination received, and the global properties your SDK adds to every event. Events from a source
  other than your app also show on a Live events screen.
- **Crashes and freezes.** Uncaught Objective-C exceptions (then passed on to your crash reporter),
  handled errors, breadcrumbs (failed calls leave one for you), main-thread freezes of 250 ms or more
  with the main thread's stack, and a run that ended in the foreground without a clean exit, recorded
  as an abnormal exit on the next launch.
- **WebView history.** Each tracked `WKWebView`'s visits, navigations (started, redirected, committed,
  finished, blocked) and `localStorage` writes.
- **Links.** A launcher for the deep links you register.
- **Preferences.** The app's own `UserDefaults`, plus any suites you list, live. Edit strings, bools,
  numbers and dates; delete keys or clear them all.
- **Connectivity.** The current network path, and TLS probes to a host, with failures in plain words.
- **Performance.** Live CPU, memory, frame rate and thermal state, recent freezes and abnormal exits,
  and an optional overlay that shows CPU, memory and fps on top of the app.
- **Launch stats.** Launch timings and time to full display.

Bugeye does not read `print`, `NSLog` or `os_log` output. Use breadcrumbs and handled errors for that
trail.

**Control**

- **Mock rules.** Match a call by method, URL (exact, prefix, contains or regex), query and headers.
  Answer it with a status, headers and body, fail it with a network error (timeout, offline, DNS, TLS
  and more), or let it through with added latency. "Mock this call" turns any recorded call into a rule.
  Rules persist, and import and export as JSON.
- **Feature flags.** Flags you register appear as switches. Your code reads them with
  `Bugeye.isEnabled`, and choices persist across launches.

**Export and share**

- **HAR.** The network log as a HAR 1.2 file.
- **Session bundle.** A `.bugeye` zip with the network log, events, crashes, WebView history, launch
  stats, flags, mock rules and an optional screenshot.
- Exports are masked by default. Sharing uses the system share sheet.
- **Session viewer.** Open a `.bugeye` or HAR file at https://bugeye-dev.github.io/bugeye/viewer/. It runs in the
  browser; nothing is uploaded.

**Launchers**

- A floating bubble. Drag it onto the × to hide it until the app restarts. Press and hold it to peek at
  the last three failures.
- Shaking the device (Ctrl+Cmd+Z in the Simulator).
- An "Open Bugeye" Home Screen quick action.
- The `-bugeyeOpen` launch argument, which opens the panel at startup.
- `Bugeye.open()` from your own code.

**Privacy**

- Secrets are masked by one name-based rule in headers, URLs, JSON bodies, event properties and
  `localStorage`, in the UI, in copies and in exports. Preferences values that look secret stay hidden
  until tapped. Web auth tokens are never written to disk.
- Bugeye's files live in `Application Support/Bugeye/`, excluded from backups.
- Bugeye refuses to start in App Store builds.

## Requirements

| | Minimum |
|---|---|
| iOS | 16 |
| Xcode | 15 (the package uses Swift tools 5.9) |
| Swift | 5.9 |

Bugeye is one Swift package with one library product and module, both named `Bugeye`. The library
has no third-party dependencies. UIKit and SwiftUI apps are both supported, with or without scenes.

## Install

Package URL: `https://github.com/bugeye-dev/bugeye`. Use up to next minor: before 1.0, a minor release may include breaking changes.

### Xcode

1. **File → Add Package Dependencies…**
2. Paste `https://github.com/bugeye-dev/bugeye` into the search field.
3. Set **Dependency Rule** to **Up to Next Minor Version** and enter `0.1.0`.
4. Click **Add Package**, then add the **Bugeye** library to your app target.

### `Package.swift`

For a modular app whose code lives in Swift packages:

```swift
dependencies: [
    .package(url: "https://github.com/bugeye-dev/bugeye", .upToNextMinor(from: "0.1.0")),
],
targets: [
    .target(
        name: "AppCore",
        dependencies: [
            .product(name: "Bugeye", package: "bugeye"),
        ]
    ),
]
```

Xcode links a Swift package into every build configuration. That's fine: Bugeye switches itself off in
App Store builds. See [Keep it out of production](#keep-it-out-of-production).

## Start Bugeye

Call `Bugeye.install` once, as early as possible, on the main thread. Calls on `URLSession.shared`
made before it are not recorded.

SwiftUI:

```swift
import Bugeye
import SwiftUI

@main
struct MyApp: App {
    init() {
        Bugeye.install()
    }

    var body: some Scene {
        WindowGroup { ContentView() }
    }
}
```

UIKit:

```swift
import Bugeye
import UIKit

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?
    ) -> Bool {
        Bugeye.install()
        return true
    }
}
```

To change settings, edit the default config in place:

```swift
Bugeye.install {
    $0.badgeText = "QA"
    $0.probeHosts = ["api.example.com"]
}
```

or pass a value:

```swift
var config = BugeyeConfig()
config.badgeText = "QA"
Bugeye.install(config)
```

The config is read once. Later `install` calls are ignored, so settings can't change after launch.

**Match your app's colour.** Bugeye follows the `AccentColor` asset or the window's tint. If your app
sets its colour per view with SwiftUI's `.tint(...)`, Bugeye can't see it and shows cyan. Set it once:

```swift
Bugeye.install { $0.accent = Color("BrandPrimary") }
```

### Config options

| Property | Default | What it does |
|---|---|---|
| `accent: Color` | your app's accent | Accent colour of the tools. Unset, it follows `AccentColor` in the asset catalog, else the window tint, then cyan `#22D3EE`. SwiftUI's `.tint` isn't visible to it: set this instead. |
| `badgeText: String?` | `nil` | Short label under the bubble's icon and on the quick action, such as a build variant. |
| `showBubble` | `true` | Shows the floating bubble. Shake and the quick action work either way. |
| `openOnShake` | `true` | Shaking the device opens or closes the tools. |
| `probeHosts: [String]` | `[]` | Hosts the Connectivity screen offers. |
| `appearance: BugeyeAppearance` | `.light` | Light or dark. `.auto` follows your app: its key window's `overrideUserInterfaceStyle`, then its root view controller's, then `UIUserInterfaceStyle` in Info.plist, then the system. `.dark` suits a dark-only app. The sun/moon button on Bugeye's home overrides it until set back to Auto. |
| `preferenceSuites: [String]` | `[]` | `UserDefaults` suites the Preferences tool lists next to the app's own defaults, such as an app group. |
| `allowsAppStoreBuilds` | `false` | Lets Bugeye start in an App Store build, shipping the tools to users. Leave it off. |
| `autoOpenArgument` | `"-bugeyeOpen"` | Launch argument that opens the tools at startup. |
| `addQuickAction` | `true` | Adds the "Open Bugeye" Home Screen quick action. Off removes it. |
| `quickActionType` | `"dev.bugeye.open"` | The quick action's type string. |
| `aiBridge` | `false` | Starts the [AI bridge](#ai-bridge) at launch until the tester flips the switch in Settings. A saved switch wins over this. |

All options at once:

```swift
Bugeye.install {
    $0.accent = .purple
    $0.badgeText = "Staging"
    $0.showBubble = true
    $0.openOnShake = true
    $0.probeHosts = ["api.example.com"]
    $0.appearance = .light
    $0.preferenceSuites = ["group.com.example.shared"]
    $0.allowsAppStoreBuilds = false
    $0.autoOpenArgument = "-bugeyeOpen"
    $0.addQuickAction = true
    $0.quickActionType = "dev.bugeye.open"
    $0.aiBridge = false
}
```

## Connect your networking

**`URLSession.shared`** is captured as soon as `install` runs. Nothing else to do.

**Any other `URLSession`** needs its configuration passed to `Bugeye.attach(to:)` before the session is
created. A session copies its configuration, so attaching later has no effect.

```swift
let configuration = URLSessionConfiguration.default
Bugeye.attach(to: configuration)
let session = URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
```

`attach` works with `.default` and `.ephemeral` configurations, from any thread, and calling it twice
on one configuration is harmless.

**Alamofire:**

```swift
let configuration = URLSessionConfiguration.af.default
Bugeye.attach(to: configuration)
let session = Session(configuration: configuration)
```

Any other library that accepts a `URLSessionConfiguration` works the same way: attach first, then hand
it over.

What Bugeye leaves alone:

- WebSocket tasks.
- Upload tasks (`uploadTask(with:from:)`, `fromFile:` and streamed): through a protocol they report no
  upload progress and can't resend their body for an auth retry or a 307.
- Background sessions (`URLSessionConfiguration.background`): iOS doesn't run custom protocols for them.
- Traffic from inside `WKWebView`, which WebKit sends from its own process.
- Anything not on `URLSession`, such as a raw `Network.framework` connection.

How it works: Bugeye registers a `URLProtocol`. It sends each captured request itself, then hands the
response to your session. Authentication challenges, including certificate pinning, still go to your
session's delegate, and your session decides each redirect.

## Optional hooks

All of these are thread-safe unless they say otherwise.

### Logs and breadcrumbs

Bugeye does not read the console. Leave breadcrumbs for the steps that lead up to a crash, and log the
errors you catch:

```swift
Bugeye.leaveBreadcrumb("opened cart")

do {
    try loadCart()
} catch {
    Bugeye.logError(error, outcome: .suppressed, message: "Cart failed to load")
}

Bugeye.logError(type: "CartError", message: "Empty response", outcome: .reported)
```

`.reported` (the default) means the app also reported it, for example to a crash reporter;
`.suppressed` means it was swallowed. Failed calls and HTTP errors leave breadcrumbs on their own.

### Analytics events

Call `logEvent` wherever the app sends an event, usually in its analytics wrapper:

```swift
Bugeye.logEvent(
    "purchase",
    properties: ["amount": 19.99, "items": ["a", "b"]],
    category: "commerce",
    deliveries: [
        EventDelivery(destination: "Analytics"),
        EventDelivery(destination: "Warehouse", status: .sentWithChanges, droppedKeys: ["items"]),
    ]
)

Bugeye.setGlobalProperties(["app_version": "1.4.0"])
```

Properties keep their JSON types and nest four levels deep. `source` (default `"app"`) names the SDK
that sent the event; any other source also lists it under Live events. `setGlobalProperties` replaces
the previous set each time.

### Deep links

```swift
Bugeye.setLinks([
    DevLink(title: "Cart", url: "myapp://cart"),
    DevLink(title: "Product 42", url: "https://example.com/p/42"),
])
```

Call it again whenever the list changes.

### Feature flags

```swift
Bugeye.registerFlags([
    Flag(key: "new_checkout", title: "New checkout", summary: "Try the new flow.", defaultEnabled: false),
])

if Bugeye.isEnabled("new_checkout") { showNewCheckout() }

let observation = Bugeye.addFlagsListener { enabledKeys in
    refresh(enabledKeys.contains("new_checkout"))
}
```

- Never change a flag's `key` once shipped: choices are saved by key.
- `Flag` also takes `appliesWhen`, a note shown under the switch.
- `isEnabled` can block for up to a second right after launch while saved choices load.
- The listener runs on the main thread after each toggle, with every enabled key. Keep the returned
  `FlagsObservation`: it stops listening when released or on `cancel()`.
- `Bugeye.setFlag("new_checkout", enabled: true)` flips a flag from code.
- In App Store builds, `isEnabled` returns the flag's `defaultEnabled`.

### WebView

`WebViewTracker` is `@MainActor`.

```swift
import WebKit

let configuration = WKWebViewConfiguration()
let tracker = WebViewTracker.attach(to: configuration.userContentController)
let webView = WKWebView(frame: .zero, configuration: configuration)
WebViewTracker.track(webView, navigationDelegate: self)
tracker.started(url: url, webView: webView)
webView.load(URLRequest(url: url))
```

- `attach(to:)` adds a script that reports `localStorage` writes. Call it before creating the web view.
- `track(_:navigationDelegate:)` records navigations and forwards every delegate call to yours. Pass
  your delegate here instead of setting `webView.navigationDelegate`, which this replaces.
- `started(url:authToken:attributes:webView:)` opens a visit. The token is never exported.

### Preferences

The app's own `UserDefaults` show up with no code. List shared suites, such as an app group, in
`preferenceSuites`.

### Crashes and freezes

Uncaught exceptions, freezes and abnormal exits are recorded with no code. Bugeye installs its
exception handler once the first scene is active, so a crash reporter set up at launch is chained, not
replaced. Where the app reports a caught error to its crash reporter, log it too:

```swift
Bugeye.logError(error, outcome: .reported)
```

Swift runtime traps, such as force-unwrapping `nil`, aren't exceptions. The next launch records that
run as an abnormal exit.

### Launch stats

Launch timing starts with `install`. Mark when the first screen has its content:

```swift
ContentView()
    .onAppear { Bugeye.markFullyDrawn() }
```

### Masking

There is nothing to configure. A name is secret when, split into words, it contains `token`,
`password`, `secret`, `apikey`, `auth`, `session`, `cookie`, `credential` or `signature`, or a word
is exactly `otp`, `pin`, `cvv`, `pwd`, `ssn`, `sid` or `jwt`. Matching values are shown as `••••`
until tapped, and masked in copies and exports. Exports can include secrets only when the tester
turns on "Include secrets".

### Launchers

The bubble and shake have config toggles. To open or close the tools from code, such as a hidden
button in a debug menu (both `@MainActor`):

```swift
Bugeye.open()
Bugeye.close()
```

**Home Screen quick action.** Bugeye adds "Open Bugeye" after your own quick actions. iOS delivers the
tap to your app, so pass it on. With scenes, in your scene delegate:

```swift
func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options connectionOptions: UIScene.ConnectionOptions) {
    if let item = connectionOptions.shortcutItem { Bugeye.handleQuickAction(item) } // cold launch
}

func windowScene(
    _ windowScene: UIWindowScene, performActionFor shortcutItem: UIApplicationShortcutItem,
    completionHandler: @escaping (Bool) -> Void
) {
    completionHandler(Bugeye.handleQuickAction(shortcutItem)) // already running
}
```

`handleQuickAction` returns `false` for any other item. If the app has quick actions of its own, call
it first and fall through to your handling when it returns `false`.

A SwiftUI app without a scene delegate gets one from an app delegate:

```swift
@main
struct MyApp: App {
    @UIApplicationDelegateAdaptor private var appDelegate: AppDelegate
    // init() and body as above
}

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication, configurationForConnecting session: UISceneSession,
        options: UIScene.ConnectionOptions
    ) -> UISceneConfiguration {
        let configuration = UISceneConfiguration(name: nil, sessionRole: session.role)
        configuration.delegateClass = SceneDelegate.self
        return configuration
    }
}

final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    // the two methods above
}
```

An app without scenes calls `Bugeye.handleQuickAction` from
`application(_:performActionFor:completionHandler:)`, and at launch with
`launchOptions?[.shortcutItem] as? UIApplicationShortcutItem`.

If you'd rather not forward it, set `addQuickAction = false`.

### AI bridge

A small local server inside the app so an AI agent can read what Bugeye captured and make a few safe changes. It is **off by default** and never runs where Bugeye is refused, such as an App Store build. The protocol is in `spec/bridge.md`.

Turn it on under the gear on Bugeye's Home, **Settings, AI bridge**. Settings shows the token (Copy, Regenerate) and **AI changes** with **Revert all**. The agent sends the token as `Authorization: Bearer <token>`.

- **Simulator.** The bridge listens on `127.0.0.1`, on the first free port from 47831 to 47840. Nothing to add to the app.
- **Device.** It listens on Wi-Fi only and advertises `_bugeye._tcp` over Bonjour. The token would cross the network unencrypted, so on a device the bridge is **read-only**: writes answer `403 writes_disabled` and Settings says so. Use the Simulator to change flags and mock rules. iOS asks the tester once for local network access, and needs these two keys in the **host app's** Info.plist (Bugeye's package cannot add them):

```xml
<key>NSLocalNetworkUsageDescription</key>
<string>Lets your AI coding assistant read this debug build.</string>
<key>NSBonjourServices</key>
<array>
    <string>_bugeye._tcp</string>
</array>
```

Add them to the debug configuration only if you can (for example through a separate Info.plist for debug builds), so a release build does not ask for local network access.

What the agent can do:

- **Read** network calls, events, crashes, flags, mock rules and the session bundle. Everything is masked with the same rule as an export (free text such as crash messages included), and there is no option to include secrets. The session bundle leaves out `app-data.json`.
- **Write**, after the tester taps Allow on the first write: switch a flag, add, turn on or off, or delete a mock rule. Approval covers every agent for an hour and ends when the bridge goes off, the token is regenerated or the app restarts. Rules it adds carry `source: "bridge"`, match only the masked URL and headers, and cannot name a sensitive header or query.
- Every write is listed under **AI changes**, kept across restarts (up to 1000, then writes answer `429 audit_full`), and **Revert all** puts flags and rules back as they were. Both stay in Settings while the bridge is off.

An "AI connected" chip shows on Home while an agent has called in the last 30 seconds.

```swift
Bugeye.install { $0.aiBridge = true }   // optional: start it at launch
```

### Accent and theme

The tools follow the app's light or dark appearance. The accent follows your `AccentColor` asset, else
the window's tint. Greys and colours that look like a status fall back to cyan, and dark colours
are lifted until readable. If the app sets its colour only with SwiftUI's `.tint`, set it here:

```swift
Bugeye.install { $0.accent = Color("BrandPrimary") }
```

### Your own tools

Add the app's own tools to Bugeye's Home, under **Your tools**, grouped by `section`
([spec](../../spec/custom-tools.md)). Register them once at launch, next to `install`:

```swift
Bugeye.registerInfo("user-id", title: "User ID", section: "Account") { await session.userId }
Bugeye.registerInfo("push-token", title: "Push token", section: "Account", secret: true) { push.token }
Bugeye.registerAction(
    "log-out", title: "Log out", section: "Account", confirm: "Signs you out.", destructive: true
) {
    try await session.logOut()
    return "Signed out" // shown under the row; return nil for no message
}
Bugeye.registerChoice(
    "env", title: "Environment", options: ["Prod", "Staging"],
    note: "Takes effect on the next launch.",
    current: { settings.env }
) { option in settings.env = option } // on the main thread

Bugeye.registerForm(
    "reschedule", title: "Reschedule order", section: "Orders",
    fields: [
        .text("order", label: "Order ID", required: true),
        .dateTime("when", label: "New time"), // "2026-12-08T14:30:00+05:30"
    ]
) { values in
    try await orders.move(values["order"] ?? "", to: values["when"] ?? "")
    return .success("Moved \(values["order"] ?? "")")
}
// A "Reschedule this order" button on matching calls in Network, which opens the form filled in
Bugeye.registerCallAction(
    "reschedule-call", title: "Reschedule this order", form: "reschedule",
    matches: { $0.url.path.contains("/orders/") }
) { call in ["order": call.url.lastPathComponent] }

// Exported as app-data.json when a session is shared
Bugeye.registerSessionData("cart", title: "Cart") { try cart.json() }

Bugeye.unregisterTool("log-out")
```

- Ids are lowercase letters, digits, `.`, `_` and `-`. Registering an id again replaces that row in place.
- Closures are `async throws` and run off the main thread, except `registerChoice`'s selection. Bugeye
  catches anything they throw, and stops waiting for values after 2 s.
- Every form value is a string. A `dateTime` carries the device's offset, and a toggle is `"true"` or
  `"false"`.
- Secret info shows masked to its last 4 characters, and an export holds only the mask.
- In App Store builds every call returns at once and keeps nothing.

Each section is a box on Home. Give it an icon, or it shows the first letter of its title:

```swift
Bugeye.registerSection("Account", icon: .person)
Bugeye.registerSection("Orders", icon: .cart)
```

Type `.` after `icon:` to list them, or see [all 24](../assets/section-icons-ios.png).

A whole SwiftUI screen is experimental. Register it inside `#if DEBUG`, so its code stays out of
release builds:

```swift
#if DEBUG
Bugeye.registerScreen("palette", title: "Colour palette", section: "Design") { scope in
    PaletteView(onDone: scope.close)
}
#endif
```

Bugeye draws the top bar with the title and Back. The content keeps the app's own tint, and
`scope.showMessage("Copied")` shows a short message.

## Keep it out of production

Bugeye decides at launch whether it may run:

| Build | Bugeye |
|---|---|
| Simulator | runs |
| Development, Ad Hoc or Enterprise (has an embedded provisioning profile) | runs |
| TestFlight | runs |
| App Store | off, unless `allowsAppStoreBuilds` is `true` |

In an App Store build, `install` logs one line and does nothing, and removes a quick action an earlier
build left. Every other call returns at once: `attach(to:)` leaves the configuration alone,
`WebViewTracker` adds no script, and `isEnabled` returns the registered default.

What ships: Xcode links the whole package into every configuration, so the release binary contains
Bugeye's code and about 0.5 MB of fonts, inert.

**Recommended:** also gate it by build configuration, so TestFlight and Enterprise users never get the
tools unless you mean them to:

```swift
#if DEBUG
Bugeye.install()
#endif
```

`attach(to:)` and `WebViewTracker` work without `install` in any build that isn't from the App Store,
so gate them with the same condition:

```swift
let configuration = URLSessionConfiguration.default
#if DEBUG
Bugeye.attach(to: configuration)
#endif
```

The other calls can stay ungated. Without `install` they record into memory that nothing shows, and in
App Store builds they return at once.

To ship the tools in an internal build, add a compilation condition such as `BUGEYE` to **Active
Compilation Conditions** (`SWIFT_ACTIVE_COMPILATION_CONDITIONS`) in the Debug and QA configurations,
and use `#if BUGEYE` instead of `#if DEBUG`.

Never set `allowsAppStoreBuilds = true` in a build you submit to the App Store.

## Verify it works

About two minutes, on a Simulator:

1. Run the app. The bubble appears at the screen edge. Tap it, or press Ctrl+Cmd+Z to shake, to open
   the tools.
2. Do something in the app that makes a network call. It appears under **Network** with its status,
   headers and body. If it doesn't, the call used a session you haven't attached.
3. Open the call and tap **Mock this call**. Set the status to `500`, save, and repeat the action. The
   app gets a 500 and the call shows the rule that answered it. Turn the rule off afterwards.
4. Build the Release configuration once to check it compiles with your gating.

## Troubleshooting

**Nothing appears.**
- The console shows `Bugeye: not starting in an App Store build`: the build has no provisioning
  profile and isn't TestFlight. Run a development build.
- `install` isn't reached: check the `#if` condition and that it runs at launch.
- `showBubble` is `false`, or the bubble was dragged onto the ×, which hides it until restart. Shake
  still works.

**A call is missing from Network.**
- It used a custom session whose configuration wasn't attached, or was attached after the session was
  created.
- It went through `URLSession.shared` before `install` ran.
- It is a WebSocket, background-session or web view call (see [Connect your networking](#connect-your-networking)).

**A call behaves differently with Bugeye.** Bugeye sends captured requests through its own
`URLSession`, with a 30-second request timeout. Settings on your configuration, such as timeouts, cache
and cookie storage, don't apply to that request. To rule Bugeye out, remove the `attach(to:)` call.

**Shake does nothing.** `openOnShake` is `false`, or a view controller or `UIWindow` subclass overrides
`motionEnded(_:with:)` without calling `super`.

**The quick action does nothing.** The tap isn't passed to `Bugeye.handleQuickAction`. See
[Launchers](#launchers).

**No freezes, or no abnormal exits, while running from Xcode.** Bugeye ignores freezes while a debugger
is attached (a breakpoint isn't a freeze), and doesn't count a run stopped from Xcode. Launch from the
Home Screen to test them.

**Uncaught exceptions aren't recorded.** A crash reporter installed its handler after the first scene
became active and doesn't call the previous one.

**`addFlagsListener` stops firing.** The returned `FlagsObservation` was released. Keep a reference.

**Settings in a second `install` call are ignored.** Only the first call counts.

**The accent is cyan instead of the app's colour.** The app sets its colour only with SwiftUI's
`.tint`. Set `accent`.

## Instructions for AI assistants

Follow these steps in order. Use only the APIs shown in this guide.

1. **Find the app target and entry point.** Look for `@main`: a SwiftUI `App` struct or a UIKit
   `UIApplicationDelegate`. Note whether the app uses scenes (a `UIWindowSceneDelegate`, or
   `UIApplicationSceneManifest` in Info.plist or build settings).
2. **Check the requirements.** The deployment target must be iOS 16 or later. If it is lower, stop and
   tell the user instead of raising it yourself.
3. **Add the package.** If the app is an Xcode project, tell the user to add
   `https://github.com/bugeye-dev/bugeye` at version `0.1.0` (up to next minor) through
   **File → Add Package Dependencies…** and link **Bugeye** to the app target, unless you can edit the
   project safely. If the code that needs it lives in a local Swift package, add it to that
   `Package.swift` as shown in [Install](#install).
4. **Call `Bugeye.install()`** once at launch, wrapped in `#if DEBUG`: in the `App` struct's `init()`,
   or at the top of `application(_:didFinishLaunchingWithOptions:)`. Add `import Bugeye` to each file
   you touch.
5. **Find the networking.** Search for `URLSession(configuration:`, `URLSessionConfiguration.`,
   Alamofire's `Session(` and any networking client that builds its own session. `URLSession.shared`
   needs nothing.
6. **For each custom session,** call `Bugeye.attach(to: configuration)` on its configuration right
   before the session is created, wrapped in the same `#if DEBUG`. Don't change anything else about the
   configuration or the session.
7. **Add optional hooks only where the code already has the matching thing:**
   - an analytics wrapper: add `Bugeye.logEvent(name, properties: properties)` next to its send call;
   - calls that report caught errors to a crash reporter: add `Bugeye.logError(error, outcome: .reported)`;
   - URL schemes or universal links: add a few `DevLink`s with `Bugeye.setLinks`;
   - `WKWebView`s: use `WebViewTracker` as in [WebView](#webview), passing the existing navigation
     delegate to `track(_:navigationDelegate:)`;
   - shared `UserDefaults` suites: list them in `preferenceSuites`;
   - the app's colour: if the app has no `AccentColor` in its asset catalog and sets its colour only with
     SwiftUI's `.tint(...)`, set `accent` to the app's brand colour, or the tools will be cyan;
   - dark mode: set `appearance` to `.auto` only if the app supports dark mode and you want Bugeye to
     follow it, or `.dark` for a dark-only app. Leave it out for a light-only app;
   - an existing scene delegate: add `Bugeye.handleQuickAction` as in [Launchers](#launchers), in
     front of the app's own handling. If there is no scene delegate, don't add one: set
     `addQuickAction = false` instead and tell the user.

   Don't replace the app's own feature-flag system. Register Bugeye flags only if the user asks.
8. **Don't:**
   - set `allowsAppStoreBuilds = true`;
   - call `install` more than once, or anywhere but launch;
   - replace a web view's `navigationDelegate` after calling `WebViewTracker.track`;
   - remove or change existing `URLProtocol` classes, session delegates or interceptors;
   - add Info.plist keys or entitlements for Bugeye: it needs none.
9. **Build** the app for a Simulator in both Debug and Release, for example
   `xcodebuild -scheme <Scheme> -configuration Release -destination 'generic/platform=iOS Simulator' build`.
   Fix any error before going on.
10. **Tell the user** how to verify, using [Verify it works](#verify-it-works).

Final checklist:

- [ ] The Bugeye package is added at `0.1.0` and linked to the app target
- [ ] `Bugeye.install()` runs once at launch, inside `#if DEBUG` (or the app's own condition)
- [ ] Every custom `URLSessionConfiguration` is attached before its session is created, under the same condition
- [ ] Existing networking code is otherwise untouched
- [ ] Quick actions forwarded, or `addQuickAction = false`
- [ ] `allowsAppStoreBuilds` is not set
- [ ] Debug and Release both build
