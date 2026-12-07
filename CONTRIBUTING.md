# Contributing to Bugeye

Thanks for helping. Bugs, docs fixes and small features are all welcome. For anything big, open an issue or a discussion first so we agree on the direction before you spend time on it.

By taking part you agree to follow the [Code of Conduct](CODE_OF_CONDUCT.md).

## The one rule: never break the host app

Bugeye runs inside other people's apps, so it must stay out of their way.

- **Debug builds only by default.** The Android runtime is added with `debugImplementation` and refuses to start in a non-debuggable build unless the manifest meta-data `dev.bugeye.allowInReleaseBuilds` is set. iOS refuses App Store builds unless `BugeyeConfig.shared.allowsAppStoreBuilds = true`. Never weaken these checks. See [SECURITY.md](SECURITY.md).
- **Mask secrets** in everything copied, shared or exported. New data paths must use the shared redaction rule.
- **Never crash or hang the host.** Catch our own failures, do not block the main thread, and never throw out of a hook into app code.
- **Do not change app behaviour.** Network capture must pass requests, responses, streaming bodies, WebSockets and auth challenges through untouched. Forward every callback you wrap (for example every `WebViewClient` method). Keep real crashes; do not swallow the app's own errors.
- **No surprise side effects.** No extra permissions, exported components, background work or network calls without a clear reason.

## Layout

| Path | What |
|---|---|
| `android/` | Gradle build: `:bugeye-api`, `:bugeye` (runtime), `:bugeye-okhttp`, `:bugeye-datastore`, `:sample`. `android/compat-check/` is a standalone consumer app that tests the published artifacts. |
| `ios/` | Swift sources and tests. The root `Package.swift` points here. |
| `spec/` | JSON schemas and fixtures that define the shared data format. |
| `.github/` | CI, issue and PR templates. |

## Build and test

**Android** (JDK 21):

```
cd android && ./gradlew check :sample:assembleRelease publishToMavenLocal
cd compat-check && ./gradlew assembleDebug assembleRelease testDebugUnitTest
```

The compat check builds against what the first step published to Maven local, so run the two steps in order. For quick work, `./gradlew check` is enough.

**iOS** (latest Xcode), from the repo root:

```
xcodebuild test -scheme Bugeye -destination 'platform=iOS Simulator,name=iPhone 17 Pro'
```

**Android screenshots** render the Compose screens on the JVM with Roborazzi, with no emulator. Images are in `android/bugeye/src/test/screenshots`:

```
cd android
./gradlew :bugeye:verifyRoborazziDebug   # fail if a screen no longer matches its image
./gradlew :bugeye:recordRoborazziDebug   # re-record every image after an intended UI change
```

Commit the changed images with the UI change, and look at them first. A failed verify writes `*_compare.png` next to a diff under `android/bugeye/build/outputs/roborazzi`. Baselines are recorded on macOS and checked on Linux in CI, so the comparison allows faint anti-aliasing noise but not layout or colour changes. Test files extend `ScreenshotTest`.

**iOS screenshots** render the SwiftUI screens in the iOS tests with [swift-snapshot-testing](https://github.com/pointfreeco/swift-snapshot-testing), at a fixed 390×844 size, dark, in UTC and the fallback accent, so they do not depend on the simulator model. Images are in `ios/Tests/BugeyeTests/Snapshots/__Snapshots__`. Plain `xcodebuild test` verifies them. After an intended UI change, record again, which reports each test as failed once because it wrote a new image, then run the tests normally:

```
TEST_RUNNER_SNAPSHOT_RECORD=1 xcodebuild test -scheme Bugeye -destination 'platform=iOS Simulator,name=iPhone 17 Pro'
```

Commit the changed images with the UI change, and look at them first. Test files extend `SnapshotTestCase`. Images are compared at 98% perceptual precision, so faint anti-aliasing differences between Xcode or runtime versions pass, but a changed word, colour or layout fails.

**Spec:**

```
pip install jsonschema
python3 spec/tools/validate.py
```

CI runs the same commands, limited to the parts you changed.

## Both platforms ship together

A feature lands on Android and iOS in the same release, with the same behaviour and the same data format. If you only work on one platform, say so in the issue or PR and we will help with the other, or agree to split the work.

If a feature changes stored or exported data, **change `spec/` first** (schema, fixtures, tests), then implement it on both platforms against it.

## Commits and pull requests

- **Sign off every commit** with `git commit -s`. This adds a `Signed-off-by` line and certifies the [Developer Certificate of Origin](https://developercertificate.org/). There is no CLA. To fix a missed sign-off: `git commit --amend -s` or `git rebase --signoff main`.
- **PR title** follows [Conventional Commits](https://www.conventionalcommits.org/): `type(scope): summary`. Types: `feat`, `fix`, `docs`, `refactor`, `test`, `build`, `ci`, `chore`. Scopes: `android`, `ios`, `spec`. Example: `fix(ios): mask cookies in HAR export`. We squash merge, so the title becomes the commit message.
- Keep PRs focused. Add or update tests. Add a line to `CHANGELOG.md` under `Unreleased` for user-visible changes. Include screenshots for UI changes.

## Code style

- **Kotlin:** formatted with ktlint (Android Studio style) through Spotless. Fix with `./gradlew spotlessApply` in `android/`. CI runs `spotlessCheck`. Rules are in `.editorconfig`.
- **Swift:** formatted with `swift-format`, which ships with Xcode. Fix with `swift format --in-place --recursive ios Package.swift`. CI runs `swift format lint --strict --recursive ios Package.swift`. Config is in `.swift-format`.
- Reformat-only commits go in `.git-blame-ignore-revs` so blame keeps pointing at real changes.

Comments: write one only when the code can't say why. A platform quirk, a spec rule, an ordering that matters. Keep it to a line and write it like you'd explain it to a teammate. Don't describe what the code does; name things well instead. Public API gets a one-line doc, plus a second line if there's a real gotcha like threading.

## API changes

Android libraries use `explicitApi()`, so every public declaration needs an explicit visibility and type. Keep the public surface small; use internal APIs wherever you can. If you change the public API, update the ABI dump (`./gradlew apiDump`) and commit the changed `api/*.api` files. Reviewers read the dump diff. Before 1.0 a minor release may break the API, but breaking changes need a reason and a CHANGELOG entry.

## Adding a new tool

A plugin API is coming in 0.x. Until then, open an issue describing the tool and the two platforms' approach before writing code.

## Good first issues

Look for issues labelled [good first issue](https://github.com/bugeye-dev/bugeye/labels/good%20first%20issue). Each one points at the files to start with. Comment on the issue to claim it. Questions are welcome in [Discussions](https://github.com/bugeye-dev/bugeye/discussions).

## Security

Report vulnerabilities privately; see [SECURITY.md](SECURITY.md).
