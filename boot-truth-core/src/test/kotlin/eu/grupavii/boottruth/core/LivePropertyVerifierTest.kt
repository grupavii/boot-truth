package eu.grupavii.boottruth.core

import com.fasterxml.jackson.annotation.JsonInclude
import com.zaxxer.hikari.HikariDataSource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.context.support.GenericApplicationContext
import org.springframework.core.env.MapPropertySource
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.scheduling.config.FixedDelayTask
import org.springframework.scheduling.config.FixedRateTask
import org.springframework.scheduling.config.ScheduledTaskRegistrar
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
}
