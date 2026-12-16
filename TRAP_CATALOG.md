# Spring Boot 4 `@Conditional` Traps & Boot 3 → 4 Relocation Catalog

All behaviors, package names, exceptions, and fixes below are verified against **Spring Boot `4.2.0`** (`Kotlin 2.4.21`, `JDK 21`) by executable tests in this repository (`./gradlew check`).

---

## Part 1: Verified Silent `@Conditional` Traps (Runtime & Startup)

| # | Trap | Rule ID | Watched Property Prefix | Expected Consumer (Boot 4.x) | Silent Failure Mode | Deterministic Fix | Executable Proof |
|---|---|---|---|---|---|---|---|
| 1 | **Cache fallback to unbounded `ConcurrentHashMap`** | `BT-CACHE-001` / `BT-CACHE-002` | `spring.cache.caffeine` / `spring.cache.redis` | `CaffeineCacheConfiguration` / `RedisCacheConfiguration` | Missing `caffeine` dependency or `spring-boot-data-redis` module causes `SimpleCacheConfiguration` to win, silently registering `ConcurrentMapCacheManager` with no TTL, no eviction, and per-pod memory growth. | Pin `spring.cache.type=caffeine` (or `redis`) so `CacheManagerValidator` fails startup immediately with `No cache manager could be auto-configured`. | [`BootTruthContractIntegrationTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/BootTruthContractIntegrationTest.kt) |
| 2 | **Custom `DataSource` silently reverting Hikari pool to 10** | `BT-JDBC-001` | `spring.datasource.hikari` | `DataSourceConfiguration$Hikari` | Adding any auxiliary `@Bean DataSource` triggers `@ConditionalOnMissingBean(DataSource.class)` on `DataSourceAutoConfiguration$PooledDataSourceConfiguration`. `spring.datasource.hikari.*` binds cleanly while production silently runs on default 10-connection pools. | Mark auxiliary beans `@Bean(defaultCandidate = false)`, or explicitly bind `@ConfigurationProperties` and assert `HikariDataSource.maximumPoolSize` in CI. | [`BootTruthContractIntegrationTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/BootTruthContractIntegrationTest.kt) & [`boot-truth-examples`](boot-truth-examples) |
| 3 | **RSocket `fragment-size` orphaned over WebFlux WebSockets** | `BT-RSOCKET-001` | `spring.rsocket.server.fragment-size` | `RSocketServerAutoConfiguration$EmbeddedServerConfiguration` | `RSocketProperties` binds `fragment-size: 1MB` cleanly, while `EmbeddedServerConfiguration` backs off on `@ConditionalOnProperty("spring.rsocket.server.port")`, leaving RSocket's hard `16,777,215`-byte frame limit active. | Register a programmatic `RSocketServerCustomizer` bean calling `server.fragment(bytes)`. | [`RSocketFragmentationTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/RSocketFragmentationTrapTest.kt) |
| 4 | **Kafka custom listener factory dropping concurrency & Virtual Threads** | `BT-KAFKA-001` | `spring.kafka.listener` | `KafkaAnnotationDrivenConfiguration#kafkaListenerContainerFactory` | Defining a bare `@Bean ConcurrentKafkaListenerContainerFactory` causes `KafkaAnnotationDrivenConfiguration#kafkaListenerContainerFactory` to back off (`@ConditionalOnMissingBean(name = "kafkaListenerContainerFactory")`). `spring.kafka.listener.concurrency` and `spring.threads.virtual.enabled=true` bind into `KafkaProperties` while the live factory reverts to `concurrency = null` (1 thread) and platform threads. | Inject `ConcurrentKafkaListenerContainerFactoryConfigurer` and call `configurer.configure(factory, consumerFactory)`, or register a `ContainerCustomizer` instead of replacing the factory bean. | [`KafkaListenerAndVirtualThreadsTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/KafkaListenerAndVirtualThreadsTrapTest.kt) |
| 5 | **Servlet security chain silently skipped in WebFlux (plus Boot 4 split)** | `BT-SEC-001` | `spring.security` | `ServletWebSecurityAutoConfiguration` / `ReactiveWebSecurityAutoConfiguration` | Shared internal security starters annotated `@ConditionalOnWebApplication(type = SERVLET)` silently skip inside reactive WebFlux services, registering zero `SecurityFilterChain` beans. | Align Servlet vs. Reactive security starter dependencies and explicitly assert an active `SecurityFilterChain` or `SecurityWebFilterChain` bean in startup tests. | [`SecurityServletVsReactiveTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/SecurityServletVsReactiveTrapTest.kt) |
| 6 | **OTLP / Prometheus metrics export silently falling back to `SimpleMeterRegistry`** | `BT-OBS-001` / `BT-OBS-002` | `management.otlp.metrics.export` / `management.prometheus.metrics.export` | `OtlpMetricsExportAutoConfiguration` / `PrometheusMetricsExportAutoConfiguration` | In Boot 4, `OtlpMetricsExportAutoConfiguration` requires BOTH `micrometer-registry-otlp` AND `spring-boot-starter-opentelemetry` (`OpenTelemetryProperties`). Missing either (or `micrometer-registry-prometheus`) silently falls back to in-memory `SimpleMeterRegistry` with zero exported metrics. | Add `spring-boot-starter-opentelemetry` + `micrometer-registry-otlp` (or `micrometer-registry-prometheus`) and enable `boot-truth.live-verification.enabled=true` (`LIVE-OBS-001`). | [`ObservabilityMicrometerTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/ObservabilityMicrometerTrapTest.kt) |
| 7 | **R2DBC pool properties silently ignored (unpooled fallback)** | `BT-R2DBC-001` | `spring.r2dbc.pool` | `ConnectionFactoryConfigurations$PoolConfiguration$PooledConnectionFactoryConfiguration` | Omitting `io.r2dbc:r2dbc-pool` or registering a custom `ConnectionFactory` causes `PooledConnectionFactoryConfiguration` to back off while `spring.r2dbc.pool.*` binds cleanly, silently running on unpooled connections. | Add `io.r2dbc:r2dbc-pool`, mark auxiliary `ConnectionFactory` beans `@Bean(defaultCandidate = false)`, and verify `LIVE-R2DBC-001`. | [`R2dbcPoolTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/R2dbcPoolTrapTest.kt) |
| 8 | **RabbitMQ custom listener factory dropping concurrency & prefetch** | `BT-AMQP-001` | `spring.rabbitmq.listener` | `RabbitAnnotationDrivenConfiguration#simpleRabbitListenerContainerFactory` / `directRabbitListenerContainerFactory` | Defining a bare `@Bean SimpleRabbitListenerContainerFactory` causes Boot's factory method to back off (`@ConditionalOnMissingBean(name = "rabbitListenerContainerFactory")`), silently ignoring `spring.rabbitmq.listener.simple.*` concurrency, prefetch, and Virtual Threads. In Boot 4.2+, keeping `spring-boot-starter-amqp` (repurposed for AMQP 1.0) without `spring-boot-starter-rabbitmq` also leaves `RabbitAnnotationDrivenConfiguration` absent. | Ensure `spring-boot-starter-rabbitmq` (Boot 4.2+) / `spring-boot-starter-amqp` (Boot 4.0–4.1) is on the classpath, and inject `SimpleRabbitListenerContainerFactoryConfigurer` (or `DirectRabbitListenerContainerFactoryConfigurer`) calling `configurer.configure(factory, connectionFactory)`. | [`AmqpRabbitListenerTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/AmqpRabbitListenerTrapTest.kt) |
| 9 | **Custom `Executor` silently disabling Virtual Threads for `@Async`** | `BT-VTHREADS-001` | `spring.threads.virtual.enabled=true` | `TaskExecutorConfigurations$TaskExecutorConfiguration#applicationTaskExecutorVirtualThreads` | Adding any custom `Executor` bean triggers `@ConditionalOnMissingBean(Executor.class)`, causing Boot to skip `applicationTaskExecutorVirtualThreads` and silently keep `@Async` on platform threads. | Remove the custom `Executor`, mark auxiliary executors `@Bean(defaultCandidate = false)`, or configure `SimpleAsyncTaskExecutor` with `setVirtualThreads(true)`. | [`VirtualThreadsTaskExecutionTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/VirtualThreadsTaskExecutionTrapTest.kt) |
| 10 | **Enabling Virtual Threads silently orphaning `spring.task.execution.pool.*` (unbounded concurrency)** | `BT-TASK-001` / `LIVE-TASK-001` | `spring.task.execution.pool` | `TaskExecutorConfigurations$TaskExecutorConfiguration#applicationTaskExecutor` | Turning on `spring.threads.virtual.enabled=true` switches Boot to `SimpleAsyncTaskExecutor`, causing legacy `spring.task.execution.pool.core-size`/`max-size`/`queue-capacity` settings to be silently ignored with **unbounded** concurrency (documented in Javadoc, but zero startup warning). | Migrate concurrency bounds to `spring.task.execution.simple.concurrency-limit` when using Virtual Threads, and verify live via `LIVE-TASK-001`. | [`VirtualThreadsTaskExecutionTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/VirtualThreadsTaskExecutionTrapTest.kt) |
| 11 | **Enabling Virtual Threads silently orphaning `spring.task.scheduling.pool.size`** | `BT-SCHED-001` / `LIVE-SCHED-001` | `spring.task.scheduling.pool` | `DefaultTaskSchedulerConfiguration#taskScheduler` *(Boot 4.1+)* / `TaskSchedulingConfigurations$TaskSchedulerConfiguration#taskScheduler` *(Boot 4.0)* | Turning on `spring.threads.virtual.enabled=true` switches `@EnableScheduling` from `ThreadPoolTaskScheduler` to `SimpleAsyncTaskScheduler`, silently ignoring `spring.task.scheduling.pool.size` (cron/fixedRate become unbounded unless `simple.concurrency-limit` is set; fixedDelay collapses to 1 thread). | Migrate cron/fixedRate bounds to `spring.task.scheduling.simple.concurrency-limit`, or register an explicit `ThreadPoolTaskScheduler` if concurrent `fixedDelay` tasks are required. | [`VirtualThreadsTaskSchedulingTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/VirtualThreadsTaskSchedulingTrapTest.kt) |
| 12 | **`SimpleAsyncTaskScheduler` serializing multiple `@Scheduled(fixedDelay = ...)` tasks on 1 thread** ([spring-framework#31900](https://github.com/spring-projects/spring-framework/issues/31900)) | `LIVE-SCHED-002` | `spring.threads.virtual.enabled=true` / `spring.task.scheduling.simple.concurrency-limit` | Live `SimpleAsyncTaskScheduler` + `ScheduledTaskHolder` | Even when `spring.task.scheduling.simple.concurrency-limit` is `-1` (documented as *"no concurrency limit at all"*) or `> 1`, `SimpleAsyncTaskScheduler` runs **all** `fixedDelay` tasks inline on a single `ScheduledThreadPoolExecutor(1)` (`fixedDelayExecutor`), capping concurrent fixed-delay execution to de-facto **1** across the entire app. | Convert `fixedDelay` tasks to `fixedRate` or `cron` triggers (per-task virtual threads), configure an explicit `ThreadPoolTaskScheduler` with `poolSize >= N`, or pin `spring.task.scheduling.simple.concurrency-limit=1` / disable `LIVE-SCHED-002` if serialization is intentional. | [`VirtualThreadsTaskSchedulingTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/VirtualThreadsTaskSchedulingTrapTest.kt) |
| 13 | **Second `@Bean JsonMapper` / `ObjectMapper` killing every `spring.jackson.*` setting** | `BT-JACKSON-001` / `LIVE-JACKSON-001` | `spring.jackson` | `JacksonAutoConfiguration#jacksonJsonMapper` *(Boot 4)* / `JacksonAutoConfiguration$JacksonObjectMapperConfiguration#jacksonObjectMapper` *(Boot 3)* | Defining any custom `@Bean JsonMapper` (Boot 4 / Jackson 3) or `@Bean ObjectMapper` (Boot 3 / Jackson 2) triggers `@ConditionalOnMissingBean`, causing Boot's primary mapper factory to back off and silently ignoring every `spring.jackson.*` setting (`property-naming-strategy`, `default-property-inclusion`, `date-format`, `time-zone`, `serialization.*`, `deserialization.*`, `datatype.*`). | Customize Jackson via a `JsonMapperBuilderCustomizer` bean (Boot 4) or `Jackson2ObjectMapperBuilderCustomizer` (Boot 3), or mark auxiliary mapper beans `@Bean(defaultCandidate = false)`. | [`JacksonMapperTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/JacksonMapperTrapTest.kt) |
| 14 | **Orphaned `spring.jackson2.*` settings & Jackson 2 vs. Jackson 3 mixups** | `BT-JACKSON-002` | `spring.jackson2` | `Jackson2AutoConfiguration$JacksonObjectMapperConfiguration#jackson2ObjectMapper` *(Boot 4 `spring-boot-jackson2`)* | In Spring Boot 4, Jackson 3 (`spring.jackson.*`) is the default while deprecated Jackson 2 support moved to `org.springframework.boot:spring-boot-jackson2` (`spring.jackson2.*`). Configuring `spring.jackson2.*` without `spring-boot-jackson2` (or without `com.fasterxml.jackson.databind.ObjectMapper` / `Jackson2ObjectMapperBuilder`), registering a custom Jackson 2 `@Bean ObjectMapper`, or leaving Boot 3 `spring.jackson.*` keys in a Jackson-2-only app silently drops all mapper settings. | Prefer migrating to Jackson 3 under `spring.jackson.*` with `JsonMapperBuilderCustomizer`. If intentionally keeping the deprecated Jackson 2 bridge, add `org.springframework.boot:spring-boot-jackson2` (plus `spring-web`), customize via `Jackson2ObjectMapperBuilderCustomizer`, mark auxiliary Jackson 2 `ObjectMapper` beans `@Bean(defaultCandidate = false)`, and verify `spring.http.converters.preferred-json-mapper=jackson2` / `spring.http.codecs.preferred-json-mapper=jackson2` when Jackson 3 is also on the classpath. | [`Jackson2BridgeTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/Jackson2BridgeTrapTest.kt) |
| 15 | **Flyway migrations & `spring.flyway.*` silently skipped** | `BT-FLYWAY-001` | `spring.flyway` | `FlywayAutoConfiguration$FlywayConfiguration` | In Spring Boot 4, keeping raw `org.flywaydb:flyway-core` without modular `spring-boot-starter-flyway`, defining a custom `@Bean Flyway`, omitting a JDBC `DataSource` / `spring.flyway.url` (common in R2DBC-only services), or missing `spring-jdbc` (`JdbcUtils`) causes `FlywayAutoConfiguration$FlywayConfiguration` to be absent or back off—silently dropping all `spring.flyway.*` settings and skipping schema migrations at startup. | Add `org.springframework.boot:spring-boot-starter-flyway`, customize via `FlywayConfigurationCustomizer` or `FlywayMigrationStrategy` (or mark auxiliary `Flyway` beans `@Bean(defaultCandidate = false)`), provide a JDBC `DataSource` or `spring.flyway.url` (even in R2DBC apps), or set `spring.flyway.enabled=false` when disabling migrations intentionally. | [`FlywayTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/FlywayTrapTest.kt) |
| 16 | **Liquibase migrations & `spring.liquibase.*` silently skipped** | `BT-LIQUIBASE-001` | `spring.liquibase` | `LiquibaseAutoConfiguration$LiquibaseConfiguration` | In Spring Boot 4, keeping raw `org.liquibase:liquibase-core` without modular `spring-boot-starter-liquibase`, defining a custom `@Bean SpringLiquibase`, omitting a JDBC `DataSource` / `spring.liquibase.url` (common in R2DBC-only services), or missing `spring-jdbc` (`ConnectionCallback`) causes `LiquibaseAutoConfiguration$LiquibaseConfiguration` to be absent or back off—silently dropping all `spring.liquibase.*` settings (`change-log`, `contexts`, `database-change-log-table`, etc.) and skipping schema migrations at startup. | Add `org.springframework.boot:spring-boot-starter-liquibase`, customize via a `liquibase.integration.spring.Customizer<Liquibase>` bean or `@LiquibaseDataSource` (or mark auxiliary `SpringLiquibase` beans `@Bean(defaultCandidate = false)`), provide a JDBC `DataSource` or `spring.liquibase.url` (even in R2DBC apps), or set `spring.liquibase.enabled=false` when disabling migrations intentionally. | [`LiquibaseTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/LiquibaseTrapTest.kt) |

---

## Part 2: Spring Boot 3.x → 4.0 Migration-Specific Traps

1. **Modularized Auto-Configuration JARs ("Raw Library Without Boot Module")**
   - Spring Boot 4.0 broke the monolithic `spring-boot-autoconfigure` JAR into dedicated technology modules (`spring-boot-jdbc`, `spring-boot-cache`, `spring-boot-kafka`, `spring-boot-security`, `spring-boot-rsocket`, etc.).
   - In Boot 3.x, putting a raw library like `spring-kafka` or `caffeine` on the classpath often triggered auto-configuration automatically. In Boot 4.0, omitting the matching Spring Boot starter/module leaves the `@AutoConfiguration` class completely absent from the classpath — `OrphanedPropertyGuard` catches this as `ConsumerStatus.ABSENT_FROM_REPORT`.

2. **The `SecurityAutoConfiguration` Split (Two Verified Failure Modes)**
   - Boot 3's `org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration` was split in Boot 4 into:
     - `org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration` (registers `SecurityProperties` and security event publishing)
     - `org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration` (registers `inMemoryUserDetailsManager`)
     - `org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration` (wires the default servlet `SecurityFilterChain`)
   - **Failure Mode A (startup crash):** Copying a Boot 3 `exclude = SecurityAutoConfiguration.class` while `UserDetailsServiceAutoConfiguration` stays active crashes startup with `NoSuchBeanDefinitionException: No qualifying bean of type 'org.springframework.boot.security.autoconfigure.SecurityProperties' available` inside `inMemoryUserDetailsManager`.
   - **Failure Mode B (lingering filter chain):** Excluding both `SecurityAutoConfiguration` and `UserDetailsServiceAutoConfiguration` STILL leaves `ServletWebSecurityAutoConfiguration` active, wiring the default `SecurityFilterChain` unexpectedly.
   - Both failure modes are verified in [`SecurityServletVsReactiveTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/SecurityServletVsReactiveTrapTest.kt).

3. **Slice Test Starters (`spring-boot-starter-*-test`) & The `spring-boot-autoconfigure-classic` Crutch (`BT-CLASSIC-001`)**
   - Test slice annotations (`@WebMvcTest`, `@JdbcTest`, `@AutoConfigureCache`, `@WebFluxTest`) now require modular test starters (`spring-boot-starter-webmvc-test`, `spring-boot-starter-jdbc-test`, `spring-boot-starter-cache-test`, `spring-boot-starter-security-test`).
   - Adding `spring-boot-starter-classic` / `spring-boot-autoconfigure-classic` (or `spring-boot-starter-test-classic`) is useful strictly as a short-lived migration bridge: keeping it masks missing modular starters until the day it is removed.
   - **BootTruth detector (`BT-CLASSIC-001`):** `ClassicBridgeDetector` inspects `META-INF/MANIFEST.MF` entries on the active `ClassLoader` to detect all 5 Boot 4 classic bridge JARs (`spring-boot-autoconfigure-classic`, `spring-boot-autoconfigure-classic-modules`, `spring-boot-starter-classic`, `spring-boot-starter-test-classic`, `spring-boot-test-classic-modules`) with zero false positives (e.g., ignores `logback-classic`). `boot-truth-starter` logs a `[WARN] BT-CLASSIC-001` warning automatically on startup (configurable via `boot-truth.classic-bridge.severity=ERROR` / `include-test-bridges` / `disabled-rules=BT-CLASSIC-001`), and `boot-truth-junit` exposes `BootTruthAssertions.assertNoClassicBridgeJars(...)` ([`ClassicBridgeTrapTest.kt`](boot-truth-junit/src/test/kotlin/eu/grupavii/boottruth/junit/ClassicBridgeTrapTest.kt)).

4. **Top-Level Auto-Configuration Classes Are Now `public final`**
   - Boot 4 auto-configuration classes (such as `RSocketServerAutoConfiguration`, `KafkaAutoConfiguration`, `CacheAutoConfiguration`) are `public final` with package-private or non-overridable factory methods. Legacy workarounds relying on subclassing or CGLIB proxying of Boot auto-configs fail immediately.

5. **Parse-Phase Ghost Positive Matches in `ConditionEvaluationReport`**
   - An `@Import`-ed nested `@Configuration` class such as `DataSourceConfiguration$Hikari` can pass `PARSE_CONFIGURATION` phase checks and appear in `ConditionEvaluationReport.positiveMatches` even when its importing parent (`DataSourceAutoConfiguration$PooledDataSourceConfiguration`) fails `@ConditionalOnMissingBean(DataSource.class)` during `REGISTER_BEAN` and registers zero beans in the `BeanFactory`.
   - Relying solely on `ConditionEvaluationReport` without cross-checking live `ConfigurableListableBeanFactory` bean definitions misses this case; `BootTruth`'s `OrphanedPropertyGuard` checks both.

6. **Spring Boot 4.1 & 4.2 Auto-Configuration Refactors (`DefaultTaskSchedulerConfiguration` & `spring-boot-starter-rabbitmq`)**
   - **Boot 4.1+:** `TaskSchedulingConfigurations$TaskSchedulerConfiguration` extracted its `@Bean` methods (`taskScheduler` and `taskSchedulerVirtualThreads`) into an `@Import`-ed `org.springframework.boot.autoconfigure.task.DefaultTaskSchedulerConfiguration`. `BT-SCHED-001` supports both 4.1+ and 4.0.x/3.x consumers.
   - **Boot 4.2+:** `spring-boot-starter-amqp` was repurposed for generic **AMQP 1.0** (`spring-boot-amqp`), while RabbitMQ AMQP 0-9-1 (`RabbitAutoConfiguration`, `RabbitAnnotationDrivenConfiguration`, `spring.rabbitmq.*`) moved to `spring-boot-starter-rabbitmq` under `org.springframework.boot.rabbitmq.autoconfigure.*`. Upgrading from 4.0/4.1 to 4.2 without swapping the starter silently drops RabbitMQ auto-configuration — caught by both `BT-AMQP-001` and `boot-truth-diff`.

---

## Part 3: Full Spring Boot 3.x → 4.x Auto-Configuration Package Relocation Map (59 Entries)

Implemented in [`Boot3To4PackageMap.kt`](boot-truth-diff/src/main/kotlin/eu/grupavii/boottruth/diff/Boot3To4PackageMap.kt) and used by `boot-truth-diff` to distinguish harmless Boot 4 package moves from genuinely lost auto-configurations.

### Data & Persistence

| Spring Boot 3.x Package Prefix | Spring Boot 4.x Package Prefix | Boot 4 Starter Hint |
|---|---|---|
| `org.springframework.boot.autoconfigure.jdbc.` | `org.springframework.boot.jdbc.autoconfigure.` | `spring-boot-starter-jdbc` |
| `org.springframework.boot.autoconfigure.r2dbc.` | `org.springframework.boot.r2dbc.autoconfigure.` | `spring-boot-starter-data-r2dbc` |
| `org.springframework.boot.autoconfigure.orm.jpa.` | `org.springframework.boot.hibernate.autoconfigure.` | `spring-boot-starter-data-jpa` |
| `org.springframework.boot.autoconfigure.data.jpa.` | `org.springframework.boot.data.jpa.autoconfigure.` | `spring-boot-starter-data-jpa` |
| `org.springframework.boot.autoconfigure.data.jdbc.` | `org.springframework.boot.data.jdbc.autoconfigure.` | `spring-boot-starter-data-jdbc` |
| `org.springframework.boot.autoconfigure.data.r2dbc.` | `org.springframework.boot.data.r2dbc.autoconfigure.` | `spring-boot-starter-data-r2dbc` |
| `org.springframework.boot.autoconfigure.data.redis.` | `org.springframework.boot.data.redis.autoconfigure.` | `spring-boot-starter-data-redis` |
| `org.springframework.boot.autoconfigure.data.mongo.` | `org.springframework.boot.data.mongodb.autoconfigure.` | `spring-boot-starter-data-mongodb` |
| `org.springframework.boot.autoconfigure.mongo.` | `org.springframework.boot.mongodb.autoconfigure.` | `spring-boot-starter-mongodb` |
| `org.springframework.boot.autoconfigure.data.elasticsearch.` | `org.springframework.boot.data.elasticsearch.autoconfigure.` | `spring-boot-starter-data-elasticsearch` |
| `org.springframework.boot.autoconfigure.elasticsearch.` | `org.springframework.boot.elasticsearch.autoconfigure.` | `spring-boot-starter-data-elasticsearch` |
| `org.springframework.boot.autoconfigure.data.cassandra.` | `org.springframework.boot.data.cassandra.autoconfigure.` | `spring-boot-starter-data-cassandra` |
| `org.springframework.boot.autoconfigure.cassandra.` | `org.springframework.boot.cassandra.autoconfigure.` | `spring-boot-starter-data-cassandra` |
| `org.springframework.boot.autoconfigure.data.neo4j.` | `org.springframework.boot.data.neo4j.autoconfigure.` | `spring-boot-starter-data-neo4j` |
| `org.springframework.boot.autoconfigure.jooq.` | `org.springframework.boot.jooq.autoconfigure.` | `spring-boot-starter-jooq` |
| `org.springframework.boot.autoconfigure.flyway.` | `org.springframework.boot.flyway.autoconfigure.` | `spring-boot-starter-flyway` |
| `org.springframework.boot.autoconfigure.liquibase.` | `org.springframework.boot.liquibase.autoconfigure.` | `spring-boot-starter-liquibase` |
| `org.springframework.boot.autoconfigure.sql.` | `org.springframework.boot.sql.autoconfigure.` | `spring-boot-starter-jdbc` |
| `org.springframework.boot.autoconfigure.transaction.` | `org.springframework.boot.transaction.autoconfigure.` | `spring-boot-starter-jdbc` |
| `org.springframework.boot.autoconfigure.batch.` | `org.springframework.boot.batch.autoconfigure.` | `spring-boot-starter-batch` |

### Caching, Messaging & Streaming

| Spring Boot 3.x / 4.0–4.1 Package Prefix | Spring Boot 4.x Package Prefix | Boot 4 Starter Hint |
|---|---|---|
| `org.springframework.boot.autoconfigure.cache.` | `org.springframework.boot.cache.autoconfigure.` | `spring-boot-starter-cache` |
| `org.springframework.boot.autoconfigure.kafka.` | `org.springframework.boot.kafka.autoconfigure.` | `spring-boot-starter-kafka` |
| `org.springframework.boot.autoconfigure.amqp.` | `org.springframework.boot.rabbitmq.autoconfigure.` | `spring-boot-starter-rabbitmq` *(Boot 4.2+)* / `spring-boot-starter-amqp` *(Boot 4.0–4.1)* |
| `org.springframework.boot.amqp.autoconfigure.Rabbit` | `org.springframework.boot.rabbitmq.autoconfigure.Rabbit` | `spring-boot-starter-rabbitmq` *(Boot 4.2+)* |
| `org.springframework.boot.autoconfigure.jms.` | `org.springframework.boot.jms.autoconfigure.` | `spring-boot-starter-jms` |
| `org.springframework.boot.autoconfigure.pulsar.` | `org.springframework.boot.pulsar.autoconfigure.` | `spring-boot-starter-pulsar` |
| `org.springframework.boot.autoconfigure.rsocket.` | `org.springframework.boot.rsocket.autoconfigure.` | `spring-boot-starter-rsocket` |
| `org.springframework.boot.autoconfigure.integration.` | `org.springframework.boot.integration.autoconfigure.` | `spring-boot-starter-integration` |

### Security & OAuth2

| Spring Boot 3.x Package Prefix | Spring Boot 4.0 Package Prefix | Boot 4 Starter Hint |
|---|---|---|
| `org.springframework.boot.autoconfigure.security.oauth2.client.` | `org.springframework.boot.security.oauth2.client.autoconfigure.` | `spring-boot-starter-security-oauth2-client` |
| `org.springframework.boot.autoconfigure.security.oauth2.resource.` | `org.springframework.boot.security.oauth2.resource.autoconfigure.` | `spring-boot-starter-security-oauth2-resource-server` |
| `org.springframework.boot.autoconfigure.security.oauth2.server.` | `org.springframework.boot.security.oauth2.authorization.server.autoconfigure.` | `spring-boot-starter-security-oauth2-authorization-server` |
| `org.springframework.boot.autoconfigure.security.saml2.` | `org.springframework.boot.security.saml2.autoconfigure.` | `spring-boot-starter-security-saml2` |
| `org.springframework.boot.autoconfigure.security.` | `org.springframework.boot.security.autoconfigure.` | `spring-boot-starter-security` |

### Web, Clients & Servers

| Spring Boot 3.x Package Prefix | Spring Boot 4.0 Package Prefix | Boot 4 Starter Hint |
|---|---|---|
| `org.springframework.boot.autoconfigure.web.servlet.` | `org.springframework.boot.webmvc.autoconfigure.` | `spring-boot-starter-webmvc` |
| `org.springframework.boot.autoconfigure.web.reactive.function.client.` | `org.springframework.boot.webclient.autoconfigure.` | `spring-boot-starter-webflux` |
| `org.springframework.boot.autoconfigure.web.reactive.` | `org.springframework.boot.webflux.autoconfigure.` | `spring-boot-starter-webflux` |
| `org.springframework.boot.autoconfigure.web.client.` | `org.springframework.boot.restclient.autoconfigure.` | `spring-boot-starter-restclient` |
| `org.springframework.boot.autoconfigure.web.embedded.` | `org.springframework.boot.web.server.autoconfigure.` | `spring-boot-starter-webmvc` / `webflux` |
| `org.springframework.boot.autoconfigure.websocket.servlet.` | `org.springframework.boot.websocket.autoconfigure.servlet.` | `spring-boot-starter-websocket` |
| `org.springframework.boot.autoconfigure.websocket.reactive.` | `org.springframework.boot.websocket.autoconfigure.reactive.` | `spring-boot-starter-webflux` |
| `org.springframework.boot.autoconfigure.graphql.` | `org.springframework.boot.graphql.autoconfigure.` | `spring-boot-starter-graphql` |
| `org.springframework.boot.autoconfigure.jersey.` | `org.springframework.boot.jersey.autoconfigure.` | `spring-boot-starter-jersey` |
| `org.springframework.boot.autoconfigure.webservices.` | `org.springframework.boot.webservices.autoconfigure.` | `spring-boot-starter-webservices` |
| `org.springframework.boot.autoconfigure.session.` | `org.springframework.boot.session.autoconfigure.` | `spring-boot-starter-session` |

### Serialization, Templates & Utilities

| Spring Boot 3.x Package Prefix | Spring Boot 4.0 Package Prefix | Boot 4 Starter Hint |
|---|---|---|
| `org.springframework.boot.autoconfigure.jackson.` | `org.springframework.boot.jackson.autoconfigure.` | `spring-boot-starter-json` |
| `org.springframework.boot.autoconfigure.gson.` | `org.springframework.boot.gson.autoconfigure.` | `spring-boot-starter-gson` |
| `org.springframework.boot.autoconfigure.jsonb.` | `org.springframework.boot.jsonb.autoconfigure.` | `spring-boot-starter-jsonb` |
| `org.springframework.boot.autoconfigure.validation.` | `org.springframework.boot.validation.autoconfigure.` | `spring-boot-starter-validation` |
| `org.springframework.boot.autoconfigure.mail.` | `org.springframework.boot.mail.autoconfigure.` | `spring-boot-starter-mail` |
| `org.springframework.boot.autoconfigure.quartz.` | `org.springframework.boot.quartz.autoconfigure.` | `spring-boot-starter-quartz` |
| `org.springframework.boot.autoconfigure.thymeleaf.` | `org.springframework.boot.thymeleaf.autoconfigure.` | `spring-boot-starter-thymeleaf` |
| `org.springframework.boot.autoconfigure.freemarker.` | `org.springframework.boot.freemarker.autoconfigure.` | `spring-boot-starter-freemarker` |
| `org.springframework.boot.autoconfigure.mustache.` | `org.springframework.boot.mustache.autoconfigure.` | `spring-boot-starter-mustache` |
| `org.springframework.boot.autoconfigure.http.client.` | `org.springframework.boot.http.client.autoconfigure.` | `spring-boot-starter-restclient` |
| `org.springframework.boot.autoconfigure.http.codec.` | `org.springframework.boot.http.codec.autoconfigure.` | `spring-boot-starter-webflux` |
| `org.springframework.boot.autoconfigure.http.converter.` | `org.springframework.boot.http.converter.autoconfigure.` | `spring-boot-starter-webmvc` |

### Observability & Actuator

| Spring Boot 3.x Package Prefix | Spring Boot 4.0 Package Prefix | Boot 4 Starter Hint |
|---|---|---|
| `org.springframework.boot.actuate.autoconfigure.metrics.` | `org.springframework.boot.micrometer.metrics.autoconfigure.` | `spring-boot-starter-actuator` |
| `org.springframework.boot.actuate.autoconfigure.tracing.` | `org.springframework.boot.micrometer.tracing.autoconfigure.` | `spring-boot-starter-micrometer-tracing` |
| `org.springframework.boot.actuate.autoconfigure.observation.` | `org.springframework.boot.micrometer.observation.autoconfigure.` | `spring-boot-starter-actuator` |
| `org.springframework.boot.actuate.autoconfigure.opentelemetry.` | `org.springframework.boot.opentelemetry.autoconfigure.` | `spring-boot-starter-opentelemetry` |
| `org.springframework.boot.actuate.autoconfigure.health.` | `org.springframework.boot.health.autoconfigure.` | `spring-boot-starter-actuator` |
