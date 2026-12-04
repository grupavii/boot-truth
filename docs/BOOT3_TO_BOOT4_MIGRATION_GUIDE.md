# Spring Boot 3 → 4 `@Conditional` Migration Playbook

Upgrading a service from Spring Boot 3.x to Spring Boot 4.0 rarely fails loudly when an auto-configuration backs off. Because Boot 4 modularized the old monolithic `spring-boot-autoconfigure` JAR into dedicated technology modules (`spring-boot-jdbc`, `spring-boot-cache`, `spring-boot-kafka`, `spring-boot-security`, `spring-boot-opentelemetry`, etc.), omitting a modular starter can silently drop an entire subsystem while `application.yml` still binds cleanly.

This playbook shows how to use **BootTruth** as an objective, zero-guesswork cutover gate.

---

## Step 1 — Capture Your Boot 3 Baseline Snapshot

Before changing your Spring Boot version, expose `/actuator/conditions` in staging (or in a test container) and save the JSON response as your golden baseline:

```bash
curl -s http://localhost:8080/actuator/conditions > conditions-boot3.json
```

---

## Step 2 — Upgrade to Spring Boot 4.0 and Capture the Target Snapshot

Upgrade dependencies to Spring Boot 4.0.x, boot the service in staging/CI, and capture:

```bash
curl -s http://localhost:8080/actuator/conditions > conditions-boot4.json
```

---

## Step 3 — Run `boot-truth-diff` to Classify Every Auto-Configuration Change

```bash
boot-truth-diff conditions-boot3.json conditions-boot4.json \
  --format markdown \
  --fail-on-regression
```

BootTruth uses a **58-entry Boot 3 → Boot 4 package relocation map** (`Boot3To4PackageMap`) so you immediately separate harmless package renames from genuine production regressions:

| Category | Risk | Meaning & Action |
|---|---|---|
| `RENAMED_IN_BOOT_4` | Info | Auto-configuration moved to its new Boot 4 modular package (`org.springframework.boot.<tech>.autoconfigure.*`) and still matched. Safe. |
| `DISAPPEARED_FROM_REPORT` | **Critical** | Auto-configuration matched in Boot 3 and completely vanished in Boot 4 — usually a **missing modular Boot 4 starter JAR** (BootTruth prints the exact starter hint). |
| `REGRESSION_POSITIVE_TO_NEGATIVE` | **High** | Auto-configuration is on the classpath, matched in Boot 3, and backed off in Boot 4 (includes the exact unmet `@Conditional*` reason). |
| `CLASS_SPLIT_WARNING` | **High** | Flags Boot 4 class splits such as `SecurityAutoConfiguration` → `SecurityAutoConfiguration` + `UserDetailsServiceAutoConfiguration` + `ServletWebSecurityAutoConfiguration`. |
| `ACTIVATED_NEGATIVE_TO_POSITIVE` | Medium | Previously inactive auto-configuration turned on (e.g., fallback `SimpleCacheConfiguration` or unexpected default `SecurityFilterChain`). |

---

## Step 4 — Check the Top 5 Spring Boot 4.0 Silent Migration Traps

1. **`SecurityAutoConfiguration` 3-way split (`BT-SEC-001`, `LIVE-SEC-001`)**
   - Copying a Boot 3 `exclude = SecurityAutoConfiguration.class` either crashes `UserDetailsServiceAutoConfiguration` (missing `SecurityProperties`) or leaves `ServletWebSecurityAutoConfiguration` silently wiring a default `SecurityFilterChain`.
   - Always assert your expected security chains via `assertSecurityFilterChainPresent()` and review `ClassSplitWarning` in `boot-truth-diff`.
2. **OTLP metrics requiring `spring-boot-starter-opentelemetry` (`BT-OBS-001`, `LIVE-OBS-001`)**
   - In Boot 4.0, `OtlpMetricsExportAutoConfiguration` requires **both** `OtlpMeterRegistry` (`micrometer-registry-otlp`) **and** `OpenTelemetryProperties` (`spring-boot-starter-opentelemetry`). Missing the latter silently degrades metrics to in-memory `SimpleMeterRegistry`.
3. **Custom `DataSource` / `ConnectionFactory` / `Executor` beans (`BT-JDBC-001`, `BT-R2DBC-001`, `BT-VTHREADS-001`)**
   - Auxiliary beans without `@Bean(defaultCandidate = false)` cause primary Hikari, R2DBC pool, or Virtual Threads auto-configuration to back off silently.
4. **Virtual Threads orphaning `spring.task.execution.pool.*` (`BT-TASK-001`, `LIVE-TASK-001`)**
   - Enabling `spring.threads.virtual.enabled=true` switches `@Async` to `SimpleAsyncTaskExecutor`, where `spring.task.execution.pool.core-size`/`max-size` are 100% ignored and concurrency becomes **unbounded**. Migrate concurrency caps to `spring.task.execution.simple.concurrency-limit`.
5. **Custom Kafka / RabbitMQ listener container factories (`BT-KAFKA-001`, `BT-AMQP-001`)**
   - Replacing `kafkaListenerContainerFactory` or `rabbitListenerContainerFactory` with a bare bean drops YAML concurrency, prefetch, and Virtual Threads unless you inject the matching `*ListenerContainerFactoryConfigurer` (or use `ContainerCustomizer`).

---

## Step 5 — Lock In CI & Staging Guardrails

1. Add `InfrastructureContractTest` using `boot-truth-junit`:
   - `assertNoOrphanedProperties()`
   - `assertLivePropertiesApplied()`
2. Enable `boot-truth-starter` in `application-staging.yml` with:
   ```yaml
   boot-truth:
     enabled: true
     mode: FAIL
     live-verification:
       enabled: true
   ```
3. Add the reusable GitHub Action (`.github/actions/boot-truth-diff@v0.4.0`), `boot-truth-gradle-plugin`, or `boot-truth-maven-plugin` to block PR regressions before production cutover.

For the full verified trap catalog and 58-entry relocation table, see [`TRAP_CATALOG.md`](../TRAP_CATALOG.md).
