# Product video storyboard

56 seconds, 1920 x 1080 at 30 fps, no sound. One idea per beat. The phone is an iPhone 17 Pro
simulator running the example app in its `-demo` mode: "Fernway", a small shop with a fake offline
backend, so every take shows the same data. Captions sit left of the phone, in Onest, on the site's
cream-to-peach gradient.

| # | Beat | On screen | Caption |
|---|------|-----------|---------|
| 1 | Title | "Debug it on the phone it broke on.", then the orange dot, "Bugeye" and "in-app devtools for iOS and Android". | |
| 2 | Open | The shop at rest. A tap on the floating bubble opens the tools. | Shake, tap, it's open. |
| 3 | Network | Calls stream in, one in flight with the shimmer. Open `/v1/products`, its formatted JSON body, then Find "price": 1 of 4, then the next matches. A tap on the match puts the keyboard away. The camera pushes in on the matches. | Inspect any call. |
| 4 | Mock | On the checkout call, "Mock this call", status 200 becomes 500, Save. Back in the shop, Place order now fails. | Mock it. Test the error state now. |
| 5 | Montage | Quick cards under "Everything else you reach for", each label beside its screen: a mock rule failing with Timeout, an analytics event with what each destination received, the app's preferences, a flag switched on, the Links screen, and Performance with its HUD switch. | One label per card |
| 6 | Crashes | Activity's crashes, the uncaught exception, and its readable stack. | Freezes and crashes, with the stack. |
| 7 | Share | Share session, attach a screenshot, Share: the share sheet. | QA sends one file. You get everything. |
| 8 | Theme | The phone moves to the middle and two more fan out: the tools in violet and cyan host accents, and Fernway's orange in dark mode. | Looks at home in your app. |
| 9 | End | "Devtools that live inside your app.", a pill with "Add it to your debug build → github.com/bugeye-dev/bugeye", then "iOS · Android · SwiftPM · Gradle". | |

The camera pushes in on the Find matches, carries that framing into the mock beat, and pushes in again
on the shop's "Payment failed · 500" banner. The montage cross-cuts in about 0.1 s, so each card holds
for a second and a half. The README GIF is the mock beat and three montage cards: the event,
preferences and the flag.

## Rules

- Real UI only: every frame is the simulator, driven by `DemoTourTests`.
- Human pacing: holds of 0.6 to 1.2 s and typing at a readable pace. The edit trims the test runner's
  waits, plays the slowest typing a little faster, and joins the pieces with short dissolves.
- Status bar at 9:41, light appearance, default text size. No alerts or debug overlays.
- Plain claims only: no "free", "open source", "every request" or "zero setup".
- Touches are drawn in the edit from the taps the test logs, since the simulator records none.
