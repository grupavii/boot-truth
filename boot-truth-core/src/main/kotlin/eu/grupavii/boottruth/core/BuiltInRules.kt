package eu.grupavii.boottruth.core

/**
 * Curated Spring Boot 4.0 (and Boot 3.x compatible) rules covering high-blast-radius
 * silent @Conditional traps where valid YAML properties bind while their consumer backs off.
 */
public object BuiltInRules {

    @JvmField
    public val CACHE_CAFFEINE_FALLBACK: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-CACHE-001",
        propertyPrefixes = listOf("spring.cache.caffeine"),
        expectedConsumers = listOf("CaffeineCacheConfiguration"),
        description = "Caffeine cache properties are configured, but CaffeineCacheConfiguration did not match (risk of silent fallback to unbounded ConcurrentMapCacheManager).",
        remediation = "Add com.github.ben-manes.caffeine:caffeine to the classpath and pin spring.cache.type=caffeine so startup fails fast if Caffeine is unavailable.",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf("spring.cache.type" to "none"),
    )

    @JvmField
    public val CACHE_REDIS_FALLBACK: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-CACHE-002",
        propertyPrefixes = listOf("spring.cache.redis"),
        expectedConsumers = listOf("RedisCacheConfiguration"),
        description = "Redis cache properties are configured, but RedisCacheConfiguration did not match (risk of silent fallback to local ConcurrentMapCacheManager).",
        remediation = "Ensure spring-boot-starter-data-redis is present, RedisConnectionFactory is configured, and pin spring.cache.type=redis.",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf("spring.cache.type" to "none"),
    )

    @JvmField
    public val DATASOURCE_HIKARI_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-JDBC-001",
        propertyPrefixes = listOf("spring.datasource.hikari"),
        expectedConsumers = listOf("DataSourceConfiguration\$Hikari"),
        description = "Hikari pool properties are configured under spring.datasource.hikari.*, but auto-configured DataSourceConfiguration.Hikari backed off (e.g., due to a custom DataSource bean).",
        remediation = "Mark auxiliary DataSource beans with @Bean(defaultCandidate = false), or explicitly bind @ConfigurationProperties onto your custom HikariDataSource bean and verify pool size in a startup test.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val RSOCKET_FRAGMENT_SIZE_ORPHANED: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-RSOCKET-001",
        propertyPrefixes = listOf("spring.rsocket.server.fragment-size"),
        expectedConsumers = listOf("RSocketServerAutoConfiguration\$EmbeddedServerConfiguration"),
        description = "spring.rsocket.server.fragment-size is set, but EmbeddedServerConfiguration backed off (common when running RSocket over WebFlux WebSockets without spring.rsocket.server.port).",
        remediation = "Register a programmatic RSocketServerCustomizer bean calling server.fragment(bytes) for WebFlux WebSocket transport.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val KAFKA_LISTENER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-KAFKA-001",
        propertyPrefixes = listOf("spring.kafka.listener"),
        expectedConsumers = listOf(
            "KafkaAnnotationDrivenConfiguration#kafkaListenerContainerFactory",
        ),
        description = "spring.kafka.listener.* properties are configured, but Spring Boot's Kafka listener factory auto-configuration did not match (concurrency and Virtual Threads may be silently ignored).",
        remediation = "Ensure spring-boot-starter-kafka is on the classpath, and inject ConcurrentKafkaListenerContainerFactoryConfigurer or use ContainerCustomizer instead of building a bare factory bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val SECURITY_WEB_CHAIN_SKIPPED: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-SEC-001",
        propertyPrefixes = listOf("spring.security"),
        expectedConsumers = listOf(
            "ServletWebSecurityAutoConfiguration",
            "ReactiveWebSecurityAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration",
        ),
        description = "spring.security.* properties are configured, but no Spring Boot web security auto-configuration matched.",
        remediation = "Verify Servlet vs. Reactive security starter alignment (in Spring Boot 4, servlet defaults live in ServletWebSecurityAutoConfiguration and reactive defaults in ReactiveWebSecurityAutoConfiguration) and assert an active SecurityFilterChain or SecurityWebFilterChain bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val OBSERVABILITY_OTLP_METRICS_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-OBS-001",
        propertyPrefixes = listOf("management.otlp.metrics.export"),
        expectedConsumers = listOf("OtlpMetricsExportAutoConfiguration"),
        description = "management.otlp.metrics.export.* properties are configured, but OtlpMetricsExportAutoConfiguration did not match (in Spring Boot 4, OTLP metrics export requires both micrometer-registry-otlp and spring-boot-starter-opentelemetry).",
        remediation = "Add org.springframework.boot:spring-boot-starter-opentelemetry and io.micrometer:micrometer-registry-otlp (plus spring-boot-starter-actuator) so metrics do not silently fall back to SimpleMeterRegistry.",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf(
            "management.otlp.metrics.export.enabled" to "false",
            "management.defaults.metrics.export.enabled" to "false",
        ),
    )

    @JvmField
    public val OBSERVABILITY_PROMETHEUS_METRICS_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-OBS-002",
        propertyPrefixes = listOf("management.prometheus.metrics.export"),
        expectedConsumers = listOf("PrometheusMetricsExportAutoConfiguration"),
        description = "management.prometheus.metrics.export.* properties are configured, but PrometheusMetricsExportAutoConfiguration did not match (metrics may silently fall back to SimpleMeterRegistry).",
        remediation = "Add io.micrometer:micrometer-registry-prometheus and spring-boot-starter-actuator to the classpath and verify a PrometheusMeterRegistry bean is active.",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf(
            "management.prometheus.metrics.export.enabled" to "false",
            "management.defaults.metrics.export.enabled" to "false",
        ),
    )

    @JvmField
    public val R2DBC_POOL_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-R2DBC-001",
        propertyPrefixes = listOf("spring.r2dbc.pool"),
        expectedConsumers = listOf("ConnectionFactoryConfigurations\$PoolConfiguration\$PooledConnectionFactoryConfiguration"),
        description = "spring.r2dbc.pool.* properties are configured, but PooledConnectionFactoryConfiguration did not match (risk of silent fallback to unpooled ConnectionFactory or custom bean override).",
        remediation = "Ensure io.r2dbc:r2dbc-pool and spring-boot-starter-r2dbc are on the classpath, and mark auxiliary ConnectionFactory beans with @Bean(defaultCandidate = false).",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf("spring.r2dbc.pool.enabled" to "false"),
    )

    @JvmField
    public val AMQP_RABBIT_LISTENER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-AMQP-001",
        propertyPrefixes = listOf("spring.rabbitmq.listener"),
        expectedConsumers = listOf(
            "RabbitAnnotationDrivenConfiguration#simpleRabbitListenerContainerFactory",
            "RabbitAnnotationDrivenConfiguration#directRabbitListenerContainerFactory",
        ),
        description = "spring.rabbitmq.listener.* properties are configured, but Spring Boot's RabbitMQ listener container factory auto-configuration did not match (concurrency, prefetch, and Virtual Threads may be silently ignored).",
        remediation = "Ensure spring-boot-starter-rabbitmq (Spring Boot 4.2+) or spring-boot-starter-amqp (Spring Boot 4.0–4.1) is on the classpath, and inject SimpleRabbitListenerContainerFactoryConfigurer or DirectRabbitListenerContainerFactoryConfigurer instead of building a bare factory bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val VIRTUAL_THREADS_EXECUTOR_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-VTHREADS-001",
        propertyPrefixes = listOf("spring.threads.virtual.enabled"),
        expectedConsumers = listOf("TaskExecutorConfigurations\$TaskExecutorConfiguration#applicationTaskExecutorVirtualThreads"),
        description = "spring.threads.virtual.enabled=true is configured, but TaskExecutorConfiguration#applicationTaskExecutorVirtualThreads backed off (e.g., due to a custom Executor bean reverting @Async execution to platform threads).",
        remediation = "Remove the custom Executor bean, mark auxiliary executors with @Bean(defaultCandidate = false), or build a SimpleAsyncTaskExecutor with setVirtualThreads(true).",
        severity = RuleSeverity.ERROR,
        requiredPropertyValues = mapOf("spring.threads.virtual.enabled" to "true"),
        ignoreWhenAbsentFromReport = true,
    )

    @JvmField
    public val TASK_EXECUTION_POOL_ORPHANED: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-TASK-001",
        propertyPrefixes = listOf("spring.task.execution.pool"),
        expectedConsumers = listOf("TaskExecutorConfigurations\$TaskExecutorConfiguration#applicationTaskExecutor"),
        description = "spring.task.execution.pool.* properties are configured, but platform ThreadPoolTaskExecutor auto-configuration backed off (commonly triggered when enabling spring.threads.virtual.enabled=true, which silently switches to unbounded SimpleAsyncTaskExecutor, or by a custom Executor bean).",
        remediation = "When using Virtual Threads, replace spring.task.execution.pool.* with spring.task.execution.simple.concurrency-limit; otherwise mark auxiliary Executor beans with @Bean(defaultCandidate = false).",
        severity = RuleSeverity.ERROR,
        ignoreWhenAbsentFromReport = true,
    )

    @JvmField
    public val TASK_SCHEDULING_POOL_ORPHANED: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-SCHED-001",
        propertyPrefixes = listOf("spring.task.scheduling.pool"),
        expectedConsumers = listOf(
            "DefaultTaskSchedulerConfiguration#taskScheduler",
            "TaskSchedulingConfigurations\$TaskSchedulerConfiguration#taskScheduler",
        ),
        description = "spring.task.scheduling.pool.* properties are configured, but platform ThreadPoolTaskScheduler auto-configuration backed off (commonly triggered when enabling spring.threads.virtual.enabled=true, which silently switches to SimpleAsyncTaskScheduler, by a custom TaskScheduler bean, or by missing @EnableScheduling).",
        remediation = "When using Virtual Threads, migrate cron/fixedRate concurrency caps to spring.task.scheduling.simple.concurrency-limit (note: fixedDelay tasks still serialize on 1 thread in SimpleAsyncTaskScheduler, see spring-framework#31900), or register an explicit ThreadPoolTaskScheduler / mark auxiliary TaskScheduler beans with @Bean(defaultCandidate = false).",
        severity = RuleSeverity.ERROR,
        ignoreWhenAbsentFromReport = true,
    )

    @JvmField
    public val JACKSON_MAPPER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-JACKSON-001",
        propertyPrefixes = listOf("spring.jackson"),
        expectedConsumers = listOf(
            "JacksonAutoConfiguration#jacksonJsonMapper",
            "JacksonAutoConfiguration\$JacksonObjectMapperConfiguration#jacksonObjectMapper",
        ),
        description = "spring.jackson.* properties are configured, but Spring Boot's primary Jackson mapper auto-configuration did not match (commonly triggered by a second @Bean JsonMapper / ObjectMapper silently killing all spring.jackson.* settings, a missing spring-boot-starter-json / spring-boot-starter-jackson module, or running only Jackson2AutoConfiguration while keeping Boot 3 spring.jackson.* keys).",
        remediation = "Customize Jackson via a JsonMapperBuilderCustomizer bean (or Jackson2ObjectMapperBuilderCustomizer in Boot 3) instead of defining a custom mapper bean, mark auxiliary mapper beans with @Bean(defaultCandidate = false), and ensure spring-boot-starter-json / spring-boot-starter-jackson is on the classpath (or move keys to spring.jackson2.* if intentionally running the deprecated spring-boot-jackson2 bridge).",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val JACKSON2_BRIDGE_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-JACKSON-002",
        propertyPrefixes = listOf("spring.jackson2"),
        expectedConsumers = listOf(
            "Jackson2AutoConfiguration\$JacksonObjectMapperConfiguration#jackson2ObjectMapper",
        ),
        description = "spring.jackson2.* properties are configured, but Spring Boot 4's deprecated Jackson 2 bridge auto-configuration (Jackson2AutoConfiguration#jackson2ObjectMapper) did not match (commonly triggered by missing org.springframework.boot:spring-boot-jackson2 or com.fasterxml.jackson.databind.ObjectMapper / Jackson2ObjectMapperBuilder, a custom Jackson 2 @Bean ObjectMapper causing back-off, or a Jackson 2 vs. Jackson 3 auto-configuration mixup).",
        remediation = "Prefer migrating to Jackson 3 under spring.jackson.* with JsonMapperBuilderCustomizer (spring-boot-jackson2 is deprecated for removal in Spring Boot 4). If intentionally using the Jackson 2 bridge, add org.springframework.boot:spring-boot-jackson2 (plus spring-web for Jackson2ObjectMapperBuilder), customize via Jackson2ObjectMapperBuilderCustomizer, mark auxiliary com.fasterxml.jackson.databind.ObjectMapper beans with @Bean(defaultCandidate = false), and check spring.http.converters.preferred-json-mapper=jackson2 / spring.http.codecs.preferred-json-mapper=jackson2 when Jackson 3 is also on the classpath.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val FLYWAY_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-FLYWAY-001",
        propertyPrefixes = listOf("spring.flyway"),
        expectedConsumers = listOf(
            "FlywayAutoConfiguration\$FlywayConfiguration",
        ),
        description = "spring.flyway.* properties are configured, but Spring Boot's FlywayAutoConfiguration.FlywayConfiguration did not match (commonly triggered in Spring Boot 4 by keeping raw flyway-core without spring-boot-starter-flyway, defining a custom @Bean Flyway that kills all spring.flyway.* settings, missing a JDBC DataSource / spring.flyway.url in an R2DBC-only app, or missing flyway-core / spring-jdbc on the classpath).",
        remediation = "Add org.springframework.boot:spring-boot-starter-flyway (in Spring Boot 4, raw org.flywaydb:flyway-core alone does not trigger auto-configuration), customize Flyway via FlywayConfigurationCustomizer or FlywayMigrationStrategy instead of defining a custom @Bean Flyway (or mark auxiliary Flyway beans with @Bean(defaultCandidate = false)), provide a JDBC DataSource or spring.flyway.url (required even in R2DBC apps), or set spring.flyway.enabled=false when disabling migrations intentionally.",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf("spring.flyway.enabled" to "false"),
    )

    @JvmField
    public val LIQUIBASE_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-LIQUIBASE-001",
        propertyPrefixes = listOf("spring.liquibase"),
        expectedConsumers = listOf(
            "LiquibaseAutoConfiguration\$LiquibaseConfiguration",
        ),
        description = "spring.liquibase.* properties are configured, but Spring Boot's LiquibaseAutoConfiguration.LiquibaseConfiguration did not match (commonly triggered in Spring Boot 4 by keeping raw liquibase-core without spring-boot-starter-liquibase, defining a custom @Bean SpringLiquibase that kills all spring.liquibase.* settings, missing a JDBC DataSource / spring.liquibase.url in an R2DBC-only app, or missing liquibase-core / spring-jdbc on the classpath).",
        remediation = "Add org.springframework.boot:spring-boot-starter-liquibase (in Spring Boot 4, raw org.liquibase:liquibase-core alone does not trigger auto-configuration), customize Liquibase via a liquibase.integration.spring.Customizer<Liquibase> bean or @LiquibaseDataSource instead of defining a custom @Bean SpringLiquibase (or mark auxiliary SpringLiquibase beans with @Bean(defaultCandidate = false)), provide a JDBC DataSource or spring.liquibase.url (required even in R2DBC apps), or set spring.liquibase.enabled=false when disabling migrations intentionally.",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf("spring.liquibase.enabled" to "false"),
    )

    @JvmField
    public val OAUTH2_RESOURCE_SERVER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-OAUTH2-001",
        propertyPrefixes = listOf(
            "spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
            "spring.security.oauth2.resourceserver.jwt.issuer-uri",
            "spring.security.oauth2.resourceserver.jwt.public-key-location",
            "spring.security.oauth2.resourceserver.jwt.jws-algorithms",
            "spring.security.oauth2.resourceserver.jwt.jws-algorithm",
            "spring.security.oauth2.resourceserver.jwt.audiences",
            "spring.security.oauth2.resourceserver.opaquetoken",
        ),
        expectedConsumers = listOf(
            "JwtDecoderConfiguration#jwtDecoderByJwkKeySetUri",
            "JwtDecoderConfiguration#jwtDecoderByPublicKeyValue",
            "JwtDecoderConfiguration#jwtDecoderByIssuerUri",
            "OpaqueTokenIntrospectionConfiguration#opaqueTokenIntrospector",
            "OpaqueTokenIntrospectionClientConfiguration#opaqueTokenIntrospector",
            "ReactiveJwtDecoderConfiguration#reactiveJwtDecoderByJwkKeySetUri",
            "ReactiveJwtDecoderConfiguration#reactiveJwtDecoderByPublicKeyValue",
            "ReactiveJwtDecoderConfiguration#reactiveJwtDecoderByIssuerUri",
            "ReactiveOAuth2ResourceServerJwkConfiguration\$JwtConfiguration#jwtDecoderByJwkKeySetUri",
            "ReactiveOAuth2ResourceServerJwkConfiguration\$JwtConfiguration#jwtDecoderByPublicKeyValue",
            "ReactiveOAuth2ResourceServerJwkConfiguration\$JwtConfiguration#jwtDecoderByIssuerUri",
            "ReactiveOpaqueTokenIntrospectionClientConfiguration#reactiveOpaqueTokenIntrospector",
            "ReactiveOAuth2ResourceServerOpaqueTokenConfiguration\$OpaqueTokenIntrospectionClientConfiguration#opaqueTokenIntrospector",
        ),
        description = "spring.security.oauth2.resourceserver.* decoder or opaque-token properties are configured, but Spring Boot's OAuth2 Resource Server decoder/introspector auto-configuration did not match (commonly triggered in Spring Boot 4 by omitting spring-boot-starter-security-oauth2-resource-server, defining a custom @Bean JwtDecoder / ReactiveJwtDecoder / OpaqueTokenIntrospector that silently drops YAML audiences/issuer/JWS settings, configuring jwt.audiences/jws-algorithms without jwk-set-uri/issuer-uri/public-key-location, or configuring opaquetoken.client-id without introspection-uri).",
        remediation = "Add org.springframework.boot:spring-boot-starter-security-oauth2-resource-server, customize decoders via JwkSetUriJwtDecoderBuilderCustomizer / OAuth2TokenValidator<Jwt> / SpringOpaqueTokenIntrospectorBuilderCustomizer instead of replacing the bean (or mark auxiliary beans with @Bean(defaultCandidate = false)), and ensure jwk-set-uri/issuer-uri/public-key-location (or opaquetoken.introspection-uri) is set.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val OAUTH2_CLIENT_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-OAUTH2-002",
        propertyPrefixes = listOf("spring.security.oauth2.client"),
        expectedConsumers = listOf(
            "OAuth2ClientConfigurations\$ClientRegistrationRepositoryConfiguration#clientRegistrationRepository",
            "ReactiveOAuth2ClientConfigurations\$ReactiveClientRegistrationRepositoryConfiguration",
            "OAuth2ClientRegistrationRepositoryConfiguration#clientRegistrationRepository",
        ),
        description = "spring.security.oauth2.client.* properties are configured, but Spring Boot's ClientRegistrationRepository auto-configuration did not match (commonly triggered in Spring Boot 4 by omitting spring-boot-starter-security-oauth2-client, defining a custom @Bean ClientRegistrationRepository / ReactiveClientRegistrationRepository that silently ignores YAML registrations, or configuring provider.* without a matching registration.* entry).",
        remediation = "Add org.springframework.boot:spring-boot-starter-security-oauth2-client, verify at least one spring.security.oauth2.client.registration.<id>.* entry is defined (not misspelled as registrations), and remove or mark auxiliary ClientRegistrationRepository beans with @Bean(defaultCandidate = false) unless intentionally replacing YAML registrations.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val SSL_BUNDLES_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-SSL-001",
        propertyPrefixes = listOf("spring.ssl.bundle", "server.ssl.bundle"),
        expectedConsumers = listOf(
            "SslAutoConfiguration#sslBundleRegistry",
        ),
        description = "TLS/mTLS SSL bundle properties (spring.ssl.bundle.* or server.ssl.bundle) are configured, but Spring Boot's SslAutoConfiguration#sslBundleRegistry did not match (commonly triggered by a custom @Bean SslBundles or SslBundleRegistry bean silently shadowing all YAML PEM/JKS bundle definitions, or by excluding SslAutoConfiguration).",
        remediation = "Register programmatic SSL bundles via an SslBundleRegistrar bean instead of defining a custom SslBundles / SslBundleRegistry bean (or mark auxiliary beans with @Bean(defaultCandidate = false)), and ensure SslAutoConfiguration is not excluded.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val OBSERVABILITY_OTLP_TRACING_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-OBS-003",
        propertyPrefixes = listOf(
            "management.otlp.tracing",
            "management.opentelemetry.tracing.export.otlp",
        ),
        expectedConsumers = listOf(
            "OtlpTracingConfigurations\$Exporters#otlpHttpSpanExporter",
            "OtlpTracingConfigurations\$Exporters#otlpGrpcSpanExporter",
            "OtlpAutoConfiguration#otlpHttpSpanExporter",
            "OtlpAutoConfiguration#otlpGrpcSpanExporter",
        ),
        description = "OTLP tracing export properties are configured, but Spring Boot's OTLP SpanExporter auto-configuration did not match (commonly triggered in Spring Boot 4.1+ by keeping legacy management.otlp.tracing.* keys instead of management.opentelemetry.tracing.export.otlp.*, omitting spring-boot-starter-opentelemetry / opentelemetry-exporter-otlp, configuring headers/timeout/transport without an endpoint, or defining a custom @Bean OtlpHttpSpanExporter / OtlpGrpcSpanExporter).",
        remediation = "In Spring Boot 4.1+, migrate legacy management.otlp.tracing.* properties to management.opentelemetry.tracing.export.otlp.* (and management.tracing.export.otlp.enabled), ensure org.springframework.boot:spring-boot-starter-opentelemetry is on the classpath, configure management.opentelemetry.tracing.export.otlp.endpoint (or shared management.opentelemetry.otlp.endpoint), and customize exporters via OtlpHttpSpanExporterBuilderCustomizer / OtlpGrpcSpanExporterBuilderCustomizer instead of defining a custom exporter bean.",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf(
            "management.opentelemetry.enabled" to "false",
            "management.tracing.enabled" to "false",
            "management.tracing.export.enabled" to "false",
            "management.tracing.export.otlp.enabled" to "false",
            "management.otlp.tracing.export.enabled" to "false",
        ),
    )

    @JvmField
    public val OBSERVABILITY_OTLP_LOGGING_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-OBS-004",
        propertyPrefixes = listOf(
            "management.otlp.logging",
            "management.opentelemetry.logging.export.otlp",
        ),
        expectedConsumers = listOf(
            "OtlpLoggingConfigurations\$Exporters#otlpHttpLogRecordExporter",
            "OtlpLoggingConfigurations\$Exporters#otlpGrpcLogRecordExporter",
            "OtlpLoggingAutoConfiguration#otlpHttpLogRecordExporter",
            "OtlpLoggingAutoConfiguration#otlpGrpcLogRecordExporter",
        ),
        description = "OTLP logging export properties are configured, but Spring Boot's OTLP LogRecordExporter auto-configuration did not match (commonly triggered in Spring Boot 4.1+ by keeping legacy management.otlp.logging.* keys instead of management.opentelemetry.logging.export.otlp.*, omitting spring-boot-starter-opentelemetry / opentelemetry-exporter-otlp, configuring headers/timeout/transport without an endpoint, or defining a custom @Bean OtlpHttpLogRecordExporter / OtlpGrpcLogRecordExporter).",
        remediation = "In Spring Boot 4.1+, migrate legacy management.otlp.logging.* properties to management.opentelemetry.logging.export.otlp.* (and management.logging.export.otlp.enabled), ensure org.springframework.boot:spring-boot-starter-opentelemetry is on the classpath, configure management.opentelemetry.logging.export.otlp.endpoint (or shared management.opentelemetry.otlp.endpoint), and customize exporters via OtlpHttpLogRecordExporterBuilderCustomizer / OtlpGrpcLogRecordExporterBuilderCustomizer instead of defining a custom exporter bean.",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf(
            "management.opentelemetry.enabled" to "false",
            "management.logging.export.enabled" to "false",
            "management.logging.export.otlp.enabled" to "false",
            "management.otlp.logging.export.enabled" to "false",
        ),
    )

    @JvmField
    public val HTTP_CLIENT_SETTINGS_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-HTTP-001",
        propertyPrefixes = listOf(
            "spring.http.clients",
            "spring.http.client",
            "spring.http.reactiveclient",
        ),
        expectedConsumers = listOf(
            "HttpClientAutoConfiguration#httpClientSettings",
            "ClientHttpConnectorAutoConfiguration#clientHttpConnectorSettings",
            "ClientHttpRequestFactoryAutoConfiguration#clientHttpRequestFactorySettings",
            "HttpClientAutoConfiguration#clientHttpRequestFactorySettings",
        ),
        description = "HTTP client settings (spring.http.clients.*, spring.http.client.*, or spring.http.reactiveclient.*) are configured, but Spring Boot's HttpClientSettings auto-configuration did not match (commonly triggered in Spring Boot 4 by omitting modular spring-boot-starter-restclient / spring-boot-starter-webclient since spring-boot-starter-webmvc and webflux no longer include them, or by defining a custom @Bean HttpClientSettings).",
        remediation = "Add org.springframework.boot:spring-boot-starter-restclient (for RestClient / RestTemplate) or org.springframework.boot:spring-boot-starter-webclient (for WebClient), migrate Boot 3 spring.http.client.* / spring.http.reactiveclient.* keys to spring.http.clients.*, and customize clients via RestClientCustomizer / WebClientCustomizer instead of overriding HttpClientSettings.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val HTTP_CLIENT_IMPERATIVE_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-HTTP-002",
        propertyPrefixes = listOf(
            "spring.http.clients.imperative",
            "spring.http.client.factory",
        ),
        expectedConsumers = listOf(
            "ImperativeHttpClientAutoConfiguration#clientHttpRequestFactoryBuilder",
            "HttpClientAutoConfiguration#clientHttpRequestFactoryBuilder",
        ),
        description = "Imperative HTTP client factory properties (spring.http.clients.imperative.* or spring.http.client.factory) are configured, but ImperativeHttpClientAutoConfiguration#clientHttpRequestFactoryBuilder did not match (commonly triggered in a reactive WebFlux app via NotReactiveWebApplicationCondition, by a custom @Bean ClientHttpRequestFactoryBuilder, or by missing spring-boot-starter-restclient).",
        remediation = "In reactive WebFlux apps, configure spring.http.clients.reactive.connector instead of imperative factory settings; in servlet/non-reactive apps, add spring-boot-starter-restclient and customize via ClientHttpRequestFactoryBuilderCustomizer instead of defining a custom ClientHttpRequestFactoryBuilder bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val HTTP_CLIENT_REACTIVE_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-HTTP-003",
        propertyPrefixes = listOf(
            "spring.http.clients.reactive",
            "spring.http.reactiveclient.connector",
        ),
        expectedConsumers = listOf(
            "ReactiveHttpClientAutoConfiguration#clientHttpConnectorBuilder",
            "ClientHttpConnectorAutoConfiguration#clientHttpConnectorBuilder",
        ),
        description = "Reactive HTTP client connector properties (spring.http.clients.reactive.* or spring.http.reactiveclient.connector) are configured, but ReactiveHttpClientAutoConfiguration#clientHttpConnectorBuilder did not match (commonly triggered by missing spring-boot-starter-webclient or a reactive connector library, or by a custom @Bean ClientHttpConnectorBuilder).",
        remediation = "Add org.springframework.boot:spring-boot-starter-webclient alongside a supported reactive HTTP client (Reactor Netty, Jetty, Apache HttpComponents, or JDK HttpClient), and customize via ClientHttpConnectorBuilderCustomizer instead of defining a custom ClientHttpConnectorBuilder bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val RESILIENCE4J_CIRCUIT_BREAKER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-R4J-001",
        propertyPrefixes = listOf("resilience4j.circuitbreaker"),
        expectedConsumers = listOf(
            "CircuitBreakerAutoConfiguration#circuitBreakerRegistry",
            "CircuitBreakerRefreshScopedRegistryAutoConfiguration#circuitBreakerRegistry",
            "CircuitBreakerConfigurationOnMissingBean#circuitBreakerRegistry",
        ),
        description = "resilience4j.circuitbreaker.* properties are configured, but Resilience4j's CircuitBreakerRegistry auto-configuration did not match (commonly triggered in Spring Boot 4 by keeping raw resilience4j-circuitbreaker or resilience4j-spring-boot3 instead of io.github.resilience4j:resilience4j-spring-boot4, or by defining a custom @Bean CircuitBreakerRegistry that silently ignores YAML thresholds).",
        remediation = "Add io.github.resilience4j:resilience4j-spring-boot4 (on Spring Boot 4) and customize circuit breakers via CircuitBreakerConfigCustomizer beans instead of defining a custom CircuitBreakerRegistry bean (or mark auxiliary registries with @Bean(defaultCandidate = false)).",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val RESILIENCE4J_RETRY_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-R4J-002",
        propertyPrefixes = listOf("resilience4j.retry"),
        expectedConsumers = listOf(
            "RetryAutoConfiguration#retryRegistry",
            "RetryRefreshScopedRegistryAutoConfiguration#retryRegistry",
            "RetryConfigurationOnMissingBean#retryRegistry",
        ),
        description = "resilience4j.retry.* properties are configured, but Resilience4j's RetryRegistry auto-configuration did not match (commonly triggered by missing resilience4j-spring-boot4 or a custom @Bean RetryRegistry silently ignoring YAML max-attempts / wait-duration settings).",
        remediation = "Add io.github.resilience4j:resilience4j-spring-boot4 and customize retries via RetryConfigCustomizer beans instead of defining a custom RetryRegistry bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val RESILIENCE4J_RATE_LIMITER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-R4J-003",
        propertyPrefixes = listOf("resilience4j.ratelimiter"),
        expectedConsumers = listOf(
            "RateLimiterAutoConfiguration#rateLimiterRegistry",
            "RateLimiterRefreshScopedRegistryAutoConfiguration#rateLimiterRegistry",
            "RateLimiterConfigurationOnMissingBean#rateLimiterRegistry",
        ),
        description = "resilience4j.ratelimiter.* properties are configured, but Resilience4j's RateLimiterRegistry auto-configuration did not match (commonly triggered by missing resilience4j-spring-boot4 or a custom @Bean RateLimiterRegistry silently ignoring YAML rate limits).",
        remediation = "Add io.github.resilience4j:resilience4j-spring-boot4 and customize rate limiters via RateLimiterConfigCustomizer beans instead of defining a custom RateLimiterRegistry bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val RESILIENCE4J_BULKHEAD_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-R4J-004",
        propertyPrefixes = listOf("resilience4j.bulkhead"),
        expectedConsumers = listOf(
            "BulkheadAutoConfiguration#bulkheadRegistry",
            "BulkheadRefreshScopedRegistryAutoConfiguration#bulkheadRegistry",
            "BulkheadConfigurationOnMissingBean#bulkheadRegistry",
        ),
        description = "resilience4j.bulkhead.* properties are configured, but Resilience4j's BulkheadRegistry auto-configuration did not match (commonly triggered by missing resilience4j-spring-boot4 or a custom @Bean BulkheadRegistry silently ignoring YAML max-concurrent-calls settings).",
        remediation = "Add io.github.resilience4j:resilience4j-spring-boot4 and customize semaphore bulkheads via BulkheadConfigCustomizer beans instead of defining a custom BulkheadRegistry bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val RESILIENCE4J_TIME_LIMITER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-R4J-005",
        propertyPrefixes = listOf("resilience4j.timelimiter"),
        expectedConsumers = listOf(
            "TimeLimiterAutoConfiguration#timeLimiterRegistry",
            "TimeLimiterRefreshScopedRegistryAutoConfiguration#timeLimiterRegistry",
            "TimeLimiterConfigurationOnMissingBean#timeLimiterRegistry",
        ),
        description = "resilience4j.timelimiter.* properties are configured, but Resilience4j's TimeLimiterRegistry auto-configuration did not match (commonly triggered by missing resilience4j-spring-boot4 or a custom @Bean TimeLimiterRegistry silently ignoring YAML timeout-duration settings).",
        remediation = "Add io.github.resilience4j:resilience4j-spring-boot4 and customize time limiters via TimeLimiterConfigCustomizer beans instead of defining a custom TimeLimiterRegistry bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val RESILIENCE4J_THREAD_POOL_BULKHEAD_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-R4J-006",
        propertyPrefixes = listOf("resilience4j.thread-pool-bulkhead"),
        expectedConsumers = listOf(
            "BulkheadAutoConfiguration#threadPoolBulkheadRegistry",
            "BulkheadRefreshScopedRegistryAutoConfiguration#threadPoolBulkheadRegistry",
            "BulkheadConfigurationOnMissingBean#threadPoolBulkheadRegistry",
        ),
        description = "resilience4j.thread-pool-bulkhead.* properties are configured, but Resilience4j's ThreadPoolBulkheadRegistry auto-configuration did not match (commonly triggered by missing resilience4j-spring-boot4 or a custom @Bean ThreadPoolBulkheadRegistry).",
        remediation = "Add io.github.resilience4j:resilience4j-spring-boot4 and customize thread-pool bulkheads via ThreadPoolBulkheadConfigCustomizer beans instead of defining a custom ThreadPoolBulkheadRegistry bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val JPA_HIBERNATE_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-JPA-001",
        propertyPrefixes = listOf("spring.jpa"),
        expectedConsumers = listOf(
            "JpaBaseConfiguration#entityManagerFactory",
        ),
        description = "spring.jpa.* properties are configured, but Spring Boot's JpaBaseConfiguration#entityManagerFactory did not match (commonly triggered in Spring Boot 4 by keeping raw hibernate-core / jakarta.persistence without spring-boot-starter-data-jpa, defining a custom @Bean LocalContainerEntityManagerFactoryBean / EntityManagerFactory that silently ignores spring.jpa.properties.* and spring.jpa.hibernate.ddl-auto, or having zero / multiple ambiguous DataSource beans without @Primary).",
        remediation = "Add org.springframework.boot:spring-boot-starter-data-jpa, customize JPA/Hibernate via HibernatePropertiesCustomizer or EntityManagerFactoryBuilderCustomizer instead of defining a bare EntityManagerFactory bean (or mark auxiliary beans with @Bean(defaultCandidate = false)), and ensure a single primary JDBC DataSource is available.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val DATA_REDIS_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-REDIS-001",
        propertyPrefixes = listOf("spring.data.redis"),
        expectedConsumers = listOf(
            "LettuceConnectionConfiguration#redisConnectionFactory",
            "LettuceConnectionConfiguration#redisConnectionFactoryVirtualThreads",
            "JedisConnectionConfiguration#redisConnectionFactory",
            "JedisConnectionConfiguration#redisConnectionFactoryVirtualThreads",
        ),
        description = "spring.data.redis.* properties are configured, but Spring Boot's RedisConnectionFactory auto-configuration (LettuceConnectionConfiguration / JedisConnectionConfiguration) did not match (commonly triggered in Spring Boot 4 by omitting spring-boot-starter-data-redis, excluding DataRedisAutoConfiguration, or defining a custom @Bean RedisConnectionFactory that silently drops timeouts, SSL bundles, and pool settings).",
        remediation = "Add org.springframework.boot:spring-boot-starter-data-redis (and org.apache.commons:commons-pool2 when configuring spring.data.redis.lettuce.pool.*), and customize Redis via LettuceClientConfigurationBuilderCustomizer / LettuceClientOptionsBuilderCustomizer / JedisClientConfigurationBuilderCustomizer instead of defining a bare RedisConnectionFactory bean (or mark auxiliary beans with @Bean(defaultCandidate = false)).",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val DATA_MONGODB_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-MONGO-001",
        propertyPrefixes = listOf("spring.mongodb", "spring.data.mongodb"),
        expectedConsumers = listOf(
            "MongoAutoConfiguration#mongo",
            "MongoReactiveAutoConfiguration#reactiveStreamsMongoClient",
        ),
        description = "MongoDB properties (spring.mongodb.* or spring.data.mongodb.*) are configured, but Spring Boot's MongoClient auto-configuration did not match (commonly triggered in Spring Boot 4 by omitting spring-boot-starter-data-mongodb / spring-boot-starter-mongodb, excluding MongoAutoConfiguration, or defining a custom @Bean MongoClient that silently ignores URI, host/port, database, replica-set, and TLS/SSL settings).",
        remediation = "Add org.springframework.boot:spring-boot-starter-data-mongodb (or spring-boot-starter-mongodb), migrate Boot 3 connection keys from spring.data.mongodb.* to spring.mongodb.* on Spring Boot 4, and customize MongoClient via MongoClientSettingsBuilderCustomizer instead of defining a bare MongoClient bean (or mark auxiliary beans with @Bean(defaultCandidate = false)).",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val SPRING_SESSION_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-SESSION-001",
        propertyPrefixes = listOf("spring.session"),
        expectedConsumers = listOf(
            "JdbcSessionAutoConfiguration",
            "SessionDataRedisAutoConfiguration\$ServletRedisSessionConfiguration\$DefaultRedisSessionConfiguration",
            "SessionDataRedisAutoConfiguration\$ServletRedisSessionConfiguration\$IndexedRedisSessionConfiguration",
            "SessionDataRedisAutoConfiguration\$ReactiveRedisSessionConfiguration\$DefaultRedisSessionConfiguration",
            "SessionDataRedisAutoConfiguration\$ReactiveRedisSessionConfiguration\$IndexedRedisSessionConfiguration",
            "HazelcastSessionAutoConfiguration",
            "MongoSessionAutoConfiguration",
            "SessionDataMongoAutoConfiguration",
            "JdbcSessionConfiguration",
            "RedisSessionConfiguration",
            "ReactiveRedisSessionConfiguration",
            "HazelcastSessionConfiguration",
            "MongoSessionConfiguration",
            "ReactiveMongoSessionConfiguration",
        ),
        description = "spring.session.* properties are configured, but no Spring Session store auto-configuration matched (commonly triggered in Spring Boot 4 by omitting modular spring-boot-starter-session-data-redis / spring-boot-starter-session-jdbc, missing a RedisConnectionFactory or DataSource bean, or defining a custom @Bean SessionRepository such as MapSessionRepository that silently reverts distributed sessions to in-memory storage).",
        remediation = "Add the modular Spring Boot 4 session store starter (spring-boot-starter-session-data-redis or spring-boot-starter-session-jdbc), migrate Boot 3 spring.session.redis.* keys to spring.session.data.redis.*, ensure the backing DataSource / RedisConnectionFactory is present, and customize repositories via SessionRepositoryCustomizer instead of defining a custom SessionRepository bean.",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf("spring.session.store-type" to "none"),
    )

    @JvmField
    public val QUARTZ_SCHEDULER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-QUARTZ-001",
        propertyPrefixes = listOf("spring.quartz"),
        expectedConsumers = listOf(
            "QuartzAutoConfiguration#quartzScheduler",
        ),
        description = "spring.quartz.* properties are configured, but Spring Boot's QuartzAutoConfiguration#quartzScheduler did not match (commonly triggered in Spring Boot 4 by keeping raw org.quartz-scheduler:quartz without spring-boot-starter-quartz, excluding QuartzAutoConfiguration, or defining a custom @Bean SchedulerFactoryBean / Scheduler that silently ignores scheduler-name, auto-startup, job-store-type, and spring.quartz.properties.*).",
        remediation = "Add org.springframework.boot:spring-boot-starter-quartz and customize Quartz via a SchedulerFactoryBeanCustomizer bean instead of defining a bare SchedulerFactoryBean / Scheduler bean (or mark auxiliary beans with @Bean(defaultCandidate = false)).",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val QUARTZ_JDBC_STORE_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-QUARTZ-002",
        propertyPrefixes = listOf("spring.quartz.job-store-type", "spring.quartz.jdbc"),
        expectedConsumers = listOf(
            "QuartzAutoConfiguration\$JdbcStoreTypeConfiguration",
        ),
        description = "Quartz JDBC job-store properties (spring.quartz.job-store-type=jdbc or spring.quartz.jdbc.*) are configured, but QuartzAutoConfiguration.JdbcStoreTypeConfiguration did not match — Quartz silently falls back to in-memory RAMJobStore (commonly triggered by missing or multiple ambiguous DataSource beans without @Primary / @QuartzDataSource, or configuring spring.quartz.jdbc.* without setting spring.quartz.job-store-type=jdbc).",
        remediation = "Set spring.quartz.job-store-type=jdbc alongside spring-boot-starter-quartz and ensure a single primary JDBC DataSource (or a bean annotated @QuartzDataSource) is available.",
        severity = RuleSeverity.ERROR,
        disabledWhenPropertyValues = mapOf("spring.quartz.job-store-type" to "memory"),
    )

    @JvmField
    public val MAIL_SENDER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-MAIL-001",
        propertyPrefixes = listOf("spring.mail"),
        expectedConsumers = listOf(
            "MailSenderPropertiesConfiguration#mailSender",
            "MailSenderJndiConfiguration#mailSender",
        ),
        description = "spring.mail.* properties are configured, but Spring Boot's JavaMailSender auto-configuration did not match (commonly triggered in Spring Boot 4 by omitting spring-boot-starter-mail, configuring port/username/SSL/SMTP properties without spring.mail.host or spring.mail.jndi-name, or defining a bare custom @Bean JavaMailSender that silently ignores YAML host, port, credentials, and TLS settings).",
        remediation = "Add org.springframework.boot:spring-boot-starter-mail, ensure spring.mail.host (or spring.mail.jndi-name) is set, and remove or mark auxiliary JavaMailSender beans with @Bean(defaultCandidate = false) instead of shadowing MailSenderAutoConfiguration.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val GRAPHQL_AUTO_CONFIG_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-GRAPHQL-001",
        propertyPrefixes = listOf("spring.graphql"),
        expectedConsumers = listOf(
            "GraphQlAutoConfiguration#graphQlSource",
        ),
        description = "spring.graphql.* properties are configured, but Spring Boot's GraphQlAutoConfiguration#graphQlSource did not match (commonly triggered in Spring Boot 4 by omitting spring-boot-starter-graphql, missing or misconfigured .graphqls schema files under spring.graphql.schema.locations, or defining a bare custom @Bean GraphQlSource that silently ignores spring.graphql.schema.introspection.enabled=false and schema inspection settings).",
        remediation = "Add org.springframework.boot:spring-boot-starter-graphql, verify schema files exist under spring.graphql.schema.locations (default classpath:graphql/**/), migrate Boot 3 spring.graphql.path to spring.graphql.http.path, and customize GraphQlSource via GraphQlSourceBuilderCustomizer / RuntimeWiringConfigurer instead of replacing the GraphQlSource bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val BATCH_AUTO_CONFIG_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-BATCH-001",
        propertyPrefixes = listOf("spring.batch"),
        expectedConsumers = listOf(
            "BatchAutoConfiguration",
            "BatchJdbcAutoConfiguration",
        ),
        description = "spring.batch.* properties are configured, but neither BatchAutoConfiguration nor BatchJdbcAutoConfiguration matched (commonly triggered by omitting spring-boot-starter-batch / spring-boot-starter-batch-jdbc, or by adding @EnableBatchProcessing / a DefaultBatchConfiguration subclass which disables Spring Boot's Batch auto-configuration and JDBC schema initialization).",
        remediation = "Add org.springframework.boot:spring-boot-starter-batch (plus spring-boot-starter-batch-jdbc for JDBC JobRepository in Spring Boot 4) and remove @EnableBatchProcessing unless intentionally replacing Boot's batch auto-configuration.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val BATCH_JDBC_STORE_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-BATCH-002",
        propertyPrefixes = listOf("spring.batch.jdbc"),
        expectedConsumers = listOf(
            "BatchJdbcAutoConfiguration",
            "org.springframework.boot.autoconfigure.batch.BatchAutoConfiguration",
        ),
        description = "spring.batch.jdbc.* properties are configured, but Spring Boot's JDBC Batch auto-configuration (BatchJdbcAutoConfiguration) did not match — in Spring Boot 4, keeping only spring-boot-starter-batch without spring-boot-starter-batch-jdbc (or missing DataSource / PlatformTransactionManager, or adding @EnableBatchProcessing) silently reverts Spring Batch to in-memory ResourcelessJobRepository with zero metadata persistence.",
        remediation = "Add org.springframework.boot:spring-boot-starter-batch-jdbc alongside a JDBC DataSource and PlatformTransactionManager, and remove @EnableBatchProcessing so BatchJdbcAutoConfiguration applies spring.batch.jdbc.*.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val JMS_LISTENER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-JMS-001",
        propertyPrefixes = listOf("spring.jms.listener"),
        expectedConsumers = listOf(
            "JmsAnnotationDrivenConfiguration#jmsListenerContainerFactory",
        ),
        description = "spring.jms.listener.* properties are configured, but Spring Boot's JmsAnnotationDrivenConfiguration#jmsListenerContainerFactory did not match (commonly triggered by omitting spring-boot-starter-jms, missing a jakarta.jms.ConnectionFactory bean, or defining a bare custom @Bean jmsListenerContainerFactory that silently ignores concurrency, auto-startup, receive-timeout, and pub-sub settings).",
        remediation = "Add org.springframework.boot:spring-boot-starter-jms (plus broker starter such as spring-boot-starter-artemis or spring-boot-starter-activemq), and inject DefaultJmsListenerContainerFactoryConfigurer instead of constructing a bare DefaultJmsListenerContainerFactory bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val JMS_TEMPLATE_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-JMS-002",
        propertyPrefixes = listOf("spring.jms.template", "spring.jms.pub-sub-domain"),
        expectedConsumers = listOf(
            "JmsClientConfigurations\$JmsTemplateConfiguration#jmsTemplate",
            "JmsAutoConfiguration\$JmsTemplateConfiguration#jmsTemplate",
        ),
        description = "spring.jms.template.* or spring.jms.pub-sub-domain properties are configured, but Spring Boot's JmsTemplate auto-configuration did not match (commonly triggered by omitting spring-boot-starter-jms, missing a jakarta.jms.ConnectionFactory bean, or defining a bare custom @Bean JmsTemplate that silently drops receive-timeout, delivery-delay, QoS, and pub-sub-domain settings).",
        remediation = "Add org.springframework.boot:spring-boot-starter-jms, ensure a ConnectionFactory bean is present, and avoid shadowing Boot's auto-configured JmsTemplate bean (or mark auxiliary JmsTemplate beans with @Bean(defaultCandidate = false)).",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val AMQP_10_CONNECTION_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-AMQP-002",
        propertyPrefixes = listOf("spring.amqp"),
        expectedConsumers = listOf(
            "AmqpAutoConfiguration\$AmqpConnectionFactoryConfiguration#amqpConnectionFactory",
        ),
        description = "Spring Boot 4.2 AMQP 1.0 properties (spring.amqp.*) are configured, but AmqpAutoConfiguration.AmqpConnectionFactoryConfiguration#amqpConnectionFactory did not match (commonly triggered by omitting spring-boot-starter-amqp, confusing RabbitMQ 0-9-1 spring-boot-starter-rabbitmq with AMQP 1.0 spring-boot-starter-amqp, or defining a custom @Bean AmqpConnectionFactory).",
        remediation = "Add org.springframework.boot:spring-boot-starter-amqp (for AMQP 1.0 under spring.amqp.* in Spring Boot 4.2+), and customize connections via ConnectionOptionsCustomizer instead of replacing AmqpConnectionFactory.",
        severity = RuleSeverity.ERROR,
    )

    @JvmField
    public val AMQP_10_LISTENER_BACKOFF: PropertyConsumerRule = PropertyConsumerRule(
        id = "BT-AMQP-003",
        propertyPrefixes = listOf("spring.amqp.listener"),
        expectedConsumers = listOf(
            "AmqpAnnotationDrivenConfiguration#amqpMessageListenerContainerFactory",
        ),
        description = "Spring Boot 4.2 AMQP 1.0 listener properties (spring.amqp.listener.*) are configured, but AmqpAnnotationDrivenConfiguration#amqpMessageListenerContainerFactory did not match (commonly triggered by missing spring-boot-starter-amqp or a bare custom @Bean amqpMessageListenerContainerFactory silently dropping concurrency, initial-credits, auto-startup, and Virtual Threads).",
        remediation = "Add org.springframework.boot:spring-boot-starter-amqp and inject AmqpMessageListenerContainerFactoryConfigurer instead of constructing a bare AmqpMessageListenerContainerFactory bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmStatic
    public fun defaults(): List<PropertyConsumerRule> = listOf(
        CACHE_CAFFEINE_FALLBACK,
        CACHE_REDIS_FALLBACK,
        DATASOURCE_HIKARI_BACKOFF,
        RSOCKET_FRAGMENT_SIZE_ORPHANED,
        KAFKA_LISTENER_BACKOFF,
        SECURITY_WEB_CHAIN_SKIPPED,
        OBSERVABILITY_OTLP_METRICS_BACKOFF,
        OBSERVABILITY_PROMETHEUS_METRICS_BACKOFF,
        R2DBC_POOL_BACKOFF,
        AMQP_RABBIT_LISTENER_BACKOFF,
        VIRTUAL_THREADS_EXECUTOR_BACKOFF,
        TASK_EXECUTION_POOL_ORPHANED,
        TASK_SCHEDULING_POOL_ORPHANED,
        JACKSON_MAPPER_BACKOFF,
        JACKSON2_BRIDGE_BACKOFF,
        FLYWAY_BACKOFF,
        LIQUIBASE_BACKOFF,
        OAUTH2_RESOURCE_SERVER_BACKOFF,
        OAUTH2_CLIENT_BACKOFF,
        SSL_BUNDLES_BACKOFF,
        OBSERVABILITY_OTLP_TRACING_BACKOFF,
        OBSERVABILITY_OTLP_LOGGING_BACKOFF,
        HTTP_CLIENT_SETTINGS_BACKOFF,
        HTTP_CLIENT_IMPERATIVE_BACKOFF,
        HTTP_CLIENT_REACTIVE_BACKOFF,
        RESILIENCE4J_CIRCUIT_BREAKER_BACKOFF,
        RESILIENCE4J_RETRY_BACKOFF,
        RESILIENCE4J_RATE_LIMITER_BACKOFF,
        RESILIENCE4J_BULKHEAD_BACKOFF,
        RESILIENCE4J_TIME_LIMITER_BACKOFF,
        RESILIENCE4J_THREAD_POOL_BULKHEAD_BACKOFF,
        JPA_HIBERNATE_BACKOFF,
        DATA_REDIS_BACKOFF,
        DATA_MONGODB_BACKOFF,
        SPRING_SESSION_BACKOFF,
        QUARTZ_SCHEDULER_BACKOFF,
        QUARTZ_JDBC_STORE_BACKOFF,
        MAIL_SENDER_BACKOFF,
        GRAPHQL_AUTO_CONFIG_BACKOFF,
        BATCH_AUTO_CONFIG_BACKOFF,
        BATCH_JDBC_STORE_BACKOFF,
        JMS_LISTENER_BACKOFF,
        JMS_TEMPLATE_BACKOFF,
        AMQP_10_CONNECTION_BACKOFF,
        AMQP_10_LISTENER_BACKOFF,
    )
}
