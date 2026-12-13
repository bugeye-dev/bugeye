# Bugeye setup: Android

This guide covers everything you need to add Bugeye to an Android app. You can hand it to an AI coding
assistant as is: the last section has step-by-step instructions written for one.

Version in this guide: `0.1.0`. The API may still change before 1.0.

## What you get

Bugeye adds a debug panel inside your app. Everything below works on the device, with no server and no
account.

**Capture**

- **Network.** Every OkHttp call: method, URL, status, timing (including time to headers), request and
  response headers in order, bodies up to 1 MiB (binary too), redirect hops and calls still in flight.
  Search, filter by Failed, Slow or Mocked, copy as cURL, and spot duplicate calls on the Repeats screen (Network menu).
- **Activity.** Analytics events you pass to `Bugeye.logEvent`, with typed properties, what each
  destination received, and the global properties your SDK adds to every event.
- **Crashes and freezes.** Uncaught exceptions (then passed on to your crash reporter), handled errors,
  breadcrumbs, main-thread freezes of 250 ms or more with the main thread's stack, and on Android 11+
  the previous run's ANR, native crash or low-memory kill, recorded on the next launch.
- **WebView history.** Each tracked web view's visits, page loads (started, committed, history,
  finished, opened outside the web view) and `localStorage` writes.
- **Links.** A launcher for the deep links you register, each opened as an `ACTION_VIEW` intent.
- **Preferences.** Every SharedPreferences file of the app, and the Preferences DataStore instances you
  register, live. View, edit, delete and clear values.
- **Connectivity.** The current network, and a test of how the device reaches a host, with failures in
  plain words.
- **Performance.** Live CPU and memory, the app's frame rate, recent freezes and abnormal exits.
- **Launch stats.** Cold, warm and hot starts, and time to full display.

Bugeye does not read Logcat. Use breadcrumbs and handled errors for that trail.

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

- An ongoing notification (Android 13+ needs the notification permission; the panel asks for it).
- A launcher shortcut, "Open Bugeye".
- Shaking the device.
- A floating bubble. Drag it onto the cross to hide it until the app restarts. Touch and hold it to peek
  at the last three failures.
- `Bugeye.open()` from your own code.

**Privacy**

- Secrets are masked by one name-based rule in headers, URLs, JSON bodies, event properties and
  `localStorage`, in the UI, in copies and in exports. Preferences values that look secret stay hidden
  until tapped.
- Secure windows (`FLAG_SECURE`) are never captured in screenshots.
- Bugeye's files live in `noBackupFilesDir/bugeye/`, so they are never backed up.
- Debug builds only, by default. Release builds get a small no-op facade.

## Requirements

| | Minimum |
|---|---|
| `minSdk` | 21 |
| `compileSdk` | 35 |
| Android Gradle Plugin | 8.7 |
| Kotlin | 2.1 |
| JDK for the build | 17 |
| OkHttp, for network capture | 4.12 (5.x works too) |
| Jetpack DataStore, for Preferences DataStore | 1.0 (1.3 works too) |

Jetpack Compose is not required in your app. The runtime brings its own Compose for the panel, in
debug builds only. Java apps can use every API.

## Install

Bugeye is four artifacts on Maven Central, group `io.github.bugeye-dev`:

| Artifact | Configuration | What it is |
|---|---|---|
| `bugeye-api` | `implementation` | The `Bugeye` facade your code calls. Every call is a no-op when the runtime is missing, so it is safe in release. Depends only on `androidx.annotation` and the Kotlin standard library. |
| `bugeye-okhttp` | `implementation` | `BugeyeInterceptor` for OkHttp. Without the runtime it just calls `chain.proceed`. Skip it if the app doesn't use OkHttp. |
| `bugeye-datastore` | `implementation` | `BugeyeDataStore` for Jetpack Preferences DataStore. Without the runtime `register` does nothing. Skip it if the app doesn't use DataStore. |
| `bugeye` | `debugImplementation` | The runtime: the panel, capture, storage. It starts itself in debuggable builds. It must never reach a release build. |

Your code only ever references `bugeye-api`, `bugeye-okhttp` and `bugeye-datastore`, so it compiles
in every variant, and only debug builds get the tools.

Make sure `mavenCentral()` is in your repositories (it is in every new Android project).

### Version catalog

`gradle/libs.versions.toml`:

```toml
[versions]
bugeye = "0.1.0"

[libraries]
bugeye-api = { module = "io.github.bugeye-dev:bugeye-api", version.ref = "bugeye" }
bugeye-okhttp = { module = "io.github.bugeye-dev:bugeye-okhttp", version.ref = "bugeye" }
bugeye-datastore = { module = "io.github.bugeye-dev:bugeye-datastore", version.ref = "bugeye" }
bugeye-runtime = { module = "io.github.bugeye-dev:bugeye", version.ref = "bugeye" }
```

`app/build.gradle.kts`:

```kotlin
dependencies {
    implementation(libs.bugeye.api)
    implementation(libs.bugeye.okhttp)
    debugImplementation(libs.bugeye.runtime)
}
```

### Plain `build.gradle.kts`

```kotlin
dependencies {
    implementation("io.github.bugeye-dev:bugeye-api:0.1.0")
    implementation("io.github.bugeye-dev:bugeye-okhttp:0.1.0")
    debugImplementation("io.github.bugeye-dev:bugeye:0.1.0")
}
```

Groovy `build.gradle`:

```groovy
dependencies {
    implementation "io.github.bugeye-dev:bugeye-api:0.1.0"
    implementation "io.github.bugeye-dev:bugeye-okhttp:0.1.0"
    debugImplementation "io.github.bugeye-dev:bugeye:0.1.0"
}
```

`debugImplementation` covers the `debug` build type of every flavor. For another build type, see
[QA builds](#qa-builds) below.

## Start Bugeye

There is no start call. The runtime starts itself through `androidx.startup` when the process starts,
in the app's main process, and only when the build is debuggable. Adding the dependencies is enough to
get the panel with default settings.

To change settings, call `Bugeye.configure` in `Application.onCreate`. The runtime applies the config
right after `onCreate` returns, so the first start already uses it.

```kotlin
import android.app.Application
import dev.bugeye.Bugeye
import dev.bugeye.startup.LaunchTimer

class App : Application() {
    override fun onCreate() {
        LaunchTimer.install(this, MainActivity::class.java) // first line: times cold, warm and hot starts
        super.onCreate()

        Bugeye.configure {
            badgeText("QA")
        }
    }
}
```

If the app has no `Application` subclass, create one and register it with
`<application android:name=".App" ...>` in `AndroidManifest.xml`. Without one, Bugeye still runs with
the defaults.

`MainActivity` stands for your launcher activity. `LaunchTimer` lives in `bugeye-api`, so it is safe in
release.

### Config options

Every option is optional.

| Builder call | Default | What it does |
|---|---|---|
| `accent(Int?)` | `null` | Accent colour as an ARGB int. `null` follows the theme's `colorPrimary`, then cyan `#22D3EE`. Compose-only apps should set it. |
| `badgeText(String?)` | `null` | Short text added to the notification title, such as `"QA"` or a flavor name. |
| `captureUncaughtExceptions(Boolean)` | `true` | Records uncaught exceptions, then passes them to the previous handler. |
| `showNotification(Boolean)` | `true` | Ongoing notification that opens the panel. Needs `POST_NOTIFICATIONS` on Android 13+. |
| `addAppShortcut(Boolean)` | `true` | Dynamic launcher shortcut. Skipped when the app already uses every shortcut slot. |
| `openOnShake(Boolean)` | `true` | Shaking the device opens the panel while the app is in the foreground. |
| `showBubble(Boolean)` | `true` | Draggable floating bubble on every activity. |
| `probeHosts(List<String>)` | empty | Hosts the Connectivity screen offers. Empty means it asks for one. |
| `aiBridge(Boolean)` | `false` | Starts with the [AI bridge](#ai-bridge) on, until someone switches it in Bugeye Settings. |
| `appearance(BugeyeAppearance)` | `Light` | Light or dark. `Auto` follows the app's resolved night mode: set it only if the app supports dark mode, since a light-only Compose app usually still reports the system's. `Dark` suits a dark-only app. The sun/moon button on Bugeye's home overrides it until set back to Auto. |

All options at once:

```kotlin
Bugeye.configure {
    accent(0xFF6750A4.toInt())
    badgeText("Staging")
    captureUncaughtExceptions(true)
    showNotification(true)
    addAppShortcut(true)
    openOnShake(true)
    showBubble(true)
    probeHosts(listOf("api.example.com"))
    appearance(BugeyeAppearance.Light)
    aiBridge(false)
}
```

Each `configure` call replaces the whole config: options you leave out go back to their defaults. Call
it once, with everything.

Java:

```java
Bugeye.configure(new BugeyeConfig.Builder()
        .accent(0xFF6750A4)
        .badgeText("Staging")
        .build());
```

## Connect your networking

Bugeye captures and mocks calls made through OkHttp. Add `BugeyeInterceptor` to each `OkHttpClient` the
app uses, as the **last application interceptor**:

```kotlin
import dev.bugeye.okhttp.BugeyeInterceptor
import okhttp3.OkHttpClient

val client = OkHttpClient.Builder()
    .addInterceptor(authInterceptor)        // your existing interceptors stay, in their order
    .addInterceptor(BugeyeInterceptor())    // last addInterceptor call
    .addNetworkInterceptor(cacheInterceptor) // network interceptors are unchanged
    .build()
```

Why last:

- It records the request as it goes out, with the headers your other interceptors added (auth,
  user agent). Mock rules can match on those headers.
- A mocked response travels back through your other interceptors, so your 401 handling or logging
  reacts to it like a real one.
- Use `addInterceptor`, not `addNetworkInterceptor`. A mocked call never reaches the network, so
  network interceptors don't run for it.
- If an earlier interceptor retries, each attempt shows as its own call.

**Retrofit.** Pass the same client:

```kotlin
val retrofit = Retrofit.Builder()
    .baseUrl("https://api.example.com/")
    .client(client)
    .addConverterFactory(converterFactory)
    .build()
```

**Ktor on the OkHttp engine:**

```kotlin
val httpClient = HttpClient(OkHttp) {
    engine {
        addInterceptor(BugeyeInterceptor())
    }
}
```

Or hand Ktor the client you already built: `engine { preconfigured = client }`.

**Hilt or Koin.** Add the interceptor where the `OkHttpClient` is provided:

```kotlin
@Provides
@Singleton
fun okHttpClient(auth: AuthInterceptor): OkHttpClient = OkHttpClient.Builder()
    .addInterceptor(auth)
    .addInterceptor(BugeyeInterceptor())
    .build()
```

**Several clients.** Add the interceptor to each client you want to see, such as a separate client for
images or uploads. A client made with `client.newBuilder()` already has it: adding it again records
every call twice.

**Other stacks.** `HttpURLConnection`, Cronet, Volley without OkHttp and Ktor's CIO or Android
engines are not captured.

## Optional hooks

Everything here is in `bugeye-api` and safe in release.

### Logs and breadcrumbs

Bugeye does not read Logcat. Leave breadcrumbs for the steps that lead up to a crash, and log the
errors you catch:

```kotlin
import dev.bugeye.Bugeye
import dev.bugeye.crashes.ErrorOutcome

Bugeye.leaveBreadcrumb("opened cart")

try {
    loadCart()
} catch (e: IOException) {
    Bugeye.logError(e, ErrorOutcome.SUPPRESSED, "Cart failed to load")
}
```

`ErrorOutcome.REPORTED` (the default) means the app also reported it, for example to a crash
reporter; `SUPPRESSED` means it was swallowed. Don't pass uncaught exceptions: those are recorded for
you.

If the app uses Timber, a small tree forwards warnings and errors:

```kotlin
class BugeyeTree : Timber.Tree() {
    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        if (priority < Log.WARN) return
        if (t != null) Bugeye.logError(t, ErrorOutcome.SUPPRESSED, message) else Bugeye.leaveBreadcrumb(message)
    }
}
```

### Analytics events

Call `logEvent` wherever the app sends an event, usually in its analytics wrapper:

```kotlin
import dev.bugeye.events.EventDelivery

Bugeye.logEvent(
    name = "purchase",
    properties = mapOf("amount" to 19.99, "items" to listOf("a", "b")),
    category = "commerce",
    deliveries = listOf(
        EventDelivery("Analytics"),
        EventDelivery("Warehouse", EventDelivery.Status.SENT_WITH_CHANGES, droppedKeys = listOf("items")),
    ),
)

Bugeye.setGlobalProperties(mapOf("app_version" to BuildConfig.VERSION_NAME))
```

Properties keep their JSON types and nest four levels deep. `source` (default `"app"`) names the SDK
that sent the event. `deliveries` says what each destination received. `setGlobalProperties` replaces
the previous set each time.

### Deep links

```kotlin
import dev.bugeye.links.DevLink

Bugeye.setLinks(
    listOf(
        DevLink("Cart", "myapp://cart"),
        DevLink("Product 42", "https://example.com/p/42"),
    ),
)
```

Each link opens as an `ACTION_VIEW` intent. Call it again to replace the list.

### Feature flags

```kotlin
import dev.bugeye.flags.Flag

Bugeye.registerFlags(
    Flag("new_checkout", "New checkout", summary = "Try the new flow.", defaultEnabled = false),
)

if (Bugeye.isEnabled("new_checkout")) showNewCheckout()

val listener = Bugeye.addFlagsListener { enabledKeys -> refresh("new_checkout" in enabledKeys) }
listener.close() // to stop listening
```

- Never change a flag's `key` once shipped: choices are saved by key.
- `isEnabled` works from any thread. Right after launch it can block for up to a second while saved
  choices load.
- The listener runs on the main thread after each toggle, with every enabled key.
- `Bugeye.setFlag(key, enabled)` flips a flag from code.
- In release, `isEnabled` returns the flag's `defaultEnabled`.

### WebView

```kotlin
import dev.bugeye.webview.WebViewTracker
import dev.bugeye.webview.recordLocalStorageWrite
import dev.bugeye.webview.setLocalStorageTracked

webView.webViewClient = WebViewTracker.client(existingClient) // or WebViewTracker.client()
WebViewTracker.trackLoad(title = "Checkout", requestedUrl = url, loadedUrl = url, webView = webView)
webView.loadUrl(url)

webView.setLocalStorageTracked(json = """{"theme":"dark"}""", key = "settings")

// Your app already writes localStorage itself? Keep that code and report each write.
webView.evaluateJavascript("localStorage.setItem('token', 'abc')", null)
webView.recordLocalStorageWrite(key = "token", value = "abc")
```

- `client(delegate)` records navigation and forwards every callback to your own `WebViewClient`. Set it
  once; assigning another `webViewClient` later stops tracking.
- `trackLoad` opens a visit before `loadUrl`. It also takes `authToken`, `payload` and `attributes`;
  the token is never exported.
- `setLocalStorageTracked` writes to `localStorage` and records the write. It writes in release too.
  `clearLocalStorageTracked()` clears it.
- `recordLocalStorageWrite(key, value)` only records a write your own code made and runs no script. JSON
  shows formatted, anything else as text. It does nothing in release.

### Preferences

Nothing to add for SharedPreferences: every file shows up on the Preferences screen.

**Preferences DataStore.** Bugeye can't open a DataStore file itself: a second instance on the same file
fails, and writing behind the app's back would leave its in-memory copy stale. So hand Bugeye each
`DataStore<Preferences>` the app creates. Add the artifact:

```kotlin
implementation("io.github.bugeye-dev:bugeye-datastore:0.1.0")
```

Then register each instance once, for example in `Application.onCreate`:

```kotlin
import dev.bugeye.datastore.BugeyeDataStore

val Context.settings: DataStore<Preferences> by preferencesDataStore(name = "settings")

BugeyeDataStore.register(name = "settings", dataStore = settings)
```

- It shows in its own section, labelled "DataStore · settings", and updates as the app writes.
- Bugeye reads `data` and writes through `edit`, so the app sees every change at once.
- Boolean, Int, Long, Float, Double, String and String set values can be edited. Byte arrays are
  read-only. Delete and Clear all work on every key.
- Registering a name again replaces the earlier store.
- Without the runtime, as in release builds, `register` does nothing and keeps no reference.
- Proto DataStore is not supported.

**EncryptedSharedPreferences.** Its file holds encrypted keys and values, so Bugeye folds it into one
"Encrypted · N keys" row that says to register it. Hand Bugeye the instance and it reads and edits the
decrypted values:

```kotlin
import dev.bugeye.Bugeye

Bugeye.registerSharedPreferences(name = "secure_prefs", prefs = securePrefs)
```

- Pass the file name as `name` to hide the raw encrypted entries. Another name shows both.
- It shows as "SharedPreferences · secure_prefs" and updates as the app writes.
- Without the runtime, `registerSharedPreferences` does nothing and keeps no reference.

### Crashes and freezes

Uncaught exceptions, freezes and abnormal exits are recorded with no code. Bugeye installs its handler
at process start, so a crash reporter that starts later wraps it, and both see the crash. Where the app
reports a caught error to its crash reporter, log it too:

```kotlin
Bugeye.logError(e, ErrorOutcome.REPORTED)
```

To turn off uncaught-exception capture, set `captureUncaughtExceptions(false)`.

### Launch stats

`LaunchTimer.install` (see [Start Bugeye](#start-bugeye)) times cold, warm and hot starts. Mark when
the first screen has its content:

```kotlin
Bugeye.markFullyDrawn(activity)
```

It also calls `reportFullyDrawn()` for Play Console, but only in debug builds. In release it does
nothing, so call `activity.reportFullyDrawn()` yourself there if you rely on it.

### Masking

There is nothing to configure. A name is secret when, split into words, it contains `token`,
`password`, `secret`, `apikey`, `auth`, `session`, `cookie`, `credential` or `signature`, or a word
is exactly `otp`, `pin`, `cvv`, `pwd`, `ssn`, `sid` or `jwt`. Matching values are shown as `••••`
until tapped, and masked in copies and exports. Exports can include secrets only when the tester
says so.

### Launchers

Each launcher has a config toggle (see [Config options](#config-options)). To open or close the panel
from code, such as a hidden button in a debug menu:

```kotlin
Bugeye.open(context)
Bugeye.close()
```

### Accent and theme

The panel follows the app's light or dark mode. Its accent follows your
theme's `colorPrimary`. Greys and colours that look like a status fall back to cyan, and dark colours
are lifted until readable. A Compose-only app has no `colorPrimary` to read, so set the accent:

```kotlin
Bugeye.configure { accent(0xFF6750A4.toInt()) }
```

### Your own tools

Add the app's own tools to Bugeye's Home, under **Your tools**, grouped by `section`
([spec](../../spec/custom-tools.md)). Register them once, from `Application.onCreate`:

```kotlin
import dev.bugeye.tools.FormResult

Bugeye.registerInfo("user-id", "User ID", section = "Account") { session.userId }
Bugeye.registerInfo("push-token", "Push token", section = "Account", secret = true) { push.token }
Bugeye.registerAction("log-out", "Log out", section = "Account", confirm = "Signs you out.", destructive = true) {
    session.logOut()
    "Signed out" // shown under the row; return null for no message
}
Bugeye.registerChoice(
    "env", "Environment", listOf("Prod", "Staging"),
    note = "Takes effect on the next launch.",
    current = { settings.env },
) { option -> settings.env = option }

Bugeye.registerForm("reschedule", "Reschedule order", section = "Orders") {
    text("order", "Order ID", required = true)
    dateTime("when", "New time") // "2026-12-08T14:30:00+05:30"
    onSubmit { values -> FormResult.success("Moved ${values["order"]}") }
}
// A "Reschedule this order" button on matching calls in Network, which opens the form filled in
Bugeye.registerCallAction(
    "reschedule-call", "Reschedule this order", form = "reschedule",
    matches = { call -> call.url.contains("/orders/") },
) { call -> mapOf("order" to call.url.substringAfterLast('/')) }

// Exported as app-data.json when a session is shared
Bugeye.registerSessionData("cart", "Cart") { cart.toJson() }

Bugeye.unregisterTool("log-out")
```

- Ids are lowercase letters, digits, `.`, `_` and `-`. Registering an id again replaces that row in place.
- Callbacks run off the main thread, except `registerChoice`'s selection. Bugeye catches anything they
  throw, and stops waiting for values after 2 s.
- Secret info shows masked to its last 4 characters, and an export holds only the mask.
- In release builds every call returns at once and keeps nothing, so no `if (BuildConfig.DEBUG)` is needed.

Each section is a box on Home. Give it an icon, or it shows the first letter of its title:

```kotlin
Bugeye.registerSection("Account", icon = BugeyeIcon.Person)
Bugeye.registerSection("Orders", icon = BugeyeIcon.Cart)
```

Type `BugeyeIcon.` to list them, or see [all 24](../assets/section-icons-android.png).

A whole Compose screen is experimental and lives in the `bugeye` artifact, which release builds
don't have. Register it from code in `src/debug`, with a no-op function of the same name in
`src/release`:

```kotlin
@OptIn(ExperimentalBugeyeApi::class)
fun registerDebugScreens() {
    BugeyeScreens.register("palette", "Colour palette", section = "Design") { scope ->
        MyTheme { Palette(onDone = scope::close) }
    }
}
```

Bugeye draws the top bar with the title and Back. The content keeps the app's theme, and if it throws,
Bugeye shows an error in its place.

## AI bridge

A local server inside the app, so an AI agent on your computer can read the running app and make a few
safe changes. It is off by default and never runs where Bugeye itself does not (release builds, unless you
allowed them). The protocol is in [`spec/bridge.md`](../../spec/bridge.md).

1. In Bugeye, tap the gear on Home and switch on **AI bridge**. Settings shows the address, the `adb forward`
   line to copy, and a token with **Copy token** and **Regenerate**.
2. The app listens on `127.0.0.1` only, on the first free port from 47831 to 47840. Forward it with
   `adb forward tcp:47831 tcp:47831` (use the port Settings shows).
3. Send the token with every request: `curl -H "Authorization: Bearer $TOKEN" localhost:47831/v1/info`.
   Add `X-Bugeye-Client: <name>` to say who you are; it is shown on the device.

What an agent can do:

- **Read**, with the token alone: calls (`/v1/network`), events, crashes, flags, mock rules and the
  masked session bundle (`/v1/session`). While an agent is calling, Bugeye shows **AI connected**.
- **Write**, after you tap **Allow** on the prompt that the first write opens: switch a flag, and add,
  turn on or off, or delete a mock rule. Nothing else. Approval ends after an hour, when the bridge is
  switched off, when the token is regenerated, and when the app restarts.
- Every write is listed under Settings, **AI changes**, and **Revert all** puts flags and rules back, even
  with the bridge switched off. The list keeps 1000 changes; only ones already reverted are dropped to make room, and when all
  1000 can still be undone writes get `429 audit_full` until you Revert all. Rules an agent adds are marked `source: "bridge"`; they match on masked values only, so
  a rule cannot test for a secret.
- `GET /v1/hello?nonce=<hex>` needs no token and answers with an HMAC of the nonce, so a client can check it
  reached a bridge that holds its token. Requests whose `Host` is not loopback, an IP address or `*.local`
  are refused.

Everything is masked the way a masked export is, and there is no option to include secrets. Bodies and
event values come from the network, so treat them as untrusted input: results carry `"untrusted": true`.
Requests with an `Origin` header are refused, so a web page cannot use it, and at most five clients can be
connected at once. To start with it on in a debug build, call `aiBridge(true)` in `Bugeye.configure`.

## Keep it out of production

The setup above already does this:

- The runtime, `bugeye`, is added with `debugImplementation`, so release builds don't contain it.
- It only starts in a debuggable build, even if it does reach another build.

What ships in a release build:

- `bugeye-api`: the `Bugeye` facade and its small model classes, `LaunchTimer`, `WebViewTracker` and
  the `localStorage` helpers. Every call that feeds the tools returns at once. `isEnabled` returns the
  registered default. `LaunchTimer` measures but reports nothing.
- `bugeye-okhttp`: `BugeyeInterceptor`, which calls `chain.proceed(request)` and nothing else. Mock
  rules never apply.
- `bugeye-datastore`: `BugeyeDataStore.register`, which returns at once.
- Nothing else: no activity, provider, permission, Compose, files or background work.

You don't need `if (BuildConfig.DEBUG)` around Bugeye calls.

Check it:

```sh
./gradlew :app:dependencies --configuration releaseRuntimeClasspath | grep bugeye-dev
```

This should list `bugeye-api`, `bugeye-okhttp` and `bugeye-datastore` only, never `io.github.bugeye-dev:bugeye:`.

### QA builds

To ship the tools in a non-debuggable internal build, such as a `qa` build type:

1. Add the runtime to that variant only: `"qaImplementation"("io.github.bugeye-dev:bugeye:0.1.0")`.
2. Allow it in that variant's manifest only, `src/qa/AndroidManifest.xml`:

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application>
        <meta-data android:name="dev.bugeye.allowInReleaseBuilds" android:value="true" />
    </application>
</manifest>
```

Never put this meta-data in `src/main`: that ships the tools to production.

### Turning it off in a debug build

Remove Bugeye's initializer in that variant's manifest, for example `src/debug/AndroidManifest.xml`.
The `<manifest>` element needs `xmlns:tools="http://schemas.android.com/tools"`.

```xml
<provider
    android:name="androidx.startup.InitializationProvider"
    android:authorities="${applicationId}.androidx-startup"
    tools:node="merge">
    <meta-data
        android:name="dev.bugeye.runtime.launcher.BugeyeStartup"
        tools:node="remove" />
</provider>
```

## Verify it works

About two minutes, on a debug build:

1. Run the app. `adb logcat -d -s Bugeye` shows `attached`.
2. The bubble appears at the screen edge. Tap it, or shake the device, to open the panel.
3. Do something in the app that makes a network call. It appears under **Network** with its status,
   headers and body.
4. Open the call and tap **Mock this call**. Set the status to `500`, save, and repeat the action. The
   app gets a 500 and the call shows the rule that answered it. Turn the rule off afterwards.
5. Build release and run the dependency check from [Keep it out of production](#keep-it-out-of-production).

## Troubleshooting

**Nothing appears.**
- `adb logcat -d -s Bugeye` shows `Not started: the app is not debuggable`: the build isn't debuggable.
  Use a debug build or see [QA builds](#qa-builds).
- No `attached` line at all: check the runtime is in this variant's dependencies
  (`debugImplementation`), and that the app's manifest doesn't remove
  `androidx.startup.InitializationProvider` as a whole. Remove only the initializers you don't want.
- Bugeye runs only in the main process. Code in a `:service` process can call the facade, but nothing
  is recorded there.

**A call is missing from Network.**
- It went through a client without `BugeyeInterceptor`, such as an image loader's own client.
- It didn't go through OkHttp.

**Headers are missing, or a header condition in a mock rule never matches.** The interceptor sits
before the interceptor that adds them. Move it to the last `addInterceptor` call.

**Every call appears twice.** The interceptor was added twice, usually to a base client and again to a
`newBuilder()` copy.

**A redirect hop's body says "dropped by OkHttp".** OkHttp discards it before any interceptor sees it.
On OkHttp older than 5.4, a redirect chain that ends in a network error shows only the original request,
failed; 5.4 and later keep the hops.

**A body says it is too large.** Bodies over 1 MiB are not stored.

**No notification on Android 13+.** Grant the notification permission from the card on Bugeye's home
screen.

**No launcher shortcut.** The app already uses every dynamic shortcut slot, so Bugeye skips it.

**The bubble is gone.** It was dragged onto the cross, which hides it until the app restarts, or
`showBubble` is `false`.

**Uncaught crashes aren't recorded.** Another crash handler doesn't call the previous handler, or
`captureUncaughtExceptions` is `false`.

**The accent is cyan instead of the app's colour.** The theme has no usable `colorPrimary`, which is
common in Compose-only apps. Set `accent`.

**A debug build fails to compile after adding Bugeye.**
- `requires ... compileSdk 35 or later`: raise `compileSdk` to 35.
- The runtime brings Compose 1.9, Activity 1.10, Lifecycle 2.9 and Coroutines 1.11. Gradle picks the
  newest version, so debug builds may resolve newer AndroidX libraries than release. Compare with
  `./gradlew :app:dependencies --configuration debugRuntimeClasspath`.

**`Could not find io.github.bugeye-dev:...`.** Add `mavenCentral()` to the repositories in
`settings.gradle.kts`.

## Instructions for AI assistants

Follow these steps in order. Use only the APIs shown in this guide.

1. **Find the app module.** It applies `com.android.application`. Note whether the project has
   `gradle/libs.versions.toml`, and whether build files are Kotlin (`.kts`) or Groovy.
2. **Check the requirements.** `minSdk` ≥ 21 and `compileSdk` ≥ 35. If `compileSdk` is lower, stop
   and tell the user instead of raising it yourself.
3. **Add the dependencies** to the app module, following [Install](#install): `bugeye-api` and
   `bugeye-okhttp` with `implementation`, `bugeye` with `debugImplementation`. Use the version catalog
   if the project has one. Skip `bugeye-okhttp` if the app doesn't use OkHttp. Add `bugeye-datastore`
   with `implementation` only if the app uses Preferences DataStore.
4. **Find the networking.** Search for `OkHttpClient.Builder()`, `Retrofit.Builder()`,
   `HttpClient(OkHttp)` and libraries that take an `OkHttpClient` (Apollo, Coil, Glide). Check DI
   modules (Hilt `@Provides`, Koin `single { }`) where clients are usually built.
5. **Add `BugeyeInterceptor()`** to every `OkHttpClient.Builder` that builds a client the app uses, as
   the last `addInterceptor` call. Don't add it to a client made with `newBuilder()` from one that
   already has it. Don't remove, reorder or change existing interceptors. Don't use
   `addNetworkInterceptor` for Bugeye.
6. **Find the entry point.** Read `android:name` on `<application>` in the app's
   `AndroidManifest.xml`. If there is no `Application` subclass, create one and register it.
7. **In `Application.onCreate`:** call `LaunchTimer.install(this, <LauncherActivity>::class.java)` as
   the first line, before `super.onCreate()`. The launcher activity is the one with the `MAIN` and
   `LAUNCHER` intent filter. Add one `Bugeye.configure { }` only if the user asked for settings, or the
   app's UI is Compose-only (then set `accent` to the app's primary colour). Set `appearance` to
   `BugeyeAppearance.Auto` only if the app supports dark mode (night resources or a dark `MaterialTheme`)
   and you want Bugeye to follow it; set `Dark` for a dark-only app. Leave it out for a light-only app.
8. **Add optional hooks only where the code already has the matching thing:**
   - an analytics wrapper: add `Bugeye.logEvent(name, properties)` next to its send call;
   - calls that report caught errors to a crash reporter: add `Bugeye.logError(e, ErrorOutcome.REPORTED)`;
   - deep-link intent filters in the manifest: add a few `DevLink`s with `Bugeye.setLinks`;
   - WebViews: wrap the existing client with `WebViewTracker.client(existingClient)`; if the app writes
     `localStorage` itself, keep that code and call `recordLocalStorageWrite(key, value)` after each write;
   - Preferences DataStore (`preferencesDataStore(` or `PreferenceDataStoreFactory.create(`): register
     each instance once with `BugeyeDataStore.register(name, dataStore)`, using its file name. Skip
     Proto DataStore;
   - `EncryptedSharedPreferences` (`EncryptedSharedPreferences.create(`): if the app uses it, register
     each instance with `Bugeye.registerSharedPreferences(fileName, prefs)`, using the file name.

   Don't replace the app's own feature-flag system. Register Bugeye flags only if the user asks.
9. **Don't:**
   - add `io.github.bugeye-dev:bugeye` with `implementation`, `releaseImplementation` or `api`;
   - add the `dev.bugeye.allowInReleaseBuilds` meta-data to `src/main`;
   - look for or add a start call: there is none;
   - wrap Bugeye calls in `BuildConfig.DEBUG` checks: they are safe in release;
   - add Bugeye's permissions, activities or providers to the manifest: the runtime merges its own.
10. **Build both variants:** `./gradlew :app:assembleDebug :app:assembleRelease`, with the real module
    and variant names. Fix any error before going on.
11. **Check release:** `./gradlew :app:dependencies --configuration releaseRuntimeClasspath | grep bugeye-dev`
    lists only `bugeye-api`, `bugeye-okhttp` and `bugeye-datastore`.
12. **Tell the user** how to verify on a device, using [Verify it works](#verify-it-works).

Final checklist:

- [ ] `bugeye-api` and `bugeye-okhttp` with `implementation`; `bugeye` with `debugImplementation`
- [ ] `BugeyeInterceptor()` is the last application interceptor on every OkHttp client the app uses, once each
- [ ] Each Preferences DataStore registered once with `BugeyeDataStore.register`, if the app has any
- [ ] Existing interceptors untouched
- [ ] `LaunchTimer.install` first in `Application.onCreate`, and the `Application` registered in the manifest
- [ ] At most one `Bugeye.configure` call
- [ ] Debug and release both build
- [ ] The release runtime classpath has no `io.github.bugeye-dev:bugeye:`
