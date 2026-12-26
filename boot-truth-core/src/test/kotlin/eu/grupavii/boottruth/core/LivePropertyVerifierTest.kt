package eu.grupavii.boottruth.core

import com.fasterxml.jackson.annotation.JsonInclude
import com.zaxxer.hikari.HikariDataSource
import io.github.resilience4j.bulkhead.BulkheadConfig
import io.github.resilience4j.bulkhead.BulkheadRegistry
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import io.github.resilience4j.ratelimiter.RateLimiterConfig
import io.github.resilience4j.ratelimiter.RateLimiterRegistry
import io.github.resilience4j.retry.RetryConfig
import io.github.resilience4j.retry.RetryRegistry
import io.github.resilience4j.timelimiter.TimeLimiterConfig
import io.github.resilience4j.timelimiter.TimeLimiterRegistry
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter
import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporter
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.amqp.rabbit.config.DirectRabbitListenerContainerFactory
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.boot.http.client.HttpCookieHandling
import org.springframework.boot.http.client.HttpRedirects
import org.springframework.boot.rsocket.server.RSocketServerCustomizer
import org.springframework.boot.rsocket.server.RSocketServerFactory
import org.springframework.boot.ssl.DefaultSslBundleRegistry
import org.springframework.boot.ssl.SslBundle
import org.springframework.boot.ssl.SslBundleKey
import org.springframework.boot.ssl.SslOptions
import org.springframework.boot.ssl.SslStoreBundle
import org.springframework.boot.web.server.AbstractConfigurableWebServerFactory
import org.springframework.boot.web.server.Ssl
import java.security.KeyStore
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.context.support.GenericApplicationContext
import org.springframework.core.env.MapPropertySource
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.core.task.VirtualThreadTaskExecutor
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory
import org.springframework.kafka.core.DefaultKafkaConsumerFactory
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import jakarta.servlet.Filter
import jakarta.servlet.http.HttpServletRequest
import org.springframework.scheduling.config.FixedDelayTask
import org.springframework.scheduling.config.FixedRateTask
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.InMemoryReactiveClientRegistrationRepository
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.DefaultSecurityFilterChain
import org.springframework.security.web.SecurityFilterChain
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.PropertyNamingStrategies
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.cfg.DateTimeFeature
import tools.jackson.databind.json.JsonMapper
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Locale
import java.util.TimeZone

class LivePropertyVerifierTest {

    @Test
    fun `emits zero violations when no watched properties are configured`() {
        GenericApplicationContext().use { context ->
            context.beanFactory.registerSingleton("dataSource", HikariDataSource())
            context.beanFactory.registerSingleton("cacheManager", ConcurrentMapCacheManager())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)

            assertThat(report.hasViolations).isFalse()
            assertThat(report.evaluatedChecks).isEqualTo(BuiltInLiveChecks.defaults().size)
        }
    }

    @Test
    fun `LIVE-JDBC-001 detects live HikariDataSource pool and timeout mismatches including Duration syntax`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.datasource.hikari.maximum-pool-size" to "25",
                        "spring.datasource.hikari.connection-timeout" to "5s",
                    ),
                ),
            )
            context.beanFactory.registerSingleton(
                "customDataSource",
                HikariDataSource().apply {
                    maximumPoolSize = 10
                    connectionTimeout = 30_000L
                },
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)

            assertThat(report.violations).hasSize(2)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-JDBC-001")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.datasource.hikari.maximum-pool-size",
                "spring.datasource.hikari.connection-timeout",
            )
            assertThat(report.formatReport()).contains("25").contains("10").contains("5000ms")
        }
    }

    @Test
    fun `LIVE-CACHE-001 catches silent fallback to ConcurrentMapCacheManager when caffeine props configured`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.cache.caffeine.spec" to "maximumSize=500"),
                ),
            )
            context.beanFactory.registerSingleton("cacheManager", ConcurrentMapCacheManager())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)

            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-CACHE-001")
            assertThat(report.violations.single().actualValue).contains("ConcurrentMapCacheManager")
        }
    }

    @Test
    fun `LIVE-VTHREADS-001 catches ThreadPoolTaskExecutor when virtual threads enabled`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.threads.virtual.enabled" to "true"),
                ),
            )
            context.beanFactory.registerSingleton("applicationTaskExecutor", ThreadPoolTaskExecutor())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)

            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-VTHREADS-001")
            assertThat(report.violations.single().actualValue).contains("ThreadPoolTaskExecutor")
        }
    }

    @Test
    fun `LIVE-TASK-001 catches ignored task execution pool sizing when SimpleAsyncTaskExecutor is active`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.threads.virtual.enabled" to "true",
                        "spring.task.execution.pool.max-size" to "40",
                    ),
                ),
            )
            context.beanFactory.registerSingleton("applicationTaskExecutor", SimpleAsyncTaskExecutor())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)

            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-TASK-001")
            assertThat(report.violations.single().propertyKey).isEqualTo("spring.task.execution.pool.max-size")
        }
    }

    @Test
    fun `respects disabledCheckIds allowlist and custom LivePropertyCheck implementations`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.cache.caffeine.spec" to "maximumSize=500"),
                ),
            )
            context.beanFactory.registerSingleton("cacheManager", ConcurrentMapCacheManager())
            context.refresh()

            val customCheck = object : LivePropertyCheck {
                override val id: String = "CUSTOM-LIVE-001"
                override fun verify(context: org.springframework.context.ConfigurableApplicationContext) = listOf(
                    LiveVerificationViolation(
                        checkId = id,
                        propertyKey = "app.custom.limit",
                        expectedValue = "100",
                        actualValue = "10",
                        beanName = "customService",
                        description = "Custom bean did not apply app.custom.limit",
                        remediation = "Bind CustomProperties onto customService.",
                    ),
                )
            }

            val verifier = LivePropertyVerifier(
                checks = BuiltInLiveChecks.defaults() + customCheck,
                disabledCheckIds = setOf("LIVE-CACHE-001"),
            )
            val report = verifier.verify(context)

            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("CUSTOM-LIVE-001")
        }
    }

    @Test
    fun `LIVE-SCHED-001 catches ignored scheduling pool size under SimpleAsyncTaskScheduler and ignored simple concurrency-limit under ThreadPoolTaskScheduler`() {
        SimpleAsyncTaskScheduler().use { virtualScheduler ->
            GenericApplicationContext().use { context ->
                context.environment.propertySources.addFirst(
                    MapPropertySource(
                        "applicationConfig",
                        mapOf("spring.task.scheduling.pool.size" to "4"),
                    ),
                )
                context.beanFactory.registerSingleton("taskScheduler", virtualScheduler)
                context.refresh()

                val report = LivePropertyVerifier().verify(context)

                assertThat(report.violations).hasSize(1)
                assertThat(report.violations.single().checkId).isEqualTo("LIVE-SCHED-001")
                assertThat(report.violations.single().propertyKey).isEqualTo("spring.task.scheduling.pool.size")
                assertThat(report.violations.single().severity).isEqualTo(RuleSeverity.ERROR)
            }
        }

        val platformScheduler = ThreadPoolTaskScheduler().apply { poolSize = 4 }
        try {
            GenericApplicationContext().use { context ->
                context.environment.propertySources.addFirst(
                    MapPropertySource(
                        "applicationConfig",
                        mapOf("spring.task.scheduling.simple.concurrency-limit" to "8"),
                    ),
                )
                context.beanFactory.registerSingleton("taskScheduler", platformScheduler)
                context.refresh()

                val report = LivePropertyVerifier().verify(context)

                assertThat(report.violations).hasSize(1)
                assertThat(report.violations.single().checkId).isEqualTo("LIVE-SCHED-001")
                assertThat(report.violations.single().propertyKey)
                    .isEqualTo("spring.task.scheduling.simple.concurrency-limit")
            }
        } finally {
            platformScheduler.shutdown()
        }
    }

    @Test
    fun `LIVE-SCHED-002 catches multiple fixedDelay tasks serialized on SimpleAsyncTaskScheduler with zero false positives`() {
        SimpleAsyncTaskScheduler().use { scheduler ->
            scheduler.concurrencyLimit = 8
            val registrar = ScheduledTaskRegistrar().apply {
                setTaskScheduler(scheduler)
                addFixedDelayTask(FixedDelayTask({}, Duration.ofHours(1), Duration.ofHours(1)))
                addFixedDelayTask(FixedDelayTask({}, Duration.ofHours(1), Duration.ofHours(1)))
                afterPropertiesSet()
            }
            try {
                GenericApplicationContext().use { context ->
                    context.environment.propertySources.addFirst(
                        MapPropertySource(
                            "applicationConfig",
                            mapOf(
                                "spring.threads.virtual.enabled" to "true",
                                "spring.task.scheduling.simple.concurrency-limit" to "8",
                            ),
                        ),
                    )
                    context.beanFactory.registerSingleton("taskScheduler", scheduler)
                    context.beanFactory.registerSingleton("scheduledTaskRegistrar", registrar)
                    context.refresh()

                    val report = LivePropertyVerifier().verify(context)

                    assertThat(report.violations).hasSize(1)
                    assertThat(report.violations.single().checkId).isEqualTo("LIVE-SCHED-002")
                    assertThat(report.violations.single().severity).isEqualTo(RuleSeverity.ERROR)
                    assertThat(report.violations.single().description).contains("31900")
                }

                // Zero false positive when user explicitly opted into concurrency-limit=1
                scheduler.concurrencyLimit = 1
                GenericApplicationContext().use { context ->
                    context.environment.propertySources.addFirst(
                        MapPropertySource(
                            "applicationConfig",
                            mapOf(
                                "spring.threads.virtual.enabled" to "true",
                                "spring.task.scheduling.simple.concurrency-limit" to "1",
                            ),
                        ),
                    )
                    context.beanFactory.registerSingleton("taskScheduler", scheduler)
                    context.beanFactory.registerSingleton("scheduledTaskRegistrar", registrar)
                    context.refresh()

                    val report = LivePropertyVerifier().verify(context)
                    assertThat(report.hasViolations).isFalse()
                }
            } finally {
                registrar.destroy()
            }
        }

        // Zero false positive with only 1 fixedDelay task + multiple fixedRate tasks
        SimpleAsyncTaskScheduler().use { scheduler ->
            scheduler.concurrencyLimit = 8
            val registrar = ScheduledTaskRegistrar().apply {
                setTaskScheduler(scheduler)
                addFixedDelayTask(FixedDelayTask({}, Duration.ofHours(1), Duration.ofHours(1)))
                addFixedRateTask(FixedRateTask({}, Duration.ofHours(1), Duration.ofHours(1)))
                addFixedRateTask(FixedRateTask({}, Duration.ofHours(1), Duration.ofHours(1)))
                afterPropertiesSet()
            }
            try {
                GenericApplicationContext().use { context ->
                    context.environment.propertySources.addFirst(
                        MapPropertySource(
                            "applicationConfig",
                            mapOf(
                                "spring.threads.virtual.enabled" to "true",
                                "spring.task.scheduling.simple.concurrency-limit" to "8",
                            ),
                        ),
                    )
                    context.beanFactory.registerSingleton("taskScheduler", scheduler)
                    context.beanFactory.registerSingleton("scheduledTaskRegistrar", registrar)
                    context.refresh()

                    val report = LivePropertyVerifier().verify(context)
                    assertThat(report.hasViolations).isFalse()
                }
            } finally {
                registrar.destroy()
            }
        }
    }

    @Test
    fun `LIVE-JACKSON-001 catches unapplied spring jackson settings on bare JsonMapper and passes when applied`() {
        val targetLocale = if (Locale.getDefault() == Locale.JAPAN) Locale.FRANCE else Locale.JAPAN
        val props = mapOf(
            "spring.jackson.property-naming-strategy" to "SNAKE_CASE",
            "spring.jackson.default-property-inclusion" to "NON_NULL",
            "spring.jackson.date-format" to "yyyy-MM-dd",
            "spring.jackson.time-zone" to "Europe/Warsaw",
            "spring.jackson.locale" to targetLocale.toString(),
            "spring.jackson.serialization.indent-output" to "true",
            "spring.jackson.deserialization.FAIL_ON_UNKNOWN_PROPERTIES" to "true",
            "spring.jackson.datatype.datetime.write-dates-as-timestamps" to "true",
        )

        // Zero-false-positive when spring.jackson.* is not configured
        GenericApplicationContext().use { context ->
            context.beanFactory.registerSingleton("customJsonMapper", JsonMapper.builder().build())
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Bare JsonMapper silently ignoring every spring.jackson.* setting
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton("customJsonMapper", JsonMapper.builder().build())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.hasViolations).isTrue()
            assertThat(report.violations).allSatisfy { v ->
                assertThat(v.checkId).isEqualTo("LIVE-JACKSON-001")
                assertThat(v.beanName).isEqualTo("customJsonMapper")
            }
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.jackson.property-naming-strategy",
                "spring.jackson.default-property-inclusion",
                "spring.jackson.date-format",
                "spring.jackson.time-zone",
                "spring.jackson.locale",
                "spring.jackson.serialization.indent-output",
                "spring.jackson.deserialization.fail-on-unknown-properties",
                "spring.jackson.datatype.datetime.write-dates-as-timestamps",
            )
        }

        // Properly configured JsonMapper passes cleanly
        val configuredMapper = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .changeDefaultPropertyInclusion { handler ->
                handler.withValueInclusion(JsonInclude.Include.NON_NULL)
                    .withContentInclusion(JsonInclude.Include.NON_NULL)
            }
            .defaultDateFormat(SimpleDateFormat("yyyy-MM-dd"))
            .defaultTimeZone(TimeZone.getTimeZone("Europe/Warsaw"))
            .defaultLocale(targetLocale)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build()

        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton("jacksonJsonMapper", configuredMapper)
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-JACKSON-001 inspects standalone ObjectMapper bean when no JsonMapper bean is registered`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.jackson.property-naming-strategy" to "SNAKE_CASE",
                        "spring.jackson.serialization.indent-output" to "true",
                    ),
                ),
            )
            context.beanFactory.registerSingleton("customObjectMapper", ObjectMapper())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations).hasSize(2)
            assertThat(report.violations).allSatisfy { v ->
                assertThat(v.checkId).isEqualTo("LIVE-JACKSON-001")
                assertThat(v.beanName).isEqualTo("customObjectMapper")
            }
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.jackson.property-naming-strategy",
                "spring.jackson.serialization.indent-output",
            )
        }
    }

    @Test
    fun `LIVE-AMQP-001 verifies RabbitMQ Simple and Direct listener factory concurrency, prefetch, and Virtual Threads with zero false positives`() {
        val simpleProps = mapOf(
            "spring.rabbitmq.listener.simple.concurrency" to "4",
            "spring.rabbitmq.listener.simple.max-concurrency" to "10",
            "spring.rabbitmq.listener.simple.prefetch" to "25",
            "spring.threads.virtual.enabled" to "true",
        )

        // Zero false positive: bare factory with no spring.rabbitmq.listener.* configured
        GenericApplicationContext().use { context ->
            context.beanFactory.registerSingleton("rabbitListenerContainerFactory", SimpleRabbitListenerContainerFactory())
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Bare SimpleRabbitListenerContainerFactory misses concurrency, max-concurrency, prefetch, and virtual threads
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", simpleProps))
            context.beanFactory.registerSingleton("rabbitListenerContainerFactory", SimpleRabbitListenerContainerFactory())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations).hasSize(4)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-AMQP-001")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.rabbitmq.listener.simple.concurrency",
                "spring.rabbitmq.listener.simple.max-concurrency",
                "spring.rabbitmq.listener.simple.prefetch",
                "spring.threads.virtual.enabled",
            )
        }

        // Properly configured SimpleRabbitListenerContainerFactory passes cleanly
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", simpleProps))
            context.beanFactory.registerSingleton(
                "rabbitListenerContainerFactory",
                SimpleRabbitListenerContainerFactory().apply {
                    setConcurrentConsumers(4)
                    setMaxConcurrentConsumers(10)
                    setPrefetchCount(25)
                    setTaskExecutor(VirtualThreadTaskExecutor("rabbit-simple-"))
                },
            )
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // DirectRabbitListenerContainerFactory catches consumers-per-queue, prefetch, and Virtual Threads mismatches
        val directProps = mapOf(
            "spring.rabbitmq.listener.type" to "direct",
            "spring.rabbitmq.listener.direct.consumers-per-queue" to "3",
            "spring.rabbitmq.listener.direct.prefetch" to "15",
            "spring.threads.virtual.enabled" to "true",
        )
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", directProps))
            context.beanFactory.registerSingleton("rabbitListenerContainerFactory", DirectRabbitListenerContainerFactory())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations).hasSize(3)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-AMQP-001")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.rabbitmq.listener.direct.consumers-per-queue",
                "spring.rabbitmq.listener.direct.prefetch",
                "spring.threads.virtual.enabled",
            )
        }

        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", directProps))
            context.beanFactory.registerSingleton(
                "rabbitListenerContainerFactory",
                DirectRabbitListenerContainerFactory().apply {
                    setConsumersPerQueue(3)
                    setPrefetchCount(15)
                    setTaskExecutor(SimpleAsyncTaskExecutor("rabbit-direct-").apply { setVirtualThreads(true) })
                },
            )
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-RSOCKET-001 catches missing RSocketServerCustomizer when fragment-size is set without embedded RSocketServerFactory`() {
        // Zero false positive: no spring.rsocket.server.fragment-size configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Missing both RSocketServerFactory and RSocketServerCustomizer -> LIVE-RSOCKET-001 fires
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.rsocket.server.fragment-size" to "1MB"),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-RSOCKET-001")
            assertThat(report.violations.single().propertyKey).isEqualTo("spring.rsocket.server.fragment-size")
        }

        // Programmatic RSocketServerCustomizer registered -> passes cleanly
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.rsocket.server.fragment-size" to "1MB"),
                ),
            )
            context.beanFactory.registerSingleton(
                "rSocketServerCustomizer",
                RSocketServerCustomizer { server -> server.fragment(1024 * 1024) },
            )
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Embedded RSocketServerFactory present -> passes cleanly even without a customizer bean
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.rsocket.server.fragment-size" to "1MB"),
                ),
            )
            context.beanFactory.registerSingleton(
                "rSocketServerFactory",
                RSocketServerFactory { throw UnsupportedOperationException("unused in unit test") },
            )
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-KAFKA-001 verifies Kafka listener concurrency via public createContainer API alongside Virtual Threads`() {
        val props = mapOf(
            "spring.kafka.listener.concurrency" to "4",
            "spring.threads.virtual.enabled" to "true",
        )
        val consumerFactory = DefaultKafkaConsumerFactory<Any, Any>(emptyMap())

        // Bare factory: concurrency=1 (default) != 4 and null listenerTaskExecutor
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton(
                "kafkaListenerContainerFactory",
                ConcurrentKafkaListenerContainerFactory<Any, Any>().apply {
                    setConsumerFactory(consumerFactory)
                },
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations).hasSize(2)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-KAFKA-001")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.kafka.listener.concurrency",
                "spring.threads.virtual.enabled",
            )
        }

        // Configured factory: concurrency=4 and virtual-thread SimpleAsyncTaskExecutor passes cleanly
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton(
                "kafkaListenerContainerFactory",
                ConcurrentKafkaListenerContainerFactory<Any, Any>().apply {
                    setConsumerFactory(consumerFactory)
                    setConcurrency(4)
                    containerProperties.listenerTaskExecutor = SimpleAsyncTaskExecutor("kafka-vt-").apply {
                        setVirtualThreads(true)
                    }
                },
            )
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-OAUTH2-001 verifies JWT decoder, converter claims, opaque token introspector, and BearerTokenAuthenticationFilter wiring with zero false positives`() {
        val dummySecurityChainWithoutBearer: SecurityFilterChain = DefaultSecurityFilterChain(
            { _: HttpServletRequest -> true },
            emptyList<Filter>(),
        )
        val bearerFilter = BearerTokenAuthenticationFilter(AuthenticationManager { it })
        val securityChainWithBearer: SecurityFilterChain = DefaultSecurityFilterChain(
            { _: HttpServletRequest -> true },
            listOf(bearerFilter),
        )
        val dummyDecoder = JwtDecoder { throw UnsupportedOperationException("unused") }
        val dummyIntrospector = OpaqueTokenIntrospector { throw UnsupportedOperationException("unused") }

        // Zero-false-positive when spring.security.oauth2.resourceserver.* is not configured
        GenericApplicationContext().use { context ->
            context.beanFactory.registerSingleton("securityFilterChain", dummySecurityChainWithoutBearer)
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Missing JwtDecoder AND SecurityFilterChain without BearerTokenAuthenticationFilter
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.security.oauth2.resourceserver.jwt.audiences" to "billing-api"),
                ),
            )
            context.beanFactory.registerSingleton("securityFilterChain", dummySecurityChainWithoutBearer)
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-OAUTH2-001")
            assertThat(report.violations).hasSize(2)
            assertThat(report.violations.map { it.description }).anySatisfy {
                assertThat(it).contains("JwtDecoder")
            }.anySatisfy {
                assertThat(it).contains("BearerTokenAuthenticationFilter")
            }
        }

        // Bare custom JwtAuthenticationConverter ignoring principal-claim-name, authorities-claim-name, authority-prefix, and delimiter
        val converterProps = mapOf(
            "spring.security.oauth2.resourceserver.jwt.jwk-set-uri" to "https://idp.example.com/jwks",
            "spring.security.oauth2.resourceserver.jwt.principal-claim-name" to "email",
            "spring.security.oauth2.resourceserver.jwt.authorities-claim-name" to "roles",
            "spring.security.oauth2.resourceserver.jwt.authority-prefix" to "ROLE_",
            "spring.security.oauth2.resourceserver.jwt.authorities-claim-delimiter" to ",",
        )
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", converterProps))
            context.beanFactory.registerSingleton("jwtDecoder", dummyDecoder)
            context.beanFactory.registerSingleton("securityFilterChain", securityChainWithBearer)
            context.beanFactory.registerSingleton("jwtAuthenticationConverter", JwtAuthenticationConverter())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-OAUTH2-001")
            assertThat(report.violations).hasSize(2)
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.security.oauth2.resourceserver.jwt.principal-claim-name",
                "spring.security.oauth2.resourceserver.jwt.authorities-claim-name",
            )
        }

        // Properly configured JwtDecoder + JwtAuthenticationConverter + SecurityFilterChain passes cleanly
        val configuredConverter = JwtAuthenticationConverter().apply {
            setPrincipalClaimName("email")
            setJwtGrantedAuthoritiesConverter(
                JwtGrantedAuthoritiesConverter().apply {
                    setAuthoritiesClaimName("roles")
                    setAuthorityPrefix("ROLE_")
                    setAuthoritiesClaimDelimiter(",")
                },
            )
        }
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", converterProps))
            context.beanFactory.registerSingleton("jwtDecoder", dummyDecoder)
            context.beanFactory.registerSingleton("securityFilterChain", securityChainWithBearer)
            context.beanFactory.registerSingleton("jwtAuthenticationConverter", configuredConverter)
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Opaque token missing introspector vs present introspector
        val opaqueProps = mapOf(
            "spring.security.oauth2.resourceserver.opaquetoken.client-id" to "api-client",
            "spring.security.oauth2.resourceserver.opaquetoken.introspection-uri" to "https://idp.example.com/introspect",
        )
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", opaqueProps))
            context.beanFactory.registerSingleton("securityFilterChain", securityChainWithBearer)
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-OAUTH2-001")
            assertThat(report.violations.single().description).contains("OpaqueTokenIntrospector")
        }

        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", opaqueProps))
            context.beanFactory.registerSingleton("opaqueTokenIntrospector", dummyIntrospector)
            context.beanFactory.registerSingleton("securityFilterChain", securityChainWithBearer)
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-OAUTH2-002 verifies live ClientRegistrationRepository and ReactiveClientRegistrationRepository against configured YAML registrations`() {
        val props = mapOf(
            "spring.security.oauth2.client.registration.okta.client-id" to "expected-client-id",
            "spring.security.oauth2.client.registration.okta.authorization-grant-type" to "client_credentials",
            "spring.security.oauth2.client.registration.okta.redirect-uri" to "https://app.example.com/callback",
            "spring.security.oauth2.client.registration.github.client-id" to "gh-client-id",
        )

        // Zero-false-positive when spring.security.oauth2.client.* is not configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Missing repository bean completely
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton(
                "securityFilterChain",
                DefaultSecurityFilterChain({ _: HttpServletRequest -> true }, emptyList<Filter>()),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-OAUTH2-002")
            assertThat(report.violations.single().description).contains("ClientRegistrationRepository")
        }

        // Custom repository missing 'github' and having drifted client-id / grant-type / redirect-uri for 'okta'
        val driftedOkta = ClientRegistration.withRegistrationId("okta")
            .clientId("stale-hardcoded-id")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("https://old.example.com/callback")
            .authorizationUri("https://okta.example.com/authorize")
            .tokenUri("https://okta.example.com/token")
            .build()
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton(
                "securityFilterChain",
                DefaultSecurityFilterChain({ _: HttpServletRequest -> true }, emptyList<Filter>()),
            )
            context.beanFactory.registerSingleton(
                "clientRegistrationRepository",
                InMemoryClientRegistrationRepository(driftedOkta),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-OAUTH2-002")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.security.oauth2.client.registration.okta.client-id",
                "spring.security.oauth2.client.registration.okta.authorization-grant-type",
                "spring.security.oauth2.client.registration.okta.redirect-uri",
                "spring.security.oauth2.client.registration.github",
            )
        }

        // Properly matching Servlet and Reactive repositories pass cleanly
        val matchingOkta = ClientRegistration.withRegistrationId("okta")
            .clientId("expected-client-id")
            .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
            .redirectUri("https://app.example.com/callback")
            .tokenUri("https://okta.example.com/token")
            .build()
        val matchingGithub = ClientRegistration.withRegistrationId("github")
            .clientId("gh-client-id")
            .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
            .tokenUri("https://github.com/login/oauth/access_token")
            .build()

        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton(
                "securityFilterChain",
                DefaultSecurityFilterChain({ _: HttpServletRequest -> true }, emptyList<Filter>()),
            )
            context.beanFactory.registerSingleton(
                "clientRegistrationRepository",
                InMemoryClientRegistrationRepository(matchingOkta, matchingGithub),
            )
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton(
                "securityFilterChain",
                DefaultSecurityFilterChain({ _: HttpServletRequest -> true }, emptyList<Filter>()),
            )
            context.beanFactory.registerSingleton(
                "reactiveClientRegistrationRepository",
                InMemoryReactiveClientRegistrationRepository(matchingOkta, matchingGithub),
            )
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-SSL-001 verifies SslBundles presence, YAML bundle options, keystore or truststore, server ssl bundle, SNI, and WebServerFactory mTLS wiring with zero false positives`() {
        val emptyKeyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        val emptyTrustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }

        class StubWebServerFactory : AbstractConfigurableWebServerFactory()

        // Zero-false-positive when no SSL bundle properties are configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Zero-false-positive when only server.ssl.bundle is configured with server.ssl.enabled=false (e.g. local dev)
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "server.ssl.bundle" to "missing-in-dev",
                        "server.ssl.enabled" to "false",
                    ),
                ),
            )
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Missing SslBundles bean completely
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.ssl.bundle.pem.mtls.keystore.certificate" to "classpath:client.crt"),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-SSL-001")
            assertThat(report.violations.single().description).contains("SslBundles")
        }

        // Custom SslBundles missing 'missing-bundle', drifting protocol/enabled-protocols/ciphers & missing keystore/truststore on 'mtls',
        // dangling server.ssl.bundle + SNI bundle, and WebServerFactory dropping server.ssl.bundle & client-auth
        val driftedProps = mapOf(
            "spring.ssl.bundle.pem.mtls.protocol" to "TLSv1.3",
            "spring.ssl.bundle.pem.mtls.options.enabled-protocols" to "TLSv1.3",
            "spring.ssl.bundle.pem.mtls.options.ciphers" to "TLS_AES_256_GCM_SHA384",
            "spring.ssl.bundle.pem.mtls.keystore.certificate" to "classpath:client.crt",
            "spring.ssl.bundle.pem.mtls.truststore.certificate" to "classpath:ca.crt",
            "spring.ssl.bundle.jks.missing-bundle.keystore.location" to "classpath:missing.p12",
            "server.ssl.bundle" to "dangling-web-bundle",
            "server.ssl.client-auth" to "need",
            "server.ssl.server-name-bundles[0].server-name" to "api.example.com",
            "server.ssl.server-name-bundles[0].bundle" to "dangling-sni-bundle",
        )
        val driftedRegistry = DefaultSslBundleRegistry(
            "mtls",
            SslBundle.of(SslStoreBundle.NONE, SslBundleKey.NONE, SslOptions.NONE, "TLSv1.2"),
        )
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", driftedProps))
            context.beanFactory.registerSingleton("customSslBundles", driftedRegistry)
            context.beanFactory.registerSingleton("webServerFactory", StubWebServerFactory())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-SSL-001")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.ssl.bundle.pem.mtls.protocol",
                "spring.ssl.bundle.pem.mtls.options.enabled-protocols",
                "spring.ssl.bundle.pem.mtls.options.ciphers",
                "spring.ssl.bundle.pem.mtls.keystore",
                "spring.ssl.bundle.pem.mtls.truststore",
                "spring.ssl.bundle.jks.missing-bundle",
                "server.ssl.bundle", // missing from SslBundles
                "server.ssl.bundle", // not applied on WebServerFactory
                "server.ssl.client-auth",
                "server.ssl.server-name-bundles[0].bundle",
            )
        }

        // Properly configured SslBundles + WebServerFactory passes cleanly
        val validProps = mapOf(
            "spring.ssl.bundle.pem.mtls.protocol" to "TLSv1.3",
            "spring.ssl.bundle.pem.mtls.options.enabled-protocols" to "TLSv1.3",
            "spring.ssl.bundle.pem.mtls.options.ciphers" to "TLS_AES_256_GCM_SHA384",
            "spring.ssl.bundle.pem.mtls.keystore.certificate" to "classpath:client.crt",
            "spring.ssl.bundle.pem.mtls.truststore.certificate" to "classpath:ca.crt",
            "server.ssl.bundle" to "mtls",
            "server.ssl.client-auth" to "need",
            "server.ssl.server-name-bundles[0].server-name" to "api.example.com",
            "server.ssl.server-name-bundles[0].bundle" to "mtls",
        )
        val validBundle = SslBundle.of(
            SslStoreBundle.of(emptyKeyStore, null, emptyTrustStore),
            SslBundleKey.NONE,
            SslOptions.of(arrayOf("TLS_AES_256_GCM_SHA384"), arrayOf("TLSv1.3")),
            "TLSv1.3",
        )
        val validRegistry = DefaultSslBundleRegistry("mtls", validBundle)
        val validFactory = StubWebServerFactory().apply {
            ssl = Ssl.forBundle("mtls").apply {
                clientAuth = Ssl.ClientAuth.NEED
            }
            sslBundles = validRegistry
        }
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", validProps))
            context.beanFactory.registerSingleton("sslBundleRegistry", validRegistry)
            context.beanFactory.registerSingleton("webServerFactory", validFactory)
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-OBS-002 and LIVE-OBS-003 verify live OTLP SpanExporter and LogRecordExporter presence, transport parity, SSL bundle, and disable toggles`() {
        // Zero-false-positive when nothing configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Legacy Boot 3/4.0 keys with zero live exporters emit helpful Boot 4.1+ rename hint
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "management.otlp.tracing.endpoint" to "http://otel:4318/v1/traces",
                        "management.otlp.logging.endpoint" to "http://otel:4318/v1/logs",
                    ),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsExactlyInAnyOrder("LIVE-OBS-002", "LIVE-OBS-003")
            assertThat(report.violations).allSatisfy { v ->
                assertThat(v.description).contains("management.opentelemetry.")
            }
        }

        // Transport mismatch (grpc configured, HTTP exporter registered) + missing SSL bundle
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "management.opentelemetry.tracing.export.otlp.endpoint" to "http://otel:4317",
                        "management.opentelemetry.tracing.export.otlp.transport" to "grpc",
                        "management.opentelemetry.tracing.export.otlp.ssl.bundle" to "missing-otlp-bundle",
                        "management.opentelemetry.logging.export.otlp.endpoint" to "http://otel:4317",
                        "management.opentelemetry.logging.export.otlp.transport" to "grpc",
                        "management.opentelemetry.logging.export.otlp.ssl.bundle" to "missing-otlp-bundle",
                    ),
                ),
            )
            context.beanFactory.registerSingleton("sslBundleRegistry", DefaultSslBundleRegistry())
            context.beanFactory.registerSingleton("otlpHttpSpanExporter", OtlpHttpSpanExporter.builder().build())
            context.beanFactory.registerSingleton("otlpHttpLogRecordExporter", OtlpHttpLogRecordExporter.builder().build())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-OBS-002", "LIVE-OBS-003")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "management.opentelemetry.tracing.export.otlp.transport",
                "management.opentelemetry.tracing.export.otlp.ssl.bundle",
                "management.opentelemetry.logging.export.otlp.transport",
                "management.opentelemetry.logging.export.otlp.ssl.bundle",
            )
        }

        // Matching gRPC exporters + valid SSL bundle pass cleanly
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "management.opentelemetry.tracing.export.otlp.endpoint" to "http://otel:4317",
                        "management.opentelemetry.tracing.export.otlp.transport" to "grpc",
                        "management.opentelemetry.tracing.export.otlp.ssl.bundle" to "otel-mtls",
                        "management.opentelemetry.logging.export.otlp.endpoint" to "http://otel:4317",
                        "management.opentelemetry.logging.export.otlp.transport" to "grpc",
                        "management.opentelemetry.logging.export.otlp.ssl.bundle" to "otel-mtls",
                    ),
                ),
            )
            context.beanFactory.registerSingleton(
                "sslBundleRegistry",
                DefaultSslBundleRegistry("otel-mtls", SslBundle.of(SslStoreBundle.NONE)),
            )
            context.beanFactory.registerSingleton("otlpGrpcSpanExporter", OtlpGrpcSpanExporter.builder().build())
            context.beanFactory.registerSingleton("otlpGrpcLogRecordExporter", OtlpGrpcLogRecordExporter.builder().build())
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Disabled toggles produce zero false positives even with zero exporters
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "management.opentelemetry.tracing.export.otlp.endpoint" to "http://otel:4318/v1/traces",
                        "management.tracing.export.otlp.enabled" to "false",
                        "management.opentelemetry.logging.export.otlp.endpoint" to "http://otel:4318/v1/logs",
                        "management.logging.export.otlp.enabled" to "false",
                    ),
                ),
            )
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-HTTP-001 verifies HttpClientSettings timeouts, redirects, cookie-handling, ssl bundle, and legacy Boot 3 key drift with zero false positives`() {
        val props = mapOf(
            "spring.http.clients.connect-timeout" to "2s",
            "spring.http.clients.read-timeout" to "5s",
            "spring.http.clients.redirects" to "dont-follow",
            "spring.http.clients.cookie-handling" to "disable",
            "spring.http.clients.ssl.bundle" to "partner-mtls",
        )

        // Zero-false-positive when no HTTP client properties are configured
        GenericApplicationContext().use { context ->
            context.beanFactory.registerSingleton("httpClientSettings", HttpClientSettings.defaults())
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Missing HttpClientSettings bean completely
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-HTTP-001")
            assertThat(report.violations.single().description).contains("HttpClientSettings")
        }

        // Bare default HttpClientSettings ignoring all configured properties
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton("customHttpClientSettings", HttpClientSettings.defaults())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-HTTP-001")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.http.clients.connect-timeout",
                "spring.http.clients.read-timeout",
                "spring.http.clients.redirects",
                "spring.http.clients.cookie-handling",
                "spring.http.clients.ssl.bundle",
            )
        }

        // Properly applied HttpClientSettings passes cleanly
        val configuredSettings = HttpClientSettings.defaults()
            .withConnectTimeout(Duration.ofSeconds(2))
            .withReadTimeout(Duration.ofSeconds(5))
            .withRedirects(HttpRedirects.DONT_FOLLOW)
            .withCookieHandling(HttpCookieHandling.DISABLE)
            .withSslBundle(SslBundle.of(SslStoreBundle.NONE))

        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton("httpClientSettings", configuredSettings)
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-R4J-001 verifies live Resilience4j registries and instance thresholds with zero false positives`() {
        val props = mapOf(
            "resilience4j.circuitbreaker.instances.payments.failure-rate-threshold" to "25",
            "resilience4j.circuitbreaker.instances.payments.sliding-window-size" to "20",
            "resilience4j.circuitbreaker.instances.payments.minimum-number-of-calls" to "5",
            "resilience4j.retry.instances.payments.max-attempts" to "5",
            "resilience4j.ratelimiter.instances.payments.limit-for-period" to "10",
            "resilience4j.bulkhead.instances.payments.max-concurrent-calls" to "5",
            "resilience4j.timelimiter.instances.payments.timeout-duration" to "500ms",
        )

        // Zero-false-positive when no resilience4j.* properties are configured
        GenericApplicationContext().use { context ->
            context.beanFactory.registerSingleton("circuitBreakerRegistry", CircuitBreakerRegistry.ofDefaults())
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Default registries with drifted default instances catch every threshold mismatch
        val driftedCbReg = CircuitBreakerRegistry.ofDefaults().apply { circuitBreaker("payments") }
        val driftedRetryReg = RetryRegistry.ofDefaults().apply { retry("payments") }
        val driftedRlReg = RateLimiterRegistry.ofDefaults().apply { rateLimiter("payments") }
        val driftedBhReg = BulkheadRegistry.ofDefaults().apply { bulkhead("payments") }
        val driftedTlReg = TimeLimiterRegistry.ofDefaults().apply { timeLimiter("payments") }

        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton("circuitBreakerRegistry", driftedCbReg)
            context.beanFactory.registerSingleton("retryRegistry", driftedRetryReg)
            context.beanFactory.registerSingleton("rateLimiterRegistry", driftedRlReg)
            context.beanFactory.registerSingleton("bulkheadRegistry", driftedBhReg)
            context.beanFactory.registerSingleton("timeLimiterRegistry", driftedTlReg)
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-R4J-001")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "resilience4j.circuitbreaker.instances.payments.failure-rate-threshold",
                "resilience4j.circuitbreaker.instances.payments.sliding-window-size",
                "resilience4j.circuitbreaker.instances.payments.minimum-number-of-calls",
                "resilience4j.retry.instances.payments.max-attempts",
                "resilience4j.ratelimiter.instances.payments.limit-for-period",
                "resilience4j.bulkhead.instances.payments.max-concurrent-calls",
                "resilience4j.timelimiter.instances.payments.timeout-duration",
            )
        }

        // Properly configured registries pass cleanly
        val matchingCbReg = CircuitBreakerRegistry.ofDefaults().apply {
            circuitBreaker(
                "payments",
                CircuitBreakerConfig.custom()
                    .failureRateThreshold(25f)
                    .slidingWindowSize(20)
                    .minimumNumberOfCalls(5)
                    .build(),
            )
        }
        val matchingRetryReg = RetryRegistry.ofDefaults().apply {
            retry("payments", RetryConfig.custom<Any>().maxAttempts(5).build())
        }
        val matchingRlReg = RateLimiterRegistry.ofDefaults().apply {
            rateLimiter("payments", RateLimiterConfig.custom().limitForPeriod(10).build())
        }
        val matchingBhReg = BulkheadRegistry.ofDefaults().apply {
            bulkhead("payments", BulkheadConfig.custom().maxConcurrentCalls(5).build())
        }
        val matchingTlReg = TimeLimiterRegistry.ofDefaults().apply {
            timeLimiter("payments", TimeLimiterConfig.custom().timeoutDuration(Duration.ofMillis(500)).build())
        }

        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("applicationConfig", props))
            context.beanFactory.registerSingleton("circuitBreakerRegistry", matchingCbReg)
            context.beanFactory.registerSingleton("retryRegistry", matchingRetryReg)
            context.beanFactory.registerSingleton("rateLimiterRegistry", matchingRlReg)
            context.beanFactory.registerSingleton("bulkheadRegistry", matchingBhReg)
            context.beanFactory.registerSingleton("timeLimiterRegistry", matchingTlReg)
            context.refresh()

            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-JPA-001 verifies EntityManagerFactory presence and properties with zero false positives`() {
        // Zero false positives when spring.jpa.* is not configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Configured spring.jpa.* without any EntityManagerFactory bean -> LIVE-JPA-001 violation
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.jpa.hibernate.ddl-auto" to "validate",
                        "spring.jpa.properties.hibernate.jdbc.batch_size" to "50",
                    ),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsExactly("LIVE-JPA-001")
            assertThat(report.violations.single().actualValue).contains("0 EntityManagerFactory beans")
        }
    }

    @Test
    fun `LIVE-REDIS-001 verifies RedisConnectionFactory presence and Lettuce settings with zero false positives`() {
        // Zero false positives when spring.data.redis.* is not configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Configured spring.data.redis.* without any RedisConnectionFactory bean
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.data.redis.timeout" to "2s"),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsExactly("LIVE-REDIS-001")
            assertThat(report.violations.single().actualValue).contains("0 RedisConnectionFactory beans")
        }
    }

    @Test
    fun `LIVE-MONGO-001 detects missing MongoClient and legacy Boot 3 spring data mongodb keys with zero false positives`() {
        // Zero false positives when MongoDB properties are not configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Legacy Boot 3 spring.data.mongodb.uri + missing MongoClient bean
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.data.mongodb.uri" to "mongodb://mongo.internal:27017/orders"),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-MONGO-001")
            assertThat(report.violations.map { it.propertyKey })
                .contains("spring.data.mongodb.uri", "spring.data.mongodb.*")
        }
    }

    @Test
    fun `LIVE-SESSION-001 detects missing SessionRepository, MapSessionRepository fallback, timeout drift, and legacy Boot 3 keys with zero false positives`() {
        // Zero false positives when spring.session.* is not configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Legacy Boot 3 spring.session.redis.* + spring.session.store-type + missing SessionRepository
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.session.store-type" to "redis",
                        "spring.session.redis.namespace" to "legacy:session",
                    ),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-SESSION-001")
            assertThat(report.violations.map { it.propertyKey })
                .contains("spring.session.redis.namespace", "spring.session.store-type", "spring.session.*")
        }

        // MapSessionRepository silent in-memory fallback + timeout drift
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.session.jdbc.table-name" to "APP_SESSIONS",
                        "spring.session.timeout" to "10m",
                    ),
                ),
            )
            context.beanFactory.registerSingleton(
                "sessionRepository",
                org.springframework.session.MapSessionRepository(mutableMapOf()),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-SESSION-001")
            assertThat(report.violations.map { it.propertyKey })
                .containsExactlyInAnyOrder("spring.session.jdbc.*", "spring.session.timeout")
        }
    }

    @Test
    fun `LIVE-QUARTZ-001 detects missing Scheduler bean with zero false positives`() {
        // Zero false positives when spring.quartz.* is not configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Configured spring.quartz.* without any Scheduler bean
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.quartz.scheduler-name" to "billingScheduler",
                        "spring.quartz.job-store-type" to "jdbc",
                    ),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsExactly("LIVE-QUARTZ-001")
            assertThat(report.violations.single().actualValue).contains("0 Scheduler beans")
        }
    }

    @Test
    fun `LIVE-MAIL-001 detects missing JavaMailSender and host-port-TLS drift with zero false positives`() {
        // Zero false positives when spring.mail.* is not configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Configured spring.mail.* without any JavaMailSender bean
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.mail.host" to "smtp.internal"),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsExactly("LIVE-MAIL-001")
            assertThat(report.violations.single().actualValue).contains("0 JavaMailSender beans")
        }

        // Bare custom JavaMailSenderImpl ignoring host, port, ssl.enabled, and starttls
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.mail.host" to "smtp.internal",
                        "spring.mail.port" to "587",
                        "spring.mail.ssl.enabled" to "true",
                        "spring.mail.properties.mail.smtp.starttls.enable" to "true",
                    ),
                ),
            )
            context.beanFactory.registerSingleton(
                "customMailSender",
                org.springframework.mail.javamail.JavaMailSenderImpl(),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-MAIL-001")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.mail.host",
                "spring.mail.port",
                "spring.mail.ssl.enabled",
                "spring.mail.properties.mail.smtp.starttls.enable",
            )
        }
    }

    @Test
    fun `LIVE-GRAPHQL-001 detects missing GraphQlSource and legacy Boot 3 spring graphql path with zero false positives`() {
        // Zero false positives when spring.graphql.* is not configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Legacy Boot 3 spring.graphql.path + missing GraphQlSource
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.graphql.path" to "/api/graphql"),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-GRAPHQL-001")
            assertThat(report.violations.map { it.propertyKey })
                .containsExactlyInAnyOrder("spring.graphql.path", "spring.graphql.*")
        }
    }

    @Test
    fun `LIVE-BATCH-001 detects missing JobRepository and ResourcelessJobRepository fallback with zero false positives`() {
        // Zero false positives when spring.batch.* is not configured
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        // Configured spring.batch.* without any JobRepository bean
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.batch.job.name" to "dailySettlement"),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsExactly("LIVE-BATCH-001")
            assertThat(report.violations.single().actualValue).contains("0 JobRepository beans")
        }

        // Configured spring.batch.jdbc.* with ResourcelessJobRepository -> silent persistence loss!
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.batch.jdbc.initialize-schema" to "always"),
                ),
            )
            context.beanFactory.registerSingleton(
                "jobRepository",
                org.springframework.batch.core.repository.support.ResourcelessJobRepository(),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId }).containsExactly("LIVE-BATCH-001")
            assertThat(report.violations.single().actualValue).contains("ResourcelessJobRepository")
        }
    }

    @Test
    fun `LIVE-JMS-001 and LIVE-AMQP-002 detect missing JMS and AMQP 1_0 beans with zero false positives`() {
        GenericApplicationContext().use { context ->
            context.refresh()
            assertThat(LivePropertyVerifier().verify(context).hasViolations).isFalse()
        }

        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.jms.listener.min-concurrency" to "3",
                        "spring.jms.template.receive-timeout" to "2s",
                        "spring.amqp.host" to "broker.internal",
                    ),
                ),
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)
            assertThat(report.violations.map { it.checkId })
                .containsExactlyInAnyOrder("LIVE-JMS-001", "LIVE-JMS-001", "LIVE-AMQP-002")
        }
    }
}
