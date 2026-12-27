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

## What It Catches (Real Output)

### Startup Guard & Live Bean Verification (`boot-truth-starter`, `mode=FAIL`)

When an auxiliary `reportingDataSource` bean silently causes `DataSourceConfiguration$Hikari` to back off, Spring Boot normally starts with zero warnings while reverting your pool to 10 connections and a 30s timeout. With BootTruth enabled:

```text
BootTruthStartupFailureException: BootTruth detected 1 orphaned property violation(s) (17 rules evaluated):

[ERROR] BT-JDBC-001: Hikari pool properties are configured under spring.datasource.hikari.*, but auto-configured DataSourceConfiguration.Hikari backed off (e.g., due to a custom DataSource bean).
  Configured properties : spring.datasource.hikari.connection-timeout, spring.datasource.hikari.maximum-pool-size
  Expected consumers    : DataSourceConfiguration$Hikari
  Observed status       : BACKED_OFF
  Condition details     : DataSourceAutoConfiguration$PooledDataSourceConfiguration: @ConditionalOnMissingBean (types: javax.sql.DataSource,javax.sql.XADataSource; SearchStrategy: all) found beans of type 'javax.sql.DataSource' reportingDataSource
  Remediation           : Mark auxiliary DataSource beans with @Bean(defaultCandidate = false), or explicitly bind @ConfigurationProperties onto your custom HikariDataSource bean and verify pool size in a startup test.

BootTruth live verification detected 2 mismatch(es) (13 checks evaluated):

[ERROR] LIVE-JDBC-001: Live HikariDataSource 'reportingDataSource' maximumPoolSize=10 does not match configured spring.datasource.hikari.maximum-pool-size=25.
  Configured property   : spring.datasource.hikari.maximum-pool-size
  Expected live value   : 25
  Observed live value   : 10
  Inspected bean        : reportingDataSource

[ERROR] LIVE-JDBC-001: Live HikariDataSource 'reportingDataSource' connectionTimeout=30000ms does not match configured spring.datasource.hikari.connection-timeout=5000ms.
  Configured property   : spring.datasource.hikari.connection-timeout
  Expected live value   : 5000ms
  Observed live value   : 30000ms
  Inspected bean        : reportingDataSource
```

### Spring Boot 3 → 4 `/actuator/conditions` Diff (`boot-truth-diff --format markdown`)

```markdown
## BootTruth Conditions Diff - `DRIFT DETECTED`

| Category | Count |
|---|---|
| Regressions (Positive -> Negative) | **1** |
| Disappeared Auto-Configurations | **1** |
| Boot 4 Split Class Warnings | **1** |
| Newly Activated (Negative -> Positive) | 1 |
| Newly Added | 1 |

### Regressions (Positive -> Negative)
- **`org.springframework.boot.autoconfigure.cache.CaffeineCacheConfiguration`**: OnClassCondition: @ConditionalOnClass did not find required class 'com.github.benmanes.caffeine.cache.Caffeine'

### Disappeared Auto-Configurations (Check Boot 4 Modular Starters)
- **`org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration`**: Present in baseline positiveMatches, completely absent in target (verify Spring Boot 4 modular starter: spring-boot-starter-kafka).

### Boot 4 Split Class Warnings (Review Exclusions & Replacements)
- **`org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration`**: Spring Boot 4 split SecurityAutoConfiguration: excluding only SecurityAutoConfiguration no longer disables ServletWebSecurityAutoConfiguration or UserDetailsServiceAutoConfiguration. Exclusion detected while Boot 4 replacement(s) remained active: org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration

### Newly Activated (Negative -> Positive)
- `org.springframework.boot.cache.autoconfigure.SimpleCacheConfiguration`
```

---

## Modules

| Module | Purpose |
|---|---|
| [`boot-truth-core`](boot-truth-core) | `OrphanedPropertyGuard`, `LivePropertyVerifier`, `ClassicBridgeDetector` (`BT-CLASSIC-001`), `ConditionReportAssert`, and 45 built-in Spring Boot rules (`CACHE`, `JDBC`, `JPA`, `REDIS`, `MONGO`, `SESSION`, `QUARTZ`, `MAIL`, `GRAPHQL`, `BATCH`, `JMS`, `AMQP`, `RSOCKET`, `KAFKA`, `SEC`, `OAUTH2`, `SSL`, `HTTP`, `R4J`, `OBS`, `R2DBC`, `VTHREADS`, `TASK`, `SCHED`, `JACKSON`, `FLYWAY`, `LIQUIBASE`) + 30 live bean checks (+ opt-in `LIVE-JPA-002`). |
| [`boot-truth-junit`](boot-truth-junit) | Fluent contract assertions for `@SpringBootTest` and `ApplicationContextRunner`. |
| [`boot-truth-starter`](boot-truth-starter) | Opt-in Spring Boot 4 `@AutoConfiguration` (`boot-truth.mode=WARN\|FAIL`), live bean verification, custom YAML/SPI rules, and optional zero-bloat `/actuator/boottruth` diagnostics endpoint. |
| [`boot-truth-diff`](boot-truth-diff) | Standalone `/actuator/conditions` snapshot diff engine & CLI (`text`, `markdown`, `json`, `sarif`) plus multi-service `fleet` aggregation & SHA-256 attestation export (`--attestation-out`). |
| [`boot-truth-autofix`](boot-truth-autofix) | Standalone zero-Spring deterministic, format-preserving auto-remediation engine & CLI (`--dry-run` unified diff preview & `--apply`) for Boot 3 → 4 YAML/`.properties` migrations, `spring.cache.type` pins, opt-in `--include-build-files` modular starter patches, and harness-agnostic **agent remediation briefs** (`--format agent-prompt|agent-json`, `--agent-prompt-out`) with exact `path:line` source locations for code-level refactors. |
| [`boot-truth-gradle-plugin`](boot-truth-gradle-plugin) | Gradle plugin (`eu.grupavii.boottruth.diff`) running `bootTruthDiff` and multi-service `bootTruthFleetDiff` (with SHA-256 attestation export) directly in Gradle verification builds. |
| [`boot-truth-maven-plugin`](boot-truth-maven-plugin) | Maven plugin (`boot-truth:diff` and `boot-truth:fleet-diff`, `verify` phase) for running single-service and multi-service fleet drift checks with attestation export in Maven pipelines. |
| [`boot-truth-examples`](boot-truth-examples) | Runnable Spring Boot 4 showcase (`default` vs. `broken`, `broken-jackson`, `broken-httpclient`, `broken-resilience4j`, `broken-vthreads` profiles) demonstrating live verification and `/actuator/boottruth` diagnostics. |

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
# Via Gradle in this repo
./gradlew :boot-truth-diff:run --args="samples/baseline-boot3.json samples/target-boot4.json --format markdown --fail-on-regression"

# Zero-install via JBang (Java 21+)
jbang boot-truth-diff@grupavii/boot-truth samples/baseline-boot3.json samples/target-boot4.json --format markdown --fail-on-regression
jbang boot-truth-autofix@grupavii/boot-truth --project . --dry-run

# Or standalone executable fat-JAR from GitHub Releases
java -jar boot-truth-diff-1.0.0-all.jar samples/baseline-boot3.json samples/target-boot4.json --format markdown --fail-on-regression
java -jar boot-truth-autofix-1.0.0-all.jar --project . --dry-run
java -jar boot-truth-autofix-1.0.0-all.jar --project . --format agent-prompt --agent-prompt-out boot-truth-agent-brief.md
```

Or drop the reusable composite GitHub Action into any PR workflow:

```yaml
- uses: grupavii/boot-truth/.github/actions/boot-truth-diff@v1.0.0
  with:
    baseline: samples/baseline-boot3.json
    target: samples/target-boot4.json
    version: "1.0.0"
    fail-on-regression: "true"
    comment-on-pr: "true"
    # Optional: suppress approved drifts (or commit a .boot-truth-ignore file in repo root)
    # ignore-file: .boot-truth-ignore
    # ignore: |
    #   disappeared:KafkaAutoConfiguration
```

Or run the diff directly inside **Gradle** or **Maven** builds:

```kotlin
// build.gradle.kts (plugin id: eu.grupavii.boottruth.diff)
bootTruthDiff {
    baseline.set(file("samples/baseline-boot3.json"))
    target.set(file("samples/target-boot4.json"))
    format.set("markdown")
    failOnRegression.set(true)
    // Optional: auto-loads .boot-truth-ignore from project root if present
    // ignorePatterns.add("disappeared:KafkaAutoConfiguration")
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

## Built-In Rule Catalog (45 Rules + `BT-CLASSIC-001` + 30 Live Checks + Opt-In `LIVE-JPA-002`)

| Rule ID | Watched Property Prefix | Expected Consumer | Silent Production Trap Prevented |
|---|---|---|---|
| `BT-CACHE-001` | `spring.cache.caffeine` | `CaffeineCacheConfiguration` | Silent fallback to unbounded `ConcurrentMapCacheManager` (paired with `LIVE-CACHE-001`) |
| `BT-CACHE-002` | `spring.cache.redis` | `RedisCacheConfiguration` | Missing `spring-boot-starter-data-redis` module or `RedisConnectionFactory` (paired with `LIVE-CACHE-001`) |
| `BT-JDBC-001` | `spring.datasource.hikari` | `DataSourceConfiguration$Hikari` | Custom `DataSource` bean silently reverting Hikari pool to 10 connections (paired with `LIVE-JDBC-001`) |
| `BT-JPA-001` | `spring.jpa` | `JpaBaseConfiguration#entityManagerFactory` | Missing Boot 4 `spring-boot-starter-data-jpa`, custom `EntityManagerFactory` dropping `spring.jpa.properties.*` / `hibernate.ddl-auto`, or manual OSIV bypassing `open-in-view=false` (paired with `LIVE-JPA-001` & opt-in `LIVE-JPA-002`) |
| `BT-REDIS-001` | `spring.data.redis` | `LettuceConnectionConfiguration#redisConnectionFactory*` / `JedisConnectionConfiguration#redisConnectionFactory*` | Missing Boot 4 `spring-boot-starter-data-redis`, custom `RedisConnectionFactory` dropping timeouts/TLS/pool settings, or missing `commons-pool2` silently running unpooled (paired with `LIVE-REDIS-001`) |
| `BT-MONGO-001` | `spring.mongodb`, `spring.data.mongodb` | `MongoAutoConfiguration#mongo` / `MongoReactiveAutoConfiguration#reactiveStreamsMongoClient` | Missing Boot 4 `spring-boot-starter-data-mongodb`, legacy Boot 3 `spring.data.mongodb.*` connection keys silently ignored on Boot 4 (`spring.mongodb.*`), or custom `MongoClient` dropping URI/database/TLS (paired with `LIVE-MONGO-001`) |
| `BT-SESSION-001` | `spring.session` | `JdbcSessionAutoConfiguration` / `SessionDataRedisAutoConfiguration$*RedisSessionConfiguration` | Missing Boot 4 `spring-boot-starter-session-data-redis`/`jdbc`, legacy Boot 3 `spring.session.redis.*` / `store-type` drift, or custom `SessionRepository` reverting sessions to in-memory storage (paired with `LIVE-SESSION-001`) |
| `BT-QUARTZ-001`..`002` | `spring.quartz`, `spring.quartz.job-store-type`, `spring.quartz.jdbc` | `QuartzAutoConfiguration#quartzScheduler` / `QuartzAutoConfiguration$JdbcStoreTypeConfiguration` | Missing `spring-boot-starter-quartz`, custom `SchedulerFactoryBean`, or JDBC job-store back-off silently reverting to in-memory `RAMJobStore` (paired with `LIVE-QUARTZ-001`) |
| `BT-MAIL-001` | `spring.mail` | `MailSenderPropertiesConfiguration#mailSender` / `MailSenderJndiConfiguration#mailSender` | Missing `spring-boot-starter-mail`, missing `spring.mail.host`, or bare custom `JavaMailSender` dropping host, port, credentials, and TLS/SSL bundle settings (paired with `LIVE-MAIL-001`) |
| `BT-GRAPHQL-001` | `spring.graphql` | `GraphQlAutoConfiguration#graphQlSource` | Missing `spring-boot-starter-graphql`, missing `.graphqls` schemas, Boot 3 `spring.graphql.path` drift, transport back-off, or bare `GraphQlSource` leaving introspection enabled (paired with `LIVE-GRAPHQL-001`) |
| `BT-BATCH-001`..`002` | `spring.batch`, `spring.batch.jdbc` | `BatchAutoConfiguration` / `BatchJdbcAutoConfiguration` | Missing `spring-boot-starter-batch` / Boot 4 `spring-boot-starter-batch-jdbc` (silent `ResourcelessJobRepository` fallback) or `@EnableBatchProcessing` disabling Boot's Batch auto-configuration (paired with `LIVE-BATCH-001`) |
| `BT-JMS-001`..`002` | `spring.jms.listener`, `spring.jms.template`, `spring.jms.pub-sub-domain` | `JmsAnnotationDrivenConfiguration#jmsListenerContainerFactory` / `JmsTemplateConfiguration#jmsTemplate` | Missing `spring-boot-starter-jms` or bare custom `JmsTemplate` / `DefaultJmsListenerContainerFactory` dropping concurrency, timeouts, QoS, and `pub-sub-domain` (paired with `LIVE-JMS-001`) |
| `BT-AMQP-002`..`003` | `spring.amqp`, `spring.amqp.listener` | `AmqpConnectionFactoryConfiguration#amqpConnectionFactory` / `AmqpAnnotationDrivenConfiguration#amqpMessageListenerContainerFactory` | Missing Boot 4.2 AMQP 1.0 `spring-boot-starter-amqp` or bare custom `AmqpConnectionFactory` / `AmqpMessageListenerContainerFactory` back-off (paired with `LIVE-AMQP-002`) |
| `BT-RSOCKET-001` | `spring.rsocket.server.fragment-size` | `RSocketServerAutoConfiguration$EmbeddedServerConfiguration` | WebFlux WebSocket RSocket ignoring `fragment-size` (`16MB` frame crash; paired with `LIVE-RSOCKET-001`) |
| `BT-KAFKA-001` | `spring.kafka.listener` | `KafkaAnnotationDrivenConfiguration#kafkaListenerContainerFactory` | Custom listener factory dropping YAML concurrency & Virtual Threads (paired with `LIVE-KAFKA-001`) |
| `BT-SEC-001` | `spring.security` | `ServletWebSecurityAutoConfiguration` / `ReactiveWebSecurityAutoConfiguration` | Servlet security chain silently skipped in reactive WebFlux context (paired with `LIVE-SEC-001`) |
| `BT-OAUTH2-001` | `spring.security.oauth2.resourceserver.*` | `JwtDecoderConfiguration` / `OpaqueTokenIntrospectionConfiguration` *(Servlet & Reactive)* | Missing `spring-boot-starter-security-oauth2-resource-server`, custom decoder/converter, or custom `SecurityFilterChain` silently skipping JWT/opaque validation (paired with `LIVE-OAUTH2-001`) |
| `BT-OAUTH2-002` | `spring.security.oauth2.client` | `ClientRegistrationRepositoryConfiguration` *(Servlet & Reactive)* | Missing `spring-boot-starter-security-oauth2-client` or custom `ClientRegistrationRepository` shadowing YAML registrations (paired with `LIVE-OAUTH2-002`) |
| `BT-SSL-001` | `spring.ssl.bundle`, `server.ssl.bundle` | `SslAutoConfiguration#sslBundleRegistry` | Custom `SslBundles` shadowing YAML PEM/JKS bundles, expired certificates (`SslInfo`), dangling SNI/server bundle refs, or mTLS `client-auth` wiped (paired with `LIVE-SSL-001`) |
| `BT-OBS-001` | `management.otlp.metrics.export` | `OtlpMetricsExportAutoConfiguration` | Boot 4 missing `spring-boot-starter-opentelemetry` silently falling back to `SimpleMeterRegistry` (paired with `LIVE-OBS-001`) |
| `BT-OBS-002` | `management.prometheus.metrics.export` | `PrometheusMetricsExportAutoConfiguration` | Missing `micrometer-registry-prometheus` silently falling back to `SimpleMeterRegistry` (paired with `LIVE-OBS-001`) |
| `BT-OBS-003` | `management.otlp.tracing` / `management.opentelemetry.tracing.export.otlp` | `OtlpTracingConfigurations$Exporters#otlp*SpanExporter` | Boot 4.1+ property rename, missing `spring-boot-starter-opentelemetry`, or custom/transport-mismatched exporter silently dropping OTLP traces (paired with `LIVE-OBS-002`) |
| `BT-OBS-004` | `management.otlp.logging` / `management.opentelemetry.logging.export.otlp` | `OtlpLoggingConfigurations$Exporters#otlp*LogRecordExporter` | Boot 4.1+ property rename, missing `spring-boot-starter-opentelemetry`, or custom/transport-mismatched exporter silently dropping OTLP logs (paired with `LIVE-OBS-003`) |
| `BT-HTTP-001`..`003` | `spring.http.clients.*` / `spring.http.client.*` / `spring.http.reactiveclient.*` | `HttpClientAutoConfiguration` / `ImperativeHttpClientAutoConfiguration` / `ReactiveHttpClientAutoConfiguration` | Missing Boot 4 `spring-boot-starter-restclient`/`webclient`, legacy Boot 3 keys, WebFlux imperative back-off, or bare `RestClient.Builder`/`WebClient.Builder`/`HttpClientSettings` dropping timeouts & SSL bundles (paired with `LIVE-HTTP-001`) |
| `BT-R4J-001`..`006` | `resilience4j.{circuitbreaker,retry,ratelimiter,bulkhead,timelimiter,thread-pool-bulkhead}` | `{CircuitBreaker,Retry,RateLimiter,Bulkhead,TimeLimiter}AutoConfiguration#*Registry` | Missing `resilience4j-spring-boot4` or custom `*Registry` beans silently reverting thresholds/limits back to defaults (paired with `LIVE-R4J-001`) |
| `BT-R2DBC-001` | `spring.r2dbc.pool` | `ConnectionFactoryConfigurations$PoolConfiguration$PooledConnectionFactoryConfiguration` | Missing `r2dbc-pool` or custom `ConnectionFactory` silently falling back to unpooled connections (paired with `LIVE-R2DBC-001`) |
| `BT-AMQP-001` | `spring.rabbitmq.listener` | `RabbitAnnotationDrivenConfiguration#simpleRabbitListenerContainerFactory` | Custom RabbitMQ listener factory or Boot 4.2 `starter-amqp` vs `starter-rabbitmq` swap dropping YAML concurrency, prefetch & Virtual Threads (paired with `LIVE-AMQP-001`) |
| `BT-VTHREADS-001` | `spring.threads.virtual.enabled=true` | `TaskExecutorConfigurations$TaskExecutorConfiguration#applicationTaskExecutorVirtualThreads` | Custom `Executor` bean silently reverting `@Async` to platform threads (paired with `LIVE-VTHREADS-001`) |
| `BT-TASK-001` | `spring.task.execution.pool` | `TaskExecutorConfigurations$TaskExecutorConfiguration#applicationTaskExecutor` | Enabling Virtual Threads silently ignoring execution pool caps (unbounded concurrency; paired with `LIVE-TASK-001`) |
| `BT-SCHED-001` | `spring.task.scheduling.pool` | `DefaultTaskSchedulerConfiguration#taskScheduler` *(4.1+)* / `TaskSchedulingConfigurations$TaskSchedulerConfiguration#taskScheduler` *(4.0)* | Enabling Virtual Threads silently ignoring `spring.task.scheduling.pool.size` (paired with `LIVE-SCHED-001` & `LIVE-SCHED-002` for `fixedDelay` de-facto concurrency = 1, `spring-framework#31900`) |
| `BT-JACKSON-001` | `spring.jackson` | `JacksonAutoConfiguration#jacksonJsonMapper` *(Boot 4)* / `JacksonObjectMapperConfiguration#jacksonObjectMapper` *(Boot 3)* | Second `@Bean JsonMapper` / `ObjectMapper` silently killing every `spring.jackson.*` setting (paired with `LIVE-JACKSON-001`) |
| `BT-JACKSON-002` | `spring.jackson2` | `Jackson2AutoConfiguration$JacksonObjectMapperConfiguration#jackson2ObjectMapper` *(Boot 4)* | Orphaned `spring.jackson2.*` settings from missing `spring-boot-jackson2`, custom Jackson 2 `@Bean ObjectMapper` back-off, or Jackson 2 vs. Jackson 3 auto-configuration mixups |
| `BT-FLYWAY-001` | `spring.flyway` | `FlywayAutoConfiguration$FlywayConfiguration` | Missing Boot 4 `spring-boot-starter-flyway`, custom `@Bean Flyway` killing `spring.flyway.*`, or missing JDBC `DataSource` / `spring.flyway.url` silently skipping schema migrations |
| `BT-LIQUIBASE-001` | `spring.liquibase` | `LiquibaseAutoConfiguration$LiquibaseConfiguration` | Missing Boot 4 `spring-boot-starter-liquibase`, custom `@Bean SpringLiquibase` killing `spring.liquibase.*`, or missing JDBC `DataSource` / `spring.liquibase.url` silently skipping schema migrations |
| `BT-CLASSIC-001` | *(classpath manifest)* | `ClassicBridgeDetector` | Detects temporary Boot 4 classic migration crutches (`spring-boot-autoconfigure-classic`, `spring-boot-starter-classic`, `spring-boot-starter-test-classic`) via `META-INF/MANIFEST.MF` (logs `[WARN]` automatically in `boot-truth-starter`; assertable via `assertNoClassicBridgeJars()`) |

---

## Guides, Quickstarts & Deep Dives

- **Java 21+ Adoption Quickstart:** [docs/QUICKSTART_JAVA.md](docs/QUICKSTART_JAVA.md)
- **Kotlin 2.2+ Adoption Quickstart:** [docs/QUICKSTART_KOTLIN.md](docs/QUICKSTART_KOTLIN.md)
- **Spring Boot 3 → 4 Migration Playbook:** [docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md](docs/BOOT3_TO_BOOT4_MIGRATION_GUIDE.md)
- **Runnable Demo Scenarios:** [docs/DEMO_SCENARIOS.md](docs/DEMO_SCENARIOS.md)
- **Complete Trap & Boot 3 → 4 Relocation Catalog:** [TRAP_CATALOG.md](TRAP_CATALOG.md)
- **Roadmap & Changelog:** [ROADMAP.md](ROADMAP.md) · [CHANGELOG.md](CHANGELOG.md)
- **Contributing & Releasing:** [CONTRIBUTING.md](CONTRIBUTING.md) · [docs/RELEASING.md](docs/RELEASING.md)
- **Blog Deep-Dive Series (*Deep Tracks*):**
  - *False Scent: When Spring Boot 4 Silently Ignores `application.yml`* — [grupavii.eu/blog/false-scent-spring-boot-4-conditional-traps/](https://grupavii.eu/blog/false-scent-spring-boot-4-conditional-traps/)
  - *Beyond the Tracks: Live Bean Verification in Spring Boot 4* — [grupavii.eu/blog/beyond-the-tracks-live-bean-verification-spring-boot-4/](https://grupavii.eu/blog/beyond-the-tracks-live-bean-verification-spring-boot-4/)
- **Production Origin Story:** *The Trail That Went Cold: Debugging Silent Spring Boot RSocket Fragmentation Failures* — [grupavii.eu/blog/the-trail-that-went-cold/](https://grupavii.eu/blog/the-trail-that-went-cold/)

---

## License

Apache License 2.0 — see [LICENSE](LICENSE).  
Created and maintained by **Szymon Kaczorowski** / [Grupa VII](https://grupavii.eu).
