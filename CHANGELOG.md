# Changelog

All notable changes to **BootTruth** (`eu.grupavii.boottruth`) are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## [Unreleased]

### Added
- **Expanded multi-trap `boot-truth-examples` showcase:** Expanded `boot-truth-examples` with live verification enabled by default, `/actuator/boottruth` exposure, and 5 runnable zero-Docker Spring Boot 4 trap profiles beyond Hikari: `broken` (Hikari `BT-JDBC-001`/`LIVE-JDBC-001`), `broken-jackson` (custom `JsonMapper` `BT-JACKSON-001`/`LIVE-JACKSON-001`), `broken-httpclient` (custom `HttpClientSettings` `BT-HTTP-001`/`LIVE-HTTP-001`), `broken-resilience4j` (custom `CircuitBreakerRegistry` `BT-R4J-001`/`LIVE-R4J-001`), and `broken-vthreads` (orphaned `spring.task.execution.pool.*` + `fixedDelay` serialization `BT-TASK-001`/`LIVE-TASK-001`/`LIVE-SCHED-002`), plus a combined multi-trap `/actuator/boottruth` contract test (`InfrastructureContractExampleTest`).
- **Optional zero-bloat Actuator endpoint (`/actuator/boottruth`, `BootTruthEndpoint`, `BootTruthEndpointAutoConfiguration`):** Added read-only `/actuator/boottruth` endpoint in `boot-truth-starter` (`compileOnly` Spring Boot Actuator dependency — zero runtime bloat when Actuator is absent, verified via `FilteredClassLoader`). Exposes live orphaned-property guard violations, live bean verification mismatches (plus on-demand `?includeLiveVerification=true`), and Spring Boot 4 classic bridge JAR status (`CLEAN` / `WARN` / `ERROR`), respecting standard `management.endpoints.web.exposure.include=boottruth`, `management.endpoint.boottruth.access`, and `boot-truth.enabled=false` (`BootTruthEndpointTest`).
- **Expanded Spring Boot 4 `ClassSplitWarning` & package relocation catalog (`Boot3To4PackageMap`, `ConditionsDiffEngine`):** Expanded `Boot3To4PackageMap.classSplitWarnings` from 1 to **17 verified Boot 3 → Boot 4 splits** covering Servlet & Reactive Security, Servlet & Reactive OAuth2 Resource Server, Servlet & Reactive OAuth2 Client (including Boot 3.5 aliases), container-specific embedded web servers (`ServletWebServerFactoryAutoConfiguration`, `ReactiveWebServerFactoryAutoConfiguration`, `EmbeddedWebServerFactoryCustomizerAutoConfiguration`), HTTP clients (`HttpClientAutoConfiguration`), Jackson 3 vs. Jackson 2 (`JacksonAutoConfiguration`), SQL script initialization (`SqlInitializationAutoConfiguration` → JDBC/R2DBC), Actuator Health (`HealthContributorAutoConfiguration`, `HealthEndpointAutoConfiguration`), OpenTelemetry (`OpenTelemetryAutoConfiguration`), and Servlet/Reactive Management Contexts. Generalized `ConditionsDiffEngine` with declarative `requiredReplacements`, `coreReplacement`, and `boot3Aliases` (zero false positives on intentional container switches like Tomcat → Jetty, and accurate `REGRESSION_POSITIVE_TO_NEGATIVE` classification when Boot 4 split replacements back off), plus 15 additional Spring Boot `4.2.0`-verified package relocations (76 total) and `Boot3To4PackageMap.findSplitFor(...)` (`Boot3To4ClassSplitCatalogTest`).
- **SARIF 2.1.0 output format (`--format sarif`, `SarifReportFormatter`) for GitHub Code Scanning:** Added GitHub Code Scanning–compliant SARIF 2.1.0 output across single-service `boot-truth-diff`, multi-service `boot-truth-diff fleet`, `boot-truth-gradle-plugin`, `boot-truth-maven-plugin`, and the composite GitHub Action (`.github/actions/boot-truth-diff/action.yml` writing `.sarif` artifacts directly ready for `github/codeql-action/upload-sarif`), complete with declared rules (`BT-DIFF-001`..`BT-DIFF-005`), deterministic SHA-256 `partialFingerprints`, POSIX-normalized relative artifact URIs, and native SARIF `suppressions` for allowlisted drifts.
- **Multi-service fleet diff & attestation export (`boot-truth-diff fleet`, `FleetDiffEngine`, `FleetReportFormatter`):** Added zero-Spring fleet aggregation supporting both directory-pair matching (`boot-truth-diff fleet <baseline-dir> <target-dir>`) and JSON manifests (`--manifest <fleet.json>` with per-service teams and ignore rules), cross-service systemic hotspot ranking with Boot 4 starter hints, Markdown/Text/JSON scorecards, and deterministic SHA-256-hashed JSON attestation export (`--format attestation` or `--attestation-out <path>` including per-snapshot SHA-256 digests and `PASS`/`FAIL` cutover verdicts).
- **Resilience4j guards & live verification (`BT-R4J-001`..`BT-R4J-006`, `LIVE-R4J-001`):** Catches missing `resilience4j-spring-boot4` (or keeping raw libraries / `resilience4j-spring-boot3` across a Boot 4 upgrade) and custom `@Bean CircuitBreakerRegistry` / `RetryRegistry` / `RateLimiterRegistry` / `BulkheadRegistry` / `TimeLimiterRegistry` back-offs silently ignoring YAML thresholds (`failure-rate-threshold`, `sliding-window-size`, `minimum-number-of-calls`, `max-attempts`, `limit-for-period`, `max-concurrent-calls`, `timeout-duration`), with paired unit + real Spring Boot `4.2.0` (`resilience4j-spring-boot4:2.4.0`) proof tests (`Resilience4jTrapTest`).
- **HTTP Clients (`RestClient` / `WebClient` / `HttpClientSettings`) guards & live verification (`BT-HTTP-001`, `BT-HTTP-002`, `BT-HTTP-003`, `LIVE-HTTP-001`):** Catches missing Spring Boot 4 modular `spring-boot-starter-restclient` / `spring-boot-starter-webclient` (no longer included by `webmvc`/`webflux`), legacy Boot 3 `spring.http.client.*` / `spring.http.reactiveclient.*` keys silently ignored on Boot 4 (`HttpClientSettings` staying at null defaults), custom `@Bean HttpClientSettings` / `ClientHttpRequestFactoryBuilder` / `ClientHttpConnectorBuilder` back-offs, `spring.http.clients.imperative.*` configured in WebFlux (`NotReactiveWebApplicationCondition`), live `HttpClientSettings` timeout/redirect/cookie-handling/SSL-bundle mismatches, and bare custom `@Bean RestClient.Builder` / `WebClient.Builder` / `ClientHttpRequestFactory` / `ClientHttpConnector` beans bypassing Boot customizers & `HttpClientSettings`, with paired unit + real Spring Boot `4.2.0` proof tests (`HttpClientTrapTest`).
- **OpenTelemetry OTLP Tracing & Logging guards & live verification (`BT-OBS-003`, `BT-OBS-004`, `LIVE-OBS-002`, `LIVE-OBS-003`):** Catches Spring Boot `4.1+` silent breakage when legacy `management.otlp.tracing.*` / `management.otlp.logging.*` keys are kept instead of `management.opentelemetry.{tracing,logging}.export.otlp.*`, missing `spring-boot-starter-opentelemetry`, OTLP tuning without an `endpoint`, custom `@Bean OtlpHttpSpanExporter` / `OtlpGrpcSpanExporter` / `OtlpHttpLogRecordExporter` / `OtlpGrpcLogRecordExporter` back-offs, HTTP vs. gRPC `transport` mismatches, and dangling `ssl.bundle` references (while respecting all Boot disable toggles), with paired unit + real Spring Boot `4.2.0` proof tests (`OpenTelemetryTracingAndLoggingTrapTest`).
- **TLS / mTLS SSL Bundles guard & live verification (`BT-SSL-001`, `LIVE-SSL-001`):** Catches custom `@Bean SslBundles` / `SslBundleRegistry` beans silently backing off `SslAutoConfiguration#sslBundleRegistry` (shadowing YAML `spring.ssl.bundle.pem.*` / `jks.*` bundles), excluded `SslAutoConfiguration`, missing/drifted live bundles (`protocol`, `options.enabled-protocols`, `options.ciphers`, `keystore`/`truststore` presence), expired or not-yet-valid certificates (via Spring Boot's public `SslInfo` API), dangling `server.ssl.bundle` and SNI `server.ssl.server-name-bundles` references (respecting `server.ssl.enabled=false`), and `WebServerFactory` customizers wiping `server.ssl.bundle` or mTLS `server.ssl.client-auth`, with paired unit + real Spring Boot `4.2.0` proof tests (`SslBundleTrapTest`).
- **OAuth2 Resource Server / JWT guard & live verification (`BT-OAUTH2-001`, `LIVE-OAUTH2-001`):** Catches missing `spring-boot-starter-security-oauth2-resource-server`, custom `@Bean JwtDecoder` / `ReactiveJwtDecoder` / `OpaqueTokenIntrospector` back-offs, orphaned `jwt.audiences` / `jws-algorithms` without `jwk-set-uri` / `issuer-uri` / `public-key-location`, `opaquetoken.client-id` without `introspection-uri`, custom `@Bean JwtAuthenticationConverter` / `ReactiveJwtAuthenticationConverter` ignoring YAML claim/prefix/delimiter settings (verified via public `Jwt` conversion API), and custom `@Bean SecurityFilterChain` beans forgetting `.oauth2ResourceServer(...)` (`BearerTokenAuthenticationFilter` wiring check), with paired unit + real Spring Boot `4.2.0` Servlet and Reactive proof tests (`OAuth2ResourceServerTrapTest`).
- **OAuth2 Client guard & live verification (`BT-OAUTH2-002`, `LIVE-OAUTH2-002`):** Catches missing `spring-boot-starter-security-oauth2-client`, custom `@Bean ClientRegistrationRepository` / `ReactiveClientRegistrationRepository` shadowing or drifting configured `spring.security.oauth2.client.registration.<id>.*` (`client-id`, `authorization-grant-type`, `redirect-uri`), and `provider.*` configured without a valid `registration.*` entry (e.g., YAML typo `registrations`), with paired unit + real Spring Boot `4.2.0` Servlet and Reactive proof tests (`OAuth2ClientTrapTest`).

### Fixed
- **`Boot3To4PackageMap` OAuth2 package relocations:** Updated Spring Boot 3 → 4 OAuth2 Resource Server relocations to the authentic Boot 4 package `org.springframework.boot.security.oauth2.server.resource.autoconfigure.` (including dropping the legacy `.servlet.` subpackage) and mapped `OAuth2ClientAutoConfiguration` from `.client.servlet.` to `.client.autoconfigure.`.

---

## [0.5.0] — 2026-12-17

### Added
- **Drift allowlist & suppression rules (`--ignore`, `--ignore-file`, `.boot-truth-ignore`):** Added `DriftIgnoreRules` in `boot-truth-diff` supporting exact FQCNs (with Boot 3 ↔ Boot 4 package normalization), simple class names, `*`/`?` globs, optional drift-category prefixes (`regression:`, `disappeared:`, `split:`, `activated:`, `added:`), `#` comments, automatic `.boot-truth-ignore` discovery, and transparent `Suppressed (Allowlisted)` reporting in text, Markdown, and JSON outputs. Wired end-to-end into `boot-truth-diff` CLI, `boot-truth-gradle-plugin` (`ignorePatterns`, `ignoreFile`), `boot-truth-maven-plugin` (`ignorePatterns`, `ignoreFile`), and the reusable composite GitHub Action (`ignore`, `ignore-file`).
- **Test-time `/actuator/conditions` snapshot exporter (`ConditionsSnapshotExporter` & `BootTruthAssertions.exportConditionsSnapshot`):** Zero-Actuator, zero-HTTP-server JSON snapshot exporter in `boot-truth-junit` producing deterministic `/actuator/conditions`-compatible snapshots directly from `@SpringBootTest` or `ApplicationContextRunner` for `boot-truth-diff` (`ConditionsSnapshotExporterTest`).
- **Custom `@Bean PropertyConsumerRule` SPI & IDE metadata in `boot-truth-starter`:** `BootTruthAutoConfiguration` now auto-discovers user-registered `@Bean PropertyConsumerRule` beans via `ObjectProvider<PropertyConsumerRule>` alongside YAML `boot-truth.custom-rules`, and ships `META-INF/spring-configuration-metadata.json` with property docs and value hints for every built-in rule and live check ID (`SpringConfigurationMetadataTest`).
- **RabbitMQ live verification (`LIVE-AMQP-001`, `BuiltInLiveChecks.AMQP_RABBIT_LISTENER_CONFIG`):** Verifies live `rabbitListenerContainerFactory` Simple (`concurrency`, `max-concurrency`, `prefetch`) and Direct (`consumers-per-queue`, `prefetch`) container settings plus Virtual Threads (`VirtualThreadTaskExecutor` / virtual `SimpleAsyncTaskExecutor`) and container-type mismatches (paired unit + Spring Boot `ApplicationContextRunner` proof tests in `AmqpRabbitListenerTrapTest`).
- **RSocket WebFlux WebSocket live verification (`LIVE-RSOCKET-001`, `BuiltInLiveChecks.RSOCKET_FRAGMENT_SIZE_CUSTOMIZER`):** Verifies that at least one programmatic `RSocketServerCustomizer` bean is registered when `spring.rsocket.server.fragment-size` is configured without an embedded `RSocketServerFactory` (WebFlux WebSocket transport), with paired unit + Spring proof tests in `RSocketFragmentationTrapTest`.
- **Spring Boot 4 classic bridge JAR detector (`BT-CLASSIC-001`, `ClassicBridgeDetector`):** Detects temporary Boot 4 migration bridge JARs (`spring-boot-autoconfigure-classic`, `spring-boot-autoconfigure-classic-modules`, `spring-boot-starter-classic`, `spring-boot-starter-test-classic`, `spring-boot-test-classic-modules`) via `META-INF/MANIFEST.MF` `Automatic-Module-Name` / `Implementation-Title` metadata with zero false positives (e.g., ignores `logback-classic`). Automatically emits a `[WARN] BT-CLASSIC-001` startup warning in `boot-truth-starter` (configurable via `boot-truth.classic-bridge.enabled`, `severity=WARN|ERROR`, `include-test-bridges`, and `boot-truth.disabled-rules=BT-CLASSIC-001`) and adds `BootTruthAssertions.assertNoClassicBridgeJars(...)` in `boot-truth-junit` (paired unit, JUnit, and starter proof tests).
- **Liquibase auto-configuration rule (`BT-LIQUIBASE-001`, `BuiltInRules.LIQUIBASE_BACKOFF`):** Catches orphaned `spring.liquibase.*` properties when `LiquibaseAutoConfiguration$LiquibaseConfiguration` is absent (e.g., keeping raw `liquibase-core` without Boot 4's modular `spring-boot-starter-liquibase`), excluded, backed off due to a custom `@Bean SpringLiquibase`, missing JDBC `DataSource` / `spring.liquibase.url` (R2DBC-only services), or missing `SpringLiquibase` / `ConnectionCallback` classes, while respecting `spring.liquibase.enabled=false` (paired unit + real Spring Boot `ApplicationContextRunner` proof tests in `LiquibaseTrapTest`).
- **Flyway auto-configuration rule (`BT-FLYWAY-001`, `BuiltInRules.FLYWAY_BACKOFF`):** Catches orphaned `spring.flyway.*` properties when `FlywayAutoConfiguration$FlywayConfiguration` is absent (e.g., keeping raw `flyway-core` without Boot 4's modular `spring-boot-starter-flyway`), excluded, backed off due to a custom `@Bean Flyway`, missing JDBC `DataSource` / `spring.flyway.url` (R2DBC-only services), or missing `Flyway` / `JdbcUtils` classes, while respecting `spring.flyway.enabled=false` (paired unit + real Spring Boot `ApplicationContextRunner` proof tests in `FlywayTrapTest`).
- **Legacy Jackson 2 bridge rule (`BT-JACKSON-002`, `BuiltInRules.JACKSON2_BRIDGE_BACKOFF`):** Catches orphaned `spring.jackson2.*` properties when `org.springframework.boot:spring-boot-jackson2` (`Jackson2AutoConfiguration$JacksonObjectMapperConfiguration#jackson2ObjectMapper`) is missing, excluded, backed off due to missing Jackson 2 / `Jackson2ObjectMapperBuilder` classes, or suppressed by a custom `com.fasterxml.jackson.databind.ObjectMapper` bean, as well as Jackson 2 vs. Jackson 3 auto-configuration mixups (paired unit + real Spring Boot `ApplicationContextRunner` proof tests in `Jackson2BridgeTrapTest`).
- **Jackson custom mapper guard & live verification (`BT-JACKSON-001`, `LIVE-JACKSON-001`):** Catches a second `@Bean JsonMapper` / `ObjectMapper` silently killing all `spring.jackson.*` settings (`property-naming-strategy`, `default-property-inclusion`, `date-format`, `time-zone`, `locale`, `serialization.*`, `deserialization.*`, `datatype.*`, `read.*`, `write.*`), with paired unit and Spring Boot `ApplicationContextRunner` proof tests (`JacksonMapperTrapTest`).

### Changed
- **Public-API Kafka concurrency verification (`BootTruthAssertions` & `LIVE-KAFKA-001`):** Eliminated private field reflection (`getDeclaredField("concurrency")`) in `BootTruthAssertions.assertKafkaListenerConfigApplied(...)` in favor of Spring Kafka's public `factory.createContainer(...).concurrency` API, and expanded `LIVE-KAFKA-001` to verify `spring.kafka.listener.concurrency` alongside Virtual Threads.
- **`OrphanedPropertyGuard` enclosing class & exclusion diagnostics:** Rules targeting nested `@Configuration` classes or `@Bean` methods (`Outer$Inner#method`) now also match outer enclosing classes when checking `ConditionEvaluationReport.exclusions` and class-level `@Conditional` back-off reasons (including surfacing enclosing root-cause reasons when a nested class records `"Ancestor ... did not match"`), accurately reporting `EXCLUDED` or `BACKED_OFF` instead of `ABSENT_FROM_REPORT`.
- **Spring Boot `4.2.0` & Kotlin `2.4.21` baseline:** Verified all 7 modules and executable trap proof tests against Spring Boot `4.2.0` and Kotlin `2.4.21` (JDK 21), removing the now-redundant `-Xannotation-default-target=param-property` compiler argument.
- **`BT-SCHED-001` (`BuiltInRules.TASK_SCHEDULING_POOL_ORPHANED`):** Added Spring Boot `4.1+` `DefaultTaskSchedulerConfiguration#taskScheduler` consumer alongside `TaskSchedulingConfigurations$TaskSchedulerConfiguration#taskScheduler` (maintaining full backwards compatibility with Boot `4.0.x` and `3.x`).
- **`BT-AMQP-001` & `Boot3To4PackageMap`:** Added Spring Boot `4.2` RabbitMQ support for `org.springframework.boot.rabbitmq.autoconfigure.*` and `spring-boot-starter-rabbitmq` (catching upgrades from Boot `4.0–4.1` where keeping `spring-boot-starter-amqp`—now generic AMQP 1.0—silently drops RabbitMQ auto-configuration).

---

## [0.4.1] — 2026-12-09

### Added
- **Task Scheduling + Virtual Threads guard & live checks** *(thanks to Marco Davi for reporting `spring-framework#31900`)*:
  - `BT-SCHED-001` (`BuiltInRules.TASK_SCHEDULING_POOL_ORPHANED`): catches `spring.task.scheduling.pool.*` silently orphaned when `TaskSchedulingConfigurations$TaskSchedulerConfiguration#taskScheduler` backs off (e.g., under `spring.threads.virtual.enabled=true` or a custom `TaskScheduler` bean).
  - `LIVE-SCHED-001` (`BuiltInLiveChecks.TASK_SCHEDULING_CONFIG`): verifies `spring.task.scheduling.pool.size` on live `ThreadPoolTaskScheduler` and `spring.task.scheduling.simple.concurrency-limit` on live `SimpleAsyncTaskScheduler`.
  - `LIVE-SCHED-002` (`BuiltInLiveChecks.VIRTUAL_THREADS_FIXED_DELAY_SCHEDULING`): detects multiple `@Scheduled(fixedDelay = ...)` tasks registered on `SimpleAsyncTaskScheduler` via public `ScheduledTaskHolder` API, where all `fixedDelay` tasks serialize on a single scheduler thread (de-facto `concurrency=1`, bypassing `spring.task.scheduling.simple.concurrency-limit`, `spring-framework#31900`).
  - Paired unit tests and real Spring Boot `ApplicationContextRunner` proof tests (`VirtualThreadsTaskSchedulingTrapTest`).
- **Real output previews in `README.md`:** Added verbatim Startup Guard + Live Bean Verification (`BT-JDBC-001` + `LIVE-JDBC-001`) and Boot 3 → 4 `boot-truth-diff --format markdown` output examples plus direct links to the *Deep Tracks* Spring Boot 4 blog series.

### Fixed
- **Composite GitHub Action (`.github/actions/boot-truth-diff/action.yml`):** Now downloads published `boot-truth-diff` CLI releases (instead of invoking `./gradlew` inside caller repositories), safely passes inputs via environment variables, and updates an existing sticky PR comment (`<!-- boot-truth-diff-report -->`) rather than creating duplicate comments on each push.
- **`boot-truth-diff` CLI argument parser:** Supports `--format` before or after positional file paths, `--format=<value>`, `--help`, `--version`, and clean exit-code-1 diagnostics for missing/unparseable snapshots or unknown options.
- **`BT-SEC-001` false-negative in Spring Boot 4 WebFlux:** Narrowed expected consumers so core `org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration` no longer masks a backed-off `ServletWebSecurityAutoConfiguration` when no web security chain matched.
- **Custom rule env-var & system-property discovery:** `OrphanedPropertyGuard` now collects keys from `systemEnvironment` and `systemProperties` matching any active rule prefix (not only `spring.*` and `management.*`).

---

## [0.4.0] — Maven Central Release & Public Launch

### Added
- Maven Central publishing configuration across all 6 library/plugin modules (`boot-truth-core`, `boot-truth-junit`, `boot-truth-starter`, `boot-truth-diff`, `boot-truth-gradle-plugin`, `boot-truth-maven-plugin`) with complete POM metadata, sources/Javadoc JARs, in-memory PGP signing, and `packageCentralBundle` Central Portal ZIP task.
- Automated tag-driven GitHub Actions release pipeline (`.github/workflows/release.yml`) and release-notes categorization (`.github/release.yml`).
- Community & adoption documentation: `CONTRIBUTING.md`, GitHub issue/PR templates (including dedicated new-rule proposals), Java & Kotlin adoption quickstarts (`docs/QUICKSTART_JAVA.md`, `docs/QUICKSTART_KOTLIN.md`), Spring Boot 3 → 4 migration playbook (`docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md`), runnable demo scenarios (`docs/DEMO_SCENARIOS.md`), and release instructions (`docs/RELEASING.md`).
- Pure Java 21 ergonomics verification test (`JavaErgonomicsTest.java`) proving seamless Java adoption.

---

## [0.3.0] — Live Property-Value Verification

### Added
- **Live Property-Value Verification Engine** in `boot-truth-core`:
  - Public `LivePropertyCheck` SPI, `LiveVerificationViolation`, `LiveVerificationReport`, and `LivePropertyVerifier`.
  - 8 zero-bloat built-in live checks (`BuiltInLiveChecks`): `LIVE-JDBC-001` (Hikari pool & timeout), `LIVE-CACHE-001` (`ConcurrentMapCacheManager` fallback), `LIVE-VTHREADS-001` (Virtual Threads executor & concurrency limit), `LIVE-TASK-001` (platform `ThreadPoolTaskExecutor` pool sizing), `LIVE-KAFKA-001` (Kafka Virtual Threads executor), `LIVE-SEC-001` (active `SecurityFilterChain`/`SecurityWebFilterChain`), `LIVE-R2DBC-001` (`ConnectionPool`), `LIVE-OBS-001` (`OtlpMeterRegistry` / `PrometheusMeterRegistry` vs `SimpleMeterRegistry`).
- **Opt-in startup live verification** in `boot-truth-starter`:
  - `boot-truth.live-verification.enabled=true`, `boot-truth.live-verification.disabled-checks`, and automatic discovery of user-defined `@Bean LivePropertyCheck` beans.
- **6 new Spring Boot 4.0 built-in rules** in `BuiltInRules` (12 total):
  - `BT-OBS-001` (OTLP metrics export / missing Boot 4 `spring-boot-starter-opentelemetry`)
  - `BT-OBS-002` (Prometheus metrics export)
  - `BT-R2DBC-001` (R2DBC connection pooling back-off)
  - `BT-AMQP-001` (RabbitMQ listener container factory back-off)
  - `BT-VTHREADS-001` (Virtual Threads `applicationTaskExecutorVirtualThreads` back-off)
  - `BT-TASK-001` (orphaned `spring.task.execution.pool.*` when Virtual Threads or custom `Executor` is active)
- `BootTruthAssertions.assertLivePropertiesApplied()` in `boot-truth-junit` plus paired unit and real Spring Boot `4.0.10` `ApplicationContextRunner` proof tests for every rule.

### Fixed
- `OrphanedPropertyGuard` now detects enclosing `@Configuration` class back-off for `Class#method` rules and reads `management.*` keys from environment variables / system properties.

---

## [0.2.0] — Spring Boot 3 → 4 Upgrade Pack

### Added
- 58-entry Spring Boot 3 → 4 auto-configuration package relocation map with Boot 4 modular starter hints (`Boot3To4PackageMap`).
- Active `ClassSplitWarning` detection for Spring Boot 4's `SecurityAutoConfiguration` 3-way split.
- Ready-to-run Boot 3 vs. Boot 4 `/actuator/conditions` sample snapshots in `samples/`.
- Reusable composite GitHub Action (`.github/actions/boot-truth-diff/action.yml`) with PR comment support.
- Gradle (`boot-truth-gradle-plugin`, id `eu.grupavii.boottruth.diff`) and Maven (`boot-truth-maven-plugin`, goal `boot-truth:diff`) wrappers for `boot-truth-diff`.
- Runtime bean contract assertions in `BootTruthAssertions` (`assertKafkaListenerConfigApplied`, `assertSecurityFilterChainPresent`, `assertRSocketCustomizerPresent`).

---

## [0.1.0] — Core Foundation

### Added
- Multi-module Gradle build targeting Java 21+, Kotlin 2.2+, and Spring Boot `4.0.10`.
- `OrphanedPropertyGuard` in `boot-truth-core` with `ConditionEvaluationReport` + `BeanFactory` parse-phase cross-checking.
- Initial 6 built-in rules (`BT-CACHE-001`, `BT-CACHE-002`, `BT-JDBC-001`, `BT-RSOCKET-001`, `BT-KAFKA-001`, `BT-SEC-001`).
- Fluent JUnit 5 & AssertJ contract assertions in `boot-truth-junit` with 5 executable trap proof tests.
- Opt-in Spring Boot 4 `@AutoConfiguration` starter (`boot-truth-starter`) supporting `WARN`/`FAIL` modes, `disabled-rules`, and YAML `custom-rules`.
- Standalone zero-Spring `/actuator/conditions` diff engine & CLI (`boot-truth-diff`).
- Runnable Spring Boot 4 showcase (`boot-truth-examples`, `default` vs. `broken` profile) and `TRAP_CATALOG.md`.
