# Changelog

All notable changes to this project are documented here.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project follows [Semantic Versioning](https://semver.org/). Before 1.0, a minor release may include breaking changes. Both platforms share one version.

## [Unreleased]

### Added

- Android: **Edit layout** in Home's menu. Drag boxes into a new order, hide the ones you don't use and restore them from a Hidden tray. Screen readers get Move up, Move down and Hide actions instead of dragging. The choice is saved in `home-layout.json` (`spec/README.md`, Home layout).
- Android: AI bridge (`spec/bridge.md`). A local server on `127.0.0.1` (first free port from 47831 to 47840) lets an AI agent read calls, events, crashes, flags, mock rules and a masked session bundle, and, after an on-device **Allow**, switch flags and add, enable, disable or delete mock rules. Off by default; switch it on under Settings (gear on Home), or start with it on through `BugeyeConfig.aiBridge(true)`. Settings has the token with Copy and Regenerate, the changes the agent made and **Revert all**; Home shows **AI connected** while an agent is calling. Mock rules gain an optional `source` field, set to `bridge` for rules added this way.
- Android: `BugeyeConfig.aiBridge` and `Builder.aiBridge(Boolean)`, default `false`.
- MCP server (`mcp/`, Go, stdio): `bugeye-mcp` lets an AI agent read network calls, events, crashes, flags and mock rules through the AI bridge (`spec/bridge.md`), and switch a flag or add and remove a mock rule once the user approves on the device. Finds Android through `adb forward`, iOS Simulators on loopback and iOS devices through Bonjour. It ships together with the Android and iOS bridge.
- iOS: Home's ... menu has **Edit layout**. Drag boxes to reorder them, hide them into a Hidden tray and bring them back; Done saves to `home-layout.json` and Reset goes back to the default order. It covers the tiles, More tools and the Your tools boxes. VoiceOver gets Move up, Move down, Hide and Restore actions.
- iOS: the AI bridge (`spec/bridge.md`), a local server that lets an AI agent read the running app and make a few safe changes. It is off by default, refused wherever Bugeye is refused, and switched on under the new Settings screen (the gear on Home). The agent reads network calls, events, crashes, flags, mock rules and the masked session bundle with a bearer token, and can switch flags and add, turn on or off, or delete mock rules once the tester taps Allow. Settings shows the token (Copy, Regenerate) and **AI changes** with **Revert all**, and Home shows an "AI connected" chip. On a device the bridge is read-only and Wi-Fi only, and needs `NSLocalNetworkUsageDescription` and `NSBonjourServices` (`_bugeye._tcp`) in the host app's Info.plist, see the iOS setup guide.
- iOS: `BugeyeConfig.aiBridge` starts the bridge at launch until the tester changes the switch. Default `false`.
- iOS: mock rules can carry an optional `source` string; rules an agent adds are marked `"bridge"`.

## [0.1.0] - 2026-12-11

First release outside the alpha series. It contains everything in 0.1.0-alpha01 to 0.1.0-alpha06 below; no code changes since alpha06.

## [0.1.0-alpha06] - 2026-12-09

### Added

- Android and iOS: `Bugeye.registerSection(title, icon)` gives a **Your tools** section one of 24 `BugeyeIcon`s, drawn with Material Symbols on Android and SF Symbols on iOS (`spec/custom-tools.md`).

### Changed

- Android and iOS: Home shows **Your tools** as boxes, three across, like More tools. A section without an icon shows its first letter, and screen readers still hear its tool count.

## [0.1.0-alpha05] - 2026-12-08

### Added

- Android: custom tools (`spec/custom-tools.md`). `Bugeye.registerInfo`, `registerAction`, `registerChoice`, `registerForm`, `registerCallAction` and `registerSessionData` add the app's own tools, and `unregisterTool(id)` removes one. Like the rest of `bugeye-api`, they do nothing in release builds.
- Android: Home shows a **Your tools** group, one row per section, between the main tiles and More tools. A section page lists its info values with Copy (secrets masked to their last 4 characters), actions with an optional confirm, a spinner, "Still running…" after 30 s and a result line, and choices with a picker and a note.
- Android: custom forms with text, number, choice, toggle, date and date-time fields, validation and a result card that pretty-prints a JSON body. A call action adds a button to Network call detail that opens its form filled from the call.
- Android: session bundles carry `app-data.json` with the app's info values, choices and session data, read at export time within 2 s each. Secret info is always masked, sensitive names and data bodies are masked in masked exports, and data over 256 KiB is left out.
- Android: experimental `BugeyeScreens.register(id, title, section)` adds the app's own Compose screen under Bugeye's top bar, opt-in with `@OptIn(ExperimentalBugeyeApi::class)`. A section that is a single screen opens it straight from Home, and a screen that throws shows an error in its place instead of crashing the app.
- Session viewer: an **App data** tab shows a bundle's `app-data.json`, with info and choices by section and each data entry in the body viewer. The tab is hidden when the file is absent.
- iOS: your own tools inside Bugeye. `Bugeye.registerInfo`, `registerAction` and `registerChoice` add values (with Copy; secrets show only their last 4 characters), buttons with an optional confirm, and pickers. They're grouped by section under **Your tools** on Home, and `unregisterTool` removes one. App code runs off the main thread with the spec's time limits, and an error it throws shows on its row instead of reaching the app.
- iOS: `Bugeye.registerForm` adds a form with text, number, choice, toggle, date and date-time fields. Required fields and numbers are checked before `submit` runs, and its result shows under the form with any body in the body viewer. `registerCallAction` adds a button next to Mock this call on Network call detail; it opens the form filled in from that call.
- iOS: shared sessions include `app-data.json` with every info value, choice and `registerSessionData` body, read when you share. Secret values are never read and show as `••••`; sensitive names and bodies are masked unless you include secrets.
- iOS: experimental `Bugeye.registerScreen` shows your own SwiftUI screen under Bugeye's top bar, keeping your app's tint. Its scope can go back or show a short message, and a section that is a single screen opens it straight from Home. Register screens inside `#if DEBUG`.

### Fixed

- iOS: JSON pasted into the mock body editor keeps straight quotes. With the keyboard's Smart Punctuation on, they could turn curly and break the body.
- Android: the Preferences screen folds a file that holds only ciphertext (an SDK's own encryption, no Tink keysets) into one "Encrypted · N keys" row, with the file name in the middle-truncated header, instead of listing hundreds of base64 rows. Registered files are never folded.
- iOS: the session manifest writes the locale as BCP 47 (`en-IN`), like Android, instead of `en_IN`. The spec now requires it.
- HAR export: `response.statusText` is the reason phrase as received, else the standard phrase for the status, on both platforms. iOS used to leave it empty and Android did when the server sent none.

## [0.1.0-alpha04] - 2026-12-08

### Added

- Android: `Bugeye.registerSharedPreferences(name, prefs)` shows an `EncryptedSharedPreferences` instance decrypted, live and editable on the Preferences screen. Unregistered encrypted files fold into one "Encrypted · N keys" row instead of listing their encoded keys.
- An `appearance` setting on both platforms: `Light` (the default), `Dark` or `Auto`. Auto follows the app's mode; on iOS it honours the app's window style override and `UIUserInterfaceStyle` in Info.plist, not only the system setting.
- A sun/moon button at the top right of Bugeye's home: tap to switch between light and dark, long-press for Auto, Light or Dark. The choice is saved on the device in Bugeye's own storage.

### Changed

- Mock this call on both platforms fills in the whole call: its real status, every response header (except length, encoding and connection ones), and the full body, as base64 when binary. A failed call becomes a Fail action with the matching error. A body cut by the capture limit says so in the editor.
- Bugeye opens light by default on both platforms, so it no longer turns dark over a light-only app when the phone is in dark mode. Set `appearance` to Auto to follow the app's mode as before, or pick dark with the new toggle.
- Dark is true black on both platforms: a `#000000` background, with cards and wells a step up (`#121214`, `#1C1C1F`) and hairline borders. Accent, status and syntax colours are unchanged.
- Home opens with the app's own launcher icon, its name, version (build) and package or bundle id, and a strip with the build type, device and system. Apps without an icon keep the initial.
- Share session is Home's primary action: a full-width button pinned at the bottom on both platforms. It replaces the Share session tile on Android and the share icon in the top bar on iOS.
- Android: the floating bubble reads its saved position off the main thread, so showing it no longer waits on the disk or trips StrictMode.
- iOS: an event or global property that contains itself, such as an `NSMutableArray` added to itself, no longer crashes the app. The repeat, and anything nested past 64 levels, is recorded as `<nested too deep>`.
- iOS: a web view whose navigation delegate is freed before the web view no longer crashes on the next delegate call, such as a failed load, an auth challenge or a content process crash. Each question then gets WebKit's default answer.
- iOS: a request body sent as a stream is read only when its Content-Length is 1 MiB or less, and is then sent whole even when its bytes arrive slowly. A larger or unsized stream goes out untouched and shows "Not captured: streamed body", instead of being read into memory.
- iOS: upload tasks are left to URLSession, so their progress callbacks, auth retries and redirects work as without Bugeye. They no longer show in the network list.
- iOS: captured and mocked responses reach your session on its loading thread, in order, and never after the request is cancelled.
- iOS: when your session's delegate takes more than 100 ms to decide on a redirect, it no longer also gets the 3xx as the final response. Bugeye now waits up to a second, so a refused redirect arrives up to a second later.
- iOS: while your session decides on a redirect, at most 1 MiB of the 3xx body is held, and a refused redirect delivers that much.
- iOS: image, video and audio bodies keep only their size and type, shown as "Image, 340.0 KB (not kept)", as on Android. An app that loads images through URLSession no longer holds up to 1 MiB of each in memory.

### Fixed

- Android: tapping the bubble no longer crashes on screens with hardware bitmaps (Coil and Glide's default); the screenshot now includes them, and a capture that fails opens the tools without one.
- Android: tools opened from the notification or the launcher shortcut now offer a screenshot in Share session, of the app screen last in front, as the bubble, shake and `Bugeye.open()` do.
- Android: a mock rule with a header OkHttp rejects (a non-ASCII or multi-line value, a name with a space) no longer crashes the app on every matching call. The bad header is dropped, the editor flags it, and import skips it.
- Android: calling `Bugeye.configure()` from a background thread no longer risks a `ConcurrentModificationException`; the work now runs on the main thread.
- Android: an event property that holds a map or list which contains itself, even indirectly, no longer overflows the stack; it is logged as "<nested too deep>".
- Android: `LaunchTimer` no longer reads the window in the host's `onCreate`, so a host that calls `requestWindowFeature` or `setTheme` after `super.onCreate()` is not affected.
- Android: a signing interceptor after Bugeye now receives your original `FormBody`, not a wrapper, so `request.body as FormBody` keeps working.
- Android: Bugeye's startup can no longer crash your app: a failure is logged instead, and in direct-boot apps it waits until the user unlocks the device.
- Android: the tools no longer read the cache directory or load their font on the main thread, which tripped StrictMode with `penaltyDeath`.
- Android: copying or sharing a very large body no longer crashes the app: the clipboard gets the first 100 KB with a note, and Share sends big text as a file.
- Android: image, video and audio bodies keep only their size and type, shown as "Image, 340 KB (not kept)", and the amount of body text held scales with the device's memory class. Apps that share a client with an image loader no longer fill the heap.

## [0.1.0-alpha03] - 2026-12-07

### Added

- Android: `WebView.recordLocalStorageWrite(key, value)` records a `localStorage` write your app made itself, without running a script, so it shows in WebView history.
- Setup guides for Android and iOS in `docs/setup/`. Each is complete on its own, so you can hand one to an AI assistant.
- A Setup section in the README that links the guides, and an `llms.txt` that lists the docs for AI tools.

- A session viewer on the website: drop a `.bugeye` or `.har` file to see its calls, events, crashes, web views, flags, mock rules, launch times and screenshot. It runs in the browser and uploads nothing.
- Android: Preferences DataStore on the Preferences screen. Add `bugeye-datastore` and call `BugeyeDataStore.register(name, dataStore)` for each instance; its keys show live in their own section and edit like SharedPreferences.
### Changed

- The Repeats screen on both platforms is described as duplicate calls: one subtitle, "Duplicate calls to the same endpoint", and the setup guides and README say duplicate calls.
- README: a demo, a sharper pitch, features led by mocks and session sharing, a short quick start, iOS screenshots in light and dark, and an FAQ. The API notes move to a Reference section.
- Website: the demo video leads under a new pitch, with Android and iOS install tabs, copy buttons and a feature grid.
- The demo video has new copy and a montage of the other tools: timeouts, analytics events, preferences, flags, deep links and performance. The GIF shows mocks and three of those tools.
- iOS: a 401 or 407 that URLSession answered with credentials and sent again is now a hop of its own, labelled "Auth retry 401" or "Proxy auth 407", before the retried call. Redirect hops read "Redirect 302".
- Android: a hop is named by what made OkHttp follow up: "Redirect 302", "Auth retry 401", "Proxy auth 407" or "Retry 503", in the list and on the call. An auth retry is no longer called a redirect.

### Fixed

- Android: the call detail titles a response by its standard reason phrase when the server sent none, such as "OK" or "Too Many Requests" on HTTP/2, instead of "Completed". Unknown codes read as their class, such as "Server error".
- iOS: the call detail titles a response by its standard reason phrase, such as "OK" or "Too Many Requests", instead of "No Error" for a 200. Unknown codes read as their class, such as "Server error".
- iOS: crash and error stacks show readable Swift symbols, such as `Fernway.ShopView.body.getter`, instead of mangled ones. Copy gives the same text; stored and exported stacks stay as captured.
- iOS: after Find in a call's body, scrolling or tapping the body puts the keyboard away; Return and the step buttons still keep it up.
- Android: long header names break only after a hyphen, never inside a word, and a name that still does not fit the key column sits above its value at full width, as on iOS.
- iOS: at the largest text sizes the call stats stack instead of cutting off the time, and outlined buttons such as Copy no longer draw stray edges.
- Android: typing in the mock body editor stays smooth on big bodies. Colours and indents are kept only around the screen, and the copy behind the status line and Find is made off the main thread, so a 0.9 MB body types like a small one.

## [0.1.0-alpha01] - 2026-12-07

First preview. Install it from Maven Central and SwiftPM; the API may still change before 0.1.0.

### Added

- iOS: `addQuickAction`, like Android's `addAppShortcut`, turns the "Open Bugeye" Home Screen quick action on or off; off removes it. The README shows how to pass the tap to `Bugeye.handleQuickAction` from a UIKit or SwiftUI app, and the example app does.
- iOS: a Preferences tool, as on Android. It lists the app's own `UserDefaults` and any suites in the new `preferenceSuites` config, live, with search, masked secrets, delete and Clear all. String, Bool, Int, Double and Date values are edited in place; Data, arrays and dictionaries are shown pretty-printed. It takes the fourth home tile, and Links moves to More tools.
- Android: predictive back. The screen shrinks to 90 % with rounding corners as you swipe, and the screen beneath sits dimmed and brightens as you go. Nothing fades until you let go.
- Android, iOS: selected pills, ghost and outline buttons and eyebrows use the host accent as a soft tint (`accentSubtle` fill, `accentText` label) instead of fixed ink. `accentSubtle` is now 14 % of the accent in light and 22 % in dark.
- Android, iOS: a call still in flight shows a shimmer in its status tile instead of "···", and the code rolls in when it finishes. Static under Reduce Motion.
- iOS: motion. Copy buttons turn into "✓ Copied" for a moment instead of showing a toast. New calls and events fade in, at most four times a second, and when you are scrolled down the list holds still and a "↑ n new" pill brings you back to the top. The tools grow out of the bubble and close back into it. When a call fails with a 5xx or an error, or the app crashes, freezes or logs a handled error while the tools are closed, the bubble ring turns red and a count badge pops in once. Press and hold the bubble to peek at the last three failures: slide onto one and lift to open it. Drag the bubble onto the x that appears at the bottom to hide it until the app restarts; a long press no longer hides it. The bubble lifts when picked up and, on release, carries the fling onto the edge it was heading for. Disclosure chevrons turn and their children unfold, instantly past 50. Segmented pills and filter chips glide to the new selection. A call's status code rolls in when it finishes. The live dot pulses once per event instead of running all the time. Reduce Motion is respected.
- Android: redesigned on the new design system. Light by default with a derived dark theme, floating cards, Material Symbols icons, an identity card on Home with adaptive top-4 tools, minute-grouped Network list with a search that morphs from its icon, and a call detail with a stat strip and one "Mock this call" action. Every screen was restyled; no feature was removed.
- Android: motion. Copy buttons turn into a check for a moment instead of showing a toast, and screens slide in and out with the list keeping its place, and new calls and events unfold in, with a "↑ n new" pill when you are scrolled away from the top; a call's status rolls in when it finishes, tabs and filter chips glide with a tick, and disclosures turn their chevron and unfold, and the system back gesture previews the screen underneath. The bubble lifts when picked up and settles on the edge your fling was heading for. The panel grows out of the bubble and closes back into it. A new failure (5xx, thrown call, crash or freeze) turns the bubble's ring red and pops a count badge once, with no haptic. Touch and hold the bubble to peek at the last three failures and slide onto one to open it; to hide the bubble, drag it onto the cross that appears (a long press no longer hides it). The bubble now uses the host app's accent.
- Shared data spec v1 in `spec/`: JSON Schemas, valid and invalid fixtures, redaction test vectors, HAR 1.2 mapping and a validator script.
- Android: modular build with `:bugeye-api`, `:bugeye`, `:bugeye-okhttp` and a sample app.
- iOS: requires iOS 16 or later.
- iOS: Swift package at the repository root, so Bugeye installs by URL and version tag.
- iOS: Bugeye refuses to start in App Store builds unless the config sets `allowsAppStoreBuilds`.
- iOS: works in apps that do not use scenes.
- Contributor docs, security policy, code of conduct and CI.
- Saved data uses the spec v1 files on both platforms, stays out of device backups and is migrated once from earlier builds. Data saved by a newer Bugeye, or data that cannot be read, is never overwritten, and the screen says so.
- Exports: the network log as a HAR file, a `.bugeye` session bundle with an optional screenshot, and mock rules as JSON. Exports are masked by default, written to disk as they are built, and deleted soon after sharing.
- Mock rules: URL matching by exact, prefix, contains or regex, with query and header conditions; import with a summary; and "Mock this call".
- Network log: header order and repeats, binary bodies up to 1 MiB, time to headers, redirect hops, call state, and the mock rule that answered each call.
- Android: open the tools from a notification (no foreground service), a launcher shortcut, a shake or a floating bubble.
- Android: undo after deleting a mock rule.
- A notice when changes could not be saved.
- `setFlag`, `close`, `isInstalled` and `version` on Android, and `addFlagsListener`, `isInstalled` and `version` on iOS.
- Android: a Connectivity screen that shows the network and tests the connection to a host, with failures in plain words, like iOS. `probeHosts` on `BugeyeConfig` lists the hosts it offers.
- iOS: `WebViewTracker.track(_:navigationDelegate:)` records page starts, redirects, commits, loads and blocked navigations, and forwards every call to the app's own delegate.
- Android: main-thread freezes of 250 ms or more are recorded in the crash log with the main thread's stack, as on iOS.
- Android 11+: the previous process's ANR, native crash, low-memory kill, excessive resource use or initialization failure is recorded once as an abnormal exit on the next launch. User stops and Java crashes are not.
- Android: a Performance screen with live CPU and memory (sampled only while it is open), the app's frame rate from just before Bugeye opened, recent freezes and exits, and a hub badge that counts new freezes and abnormal exits since you last looked.
- Android: Bugeye wears the host app's `colorPrimary` when `accent` is not set, falling back to teal for greys and colours that look like a status, and lifting dark colours until they are readable.
- iOS: Bugeye wears your app's accent (`AccentColor` in the asset catalog, else the window tint) when `accent` is not set, with the same grey, status-colour and legibility rules as Android.

### Changed

- The Repeats screen on both platforms is described as duplicate calls: one subtitle, "Duplicate calls to the same endpoint", and the setup guides and README say duplicate calls.
- Android: Find in body matches as you type, case-insensitively; bodies over 50 KB are searched off the main thread after a short pause. A "3 of 12" counter with up and down steps replaces Prev and Next; Return steps down and both directions wrap. Every match is tinted, the current one more strongly, and it scrolls smoothly to about a third of the way down while the find field stays pinned above the body and the footer steps aside for the keyboard. Past 10,000 matches the counter reads "10,000+".
- Android: the mock body editor colours JSON as you type, in the same look as the viewer, and checks it a moment after you stop: the line under it reads "Valid JSON", "Error at line X, column Y: …" or "Not JSON". The Format button is gone: a body is formatted when the editor opens, Return keeps the indent and opens a level after `{` or `[`, and pasted JSON is formatted to the line it lands on. Find works in the editor too. Long bodies open at once and fill in as you read.
- Android: JSON is always formatted; the Formatted and Raw switch is gone. Bodies, event properties, Preferences strings that hold JSON, WebView storage values and the mock body preview share one view: 2-space indent, keys in their original order, numbers exactly as received, the bundled JetBrains Mono at 13 sp, fixed syntax colours that are never the host accent, a hanging indent when a line wraps and faint indent guides. Text that isn't JSON is shown as received, and JSON that doesn't parse says so in one quiet line. Copy copies what you see; HAR, cURL and exports stay byte-exact. Big bodies are formatted once, off the main thread, and drawn row by row instead of in pages.
- Android: long lists open, filter and go back faster. A row sets up its fold-in, status roll, colour and crossfade animations only when it is new or changes.
- Android: the panel opens with less work on the main thread. Its font, the app's name and version, and the tile counts load in the background once the app is idle.
- Android: the bubble's peek card wears Bugeye's own look and follows its light and dark theme: the surface colour, Onest type and a status tile on each row (the code, or a glyph for a crash or freeze). The row under your finger takes the accent tint of a selected pill.
- iOS: the bubble's peek card wears Bugeye's own look and follows its light and dark theme, as on Android: the surface colour, 16 pt corners, Onest type and the network list's status tile on each row (the code, or a glyph for a crash or freeze). The row under your finger takes the accent tint of a selected pill.
- Android: Home's failure pills (failed calls, crashes, new freezes) use the error colour instead of the host accent, as on iOS. Other counts, such as mock rules on, keep the accent.
- Android: the bubble's hide target is a dark disc with a white cross in light and dark, as on iOS. It no longer turns red; it grows a little and its rim brightens while it holds the bubble, and the bubble always covers the cross.
- iOS: JSON is always formatted, so the Formatted/Raw switch is gone. Bodies, event property values, Preferences dictionaries and arrays, WebView storage values and the mock body preview share one look: JetBrains Mono at 13 pt with roomy lines, keys in the order they arrived, numbers exactly as sent, wrapped lines that keep their indent, faint indent guides, and fixed syntax colours that no longer follow the host accent. Big bodies are formatted in the background, line by line, with a shimmer if it takes a moment. Text that looks like JSON but does not parse is shown as received with a quiet note. Copy copies the formatted text.
- iOS: Find in body stays smooth on big bodies. It matches as you type, ignoring case, highlights every match, shows "3 of 12" with up and down buttons (Return goes to the next), and scrolls the current match a third of the way down. The field stays pinned above the body as it scrolls, and the keyboard stays up while you step. It used to list matching lines instead.
- iOS: The mock body editor uses the JSON look, with colours that keep up with every keystroke, hanging indents and indent guides. Pasting a JSON object or array formats it in place, and a status line names the first error by line and column. The Format button is gone, since bodies open formatted.

- iOS: a mock rule matches only the request the app made, as on Android. A rule for a redirect's target no longer answers the redirected call.
- Android: a redirect hop's body reads "dropped by OkHttp" instead of looking empty, and only the first exchange of a redirect chain carries the mock rule that matched it.
- iOS: `badgeText` is now optional and unset by default, as on Android, so the bubble shows no "DEV" label unless the host sets one.
- iOS: call, event, crash and web visit details slide in from the side like every other screen, and the edge swipe takes you back. They used to rise from the bottom with no swipe back.
- iOS: sizes read "119 B", "1.5 KB" and "2.0 MB", the same as on Android.
- iOS: the tools follow a new design system. They are light by default and follow the host app's light or dark appearance, with Onest type, a top bar on every screen, and the accent kept for fills.
- iOS: the home screen shows an info card for the host app, four large tiles and the other tools as small squares. After 20 opens, the four most-opened tools take the tiles; they re-rank only when the tools open, and a tool must beat the fourth by 20 %.
- iOS: the network list groups calls by minute, shows the status code as a tile, filters by Failed, Slow and Mocked, and turns the search icon into a field. Export HAR, Repeats and Clear moved into the top-bar menu, and swipe-to-mock moved to the call's long-press menu.
- iOS: a call opens on its response, with a header card, Duration, Size and Time (tap one for the exact value), and one "Mock this call" button. Copy cURL, Copy URL, Copy response and Share call are in the share menu.
- The fallback accent is now cyan `#22D3EE` (was teal `#2DD4BF`), on both platforms and in the spec.
- iOS and Android now share one redaction rule, so secrets are masked the same way in copies and exports.
- Masking never fails open: one linear scanner on both platforms, strict JSON detection, and JSON is masked whatever its content type, including text inside binary bodies in exports.
- Android: Bugeye starts only in the app's main process, and builds without the runtime keep nothing alive.
- **Breaking:** one public API on both platforms, with the same names and concepts:
  - Android builds `BugeyeConfig` with a builder or `Bugeye.configure { }`, and Java calls `Bugeye.logEvent(...)` with no `INSTANCE`.
  - iOS passes a `BugeyeConfig` value to `Bugeye.install(_:)`. Only `install`, `open`, `close` and `handleQuickAction` are `@MainActor`.
  - `logCrash` is now `logError`, with an `ErrorOutcome` of `reported` or `suppressed`, and breadcrumbs use `leaveBreadcrumb`.
  - Event properties keep their JSON types and may nest 4 levels. `logEvent` also takes `category`, `source`, `meta` and `deliveries`. iOS `logSdkEvent` is folded into `logEvent`.
  - `Flag(key, title, summary, defaultEnabled)` and `DevLink(title, url)` match on both platforms.
  - Internal record types, `Palette`, `PrefsSource` and the low-level web view calls are no longer public.
  - Navigation phases use the spec names.
  - iOS sets dev links with `Bugeye.setLinks(_:)` at any time, as on Android, instead of a config field.
- **Breaking:** the flags listener has one contract on both platforms: it runs on the main thread after the change, with the set of enabled flag keys. Android listeners were called on the toggling thread, and the iOS closure now takes `Set<String>`.
- **Breaking:** iOS `EventDelivery.init` takes its parameters in Android's order (`destination`, `status`, `sentName`, `sentProperties`, `droppedKeys`, `notes`), and `EventDelivery` and its `Status` are `Sendable`.
- iOS `install` ignores a second call once Bugeye has started, so a new config is not applied. Android `configure` replaces the config on every call. The behaviour is unchanged on both platforms.
- Android: the preferences screen reads all of the app's SharedPreferences files. Values stay hidden until revealed.
- Android: a mock outcome always carries the id and name of its rule; the rule book no longer fills them in afterwards.
- Android: the hub and screen call it "WebView history" instead of "WebView trail", and share text says "launch stats", as on iOS.
- iOS: the launch stats screen was called "Benchmarking" and its hub card "Launch timing". Both now say "Launch stats", as on Android.
- Android: Bugeye text uses Onest, bundled as one variable font (SIL OFL 1.1). It scales with the system font size and never changes the host app's fonts. Below Android 8 it keeps the system font.
- iOS: Bugeye text uses Onest (SIL OFL 1.1), bundled with the package and registered for the process at first use. It scales with Dynamic Type and falls back to the system font if registration fails. Monospace text is unchanged.
- iOS: new calls and events fold in at the top of a live list, opening their space as they fade in, instead of cross-fading. Under Reduce Motion they only fade.
- iOS: a fling carries the bubble up or down as well as sideways, like picture-in-picture video: it lands where the throw was heading 0.2 s ahead, kept clear of the Dynamic Island and the home indicator.
- iOS: Bugeye's own UI never shows up in the app's performance data. Frames and freezes while Bugeye's screens are open are not recorded, and neither are freezes in Bugeye's own code. While Bugeye is open, its frame rate gauge shows your app's last rate from before it opened, or "—" if none was measured.

### Fixed

- iOS: Tab labels such as Overview and Response no longer break inside a word at the largest text sizes. A label wraps between words or shrinks a little instead.
- Android: the Performance screen's frame rate is your app's, measured just before Bugeye opened, instead of Bugeye's own screen.
- Android: Bugeye no longer records its own freezes as the app's. Nothing is recorded while the panel or any Bugeye screen is in front, until it has fully closed, and a freeze with only Bugeye's code on the main thread is dropped.
- Android: in dark mode the in-flight shimmer is clearly visible, with its band peaking at 12 % white over the tile. It used to sweep a band darker than the tile.
- Android: on OkHttp 5.4 or later, a redirect chain that ends in a network error keeps its hops, and the failed call shows the last request sent instead of the original.
- iOS: in landscape the bubble rests clear of the Dynamic Island instead of under it.
- iOS: at the largest text sizes, segmented pills, status codes and stat labels shrink to fit instead of breaking mid-word or showing "2…".
- iOS 26: you can swipe back from anywhere on a Bugeye screen, as in system apps, not only from the edge.
- Android: a call whose body is still streaming shows the shimmer on a neutral tile with no code, and the code rolls in, in its colour, when it lands. The code used to show from the headers on, so it never rolled.
- Android: the bubble's failure badge is fully round. Its edge was cut flat at the top and right.
- Android: dropping the bubble on the cross hides it, and a drag that showed the cross still springs to the edge. Removing the cross used to snap the bubble back to its old spot.
- Android: opening the network search focuses the field and raises the keyboard. It could open with no focus and no keyboard.
- Android: calls and events arriving at the top of a live list no longer make the rows below re-roll their status codes, and the list keeps up: on a mid-range phone janky frames while calls arrive fell from about 45 % to about 23 %.
- Android: the Activity tile on Home counts crashes, freezes and handled errors only. Breadcrumbs and suppressed errors used to read as crashes.
- Android: the bubble comes back after the panel closes into it. It used to stay invisible, though it still took taps.
- Android: a call still in flight shows a muted "···" in the network list instead of "ERR".
- iOS: a call still in flight shows "···" as its status, matching Android.
- iOS: the mock rules screen shows a proper empty state, and rules for any method read "Any method" instead of a capitalised "ANY".
- iOS: the mock editor fits large text sizes: Cancel and Save no longer crowd the title, and Method, URL match and Action become menus.
- iOS: the mock editor's body preview expands with "Show more" instead of cutting off at a few lines.
- iOS: leaving the mock editor with unsaved edits asks "Discard changes?"; an untouched draft closes at once.
- iOS: the network list holds together at accessibility text sizes: the method badge and status code stay on one line, and Export HAR, Clear and the search hint no longer wrap.
- iOS: Export HAR exports straight away and offers a choice only when a search narrows the list, as on Android.
- iOS: the keyboard closes when you scroll a searched list or press Search, so the next row tap is no longer lost.
- iOS: the body viewer offers "Formatted" and "Raw" side by side, with the current one highlighted, as on Android.
- iOS: status colours match Android: 2xx green, 3xx and unfinished calls muted, 4xx amber, 5xx and failed calls red.
- Android: network list rows show the host under the path, as on iOS.
- Android: the call detail actions sit in equal-width rows, so "Mock this call" is no longer left alone on a line.
- Android: the mock banner in the call detail no longer sits against the action buttons.
- Android: masked header values in the call detail say "Tap to reveal", as on iOS.
- Android: the body viewer shows "Formatted" and "Raw" side by side, with the current view highlighted, instead of one button named after the other state.
- Android: the call detail header shows the status code.
- Android: rotating the device keeps the call detail's Request or Response tab, revealed headers, body search and page.
- `Access-Control-Allow-Credentials`, `WWW-Authenticate` and `Proxy-Authenticate` are no longer masked in the UI or in exports, on both platforms.
- Android: the bubble appears on the first screen even when Bugeye finishes starting after that screen has resumed.
- Android: Share session no longer attaches a screenshot unless you turn it on, since a screenshot is not masked.
- Android: the Clear all confirmation in Preferences no longer leaves empty space below its buttons.
- Android: Connectivity shows the host once, aligns the attempt chips, dims results after the host changes, keeps Run, Copy and Share pinned, and folds each failed attempt's raw error behind Details.
- Android: the launch stats note says "up to" 11 launches, since a metric with fewer launches averages over fewer.
- Android: event details show each property's type and the event time, and the global-properties note sits apart from the header.
- Android: the mock editor shows every method, fits header values, keeps its scroll after the body editor and uses proper radio rows.
- Android: every screen has a title bar with a back arrow, matching the iOS titles.
- Android: the Bugeye task card in recents shows the Bugeye name and icon.
- Android: search fields show the accent border only while focused.
- Android: every switch uses the accent colour, and a disabled mock rule looks dimmed.
- Android: Preferences hides Bugeye's own files and puts framework files such as the web view's under a collapsed System group.
- Android: each tracked web view keeps its own web trail visit, so two web views no longer mix navigations and storage writes.
- Android: streaming responses are captured without breaking the app's stream.
- Android: secrets are masked in exports.
- Android: real crashes are kept when the crash log is full.
- Android: every `WebViewClient` callback is forwarded to the app.
- Android: a web visit the trail opens itself no longer uses its URL as a title, so a token in the URL stays out of saved and exported data.
- Android: a web view records again after its visit was cleared or pushed out by newer visits.
- Android: the web trail counts page loads instead of callbacks, and shows a commit after its page finished in the order it happened.
- Android: counts read "1 page load", "1 call" and "1 address" instead of "1 page loads".
- Android: the web trail lists each load as started, committed, history, finished. Exports keep arrival order.
- Android: Connectivity folds identical failures into one expandable row, dims Copy and Share until a test has run, says what to do before the first run, and names the old host in the status line when results are dimmed.
- Android: the mock editor folds query conditions, request and response headers and case sensitivity behind rows that show a count, starts them open when they hold values, and opens with a one-line summary such as "GET httpbin.org/get → 200". At large font sizes each header pair has its own Remove button.
- Android: Performance lists freezes of 700 ms or more and folds shorter ones under "Short freezes", with a one-line explainer.
- Android: `WebViewTracker.trackLoad` takes the web view to bind the visit to it, and visits match on normalised URLs otherwise.
- Android: event values nested deeper than 4 levels are stored with plain slashes, as on iOS.
- Android: Java calls the web view storage helpers on `WebViewStorage` instead of `WebViewTrackerKt`.
- iOS: each tracked web view keeps its own web history visit, so two web views no longer mix, and a reused web view moves to the visit opened for its next URL.
- Android: `markFullyDrawn` does nothing without the runtime, so release builds no longer report full display to Play Console on the app's behalf.
- iOS: web view tracking stays off in App Store builds: `attach` adds no script and `started` records nothing.
- iOS: `WebViewTracker.attach(to:)` no longer crashes when it runs twice on one content controller; it returns the same tracker.
- iOS: a web view records again after Clear or the 20-visit trim removed its visit.
- iOS: `WebViewTracker.started(url:authToken:attributes:webView:)` binds the visit to a web view, and visits match by normalised URL.
- iOS: web visits show the page title again.
- iOS: `WebViewTracker` is `@MainActor`, so `started` no longer touches main-only state from another thread.
- Android: the tools activity is no longer exported.
- Android: `lintDebug` passes.
- iOS: secrets are masked in exports, and web tokens are kept off disk.
- iOS: handled errors are recorded as errors, and real crashes are kept.
- iOS: WebSockets are left alone, and authentication challenges are forwarded to the app.
- Edits made while saved data is still loading are kept, and frequent writes are batched.
- Mock regex matching is bounded in length and time, and one broken rule never stops the others.
- Android: secure windows are never captured in screenshots.
- Android: exports and copied JSON write `/` plainly, as iOS does, so URLs in a HAR no longer read `https:\/\/`. The spec now says writers do not escape `/` and readers accept both.
- The web trail is capped at 8 MiB on disk.
- iOS: after a redirect, the final exchange shows the last request sent, not the original.
- iOS: the app's own session decides each redirect, so a delegate that refuses one gets the 3xx, and each hop is recorded as its own leg, oldest first.
- Android: going back from a crash or freeze detail returns to the Crashes tab, not Events.
- Android: the mock editor's header name field no longer clips at large font sizes.
- Android: the mock editor's Save and Cancel stay pinned at the bottom instead of scrolling away.
- Android: leaving the mock editor after "Mock this call" returns to that call, not the Mock rules list.
- Android: leaving the mock editor with unsaved edits asks "Discard changes?", from the back arrow and system back.
- Android: the Performance badge counts freezes of 700 ms or more and abnormal exits. Shorter freezes are still listed, marked "short".
- Android: a freeze's detail is titled "Freeze", and its name skips compiler-generated lambda frames, so `MainActivityKt.runBusyWork` replaces `ComposableSingletons$MainActivityKt.lambda_…`.
- Android: status colours follow the class of the code (2xx green, 3xx muted, 4xx amber, 5xx and transport failures red), the same in the list and the call detail.
- Android: an empty body says "No body" instead of showing Copy and "Find in body" controls that do nothing.
- Android: Export HAR exports straight away. It asks only when a search has narrowed the list.
- Android: a launch stats card with a single sample says why it has no history to expand.
- Android: the Performance charts fit their own data, so the memory line no longer sits flat at the top, and are taller.
- iOS: the Performance badge counts only abnormal exits and freezes of 700 ms or more that are newer than the last time the screen was open, and says "N new since you last looked".
- iOS: a run that had a debugger attached at any point is not recorded as killed on the next launch, so stopping from Xcode no longer adds an abnormal exit.
- iOS: nothing is recorded as a freeze while a debugger is attached, so a breakpoint pause no longer shows up.
- iOS: a freeze is named `Type.method` (`closure #1 in HomeView.body.getter` becomes `HomeView.body`), and the detail screens are titled "Freeze" and "Abnormal exit".
- iOS: the Performance charts fit their own data, so a steady memory line no longer sits flat at the top, and are taller.
- iOS: the launch stats note says "up to" 11 launches per metric, and a card with one sample says why it has no history yet.
- iOS: the web trail counts page loads instead of callbacks, names a page without a title by its host, and folds empty Query params, Auth token and Local storage into one line.
- iOS: Connectivity waits for a direct TLS dial that goes `.waiting` until its timeout instead of failing at once, attaches URLSession metrics to the app-path attempt however late they arrive, names a root URL `host`, and no longer prints the report, with the host and IPs, to the console.
- iOS: Share session no longer attaches a screenshot unless you turn it on, since a screenshot is not masked. Both switches use the accent colour, and the screenshot switch is off and disabled when no screenshot is stored.
- iOS: tapping anywhere on a row opens it in the network, exceptions, events, mock rule and web trail lists, not only at the left edge.
- iOS: Back on call detail and other full-screen views is a chevron, like the rest of Bugeye.
- iOS: the call detail's action chips keep equal heights and no longer wrap mid-word.
- iOS: counts read "1 call", "1 page load" and so on instead of "1 calls".
- iOS: a search that matches nothing no longer offers to export 0 filtered calls.
- iOS: the whole row is the tap target in lists that stack at large text sizes, not just the text.
- Android: a search that matches nothing no longer offers to export 0 filtered calls.
- iOS: Connectivity buttons no longer break mid-word while a test runs; the row stacks when there is no room.
- iOS: identical Connectivity failures fold into one expandable row, such as "IPv6 · 3 addresses · 12 attempts", like Android.
- iOS: Connectivity shows "Run a test to see how this device reaches the host." and dims Copy and Share before the first run, and reads "Last run: <host>, <status>" once the host field has moved on.
- iOS: the web trail shows each load as started, committed, history, finished, whatever order the callbacks arrived in; stored and exported order is unchanged.
- iOS: Performance keeps freezes under 700 ms behind a "Short freezes (N)" row, counts only freezes of 700 ms or more in the title, and explains the badge in one line, like Android.
- iOS: "Discard changes?" is an alert that shows both Discard and Keep editing.
- iOS: the bubble is fully opaque while you drag it, so the hide target's × no longer shows through it. The target stays dark and sits below the bubble.
- iOS: in dark mode the in-flight shimmer is clearly visible on its tile. The band was the surface colour, which vanished on the dark tile; it is now a faint white.
- iOS: the Activity tile on the hub counts crashes, freezes and handled errors only, and reads "2 crashes" as on Android. Breadcrumbs and suppressed errors used to read as crashes.
- iOS: nothing on the hub, in section titles such as "Response body" or in the bubble's peek card truncates or breaks mid-word at the accessibility text sizes. The hub's tiles take a row each and the other tools become a list, the app name moves under its icon, titles put their buttons on the next line, and the peek card follows Dynamic Type, widens and wraps at word boundaries. Text never shrinks to fit.

[Unreleased]: https://github.com/bugeye-dev/bugeye/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/bugeye-dev/bugeye/releases/tag/v0.1.0
[0.1.0-alpha06]: https://github.com/bugeye-dev/bugeye/releases/tag/v0.1.0-alpha06
[0.1.0-alpha05]: https://github.com/bugeye-dev/bugeye/releases/tag/v0.1.0-alpha05
[0.1.0-alpha04]: https://github.com/bugeye-dev/bugeye/releases/tag/v0.1.0-alpha04
[0.1.0-alpha03]: https://github.com/bugeye-dev/bugeye/releases/tag/v0.1.0-alpha03
[0.1.0-alpha01]: https://github.com/bugeye-dev/bugeye/releases/tag/v0.1.0-alpha01
