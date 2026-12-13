# AI bridge v1

A debug-only local server inside the app, so an AI agent (through the `mcp/` server) can read the running app and make a few safe changes. Off by default.

## Rules

- **Off by default.** A switch in Bugeye Settings, "AI bridge", turns it on. Optional config default `aiBridge = false`. Never runs where Bugeye itself is refused (release builds, App Store builds).
- **Transport.** HTTP/1.1, JSON, UTF-8, under `/v1`. Android and the iOS Simulator bind `127.0.0.1` only; Android is reached with `adb forward`. An iOS device listens on the local network and advertises Bonjour `_bugeye._tcp`. Default port 47831; if busy try up to 47840. `GET /v1/info` says which.
- **Auth.** Every request carries `Authorization: Bearer <token>`. The token is 32 random bytes, base64url, made when the bridge is first turned on, stored in the Bugeye directory, shown in Settings with Copy and Regenerate. Constant-time compare. Requests with an `Origin` header are refused (no browser access). Max 5 clients.
- **Always masked.** Responses use the spec's masking rule. There is no option to include secrets.
- **Reads need only the token.** While a client is connected, Bugeye shows an "AI connected" chip.
- **Writes need approval.** The first write in a connection shows an on-device prompt, "Allow <client> to change mock rules and flags?". Until approved a write returns `403 approval_required`. Approval ends when the app restarts, the bridge is turned off, or after 1 hour.
- **Safe writes only:** switch a flag, add, enable/disable or delete a mock rule. Nothing else: no custom tools or actions, no clearing data, no Preferences, no settings. Mock rules added over the bridge are marked `source: "bridge"`.
- **Audit.** Every write is recorded (time, client name, action, target) and listed in Settings → AI bridge → "AI changes", with **Revert all** (restores the flags and removes/restores the rules it touched).
- **Untrusted data.** Bodies and event values come from the network; every list/get result carries `"untrusted": true` for fields holding captured text, and the MCP server says so in its tool descriptions.

## Endpoints

| | |
|---|---|
| `GET /v1/info` | `{bridge:1, platform, appId, appVersion, bugeyeVersion, device, writesApproved}` |
| `GET /v1/network?limit&q&status=failed\|slow\|mocked&since` | newest first, summaries `{id, method, url, status, durationMs, mocked, timestamp}`; `limit` default 50, max 200 |
| `GET /v1/network/{id}` | one call as a spec `exchange` (masked bodies, 256 KiB cap per body, `truncated` flag) |
| `GET /v1/events?limit&q&since` | spec `event` records |
| `GET /v1/crashes?limit` | spec crash-log records |
| `GET /v1/flags` | spec flag list with current values |
| `PUT /v1/flags/{key}` | body `{enabled}` (write) |
| `GET /v1/mocks` | spec mock rules |
| `POST /v1/mocks` | body is one spec mock rule (write); returns it with its id |
| `PATCH /v1/mocks/{id}` | body `{enabled}` (write) |
| `DELETE /v1/mocks/{id}` | (write) |
| `GET /v1/session` | the masked `.bugeye` bundle, `application/zip` |
| `GET /v1/audit` | the AI changes list |

**Reply shapes.** Lists return `{"items":[...],"untrusted":true}` (`/network`, `/events`, `/crashes`, `/flags`, `/mocks`, `/audit`). `/network/{id}` returns the spec `exchange` object plus `"untrusted":true`. `/info`, writes and errors return plain objects; a write returns the changed item. `since` is epoch milliseconds. Android listens on the first free port of 47831-47840; the MCP server probes that whole range.

Client name comes from header `X-Bugeye-Client` (shown in the prompt, max 40 chars). Errors: `{"error":{"code","message"}}` with codes `unauthorized`, `forbidden_origin`, `approval_required`, `not_found`, `bad_request`, `too_many_clients`, `bridge_off`. Anything not listed is `404`.

## MCP server (`mcp/`, Go, stdio)

Finds the app: `adb forward` for Android devices/emulators, loopback for iOS simulators, Bonjour for iOS devices. The token comes from `BUGEYE_TOKEN` or `bugeye-mcp token set` (kept in the user config dir, mode 0600). Tools: `bugeye_devices`, `bugeye_network` (list/filter), `bugeye_call`, `bugeye_events`, `bugeye_crashes`, `bugeye_flags`, `bugeye_set_flag`, `bugeye_mocks`, `bugeye_add_mock`, `bugeye_set_mock_enabled`, `bugeye_remove_mock`, `bugeye_audit`, `bugeye_session` (saves the zip to a file and returns its path). Write tools say in their description that the user must approve on the device. One static binary, no runtime.

## Details both platforms follow

- **Network summary:** `{id, method, url, status, durationMs, mocked, timestamp}`. `status` is null with no response; `timestamp` is the start time; `since` filters on it. `slow` means 1 s or more. `q` is a case-insensitive substring of url, method, host or status, matched on the masked data. `limit` defaults to 50, max 200; a bad `limit`, `since` or `status` is `400 bad_request`.
- **Flag item:** `{key, title, description?, defaultValue, enabled}`.
- **Audit entry:** `{id, timestamp, client, action, target, detail, reverted}`; actions `setFlag`, `addMock`, `enableMock`, `disableMock`, `deleteMock`. Revert all marks entries `reverted` and restores a flag to "no override".
- **Writes return the changed item:** PUT flag gives the flag; POST mock gives `201` and the rule (a valid unused `id` from the client is kept, else generated; a bad or duplicate id is `400`); PATCH gives the rule; DELETE gives the removed rule. Rules are returned masked, always `source:"bridge"`, at most 50 bridge rules. `mock-rules.json` may carry the optional string `source`.
- **Bodies** over 256 KiB are cut and marked `truncated:true`. Crash text gets an extra free-text masking pass.
- **Clients:** a client is a distinct `X-Bugeye-Client` seen in the last 30 s (default "AI agent"); the sixth gets `429 too_many_clients`. Approval is bridge-wide and ends after 1 hour, when the bridge is turned off, when the token is regenerated, and on restart. After "Don't allow", wait 10 s before prompting again.
- **Limits:** 16 KiB headers, 64 KiB body, 10 s per request, one request per connection, `Transfer-Encoding` is `501`. Token is 43 base64url characters.

## Hardening (from the security review)

- **Server proves itself first.** `GET /v1/hello?nonce=<16+ random bytes, hex>`, no token needed, returns `{"bridge":1,"proof":"<hex HMAC-SHA256(token, nonce)>"}`. The MCP server must check the proof against its stored token before sending any authenticated request, and skips a bridge whose proof is wrong. The token itself is never sent to an unproven bridge.
- **Bridge rules match masked data.** A rule with `source:"bridge"` is matched against the masked URL, query and headers, never the raw ones. A bridge rule may not match on a sensitive header or query name (`400 bad_request`). A bridge rule's `passthrough` never marks the call `mocked`.
- **Free-text masking** (crash text, network error text, `_error` in HAR) is one shared rule with vectors in `fixtures/redaction/free-text.json`, run by both platforms: a sensitive key followed by `=` or `:` masks its whole value, which runs to whitespace, `&`, `;`, `,` or a quote (an `=` inside the value stays part of it); `Bearer <token>` is masked; secrets in URL query strings are masked. `GET /v1/session` applies it to `crashes.jsonl` and HAR `_error`.
- **iOS on a device is read-only.** Over the local network (not loopback) every write is `403 writes_disabled`, because the token travels in clear. Settings says so. The listener is limited to Wi-Fi. Writes work on the Simulator and on Android.
- **Audit is never evicted.** Up to 1000 entries; after that writes return `429 audit_full`. "AI changes" and Revert all stay available when the bridge is switched off.
- **Time and hosts.** Approval expiry uses a monotonic clock. A request whose `Host` is not loopback, an IP address or `*.local` is `400 bad_request`.
- **Same everywhere.** `/v1/flags` has `untrusted:true` and no extra fields. `/v1/info` is `{bridge, platform, appId, appName, appVersion?, appBuild?, bugeyeVersion, device:{platform, osVersion, model, name?}, port, writesApproved}`. Handler failures are `500 internal_error`. `/v1/session` contains no `app-data.json`. Regenerating the token disconnects clients and cancels any open prompt. Revert all restores a flag to its value before the AI change. `status` matches the exact code. Oversized binary bodies are cut like text, with `truncated:true`.
- **MCP server:** `bugeye_session` has no `path` argument; it writes a new file with a generated name under the user cache dir `bugeye-mcp/`, mode 0600, and never overwrites. Requests ignore `HTTP(S)_PROXY`.
