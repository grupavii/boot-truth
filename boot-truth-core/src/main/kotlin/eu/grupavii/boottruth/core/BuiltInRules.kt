package eu.grupavii.boottruth.core

/**
 * Curated Spring Boot 4.0 (and Boot 3.x compatible) rules covering high-blast-radius
 * silent @Conditional traps where valid YAML properties bind while their consumer backs off.
 */
object BuiltInRules {

    val CACHE_CAFFEINE_FALLBACK = PropertyConsumerRule(
        id = "BT-CACHE-001",
        propertyPrefixes = listOf("spring.cache.caffeine"),
        expectedConsumers = listOf("CaffeineCacheConfiguration"),
        description = "Caffeine cache properties are configured, but CaffeineCacheConfiguration did not match (risk of silent fallback to unbounded ConcurrentMapCacheManager).",
        remediation = "Add com.github.ben-manes.caffeine:caffeine to the classpath and pin spring.cache.type=caffeine so startup fails fast if Caffeine is unavailable.",
        severity = RuleSeverity.ERROR,
    )

    val CACHE_REDIS_FALLBACK = PropertyConsumerRule(
        id = "BT-CACHE-002",
        propertyPrefixes = listOf("spring.cache.redis"),
        expectedConsumers = listOf("RedisCacheConfiguration"),
        description = "Redis cache properties are configured, but RedisCacheConfiguration did not match (risk of silent fallback to local ConcurrentMapCacheManager).",
        remediation = "Ensure spring-boot-starter-data-redis is present, RedisConnectionFactory is configured, and pin spring.cache.type=redis.",
        severity = RuleSeverity.ERROR,
    )

    val DATASOURCE_HIKARI_BACKOFF = PropertyConsumerRule(
        id = "BT-JDBC-001",
        propertyPrefixes = listOf("spring.datasource.hikari"),
        expectedConsumers = listOf("DataSourceConfiguration\$Hikari"),
        description = "Hikari pool properties are configured under spring.datasource.hikari.*, but auto-configured DataSourceConfiguration.Hikari backed off (e.g., due to a custom DataSource bean).",
        remediation = "Mark auxiliary DataSource beans with @Bean(defaultCandidate = false), or explicitly bind @ConfigurationProperties onto your custom HikariDataSource bean and verify pool size in a startup test.",
        severity = RuleSeverity.ERROR,
    )

    val RSOCKET_FRAGMENT_SIZE_ORPHANED = PropertyConsumerRule(
        id = "BT-RSOCKET-001",
        propertyPrefixes = listOf("spring.rsocket.server.fragment-size"),
        expectedConsumers = listOf("RSocketServerAutoConfiguration\$EmbeddedServerConfiguration"),
        description = "spring.rsocket.server.fragment-size is set, but EmbeddedServerConfiguration backed off (common when running RSocket over WebFlux WebSockets without spring.rsocket.server.port).",
        remediation = "Register a programmatic RSocketServerCustomizer bean calling server.fragment(bytes) for WebFlux WebSocket transport.",
        severity = RuleSeverity.ERROR,
    )

    val KAFKA_LISTENER_BACKOFF = PropertyConsumerRule(
        id = "BT-KAFKA-001",
        propertyPrefixes = listOf("spring.kafka.listener"),
        expectedConsumers = listOf(
            "KafkaAnnotationDrivenConfiguration#kafkaListenerContainerFactory",
            "KafkaAnnotationDrivenConfiguration",
        ),
        description = "spring.kafka.listener.* properties are configured, but Spring Boot's Kafka listener factory auto-configuration did not match (concurrency and Virtual Threads may be silently ignored).",
        remediation = "Ensure spring-boot-starter-kafka is on the classpath, and inject ConcurrentKafkaListenerContainerFactoryConfigurer or use ContainerCustomizer instead of building a bare factory bean.",
        severity = RuleSeverity.ERROR,
    )

    val SECURITY_WEB_CHAIN_SKIPPED = PropertyConsumerRule(
        id = "BT-SEC-001",
        propertyPrefixes = listOf("spring.security"),
        expectedConsumers = listOf(
            "ServletWebSecurityAutoConfiguration",
            "ReactiveWebSecurityAutoConfiguration",
            "SecurityAutoConfiguration",
        ),
        description = "spring.security.* properties are configured, but no Spring Boot web/core security auto-configuration matched.",
        remediation = "Verify Servlet vs. Reactive security starter alignment (in Spring Boot 4, servlet defaults live in ServletWebSecurityAutoConfiguration) and assert an active SecurityFilterChain or SecurityWebFilterChain bean.",
        severity = RuleSeverity.ERROR,
    )

    @JvmStatic
    fun defaults(): List<PropertyConsumerRule> = listOf(
        CACHE_CAFFEINE_FALLBACK,
        CACHE_REDIS_FALLBACK,
        DATASOURCE_HIKARI_BACKOFF,
        RSOCKET_FRAGMENT_SIZE_ORPHANED,
        KAFKA_LISTENER_BACKOFF,
        SECURITY_WEB_CHAIN_SKIPPED,
    )
}
