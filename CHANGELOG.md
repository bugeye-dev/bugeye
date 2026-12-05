# Changelog

All notable changes to this project are documented here.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project follows [Semantic Versioning](https://semver.org/). Before 1.0, a minor release may include breaking changes. Both platforms share one version.

## [Unreleased]

### Added

- Shared data spec v1 in `spec/`: JSON Schemas, valid and invalid fixtures, redaction test vectors, HAR 1.2 mapping and a validator script.
- Android: modular build with `:bugeye-api`, `:bugeye`, `:bugeye-okhttp` and a sample app.
- iOS: Swift package at the repository root, so Bugeye installs by URL and version tag.
- iOS: Bugeye refuses to start in App Store builds unless `BugeyeConfig.shared.allowsAppStoreBuilds` is set.
- iOS: works in apps that do not use scenes.
- Contributor docs, security policy, code of conduct and CI.

### Changed

- iOS and Android now share one redaction rule, so secrets are masked the same way in copies and exports.

### Fixed

- Android: streaming responses are captured without breaking the app's stream.
- Android: secrets are masked in exports.
- Android: real crashes are kept when the crash log is full.
- Android: every `WebViewClient` callback is forwarded to the app.
- Android: the tools activity is no longer exported.
- Android: `lintDebug` passes.
- iOS: secrets are masked in exports, and web tokens are kept off disk.
- iOS: handled errors are recorded as errors, and real crashes are kept.
- iOS: WebSockets are left alone, and authentication challenges are forwarded to the app.

[Unreleased]: https://github.com/bugeye-dev/bugeye/commits/main
