# Releasing BootTruth

BootTruth publishes all 7 library and plugin modules under group `eu.grupavii.boottruth` to **GitHub Packages** (fast/frequent snapshots & pre-releases with zero Maven Central quota impact) and **Maven Central** (stable releases), publishes `eu.grupavii.boottruth.diff` to the **Gradle Plugin Portal**, and attaches standalone CLI archives & executable fat-JARs (plus JBang catalog launchers) on **GitHub Releases**:
- `boot-truth-core`
- `boot-truth-junit`
- `boot-truth-starter`
- `boot-truth-diff`
- `boot-truth-autofix`
- `boot-truth-gradle-plugin` (plus plugin marker `eu.grupavii.boottruth.diff:eu.grupavii.boottruth.diff.gradle.plugin`)
- `boot-truth-maven-plugin` (`packaging = maven-plugin`)

(`boot-truth-examples` is intentionally excluded from publication.)

---

## Publishing Channels & Cadence

| Channel | Trigger | Maven Central Quota? | Purpose |
|---|---|---|---|
| **GitHub Packages (`SNAPSHOT`)** | Automatic on `push` to `main` (when `gradle.properties` ends in `-SNAPSHOT`) or manual [`Publish GitHub Packages`](../.github/workflows/github-packages.yml) | No | Frequent dev/preview builds using `GITHUB_TOKEN` (zero extra secrets). |
| **GitHub Packages + GitHub Pre-release** | Pre-release tag `vX.Y.Z-rc.1` / `vX.Y.Z-beta.1` (or `workflow_dispatch`) | No | Frequent RC / early-access releases with full CLI fat-JARs & Maven artifacts. |
| **Maven Central + Gradle Plugin Portal + GitHub Packages + GitHub Release** | Stable tag `vX.Y.Z` | Yes | Official stable release synced across all public registries. |
| **Promote / Sync to Maven Central** | Manual [`Release`](../.github/workflows/release.yml) `workflow_dispatch` with `version=X.Y.Z`, `publish_to_github_packages=false`, `publish_to_maven_central=true` | Yes | Promote an already-tested release to Maven Central (or retry Gradle Plugin Portal independently) when quota resets. |

### Consuming from GitHub Packages (Gradle / Maven)

```kotlin
repositories {
    mavenCentral()
    maven {
        url = uri("https://maven.pkg.github.com/grupavii/boot-truth")
        credentials {
            username = System.getenv("GITHUB_ACTOR")
            password = System.getenv("GITHUB_TOKEN") // PAT with read:packages
        }
    }
}
```

---

## One-Time GitHub Repository Secrets Setup

Add these secrets in **GitHub → Settings → Secrets and variables → Actions**:

| Secret | Required | Description |
|---|---|---|
| `MAVEN_CENTRAL_USERNAME` | Yes | Maven Central Portal User Token username (from [central.sonatype.com/account](https://central.sonatype.com/account)). |
| `MAVEN_CENTRAL_PASSWORD` | Yes | Maven Central Portal User Token password. |
| `SIGNING_KEY` | Yes | ASCII-armored private GPG key (`gpg --armor --export-secret-keys <KEY_ID>`). Ensure the matching public key is uploaded to `keys.openpgp.org` / `keyserver.ubuntu.com`. |
| `SIGNING_PASSWORD` | Yes | Passphrase for `SIGNING_KEY`. |
| `GRADLE_PUBLISH_KEY` | Optional | Gradle Plugin Portal API key for publishing `eu.grupavii.boottruth.diff` (if omitted, Gradle Plugin Portal publishing is skipped cleanly). |
| `GRADLE_PUBLISH_SECRET` | Optional | Gradle Plugin Portal API secret. |

---

## Binary Compatibility (ABI) Policy (`1.0.0+`)

All 7 publishable modules enforce Kotlin `explicitApi()` and Kotlin ABI Validation (`checkKotlinAbi`, automatically executed by `./gradlew check`).

- If an intentional, backwards-compatible public API addition is introduced, refresh the checked-in `.api` baselines with:
  ```bash
  ./gradlew updateKotlinAbi
  ```
- Review the `git diff -- '*.api'` carefully before committing to guarantee zero accidental breaking ABI changes within `1.x`.

---

## Cutting a Release

1. Update [`CHANGELOG.md`](../CHANGELOG.md) (move items from `[Unreleased]` under `[X.Y.Z] — YYYY-MM-DD`).
2. Update the pinned Maven version in [`cli/boot-truth-diff.java`](../cli/boot-truth-diff.java) and [`cli/boot-truth-autofix.java`](../cli/boot-truth-autofix.java) (`//DEPS ...:X.Y.Z`) so JBang users resolve the new release automatically.
3. Verify everything locally (tests, ABI check, plugin validation, Maven Central bundle, and executable fat-JARs):
   ```bash
   ./gradlew check packageCentralBundle :boot-truth-diff:fatJar :boot-truth-autofix:fatJar -Pversion=1.0.0
   ```
4. Commit, tag, and push:
   ```bash
   git tag v1.0.0
   git push origin main v1.0.0
   ```
5. Pushing a `v*.*.*` tag automatically triggers [`.github/workflows/release.yml`](../.github/workflows/release.yml), which:
   - Runs `./gradlew check -Pversion=1.0.0` (including `checkKotlinAbi` and `validatePlugins`) on JDK 21.
   - Builds signed POMs, JARs, `-sources.jar`, `-javadoc.jar`, and checksums via `packageCentralBundle -PrequireSigning=true`.
   - Uploads the bundle to Maven Central Portal (`publishingType=AUTOMATIC`).
   - Waits for `boot-truth-diff` to sync on Maven Central and publishes `eu.grupavii.boottruth.diff` to the Gradle Plugin Portal (when `GRADLE_PUBLISH_KEY`/`GRADLE_PUBLISH_SECRET` are configured; can also be triggered standalone via `workflow_dispatch`).
   - Creates a GitHub Release with auto-generated categorized release notes and attaches `.zip`, `.tar`, and executable `-all.jar` fat-JARs (each with `.sha256` checksums) for both `boot-truth-diff` and `boot-truth-autofix`.
6. Bump `version` in [`gradle.properties`](../gradle.properties) to the next `-SNAPSHOT` (e.g., `1.1.0-SNAPSHOT`).
