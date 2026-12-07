# Bugeye example (iOS)

A small SwiftUI app that exercises every Bugeye feature. Open `BugeyeExample.xcodeproj`, pick a
simulator and press Run. It uses the package at the repo root, so it needs no setup.

- **Network**: a GET, a 500 and a redirect through `URLSession.shared`, all captured.
- **Analytics**: one event with typed properties and two deliveries.
- **Crashes and freezes**: a breadcrumb, a logged error and a 3 second main-thread freeze.
- **Flags**: two registered flags; the screen reads `new_layout` live with `addFlagsListener`.
- **Web**: a `WKWebView` tracked with `WebViewTracker.track`.
- **Bugeye**: the Open button, or shake the device (Ctrl+Cmd+Z in the simulator).
- **Demo**: launch with `-demo` for "Fernway", the small shop with an offline fake backend that the
  product video films (`DemoTourTests`, `docs/assets/video`).

Dev links are set at launch, in `BugeyeExampleApp.swift`. The network calls go to httpbin.org.

To regenerate the project after editing `project.yml`, run `./generate.sh` in this folder (it wraps `xcodegen generate` and keeps your checkout's folder name out of the project).
