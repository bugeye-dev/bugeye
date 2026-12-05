# Security policy

## Release safety is the promise

Bugeye is a debug tool. It must never run in, or leak from, a production app by accident.

- **Android:** add the runtime with `debugImplementation`. It also refuses to start in a non-debuggable build unless the app opts in with the manifest meta-data `dev.bugeye.allowInReleaseBuilds`.
- **iOS:** Bugeye refuses to start in App Store builds unless the app sets `BugeyeConfig.shared.allowsAppStoreBuilds = true`.
- **Secrets are masked** in everything copied or exported (tokens, passwords, cookies, auth headers and similar).

A way around any of these without the app opting in is a vulnerability.

## Supported versions

Only the latest 0.x release gets security fixes. Upgrade to the newest release before reporting, if you can.

## Reporting a vulnerability

Do not open a public issue.

1. Use GitHub private vulnerability reporting: the **Report a vulnerability** button under the repository's Security tab (https://github.com/bugeye-dev/bugeye/security/advisories/new).
2. If that is not possible, email **security@bugeye.dev**.

Please include the platform, Bugeye version, what you found, and steps or a sample to reproduce it. We aim to acknowledge a report within 3 days and to share a fix or disclosure plan within 30 days. We will credit you in the advisory unless you prefer not to be named.

## What counts as a vulnerability

For a debug tool, these matter most:

- Secrets reaching disk, logs, backups or shared files unmasked (including through exports, copy actions, crash logs or web tokens).
- Bugeye running, or exposing its UI or data, in a release or App Store build without the app's opt-in.
- An exported Android component, deep link or intent that lets another app read Bugeye data or drive Bugeye.
- Data leaving the device without the developer asking for it.
- A way for a malicious page, server response or imported file to run code or read data through Bugeye.

Not vulnerabilities: a developer deliberately enabling Bugeye in a release build, or seeing unmasked data in a debug build on their own device when masking was switched off.

## Safe harbour

Good-faith research that follows this policy and avoids other people's data will not be pursued.
