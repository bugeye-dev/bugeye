# Product video storyboard

48 seconds, 1920 x 1080 at 30 fps, no sound. One idea per beat. The phone is an iPhone 17 Pro
simulator running the example app in its `-demo` mode: "Fernway", a small shop with a fake offline
backend, so every take shows the same data. Captions sit left of the phone, in Onest, on the site's
cream-to-peach gradient.

| # | Beat | On screen | Caption |
|---|------|-----------|---------|
| 1 | Title | Orange dot and "Bugeye", then "In-app devtools for iOS and Android". | |
| 2 | Open | The shop at rest. A tap on the floating bubble opens the tools. | Open it right inside your app. |
| 3 | Network | Calls stream in, one in flight with the shimmer. Open `/v1/products`, its formatted JSON body, then Find "price": 1 of 4, then the next matches. The camera pushes in on the matches. | Every request, readable. |
| 4 | Mock | On the checkout call, "Mock this call", status 200 becomes 500, Save. Back in the shop, Place order now fails. | Mock any response in seconds. |
| 5 | Crashes | Activity's events, then Crashes, the uncaught exception, and its stack. | Crashes and freezes, with the stack. |
| 6 | Share | Share session, attach a screenshot, Share: the share sheet. | Share the whole session. |
| 7 | Theme | The phone moves to the middle and two more fan out: the tools in violet and cyan host accents, and Fernway's orange in dark mode. | Looks at home in your app. |
| 8 | End | "Free and open source for iOS and Android", `github.com/bugeye-dev/bugeye`, install hint. | |

The camera pushes in on the Find matches, carries that framing into the mock beat, and pushes in again
on the shop's "Payment failed · 500" banner. The README GIF is a shorter cut of beats 3 and 4.

## Rules

- Real UI only: every frame is the simulator, driven by `DemoTourTests`.
- Human pacing: holds of 0.6 to 1.2 s and typing at a readable pace. The edit trims the test runner's
  waits, plays the slowest typing a little faster, and joins the pieces with short dissolves.
- Status bar at 9:41, light appearance, default text size. No alerts or debug overlays.
- Touches are drawn in the edit from the taps the test logs, since the simulator records none.
