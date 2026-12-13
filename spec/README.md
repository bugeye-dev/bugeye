# Bugeye data spec v1

The single data language that the Android and iOS implementations read, write, export and test against. Everything here is JSON. Schemas are JSON Schema draft 2020-12 in `schemas/`; examples are in `fixtures/`.

| File | Purpose |
|---|---|
| `schemas/*.schema.json` | One schema per document or record type. `common.schema.json` holds shared `$defs`. |
| `fixtures/valid`, `fixtures/invalid` | Conformance fixtures. Both platforms should load every one in their tests. The filename prefix is the type; the rest says why a fixture is invalid. |
| `fixtures/redaction/*.json` | Shared redaction test vectors (see Redaction). |
| `har.md` | Exchange to HAR 1.2 mapping. |
| `MIGRATION.md` | Old Android/iOS fields and file names to spec names. |
| `tools/validate.py` | Fixture validator. |

Run the validator (needs `pip install jsonschema`):

```
python3 spec/tools/validate.py
```

## Conventions

- JSON, UTF-8, no BOM. Keys are camelCase; acronyms are words (`url`, `requestedUrl`, `id`).
- **Slashes.** Writers do not escape `/` (write `https://x/y`, not `https:\/\/x\/y`); readers must accept both.
- **Ids** are strings holding a UUID. Writers emit lowercase; readers compare case-insensitively.
- **Instants** are integer epoch milliseconds (UTC). A record's own time is `timestamp`; any other instant ends in `At` (`startedAt`, `createdAt`).
- **Durations** are non-negative integers ending in `Ms` (`durationMs`, `delayMs`).
- **Enums** are lowerCamelCase strings.
- **Optional fields are omitted** when absent. Readers also accept `null` as absent (the schemas describe writer output; normalise `null` away before validating). Readers **ignore unknown keys**; schemas use `additionalProperties: true`.
- **Headers** are an ordered array of `{"name", "value"}` pairs. Duplicates (several `Set-Cookie`) are kept in order. Names keep their original case; compare case-insensitively.
- **Envelope.** Every document is `{"format": "bugeye/<name>", "version": 1, ...}`. JSON Lines files start with a header line `{"format": "bugeye/<name>", "version": 1}`, then one record per line.

## Files on disk

Both platforms store these in a directory named `bugeye/`, excluded from backups (Android: `noBackupFilesDir/bugeye/`, which the system never backs up, so no host backup rules are needed; iOS: `Application Support/Bugeye/` with `isExcludedFromBackup = true`, re-asserted at every load, and `completeUntilFirstUserAuthentication` protection, so background launches after the first unlock can still record).

| File | Content | Format name |
|---|---|---|
| `mock-rules.json` | mock rules | `bugeye/mock-rules` |
| `crashes.jsonl` | crash log (JSON Lines) | `bugeye/crash-log` |
| `web-trail.json` | web visits | `bugeye/web-trail` |
| `launch-stats.json` | launch samples | `bugeye/launch-stats` |
| `flags.json` | persisted flag overrides | `bugeye/flags` |
| `home-layout.json` | Home box order and hidden boxes | none (see [Home layout](#home-layout)) |

Network exchanges and events are in memory only; they appear in session bundles.

## Reader and writer rules

Readers:

1. `version` greater than the reader supports: read nothing, treat the store as empty, and **never overwrite** the file (downgrade safety). Surface "saved with a newer Bugeye" where useful.
2. A whole file that does not parse (not JSON, wrong `format`, header unreadable): rename it to `<name>.unreadable-<timestamp>` (epoch ms) and start empty.
3. A single bad record (a JSONL line that does not parse, a rule or visit that fails validation): skip that record, keep the rest.
4. `version` below the supported maximum: read it (older versions stay readable forever).
5. **Content the reader does not understand** (a record skipped for an unknown enum value or `type`, or an unknown key anywhere in a document) makes a **document** read-only for that run, exactly like rule 1: the reader uses what it understood but never rewrites the file, so an older build cannot delete what a newer one wrote. A JSON Lines file stays appendable; when it is rewritten (trimming), every kept line, understood or not, is copied byte-for-byte.
6. A read that fails for any reason other than "file does not exist" (permissions, protected data not yet available, I/O error) also makes the store read-only for that run. Retry the load when the data becomes available (iOS: `protectedDataDidBecomeAvailable`).

Stores that are read-only show a one-line notice where their data is shown ("Saved with a newer Bugeye. Changes are not saved." or "Could not read saved data. Changes are not saved."). A store whose last write failed (disk full, no permission) shows "Changes could not be saved." until a write succeeds; unlike read-only, it never stops the next write.

Writers write the full content to a temp file in the same directory, then atomically rename over the target. JSON Lines files may be appended to by a single writer, but any rewrite (trimming) uses the temp-and-rename path. Edits are applied in order after the first load completes, never to a store that has not loaded yet (an edit applied before the load would replace the file with only that edit). Frequent changes (web trail, launch stats) may be coalesced into one write per second. At load, delete leftover temp files older than a day and keep only the newest 3 `.unreadable-*` files.

## Redaction

Exports and persisted documents never contain web auth tokens or web payloads. Sensitive values are replaced by the mask `••••` (U+2022 x4). One rule decides whether a **name** is sensitive. It applies to header names, query and fragment parameter names, JSON keys, form keys and localStorage keys:

1. Split the name into words: break on every non-alphanumeric character, on lower-to-upper camelCase boundaries (`otpCode` → `otp`, `Code`), and before the last capital of an acronym followed by a lowercase letter (`OTPCode` → `OTP`, `Code`; `IDToken` → `ID`, `Token`), then lowercase every word. A name in capitals only (`PHPSESSID`, `PINNED`) stays one word.
2. Ignore any word in the exception list `author, authors, authored, authority`.
3. The name is sensitive if any remaining word **equals** one of `otp, pin, cvv, pwd, ssn, sid, jwt`, **or** the concatenation of the remaining words **contains** one of `token, password, passwd, secret, apikey, auth, session, cookie, credential, signature, privatekey, sessid`.
4. Exception to step 3: a name that equals, case-insensitively, one of `access-control-allow-credentials`, `www-authenticate`, `proxy-authenticate` is never sensitive. They are standard headers whose values (a CORS flag, server challenges such as `Bearer error="invalid_token"`) are not secrets.

Examples: `PHPSESSID`, `JSESSIONID`, `X-Amz-Security-Token`, `accessToken`, `otpCode`, `OTPCode`, `PINCode`, `cardPin`, `X-Session-Id`, `Api-Key` are sensitive; `footprint`, `hotpath`, `pinned`, `sidebar`, `authorName`, `userId`, `content-type` are not.

**URLs.** Mask the value of every sensitive parameter in the query and in a `#fragment` written as `a=b&c=d` (OAuth implicit flow); parameter names are percent-decoded before the check. Also mask the password in userinfo: `https://user:pass@host` becomes `https://user:••••@host`. Everything else stays byte-identical (a parameter without `=`, a fragment without `=`, the path, the port, the original percent-encoding of names). A **header value** that is an absolute `http(s)` URL (`Location`, `Referer`, `Content-Location`, ...) is masked with this URL rule even when the header name is not sensitive.

**Text or binary.** A body is text when its `Content-Type` is `text/*`, or its subtype or `+suffix` contains `json`, `xml`, `javascript`, `graphql`, `ndjson`, `event-stream` or `jwt`, or it is `application/x-www-form-urlencoded`. For any other type, or none, look at the bytes: valid UTF-8 with no NUL byte in the first 8 KiB is text. `gzip` and `deflate` content encodings are decoded before capture (a platform's HTTP stack may decode more, such as `br` on iOS; those bodies are plain). A body still in another encoding (`br`, `zstd`, ...) is `binary` with reason `encoded: <name>`. A body whose `Content-Type` is `image/*`, `video/*` or `audio/*` is `binary` with reason `not kept: <type>/<subtype>` and no bytes; only its size is kept, and the call detail reads "Image, 340 KB (not kept)".

**Binary bodies in masked exports.** A binary body whose bytes are valid UTF-8 is masked with the body rule and written back as base64. A body still content-encoded is exported size-only when masked. Other binary bytes (images, protobuf) are exported as they are.

**Bodies** (the capture and masking cap is **1 MiB = 1,048,576 bytes on both platforms**; bodies over it are `tooLarge` and are never stored as text):

- If the text parses as a JSON object or array under **strict** JSON (RFC 8259: no single quotes, comments, trailing commas or unquoted keys; implementations must not rely on a lenient platform parser): mask every sensitive key at any depth, replacing its whole value (string, number, object or array) with the string `"••••"`. A string value that itself parses as a JSON object or array (stringified JSON) is masked the same way inside, and replaced by its compact masked JSON only if something inside was masked. If nothing was masked, return the **original text unchanged**; never re-serialise unless something was masked. When masked, compare output as parsed JSON (key order and whitespace are not specified).
- If the content type is `application/x-www-form-urlencoded`: replace the value of every `name=value` pair whose (percent-decoded, `+` as space) name is sensitive.
- Otherwise best-effort text masking: every `"<name>"\s*:\s*"<value>"` whose name is sensitive gets its value replaced. Implementations must scan in linear time without recursion (no backtracking regex): masking must never fail open or crash on long text. Names and values may be quoted with `"` or `'`, each closed by the next unescaped quote of its own kind, so Python reprs and JS object literals such as `{'token': 'abc'}` are masked too. A lone `'` that opens no pair (an apostrophe in prose) is ignored, and masking keeps the value's own quote character. An unclosed `"` name ends the scan. A value cut off at the end of the text (`"token":"abc` with no closing quote) is masked to the end: `"<name>"\s*:\s*"[^"]*$`. This is exact-text output.

Test vectors in `fixtures/redaction/`: `names.json` (`{name, sensitive}`), `urls.json` and `bodies.json` (`{input, contentType?, expected}`). Both platforms load them in unit tests.

## Models

Each type has a schema of the same name. Required fields are exactly the schema's `required`.

### exchange
In-memory model of one HTTP call (used in session bundles and by agents). `id`, `startedAt`, `state` (`inFlight|completed|failed`), `request {method, url, headers, body}`; `durationMs` (total, to the end of the body) is absent while in flight; optional `timeToHeadersMs` is the time from start to the response headers, never more than `durationMs`. `host`, `path` and `query` are **not stored**; derive them from `url` (full URL including the query). `method` is uppercase.

- `inFlight`: no `durationMs`, no `response`.
- `completed`: `durationMs` and `response {status, statusText?, headers, body}` required. HTTP error statuses (4xx/5xx) are still `completed`.
- `statusText` is the reason phrase as received; HTTP/2 has none and URLSession never exposes one, so it is often absent. A screen that titles a response by its phrase shows `statusText` when present, else the standard phrase for the code from the IANA status code registry (RFC 9110, plus 418, 429, 431 and 451), else the class name (Informational, Success, Redirection, Client error, Server error). The HAR export fills in the standard phrase when none was received (`har.md`).
- `failed`: transport failure; `durationMs` and `error` (string) required, `response` absent.
- `mock {ruleId, ruleName, action, delayMs}` is present when a mock rule applied (`action`: `respond|fail|passthrough`).

**Redirects** (both platforms):
- Each followed redirect is a hop: an exchange of its own with `redirectHop: true`. Hops come oldest first, before the final exchange. The final exchange's `request` is the last request actually sent (its URL and method after redirects), not the original. A redirect the app refuses is not a hop: its 3xx is the final exchange.
- A hop's response body is captured when the HTTP stack hands it over, with the same cap and masking as any other body. iOS captures it. OkHttp drops it before an application interceptor sees the response, so Android records it as `notReadable` (`dropped by OkHttp`). Readers must handle a hop without a body.
- A chain that ends in a transport failure records its hops, then a `failed` exchange for the last request sent. Android needs OkHttp 5.4 or later for this, since it relies on `Call.addEventListener`. With older OkHttp, Android records only the original request, failed, with no hops.
- A mock rule is matched only against the request the app made, never against a redirect leg (see mock-rules).
- Auth retries are hops too. When the client answers a 401 with credentials, or a 407 from a proxy, and sends the request again, the 401 or 407 is a hop. `redirectHop: true` marks every such follow-up; the name stays for compatibility. Android sees any follow-up OkHttp makes. iOS reads auth retries from `URLSessionTaskMetrics.transactionMetrics`, since URLSession answers the challenge itself; their bodies are never handed over, so they are `notReadable`.
- The UI labels each hop by its cause, from its status: "Redirect 302" for a 3xx, "Auth retry 401", "Proxy auth 407", and "Retry 503" for any other follow-up OkHttp makes (408, 421, 503). An auth retry is never called a redirect.

**Status tone** (UI convention, both platforms): 2xx success; 3xx and in-flight muted (an in-flight call shows a shimmer in its status slot, never text or an error marker); 4xx warning; 5xx and transport failures error.

**Accent** (UI convention, both platforms): Bugeye wears the host app's colour, so it feels like part of the app. The first match wins:
1. `accent` in the config, as the developer set it.
2. The host app's own accent. On Android, `colorPrimary` from the theme of the foreground activity, else the application theme; a value that only comes from the framework's default theme doesn't count. On iOS, the colour named by `NSAccentColorName` in the host's Info.plist, else the key window's `tintColor` when it isn't the system default.
3. Cyan `#22D3EE`.

A colour from step 2 is skipped for cyan when:
- it's nearly grey: OKLCH chroma under 0.04, which would read as disabled;
- its HSL hue is within 22° of success `#6BD98D`, warning `#E8C468` or error `#E87A7A`, so the accent never looks like a status.

Then, whatever the source:
- **Legibility:** if the colour has less than 4.5:1 contrast on `surfaceRaised` `#23232E`, raise its OKLCH lightness, keeping hue and chroma, until it reaches 4.5:1. Lightness goes up in steps of 0.01 and the first step that reaches 4.5:1 once rounded to 8-bit sRGB wins. If a step leaves the sRGB gamut, reduce chroma just enough to fit (largest in-gamut chroma at that hue and lightness).
- **Text on the accent:** black or white, whichever has more contrast.

A colour set in step 1 is the developer's explicit choice and is only adjusted for legibility.

**Accent text** (`accentText`): the accent as text, icon or stroke, for the light and the dark set. The raw accent is only ever a fill.
- **Light:** if the accent has less than 4.5:1 on any of these, lower its OKLCH lightness, keeping hue and chroma, in steps of 0.01 until it reaches 4.5:1 on all of them: `canvas` `#FAF8F5`, `surface` `#FFFFFF`, `subtle` `#ECE7F8`, the accent at 14 % over `surface` (`accentSubtle`), and the violet `#F1E5FF`, amber `#FDE68A`, green `#DDF6EC` and danger `#FBEAE9` tone fills.
- **Dark:** the same, raising lightness, against `#111017`, `#1B1A23`, `#262431`, the accent at 22 % over `#1B1A23`, and `bg.hero` `#1F1C33`. This reference set predates the black palette and stays, so accents and vectors are unchanged; every dark surface (see Appearance) is darker than it, so accent text keeps 4.5:1 on all of them.
- Out-of-gamut steps reduce chroma as in Legibility. An accent that already passes is kept.
- Text on an accent fill stays black or white, as above.

The vectors carry `accentTextLight` and `accentTextDark` next to the existing fields.

**Home header** (UI convention, both platforms): Home starts with the host app's identity, on the canvas, not in a card.
- The launcher icon at 60 dp (pt) with 14 dp (pt) corners (continuous on iOS) and the card depth: a soft shadow in light, a hairline `border` in dark. Android draws `PackageManager.getApplicationIcon` off the main thread: an adaptive icon's two layers fill the square without their 18/108 bleed and take the corners; a legacy icon keeps its own shape. iOS loads the last of `CFBundleIcons` → `CFBundlePrimaryIcon` → `CFBundleIconFiles` with `UIImage(named:)`. With no icon (`applicationInfo.icon == 0`, or no icon files), the app's first letter on the accent.
- Beside it: the app name (page title, up to two lines), "version (build)" with tabular digits, and the package or bundle id, middle-truncated, both `textSecondary`.
- Below: Build, Device and System side by side, an uppercase overline over a bold value, split by hairlines. Build is Debug or Release (TestFlight on iOS), Device the model (`Build.MODEL`; on iOS the marketing name for the machine id, such as "iPhone 17 Pro Max", or the id itself when unknown, while the session manifest keeps the id), System "Android 15" or "iOS 26.1". From 150 % text (iOS accessibility sizes) they stack, one "Label value" per line.

**Share session on Home** (UI convention, both platforms): Home's one primary action is a full-width accent button, "Share session" with a share glyph, 52 dp (pt) tall, pinned 16 dp (8 pt above the home indicator) from the bottom with the gutter at each side. The tiles scroll under a 24 dp (pt) fade from transparent to `canvas`, and the scrolling content is inset by the bar, so nothing hides behind it. It opens the Share session flow, with the primary button's press and confirm haptic. It is not a tool tile and has no top-bar icon; the top bar's trailing slot holds the sun/moon button (see Appearance).

**Home tiles** (UI convention, both platforms): four tools get a large tile, the rest sit in "More tools" in their default order. The default four are Network, Mock rules, Activity and Preferences.
- Each time a tool opens, its count rises and is saved on the device.
- Below 20 opens in total, the defaults stay.
- From 20, the four tiles are the most-opened tools, but they are chosen only when the tools open, never while they are showing.
- A tool outside the four takes the place of the weakest tile only if its count is at least 20 % higher than that tile's.
- A tile's pill that counts failures (failed calls, crashes, new freezes and exits) uses the error tone, `dangerSubtle` fill and `dangerText` label, never the host accent. Other counts, such as mock rules on, keep the accent.

**Appearance** (`appearance`, both platforms): Bugeye draws its own light or dark set. The first match wins:
1. The choice saved from the sun/moon button on Home.
2. `appearance` in the config: `light` (the default), `dark` or `auto`.
3. Auto: the host app's resolved mode. Android reads the foreground activity's `uiMode`, which carries AppCompat's night mode. iOS reads the host key window's `overrideUserInterfaceStyle`, then its root view controller's, then `UIUserInterfaceStyle` in Info.plist, and otherwise follows the system.

So Bugeye opens light unless the user picks dark or the app opts in. An app sets `auto` only if it supports dark mode and wants Bugeye to follow it; a dark-only app sets `dark`. On Android a light-only app usually still reports the system's night mode, which is why Auto is not the default.
- The button sits at the top right of Home, sized like the other top-bar icons. A tap switches between light and dark; the glyph shows where it goes (a moon while light, a sun while dark), labelled "Switch to dark appearance" or "Switch to light appearance".
- A long press offers Auto, Light and Dark, the current one checked. Auto forgets the saved choice, so the config decides again.
- The choice is saved per install in Bugeye's own store (`dev.bugeye.ui` on Android, the `dev.bugeye` suite on iOS), never the host's, and survives restarts.
- Switching cross-fades in about 220 ms, and is instant under Reduce Motion or an animator duration scale of 0. Everything Bugeye draws follows: every screen, sheets, the bubble and its peek.

Dark is true black: the canvas is `#000000`, and cards and wells sit a step up so they still separate, with a hairline `border` on cards. The accent, status, tone and syntax colours do not change.

| Token | Light | Dark | Use |
|---|---|---|---|
| `canvas` | `#FAF8F5` | `#000000` | screen background |
| `surface` | `#FFFFFF` | `#121214` | cards, sheets, the peek |
| `subtle` | `#ECE7F8` | `#1C1C1F` | wells, tracks, neutral fills, the code well |
| `border` | `#E8E5F2` | `#2A2A2E` | hairlines and card edges |
| `borderStrong` | `#A8A4BC` | `#5A5A61` | control outlines, indent guides |
| `textPrimary` | `#01073C` | `#F4F3F8` | 16.9:1 on dark `surface` |
| `textSecondary` | `#6E6A88` | `#A8A4BC` | 7.0:1 or more on every dark surface |
| `textTertiary` | `#A8A4BC` | `#6E6A88` | hints only, never the only label |

**Badge text** (`badgeText`, both platforms): none by default; the host opts in with a short label such as a build variant. Android adds it to the entry notification's title. iOS shows it under the bubble's icon and as the quick action's subtitle.

**App shortcut** (both platforms): `addAppShortcut` on Android and `addQuickAction` on iOS, on by default, add one "Open Bugeye" entry to the app's launcher shortcuts (an Android dynamic shortcut, an iOS Home Screen quick action). It goes after the app's own entries and is skipped when every slot is taken. Turning the flag off removes Bugeye's entry and nothing else. On iOS the host passes taps to `Bugeye.handleQuickAction`, which returns false for any other item.

**Preferences** (UI convention, both platforms): the host app's own key-value store, live, sorted by key without case, with a search on the key.
- **Android** lists every SharedPreferences file, keys as `file/key`, with framework files in a collapsed "System" group. **iOS** lists the app's own `UserDefaults` domain plus the suites in `preferenceSuites`, suite keys as `suite/key`. It never shows the global domain or the keys Apple's frameworks write into the app's domain.
- **Android** also lists each Jetpack Preferences DataStore the app registers, in its own section labelled "DataStore" and the registered name; search and masking read its keys as `name/key`. Proto DataStore is not shown. iOS has no equivalent.
- **Android** folds a SharedPreferences file written by `EncryptedSharedPreferences` (it holds the two Tink keyset entries) into one collapsed "Encrypted · N keys" row, with its raw entries read-only on expand; an app that registers the instance with `Bugeye.registerSharedPreferences(name, prefs)` under the file's name sees it decrypted and editable instead. iOS has no equivalent.
- Bugeye's own store is never listed: `dev.bugeye.` files on Android, `dev.bugeye` suites and `bugeye.` keys on iOS.
- A value whose key contains `token`, `auth`, `password`, `session` or `secret`, in any case, is masked until its row is tapped.
- Tapping a row opens it, with Edit and Delete. An edit is typed text saved with the value's own type; text that does not parse shows "Not a valid <type>" and saves nothing. Android edits Int, Long, Float, Double, Boolean, String and String set; DataStore byte arrays are read-only. iOS edits String, Bool, Int, Double and Date (ISO 8601); Data, Array and Dictionary are read-only and shown pretty-printed.
- Delete removes the key at once. Clear all asks first, then removes every listed key.

`spec/fixtures/accent/vectors.json` holds shared cases (`source`, `input`, `expected`) and `spec/tools/accent.py` is the reference; both platforms pass every case.

**Body capture** (`body-capture`): `{state, text?, encoding? (utf8|base64, default utf8), byteCount?, reason?}`.

| state | meaning | requires | forbids |
|---|---|---|---|
| `absent` | no body | | `text` |
| `pending` | body not yet available | | `text` |
| `captured` | whole body captured | `text` | |
| `truncated` | first part kept, cap hit | `text`; `byteCount` = full size if known | |
| `incomplete` | stream failed mid-read; `text` is what arrived | `text`; `reason` advised | |
| `binary` | not text; not stored unless `text` + `encoding: base64` | `byteCount` | |
| `tooLarge` | over the capture limit | `byteCount` | `text` |
| `notReadable` | could not be read (one-shot stream, etc.) | `reason` | `text` |

### mock-rules
Document `{format, version, rules}`. Rule: `id, name, enabled (default true), match, action, delayMs (default 0)`.

`match = {method?, url {type: contains|exact|prefix|regex, value, caseSensitive? (default false)}, query?: [{name, value?}], headers?: [{name, value?}]}`.

Semantics:
- The **first enabled matching rule in list order wins**. Disabled rules never match.
- `method` is uppercase; absent matches any method.
- `url.value` is compared with the **full URL** (scheme, host, path, query). `contains` is a substring test; `exact` is equality; `prefix` is starts-with; `regex` is an unanchored find. Matching is case-insensitive unless `caseSensitive` is true.
- An empty `url.value` never matches. An invalid regex never matches.
- Implementations bound regex matching (pattern ≤ 1,000 characters, about 50 ms per match); a pattern that exceeds the bound never matches for the rest of the run.
- `query` entries: all must be present in the URL query (a name may repeat; any occurrence satisfies it). Names and values are compared **percent-decoded and case-sensitively**; `+` is not turned into a space. An absent `value` means any value. `headers` entries: the request must have a header with that name (case-insensitive) and, if `value` is given, an exactly equal value. Header conditions see the request **as the app sends it** at the capture point, after the app's own interceptors (auth, user agent) have run. Headers the HTTP stack adds later (OkHttp's default `User-Agent`, `Accept-Encoding`, `Host`, cookie-jar cookies; URLSession's equivalents) are not visible. An empty `value` (`""`) means present and empty; editors may only offer "any value" and an exact value.
- A rule is matched once per call, against the request the app made. Followed redirect legs are never matched. OkHttp follows redirects below application interceptors, and a network interceptor can't answer a request itself, so Android can't match a leg; iOS keeps the same rule. Only the exchange for the request the app made carries `mock`, so after a `passthrough` rule the later hops and the final exchange have none. A `respond` rule's 3xx is the app's response; it is not followed.
- `delayMs` is applied before the outcome is produced. Readers clamp it to at most `60000`.

`action` is tagged by `type`:
- `respond {status, headers, body, bodyEncoding? (utf8|base64)}`. **No implicit Content-Type**: only the listed headers are sent. A rule whose `body` is not valid base64 when `bodyEncoding` is `base64` is a bad record: skipped on read and on import, and counted.
- `fail {error, message?}`; `error: custom` requires `message`.
- `passthrough`: send the request on the network (the `delayMs` still applies).

`fail.error` mapping:

| `error` | Android exception | iOS `URLError` |
|---|---|---|
| `timeout` | `java.net.SocketTimeoutException("timeout")` | `-1001` timedOut |
| `offline` | `java.net.ConnectException("Network is unreachable")` | `-1009` notConnectedToInternet |
| `connectionLost` | `java.net.SocketException("Connection reset")` | `-1005` networkConnectionLost |
| `cannotConnect` | `java.net.ConnectException("Failed to connect")` | `-1004` cannotConnectToHost |
| `dnsFailure` | `java.net.UnknownHostException("Unable to resolve host")` | `-1003` cannotFindHost |
| `tls` | `javax.net.ssl.SSLHandshakeException("Handshake failed")` | `-1200` secureConnectionFailed |
| `cancelled` | `java.io.IOException("Canceled")` (OkHttp convention) | `-999` cancelled |
| `custom` | `java.io.IOException(message)` | `-1` unknown, `NSLocalizedDescription` = message |

`message` overrides the exception message or `localizedDescription` when given. The mapping is one-way (spec to platform error); platforms never map an error back to `fail.error`.

### event
`{id, timestamp, name, properties, source?, category?, meta?, deliveries?}`. `meta` is an optional object of JSON values for SDK-specific metadata that is not an event property (`distinctId`, `uuid`, `isAutomatic`). `properties` is an object of JSON values (types are kept). `source` is `app` or an analytics-SDK adapter name. `deliveries: [{destination, status: sent|sentWithChanges|notSent, sentName?, sentProperties?, droppedKeys?, notes?}]`. `name` is the name the app declared; `sentName`/`sentProperties` are what was sent when they differ (`sentProperties` is the complete set sent). `droppedKeys` lists exactly the keys of `properties` that are absent from `sentProperties`. An `events.json` document is `{format: "bugeye/events", version, events}`.

**Property values** (writers, for `properties`, `meta` and `sentProperties`): strings, numbers, booleans and null keep their JSON type. Arrays and objects may nest up to 4 levels below the top-level object; a deeper array or object is written as its JSON text, a string. Non-finite numbers are written as the strings `"NaN"`, `"Infinity"` and `"-Infinity"`. Dates are ISO 8601 strings in UTC with milliseconds (`2026-12-05T10:00:00.000Z`). Integers beyond ±2^53 are written exactly; readers may lose precision. Any other value is written as its string description. Every string value is subject to the field caps.

**Masking events.** In a masked export, the value of every sensitive key in `properties`, `meta` and `deliveries[].sentProperties` is replaced by the mask at any depth; an array or object under a sensitive key is replaced as a whole by the mask string. A string value that holds a JSON object or array is masked with the body rule.

| Source | Spec |
|---|---|
| Android `declaredName` | `name` |
| Android `declaredProperties` | `properties` |
| Android `sentName` | `deliveries[].sentName` (set on every delivery when it differs from `name`) |
| Android `sentProperties` | `deliveries[].sentProperties` (when it differs) |
| Android `destinations[i]` | `deliveries[i].destination` |
| Android `droppedProperties` (derived) | `deliveries[].droppedKeys` |
| Android status | as given by the host's `EventDelivery`; without one, `sent` if name and properties match, else `sentWithChanges` |
| Android with empty `destinations` | no deliveries (a rename is not recorded) |
| Android `category` | `category` |
| iOS `EventEntry.name`, `properties` | `name`, `properties` |
| iOS `kind` | `category` (omit when `"event"`); `source` = `app` |
| iOS `deliveries[]` | `deliveries[]` (same `destination`, `status`, `notes`, `droppedKeys`) |
| iOS `SdkEvent.sdk` | `source` |
| iOS `SdkEvent.name`, `timestamp` | `name`, `timestamp` |
| iOS `SdkEvent.properties[]` | `properties` (flat `key: value`; `group` is UI-only and dropped) |
| iOS `SdkEvent.distinctId`, `uuid`, `isAutomatic` | `meta.distinctId`, `meta.uuid`, `meta.isAutomatic` (omit absent ones) |

### crash-log
JSON Lines, oldest first on disk. Line 1 is the header `{"format":"bugeye/crash-log","version":1}`. Record: `{id, timestamp, kind, type, message?, stackTrace?, thread?, details?: {string: string}}`.

`stackTrace` is stored and exported exactly as captured, mangled symbols included. Screens may demangle Swift and C++ symbols for display and for the copied text.

`kind`: `uncaught`, `crash`, `handledError`, `breadcrumb`, `hang`, `abnormalExit`, `diagnostic`. **Fatal kinds are `uncaught`, `crash`, `abnormalExit`.** The log is capped at 200 records; when trimming, **both platforms protect the newest 50 fatal entries**: every other record, fatal or not, ages out oldest first. (Dropping all non-fatal records first would stop the log recording breadcrumbs once 200 crashes had piled up.) The outcome ("crashed the app", "handled", ...) is derived from `kind`; the one exception is a suppressed error, stored as `details.outcome = "suppressed"`.

| Android raw | iOS raw | Spec `kind` |
|---|---|---|
| `UNCAUGHT` | `UNCAUGHT` | `uncaught` |
| | `CRASH` | `crash` |
| `HANDLED` | `HANDLED` | `handledError` |
| `BREADCRUMB` | `BREADCRUMB` | `breadcrumb` |
| `FREEZE` | `FREEZE` | `hang` |
| `KILLED` | `KILLED` | `abnormalExit` |
| | `DIAGNOSTIC` | `diagnostic` |

`hang`: the main thread did not answer for 250 ms or more. `message` is "Main thread unresponsive for N ms", `stackTrace` is the main thread's stack at detection and `thread` is `main`. `details`: `duration-ms`, `top-app-frame`. Android records none while a debugger is attached; iOS records it and flags it in `details`.

`abnormalExit`: a previous run that ended in a way that points at a problem, recorded once on a later launch, with `timestamp` the time of death. iOS: the app was on screen with no clean exit and no exception. Android 11+: the system's exit history says ANR, native crash, low memory, excessive resource use or initialization failure, with the reason in `details.reason`; user stops, the app exiting itself, debugger kills, updates and Java crashes (already `uncaught`) never count, and below Android 11 nothing is recorded.

### flags
`flags.json`: `{format, version, overrides: {key: bool}}`, persisted overrides only; flag definitions come from code. An override whose value is not a boolean is a bad record (reader rule 3): skipped, and dropped on the next write. A key without an override uses `defaultValue`. Flag definition (exports and agents): `{key, title, description?, defaultValue, note?}`.

### link
`{title, url, group?}`. Provided by host code; not persisted. (Templates are planned for a later version.)

### web-trail
`web-trail.json`: `{format, version, visits}`. Visit: `{id, startedAt, title?, requestedUrl, attributes?: {string: string}, navigations, storage}`.

- `navigations: [{url, phase, timestamp}]`; `phase`: `started`, `committed`, `finished`, `redirected`, `blocked`, `historyUpdated`, `openedExternally`.
- `storage: [{op, key?, value?, timestamp}]`; `op`: `set` (needs `key`), `remove` (needs `key`, no `value`), `clear` (no `key`, no `value`). Values are masked by the redaction rule using `key`.
- The auth token and the load payload are **never** written. The current URL is the last navigation's `url`, else `requestedUrl`.
- A visit belongs to one web view, and its navigations and storage writes go to that web view's current visit only.
- A host that passes the web view when it opens a visit (Android `trackLoad(..., webView)`, iOS `started(..., webView:)`) binds the visit to it directly. That is the reliable way.
- Otherwise, when a tracked web view starts a main-frame load, it claims the newest unbound visit the host opened for that URL, even if it already has a visit, so a reused web view moves on. Failing that, a web view with no live visit (none yet, or its visit was cleared or evicted) claims the newest unbound host-opened visit, or opens its own: `requestedUrl` is the URL and there is no `title`.
- The URL matched is the one the host loads (Android `loadedUrl`, iOS the `url` passed to `started`). URLs match after lowercasing the scheme and host, dropping a default port and the fragment, and reading an empty path as `/`.
- Only visits opened in the current run can be claimed.
- The file is capped at **8 MiB** of encoded JSON. Writers evict the oldest visits first; if the newest visit alone is over the cap, its oldest storage entries and navigations go first.

Phases each platform records today. A reader must accept every phase from either platform.

| Spec | Android | iOS |
|---|---|---|
| `started` | `onPageStarted` | `didStartProvisionalNavigation` |
| `committed` | `onPageCommitVisible` | `didCommit` |
| `finished` | `onPageFinished` | `didFinish` |
| `redirected` | | server redirect of the main frame |
| `blocked` | | the app's delegate cancelled a main-frame navigation |
| `historyUpdated` | `doUpdateVisitedHistory` | |
| `openedExternally` | the app's client handled the URL itself | |

Storage: Android records the writes the host makes through `setLocalStorageTracked` and `clearLocalStorageTracked`, or reports with `recordLocalStorageWrite` (records only, runs no script). iOS records every localStorage write the page makes, through a script added by `WebViewTracker.attach`.

Android's `LocalStorageEntry` with key `"localStorage.clear()"` becomes `{op: "clear", timestamp}` (no key, no value).

### Performance health badge
Not stored data, but both platforms show the same badge on the Performance card of the hub.

- **Counts:** `abnormalExit` records, and `hang` records of 700 ms or more (`details["duration-ms"]`; a hang with no readable duration counts). Handled errors, uncaught exceptions and shorter freezes are never counted.
- **Recording:** a hang of 250 ms or more is recorded, so freezes under 700 ms stay in the list without raising the badge.
- **Since last viewed:** only records newer than the time the Performance screen was last opened count. The time is saved when the screen opens and when it closes, and never moves back. On a fresh install nothing has been seen, so only records that exist count.
- **Text:** `N new since you last looked`; no badge when N is 0.
- **Bugeye's own UI:** it never pollutes the host's performance data. No freeze or frame is recorded while the panel or any Bugeye screen is in front, from the moment it comes to the front until it has fully closed, including its teardown. Neither is Bugeye's own work: a freeze whose main-thread stack holds Bugeye's code and none of the app's is dropped. A freeze that overlaps the panel opening or closing is dropped too.
- **Frame rate gauge:** the Performance screen never measures Bugeye itself. It shows the last frame rate measured while the app was in front, frozen at the moment Bugeye opened, with a quiet caption saying so, such as "Your app, before Bugeye". It reads "—" only if nothing was ever measured.
- **Debugger:** no hang is recorded while a debugger is attached, since a breakpoint pause is not a freeze. An exit of a run that had a debugger attached is not recorded as an abnormal exit either, where the platform can tell (iOS).

### launch-stats
`{format, version, samples: [{metric, name?, durationMs, timestamp, prewarmed?}]}`; flat list ordered oldest first. `metric`: `coldStart`, `warmStart`, `hotStart`, `fullyDrawn`, `milestone`; `name` is required for `milestone`. Platforms keep the newest 11 samples per metric (per `name` for milestones).

| Android | iOS | Spec |
|---|---|---|
| `COLD_START` | `COLD_START` | `coldStart` |
| `WARM_START` | | `warmStart` |
| `HOT_START` | `HOT_START` | `hotStart` |
| `PRIMARY_CONTENT` | `FULLY_DRAWN` | `fullyDrawn` |
| `SECONDARY_CONTENT` | | `milestone`, `name: "secondaryContent"` |

### session bundle
A `.bugeye` file is a zip. `manifest.json`: `{format: "bugeye/session", version: 1, createdAt, bugeyeVersion, app {id, name?, version?, build?}, device {platform: android|ios, osVersion, model, locale? (BCP 47, such as `en-IN`, never `en_IN`), timeZone?}, files, masked?, notes?}`. `masked` (optional boolean, default true) says whether the export was masked. Writers always write it explicitly. `false` means secrets were included in `network.har` and `events.json`; the web trail is masked regardless, and web auth tokens and payloads are never exported. `files` lists the entries present. `crashes.jsonl` holds the stored lines as they are on disk (already within the field caps), not re-serialised. The bundle is named `<app-name>-<yyyyMMdd-HHmmss>.bugeye`; a HAR exported on its own is `<app-name>-<yyyyMMdd-HHmmss>.har`, and exported rules are `mock-rules.json`. Allowed entries: `network.har` (see `har.md`), `events.json`, `crashes.jsonl`, `web-trail.json`, `launch-stats.json`, `flags.json`, `mock-rules.json`, `app-data.json` (see [custom-tools.md](custom-tools.md)), `screenshot.png`. Exports are **masked by default** with the redaction rule above. In a masked export, mock rules are masked too: `respond` bodies through the body rule (by the rule's `Content-Type`), the values of sensitive headers in `respond.headers` and `match.headers`, the values of sensitive names in `match.query`, and `match.url.value` with the URL rule when it is an absolute URL. The rule on the device stays unmasked. `masked` covers text data only: `screenshot.png` is the screen as it was shown (never captured from a window marked secure, such as Android `FLAG_SECURE`). It is taken whenever the tools open, from any entry point, of the app screen last in front and without the bubble; a capture that fails leaves the export without one. Text masking does not reach it, and crash messages and stack traces are the host's own text; the share screen says so.

## Home layout

Home can be rearranged: **Edit layout** in Home's menu lets the user drag boxes into a new order and hide the ones they never use. The choice is saved on the device in `home-layout.json`. It is never exported.

```json
{"version": 1, "order": ["network", "mocks", "section:Account"], "hidden": ["links"]}
```

- **No `format` key.** This file is the one exception to the envelope convention. `version` is the only header.
- `order`: ids of every box, first to last. `hidden`: ids of boxes that sit in the Hidden tray. A hidden id may also appear in `order`; hidden wins.
- **Ids:** a built-in tile uses its tool id (`network`, `performance`, ...). A box in Your tools uses `section:<title>`, with the section's display title as written.
- **Two groups, one list each.** Built-in boxes are one ordered list: the first N are the large tiles (N is the same four Home uses without a layout) and the rest are More tools. Your tools sections are a second list, shown in its own group. An id is placed in its own group, so a `section:` id in the built-in list is ignored, and the other way round.
- **Applying it.** Take the saved ids in order, skipping unknown ids and repeats. Then append every box the file does not list, in default order, so new tools and newly registered sections still show. Hidden boxes are taken out last.
- **Never hidden:** Edit layout itself and Settings. Hidden boxes stay reachable: restore them from the tray in edit mode, and `open(tool)` and deep links still work.
- **No file, or an empty `order`:** the default order and nothing hidden, including today's choice of the four large tiles.
- **Reading:** unknown keys are ignored. A `version` above 1, or a file that does not parse, shows the default layout and leaves the file alone. The next save by the user replaces it. A file that does not parse is first renamed to `home-layout.json.unreadable-<timestamp>`, as in reader rule 2.
- **Saving:** when the user taps Done, with the temp-and-rename write above. Reset asks first, then removes the saved layout and shows the default order in edit mode. Back leaves edit mode without saving.
- **Edit mode:** every box shows a drag handle and a hide badge; hidden boxes sit in a Hidden tray with a restore badge. Screen readers get Move up, Move down and Hide actions on each box, and Restore in the tray, so dragging is never the only way. Pick-up and drop give one light haptic each; under Reduce Motion boxes jump instead of gliding.

## Body viewer

How both platforms show JSON and other text: request and response bodies, event property values, Preferences dictionaries and arrays, WebView storage values, and the mock editor's body. One component draws all of them, so they look and behave the same.

**Always formatted.** There is no Formatted/Raw toggle. Text that parses as a JSON object or array (strict RFC 8259) is always pretty-printed:

- 2-space indent, one member or element per line, `": "` after a key, `{}` and `[]` for empty containers.
- Keys keep their original order; they are never sorted. Values that come from an unordered map (event properties, `UserDefaults` and SharedPreferences dictionaries) have no original order and list their keys sorted.
- Numbers and strings keep their original token text: `1.0` stays `1.0`, `1e3` stays `1e3`, `12345678901234567890` keeps every digit, and `"café"` keeps its escape.

Everything else is shown as received, in the same font:

- Text that is not JSON (HTML, form data, a bare scalar like `"ok"` or `42`) gets no note.
- Text that looks like JSON (its first non-space character is `{` or `[`) but does not parse gets one quiet line: "Not valid JSON, shown as received". A body the platform truncated, or a value that ends in the field-cap marker ` …[truncated]`, shows that truncation note instead.
- JSON nested deeper than 512 levels gets "Nested too deeply to format, shown as received".

Copy copies what you see: the formatted text with its indent, masked as before. HAR, cURL and the other exports keep the body byte-exact.

**Look.**

- Font: the bundled JetBrains Mono Regular at 13 pt (sp), scaled with the system text size like the rest of the UI. Line height is 1.5 times the size (19.5 at 13).
- Soft wrap with a hanging indent: a wrapped line continues at its own indent level, never at the left edge. A line may be drawn in chunks of about 1 KB, so one huge line never becomes one huge text layout.
- Indent guides: one vertical hairline per level, centred under the first character of the line that opened the level, in `borderStrong` at 50 % (`border` is almost the well's own colour in light, so its guides vanish). Only formatted JSON has guides.
- Text is selectable.
- The code well is `subtle` (`#ECE7F8` light, `#1C1C1F` dark) with the small corner radius. Inline uses (an event property row) may sit on `surface`, where every token has more contrast than on the well.
- Syntax colours are fixed tokens, never the host accent. Punctuation is everything outside the other tokens: braces, brackets, commas and colons. Text that is not formatted JSON uses `textPrimary`.

| Token | Light | Dark | Contrast on the well, light / dark |
|---|---|---|---|
| key | `#5B21B6` | `#C4B5FD` | 7.42 / 9.20 |
| string | `#9A3412` | `#FDBA74` | 6.03 / 10.08 |
| number | `#047857` | `#6EE7B7` | 4.53 / 11.15 |
| `true`, `false`, `null` | `#1D4ED8` | `#93C5FD` | 5.53 / 9.42 |
| punctuation | `#676480` | `#A8A4BC` | 4.67 / 7.04 |

**Find in body.**

- The "Find in body" field matches case-insensitively as you type, debounced at 120 ms. A match never spans two lines, and a blank query finds nothing.
- A counter shows "3 of 12" with ↑ and ↓ buttons; Return goes to the next match, and both directions wrap around. Past 10,000 matches the counter shows "1 of 10,000+". With none it shows "No matches" in `warningText`.
- Every match has an `accentSubtle` fill; the current one has the accent at 35 %.
- Stepping scrolls smoothly (instantly under Reduce Motion) until the current match's line sits about a third of the way down the visible body.
- The field stays visible while the body scrolls, and the keyboard stays up while you type and step, without flicker.

**Staying fast.**

- Format and tokenize once, off the main thread, and cache the result per body. Bodies under 16 KB are formatted at once, so they never show a loader.
- Render lazily by line: never one text view for the whole body, and never a full restyle per keystroke. When the matches change, only the visible lines restyle.
- Search runs off the main thread on the cached text.
- If the first render takes longer than 50 ms, the well shows the shimmer (see Motion) until the text is ready.
- Budget: a 1 MB JSON body formats in about 300 ms in the background, typing in the field never drops a frame, and results land within about 100 ms of the debounce.

**Mock body editor.** The editor for a mock rule's response body uses the same font, colours, line height, hanging indent and guides.

- Colours never lag a keystroke: the edited lines are coloured at once, and the whole text is re-checked off the main thread after 150 ms.
- Return keeps the line's indent; after `{` or `[` it adds one level, and between a pair it opens three lines with the caret on the middle one.
- Pasting a valid JSON object or array formats it, indented to the line it lands on. Opening the editor on a valid JSON body formats it too. There is no Format button.
- A quiet status line under the editor, updated after the same 150 ms: "Valid JSON", "Not JSON" when the text does not start with `{` or `[`, or "Error at line 3, column 14: expected ','". Lines and columns count from 1, and columns count Unicode code points. Nothing shows for an empty body.
- Error messages, so both platforms say the same: `expected a value`, `expected a key`, `expected ':'`, `expected ','`, `unterminated string`, `invalid escape`, `control character in string`, `invalid number`, `unexpected end` and `unexpected text after the JSON`. After a value inside an object or an array, anything but `,` or the closing bracket is `expected ','`.
- Find in the editor works like Find in body.
- A pasted body of about 200 KB stays responsive.

**Header names.** In the Request and Response headers cards, a header name breaks only after a hyphen, never inside a word; a name that still does not fit the key column goes on its own line above its value, at full width.

## Motion

Behaviour both platforms share. Springs and easings follow each platform's own idiom; these rules do not.

**Reduce Motion.** When the system asks for reduced motion (Android: animator duration scale 0; iOS: Reduce Motion), nothing slides, scales, rolls or flies. State changes are instant or a short cross-fade, the bubble jumps to its resting place, and haptics stay. Idle screens never animate, and every animation can be interrupted by the next touch.

**In-flight shimmer.** An in-flight call's status slot (the network list tile, and the call detail tile if an in-flight call can be opened) shows a shimmer: the tile's neutral fill with a soft lighter band sweeping across, about 1.2 s per sweep, linear, repeating, and no text. Screen readers hear "In flight". The band peaks at white: at 70 % over the tile fill in light, and at 12 % in dark, so it stays visible on the dark tile. Under Reduce Motion, or an animator duration scale of 0, the tile is static: the neutral fill, no band. The shimmer stops the moment the call finishes, and the code rolls in as before. It runs only while the row is on screen. The bubble peek lists failures only, so it never shows one.

**Failures.** A failure is a call that threw or came back 5xx, or a crash, freeze, abnormal exit or handled error. Mocked calls, suppressed records, 4xx responses and breadcrumbs are not failures. Peek and the new-failure signal both use this definition. Every badge that counts failures, the bubble's included, uses the error status colour, never the host accent.

**Bubble peek.** Press and hold the bubble for the long-press time without moving: a card opens beside it with the last 3 failures, newest first, merged across calls and crashes by time. Each row is a status tile and one line: the tile holds the status code (`ERR` for a call that threw) or, for a crash, error or exit, an error glyph (a warning glyph for a freeze), in the error tone (`dangerSubtle` fill, `dangerText`); the line reads `POST /cart` or `Crash: IllegalStateException`. With no failures the card says "No failures yet". The card wears Bugeye's own look and theme, light or dark, not the host's: the surface colour, 16 dp (pt) corners, the card depth (a soft shadow in light, a hairline border in dark) and the Onest font. The highlighted row takes the accent tint of a selected pill: `accentSubtle` fill and `accentText` line. One light haptic when the card opens. Keeping the finger down and sliding onto a row highlights it; lifting on a row opens that item's detail in the panel. Lifting anywhere else, or cancelling the touch, closes the card and does nothing. A plain tap still opens the panel at Home.

**Drag to hide.** Long press no longer hides the bubble. After 300 ms of dragging, a circular x target fades in at the bottom centre. Within 64 dp (pt) of it the bubble snaps onto the target with one tick haptic and leaving that range releases it. Dropping on the target hides the bubble until the app restarts; dropping anywhere else lands it on the nearest edge as usual. The target is never shown while the bubble rests. It is a dark neutral disc in both themes (near-black at about 92 % with a white x and a faint white rim) and never turns red; while it holds the bubble it grows a little and its rim brightens. The bubble always draws above the target, so the x never shows through it. The bubble comes back on the next app launch; hiding is never saved. Assistive technology gets a "Hide until restart" action instead of the drag.

**Landing edge.** On release the bubble carries the fling's momentum on both axes, like picture-in-picture video. It projects the landing point, `(x, y) + 0.2 s * velocity`, and settles on the side nearest the projected x, at the projected height clamped inside the safe area, not at the release point.

**Bubble colour and signal.** The bubble uses the host app's resolved accent. When a failure is recorded while the panel is closed, the ring eases to the error colour and a count badge ("9+" past 9) pops in once; nothing loops, no haptic. Opening the panel clears it. 4xx responses never signal.

**New rows.** When rows arrive on a live list (Network, Events) and the list is at the top, they fold in: each new row's height grows from zero on the spatial spring while it fades in (about 150 ms), and the rows below move down to make room. Under Reduce Motion they appear at once. When the user has scrolled down, the list holds still and a pill "↑ n new" shows, where n counts rows that arrived since the user left the top. Tapping the pill scrolls to the top and clears it, as does scrolling back to the top. Bursts update the list at most about 4 times a second.

**Copy.** Every Copy control turns into a check with "Copied" in place for 1.2 s, then reverts. A control with no visible label (a share menu) shows the check on its icon. One light confirm haptic, announced as "Copied" to screen readers. No toast.

**Transitions.** Going deeper slides the next screen in from the trailing edge with a fade; going back reverses it, and the list below keeps its scroll position. Segmented controls and filter chips glide their selection. A disclosure rotates its chevron and unfolds its children, and past 50 children it opens instantly. A call's status roll happens only when that row's state changes, never on scroll.

## Versioning policy

- **Additive changes keep v1**: new optional fields, new enum values for readers that already treat unknown values defensively, new files in a bundle. Readers ignore what they do not know. A reader meeting an unknown enum value treats the record as unreadable only if it cannot ignore it (skip the record, rule 3).
- **Breaking changes bump `version` to 2** (removed or renamed fields, changed meaning, new required fields). A v2 reader must keep reading v1; a v1 reader follows reader rule 1 and leaves v2 files alone.
- Each document type is versioned independently through its own envelope.
