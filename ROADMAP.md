# BootTruth Roadmap

This roadmap tracks completed milestones and upcoming work for **BootTruth** (`eu.grupavii.boottruth`) on the path from core foundation to `v1.0.0`.

> **Current status:** `v0.5.0` released to [Maven Central](https://central.sonatype.com/search?q=g:eu.grupavii.boottruth) — `v0.6.0` through `v0.9.0` completed on `main`; preparing agentic remediation prompts & final API freeze before `v1.0.0`.
> **Runtime scope:** BootTruth runtime modules (`boot-truth-core`, `boot-truth-junit`, `boot-truth-starter`) stay cleanly **Spring Boot 4.0+ native** (no legacy Boot 3 runtime compatibility layer). Spring Boot 3.x teams follow the zero-dependency Boot 3 baseline-capture guide in [`docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md`](docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md) and diff against Boot 4 using standalone `boot-truth-diff`.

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

## v0.4.1 — Virtual Threads Scheduling Traps, CLI & Action Fixes ✅

- [x] External-repo composite GitHub Action downloading published `boot-truth-diff` releases + sticky PR comment updates ([`.github/actions/boot-truth-diff/action.yml`](.github/actions/boot-truth-diff/action.yml))
- [x] Robust `boot-truth-diff` CLI argument parser (`--format` before/after paths, `--format=...`, `--help`, `--version`, clean file/parse error messages)
- [x] Fix `BT-SEC-001` false-negative in Boot 4 WebFlux contexts when core `SecurityAutoConfiguration` matches while `ServletWebSecurityAutoConfiguration` backs off
- [x] Discover custom rule properties outside `spring.*` / `management.*` from `systemEnvironment` and `systemProperties`
- [x] Expand Boot 3 pre-flight & zero-dependency baseline capture instructions in [`docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md`](docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md) so teams prepare cleanly on Boot 3 while running BootTruth natively on Boot 4
- [x] Task Scheduling + Virtual Threads rules & live checks (`BT-SCHED-001`, `LIVE-SCHED-001`, `LIVE-SCHED-002`) catching orphaned `spring.task.scheduling.pool.size` and `SimpleAsyncTaskScheduler` serializing multiple `@Scheduled(fixedDelay = ...)` tasks on a single thread (de-facto `concurrency=1`, [`spring-framework#31900`](https://github.com/spring-projects/spring-framework/issues/31900)) — *reported by Marco Davi*

---

## v0.5.0 — Adoption, CI Ergonomics & Boot 4 Rule Pack ✅

### Boot 4 Rule Pack & Live-Check Parity
- [x] Jackson custom mapper back-off rule & live check (`BT-JACKSON-001`, `LIVE-JACKSON-001`) catching a second `@Bean JsonMapper` / `ObjectMapper` silently killing all `spring.jackson.*` settings (paired unit + `ApplicationContextRunner` proof tests)
- [x] Legacy Jackson 2 bridge rule (`BT-JACKSON-002`) catching orphaned `spring.jackson2.*` settings and Jackson 2 vs. Jackson 3 auto-configuration mixups in Spring Boot 4
- [x] Flyway auto-configuration rule (`BT-FLYWAY-001`) with paired `ApplicationContextRunner` proof test (missing `spring-boot-starter-flyway` or custom `Flyway` bean back-off)
- [x] Liquibase auto-configuration rule (`BT-LIQUIBASE-001`) with paired `ApplicationContextRunner` proof test (missing `spring-boot-starter-liquibase` or custom `SpringLiquibase` bean back-off)
- [x] `spring-boot-autoconfigure-classic` bridge JAR detector warning (preventing permanent migration crutches)
- [x] Live-check parity: `LIVE-AMQP-001` verifying RabbitMQ listener container factory concurrency, prefetch, and Virtual Threads
- [x] Live-check parity: `LIVE-RSOCKET-001` verifying programmatic `RSocketServerCustomizer` when `spring.rsocket.server.fragment-size` is configured over WebFlux WebSockets
- [x] Public-API Kafka concurrency verification (eliminating private field reflection in `BootTruthAssertions`)

### CI Ergonomics & Starter Extensibility
- [x] Test-time `/actuator/conditions` JSON snapshot exporter in `boot-truth-junit` (export snapshots directly from Boot 4 `@SpringBootTest` / `ApplicationContext` without booting an HTTP Actuator server)
- [x] Drift allowlist & suppression rules (`--ignore` / `.boot-truth-ignore`) in `boot-truth-diff` CLI
- [x] Wire drift allowlist (`--ignore` / `.boot-truth-ignore`) into Gradle plugin, Maven plugin, and composite GitHub Action
- [x] Custom `@Bean PropertyConsumerRule` SPI (`ObjectProvider<PropertyConsumerRule>`) in `boot-truth-starter`
- [x] Generate `META-INF/spring-configuration-metadata.json` for `boot-truth.*` IDE autocomplete in `boot-truth-starter`

---

## v0.6.0 — Enterprise Pack, Fleet Diff & Runtime Visibility ✅

### Enterprise & Regulated Workload Rules
- [x] OAuth2 Resource Server / JWT (`spring.security.oauth2.resourceserver.*`) rule & live check (`BT-OAUTH2-001`, `LIVE-OAUTH2-001`)
- [x] OAuth2 Client (`spring.security.oauth2.client.*`) rule & live check (`BT-OAUTH2-002`, `LIVE-OAUTH2-002`)
- [x] TLS / mTLS SSL Bundles (`spring.ssl.bundle.*`, `server.ssl.bundle`) rule & live check (`BT-SSL-001`, `LIVE-SSL-001`)
- [x] OpenTelemetry Tracing & Logging (`management.otlp.tracing.*` / `management.opentelemetry.tracing.export.otlp.*`, `management.otlp.logging.*` / `management.opentelemetry.logging.export.otlp.*`) rules & live checks (`BT-OBS-003`, `BT-OBS-004`, `LIVE-OBS-002`, `LIVE-OBS-003`)
- [x] HTTP Clients (`RestClient` / `WebClient` customizer & SSL/timeout back-off) rules & live check (`BT-HTTP-001`, `BT-HTTP-002`, `BT-HTTP-003`, `LIVE-HTTP-001`)
- [x] Resilience4j auto-configuration back-off rules & live check (`BT-R4J-001`..`BT-R4J-006`, `LIVE-R4J-001`)

### Platform Visibility & Reporting
- [x] Multi-service fleet diff aggregation (`boot-truth-diff fleet`) & attestation report export for platform teams (staging → prod drift & Boot 3 → 4 cutover gates)
- [x] SARIF output format (`--format sarif`) for GitHub Code Scanning
- [x] Expand Boot 4 `ClassSplitWarning` catalog in `Boot3To4PackageMap`
- [x] Optional zero-bloat Actuator endpoint (`/actuator/boottruth`, `@ConditionalOnClass`) exposing startup guard & live verification diagnostics
- [x] Expand `boot-truth-examples` to showcase live property verification and multi-trap Spring Boot 4 scenarios beyond Hikari

---

## v0.7.0 — Data & Session Pack ✅

### Spring Boot 4 Data & Session Traps
- [x] JPA / Hibernate rule & live check (`BT-JPA-001`, `LIVE-JPA-001`) catching missing `spring-boot-starter-data-jpa`, custom `EntityManagerFactory` / `LocalContainerEntityManagerFactoryBean` dropping `spring.jpa.properties.*` / `hibernate.ddl-auto`, and optional `spring.jpa.open-in-view` (`OSIV`) production warning (`LIVE-JPA-002`)
- [x] Spring Data Redis (`spring.data.redis.*`) rule & live check (`BT-REDIS-001`, `LIVE-REDIS-001`) catching missing `spring-boot-starter-data-redis` or custom `RedisConnectionFactory` dropping timeouts, SSL bundles, and pool settings
- [x] Spring Data MongoDB (`spring.mongodb.*` / `spring.data.mongodb.*`) rule & live check (`BT-MONGO-001`, `LIVE-MONGO-001`) catching missing `spring-boot-starter-data-mongodb`, Boot 3 → 4 `spring.data.mongodb.*` → `spring.mongodb.*` key drift, and custom `MongoClient` dropping URI/database/SSL settings
- [x] Spring Session (`spring.session.*`) rule & live check (`BT-SESSION-001`, `LIVE-SESSION-001`) catching missing `spring-boot-starter-session-data-redis` / `jdbc` silently reverting distributed sessions to in-memory servlet storage

---

## v0.8.0 — Extended Spring Boot 4 Starters Pack ✅

- [x] Quartz Scheduler (`spring.quartz.*`) rules & live check (`BT-QUARTZ-001`, `BT-QUARTZ-002`, `LIVE-QUARTZ-001`) catching missing `spring-boot-starter-quartz`, custom `SchedulerFactoryBean`, or JDBC job-store back-off silently reverting to `RAMJobStore`
- [x] JavaMail (`spring.mail.*`) rule & live check (`BT-MAIL-001`, `LIVE-MAIL-001`) catching missing `spring-boot-starter-mail` or custom `JavaMailSender` dropping host/port/TLS properties
- [x] Spring GraphQL (`spring.graphql.*`) rule & live check (`BT-GRAPHQL-001`, `LIVE-GRAPHQL-001`) catching missing `spring-boot-starter-graphql` or Servlet vs. WebFlux transport back-off
- [x] Spring Batch (`spring.batch.*`, `spring.batch.jdbc.*`) rules & live check (`BT-BATCH-001`, `BT-BATCH-002`, `LIVE-BATCH-001`) catching missing `spring-boot-starter-batch` / `spring-boot-starter-batch-jdbc` (silent `ResourcelessJobRepository` fallback) or `@EnableBatchProcessing` unexpectedly disabling Boot's `BatchAutoConfiguration` & job execution
- [x] JMS & Spring Boot 4.2 AMQP 1.0 (`spring.jms.*`, `spring.amqp.*`) rules & live checks (`BT-JMS-001`, `BT-JMS-002`, `BT-AMQP-002`, `BT-AMQP-003`, `LIVE-JMS-001`, `LIVE-AMQP-002`) catching missing modular starters and custom connection/listener/template factory back-offs

---

## v0.9.0 — CI, Platform Parity, Auto-Fix, ABI Guard & CLI Distribution ✅

- [x] New auto-remediation module (`boot-truth-autofix`) generating deterministic, opt-in patches (`--dry-run` / unified diff preview & `--apply`) from static project scans, `boot-truth-diff` reports, and `/actuator/boottruth` diagnostics (Boot 3 → 4 YAML/`.properties` key renames such as `spring.data.mongodb.*` → `spring.mongodb.*`, `spring.session.redis.*` → `spring.session.data.redis.*`, `spring.http.client.*` → `spring.http.clients.*`, `management.otlp.{tracing,logging}.*` → `management.opentelemetry.{tracing,logging}.export.otlp.*`, `spring.graphql.path` → `spring.graphql.http.path`, pinning `spring.cache.type`, and opt-in `--include-build-files` patches for missing Boot 4 modular starters)
- [x] Add `fleet` mode and `--attestation-out` support to the reusable composite GitHub Action, `boot-truth-gradle-plugin` (`bootTruthFleetDiff`), and `boot-truth-maven-plugin` (`boot-truth:fleet-diff`)
- [x] Modularize internal `*LiveCheckHelper` classes out of `BuiltInLiveChecks.kt` and fill remaining `boot-truth-core` unit test symmetry gaps
- [x] Enable Kotlin `explicitApi()`, Kotlin ABI Validation (`checkKotlinAbi` with checked-in `.api` baselines across all 7 publishable modules), `@JvmField`/`@JvmStatic` ergonomics, fluent Java 21 `Builder` APIs, and pure Java 21 interop tests across every library module
- [x] Configure `eu.grupavii.boottruth.diff` for the Gradle Plugin Portal (`com.gradle.plugin-publish`) and ship standalone CLI distribution channels: executable fat-JARs (`-all.jar` + `.sha256`), JBang catalog (`jbang-catalog.json` + `cli/`), and GitHub Release archives

---

## v1.0.0 — Agentic Remediation Prompts & Stable 1.0 Release 🎯

- [ ] Agentic remediation prompt & instruction pack generator in `boot-truth-autofix` for non-deterministic code-level traps (`ADVISORY_ONLY` back-offs, Boot 4 split exclusions, `@EnableBatchProcessing`, `LIVE-SCHED-002`, `BT-CLASSIC-001`, Gradle Version Catalogs, and `SKIPPED_CONFLICT` YAML/properties entries): deterministic read-only Java/Kotlin source-location scanner, prompt-injection-safe & secret-redacted Markdown/JSON briefs (`--format agent-prompt` / `--agent-prompt-out`), Spring Boot 4 refactor playbooks, anti-patterns, and executable verification commands
- [ ] Final 1.0.0 public API audit & freeze across all 7 publishable modules (updating `.api` baselines after agentic remediation additions and cutting `v1.0.0` to Maven Central & Gradle Plugin Portal)

---

## Proposing Rules or Features

Hit a silent Spring Boot 3 or 4 `@Conditional` trap not yet covered in [`TRAP_CATALOG.md`](TRAP_CATALOG.md)? Open an issue with a minimal `application.yml` snippet and the condition back-off behavior — every new built-in rule ships with both a zero-false-positive unit test and a real Spring Boot `ApplicationContextRunner` proof test.
