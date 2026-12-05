# BootTruth Roadmap

This roadmap tracks completed milestones and upcoming work for **BootTruth** (`eu.grupavii.boottruth`) on the path from core foundation to `v1.0.0`.

> **Current status:** `v0.4.0` published to [Maven Central](https://central.sonatype.com/search?q=g:eu.grupavii.boottruth) — next milestone: `v1.0.0` (Stable API & Extended Ecosystem).

---

## v0.1.0 — Core Foundation ✅

- [x] 5-module Gradle build targeting Java 21+, Kotlin 2.2+, and Spring Boot 4.0.x (`4.0.10`)
- [x] `OrphanedPropertyGuard` in [`boot-truth-core`](boot-truth-core) with `ConditionEvaluationReport` + `BeanFactory` parse-phase cross-checking (catches ghost positive matches)
- [x] Initial 6 built-in rules (`BT-CACHE-001`, `BT-CACHE-002`, `BT-JDBC-001`, `BT-RSOCKET-001`, `BT-KAFKA-001`, `BT-SEC-001`)
- [x] Fluent JUnit 5 & AssertJ assertions in [`boot-truth-junit`](boot-truth-junit) with all 5 executable `@Conditional` trap proof tests
- [x] Opt-in Spring Boot 4 `@AutoConfiguration` starter ([`boot-truth-starter`](boot-truth-starter)) with `WARN` / `FAIL` modes, `disabled-rules`, and YAML-defined `custom-rules`
- [x] Standalone `/actuator/conditions` JSON diff engine & CLI in [`boot-truth-diff`](boot-truth-diff) (`text`, `markdown`, `json` outputs + `--fail-on-regression`) with zero Spring runtime dependencies
- [x] Runnable Spring Boot 4 showcase in [`boot-truth-examples`](boot-truth-examples) (`default` vs. `broken` profile)
- [x] Verified trap & migration catalog ([`TRAP_CATALOG.md`](TRAP_CATALOG.md))
- [x] GitHub Actions CI pipeline ([`.github/workflows/ci.yml`](.github/workflows/ci.yml))

---

## v0.2.0 — Spring Boot 3 → 4 Upgrade Pack ✅

- [x] 58-entry Spring Boot 3 → 4 auto-configuration package relocation map with Boot 4 starter hints (`Boot3To4PackageMap`)
- [x] Active `ClassSplitWarning` detection for Boot 4's `SecurityAutoConfiguration` split
- [x] Ready-to-run Boot 3 vs. Boot 4 `/actuator/conditions` sample snapshots ([`samples/`](samples))
- [x] Reusable composite GitHub Action ([`.github/actions/boot-truth-diff/action.yml`](.github/actions/boot-truth-diff/action.yml)) with PR comment support
- [x] Optional Gradle ([`boot-truth-gradle-plugin`](boot-truth-gradle-plugin)) & Maven ([`boot-truth-maven-plugin`](boot-truth-maven-plugin)) plugin wrappers for running `boot-truth-diff` directly in build pipelines

---

## v0.3.0 — Live Property-Value Verification ✅

- [x] Runtime bean contract assertions in `BootTruthAssertions`:
  - `assertNoSilentCacheFallback()`
  - `assertHikariPoolConfigApplied(...)`
  - `assertKafkaListenerConfigApplied(...)`
  - `assertSecurityFilterChainPresent()`
  - `assertRSocketCustomizerPresent()`
  - `assertLivePropertiesApplied()`
- [x] Optional live bean/property-value verification inside `boot-truth-starter` at application startup (`boot-truth.live-verification.enabled=true`, `LivePropertyVerifier`, `BuiltInLiveChecks`, plus custom `LivePropertyCheck` bean SPI)
- [x] Additional built-in rules for high-impact Boot 4 migration & runtime traps (`BT-OBS-001` OTLP / OpenTelemetry, `BT-OBS-002` Prometheus, `BT-R2DBC-001` R2DBC Pool, `BT-AMQP-001` RabbitMQ Listener, `BT-VTHREADS-001` Virtual Threads Executor, `BT-TASK-001` Task Execution Pool)

---

## v0.4.0 — Maven Central Release & Public Launch ✅

- [x] Configure Maven Central publishing (`eu.grupavii.boottruth:*`), POM metadata, sources/Javadoc JARs, and signing (`packageCentralBundle` in [`build.gradle.kts`](build.gradle.kts))
- [x] Publish first tagged release artifacts to Maven Central ([`v0.4.0` on Maven Central](https://central.sonatype.com/search?q=g:eu.grupavii.boottruth), release process in [`docs/RELEASING.md`](docs/RELEASING.md))
- [x] Automate release & changelog generation in GitHub Actions ([`.github/workflows/release.yml`](.github/workflows/release.yml), [`.github/release.yml`](.github/release.yml), [`CHANGELOG.md`](CHANGELOG.md))
- [x] Add [`CONTRIBUTING.md`](CONTRIBUTING.md), issue/PR templates ([`.github/ISSUE_TEMPLATE/`](.github/ISSUE_TEMPLATE), [`.github/PULL_REQUEST_TEMPLATE.md`](.github/PULL_REQUEST_TEMPLATE.md)), and Java + Kotlin adoption quickstarts ([`docs/QUICKSTART_JAVA.md`](docs/QUICKSTART_JAVA.md), [`docs/QUICKSTART_KOTLIN.md`](docs/QUICKSTART_KOTLIN.md))
- [x] Publish companion Spring Boot 4 `@Conditional` migration guides & demo scenarios ([`docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md`](docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md), [`docs/DEMO_SCENARIOS.md`](docs/DEMO_SCENARIOS.md))

---

## v1.0.0 — Stable API & Extended Ecosystem 🔭

- [ ] Finalize stable `1.0` public API across `boot-truth-core`, `boot-truth-junit`, `boot-truth-starter`, and `boot-truth-diff`
- [ ] Extended rule packs for regulated & enterprise workloads (OAuth2/JWT, TLS/mTLS, Resilience4j, OpenTelemetry)
- [ ] Multi-service diff aggregation & migration attestation report export for large Boot 3 → 4 fleet upgrades

---

## Proposing Rules or Features

Hit a silent Spring Boot 3 or 4 `@Conditional` trap not yet covered in [`TRAP_CATALOG.md`](TRAP_CATALOG.md)? Open an issue with a minimal `application.yml` snippet and the condition back-off behavior — every new built-in rule ships with both a zero-false-positive unit test and a real Spring Boot `ApplicationContextRunner` proof test.
