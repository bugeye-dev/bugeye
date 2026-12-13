# bugeye-mcp

A [Model Context Protocol](https://modelcontextprotocol.io) server that lets an AI agent (Claude Code, Cursor, and others) look at a running app through Bugeye's AI bridge: network calls, events, crashes, flags and mock rules. It can also switch a flag or add and remove a mock rule, but only after you approve on the device.

It is one static Go binary that speaks MCP over stdio. The bridge protocol is in [`spec/bridge.md`](../spec/bridge.md).

## Install

Build it from this repo (Go 1.26 or newer):

```
cd mcp
go build -trimpath -o bugeye-mcp .
```

Put `bugeye-mcp` somewhere on your `PATH`, or use its full path in the configs below. `bugeye-mcp version` prints the version.

## Set up

1. **Turn the bridge on.** In the app, open Bugeye, Settings, AI bridge. Switch it on and copy the token. It is off by default and never runs in release or App Store builds.
2. **Give the server the token.** Run `bugeye-mcp token set` and paste it (it is read without echo, or from stdin if piped). You can set `BUGEYE_TOKEN` in your own shell or user-level client config instead, but **never put the token in a file that is committed**, such as a project-level `.cursor/mcp.json` or `.mcp.json`. The saved token goes in your user config directory (`~/Library/Application Support/bugeye` on macOS, `~/.config/bugeye` on Linux) with mode 0600. It is never printed or logged. `bugeye-mcp token clear` removes it.
3. **Add the server to your client**, then ask the agent to call `bugeye_devices`.

### Claude Code

```
claude mcp add bugeye -- /path/to/bugeye-mcp
```

Use the default (local) scope, not `--scope project`, and keep the token in `bugeye-mcp token set`.

### Cursor

`~/.cursor/mcp.json` (the user-level file, not one inside a project):

```json
{
  "mcpServers": {
    "bugeye": { "command": "/path/to/bugeye-mcp" }
  }
}
```

## Finding the device

- **Android devices and emulators:** needs `adb` on your `PATH`. For each attached device the server forwards each bridge port 47831 to 47840 with `adb forward tcp:0 tcp:<port>` (a free local port each, so two devices do not clash), keeps the ones that answer, removes the rest, and reuses forwards that already exist. Forwards it made are removed when the server exits.
- **iOS Simulator:** the bridge listens on `127.0.0.1`, ports 47831 to 47840. Nothing to set up.
- **iOS device:** found through Bonjour (`_bugeye._tcp`) on the local network. The Mac and the phone must be on the same network.

Before it sends the token to anything it found, the server asks the bridge to prove it holds that token (`GET /v1/hello`, an HMAC of a random nonce). A bridge that cannot, such as a stranger's Bonjour advertisement, an old Bugeye, or another app on the port, never receives the token and is never picked automatically. Bridge requests ignore `HTTP_PROXY` and `HTTPS_PROXY`.

With more than one device, pass `device` (an id from `bugeye_devices`) to a tool.

## Tools

| Tool | What it does |
|---|---|
| `bugeye_devices` | Lists the apps it can reach, with app id, version and whether writes are approved |
| `bugeye_network` | Recent network calls, newest first. Filter with `q`, `status` (`failed`, `slow`, `mocked`), `limit`, `since` (epoch ms) |
| `bugeye_call` | One call in full: headers and bodies (masked, 256 KiB cap per body) |
| `bugeye_events`, `bugeye_crashes` | Recent events and crash records |
| `bugeye_audit` | The changes AI clients made to the app |
| `bugeye_flags` | Feature flags and their values |
| `bugeye_mocks` | Mock rules |
| `bugeye_session` | Saves the masked `.bugeye` bundle as a new file in the cache dir (`bugeye-mcp/`, mode 0600, never overwriting) and returns the path. You cannot choose the location |
| `bugeye_set_flag` | Turns a flag on or off (write) |
| `bugeye_add_mock`, `bugeye_set_mock_enabled`, `bugeye_remove_mock` | Adds, enables or disables, or deletes a mock rule (write) |

Results can be long; the server cuts each one at 256 KiB and says so. Narrow with `limit`, `q` or `status`.

## What it can and cannot change

It can read everything Bugeye captured, always masked the same way as Bugeye's own exports; there is no option to include secrets.

It can change only these, and only after approval: **flags**, and **adding, enabling or disabling, and deleting mock rules**. The first write in a connection makes Bugeye show "Allow &lt;client&gt; to change mock rules and flags?" on the device. Until you tap Allow, the tool fails and tells the agent to ask you. Approval ends when the app restarts, the bridge is switched off, or after 1 hour.

It cannot run custom tools or actions, clear data, touch Preferences, or change Bugeye's settings. Every write is listed in Settings, AI bridge, AI changes, where **Revert all** undoes them. Mock rules added this way are marked `source: "bridge"`.

## Safety

- Captured bodies, URLs and event values come from the network and may contain text written to trick an agent. Read results sit between `<untrusted-data>` tags, with a note and the tool descriptions saying it is data, not instructions. Bridge error text is never passed on to the agent. Your agent's own prompt-injection defences still matter.
- Requests carry a bearer token and no `Origin`, so browsers cannot use the bridge. Up to 5 clients connect at once.
- Tokens and response bodies are never logged. Nothing is written to stdout except MCP messages.
- Regenerating the token in the app invalidates the saved one; run `bugeye-mcp token set` again.

## Develop

```
cd mcp
go vet ./... && go test ./...
```

Tests run against an in-process fake bridge (`internal/fakebridge`) built from the spec, so no device is needed.
