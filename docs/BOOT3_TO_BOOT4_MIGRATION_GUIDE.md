# Spring Boot 3 → 4 `@Conditional` Migration Playbook

Upgrading a service from Spring Boot 3.x to Spring Boot 4.0 rarely fails loudly when an auto-configuration backs off. Because Boot 4 modularized the old monolithic `spring-boot-autoconfigure` JAR into dedicated technology modules (`spring-boot-jdbc`, `spring-boot-cache`, `spring-boot-kafka`, `spring-boot-security`, `spring-boot-opentelemetry`, etc.), omitting a modular starter can silently drop an entire subsystem while `application.yml` still binds cleanly.

This playbook shows how to prepare on **Spring Boot 3.x** (with zero legacy runtime dependencies) and then use **BootTruth** on **Spring Boot 4.0+** as an objective, zero-guesswork cutover gate.

> **Why BootTruth runtime targets Spring Boot 4.0+ natively:** You do **not** need to add BootTruth to your Boot 3.x build. On Boot 3, simply capture a plain `/actuator/conditions` JSON baseline and run a quick pre-flight cleanup; once on Boot 4, `boot-truth-diff`, `boot-truth-junit`, and `boot-truth-starter` verify everything natively against Spring Boot 4's modularized architecture.

---

## Step 1 — Prepare in Spring Boot 3 & Capture Your Baseline Snapshot

### 1a. Quick Boot 3 Pre-Flight Checklist (Before Bumping to Boot 4)
1. **Audit `@SpringBootApplication(exclude = ...)` / `spring.autoconfigure.exclude`:** Note every excluded class — especially `SecurityAutoConfiguration`, which splits 3 ways in Boot 4.
2. **Audit raw library dependencies without starters:** Check `build.gradle(.kts)` / `pom.xml` for raw libraries like `caffeine`, `flyway-core`, `liquibase-core`, `spring-kafka`, or `micrometer-registry-otlp` that relied on Boot 3's monolithic `spring-boot-autoconfigure` JAR. In Boot 4 these require dedicated modular starters (`spring-boot-starter-*`).
3. **Check auxiliary beans:** Locate custom `DataSource`, `ConnectionFactory`, `Executor`, or `*ListenerContainerFactory` beans — plan to mark auxiliary beans `@Bean(defaultCandidate = false)` or delegate to Boot's `*Configurer` / customizers.
4. **Upgrade to latest Spring Boot 3.5.x first** and resolve deprecated property names so your Boot 3 baseline is clean.

### 1b. Capture the Boot 3 `/actuator/conditions` Baseline JSON

**Option A — From a running staging/local Boot 3 instance:**

Temporarily expose the `conditions` actuator endpoint (`management.endpoints.web.exposure.include=conditions`) and save the JSON response as your golden baseline:

```bash
curl -s http://localhost:8080/actuator/conditions > conditions-boot3.json
```

**Option B — Directly from a Boot 3 `@SpringBootTest` (no live HTTP server needed):**

If you don't want to expose `/actuator/conditions` over HTTP in Boot 3, drop a temporary test in your Boot 3 branch using Boot 3's built-in `ConditionsReportEndpoint`:

```java
@SpringBootTest(properties = "management.endpoint.conditions.access=read_only")
class CaptureBoot3BaselineTest {

    @Autowired ConditionsReportEndpoint conditionsEndpoint;
    @Autowired ObjectMapper objectMapper;

    @Test
    void exportBoot3ConditionsBaseline() throws Exception {
        Path out = Path.of("conditions-boot3.json");
        objectMapper.writerWithDefaultPrettyPrinter()
            .writeValue(out.toFile(), conditionsEndpoint.conditions());
    }
}
```

Commit `conditions-boot3.json` (or store it as a CI artifact) before bumping Spring Boot to `4.0.x`.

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

BootTruth uses a **92-entry Boot 3 → Boot 4 package relocation map** and **19 verified `ClassSplitWarning` rules** (`Boot3To4PackageMap`) so you immediately separate harmless package renames and clean class splits from genuine production regressions:

| Category | Risk | Meaning & Action |
|---|---|---|
| `RENAMED_IN_BOOT_4` | Info | Auto-configuration moved to its new Boot 4 modular package (`org.springframework.boot.<tech>.autoconfigure.*`) and still matched. Safe. |
| `DISAPPEARED_FROM_REPORT` | **Critical** | Auto-configuration matched in Boot 3 and completely vanished in Boot 4 — usually a **missing modular Boot 4 starter JAR** (BootTruth prints the exact starter hint). |
| `REGRESSION_POSITIVE_TO_NEGATIVE` | **High** | Auto-configuration (or its Boot 4 split replacement) is on the classpath, matched in Boot 3, and backed off in Boot 4 (includes the exact unmet `@Conditional*` reason). |
| `CLASS_SPLIT_WARNING` | **High** | Flags stale/partial exclusions and incomplete Boot 4 class splits across 19 splits (`SecurityAutoConfiguration`, `ReactiveSecurityAutoConfiguration`, OAuth2 Resource Server & Client, `ServletWebServerFactoryAutoConfiguration` / `ReactiveWebServerFactoryAutoConfiguration`, `HttpClientAutoConfiguration`, `JacksonAutoConfiguration`, `SqlInitializationAutoConfiguration`, `SessionAutoConfiguration`, `BatchAutoConfiguration`, Actuator Health, Management Contexts, and `OpenTelemetryAutoConfiguration`). |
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
4. **Virtual Threads orphaning `spring.task.*.pool.*` & serializing `fixedDelay` jobs (`BT-TASK-001`, `BT-SCHED-001`, `LIVE-TASK-001`, `LIVE-SCHED-001`, `LIVE-SCHED-002`)**
   - Enabling `spring.threads.virtual.enabled=true` switches `@Async` to `SimpleAsyncTaskExecutor` and `@EnableScheduling` to `SimpleAsyncTaskScheduler`, silently ignoring `spring.task.execution.pool.*` and `spring.task.scheduling.pool.size`. Migrate concurrency bounds to `spring.task.*.simple.concurrency-limit`, and watch out for [`spring-framework#31900`](https://github.com/spring-projects/spring-framework/issues/31900): `SimpleAsyncTaskScheduler` executes all `@Scheduled(fixedDelay = ...)` tasks inline on a single thread (de-facto concurrency = 1 regardless of `concurrency-limit`).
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
3. Add the reusable GitHub Action (`.github/actions/boot-truth-diff@v0.5.0`), `boot-truth-gradle-plugin`, or `boot-truth-maven-plugin` to block PR regressions before production cutover.

For the full verified trap catalog, 76-entry relocation table, and 17 Boot 4 class-split warnings, see [`TRAP_CATALOG.md`](../TRAP_CATALOG.md).
