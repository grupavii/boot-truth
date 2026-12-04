# Releasing BootTruth to Maven Central

BootTruth publishes all 6 library and plugin modules under group `eu.grupavii.boottruth`:
- `boot-truth-core`
- `boot-truth-junit`
- `boot-truth-starter`
- `boot-truth-diff`
- `boot-truth-gradle-plugin` (plus plugin marker `eu.grupavii.boottruth.diff:eu.grupavii.boottruth.diff.gradle.plugin`)
- `boot-truth-maven-plugin` (`packaging = maven-plugin`)

(`boot-truth-examples` is intentionally excluded from publication.)

---

## One-Time GitHub Repository Secrets Setup

Add these 4 secrets in **GitHub → Settings → Secrets and variables → Actions**:

| Secret | Description |
|---|---|
| `MAVEN_CENTRAL_USERNAME` | Maven Central Portal User Token username (from [central.sonatype.com/account](https://central.sonatype.com/account)). |
| `MAVEN_CENTRAL_PASSWORD` | Maven Central Portal User Token password. |
| `SIGNING_KEY` | ASCII-armored private GPG key (`gpg --armor --export-secret-keys <KEY_ID>`). Ensure the matching public key is uploaded to `keys.openpgp.org` / `keyserver.ubuntu.com`. |
| `SIGNING_PASSWORD` | Passphrase for `SIGNING_KEY`. |

---

## Cutting a Release

1. Update [`CHANGELOG.md`](../CHANGELOG.md) (move items from `[Unreleased]` under `[X.Y.Z] — YYYY-MM-DD`).
2. Verify everything locally:
   ```bash
   ./gradlew check packageCentralBundle -Pversion=0.4.0
   ```
3. Commit, tag, and push:
   ```bash
   git tag v0.4.0
   git push origin main v0.4.0
   ```
4. Pushing a `v*.*.*` tag automatically triggers [`.github/workflows/release.yml`](../.github/workflows/release.yml), which:
   - Runs `./gradlew check -Pversion=0.4.0` on JDK 21.
   - Builds signed POMs, JARs, `-sources.jar`, `-javadoc.jar`, and checksums via `packageCentralBundle -PrequireSigning=true`.
   - Uploads the bundle to Maven Central Portal (`publishingType=AUTOMATIC`).
   - Creates a GitHub Release with auto-generated categorized release notes and attaches the standalone `boot-truth-diff` CLI `.zip` and `.tar` archives.
5. Bump `version` in [`gradle.properties`](../gradle.properties) to the next `-SNAPSHOT` (e.g., `0.5.0-SNAPSHOT`).
