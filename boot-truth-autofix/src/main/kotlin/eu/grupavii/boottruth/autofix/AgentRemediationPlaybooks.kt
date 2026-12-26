package eu.grupavii.boottruth.autofix

internal data class RemediationPlaybook(
    val title: String,
    val recommendedSteps: List<String>,
    val doNotDo: List<String>,
    val referenceSnippet: String?,
    val verificationAssertion: String,
)

/**
 * Curated Spring Boot 4 refactor playbooks backing [AgentRemediationBuilder].
 * Every playbook uses authentic Spring Boot 4 public APIs and explicitly lists anti-patterns
 * so coding agents fix root causes instead of silencing BootTruth checks.
 */
internal object AgentRemediationPlaybooks {

    private val COMMON_DO_NOT_DO = listOf(
        "Do NOT delete valid application.yml / application.properties keys solely to silence BootTruth.",
        "Do NOT add rule or check IDs to boot-truth.disabled-rules / disabled-checks unless the team explicitly approves a permanent exception.",
        "Do NOT add spring-boot-starter-classic or spring-boot-autoconfigure-classic as a migration workaround.",
    )

    fun forRule(ruleId: String): RemediationPlaybook = PLAYBOOKS[ruleId] ?: fallbackFor(ruleId)

    private fun fallbackFor(ruleId: String): RemediationPlaybook = RemediationPlaybook(
        title = "Remediate BootTruth rule $ruleId",
        recommendedSteps = listOf(
            "Inspect the suspected bean declarations or configuration files listed below to identify why Spring Boot's auto-configuration backed off or drifted.",
            "Prefer Spring Boot 4 customizer/configurer callbacks over replacing auto-configured infrastructure beans.",
            "If an auxiliary bean must coexist with the auto-configured primary bean, annotate it with @Bean(defaultCandidate = false).",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private val PLAYBOOKS: Map<String, RemediationPlaybook> = mapOf(
        "BT-JDBC-001" to jdbcPlaybook(),
        "LIVE-JDBC-001" to jdbcPlaybook(),
        "BT-CACHE-001" to cachePlaybook("Caffeine"),
        "BT-CACHE-002" to cachePlaybook("Redis"),
        "LIVE-CACHE-001" to cachePlaybook("configured cache provider"),
        "BT-JACKSON-001" to jacksonPlaybook(),
        "LIVE-JACKSON-001" to jacksonPlaybook(),
        "BT-JACKSON-002" to RemediationPlaybook(
            title = "Resolve Jackson 2 bridge (spring.jackson2.*) drift in Spring Boot 4",
            recommendedSteps = listOf(
                "Decide whether the service still needs Jackson 2 (com.fasterxml.jackson) or can migrate completely to Spring Boot 4's default Jackson 3 (tools.jackson, spring.jackson.*).",
                "If Jackson 2 is still required, ensure org.springframework.boot:spring-boot-jackson2 is on the classpath and avoid declaring a bare custom com.fasterxml.jackson.databind.ObjectMapper bean (use Jackson2ObjectMapperBuilderCustomizer instead).",
                "If Jackson 2 is no longer needed, migrate spring.jackson2.* settings to spring.jackson.* and remove Jackson 2 beans.",
            ),
            doNotDo = COMMON_DO_NOT_DO,
            referenceSnippet = null,
            verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties()",
        ),
        "BT-HTTP-001" to httpClientPlaybook(),
        "BT-HTTP-002" to httpClientPlaybook(),
        "BT-HTTP-003" to httpClientPlaybook(),
        "LIVE-HTTP-001" to httpClientPlaybook(),
        "BT-R4J-001" to resilience4jPlaybook(),
        "BT-R4J-002" to resilience4jPlaybook(),
        "BT-R4J-003" to resilience4jPlaybook(),
        "BT-R4J-004" to resilience4jPlaybook(),
        "BT-R4J-005" to resilience4jPlaybook(),
        "BT-R4J-006" to resilience4jPlaybook(),
        "LIVE-R4J-001" to resilience4jPlaybook(),
        "BT-KAFKA-001" to kafkaPlaybook(),
        "LIVE-KAFKA-001" to kafkaPlaybook(),
        "BT-AMQP-001" to rabbitPlaybook(),
        "LIVE-AMQP-001" to rabbitPlaybook(),
        "BT-AMQP-002" to amqp10Playbook(),
        "BT-AMQP-003" to amqp10Playbook(),
        "LIVE-AMQP-002" to amqp10Playbook(),
        "BT-JMS-001" to jmsPlaybook(),
        "BT-JMS-002" to jmsPlaybook(),
        "LIVE-JMS-001" to jmsPlaybook(),
        "BT-RSOCKET-001" to rsocketPlaybook(),
        "LIVE-RSOCKET-001" to rsocketPlaybook(),
        "BT-SEC-001" to securityPlaybook(),
        "LIVE-SEC-001" to securityPlaybook(),
        "BT-OAUTH2-001" to oauth2ResourceServerPlaybook(),
        "LIVE-OAUTH2-001" to oauth2ResourceServerPlaybook(),
        "BT-OAUTH2-002" to oauth2ClientPlaybook(),
        "LIVE-OAUTH2-002" to oauth2ClientPlaybook(),
        "BT-SSL-001" to sslBundlesPlaybook(),
        "LIVE-SSL-001" to sslBundlesPlaybook(),
        "BT-OBS-001" to observabilityMetricsPlaybook(),
        "BT-OBS-002" to observabilityMetricsPlaybook(),
        "LIVE-OBS-001" to observabilityMetricsPlaybook(),
        "BT-OBS-003" to otlpSignalPlaybook("tracing", "OtlpHttpSpanExporter / OtlpGrpcSpanExporter", "management.opentelemetry.tracing.export.otlp.*"),
        "LIVE-OBS-002" to otlpSignalPlaybook("tracing", "OtlpHttpSpanExporter / OtlpGrpcSpanExporter", "management.opentelemetry.tracing.export.otlp.*"),
        "BT-OBS-004" to otlpSignalPlaybook("logging", "OtlpHttpLogRecordExporter / OtlpGrpcLogRecordExporter", "management.opentelemetry.logging.export.otlp.*"),
        "LIVE-OBS-003" to otlpSignalPlaybook("logging", "OtlpHttpLogRecordExporter / OtlpGrpcLogRecordExporter", "management.opentelemetry.logging.export.otlp.*"),
        "BT-VTHREADS-001" to virtualThreadsPlaybook(),
        "LIVE-VTHREADS-001" to virtualThreadsPlaybook(),
        "BT-TASK-001" to taskPoolPlaybook(),
        "LIVE-TASK-001" to taskPoolPlaybook(),
        "BT-SCHED-001" to taskSchedulingPlaybook(),
        "LIVE-SCHED-001" to taskSchedulingPlaybook(),
        "LIVE-SCHED-002" to fixedDelayVirtualThreadsPlaybook(),
        "BT-JPA-001" to jpaPlaybook(),
        "LIVE-JPA-001" to jpaPlaybook(),
        "LIVE-JPA-002" to osivPlaybook(),
        "BT-REDIS-001" to redisPlaybook(),
        "LIVE-REDIS-001" to redisPlaybook(),
        "BT-MONGO-001" to mongoPlaybook(),
        "LIVE-MONGO-001" to mongoPlaybook(),
        "BT-SESSION-001" to sessionPlaybook(),
        "LIVE-SESSION-001" to sessionPlaybook(),
        "BT-QUARTZ-001" to quartzPlaybook(),
        "BT-QUARTZ-002" to quartzPlaybook(),
        "LIVE-QUARTZ-001" to quartzPlaybook(),
        "BT-MAIL-001" to mailPlaybook(),
        "LIVE-MAIL-001" to mailPlaybook(),
        "BT-GRAPHQL-001" to graphQlPlaybook(),
        "LIVE-GRAPHQL-001" to graphQlPlaybook(),
        "BT-BATCH-001" to batchPlaybook(),
        "BT-BATCH-002" to batchPlaybook(),
        "LIVE-BATCH-001" to batchPlaybook(),
        "BT-FLYWAY-001" to migrationPlaybook("Flyway", "spring-boot-starter-flyway", "FlywayConfigurationCustomizer"),
        "BT-LIQUIBASE-001" to migrationPlaybook("Liquibase", "spring-boot-starter-liquibase", "LiquibaseAutoConfiguration"),
        "BT-R2DBC-001" to r2dbcPlaybook(),
        "LIVE-R2DBC-001" to r2dbcPlaybook(),
    )

    private fun jdbcPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Boot HikariCP auto-configuration (eliminate DataSource back-off)",
        recommendedSteps = listOf(
            "Inspect every custom @Bean DataSource / HikariDataSource listed in the suspected locations.",
            "If the bean is an auxiliary/secondary DataSource (e.g. reporting, read-replica), annotate it with @Bean(defaultCandidate = false) so DataSourceConfiguration.Hikari stays active for the primary pool.",
            "If the bean intentionally replaces the primary DataSource, bind spring.datasource.hikari.* explicitly via @ConfigurationProperties(\"spring.datasource.hikari\") on a HikariDataSource built from DataSourceProperties, or remove the custom bean.",
        ),
        doNotDo = COMMON_DO_NOT_DO + listOf(
            "Do NOT hardcode maximumPoolSize / connectionTimeout in Java/Kotlin if the values belong in environment-specific application.yml.",
        ),
        referenceSnippet = "@Bean(defaultCandidate = false)\nDataSource reportingDataSource(...) { ... }",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied().assertHikariPoolConfigApplied(expectedMaxPoolSize)",
    )

    private fun cachePlaybook(provider: String): RemediationPlaybook = RemediationPlaybook(
        title = "Prevent silent ConcurrentMapCacheManager fallback ($provider)",
        recommendedSteps = listOf(
            "Verify the required $provider dependency is present on the runtime classpath and that spring.cache.type is explicitly pinned.",
            "If a custom @Bean CacheManager exists, replace it with a CacheManagerCustomizer bean so Spring Boot's auto-configured $provider CacheManager applies all YAML settings.",
            "Ensure no competing bean or missing connection factory (e.g. RedisConnectionFactory) forces fallback to SimpleCacheConfiguration.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean\nCacheManagerCustomizer<CaffeineCacheManager> cacheCustomizer() { return cm -> cm.setAllowNullValues(false); }",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertNoSilentCacheFallback().assertLivePropertiesApplied()",
    )

    private fun jacksonPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Replace custom @Bean JsonMapper / ObjectMapper with JsonMapperBuilderCustomizer",
        recommendedSteps = listOf(
            "Inspect the custom @Bean JsonMapper / ObjectMapper declarations listed below.",
            "In Spring Boot 4 (Jackson 3), remove the custom primary mapper bean and move module/feature registrations into a @Bean JsonMapperBuilderCustomizer so all spring.jackson.* properties remain active.",
            "If a specialized secondary mapper is genuinely needed (e.g. for an external wire protocol), mark it @Bean(defaultCandidate = false) and inject it with @Qualifier.",
        ),
        doNotDo = COMMON_DO_NOT_DO + listOf(
            "Do NOT mix Jackson 2 (com.fasterxml.jackson) and Jackson 3 (tools.jackson) mapper beans without explicit intent.",
        ),
        referenceSnippet = "@Bean\nJsonMapperBuilderCustomizer jacksonCustomizer() {\n    return builder -> builder.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun httpClientPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Boot 4 HttpClientSettings / RestClient / WebClient auto-configuration",
        recommendedSteps = listOf(
            "Ensure Spring Boot 4's modular starter is present (spring-boot-starter-restclient for RestClient, spring-boot-starter-webclient for WebClient).",
            "Replace custom @Bean HttpClientSettings, RestClient.Builder, or WebClient.Builder definitions with RestClientCustomizer / WebClientCustomizer beans so spring.http.clients.* timeouts, redirects, and SSL bundles apply automatically.",
            "In WebFlux applications, remove imperative-only spring.http.clients.imperative.* properties and configure spring.http.clients.reactive.* instead.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean\nRestClientCustomizer defaultHeaderCustomizer() {\n    return builder -> builder.defaultHeader(\"X-Client\", \"orders\");\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun resilience4jPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Resilience4j auto-configuration on Spring Boot 4",
        recommendedSteps = listOf(
            "Confirm io.github.resilience4j:resilience4j-spring-boot4 is on the classpath (not resilience4j-spring-boot3 or bare core JARs).",
            "Remove bare custom @Bean CircuitBreakerRegistry / RetryRegistry / RateLimiterRegistry / BulkheadRegistry / TimeLimiterRegistry / ThreadPoolBulkheadRegistry beans that shadow YAML instance thresholds.",
            "Move programmatic tweaks into Resilience4j customizer beans (e.g. CircuitBreakerConfigCustomizer, RegistryEventConsumer).",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean\nCircuitBreakerConfigCustomizer customizer() {\n    return CircuitBreakerConfigCustomizer.of(\"payments\", builder -> builder.recordExceptions(IOException.class));\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun kafkaPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Apply ConcurrentKafkaListenerContainerFactoryConfigurer to preserve YAML & Virtual Threads",
        recommendedSteps = listOf(
            "Inspect custom @Bean kafkaListenerContainerFactory / ConcurrentKafkaListenerContainerFactory declarations.",
            "Inject Spring Boot's ConcurrentKafkaListenerContainerFactoryConfigurer and call configurer.configure(factory, consumerFactory) — or remove the custom bean and use ContainerCustomizer instead.",
            "Verify spring.kafka.listener.concurrency and spring.threads.virtual.enabled take effect on containers created by the factory.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean\nConcurrentKafkaListenerContainerFactory<?, ?> kafkaListenerContainerFactory(\n        ConcurrentKafkaListenerContainerFactoryConfigurer configurer,\n        ConsumerFactory<Object, Object> consumerFactory) {\n    var factory = new ConcurrentKafkaListenerContainerFactory<Object, Object>();\n    configurer.configure(factory, consumerFactory);\n    return factory;\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied().assertKafkaListenerConfigApplied(...)",
    )

    private fun rabbitPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Apply SimpleRabbitListenerContainerFactoryConfigurer & verify Boot 4.2 RabbitMQ starter",
        recommendedSteps = listOf(
            "On Spring Boot 4.2+, ensure org.springframework.boot:spring-boot-starter-rabbitmq is present (spring-boot-starter-amqp targets AMQP 1.0).",
            "If declaring a custom rabbitListenerContainerFactory bean, inject SimpleRabbitListenerContainerFactoryConfigurer (or DirectRabbitListenerContainerFactoryConfigurer) and call configurer.configure(factory, connectionFactory).",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean\nSimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(\n        SimpleRabbitListenerContainerFactoryConfigurer configurer,\n        ConnectionFactory connectionFactory) {\n    var factory = new SimpleRabbitListenerContainerFactory();\n    configurer.configure(factory, connectionFactory);\n    return factory;\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun amqp10Playbook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Boot 4.2 AMQP 1.0 auto-configuration (spring.amqp.*)",
        recommendedSteps = listOf(
            "Ensure org.springframework.boot:spring-boot-starter-amqp is present for AMQP 1.0 (spring.amqp.*).",
            "Replace custom @Bean AmqpConnectionFactory with ConnectionOptionsCustomizer, and inject AmqpMessageListenerContainerFactoryConfigurer into any custom amqpMessageListenerContainerFactory bean.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun jmsPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Boot JMS listener & JmsTemplate auto-configuration",
        recommendedSteps = listOf(
            "Ensure org.springframework.boot:spring-boot-starter-jms and a JMS ConnectionFactory are on the classpath.",
            "Inject DefaultJmsListenerContainerFactoryConfigurer into any custom JmsListenerContainerFactory bean, and remove bare @Bean JmsTemplate definitions that drop spring.jms.template.* settings.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun rsocketPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Register programmatic RSocketServerCustomizer for WebFlux WebSocket fragmentation",
        recommendedSteps = listOf(
            "When running RSocket over WebFlux WebSocket transport (without spring.rsocket.server.port), spring.rsocket.server.fragment-size is ignored by Spring Boot.",
            "Register a @Bean RSocketServerCustomizer calling server.fragment(bytes) with the configured MTU/fragment size.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean\nRSocketServerCustomizer rsocketFragmentationCustomizer() {\n    return server -> server.fragment(65_536);\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertRSocketCustomizerPresent().assertLivePropertiesApplied()",
    )

    private fun securityPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Verify active Spring Security filter chain & Servlet vs. WebFlux alignment",
        recommendedSteps = listOf(
            "Confirm the security bean matches the web stack: SecurityFilterChain for Servlet (spring-boot-starter-webmvc) or SecurityWebFilterChain for Reactive (spring-boot-starter-webflux).",
            "Check @SpringBootApplication(exclude = ...) for Boot 4 security split classes (ServletWebSecurityAutoConfiguration / ReactiveWebSecurityAutoConfiguration).",
        ),
        doNotDo = COMMON_DO_NOT_DO + listOf(
            "Do NOT weaken authentication/authorization rules to make tests pass.",
        ),
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertSecurityFilterChainPresent().assertNoOrphanedProperties()",
    )

    private fun oauth2ResourceServerPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore OAuth2 Resource Server JWT / OpaqueToken auto-configuration and filter wiring",
        recommendedSteps = listOf(
            "Ensure org.springframework.boot:spring-boot-starter-security-oauth2-resource-server is present.",
            "Verify every custom @Bean SecurityFilterChain explicitly enables .oauth2ResourceServer(...) (otherwise BearerTokenAuthenticationFilter is never wired).",
            "Remove bare custom JwtDecoder / OpaqueTokenIntrospector / JwtAuthenticationConverter beans that drop YAML issuer-uri, audiences, jws-algorithms, or authorities-claim-name settings.",
        ),
        doNotDo = COMMON_DO_NOT_DO + listOf(
            "Do NOT disable JWT audience/signature verification or hardcode credentials in source.",
        ),
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun oauth2ClientPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore OAuth2 Client ClientRegistrationRepository binding",
        recommendedSteps = listOf(
            "Ensure org.springframework.boot:spring-boot-starter-security-oauth2-client is present.",
            "Check for YAML typos (e.g. 'registrations' instead of 'registration') when provider.* exists without matching registration.* entries.",
            "Remove bare custom @Bean ClientRegistrationRepository / ReactiveClientRegistrationRepository beans that shadow spring.security.oauth2.client.registration.*.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun sslBundlesPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Boot SSL Bundles auto-configuration & verify certificate validity",
        recommendedSteps = listOf(
            "Replace any custom @Bean SslBundles / SslBundleRegistry with @Bean SslBundleRegistrar so YAML spring.ssl.bundle.* definitions remain active.",
            "Verify every bundle name referenced in server.ssl.bundle / server.ssl.server-name-bundles exists under spring.ssl.bundle.{pem,jks}.* and has non-expired certificates.",
            "Check WebServerFactoryCustomizer beans to confirm they do not overwrite server.ssl.bundle or mTLS clientAuth.",
        ),
        doNotDo = COMMON_DO_NOT_DO + listOf(
            "Do NOT embed private keys, keystore passwords, or PEM contents into source files or prompts.",
        ),
        referenceSnippet = "@Bean\nSslBundleRegistrar customSslBundleRegistrar() {\n    return registry -> registry.registerBundle(\"internal\", ...);\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun observabilityMetricsPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Micrometer metrics export (eliminate SimpleMeterRegistry fallback)",
        recommendedSteps = listOf(
            "For OTLP metrics in Spring Boot 4, ensure spring-boot-starter-opentelemetry, micrometer-registry-otlp, and spring-boot-starter-actuator are present.",
            "For Prometheus, ensure io.micrometer:micrometer-registry-prometheus and spring-boot-starter-actuator are present.",
            "Remove custom @Bean SimpleMeterRegistry beans that prevent the real MeterRegistry from being used.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun otlpSignalPlaybook(signal: String, exporters: String, boot4Prefix: String): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Boot 4 OpenTelemetry OTLP $signal exporter",
        recommendedSteps = listOf(
            "Ensure org.springframework.boot:spring-boot-starter-opentelemetry is present and an endpoint is configured under $boot4Prefix.",
            "Remove bare custom @Bean $exporters beans that shadow YAML timeout, transport, compression, or SSL bundle settings.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun virtualThreadsPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Java 21 Virtual Threads TaskExecutor auto-configuration",
        recommendedSteps = listOf(
            "Inspect custom @Bean Executor / TaskExecutor beans listed below.",
            "Annotate auxiliary executors with @Bean(defaultCandidate = false) so Spring Boot's virtual-thread applicationTaskExecutor (SimpleAsyncTaskExecutor) stays active.",
            "If customizing the primary virtual-thread executor, use SimpleAsyncTaskExecutorCustomizer instead of replacing the bean.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean(defaultCandidate = false)\nExecutor backgroundIoExecutor() { ... }",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun taskPoolPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Resolve orphaned spring.task.execution.pool.* configuration",
        recommendedSteps = listOf(
            "If spring.threads.virtual.enabled=true is active, platform pool properties (spring.task.execution.pool.*) are ignored by SimpleAsyncTaskExecutor: migrate concurrency control to spring.task.execution.simple.concurrency-limit and remove obsolete pool.* keys.",
            "Otherwise, if a custom Executor bean caused TaskExecutionAutoConfiguration to back off, mark auxiliary executors with @Bean(defaultCandidate = false) or use ThreadPoolTaskExecutorCustomizer.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun taskSchedulingPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Resolve orphaned spring.task.scheduling.pool.* configuration",
        recommendedSteps = listOf(
            "If spring.threads.virtual.enabled=true is active, spring.task.scheduling.pool.size is ignored by SimpleAsyncTaskScheduler: use spring.task.scheduling.simple.concurrency-limit or define a dedicated ThreadPoolTaskScheduler if platform pool semantics are required.",
            "If a custom TaskScheduler bean caused back-off, replace it with ThreadPoolTaskSchedulerCustomizer or SimpleAsyncTaskSchedulerCustomizer.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun fixedDelayVirtualThreadsPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Eliminate @Scheduled(fixedDelay) serialization under Virtual Threads (spring-framework#31900)",
        recommendedSteps = listOf(
            "Inspect all @Scheduled(fixedDelay = ...) methods located below: on SimpleAsyncTaskScheduler (enabled by spring.threads.virtual.enabled=true), multiple fixedDelay tasks serialize on a single scheduler thread regardless of spring.task.scheduling.simple.concurrency-limit.",
            "Choose the semantically safe fix per task: (a) switch to @Scheduled(fixedRate = ...) or cron if overlapping/fixed-interval scheduling is acceptable, OR (b) delegate blocking work inside @Scheduled to a virtual-thread TaskExecutor / dedicated @Bean ThreadPoolTaskScheduler sized for concurrent fixedDelay tasks.",
        ),
        doNotDo = COMMON_DO_NOT_DO + listOf(
            "Do NOT assume raising spring.task.scheduling.simple.concurrency-limit fixes fixedDelay serialization on SimpleAsyncTaskScheduler.",
        ),
        referenceSnippet = "// Option A: use fixedRate/cron where safe; Option B: configure an explicit ThreadPoolTaskScheduler bean for concurrent fixedDelay jobs.",
        verificationAssertion = "BootTruthAssertions.verify(context).assertLivePropertiesApplied()",
    )

    private fun jpaPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Boot JPA / Hibernate auto-configuration",
        recommendedSteps = listOf(
            "Ensure org.springframework.boot:spring-boot-starter-data-jpa is present.",
            "Replace custom @Bean LocalContainerEntityManagerFactoryBean / EntityManagerFactory definitions with HibernatePropertiesCustomizer or EntityManagerFactoryBuilder so spring.jpa.hibernate.ddl-auto, show-sql, and spring.jpa.properties.* stay applied.",
            "If spring.jpa.open-in-view=false is set, remove any manual OpenEntityManagerInViewInterceptor / OpenEntityManagerInViewFilter beans.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean\nHibernatePropertiesCustomizer hibernateCustomizer() {\n    return props -> props.put(\"hibernate.jdbc.batch_size\", 50);\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun osivPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Explicitly configure spring.jpa.open-in-view=false and verify lazy loading boundaries",
        recommendedSteps = listOf(
            "Set spring.jpa.open-in-view=false (or run `boot-truth-autofix --opt-in FIX-JPA-001 --apply`).",
            "Run integration tests to catch any LazyInitializationException in controllers/serializers and replace accidental view-layer lazy fetches with explicit JOIN FETCH / @EntityGraph queries inside @Transactional services.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertLivePropertiesApplied()",
    )

    private fun redisPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Data Redis auto-configuration & Lettuce pooling",
        recommendedSteps = listOf(
            "Ensure org.springframework.boot:spring-boot-starter-data-redis is present (and org.apache.commons:commons-pool2 if spring.data.redis.lettuce.pool.* is configured).",
            "Replace custom @Bean RedisConnectionFactory / LettuceConnectionFactory definitions with LettuceClientConfigurationBuilderCustomizer so timeouts, SSL bundles, and pool sizing stay active.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean\nLettuceClientConfigurationBuilderCustomizer lettuceCustomizer() {\n    return builder -> builder.readFrom(ReadFrom.REPLICA_PREFERRED);\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun mongoPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Boot 4 MongoDB auto-configuration (spring.mongodb.*)",
        recommendedSteps = listOf(
            "Ensure legacy Boot 3 spring.data.mongodb.* connection keys are migrated to Boot 4 spring.mongodb.* (via `boot-truth-autofix --apply`).",
            "Replace bare custom @Bean MongoClient beans with MongoClientSettingsBuilderCustomizer so URI, database, replica set, and SSL bundles apply automatically.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean\nMongoClientSettingsBuilderCustomizer mongoCustomizer() {\n    return builder -> builder.applicationName(\"orders-service\");\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun sessionPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore distributed Spring Session store in Spring Boot 4",
        recommendedSteps = listOf(
            "Add the modular Spring Boot 4 session starter matching your store (spring-boot-starter-session-data-redis or spring-boot-starter-session-jdbc).",
            "Remove custom @Bean SessionRepository / MapSessionRepository beans that silently downgrade distributed sessions to in-memory storage.",
            "Migrate legacy spring.session.redis.* keys to spring.session.data.redis.* and remove obsolete spring.session.store-type.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun quartzPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Quartz Scheduler & JDBC JobStore auto-configuration",
        recommendedSteps = listOf(
            "Ensure org.springframework.boot:spring-boot-starter-quartz is present.",
            "Replace custom @Bean SchedulerFactoryBean / Scheduler declarations with SchedulerFactoryBeanCustomizer.",
            "For JDBC clustering, ensure spring.quartz.job-store-type=jdbc is set and a single primary DataSource (or @QuartzDataSource) is available so Quartz does not silently fall back to RAMJobStore.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "@Bean\nSchedulerFactoryBeanCustomizer quartzCustomizer() {\n    return factory -> factory.setOverwriteExistingJobs(true);\n}",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun mailPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore JavaMailSender auto-configuration",
        recommendedSteps = listOf(
            "Ensure org.springframework.boot:spring-boot-starter-mail is present and spring.mail.host (or spring.mail.jndi-name) is configured.",
            "Remove bare custom @Bean JavaMailSender beans that ignore spring.mail.{host,port,username,ssl.*,properties.*}.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun graphQlPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring GraphQL auto-configuration & schema introspection settings",
        recommendedSteps = listOf(
            "Ensure org.springframework.boot:spring-boot-starter-graphql and valid *.graphqls schema files exist under spring.graphql.schema.locations.",
            "Replace custom @Bean GraphQlSource beans with GraphQlSourceBuilderCustomizer so spring.graphql.schema.introspection.enabled=false and other YAML settings are honored.",
            "For WebSocket subscriptions, verify spring.graphql.websocket.path is configured.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun batchPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Boot 4 Batch & JDBC JobRepository auto-configuration",
        recommendedSteps = listOf(
            "Remove @EnableBatchProcessing and subclasses of DefaultBatchConfiguration — in Spring Boot 4 they cause BatchAutoConfiguration and BatchJdbcAutoConfiguration to back off.",
            "If using a JDBC JobRepository, verify org.springframework.boot:spring-boot-starter-batch-jdbc is on the classpath so Spring Batch does not silently revert to in-memory ResourcelessJobRepository.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = "// Delete @EnableBatchProcessing; declare @Bean Job and @Bean Step directly and let Spring Boot's BatchAutoConfiguration wire JobRepository & JobOperator.",
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )

    private fun migrationPlaybook(tool: String, starter: String, customizer: String): RemediationPlaybook = RemediationPlaybook(
        title = "Restore Spring Boot 4 $tool auto-configuration",
        recommendedSteps = listOf(
            "Replace raw $tool library dependencies with org.springframework.boot:$starter.",
            "Remove custom @Bean $tool definitions that shadow spring.${tool.lowercase()}.* (customize via $customizer where needed).",
            "For R2DBC-only services, verify a JDBC spring.${tool.lowercase()}.url or JDBC DataSource is configured.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties()",
    )

    private fun r2dbcPlaybook(): RemediationPlaybook = RemediationPlaybook(
        title = "Restore R2DBC connection pooling auto-configuration",
        recommendedSteps = listOf(
            "Add io.r2dbc:r2dbc-pool to the classpath so spring.r2dbc.pool.* settings activate ConnectionPool.",
            "Remove bare custom @Bean ConnectionFactory definitions that bypass Spring Boot's pooled connection factory auto-configuration.",
        ),
        doNotDo = COMMON_DO_NOT_DO,
        referenceSnippet = null,
        verificationAssertion = "BootTruthAssertions.verify(context).assertNoOrphanedProperties().assertLivePropertiesApplied()",
    )
}
