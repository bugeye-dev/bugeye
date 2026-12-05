# Migration to spec v1

For M2 implementers. "Today" is the code in this repo before M2. Ids: Android `Long` counters are replaced by generated UUID strings on first migration (the old ids were reassigned on every load, so nothing depends on them). Android `...Millis` instants and iOS `Date` (stored as epoch ms) both become integer epoch ms.

## On-disk names

| Store | Android today | iOS today | Spec |
|---|---|---|---|
| Mock rules | SharedPreferences `bugeye_mocks`, key `rules` (JSON array string) | UserDefaults `bugeye.mockRules` (`bugeye.mockRules.uitest` in UI tests), JSON `Data` | `bugeye/mock-rules.json` |
| Crashes | `filesDir/bugeye_crashes.jsonl` | `Application Support/bugeye_exceptions.jsonl` | `bugeye/crashes.jsonl` |
| Web trail | `filesDir/bugeye_web_trail.json` (array) | `Application Support/bugeye_webviews.json` (array) | `bugeye/web-trail.json` |
| Launch stats | `filesDir/bugeye_launch_stats.json` (map) | `Application Support/bugeye_benchmarks.json` (map) | `bugeye/launch-stats.json` |
| Flags | SharedPreferences `bugeye_flags`, keys `enabled` and `disabled` (string sets of keys) | UserDefaults `bugeye.flag.<key>` (Bool) | `bugeye/flags.json` |
| Exit watch (iOS) | | `bugeye_session.json` | not part of the spec; keep as internal state |

Migration procedure: on first launch with the spec build, if the new file does not exist and the old store does, convert, write the new file atomically, then delete the old store. If conversion fails, leave the old store in place and start empty (do not retry forever). Exception for stores that may hold secrets (the legacy web trail): once the new file exists, delete the legacy file on every start, even if an earlier delete failed, so an old token file cannot linger.

Never delete data that was not converted. A platform may set such data aside instead of leaving it in the old store: Android moves a leftover legacy crash or launch file to `legacy-<name>` in its no-backup directory, and saves mock rules that failed conversion to `mock-rules.unconverted.json` before clearing the old preference; iOS keeps the old mock rule list in place. Readers ignore set-aside files.

## exchange (not persisted today)

| Spec | Android today | iOS today |
|---|---|---|
| `id` | `id: Long` | `id: UUID` |
| `startedAt` | `startedAtMillis` | `startedAt: Date` |
| `durationMs` | `durationMillis` (omit while in flight) | `durationMs: Int?` |
| `state` | derived (`inFlight` if no response or error; `failed` if `error != null`; else `completed`; `isFailure` for HTTP >= 400 is NOT `failed`) | `State` |
| `request.method` | `method` (uppercase it) | `method` |
| `request.url` | `url` | `url` |
| `host`, `path` | dropped (derive from `url`). Android `path` had no query; iOS `path` had it | dropped |
| `request.headers` | `Map<String,String>` to ordered pairs | `[String:String]` to ordered pairs |
| `request.body` | `BodyCapture`: `Absent` to `absent`; `Captured(content, byteCount)` to `captured` (`text`, `byteCount`); `TooLarge(n)` to `tooLarge`; `NotReadable(reason)` to `notReadable` | `PayloadState`: `absent`, `captured(text, bytes)`, `tooLarge(bytes)`, `notReadable(reason)` (same mapping) |
| `response.status` | `responseCode` | `statusCode` |
| `response.statusText` | `responseMessage` | none |
| `response.headers`, `response.body` | `Map`, `BodyCapture` | `[String:String]`, `PayloadState` |
| `error` | `error` | `errorDescription` |
| `mock.ruleId` / `ruleName` | none (`mocked: Boolean` only) | `mockRuleId` / `mockRuleName` |
| `mock.action` | none | `.mock` to `respond`; `.fail` to `fail`; passthrough to `passthrough` (iOS: `mockReachedNetwork` true means `passthrough`) |
| `mock.delayMs` | none | `injectedLatencyMs` |
| `redirectHop` | none | `isRedirectHop` |
| (none) | `mocked` | `responseBytes` (becomes `response.body.byteCount`) |
New states `truncated`, `incomplete`, `binary`, `pending` are produced only by new capture code.

## mock-rules

| Spec | Android today (`MockRule`) | iOS today (`MockRule`) |
|---|---|---|
| `id` | `id: String` (keep if it is a UUID, else generate) | `id: UUID` |
| `name` | `label` | `name` |
| `enabled` | `enabled` (default true) | `enabled` |
| `match.method` | `method` (null = any; uppercase) | `method` (nil or empty = any) |
| `match.url.type` | `matchType` `CONTAINS` to `contains`, `REGEX` to `regex` | `isRegex` false to `contains`, true to `regex` |
| `match.url.value` | `pattern` | `pattern` (trimmed) |
| `match.url.caseSensitive` | omit (old behaviour was case-insensitive = spec default) | omit |
| `action` | `failWithError != null` to `{type: fail, ...}` (below); else `{type: respond, status: responseCode, headers: [Content-Type: contentType], body: responseBody}` | `.mock(statusCode, contentType, body)` to `respond` with `headers: [Content-Type: contentType]`; `.fail` to `fail`; `.passthrough` to `passthrough` |
| `action.error` | `failWithError` free text: map known words (`timeout`, `offline`, ...) to the enum, else `custom` with `message` = the text | `.fail` to `connectionLost`; `failureMessage` to `message` (if present use `custom` with the message instead) |
| `delayMs` | `delayMillis` | `latencyMs` |

Old files had "no implicit Content-Type" violated: the old `contentType` field becomes an explicit header during migration, so behaviour is preserved. iOS action JSON (Swift synthesized enum encoding) is not the spec shape; decode it with a legacy decoder. Old Android keys: `id, label, enabled, method, matchType, pattern, responseCode, responseBody, contentType, delayMillis, failWithError`. Old iOS keys: `id, name, enabled, method, pattern, isRegex, action, latencyMs, failureMessage`.

## event (not persisted; export JSON changes)

| Spec | Android today | iOS today |
|---|---|---|
| `id` | `id: Long` | `EventEntry.id` / `SdkEvent.id` (UUID) |
| `timestamp` | `timestampMillis` | `timestamp` |
| `name` | `declaredName` | `name` |
| `properties` | `declaredProperties` (strings today; keep types when available) | `properties` |
| `deliveries[].sentName` | `sentName` | none |
| `deliveries[].sentProperties` | `sentProperties` | none |
| `deliveries[].destination` | `destinations[i]` | `deliveries[i].destination` |
| `deliveries[].status` | derived | `status` |
| `deliveries[].droppedKeys` | `droppedProperties` | `droppedKeys` |
| `deliveries[].notes` | none | `notes` |
| `category` | `category` | `kind` (omit when `"event"`) |
| `source` | `app` | `app`; SDK events: `SdkEvent.sdk` |
| `meta` | none | SDK extras: `distinctId`, `uuid`, `isAutomatic` to `meta.distinctId`, `meta.uuid`, `meta.isAutomatic`; `group` dropped |
| old "Copy JSON" keys | `declaredName, sentName, wasRenamed, category, destinations, when, sentProperties, declaredProperties, droppedProperties` | `kind, name, when, properties, deliveries[{destination,status,notes,droppedProperties}]`; SdkEvent: `sdk, event, time, properties, distinct_id, uuid` |

## crash-log

| Spec | Android today | iOS today |
|---|---|---|
| `id` | `id: Long` (reassigned on load) | `id: UUID` (keep) |
| `timestamp` | `timestampMillis` | `timestamp` |
| `kind` | `UNCAUGHT`, `HANDLED`, `BREADCRUMB` to `uncaught`, `handledError`, `breadcrumb` | `UNCAUGHT`, `CRASH`, `HANDLED`, `DIAGNOSTIC`, `BREADCRUMB`, `FREEZE`, `KILLED` to `uncaught`, `crash`, `handledError`, `diagnostic`, `breadcrumb`, `hang`, `abnormalExit` |
| `type`, `message`, `stackTrace` | same names | same names |
| `thread` | `threadName` | `threadName` |
| `details` | none; migrate old `outcome` to `details.outcome` (`suppressed`, `fatal`, `reported`, lowercase; omit for `NONE`) | `details` |
| outcome | stored (`SUPPRESSED/FATAL/REPORTED/NONE`); now derived from `kind`; keep writing `details.outcome` only for `suppressed` if the UI needs it | derived (unchanged) |

Old files are JSONL without a header: write the new file with the header line first, oldest record first. Unknown old `kind` values become `handledError` (Android's previous fallback).

## flags

| Spec | Android today | iOS today |
|---|---|---|
| `key` | `key` | `key` |
| `title` | `title` | `title` |
| `description` | `description` | `summary` |
| `defaultValue` | `defaultEnabled` | `defaultValue` |
| `note` | none | `appliesWhen` |
| `overrides[key]` | each key in the `enabled` set to `true`, each key in the `disabled` set to `false` (so a default-on flag switched off by hand stays off) | each stored `bugeye.flag.<key>` Bool to `overrides[key]` |

## link

| Spec | Android today | iOS today |
|---|---|---|
| `title` | `label` | `title` |
| `url` | `uri` | `url` |
| `group` | none | none |

## web-trail

| Spec | Android today | iOS today |
|---|---|---|
| `id` | `id: Long` | `id: UUID` |
| `startedAt` | `timestampMillis` | `startedAt` |
| `title` | `title` (omit when empty) | `title` |
| `requestedUrl` | `requestedUrl` | `requestedURL` (key renamed) |
| (dropped) | `loadedUrl` (use last navigation) | derived `currentURL` |
| `attributes` | `attributes` | none |
| (never written) | `authToken`, `payload` | `authToken` |
| `storage[].op` | `set` for each entry; key `"localStorage.clear()"` to `clear` (drop key and value) | `operation` |
| `storage[].key`, `value`, `timestamp` | `key`, `value`, `timestampMillis` | `key`, `value`, `timestamp` |
| `navigations[].url`, `timestamp` | `url`, `timestampMillis` | `url`, `timestamp` |
| `navigations[].phase` | `STARTED`, `FINISHED`, `REDIRECT`, `BLOCKED`, `HISTORY` to `started`, `finished`, `redirected`, `blocked`, `historyUpdated` | `requested`, `committed`, `finished`, `openedInSafari` to `started`, `committed`, `finished`, `openedExternally` |

Old files are a bare array; wrap it as `{format, version, visits}`. Drop any stored `authToken`/`payload`. Re-mask storage values by key when migrating.

## launch-stats

| Spec | Android today | iOS today |
|---|---|---|
| shape | map `METRIC -> [samples]`, newest first | same, keyed by raw metric |
| `samples[].metric` | `COLD_START`, `WARM_START`, `HOT_START`, `PRIMARY_CONTENT`, `SECONDARY_CONTENT` to `coldStart`, `warmStart`, `hotStart`, `fullyDrawn`, `milestone` (`name: "secondaryContent"`) | `COLD_START`, `HOT_START`, `FULLY_DRAWN` to `coldStart`, `hotStart`, `fullyDrawn` |
| `durationMs` | `durationMillis` | `durationMs` |
| `timestamp` | `timestampMillis` | `timestamp` |
| `prewarmed` | none | `prewarmed` (omit when false) |

Flatten the map and sort oldest first.
