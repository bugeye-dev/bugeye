# Releasing

Maintainer checklist. Android goes to Maven Central; iOS is the git tag itself.

## One-time setup

1. Create a [Central Portal](https://central.sonatype.com) account.
2. Add the namespace `io.github.bugeye-dev`. The portal gives a verification key: create a temporary public repository in the `bugeye-dev` org named exactly that key, then verify. Delete the repository afterwards.
3. Generate a user token in the portal (Account, Generate User Token).
4. Create a GPG key and publish its public half: `gpg --keyserver keys.openpgp.org --send-keys <KEYID>`, then confirm the email that keys.openpgp.org sends.
5. Export the private key with `gpg --export-secret-keys --armor <KEYID>`.
6. Add four repository secrets:
   - `ORG_GRADLE_PROJECT_mavenCentralUsername`: the token username
   - `ORG_GRADLE_PROJECT_mavenCentralPassword`: the token password
   - `ORG_GRADLE_PROJECT_signingInMemoryKey`: the armored private key
   - `ORG_GRADLE_PROJECT_signingInMemoryKeyPassword`: its passphrase

## Dry run

To test the secrets and signing without releasing anything, run the **Release** workflow by hand (Actions → Release → Run workflow). It uploads a throwaway `-dryrun.N` version; check it validates in the Central Portal under Deployments, then **Drop** it.

## Each release

1. Set `VERSION_NAME` in `android/gradle.properties` and `Bugeye.version` in `ios/Sources/Bugeye/core/Bugeye.swift` to the same `X.Y.Z`.
2. Rename `[Unreleased]` in `CHANGELOG.md` to `[X.Y.Z]` and add a fresh `[Unreleased]` above it.
3. Commit, then tag and push: `git tag vX.Y.Z && git push origin vX.Y.Z`.
4. The Release workflow checks the tag against both versions and the changelog, uploads to the Central Portal, and creates the GitHub Release from the changelog section.
5. In the Central Portal, open Deployments, check the upload, and press Publish.
6. Bump both platforms to the next `X.Y.Z-SNAPSHOT` and commit.

## Notes

- The workflow uploads only. It never releases to Central on its own.
- SwiftPM accepts `v`-prefixed tags: it reads `v1.2.3` as version 1.2.3, and if both `v1.2.3` and `1.2.3` exist it prefers the one without the prefix (checked in `SourceControlPackageContainer.swift` in swift-package-manager). Users depend on `from: "X.Y.Z"`.
