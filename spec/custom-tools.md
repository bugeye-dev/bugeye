# Custom tools

Apps add their own tools to Bugeye in two layers.

- **Blocks:** the app hands Bugeye values and functions, and Bugeye draws them. On Android they live in `bugeye-api`, so they do nothing in release builds.
- **Screens** (experimental): the app's own Compose or SwiftUI content inside Bugeye's frame. On Android they live in the debug-only `bugeye` artifact, so they're registered from debug code. On iOS they go inside `#if DEBUG`.

Both platforms use the same names, rules and export format.

## Ids and sections

- **Ids:** every block and screen has an `id` matching `^[a-z0-9][a-z0-9._-]{0,63}$`. Ids are unique across all custom tools.
  - Registering an id that exists replaces it in place, keeping its position.
  - An invalid id is ignored with a logged warning. Registration never throws.
- **Removal:** `unregisterTool(id)` removes a block or screen. An unknown id is a no-op.
- **Sections:** `section` is a display title, defaulting to `App`.
  - Sections keep the order of their first registration, and items keep registration order within a section.
  - A section disappears when its last item is removed.
- **Where they show:** Home shows a **Your tools** group after the four main tiles and before More tools, with one box per section, three across, in section order. See [Sections on Home](#sections-on-home).
  - A section with exactly one item that is a screen opens the screen directly.
  - Every other section opens a section page that lists its items in order.
  - The group is absent when nothing is registered.
- **Where to register:** from `Application.onCreate` or app start, so closures don't capture an Activity or a view.

## Sections on Home

`registerSection(title, icon?)` gives a section an icon on Home. It's optional.

- **Android:** `Bugeye.registerSection(title: String, icon: BugeyeIcon? = null)` in `bugeye-api`.
- **iOS:** `Bugeye.registerSection(_ title: String, icon: BugeyeIcon? = nil)`.
- **Rules:**
  - `title` matches an item's `section` exactly. It can be called before or after the section's items are registered.
  - It doesn't create a section: a section shows only while it has items.
  - Calling it again for the same title replaces the icon, and a null icon goes back to the letter.
  - A blank title is ignored with a logged warning.
- **The box:** the icon in a tinted tile, with the title below it in up to two lines, then an ellipsis.
  - Without an icon, the tile shows the title's first character, uppercased.
  - Tints follow the box's position: violet, amber, blue, green, accent, then violet again, so side-by-side boxes never match.
  - Screen readers hear the title and the tool count, for example "Account, 5 tools".
- **Icons:** a fixed set with the same names on both platforms, drawn with each platform's own icons. Android writes `BugeyeIcon.CreditCard`, iOS writes `.creditCard`.
  - Icons may be added in any release. None is renamed or removed within a major version.

| Name | Android (Material Symbols Rounded) | iOS (SF Symbols) |
| --- | --- | --- |
| `person` | `person` | `person` |
| `lock` | `lock` | `lock` |
| `creditCard` | `credit_card` | `creditcard` |
| `cart` | `shopping_cart` | `cart` |
| `bell` | `notifications` | `bell` |
| `flask` | `science` | `flask` |
| `settings` | `settings` | `gearshape` |
| `bug` | `bug_report` | `ladybug` |
| `location` | `location_on` | `mappin.and.ellipse` |
| `globe` | `public` | `globe` |
| `calendar` | `calendar_today` | `calendar` |
| `clock` | `schedule` | `clock` |
| `database` | `database` | `cylinder.split.1x2` |
| `cloud` | `cloud` | `cloud` |
| `chat` | `chat_bubble` | `bubble.left` |
| `mail` | `mail` | `envelope` |
| `star` | `star` | `star` |
| `home` | `home` | `house` |
| `wrench` | `build` | `wrench.adjustable` |
| `bolt` | `bolt` | `bolt` |
| `image` | `image` | `photo` |
| `play` | `play_arrow` | `play` |
| `document` | `description` | `doc.text` |
| `chart` | `bar_chart` | `chart.bar` |

## Safety

- **Every app callback is wrapped.** A thrown error never reaches the host. It shows on the item that ran it, as the error's message (or its type when it has none).
- **Threads:** app code runs off the main thread, except `choice.select` and screen content, which run on the main thread.
- **Time limits:**
  - `info` and `sessionData` values get 2 s. Past that the item shows "Timed out", and an export carries `error: "timeout"`.
  - `action` and `form` get no time limit. After 30 s the item adds "Still running…".
- **One run at a time:** a running action or form ignores further taps until it finishes.
- **Lifetime:** results live until the section page closes.

## Blocks

### info

`registerInfo(id, title, section?, secret = false, value: () -> String?)`

- **When it reads:** the value is read when the section page opens, and when it is refreshed.
- **Shown:**
  - null shows `—`;
  - a secret value shows `••••` plus its last 4 characters when it is 8 or more characters long, and `••••` otherwise;
  - **Copy** copies the raw value.

### action

`registerAction(id, title, section?, confirm: String? = null, destructive = false, run: () -> String?)`

- **Swift:** `run` is `() async throws -> String?`.
- **Confirm:** a non-null `confirm` asks first, with that text and Run/Cancel, and `destructive` styles Run as destructive.
- **Result:** shows under the row. It's the returned text in success style, `Done` when null, or the error in error style.

### choice

`registerChoice(id, title, options: [String], section?, note: String? = null, current: () -> String?, select: (String) -> Unit)`

- **Row:** shows the title and `current`.
- **Tap:** opens a picker of `options`.
- **select:** runs on the main thread, because it may restart the app or recreate screens.
- **note:** shows under the row, for example "Restart the app to apply".

### form

`registerForm(id, title, section?, submitLabel = "Submit", fields, submit: (values) -> FormResult)`

- **Swift:** `submit` is `async throws`.
- **Fields:** each has a `key` (same pattern as ids, unique in the form) and a `label`.

| Field | Value as text | Options |
|---|---|---|
| `text` | as typed | `placeholder`, `required`, `default`, `multiline` |
| `number` | a decimal that parses (`-12`, `3.5`) | `required`, `default` |
| `choice` | one of `options` | `options`, `default` (first option when absent) |
| `toggle` | `true` or `false` | `default` (false) |
| `date` | `yyyy-MM-dd` | `required`, `default` |
| `dateTime` | ISO 8601 with the device's offset, such as `2026-12-10T18:30:00+05:30` | `required`, `default` |

- **Values:** `values` maps every key to its text value. An empty optional field is `""`.
- **Validation:** a required field must be non-empty and a number must parse; the form checks before calling `submit`.
- **Result:**
  - **Kinds:** `FormResult.success(message?, body?)` or `FormResult.error(message, body?)`.
  - **Body:** optional text, shown under the result in Bugeye's body viewer (JSON is pretty-printed).
  - **A thrown error** is an error result with no body.
- **Field values** stay while Bugeye is open. They don't persist across launches.
- **Opened with a prefill:** prefilled keys override defaults. Unknown keys are ignored.

### callAction

`registerCallAction(id, title, form: formId, matches: (CallInfo) -> Boolean, prefill: (CallInfo) -> Map<String, String>)`

- **Where it shows:** a button on Network call detail, for calls where `matches` returns true.
  - `matches` runs off the main thread when the detail opens.
  - It's not shown if `matches` throws or takes more than 500 ms, or if `form` isn't registered.
- **On tap:** `prefill` runs off the main thread and opens the form with its values.
  - If `prefill` throws, the form opens with its defaults and shows the error as a note above the fields.
- **`CallInfo`:**
  - `method`, `url`, `status`;
  - `requestHeaders` and `responseHeaders` as maps of name to value, with repeated headers joined by `, `;
  - `requestBody` and `responseBody` as text;
  - `bodyTruncated`.
- **Its values:**
  - `status` is null when there was no response;
  - a body is null when absent or binary;
  - values are not masked, since this is the app's own data in its own process.

### sessionData

`registerSessionData(id, title, contentType = "application/json", data: () -> String?)`

- **When it reads:** at export time.
- **Size:** a value over 256 KiB (UTF-8) is left out, with `error: "too-large"`.
- **null:** leaves the entry out.

## Screens (experimental)

- **Android:** `BugeyeScreens.register(id, title, section?, content: @Composable (BugeyeScreenScope) -> Unit)` in `bugeye`, marked `@ExperimentalBugeyeApi`.
- **iOS:** `Bugeye.registerScreen(id, title:, section:, content: (BugeyeScreenScope) -> some View)`.
- **Frame:** Bugeye draws the top bar (title and Back), and the content fills the rest.
- **Theme:** Bugeye doesn't wrap the content in its own theme, so the app can use its own.
- **Scope:** `BugeyeScreenScope` has `close()`, and `showMessage(text)` for a short message.
- **Errors:** on Android, content that throws while composing, drawing, handling a tap or running an effect is replaced by an error message, and the app keeps running. Swift has no equivalent: a crash in a SwiftUI view stops the app.

## Export: `app-data.json`

- **When:** a session bundle includes `app-data.json` when at least one `info`, `choice` or `sessionData` exists. Actions, forms and call actions are not exported.
- **Format:**
```json
{
  "format": "bugeye/app-data",
  "version": 1,
  "info": [{ "id": "user-id", "section": "Account", "title": "User ID", "value": "u_48213" }],
  "choices": [{ "id": "env", "section": "App", "title": "Environment", "value": "Staging" }],
  "data": [{ "id": "cart", "title": "Cart", "contentType": "application/json", "body": "{\"items\":2}" }]
}
```
- **The arrays:** each array is present even when empty.
- **`value`:** can be null. An item that failed has `value: null` and `error` (`timeout`, `too-large` or `failed`).
- **Masking:** in a masked export, `info` with `secret` (or a sensitive id or title, by the name rule in [Redaction](README.md#redaction)) has `value: "••••"` and `masked: true`. `data` bodies pass the body rule by `contentType`.
- **Not exported:** a `secret` info is never exported unmasked, even when the export includes secrets.
- **Viewer:** shows an **App data** tab when the file is present. It lists info and choices by section, and each data entry in the body viewer.
