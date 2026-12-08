# HAR 1.2 mapping

`network.har` in a session bundle is a HAR 1.2 file (`{"log": {...}}`) that opens in Chrome DevTools, Charles, Proxyman and Postman. One spec `exchange` becomes one `log.entries[]` item. Exports are masked first (see README, Redaction); the HAR carries the masked values.

## Log

| HAR | Value |
|---|---|
| `log.version` | `"1.2"` |
| `log.creator` | `{"name": "Bugeye", "version": <bugeyeVersion>}` |
| `log.entries` | exchanges ordered by `startedAt` ascending |
| `log.pages` | omitted (optional) |

## Entry

| HAR field | From exchange |
|---|---|
| `startedDateTime` | `startedAt` as ISO 8601 UTC with milliseconds, e.g. `2026-12-05T10:40:00.000Z` |
| `time` | `durationMs`; `0` while `inFlight`. A call whose response headers arrived but whose body is still streaming is still `inFlight` in a HAR (status `0`, no `response` content). |
| `request.method` | `request.method` |
| `request.url` | `request.url` |
| `request.httpVersion` | `"unknown"` (not captured) |
| `request.headers` | `request.headers` as-is (`name`, `value`, order and duplicates kept) |
| `request.cookies` | parsed from every `Cookie` header: `name=value` pairs split on `;` |
| `request.queryString` | parsed from the query of `request.url`: `[{name, value}]` in order, percent-decoded (`+` stays `+`, as in mock-rule matching); `[]` if none |
| `request.postData` | present unless the request body state is `absent`, `pending`, `tooLarge` or `notReadable`: `{"mimeType": <Content-Type header or "">, "text": <body.text>}`; for `binary` without text it is omitted. When `encoding` is `base64` the text is the base64 string and `"_encoding": "base64"` is added. |
| `request.headersSize` | `-1` |
| `request.bodySize` | `body.byteCount` if present, else the UTF-8 length of `text`, else `-1` (`0` for `absent`) |
| `response.status` | `response.status`; `0` when there is no response |
| `response.statusText` | `response.statusText` as received, else the standard reason phrase for `status` (as in `README.md`), `""` when there is no response |
| `response.httpVersion` | `"unknown"` |
| `response.headers` | `response.headers`, or `[]` |
| `response.cookies` | parsed from every `Set-Cookie` header (`name`, `value`; attributes `path`, `domain`, `expires`, `httpOnly`, `secure` when present) |
| `response.content.size` | `body.byteCount` if present, else the UTF-8 length of `text`, else `0` |
| `response.content.mimeType` | `Content-Type` response header (parameters kept), else `"x-unknown"` |
| `response.content.text` | `body.text` when present |
| `response.content.encoding` | `"base64"` only when `body.encoding` is `base64` |
| `response.redirectURL` | `Location` response header, else `""` |
| `response.headersSize`, `response.bodySize` | `headersSize` is `-1`. `bodySize` is `byteCount` when known, `0` when the response has no body, and `-1` when the size is unknown (no response, or a body that was not read) |
| `response._error` | `error` when `failed` (Chrome DevTools convention) |
| `cache` | `{}` |
| `timings` | `{"blocked": -1, "dns": -1, "connect": -1, "ssl": -1, "send": 0, "wait": timeToHeadersMs, "receive": durationMs - timeToHeadersMs}`. Without a time to headers, `wait` is `durationMs` and `receive` is `0`. All three of `send`, `wait`, `receive` are `0` while in flight. Unknown phases are `-1`. `time` equals the sum of the non-negative phases. iOS reports headers only with the first body bytes, so its `wait` can include part of the download. |

## Masked exports

When an export is masked, every `Cookie` and `Set-Cookie` value in `cookies` is `••••` (the headers are sensitive as a whole), alongside the header, URL and body masking from the README.

## `_bugeye` (custom, ignored by other tools)

```json
"_bugeye": {
  "id": "<exchange id>",
  "state": "inFlight|completed|failed",
  "mock": { "ruleId": "...", "ruleName": "...", "action": "respond", "delayMs": 0 },
  "redirectHop": true,
  "requestBodyState":  { "state": "truncated", "byteCount": 300000, "reason": "..." },
  "responseBodyState": { "state": "captured" }
}
```

`mock` and `redirectHop` are omitted when absent. `requestBodyState` and `responseBodyState` are the body-capture object **without `text` and `encoding`** (those live in `postData`/`content`), so `reason` and `byteCount` survive a round trip. The response body state is `{"state": "absent"}` when there is no response.

## Always filled (required HAR 1.2 fields)

`log.version`, `log.creator.{name,version}`, `log.entries`; per entry `startedDateTime`, `time`, `request.{method,url,httpVersion,cookies,headers,queryString,headersSize,bodySize}`, `response.{status,statusText,httpVersion,cookies,headers,content.{size,mimeType},redirectURL,headersSize,bodySize}`, `cache`, `timings.{send,wait,receive}`. `postData` and `content.text` are optional in HAR and written only when captured. Chrome, Charles, Proxyman and Postman need exactly these.

## Import (HAR to exchange)

Used by agents and tests. `id` from `_bugeye.id` or a new UUID; `startedAt` parsed from `startedDateTime`; `durationMs` from `time` when `>= 0`; `state` from `_bugeye.state`, else `failed` when `response.status` is `0` with `_error`, else `completed`; body state from `_bugeye.*BodyState` merged with `postData`/`content`, else `captured` when text exists, else `absent`.

Notes on `_bugeye`: the `requestBodyState`/`responseBodyState` objects may carry `byteCount` (and `reason`) whenever known, in every state. `mock.ruleId` is written whenever the rule is known. `mock.action` is the action that was applied; a platform that does not record it may derive it (passthrough if the call reached the network, fail if it failed, else respond).
