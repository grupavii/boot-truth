# BootTruth

[![Maven Central](https://img.shields.io/maven-central/v/eu.grupavii.boottruth/boot-truth-core?label=Maven%20Central)](https://central.sonatype.com/search?q=g:eu.grupavii.boottruth)
[![CI](https://github.com/grupavii/boot-truth/actions/workflows/ci.yml/badge.svg)](https://github.com/grupavii/boot-truth/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

**Stop trusting `application.yml`. Verify the Spring Boot beans that actually boot.**

In Spring Boot 3 & 4, property binding (`@EnableConfigurationProperties`) and conditional auto-configuration (`@Conditional*`) run as two decoupled pipelines. Valid YAML properties can parse cleanly with zero warnings while the auto-configured bean meant to consume them silently backs off—leaving production with default 10-connection Hikari pools, unbounded `ConcurrentMapCacheManager` caches, single-threaded Kafka consumers, or skipped security chains.

**BootTruth** closes that gap across three layers:
1. **Startup Guard (`boot-truth-starter`)** — Detects explicitly configured YAML properties whose expected auto-configuration backed off (`WARN` in dev, `FAIL` in CI/staging).
2. **Contract Assertions (`boot-truth-junit`)** — One-line JUnit assertions for `@SpringBootTest` and `ApplicationContextRunner` proving your critical infrastructure beans actually wired up.
3. **Runtime & Upgrade Diff (`boot-truth-diff`)** — Standalone CLI comparing `/actuator/conditions` JSON snapshots between **Spring Boot 3 → 4 upgrades** or **staging → prod**, catching flipped conditions and missing Boot 4 modular starter JARs.

---

## Modules

| Module | Purpose |
|---|---|
| [`boot-truth-core`](boot-truth-core) | `OrphanedPropertyGuard`, `LivePropertyVerifier`, `ConditionReportAssert`, and 13 built-in Spring Boot rules (`CACHE`, `JDBC`, `RSOCKET`, `KAFKA`, `SEC`, `OBS`, `R2DBC`, `AMQP`, `VTHREADS`, `TASK`, `SCHED`) + 10 live bean checks. |
| [`boot-truth-junit`](boot-truth-junit) | Fluent contract assertions for `@SpringBootTest` and `ApplicationContextRunner`. |
| [`boot-truth-starter`](boot-truth-starter) | Opt-in Spring Boot 4 `@AutoConfiguration` (`boot-truth.mode=WARN\|FAIL`), live bean verification, and custom YAML rules. |
| [`boot-truth-diff`](boot-truth-diff) | Standalone `/actuator/conditions` snapshot diff engine & CLI (`text`, `markdown`, `json`). |
| [`boot-truth-gradle-plugin`](boot-truth-gradle-plugin) | Gradle plugin (`eu.grupavii.boottruth.diff`) running `bootTruthDiff` directly in Gradle verification builds. |
| [`boot-truth-maven-plugin`](boot-truth-maven-plugin) | Maven plugin (`boot-truth:diff`, `verify` phase) for running snapshot drift checks in Maven pipelines. |
| [`boot-truth-examples`](boot-truth-examples) | Runnable Spring Boot 4 showcase (`default` vs. `broken` profile) demonstrating silent Hikari back-off caught live. |

---

## Quickstart

### 1. Run all tests (zero Docker required)

```bash
./gradlew check
```

### 2. Assert infrastructure contracts in `@SpringBootTest`

```kotlin
@SpringBootTest
class InfrastructureContractTest(
    private val context: ConfigurableApplicationContext,
) {
    @Test
    fun `critical yaml configuration must not be silently ignored`() {
        BootTruthAssertions.verify(context)
            .assertNoOrphanedProperties()
            .assertNoSilentCacheFallback()
            .assertHikariPoolConfigApplied(expectedMaxPoolSize = 25)
            .assertKafkaListenerConfigApplied(expectedConcurrency = 4, expectVirtualThreads = true)
            .assertSecurityFilterChainPresent()
    }
}
```

### 3. Enable opt-in startup guard & live property verification in `application.yml`

```yaml
boot-truth:
  enabled: true
  mode: FAIL # WARN (default) logs diagnostics; FAIL aborts startup in CI/staging
  live-verification:
    enabled: true # Optional: verify live bean values (Hikari, Cache, Virtual Threads, R2DBC, Micrometer, Security, Kafka)
```

### 4. Diff `/actuator/conditions` before a Spring Boot 3 → 4 cutover (10-second demo)

Try the included Boot 3 vs. Boot 4 snapshots in [`samples/`](samples):

```bash
./gradlew :boot-truth-diff:run --args="samples/baseline-boot3.json samples/target-boot4.json --format markdown --fail-on-regression"
```

Or drop the reusable composite GitHub Action into any PR workflow:

```yaml
- uses: grupavii/boot-truth/.github/actions/boot-truth-diff@v0.4.0
  with:
    baseline: samples/baseline-boot3.json
    target: samples/target-boot4.json
    version: "0.4.0"
    fail-on-regression: "true"
    comment-on-pr: "true"
```

Or run the diff directly inside **Gradle** or **Maven** builds:

```kotlin
// build.gradle.kts (plugin id: eu.grupavii.boottruth.diff)
bootTruthDiff {
    baseline.set(file("samples/baseline-boot3.json"))
    target.set(file("samples/target-boot4.json"))
    format.set("markdown")
    failOnRegression.set(true)
    outputFile.set(layout.buildDirectory.file("reports/boot-truth/diff.md"))
}
```

```xml
<!-- pom.xml (mvn boot-truth:diff / bound to verify phase) -->
<plugin>
  <groupId>eu.grupavii.boottruth</groupId>
  <artifactId>boot-truth-maven-plugin</artifactId>
  <version>${boot-truth.version}</version>
  <configuration>
    <baseline>${project.basedir}/samples/baseline-boot3.json</baseline>
    <target>${project.basedir}/samples/target-boot4.json</target>
    <format>markdown</format>
    <failOnRegression>true</failOnRegression>
    <outputFile>${project.build.directory}/reports/boot-truth/diff.md</outputFile>
  </configuration>
</plugin>
```

---

## Built-In Rule Catalog (13 Rules + 10 Live Checks)

| Rule ID | Watched Property Prefix | Expected Consumer | Silent Production Trap Prevented |
|---|---|---|---|
| `BT-CACHE-001` | `spring.cache.caffeine` | `CaffeineCacheConfiguration` | Silent fallback to unbounded `ConcurrentMapCacheManager` |
| `BT-CACHE-002` | `spring.cache.redis` | `RedisCacheConfiguration` | Missing `spring-boot-data-redis` module or `RedisConnectionFactory` |
| `BT-JDBC-001` | `spring.datasource.hikari` | `DataSourceConfiguration$Hikari` | Custom `DataSource` bean silently reverting Hikari pool to 10 connections |
| `BT-RSOCKET-001` | `spring.rsocket.server.fragment-size` | `RSocketServerAutoConfiguration$EmbeddedServerConfiguration` | WebFlux WebSocket RSocket ignoring `fragment-size` (`16MB` frame crash) |
| `BT-KAFKA-001` | `spring.kafka.listener` | `KafkaAnnotationDrivenConfiguration#kafkaListenerContainerFactory` | Custom listener factory dropping YAML concurrency & Virtual Threads |
| `BT-SEC-001` | `spring.security` | `ServletWebSecurityAutoConfiguration` / `ReactiveWebSecurityAutoConfiguration` | Servlet security chain silently skipped in reactive WebFlux context |
| `BT-OBS-001` | `management.otlp.metrics.export` | `OtlpMetricsExportAutoConfiguration` | Boot 4 missing `spring-boot-starter-opentelemetry` silently falling back to `SimpleMeterRegistry` |
| `BT-OBS-002` | `management.prometheus.metrics.export` | `PrometheusMetricsExportAutoConfiguration` | Missing `micrometer-registry-prometheus` silently falling back to `SimpleMeterRegistry` |
| `BT-R2DBC-001` | `spring.r2dbc.pool` | `ConnectionFactoryConfigurations$PoolConfiguration$PooledConnectionFactoryConfiguration` | Missing `r2dbc-pool` or custom `ConnectionFactory` silently falling back to unpooled connections |
| `BT-AMQP-001` | `spring.rabbitmq.listener` | `RabbitAnnotationDrivenConfiguration#simpleRabbitListenerContainerFactory` | Custom RabbitMQ listener factory dropping YAML concurrency & prefetch |
| `BT-VTHREADS-001` | `spring.threads.virtual.enabled=true` | `TaskExecutorConfigurations$TaskExecutorConfiguration#applicationTaskExecutorVirtualThreads` | Custom `Executor` bean silently reverting `@Async` to platform threads |
| `BT-TASK-001` | `spring.task.execution.pool` | `TaskExecutorConfigurations$TaskExecutorConfiguration#applicationTaskExecutor` | Enabling Virtual Threads silently ignoring execution pool caps (unbounded concurrency) |
| `BT-SCHED-001` | `spring.task.scheduling.pool` | `TaskSchedulingConfigurations$TaskSchedulerConfiguration#taskScheduler` | Enabling Virtual Threads silently ignoring `spring.task.scheduling.pool.size` (paired with `LIVE-SCHED-001` & `LIVE-SCHED-002` for `fixedDelay` de-facto concurrency = 1, `spring-framework#31900`) |

---

## Guides, Quickstarts & Deep Dives

- **Java 21+ Adoption Quickstart:** [docs/QUICKSTART_JAVA.md](docs/QUICKSTART_JAVA.md)
- **Kotlin 2.2+ Adoption Quickstart:** [docs/QUICKSTART_KOTLIN.md](docs/QUICKSTART_KOTLIN.md)
- **Spring Boot 3 → 4 Migration Playbook:** [docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md](docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md)
- **Runnable Demo Scenarios:** [docs/DEMO_SCENARIOS.md](docs/DEMO_SCENARIOS.md)
- **Complete Trap & Boot 3 → 4 Relocation Catalog:** [TRAP_CATALOG.md](TRAP_CATALOG.md)
- **Roadmap & Changelog:** [ROADMAP.md](ROADMAP.md) · [CHANGELOG.md](CHANGELOG.md)
- **Contributing & Releasing:** [CONTRIBUTING.md](CONTRIBUTING.md) · [docs/RELEASING.md](docs/RELEASING.md)
- **Blog Deep-Dive:** *Deep Tracks: When Spring Boot 4 Lies to You (`@Conditional` Traps)* — [grupavii.eu/blog](https://grupavii.eu/blog/)
- **Production Origin Story:** *The Trail That Went Cold: Debugging Silent Spring Boot RSocket Fragmentation Failures* — [grupavii.eu/blog/the-trail-that-went-cold/](https://grupavii.eu/blog/the-trail-that-went-cold/)

---

## License

Apache License 2.0 — see [LICENSE](LICENSE).  
Created and maintained by **Szymon Kaczorowski** / [Grupa VII](https://grupavii.eu).
