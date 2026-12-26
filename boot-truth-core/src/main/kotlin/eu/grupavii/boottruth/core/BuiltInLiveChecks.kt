package eu.grupavii.boottruth.core

import com.fasterxml.jackson.annotation.JsonInclude
import com.zaxxer.hikari.HikariDataSource
import io.github.resilience4j.bulkhead.BulkheadRegistry
import io.github.resilience4j.bulkhead.ThreadPoolBulkheadRegistry
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import io.github.resilience4j.ratelimiter.RateLimiterRegistry
import io.github.resilience4j.retry.RetryRegistry
import io.github.resilience4j.timelimiter.TimeLimiterRegistry
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.composite.CompositeMeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter
import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporter
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter
import io.r2dbc.pool.ConnectionPool
import org.springframework.amqp.rabbit.config.AbstractRabbitListenerContainerFactory
import org.springframework.amqp.rabbit.listener.DirectMessageListenerContainer
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer
import org.springframework.beans.BeansException
import org.springframework.beans.DirectFieldAccessor
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport
import org.springframework.boot.autoconfigure.ssl.SslBundleProperties
import org.springframework.boot.autoconfigure.ssl.SslProperties
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.convert.DurationStyle
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.boot.info.SslInfo
import org.springframework.boot.ssl.SslBundle
import org.springframework.boot.ssl.SslBundles
import org.springframework.boot.ssl.SslOptions
import org.springframework.boot.web.server.AbstractConfigurableWebServerFactory
import org.springframework.cache.CacheManager
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.ResolvableType
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.EnumerablePropertySource
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.VirtualThreadTaskExecutor
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory
import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.scheduling.config.FixedDelayTask
import org.springframework.scheduling.config.ScheduledTaskHolder
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import org.springframework.util.ClassUtils
import org.springframework.util.StringUtils
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.StreamWriteFeature
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.PropertyNamingStrategies
import tools.jackson.databind.PropertyNamingStrategy
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.cfg.DateTimeFeature
import tools.jackson.databind.cfg.EnumFeature
import tools.jackson.databind.cfg.JsonNodeFeature
import tools.jackson.databind.json.JsonMapper
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executor
import javax.sql.DataSource

/**
 * Curated zero-bloat [LivePropertyCheck] catalog verifying that explicitly configured
 * properties actually took effect on live Spring Boot 4 beans.
 *
 * Every optional technology check guards class loading via [ClassUtils.isPresent] so
 * `boot-truth-core` never forces transitive dependencies onto services that don't use them.
 */
object BuiltInLiveChecks {

    val HIKARI_POOL_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-JDBC-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.datasource.hikari")) return emptyList()
            if (!ClassUtils.isPresent("com.zaxxer.hikari.HikariDataSource", context.classLoader)) return emptyList()
            return HikariLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val CACHE_NO_SILENT_FALLBACK: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-CACHE-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            val cacheType = resolveProperty(context.environment, configured, "spring.cache.type")?.trim()?.lowercase()
            val explicitNonSimpleType = cacheType != null && cacheType != "simple" && cacheType != "none"
            val hasProviderProps = hasAnyPrefix(configured, "spring.cache.caffeine", "spring.cache.redis")
            if (!hasProviderProps && !explicitNonSimpleType) return emptyList()
            if (!ClassUtils.isPresent("org.springframework.cache.CacheManager", context.classLoader)) return emptyList()
            return CacheLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val VIRTUAL_THREADS_EXECUTOR: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-VTHREADS-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            val enabled = resolveProperty(context.environment, configured, "spring.threads.virtual.enabled")
                ?.trim()
                ?.equals("true", ignoreCase = true) == true
            if (!enabled) return emptyList()

            val executorEntry = findPrimaryTaskExecutor(context) ?: return emptyList()
            val (beanName, executor) = executorEntry
            val violations = mutableListOf<LiveVerificationViolation>()

            if (executor !is SimpleAsyncTaskExecutor) {
                violations += LiveVerificationViolation(
                    checkId = id,
                    propertyKey = "spring.threads.virtual.enabled",
                    expectedValue = "SimpleAsyncTaskExecutor (Virtual Threads)",
                    actualValue = executor.javaClass.name,
                    beanName = beanName,
                    description = "spring.threads.virtual.enabled=true is configured, but live TaskExecutor '$beanName' is ${executor.javaClass.simpleName} instead of SimpleAsyncTaskExecutor.",
                    remediation = "Remove the custom Executor bean, mark auxiliary executors with @Bean(defaultCandidate = false), or configure SimpleAsyncTaskExecutor with setVirtualThreads(true).",
                    severity = severity,
                )
                return violations
            }

            val configuredLimit = resolveProperty(context.environment, configured, "spring.task.execution.simple.concurrency-limit")
                ?.trim()
                ?.toIntOrNull()
            if (configuredLimit != null && executor.concurrencyLimit != configuredLimit) {
                violations += LiveVerificationViolation(
                    checkId = id,
                    propertyKey = "spring.task.execution.simple.concurrency-limit",
                    expectedValue = configuredLimit.toString(),
                    actualValue = executor.concurrencyLimit.toString(),
                    beanName = beanName,
                    description = "Configured virtual thread concurrency limit ($configuredLimit) was not applied to live SimpleAsyncTaskExecutor '$beanName'.",
                    remediation = "Ensure SimpleAsyncTaskExecutorBuilder is used so spring.task.execution.simple.* properties are applied.",
                    severity = severity,
                )
            }
            return violations
        }
    }

    val TASK_POOL_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-TASK-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.task.execution.pool")) return emptyList()

            val expectedCore = resolveProperty(context.environment, configured, "spring.task.execution.pool.core-size")
                ?.trim()?.toIntOrNull()
            val expectedMax = resolveProperty(context.environment, configured, "spring.task.execution.pool.max-size")
                ?.trim()?.toIntOrNull()
            if (expectedCore == null && expectedMax == null) return emptyList()

            val executorEntry = findPrimaryTaskExecutor(context) ?: return emptyList()
            val (beanName, executor) = executorEntry
            val violations = mutableListOf<LiveVerificationViolation>()

            if (executor !is ThreadPoolTaskExecutor) {
                val propKey = if (expectedMax != null) "spring.task.execution.pool.max-size" else "spring.task.execution.pool.core-size"
                violations += LiveVerificationViolation(
                    checkId = id,
                    propertyKey = propKey,
                    expectedValue = "ThreadPoolTaskExecutor (pool-configured)",
                    actualValue = executor.javaClass.name,
                    beanName = beanName,
                    description = "spring.task.execution.pool.* is configured, but live TaskExecutor '$beanName' is ${executor.javaClass.simpleName} (pool sizing is silently ignored).",
                    remediation = "If spring.threads.virtual.enabled=true is active, migrate pool caps to spring.task.execution.simple.concurrency-limit; otherwise verify no custom Executor overrode ThreadPoolTaskExecutor.",
                    severity = severity,
                )
                return violations
            }

            if (expectedCore != null && executor.corePoolSize != expectedCore) {
                violations += LiveVerificationViolation(
                    checkId = id,
                    propertyKey = "spring.task.execution.pool.core-size",
                    expectedValue = expectedCore.toString(),
                    actualValue = executor.corePoolSize.toString(),
                    beanName = beanName,
                    description = "Live ThreadPoolTaskExecutor '$beanName' corePoolSize=${executor.corePoolSize} does not match configured spring.task.execution.pool.core-size=$expectedCore.",
                    remediation = "Use ThreadPoolTaskExecutorBuilder or Spring Boot auto-configuration so spring.task.execution.pool.* binds onto the live executor.",
                    severity = severity,
                )
            }
            if (expectedMax != null && executor.maxPoolSize != expectedMax) {
                violations += LiveVerificationViolation(
                    checkId = id,
                    propertyKey = "spring.task.execution.pool.max-size",
                    expectedValue = expectedMax.toString(),
                    actualValue = executor.maxPoolSize.toString(),
                    beanName = beanName,
                    description = "Live ThreadPoolTaskExecutor '$beanName' maxPoolSize=${executor.maxPoolSize} does not match configured spring.task.execution.pool.max-size=$expectedMax.",
                    remediation = "Use ThreadPoolTaskExecutorBuilder or Spring Boot auto-configuration so spring.task.execution.pool.* binds onto the live executor.",
                    severity = severity,
                )
            }
            return violations
        }
    }

    val KAFKA_LISTENER_VIRTUAL_THREADS: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-KAFKA-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            val expectedConcurrency = resolveProperty(
                context.environment,
                configured,
                "spring.kafka.listener.concurrency",
            )?.trim()?.toIntOrNull()
            val virtualEnabled = resolveProperty(context.environment, configured, "spring.threads.virtual.enabled")
                ?.trim()?.equals("true", ignoreCase = true) == true
            val checkVirtualThreads = virtualEnabled && hasAnyPrefix(configured, "spring.kafka.listener")
            if (expectedConcurrency == null && !checkVirtualThreads) return emptyList()
            if (!ClassUtils.isPresent("org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory", context.classLoader)) {
                return emptyList()
            }
            return KafkaLiveCheckHelper.verify(id, severity, context, expectedConcurrency, checkVirtualThreads)
        }
    }

    val AMQP_RABBIT_LISTENER_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-AMQP-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            val expectedSimpleConcurrency = resolveProperty(
                context.environment,
                configured,
                "spring.rabbitmq.listener.simple.concurrency",
            )?.trim()?.toIntOrNull()
            val expectedSimpleMaxConcurrency = resolveProperty(
                context.environment,
                configured,
                "spring.rabbitmq.listener.simple.max-concurrency",
            )?.trim()?.toIntOrNull()
            val expectedSimplePrefetch = resolveProperty(
                context.environment,
                configured,
                "spring.rabbitmq.listener.simple.prefetch",
            )?.trim()?.toIntOrNull()
            val expectedDirectConsumersPerQueue = resolveProperty(
                context.environment,
                configured,
                "spring.rabbitmq.listener.direct.consumers-per-queue",
            )?.trim()?.toIntOrNull()
            val expectedDirectPrefetch = resolveProperty(
                context.environment,
                configured,
                "spring.rabbitmq.listener.direct.prefetch",
            )?.trim()?.toIntOrNull()
            val virtualEnabled = resolveProperty(context.environment, configured, "spring.threads.virtual.enabled")
                ?.trim()?.equals("true", ignoreCase = true) == true
            val checkVirtualThreads = virtualEnabled && hasAnyPrefix(configured, "spring.rabbitmq.listener")

            if (expectedSimpleConcurrency == null &&
                expectedSimpleMaxConcurrency == null &&
                expectedSimplePrefetch == null &&
                expectedDirectConsumersPerQueue == null &&
                expectedDirectPrefetch == null &&
                !checkVirtualThreads
            ) {
                return emptyList()
            }
            if (!ClassUtils.isPresent(
                    "org.springframework.amqp.rabbit.config.AbstractRabbitListenerContainerFactory",
                    context.classLoader,
                )
            ) {
                return emptyList()
            }

            return AmqpLiveCheckHelper.verify(
                checkId = id,
                severity = severity,
                context = context,
                expectedSimpleConcurrency = expectedSimpleConcurrency,
                expectedSimpleMaxConcurrency = expectedSimpleMaxConcurrency,
                expectedSimplePrefetch = expectedSimplePrefetch,
                expectedDirectConsumersPerQueue = expectedDirectConsumersPerQueue,
                expectedDirectPrefetch = expectedDirectPrefetch,
                checkVirtualThreads = checkVirtualThreads,
            )
        }
    }

    val RSOCKET_FRAGMENT_SIZE_CUSTOMIZER: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-RSOCKET-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            val configuredFragmentSize = resolveProperty(
                context.environment,
                configured,
                "spring.rsocket.server.fragment-size",
            )?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()

            if (!ClassUtils.isPresent("org.springframework.boot.rsocket.server.RSocketServerCustomizer", context.classLoader)) {
                return emptyList()
            }

            // When an embedded RSocketServerFactory bean is active (spring.rsocket.server.port is set),
            // EmbeddedServerConfiguration applies spring.rsocket.server.fragment-size directly.
            if (countBeansOfClass(context, "org.springframework.boot.rsocket.server.RSocketServerFactory") > 0) {
                return emptyList()
            }

            if (countBeansOfClass(context, "org.springframework.boot.rsocket.server.RSocketServerCustomizer") > 0) {
                return emptyList()
            }

            return listOf(
                LiveVerificationViolation(
                    checkId = id,
                    propertyKey = "spring.rsocket.server.fragment-size",
                    expectedValue = ">= 1 RSocketServerCustomizer bean (or embedded RSocketServerFactory)",
                    actualValue = "0 RSocketServerCustomizer beans (default 16 MB RSocket frame ceiling active)",
                    beanName = null,
                    description = "spring.rsocket.server.fragment-size=$configuredFragmentSize is configured without an embedded RSocketServerFactory (e.g. WebFlux WebSocket transport), and zero RSocketServerCustomizer beans exist in the live ApplicationContext.",
                    remediation = "Register a programmatic @Bean RSocketServerCustomizer calling server.fragment(bytes) for WebFlux WebSocket transport, or configure spring.rsocket.server.port for an embedded RSocket server.",
                    severity = severity,
                ),
            )
        }
    }

    val SECURITY_FILTER_CHAIN: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-SEC-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.security")) return emptyList()

            val hasServletSecurityClass = ClassUtils.isPresent(
                "org.springframework.security.web.SecurityFilterChain",
                context.classLoader,
            )
            val hasReactiveSecurityClass = ClassUtils.isPresent(
                "org.springframework.security.web.server.SecurityWebFilterChain",
                context.classLoader,
            )
            if (!hasServletSecurityClass && !hasReactiveSecurityClass) return emptyList()

            val servletChains = countBeansOfClass(context, "org.springframework.security.web.SecurityFilterChain")
            val reactiveChains = countBeansOfClass(context, "org.springframework.security.web.server.SecurityWebFilterChain")
            if (servletChains + reactiveChains > 0) return emptyList()

            return listOf(
                LiveVerificationViolation(
                    checkId = id,
                    propertyKey = "spring.security.*",
                    expectedValue = ">= 1 SecurityFilterChain or SecurityWebFilterChain bean",
                    actualValue = "0 security filter chain beans",
                    beanName = null,
                    description = "spring.security.* properties are configured, but zero SecurityFilterChain/SecurityWebFilterChain beans exist in the live ApplicationContext.",
                    remediation = "Verify Servlet vs. Reactive security starter alignment and @ConditionalOnWebApplication annotations.",
                    severity = severity,
                ),
            )
        }
    }

    val R2DBC_CONNECTION_POOL: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-R2DBC-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.r2dbc.pool")) return emptyList()
            val poolDisabled = resolveProperty(context.environment, configured, "spring.r2dbc.pool.enabled")
                ?.trim()?.equals("false", ignoreCase = true) == true
            if (poolDisabled) return emptyList()
            if (!ClassUtils.isPresent("io.r2dbc.spi.ConnectionFactory", context.classLoader)) return emptyList()

            val cfClass = ClassUtils.forName("io.r2dbc.spi.ConnectionFactory", context.classLoader)
            val cfBeans = context.getBeansOfType(cfClass)
            if (cfBeans.isEmpty()) return emptyList()

            if (!ClassUtils.isPresent("io.r2dbc.pool.ConnectionPool", context.classLoader)) {
                val (beanName, cf) = cfBeans.entries.first()
                return listOf(
                    LiveVerificationViolation(
                        checkId = id,
                        propertyKey = "spring.r2dbc.pool.*",
                        expectedValue = "io.r2dbc.pool.ConnectionPool",
                        actualValue = cf.javaClass.name,
                        beanName = beanName,
                        description = "spring.r2dbc.pool.* is configured, but io.r2dbc:r2dbc-pool is absent from the classpath and live ConnectionFactory '$beanName' is unpooled.",
                        remediation = "Add io.r2dbc:r2dbc-pool to the classpath so R2dbcAutoConfiguration wraps the ConnectionFactory in a ConnectionPool.",
                        severity = severity,
                    ),
                )
            }
            return R2dbcLiveCheckHelper.verify(id, severity, cfBeans)
        }
    }

    val OBSERVABILITY_METRICS_EXPORT: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-OBS-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            val otlpConfigured = hasAnyPrefix(configured, "management.otlp.metrics.export") &&
                resolveProperty(context.environment, configured, "management.otlp.metrics.export.enabled")
                    ?.trim()?.equals("false", ignoreCase = true) != true
            val prometheusConfigured = hasAnyPrefix(configured, "management.prometheus.metrics.export") &&
                resolveProperty(context.environment, configured, "management.prometheus.metrics.export.enabled")
                    ?.trim()?.equals("false", ignoreCase = true) != true
            if (!otlpConfigured && !prometheusConfigured) return emptyList()
            if (!ClassUtils.isPresent("io.micrometer.core.instrument.MeterRegistry", context.classLoader)) return emptyList()

            return MetricsLiveCheckHelper.verify(id, severity, context, otlpConfigured, prometheusConfigured)
        }
    }

    val TASK_SCHEDULING_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-SCHED-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            val expectedPoolSize = resolveProperty(context.environment, configured, "spring.task.scheduling.pool.size")
                ?.trim()?.toIntOrNull()
            val expectedSimpleLimit = resolveProperty(
                context.environment,
                configured,
                "spring.task.scheduling.simple.concurrency-limit",
            )?.trim()?.toIntOrNull()
            if (expectedPoolSize == null && expectedSimpleLimit == null) return emptyList()

            val schedulerEntry = findPrimaryTaskScheduler(context) ?: return emptyList()
            val (beanName, scheduler) = schedulerEntry
            val violations = mutableListOf<LiveVerificationViolation>()

            if (expectedPoolSize != null) {
                if (scheduler !is ThreadPoolTaskScheduler) {
                    violations += LiveVerificationViolation(
                        checkId = id,
                        propertyKey = "spring.task.scheduling.pool.size",
                        expectedValue = "ThreadPoolTaskScheduler (poolSize=$expectedPoolSize)",
                        actualValue = scheduler.javaClass.name,
                        beanName = beanName,
                        description = "spring.task.scheduling.pool.size=$expectedPoolSize is configured, but live TaskScheduler '$beanName' is ${scheduler.javaClass.simpleName} (pool sizing is silently ignored).",
                        remediation = "If spring.threads.virtual.enabled=true is active, migrate cron/fixedRate bounds to spring.task.scheduling.simple.concurrency-limit (note: fixedDelay tasks still serialize on 1 thread in SimpleAsyncTaskScheduler) or register an explicit ThreadPoolTaskScheduler.",
                        severity = severity,
                    )
                } else {
                    val actualPoolSize = configuredSchedulingPoolSize(scheduler)
                    if (actualPoolSize != expectedPoolSize) {
                        violations += LiveVerificationViolation(
                            checkId = id,
                            propertyKey = "spring.task.scheduling.pool.size",
                            expectedValue = expectedPoolSize.toString(),
                            actualValue = actualPoolSize.toString(),
                            beanName = beanName,
                            description = "Live ThreadPoolTaskScheduler '$beanName' poolSize=$actualPoolSize does not match configured spring.task.scheduling.pool.size=$expectedPoolSize.",
                            remediation = "Use ThreadPoolTaskSchedulerBuilder or Spring Boot auto-configuration so spring.task.scheduling.pool.size binds onto the live scheduler.",
                            severity = severity,
                        )
                    }
                }
            }

            if (expectedSimpleLimit != null) {
                if (scheduler !is SimpleAsyncTaskScheduler) {
                    violations += LiveVerificationViolation(
                        checkId = id,
                        propertyKey = "spring.task.scheduling.simple.concurrency-limit",
                        expectedValue = "SimpleAsyncTaskScheduler (concurrencyLimit=$expectedSimpleLimit)",
                        actualValue = scheduler.javaClass.name,
                        beanName = beanName,
                        description = "spring.task.scheduling.simple.concurrency-limit=$expectedSimpleLimit is configured, but live TaskScheduler '$beanName' is ${scheduler.javaClass.simpleName} (simple concurrency limit is silently ignored).",
                        remediation = "Enable spring.threads.virtual.enabled=true so SimpleAsyncTaskScheduler is active, or configure spring.task.scheduling.pool.size for ThreadPoolTaskScheduler.",
                        severity = severity,
                    )
                } else if (scheduler.concurrencyLimit != expectedSimpleLimit) {
                    violations += LiveVerificationViolation(
                        checkId = id,
                        propertyKey = "spring.task.scheduling.simple.concurrency-limit",
                        expectedValue = expectedSimpleLimit.toString(),
                        actualValue = scheduler.concurrencyLimit.toString(),
                        beanName = beanName,
                        description = "Configured scheduling concurrency limit ($expectedSimpleLimit) was not applied to live SimpleAsyncTaskScheduler '$beanName'.",
                        remediation = "Ensure SimpleAsyncTaskSchedulerBuilder is used so spring.task.scheduling.simple.* properties are applied.",
                        severity = severity,
                    )
                }
            }

            return violations
        }
    }

    val VIRTUAL_THREADS_FIXED_DELAY_SCHEDULING: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-SCHED-002"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val schedulerEntry = findPrimaryTaskScheduler(context) ?: return emptyList()
            val (beanName, scheduler) = schedulerEntry
            if (scheduler !is SimpleAsyncTaskScheduler) return emptyList()

            val fixedDelayTasks = context.getBeansOfType(ScheduledTaskHolder::class.java)
                .values
                .flatMap { it.scheduledTasks }
                .map { it.task }
                .filterIsInstance<FixedDelayTask>()
            if (fixedDelayTasks.size < 2) return emptyList()

            val configured = configuredKeys(context.environment)
            val configuredSimpleLimit = resolveProperty(
                context.environment,
                configured,
                "spring.task.scheduling.simple.concurrency-limit",
            )?.trim()?.toIntOrNull()
            // If the user explicitly capped scheduling concurrency to 1, single-threaded fixedDelay matches intent.
            if (configuredSimpleLimit == 1) return emptyList()

            val configuredPoolSize = resolveProperty(
                context.environment,
                configured,
                "spring.task.scheduling.pool.size",
            )?.trim()?.toIntOrNull()

            val propertyKey = when {
                configuredSimpleLimit != null -> "spring.task.scheduling.simple.concurrency-limit"
                configuredPoolSize != null -> "spring.task.scheduling.pool.size"
                else -> "spring.threads.virtual.enabled"
            }

            return listOf(
                LiveVerificationViolation(
                    checkId = id,
                    propertyKey = propertyKey,
                    expectedValue = "Concurrent execution across ${fixedDelayTasks.size} @Scheduled(fixedDelay=...) tasks (configured concurrencyLimit=${configuredSimpleLimit ?: scheduler.concurrencyLimit})",
                    actualValue = "de-facto concurrency=1 (single fixedDelayExecutor thread in SimpleAsyncTaskScheduler)",
                    beanName = beanName,
                    description = "Live TaskScheduler '$beanName' is SimpleAsyncTaskScheduler with ${fixedDelayTasks.size} @Scheduled(fixedDelay=...) tasks registered. SimpleAsyncTaskScheduler runs all fixedDelay tasks inline on a single scheduler thread (de-facto concurrency=1), bypassing spring.task.scheduling.simple.concurrency-limit (spring-framework#31900).",
                    remediation = "Convert fixedDelay tasks to fixedRate or cron triggers (which dispatch onto per-task virtual threads), configure an explicit ThreadPoolTaskScheduler with poolSize >= ${fixedDelayTasks.size}, or disable LIVE-SCHED-002 if serialized fixedDelay execution is intentional.",
                    severity = severity,
                ),
            )
        }
    }

    val JACKSON_MAPPER_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-JACKSON-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.jackson")) return emptyList()
            if (!ClassUtils.isPresent("tools.jackson.databind.json.JsonMapper", context.classLoader)) return emptyList()
            return JacksonLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val OAUTH2_RESOURCE_SERVER_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-OAUTH2-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.security.oauth2.resourceserver")) return emptyList()
            val cl = context.classLoader
            val hasOAuth2RsApi =
                ClassUtils.isPresent("org.springframework.security.oauth2.jwt.JwtDecoder", cl) ||
                    ClassUtils.isPresent("org.springframework.security.oauth2.jwt.ReactiveJwtDecoder", cl) ||
                    ClassUtils.isPresent(
                        "org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector",
                        cl,
                    ) ||
                    ClassUtils.isPresent(
                        "org.springframework.security.oauth2.server.resource.introspection.ReactiveOpaqueTokenIntrospector",
                        cl,
                    )
            if (!hasOAuth2RsApi) return emptyList()
            return OAuth2ResourceServerLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val OAUTH2_CLIENT_REGISTRATIONS: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-OAUTH2-002"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.security.oauth2.client")) return emptyList()
            if (!ClassUtils.isPresent(
                    "org.springframework.security.oauth2.client.registration.ClientRegistration",
                    context.classLoader,
                )
            ) {
                return emptyList()
            }
            return OAuth2ClientLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val SSL_BUNDLES_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-SSL-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(
                context.environment,
                watchedPrefixes = listOf("server.ssl"),
            )
            if (!hasAnyPrefix(configured, "spring.ssl.bundle", "server.ssl.bundle", "server.ssl.server-name-bundles")) {
                return emptyList()
            }
            if (!ClassUtils.isPresent("org.springframework.boot.ssl.SslBundles", context.classLoader)) {
                return emptyList()
            }
            return SslBundlesLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val OBSERVABILITY_OTLP_TRACING_EXPORT: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-OBS-002"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "management.otlp.tracing", "management.opentelemetry.tracing.export.otlp")) {
                return emptyList()
            }
            if (isAnyDisabled(
                    context.environment,
                    configured,
                    "management.opentelemetry.enabled",
                    "management.tracing.enabled",
                    "management.tracing.export.enabled",
                    "management.tracing.export.otlp.enabled",
                    "management.otlp.tracing.export.enabled",
                )
            ) {
                return emptyList()
            }
            if (!ClassUtils.isPresent(
                    "io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter",
                    context.classLoader,
                )
            ) {
                return emptyList()
            }
            return OtlpTracingLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val OBSERVABILITY_OTLP_LOGGING_EXPORT: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-OBS-003"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "management.otlp.logging", "management.opentelemetry.logging.export.otlp")) {
                return emptyList()
            }
            if (isAnyDisabled(
                    context.environment,
                    configured,
                    "management.opentelemetry.enabled",
                    "management.logging.export.enabled",
                    "management.logging.export.otlp.enabled",
                    "management.otlp.logging.export.enabled",
                )
            ) {
                return emptyList()
            }
            if (!ClassUtils.isPresent(
                    "io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter",
                    context.classLoader,
                )
            ) {
                return emptyList()
            }
            return OtlpLoggingLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val HTTP_CLIENT_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-HTTP-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.http.clients", "spring.http.client", "spring.http.reactiveclient")) {
                return emptyList()
            }
            if (!ClassUtils.isPresent(
                    "org.springframework.boot.http.client.HttpClientSettings",
                    context.classLoader,
                )
            ) {
                return emptyList()
            }
            return HttpClientLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val RESILIENCE4J_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-R4J-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(
                context.environment,
                watchedPrefixes = listOf("resilience4j"),
            )
            if (!hasAnyPrefix(
                    configured,
                    "resilience4j.circuitbreaker",
                    "resilience4j.retry",
                    "resilience4j.ratelimiter",
                    "resilience4j.bulkhead",
                    "resilience4j.timelimiter",
                )
            ) {
                return emptyList()
            }
            return Resilience4jLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val JPA_HIBERNATE_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-JPA-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.jpa")) {
                return emptyList()
            }
            if (!ClassUtils.isPresent("jakarta.persistence.EntityManagerFactory", context.classLoader)) {
                return emptyList()
            }
            return JpaHibernateLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    /**
     * Optional production warning check (not enabled in [defaults]) that flags Servlet JPA
     * applications leaving `spring.jpa.open-in-view` unset (default `true`, holding JDBC
     * connections open across HTTP rendering/JSON serialization).
     *
     * Register as a `@Bean LivePropertyCheck` or pass to `BootTruthAssertions.withCustomLiveChecks(...)`
     * to enforce explicit OSIV configuration across services.
     */
    val JPA_OPEN_IN_VIEW_WARNING: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-JPA-002"
        override val severity: RuleSeverity = RuleSeverity.WARN

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!ClassUtils.isPresent("jakarta.persistence.EntityManagerFactory", context.classLoader)) {
                return emptyList()
            }
            return JpaHibernateLiveCheckHelper.verifyOpenInViewDefaultWarning(id, severity, context, configured)
        }
    }

    val DATA_REDIS_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-REDIS-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.data.redis")) {
                return emptyList()
            }
            if (!ClassUtils.isPresent("org.springframework.data.redis.connection.RedisConnectionFactory", context.classLoader)) {
                return emptyList()
            }
            return DataRedisLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val DATA_MONGODB_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-MONGO-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.mongodb", "spring.data.mongodb")) {
                return emptyList()
            }
            val cl = context.classLoader
            val hasDriver = ClassUtils.isPresent("com.mongodb.client.MongoClient", cl) ||
                ClassUtils.isPresent("com.mongodb.reactivestreams.client.MongoClient", cl)
            if (!hasDriver) {
                return emptyList()
            }
            return DataMongoLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val SPRING_SESSION_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-SESSION-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.session")) {
                return emptyList()
            }
            val storeType = resolveProperty(context.environment, configured, "spring.session.store-type")
                ?.trim()?.lowercase()
            if (storeType == "none") {
                return emptyList()
            }
            val cl = context.classLoader
            val hasSessionApi = ClassUtils.isPresent("org.springframework.session.SessionRepository", cl) ||
                ClassUtils.isPresent("org.springframework.session.ReactiveSessionRepository", cl)
            if (!hasSessionApi) {
                return emptyList()
            }
            return SessionLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val QUARTZ_SCHEDULER_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-QUARTZ-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.quartz")) {
                return emptyList()
            }
            if (!ClassUtils.isPresent("org.quartz.Scheduler", context.classLoader)) {
                return emptyList()
            }
            return QuartzLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val MAIL_SENDER_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-MAIL-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.mail")) {
                return emptyList()
            }
            if (!ClassUtils.isPresent("org.springframework.mail.javamail.JavaMailSender", context.classLoader)) {
                return emptyList()
            }
            return MailLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val GRAPHQL_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-GRAPHQL-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.graphql")) {
                return emptyList()
            }
            if (!ClassUtils.isPresent("org.springframework.graphql.execution.GraphQlSource", context.classLoader)) {
                return emptyList()
            }
            return GraphQlLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val BATCH_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-BATCH-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.batch")) {
                return emptyList()
            }
            if (!ClassUtils.isPresent("org.springframework.batch.core.repository.JobRepository", context.classLoader)) {
                return emptyList()
            }
            return BatchLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val JMS_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-JMS-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.jms")) {
                return emptyList()
            }
            if (!ClassUtils.isPresent("org.springframework.jms.core.JmsTemplate", context.classLoader)) {
                return emptyList()
            }
            return JmsLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    val AMQP_10_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-AMQP-002"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.amqp")) {
                return emptyList()
            }
            if (!ClassUtils.isPresent("org.springframework.amqp.client.AmqpConnectionFactory", context.classLoader)) {
                return emptyList()
            }
            return Amqp10LiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    @JvmStatic
    fun defaults(): List<LivePropertyCheck> = listOf(
        HIKARI_POOL_CONFIG,
        CACHE_NO_SILENT_FALLBACK,
        VIRTUAL_THREADS_EXECUTOR,
        TASK_POOL_CONFIG,
        TASK_SCHEDULING_CONFIG,
        VIRTUAL_THREADS_FIXED_DELAY_SCHEDULING,
        KAFKA_LISTENER_VIRTUAL_THREADS,
        AMQP_RABBIT_LISTENER_CONFIG,
        RSOCKET_FRAGMENT_SIZE_CUSTOMIZER,
        SECURITY_FILTER_CHAIN,
        R2DBC_CONNECTION_POOL,
        OBSERVABILITY_METRICS_EXPORT,
        OBSERVABILITY_OTLP_TRACING_EXPORT,
        OBSERVABILITY_OTLP_LOGGING_EXPORT,
        JACKSON_MAPPER_CONFIG,
        OAUTH2_RESOURCE_SERVER_CONFIG,
        OAUTH2_CLIENT_REGISTRATIONS,
        SSL_BUNDLES_CONFIG,
        HTTP_CLIENT_CONFIG,
        RESILIENCE4J_CONFIG,
        JPA_HIBERNATE_CONFIG,
        DATA_REDIS_CONFIG,
        DATA_MONGODB_CONFIG,
        SPRING_SESSION_CONFIG,
        QUARTZ_SCHEDULER_CONFIG,
        MAIL_SENDER_CONFIG,
        GRAPHQL_CONFIG,
        BATCH_CONFIG,
        JMS_CONFIG,
        AMQP_10_CONFIG,
    )

    internal fun configuredKeys(
        environment: ConfigurableEnvironment,
        watchedPrefixes: Collection<String> = emptyList(),
    ): Set<String> {
        val normalizedExtraPrefixes = watchedPrefixes.map(OrphanedPropertyGuard::normalizeKey)
        val keys = linkedSetOf<String>()
        for (source in environment.propertySources) {
            if (source is EnumerablePropertySource<*>) {
                val sourceName = source.name
                val isSystemNoise = sourceName == "systemProperties" || sourceName == "systemEnvironment"
                for (name in source.propertyNames) {
                    val normalized = OrphanedPropertyGuard.normalizeKey(name)
                    if (isSystemNoise &&
                        !normalized.startsWith("spring.") &&
                        !normalized.startsWith("management.") &&
                        normalizedExtraPrefixes.none { prefix -> normalized == prefix || normalized.startsWith("$prefix.") }
                    ) {
                        continue
                    }
                    keys += name
                }
            }
        }
        return keys
    }

    internal fun hasAnyPrefix(configuredKeys: Set<String>, vararg prefixes: String): Boolean {
        val normalizedPrefixes = prefixes.map(OrphanedPropertyGuard::normalizeKey)
        return configuredKeys.any { raw ->
            val normalized = OrphanedPropertyGuard.normalizeKey(raw)
            normalizedPrefixes.any { prefix -> normalized == prefix || normalized.startsWith("$prefix.") }
        }
    }

    internal fun resolveProperty(
        environment: ConfigurableEnvironment,
        configuredKeys: Set<String>,
        canonicalKey: String,
    ): String? {
        val normalizedTarget = OrphanedPropertyGuard.normalizeKey(canonicalKey)
        val matchingRawKey = configuredKeys.firstOrNull { OrphanedPropertyGuard.normalizeKey(it) == normalizedTarget }
            ?: return null
        return environment.getProperty(canonicalKey) ?: environment.getProperty(matchingRawKey)
    }

    internal fun isAnyDisabled(
        environment: ConfigurableEnvironment,
        configuredKeys: Set<String>,
        vararg flagKeys: String,
    ): Boolean = flagKeys.any { key ->
        resolveProperty(environment, configuredKeys, key)
            ?.trim()?.equals("false", ignoreCase = true) == true
    }

    internal fun parseDurationMillis(rawValue: String): Long? {
        val trimmed = rawValue.trim()
        trimmed.toLongOrNull()?.let { return it }
        return try {
            DurationStyle.detectAndParse(trimmed).toMillis()
        } catch (_: Exception) {
            try {
                Duration.parse(trimmed).toMillis()
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun findPrimaryTaskExecutor(context: ConfigurableApplicationContext): Pair<String, TaskExecutor>? {
        if (context.containsBean("applicationTaskExecutor")) {
            val bean = context.getBean("applicationTaskExecutor")
            if (bean is TaskExecutor) {
                return "applicationTaskExecutor" to bean
            }
        }
        val executors = context.getBeansOfType(TaskExecutor::class.java)
        if (executors.size == 1) {
            val entry = executors.entries.single()
            return entry.key to entry.value
        }
        return null
    }

    private fun findPrimaryTaskScheduler(context: ConfigurableApplicationContext): Pair<String, TaskScheduler>? {
        if (context.containsBean("taskScheduler")) {
            val bean = context.getBean("taskScheduler")
            if (bean is TaskScheduler) {
                return "taskScheduler" to bean
            }
        }
        val schedulers = context.getBeansOfType(TaskScheduler::class.java)
        if (schedulers.size == 1) {
            val entry = schedulers.entries.single()
            return entry.key to entry.value
        }
        if (schedulers.size > 1) {
            val primary = try {
                context.getBean(TaskScheduler::class.java)
            } catch (_: BeansException) {
                null
            }
            if (primary != null) {
                val matchedName = schedulers.entries.firstOrNull { it.value === primary }?.key ?: "taskScheduler"
                return matchedName to primary
            }
        }
        return null
    }

    private fun configuredSchedulingPoolSize(scheduler: ThreadPoolTaskScheduler): Int =
        try {
            scheduler.scheduledThreadPoolExecutor.corePoolSize
        } catch (_: IllegalStateException) {
            scheduler.poolSize
        }

    internal fun isVirtualThreadExecutor(executor: Executor?): Boolean = when (executor) {
        null -> false
        is VirtualThreadTaskExecutor -> true
        is SimpleAsyncTaskExecutor -> {
            val hasDelegate = runCatching {
                DirectFieldAccessor(executor).getPropertyValue("virtualThreadDelegate") != null
            }.getOrDefault(false)
            val hasVirtualFactory = executor.threadFactory?.newThread { }?.isVirtual == true
            hasDelegate || hasVirtualFactory
        }
        else -> false
    }

    private fun countBeansOfClass(context: ConfigurableApplicationContext, className: String): Int =
        try {
            val clazz = ClassUtils.forName(className, context.classLoader)
            context.getBeanNamesForType(clazz).size
        } catch (_: Throwable) {
            0
        }
}

private object HikariLiveCheckHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val dsNames = context.getBeanNamesForType(DataSource::class.java)
        if (dsNames.isEmpty()) return emptyList()

        val primaryDs = try {
            context.getBean(DataSource::class.java)
        } catch (_: BeansException) {
            return emptyList()
        }
        val primaryBeanName = dsNames.firstOrNull { name ->
            try {
                context.getBean(name) === primaryDs
            } catch (_: BeansException) {
                false
            }
        } ?: "dataSource"

        if (primaryDs !is HikariDataSource) {
            return listOf(
                LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.datasource.hikari.*",
                    expectedValue = HikariDataSource::class.java.name,
                    actualValue = primaryDs.javaClass.name,
                    beanName = primaryBeanName,
                    description = "spring.datasource.hikari.* properties are configured, but primary DataSource '$primaryBeanName' is ${primaryDs.javaClass.simpleName} instead of HikariDataSource.",
                    remediation = "Verify your primary DataSource bean is HikariDataSource or mark auxiliary DataSource beans with @Bean(defaultCandidate = false).",
                    severity = severity,
                ),
            )
        }

        val violations = mutableListOf<LiveVerificationViolation>()
        val expectedMaxPool = BuiltInLiveChecks.resolveProperty(
            context.environment,
            configured,
            "spring.datasource.hikari.maximum-pool-size",
        )?.trim()?.toIntOrNull()
        if (expectedMaxPool != null && primaryDs.maximumPoolSize != expectedMaxPool) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.datasource.hikari.maximum-pool-size",
                expectedValue = expectedMaxPool.toString(),
                actualValue = primaryDs.maximumPoolSize.toString(),
                beanName = primaryBeanName,
                description = "Live HikariDataSource '$primaryBeanName' maximumPoolSize=${primaryDs.maximumPoolSize} does not match configured spring.datasource.hikari.maximum-pool-size=$expectedMaxPool.",
                remediation = "Mark auxiliary DataSource beans with @Bean(defaultCandidate = false) or bind @ConfigurationProperties(\"spring.datasource.hikari\") onto your custom HikariDataSource.",
                severity = severity,
            )
        }

        val expectedMinIdle = BuiltInLiveChecks.resolveProperty(
            context.environment,
            configured,
            "spring.datasource.hikari.minimum-idle",
        )?.trim()?.toIntOrNull()
        if (expectedMinIdle != null && primaryDs.minimumIdle != expectedMinIdle) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.datasource.hikari.minimum-idle",
                expectedValue = expectedMinIdle.toString(),
                actualValue = primaryDs.minimumIdle.toString(),
                beanName = primaryBeanName,
                description = "Live HikariDataSource '$primaryBeanName' minimumIdle=${primaryDs.minimumIdle} does not match configured spring.datasource.hikari.minimum-idle=$expectedMinIdle.",
                remediation = "Mark auxiliary DataSource beans with @Bean(defaultCandidate = false) or bind @ConfigurationProperties(\"spring.datasource.hikari\") onto your custom HikariDataSource.",
                severity = severity,
            )
        }

        val expectedConnTimeout = BuiltInLiveChecks.resolveProperty(
            context.environment,
            configured,
            "spring.datasource.hikari.connection-timeout",
        )?.let(BuiltInLiveChecks::parseDurationMillis)
        if (expectedConnTimeout != null && primaryDs.connectionTimeout != expectedConnTimeout) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.datasource.hikari.connection-timeout",
                expectedValue = "${expectedConnTimeout}ms",
                actualValue = "${primaryDs.connectionTimeout}ms",
                beanName = primaryBeanName,
                description = "Live HikariDataSource '$primaryBeanName' connectionTimeout=${primaryDs.connectionTimeout}ms does not match configured spring.datasource.hikari.connection-timeout=${expectedConnTimeout}ms.",
                remediation = "Mark auxiliary DataSource beans with @Bean(defaultCandidate = false) or bind @ConfigurationProperties(\"spring.datasource.hikari\") onto your custom HikariDataSource.",
                severity = severity,
            )
        }

        return violations
    }
}

private object CacheLiveCheckHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val managers = context.getBeansOfType(CacheManager::class.java)
        if (managers.isEmpty()) return emptyList()

        val fallback = managers.filterValues { it is ConcurrentMapCacheManager }
        if (fallback.isEmpty()) return emptyList()

        val configuredKey = configured.firstOrNull {
            val norm = OrphanedPropertyGuard.normalizeKey(it)
            norm.startsWith("spring.cache.caffeine") || norm.startsWith("spring.cache.redis") || norm == "spring.cache.type"
        } ?: "spring.cache.*"

        return fallback.keys.map { beanName ->
            LiveVerificationViolation(
                checkId = checkId,
                propertyKey = configuredKey,
                expectedValue = "Non-fallback CacheManager (e.g., CaffeineCacheManager / RedisCacheManager)",
                actualValue = ConcurrentMapCacheManager::class.java.name,
                beanName = beanName,
                description = "Silent cache fallback detected: live CacheManager '$beanName' resolved to unbounded ConcurrentMapCacheManager.",
                remediation = "Add the required cache provider dependency (e.g., caffeine or spring-boot-starter-data-redis) and pin spring.cache.type explicitly.",
                severity = severity,
            )
        }
    }
}

private object KafkaLiveCheckHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        expectedConcurrency: Int?,
        checkVirtualThreads: Boolean,
    ): List<LiveVerificationViolation> {
        val beanName = "kafkaListenerContainerFactory"
        if (!context.containsBean(beanName)) return emptyList()
        val factory = try {
            context.getBean(beanName, ConcurrentKafkaListenerContainerFactory::class.java)
        } catch (_: BeansException) {
            return emptyList()
        }

        val violations = mutableListOf<LiveVerificationViolation>()

        if (expectedConcurrency != null && factory.consumerFactory != null) {
            val actualConcurrency = factory.createContainer("__boot-truth-concurrency-probe__").concurrency
            if (actualConcurrency != expectedConcurrency) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.kafka.listener.concurrency",
                    expectedValue = expectedConcurrency.toString(),
                    actualValue = actualConcurrency.toString(),
                    beanName = beanName,
                    description = "Live Kafka '$beanName' creates containers with concurrency=$actualConcurrency instead of configured spring.kafka.listener.concurrency=$expectedConcurrency.",
                    remediation = "Inject ConcurrentKafkaListenerContainerFactoryConfigurer and call configurer.configure(factory, consumerFactory), or use a ContainerCustomizer.",
                    severity = severity,
                )
            }
        }

        if (checkVirtualThreads) {
            val executor = factory.containerProperties.listenerTaskExecutor
            if (!BuiltInLiveChecks.isVirtualThreadExecutor(executor)) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.threads.virtual.enabled",
                    expectedValue = "Virtual-thread TaskExecutor (SimpleAsyncTaskExecutor with virtual threads / VirtualThreadTaskExecutor)",
                    actualValue = executor?.javaClass?.name ?: "null (platform default)",
                    beanName = beanName,
                    description = "spring.threads.virtual.enabled=true is set, but live Kafka '$beanName' listenerTaskExecutor is ${executor?.javaClass?.simpleName ?: "null"} (platform threads) instead of a virtual-thread executor.",
                    remediation = "Inject ConcurrentKafkaListenerContainerFactoryConfigurer and call configurer.configure(factory, consumerFactory), or use a ContainerCustomizer.",
                    severity = severity,
                )
            }
        }

        return violations
    }
}

private object AmqpLiveCheckHelper {
    private const val REMEDIATION =
        "Inject SimpleRabbitListenerContainerFactoryConfigurer (or DirectRabbitListenerContainerFactoryConfigurer) " +
            "and call configurer.configure(factory, connectionFactory), or register a ContainerCustomizer bean."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        expectedSimpleConcurrency: Int?,
        expectedSimpleMaxConcurrency: Int?,
        expectedSimplePrefetch: Int?,
        expectedDirectConsumersPerQueue: Int?,
        expectedDirectPrefetch: Int?,
        checkVirtualThreads: Boolean,
    ): List<LiveVerificationViolation> {
        val beanName = "rabbitListenerContainerFactory"
        if (!context.containsBean(beanName)) return emptyList()
        val factory = try {
            context.getBean(beanName, AbstractRabbitListenerContainerFactory::class.java)
        } catch (_: BeansException) {
            return emptyList()
        }

        val container = try {
            factory.createListenerContainer(null)
        } catch (_: Exception) {
            return emptyList()
        }
        val accessor = DirectFieldAccessor(container)
        val violations = mutableListOf<LiveVerificationViolation>()

        when (container) {
            is SimpleMessageListenerContainer -> {
                if (expectedSimpleConcurrency != null) {
                    val actual = accessor.getPropertyValue("concurrentConsumers") as? Int
                    if (actual != expectedSimpleConcurrency) {
                        violations += mismatch(
                            checkId = checkId,
                            severity = severity,
                            beanName = beanName,
                            propertyKey = "spring.rabbitmq.listener.simple.concurrency",
                            expected = expectedSimpleConcurrency.toString(),
                            actual = actual?.toString() ?: "null",
                            description = "Live RabbitMQ '$beanName' SimpleMessageListenerContainer concurrentConsumers=$actual does not match configured spring.rabbitmq.listener.simple.concurrency=$expectedSimpleConcurrency.",
                        )
                    }
                }
                if (expectedSimpleMaxConcurrency != null) {
                    val actual = accessor.getPropertyValue("maxConcurrentConsumers") as? Int
                    if (actual != expectedSimpleMaxConcurrency) {
                        violations += mismatch(
                            checkId = checkId,
                            severity = severity,
                            beanName = beanName,
                            propertyKey = "spring.rabbitmq.listener.simple.max-concurrency",
                            expected = expectedSimpleMaxConcurrency.toString(),
                            actual = actual?.toString() ?: "null (unbounded / defaults to concurrentConsumers)",
                            description = "Live RabbitMQ '$beanName' SimpleMessageListenerContainer maxConcurrentConsumers=$actual does not match configured spring.rabbitmq.listener.simple.max-concurrency=$expectedSimpleMaxConcurrency.",
                        )
                    }
                }
                if (expectedSimplePrefetch != null) {
                    val actual = accessor.getPropertyValue("prefetchCount") as? Int
                    if (actual != expectedSimplePrefetch) {
                        violations += mismatch(
                            checkId = checkId,
                            severity = severity,
                            beanName = beanName,
                            propertyKey = "spring.rabbitmq.listener.simple.prefetch",
                            expected = expectedSimplePrefetch.toString(),
                            actual = actual?.toString() ?: "null",
                            description = "Live RabbitMQ '$beanName' SimpleMessageListenerContainer prefetchCount=$actual does not match configured spring.rabbitmq.listener.simple.prefetch=$expectedSimplePrefetch.",
                        )
                    }
                }
                if (expectedDirectConsumersPerQueue != null || expectedDirectPrefetch != null) {
                    val key = if (expectedDirectConsumersPerQueue != null) {
                        "spring.rabbitmq.listener.direct.consumers-per-queue"
                    } else {
                        "spring.rabbitmq.listener.direct.prefetch"
                    }
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = key,
                        expected = DirectMessageListenerContainer::class.java.simpleName,
                        actual = SimpleMessageListenerContainer::class.java.simpleName,
                        description = "spring.rabbitmq.listener.direct.* is configured, but live '$beanName' produces SimpleMessageListenerContainer instead of DirectMessageListenerContainer.",
                    )
                }
            }
            is DirectMessageListenerContainer -> {
                if (expectedDirectConsumersPerQueue != null) {
                    val actual = accessor.getPropertyValue("consumersPerQueue") as? Int
                    if (actual != expectedDirectConsumersPerQueue) {
                        violations += mismatch(
                            checkId = checkId,
                            severity = severity,
                            beanName = beanName,
                            propertyKey = "spring.rabbitmq.listener.direct.consumers-per-queue",
                            expected = expectedDirectConsumersPerQueue.toString(),
                            actual = actual?.toString() ?: "null",
                            description = "Live RabbitMQ '$beanName' DirectMessageListenerContainer consumersPerQueue=$actual does not match configured spring.rabbitmq.listener.direct.consumers-per-queue=$expectedDirectConsumersPerQueue.",
                        )
                    }
                }
                if (expectedDirectPrefetch != null) {
                    val actual = accessor.getPropertyValue("prefetchCount") as? Int
                    if (actual != expectedDirectPrefetch) {
                        violations += mismatch(
                            checkId = checkId,
                            severity = severity,
                            beanName = beanName,
                            propertyKey = "spring.rabbitmq.listener.direct.prefetch",
                            expected = expectedDirectPrefetch.toString(),
                            actual = actual?.toString() ?: "null",
                            description = "Live RabbitMQ '$beanName' DirectMessageListenerContainer prefetchCount=$actual does not match configured spring.rabbitmq.listener.direct.prefetch=$expectedDirectPrefetch.",
                        )
                    }
                }
                if (expectedSimpleConcurrency != null || expectedSimpleMaxConcurrency != null || expectedSimplePrefetch != null) {
                    val key = when {
                        expectedSimpleConcurrency != null -> "spring.rabbitmq.listener.simple.concurrency"
                        expectedSimpleMaxConcurrency != null -> "spring.rabbitmq.listener.simple.max-concurrency"
                        else -> "spring.rabbitmq.listener.simple.prefetch"
                    }
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = key,
                        expected = SimpleMessageListenerContainer::class.java.simpleName,
                        actual = DirectMessageListenerContainer::class.java.simpleName,
                        description = "spring.rabbitmq.listener.simple.* is configured, but live '$beanName' produces DirectMessageListenerContainer instead of SimpleMessageListenerContainer.",
                    )
                }
            }
        }

        if (checkVirtualThreads) {
            val taskExecutor = accessor.getPropertyValue("taskExecutor") as? Executor
            if (!BuiltInLiveChecks.isVirtualThreadExecutor(taskExecutor)) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.threads.virtual.enabled",
                    expected = "VirtualThreadTaskExecutor (or SimpleAsyncTaskExecutor with virtual threads)",
                    actual = taskExecutor?.javaClass?.name ?: "null (platform default)",
                    description = "spring.threads.virtual.enabled=true is set, but live RabbitMQ '$beanName' taskExecutor is ${taskExecutor?.javaClass?.simpleName ?: "null"} (platform threads) instead of a virtual-thread executor.",
                )
            }
        }

        return violations
    }

    private fun mismatch(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        propertyKey: String,
        expected: String,
        actual: String,
        description: String,
    ): LiveVerificationViolation = LiveVerificationViolation(
        checkId = checkId,
        propertyKey = propertyKey,
        expectedValue = expected,
        actualValue = actual,
        beanName = beanName,
        description = description,
        remediation = REMEDIATION,
        severity = severity,
    )
}

private object R2dbcLiveCheckHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        connectionFactories: Map<String, Any>,
    ): List<LiveVerificationViolation> {
        if (connectionFactories.values.any { it is ConnectionPool }) return emptyList()
        val (beanName, cf) = connectionFactories.entries.first()
        return listOf(
            LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.r2dbc.pool.*",
                expectedValue = ConnectionPool::class.java.name,
                actualValue = cf.javaClass.name,
                beanName = beanName,
                description = "spring.r2dbc.pool.* is configured, but live ConnectionFactory '$beanName' is ${cf.javaClass.simpleName} instead of io.r2dbc.pool.ConnectionPool.",
                remediation = "Ensure io.r2dbc:r2dbc-pool is on the classpath and no custom ConnectionFactory bean caused PooledConnectionFactoryConfiguration to back off.",
                severity = severity,
            ),
        )
    }
}

private object MetricsLiveCheckHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        otlpConfigured: Boolean,
        prometheusConfigured: Boolean,
    ): List<LiveVerificationViolation> {
        val registries = context.getBeansOfType(MeterRegistry::class.java)
        if (registries.isEmpty()) return emptyList()

        val leafRegistries = registries.values.flatMap(::flattenRegistries)
        val violations = mutableListOf<LiveVerificationViolation>()

        if (otlpConfigured && leafRegistries.none { it.javaClass.name == "io.micrometer.registry.otlp.OtlpMeterRegistry" }) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "management.otlp.metrics.export.*",
                expectedValue = "io.micrometer.registry.otlp.OtlpMeterRegistry",
                actualValue = leafRegistries.joinToString(", ") { it.javaClass.simpleName }.ifEmpty { "none" },
                beanName = registries.keys.firstOrNull(),
                description = "management.otlp.metrics.export.* is configured, but no active OtlpMeterRegistry was registered (metrics silently fell back to ${describeRegistries(leafRegistries)}).",
                remediation = "In Spring Boot 4, add both spring-boot-starter-opentelemetry and io.micrometer:micrometer-registry-otlp so OtlpMetricsExportAutoConfiguration activates.",
                severity = severity,
            )
        }

        if (prometheusConfigured && leafRegistries.none { it.javaClass.name == "io.micrometer.prometheusmetrics.PrometheusMeterRegistry" }) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "management.prometheus.metrics.export.*",
                expectedValue = "io.micrometer.prometheusmetrics.PrometheusMeterRegistry",
                actualValue = leafRegistries.joinToString(", ") { it.javaClass.simpleName }.ifEmpty { "none" },
                beanName = registries.keys.firstOrNull(),
                description = "management.prometheus.metrics.export.* is configured, but no active PrometheusMeterRegistry was registered (metrics silently fell back to ${describeRegistries(leafRegistries)}).",
                remediation = "Add io.micrometer:micrometer-registry-prometheus and spring-boot-starter-actuator so PrometheusMetricsExportAutoConfiguration activates.",
                severity = severity,
            )
        }

        return violations
    }

    private fun flattenRegistries(registry: MeterRegistry): List<MeterRegistry> =
        if (registry is CompositeMeterRegistry) {
            registry.registries.flatMap(::flattenRegistries)
        } else {
            listOf(registry)
        }

    private fun describeRegistries(leafRegistries: List<MeterRegistry>): String =
        when {
            leafRegistries.isEmpty() -> "no MeterRegistry"
            leafRegistries.all { it is SimpleMeterRegistry } -> "in-memory SimpleMeterRegistry"
            else -> leafRegistries.joinToString(", ") { it.javaClass.simpleName }
        }
}

private object JacksonLiveCheckHelper {

    private const val REMEDIATION =
        "Customize Jackson via a JsonMapperBuilderCustomizer bean instead of registering a bare @Bean JsonMapper / ObjectMapper, or mark auxiliary mapper beans with @Bean(defaultCandidate = false)."

    private val NAMING_STRATEGIES: Map<String, PropertyNamingStrategy> = mapOf(
        "LOWERCAMELCASE" to PropertyNamingStrategies.LOWER_CAMEL_CASE,
        "UPPERCAMELCASE" to PropertyNamingStrategies.UPPER_CAMEL_CASE,
        "SNAKECASE" to PropertyNamingStrategies.SNAKE_CASE,
        "UPPERSNAKECASE" to PropertyNamingStrategies.UPPER_SNAKE_CASE,
        "LOWERCASE" to PropertyNamingStrategies.LOWER_CASE,
        "KEBABCASE" to PropertyNamingStrategies.KEBAB_CASE,
        "LOWERDOTCASE" to PropertyNamingStrategies.LOWER_DOT_CASE,
    )

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val (beanName, mapper) = findPrimaryMapper(context) ?: return emptyList()
        val env = context.environment
        val config = mapper.serializationConfig()
        val violations = mutableListOf<LiveVerificationViolation>()

        BuiltInLiveChecks.resolveProperty(env, configured, "spring.jackson.property-naming-strategy")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                val actual = config.propertyNamingStrategy
                val expectedConstant = NAMING_STRATEGIES[normalizeToken(raw)]
                val matches = when {
                    expectedConstant != null -> actual != null && actual.javaClass == expectedConstant.javaClass
                    raw.contains('.') -> actual?.javaClass?.name == raw
                    else -> true
                }
                if (!matches) {
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "spring.jackson.property-naming-strategy",
                        expectedValue = raw,
                        actualValue = actual?.javaClass?.simpleName ?: "default (null)",
                        beanName = beanName,
                        description = "Configured spring.jackson.property-naming-strategy=$raw was not applied to live Jackson mapper '$beanName' (actual: ${actual?.javaClass?.simpleName ?: "default"}).",
                        remediation = REMEDIATION,
                        severity = severity,
                    )
                }
            }

        BuiltInLiveChecks.resolveProperty(env, configured, "spring.jackson.default-property-inclusion")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                val expected = matchEnum(raw, JsonInclude.Include.entries)
                if (expected != null) {
                    val actual = config.defaultPropertyInclusion.valueInclusion
                    if (actual != expected) {
                        violations += LiveVerificationViolation(
                            checkId = checkId,
                            propertyKey = "spring.jackson.default-property-inclusion",
                            expectedValue = expected.name,
                            actualValue = actual.name,
                            beanName = beanName,
                            description = "Configured spring.jackson.default-property-inclusion=$expected was not applied to live Jackson mapper '$beanName' (actual: $actual).",
                            remediation = REMEDIATION,
                            severity = severity,
                        )
                    }
                }
            }

        BuiltInLiveChecks.resolveProperty(env, configured, "spring.jackson.date-format")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                val actual = config.dateFormat
                val isClassName = raw.contains('.') && ClassUtils.isPresent(raw, context.classLoader)
                val matches = if (isClassName) {
                    actual.javaClass.name == raw
                } else {
                    actual is SimpleDateFormat && actual.toPattern() == raw
                }
                if (!matches) {
                    val actualDescription = if (actual is SimpleDateFormat) {
                        "SimpleDateFormat(${actual.toPattern()})"
                    } else {
                        actual.javaClass.simpleName
                    }
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "spring.jackson.date-format",
                        expectedValue = raw,
                        actualValue = actualDescription,
                        beanName = beanName,
                        description = "Configured spring.jackson.date-format=$raw was not applied to live Jackson mapper '$beanName' (actual: $actualDescription).",
                        remediation = REMEDIATION,
                        severity = severity,
                    )
                }
            }

        BuiltInLiveChecks.resolveProperty(env, configured, "spring.jackson.time-zone")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                val expectedTz = TimeZone.getTimeZone(raw)
                val actualTz = config.timeZone
                if (!config.hasExplicitTimeZone() || actualTz.id != expectedTz.id) {
                    val actualLabel = if (config.hasExplicitTimeZone()) actualTz.id else "${actualTz.id} (unconfigured default)"
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "spring.jackson.time-zone",
                        expectedValue = expectedTz.id,
                        actualValue = actualLabel,
                        beanName = beanName,
                        description = "Configured spring.jackson.time-zone=$raw was not applied to live Jackson mapper '$beanName' (actual: $actualLabel).",
                        remediation = REMEDIATION,
                        severity = severity,
                    )
                }
            }

        BuiltInLiveChecks.resolveProperty(env, configured, "spring.jackson.locale")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                val expectedLocale = StringUtils.parseLocale(raw)
                val actualLocale = config.locale
                if (expectedLocale != null && actualLocale != expectedLocale) {
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "spring.jackson.locale",
                        expectedValue = expectedLocale.toString(),
                        actualValue = actualLocale.toString(),
                        beanName = beanName,
                        description = "Configured spring.jackson.locale=$raw was not applied to live Jackson mapper '$beanName' (actual: $actualLocale).",
                        remediation = REMEDIATION,
                        severity = severity,
                    )
                }
            }

        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.serialization",
            entries = SerializationFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.deserialization",
            entries = DeserializationFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.mapper",
            entries = MapperFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.datatype.datetime",
            entries = DateTimeFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.datatype.enum",
            entries = EnumFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.datatype.json-node",
            entries = JsonNodeFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.read",
            entries = StreamReadFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.write",
            entries = StreamWriteFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )

        return violations
    }

    private fun <E : Enum<E>> verifyFeatureMap(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        env: ConfigurableEnvironment,
        configured: Set<String>,
        prefix: String,
        entries: List<E>,
        isEnabled: (E) -> Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val normalizedPrefix = "${OrphanedPropertyGuard.normalizeKey(prefix)}."
        val seenFeatures = mutableSetOf<E>()
        for (rawKey in configured) {
            val normalizedKey = OrphanedPropertyGuard.normalizeKey(rawKey)
            if (!normalizedKey.startsWith(normalizedPrefix)) continue
            val suffix = normalizedKey.removePrefix(normalizedPrefix)
            val feature = matchEnum(suffix, entries) ?: continue
            if (!seenFeatures.add(feature)) continue

            val rawValue = env.getProperty(rawKey)?.trim()?.lowercase(Locale.ROOT) ?: continue
            val expected = when (rawValue) {
                "true" -> true
                "false" -> false
                else -> continue
            }
            val actual = isEnabled(feature)
            if (actual != expected) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "$prefix.${feature.name.lowercase(Locale.ROOT).replace('_', '-')}",
                    expectedValue = expected.toString(),
                    actualValue = actual.toString(),
                    beanName = beanName,
                    description = "Configured $prefix.${feature.name}=$expected was not applied to live Jackson mapper '$beanName' (actual: $actual).",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }
    }

    private fun findPrimaryMapper(context: ConfigurableApplicationContext): Pair<String, ObjectMapper>? {
        val jsonMapperNames = context.getBeanNamesForType(JsonMapper::class.java)
        if (jsonMapperNames.isNotEmpty()) {
            val primary = try {
                context.getBean(JsonMapper::class.java)
            } catch (_: BeansException) {
                null
            }
            if (primary != null) {
                val matchedName = findBeanNameForInstance(context, jsonMapperNames, primary, preferred = "jacksonJsonMapper")
                return matchedName to primary
            }
        }
        val objectMapperNames = context.getBeanNamesForType(ObjectMapper::class.java)
        if (objectMapperNames.isNotEmpty()) {
            val primary = try {
                context.getBean(ObjectMapper::class.java)
            } catch (_: BeansException) {
                null
            }
            if (primary != null) {
                val matchedName = findBeanNameForInstance(context, objectMapperNames, primary, preferred = "jacksonJsonMapper")
                return matchedName to primary
            }
        }
        return null
    }

    private fun findBeanNameForInstance(
        context: ConfigurableApplicationContext,
        candidates: Array<String>,
        instance: Any,
        preferred: String,
    ): String {
        if (preferred in candidates && runCatching { context.getBean(preferred) === instance }.getOrDefault(false)) {
            return preferred
        }
        return candidates.firstOrNull { name ->
            runCatching { context.getBean(name) === instance }.getOrDefault(false)
        } ?: preferred
    }

    private fun <E : Enum<E>> matchEnum(raw: String, entries: List<E>): E? {
        val token = normalizeToken(raw)
        return entries.firstOrNull { normalizeToken(it.name) == token }
    }

    private fun normalizeToken(raw: String): String =
        raw.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)
}

private object OAuth2ResourceServerLiveCheckHelper {

    private const val JWT_DECODER_REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-security-oauth2-resource-server, configure jwk-set-uri / issuer-uri / public-key-location, or customize via JwkSetUriJwtDecoderBuilderCustomizer."

    private const val JWT_CONVERTER_REMEDIATION =
        "Remove any custom JwtAuthenticationConverter / ReactiveJwtAuthenticationConverter bean shadowing spring.security.oauth2.resourceserver.jwt.* claim/prefix settings, or apply those settings explicitly on your custom converter."

    private const val OPAQUE_TOKEN_REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-security-oauth2-resource-server and configure spring.security.oauth2.resourceserver.opaquetoken.introspection-uri alongside client-id/client-secret."

    private const val FILTER_CHAIN_REMEDIATION =
        "Enable .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults())) (or .opaqueToken(...)) in your custom SecurityFilterChain bean, or remove the custom chain so OAuth2ResourceServerWebSecurityAutoConfiguration wires BearerTokenAuthenticationFilter."

    private val JWT_DECODER_PREFIXES = arrayOf(
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
        "spring.security.oauth2.resourceserver.jwt.issuer-uri",
        "spring.security.oauth2.resourceserver.jwt.public-key-location",
        "spring.security.oauth2.resourceserver.jwt.jws-algorithms",
        "spring.security.oauth2.resourceserver.jwt.jws-algorithm",
        "spring.security.oauth2.resourceserver.jwt.audiences",
    )

    private val JWT_CONVERTER_PREFIXES = arrayOf(
        "spring.security.oauth2.resourceserver.jwt.authorities-claim-name",
        "spring.security.oauth2.resourceserver.jwt.authority-prefix",
        "spring.security.oauth2.resourceserver.jwt.authorities-claim-delimiter",
        "spring.security.oauth2.resourceserver.jwt.authorities-claim-expressions",
        "spring.security.oauth2.resourceserver.jwt.principal-claim-name",
    )

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val violations = mutableListOf<LiveVerificationViolation>()
        val cl = context.classLoader
        val isReactiveWebContext = isReactiveWebApplication(context)
        val isServletWebContext = isServletWebApplication(context)

        val hasJwtDecoderConfig = BuiltInLiveChecks.hasAnyPrefix(configured, *JWT_DECODER_PREFIXES)
        val hasJwtConverterConfig = BuiltInLiveChecks.hasAnyPrefix(configured, *JWT_CONVERTER_PREFIXES)
        val hasOpaqueTokenConfig = BuiltInLiveChecks.hasAnyPrefix(
            configured,
            "spring.security.oauth2.resourceserver.opaquetoken",
        )

        if (hasJwtDecoderConfig) {
            verifyJwtDecoderPresence(
                checkId, severity, context, cl, isServletWebContext, isReactiveWebContext, violations,
            )
        }

        if (hasOpaqueTokenConfig) {
            verifyOpaqueTokenPresence(
                checkId, severity, context, cl, isServletWebContext, isReactiveWebContext, violations,
            )
        }

        if (hasJwtConverterConfig) {
            verifyJwtConverter(
                checkId, severity, context, cl, configured, isServletWebContext, isReactiveWebContext, violations,
            )
        }

        // Catch the #1 real-world Spring Security OAuth2 trap: custom @Bean SecurityFilterChain
        // silently backing off OAuth2ResourceServerWebSecurityAutoConfiguration without enabling
        // .oauth2ResourceServer(...) (so BearerTokenAuthenticationFilter is never wired).
        if (ClassUtils.isPresent("org.springframework.security.web.SecurityFilterChain", cl) &&
            ClassUtils.isPresent(
                "org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter",
                cl,
            )
        ) {
            OAuth2ResourceServerServletHelper.verifyBearerFilterWired(checkId, severity, context, violations)
        }

        return violations
    }

    private fun verifyJwtDecoderPresence(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        cl: ClassLoader?,
        isServletWebContext: Boolean,
        isReactiveWebContext: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val servletDecoders = beanCount(context, cl, "org.springframework.security.oauth2.jwt.JwtDecoder")
        val reactiveDecoders = beanCount(context, cl, "org.springframework.security.oauth2.jwt.ReactiveJwtDecoder")

        if (isReactiveWebContext && !isServletWebContext) {
            if (reactiveDecoders == 0) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                    expectedValue = ">= 1 ReactiveJwtDecoder bean",
                    actualValue = "0 ReactiveJwtDecoder beans",
                    beanName = null,
                    description = "spring.security.oauth2.resourceserver.jwt.* properties are configured in a reactive web context, but zero ReactiveJwtDecoder beans exist in the live ApplicationContext.",
                    remediation = JWT_DECODER_REMEDIATION,
                    severity = severity,
                )
            }
            return
        }

        if (isServletWebContext) {
            if (servletDecoders == 0) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                    expectedValue = ">= 1 JwtDecoder bean",
                    actualValue = "0 JwtDecoder beans",
                    beanName = null,
                    description = "spring.security.oauth2.resourceserver.jwt.* properties are configured in a servlet web context, but zero JwtDecoder beans exist in the live ApplicationContext.",
                    remediation = JWT_DECODER_REMEDIATION,
                    severity = severity,
                )
            }
            return
        }

        if (servletDecoders + reactiveDecoders == 0) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                expectedValue = ">= 1 JwtDecoder or ReactiveJwtDecoder bean",
                actualValue = "0 JWT decoder beans",
                beanName = null,
                description = "spring.security.oauth2.resourceserver.jwt.* properties are configured, but zero JwtDecoder / ReactiveJwtDecoder beans exist in the live ApplicationContext.",
                remediation = JWT_DECODER_REMEDIATION,
                severity = severity,
            )
        }
    }

    private fun verifyOpaqueTokenPresence(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        cl: ClassLoader?,
        isServletWebContext: Boolean,
        isReactiveWebContext: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val servletIntrospectors = beanCount(
            context,
            cl,
            "org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector",
        )
        val reactiveIntrospectors = beanCount(
            context,
            cl,
            "org.springframework.security.oauth2.server.resource.introspection.ReactiveOpaqueTokenIntrospector",
        )

        if (isReactiveWebContext && !isServletWebContext) {
            if (reactiveIntrospectors == 0) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.resourceserver.opaquetoken.*",
                    expectedValue = ">= 1 ReactiveOpaqueTokenIntrospector bean",
                    actualValue = "0 ReactiveOpaqueTokenIntrospector beans",
                    beanName = null,
                    description = "spring.security.oauth2.resourceserver.opaquetoken.* properties are configured in a reactive web context, but zero ReactiveOpaqueTokenIntrospector beans exist.",
                    remediation = OPAQUE_TOKEN_REMEDIATION,
                    severity = severity,
                )
            }
            return
        }

        if (isServletWebContext) {
            if (servletIntrospectors == 0) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.resourceserver.opaquetoken.*",
                    expectedValue = ">= 1 OpaqueTokenIntrospector bean",
                    actualValue = "0 OpaqueTokenIntrospector beans",
                    beanName = null,
                    description = "spring.security.oauth2.resourceserver.opaquetoken.* properties are configured in a servlet web context, but zero OpaqueTokenIntrospector beans exist.",
                    remediation = OPAQUE_TOKEN_REMEDIATION,
                    severity = severity,
                )
            }
            return
        }

        if (servletIntrospectors + reactiveIntrospectors == 0) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.opaquetoken.*",
                expectedValue = ">= 1 OpaqueTokenIntrospector or ReactiveOpaqueTokenIntrospector bean",
                actualValue = "0 opaque token introspector beans",
                beanName = null,
                description = "spring.security.oauth2.resourceserver.opaquetoken.* properties are configured, but zero OpaqueTokenIntrospector / ReactiveOpaqueTokenIntrospector beans exist.",
                remediation = OPAQUE_TOKEN_REMEDIATION,
                severity = severity,
            )
        }
    }

    private fun verifyJwtConverter(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        cl: ClassLoader?,
        configured: Set<String>,
        isServletWebContext: Boolean,
        isReactiveWebContext: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val env = context.environment
        val principalClaim = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.security.oauth2.resourceserver.jwt.principal-claim-name",
        )?.trim()?.takeIf { it.isNotEmpty() }
        val authoritiesClaim = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.security.oauth2.resourceserver.jwt.authorities-claim-name",
        )?.trim()?.takeIf { it.isNotEmpty() }
        val authorityPrefix = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.security.oauth2.resourceserver.jwt.authority-prefix",
        )
        val authoritiesDelimiter = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.security.oauth2.resourceserver.jwt.authorities-claim-delimiter",
        )?.takeIf { it.isNotEmpty() }
        val hasExpressions = BuiltInLiveChecks.hasAnyPrefix(
            configured,
            "spring.security.oauth2.resourceserver.jwt.authorities-claim-expressions",
        )

        val hasServletConverterApi = ClassUtils.isPresent(
            "org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter",
            cl,
        ) && ClassUtils.isPresent("org.springframework.security.oauth2.jwt.Jwt", cl)
        val hasReactiveConverterApi = ClassUtils.isPresent(
            "org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter",
            cl,
        ) && ClassUtils.isPresent("org.springframework.security.oauth2.jwt.Jwt", cl) &&
            ClassUtils.isPresent("reactor.core.publisher.Mono", cl)

        if (isReactiveWebContext && !isServletWebContext) {
            if (hasReactiveConverterApi) {
                OAuth2ResourceServerReactiveHelper.verifyReactiveJwtConverter(
                    checkId, severity, context, principalClaim, authoritiesClaim, authorityPrefix,
                    authoritiesDelimiter, hasExpressions, violations,
                )
            }
            return
        }

        if (isServletWebContext) {
            if (hasServletConverterApi) {
                OAuth2ResourceServerServletHelper.verifyServletJwtConverter(
                    checkId, severity, context, principalClaim, authoritiesClaim, authorityPrefix,
                    authoritiesDelimiter, hasExpressions, violations,
                )
            }
            return
        }

        val servletCount = if (hasServletConverterApi) {
            beanCount(context, cl, "org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter")
        } else {
            0
        }
        val reactiveCount = if (hasReactiveConverterApi) {
            beanCount(context, cl, "org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter")
        } else {
            0
        }

        if (servletCount > 0) {
            OAuth2ResourceServerServletHelper.verifyServletJwtConverter(
                checkId, severity, context, principalClaim, authoritiesClaim, authorityPrefix,
                authoritiesDelimiter, hasExpressions, violations,
            )
        } else if (reactiveCount > 0) {
            OAuth2ResourceServerReactiveHelper.verifyReactiveJwtConverter(
                checkId, severity, context, principalClaim, authoritiesClaim, authorityPrefix,
                authoritiesDelimiter, hasExpressions, violations,
            )
        } else if (hasServletConverterApi || hasReactiveConverterApi) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                expectedValue = ">= 1 JwtAuthenticationConverter or ReactiveJwtAuthenticationConverter bean",
                actualValue = "0 JWT converter beans",
                beanName = null,
                description = "JWT claim/authority converter properties are configured under spring.security.oauth2.resourceserver.jwt.*, but zero JwtAuthenticationConverter / ReactiveJwtAuthenticationConverter beans exist.",
                remediation = JWT_CONVERTER_REMEDIATION,
                severity = severity,
            )
        }
    }

    internal fun checkConvertedToken(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        principalName: String?,
        authorities: Set<String>,
        principalClaim: String?,
        authoritiesClaim: String?,
        authorityPrefix: String?,
        authoritiesDelimiter: String?,
        hasExpressions: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        if (principalClaim != null && principalName != "boot-truth-probe-principal") {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.jwt.principal-claim-name",
                expectedValue = "principal from claim '$principalClaim'",
                actualValue = "principal='$principalName'",
                beanName = beanName,
                description = "Configured spring.security.oauth2.resourceserver.jwt.principal-claim-name=$principalClaim was not applied to live JWT converter '$beanName' (resolved principal='$principalName').",
                remediation = JWT_CONVERTER_REMEDIATION,
                severity = severity,
            )
        }

        if (!hasExpressions && (authoritiesClaim != null || authorityPrefix != null || authoritiesDelimiter != null)) {
            val effectivePrefix = authorityPrefix ?: "SCOPE_"
            val expectedAuthority = "${effectivePrefix}boottruth_a"
            val expectedSecond = "${effectivePrefix}boottruth_b"
            if (expectedAuthority !in authorities || (authoritiesDelimiter != null && expectedSecond !in authorities)) {
                val propertyKey = when {
                    authoritiesClaim != null -> "spring.security.oauth2.resourceserver.jwt.authorities-claim-name"
                    authorityPrefix != null -> "spring.security.oauth2.resourceserver.jwt.authority-prefix"
                    else -> "spring.security.oauth2.resourceserver.jwt.authorities-claim-delimiter"
                }
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = propertyKey,
                    expectedValue = "authorities containing '$expectedAuthority' and '$expectedSecond'",
                    actualValue = "authorities=$authorities",
                    beanName = beanName,
                    description = "Configured JWT authority mapping under spring.security.oauth2.resourceserver.jwt.* was not applied to live JWT converter '$beanName' (actual authorities: $authorities).",
                    remediation = JWT_CONVERTER_REMEDIATION,
                    severity = severity,
                )
            }
        }
    }

    private fun isServletWebApplication(context: ConfigurableApplicationContext): Boolean {
        val cl = context.classLoader
        return isInstanceOf(context, cl, "org.springframework.web.context.WebApplicationContext")
    }

    private fun isReactiveWebApplication(context: ConfigurableApplicationContext): Boolean {
        val cl = context.classLoader
        return isInstanceOf(context, cl, "org.springframework.boot.web.context.reactive.ReactiveWebApplicationContext") ||
            isInstanceOf(context, cl, "org.springframework.boot.web.reactive.context.ReactiveWebApplicationContext")
    }

    private fun isInstanceOf(instance: Any, cl: ClassLoader?, className: String): Boolean =
        try {
            ClassUtils.isPresent(className, cl) && ClassUtils.forName(className, cl).isInstance(instance)
        } catch (_: Throwable) {
            false
        }

    private fun beanCount(context: ConfigurableApplicationContext, cl: ClassLoader?, className: String): Int =
        try {
            if (!ClassUtils.isPresent(className, cl)) {
                0
            } else {
                context.getBeanNamesForType(ClassUtils.forName(className, cl)).size
            }
        } catch (_: Throwable) {
            0
        }

    internal const val FILTER_REMEDIATION = FILTER_CHAIN_REMEDIATION
    internal const val CONVERTER_REMEDIATION = JWT_CONVERTER_REMEDIATION
}

private object OAuth2JwtProbeHelper {
    fun buildProbeJwt(
        principalClaim: String?,
        authoritiesClaim: String?,
        authoritiesDelimiter: String?,
    ): Jwt {
        val now = java.time.Instant.now()
        val builder = Jwt.withTokenValue("boot-truth-probe-token")
            .header("alg", "none")
            .issuedAt(now)
            .expiresAt(now.plusSeconds(60))
            .claim("sub", "boot-truth-default-sub")
        if (principalClaim != null) {
            builder.claim(principalClaim, "boot-truth-probe-principal")
        }
        val targetAuthClaim = authoritiesClaim ?: "scope"
        val authValue: Any = if (authoritiesDelimiter != null) {
            "boottruth_a${authoritiesDelimiter}boottruth_b"
        } else if (authoritiesClaim != null) {
            listOf("boottruth_a", "boottruth_b")
        } else {
            "boottruth_a boottruth_b"
        }
        builder.claim(targetAuthClaim, authValue)
        return builder.build()
    }
}

private object OAuth2ResourceServerServletHelper {
    fun verifyBearerFilterWired(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val chains = context.getBeansOfType(SecurityFilterChain::class.java)
        if (chains.isEmpty()) return

        val hasBearerFilter = chains.values.any { chain ->
            chain.filters.any { filter -> filter is BearerTokenAuthenticationFilter }
        }
        if (!hasBearerFilter) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.*",
                expectedValue = ">= 1 SecurityFilterChain containing BearerTokenAuthenticationFilter",
                actualValue = "0 of ${chains.size} SecurityFilterChain bean(s) (${chains.keys.sorted().joinToString()}) wire BearerTokenAuthenticationFilter",
                beanName = chains.keys.sorted().firstOrNull(),
                description = "spring.security.oauth2.resourceserver.* is configured, but none of the ${chains.size} active SecurityFilterChain bean(s) registered BearerTokenAuthenticationFilter (a custom @Bean SecurityFilterChain caused OAuth2ResourceServerWebSecurityAutoConfiguration to back off without enabling .oauth2ResourceServer(...)).",
                remediation = OAuth2ResourceServerLiveCheckHelper.FILTER_REMEDIATION,
                severity = severity,
            )
        }
    }

    fun verifyServletJwtConverter(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        principalClaim: String?,
        authoritiesClaim: String?,
        authorityPrefix: String?,
        authoritiesDelimiter: String?,
        hasExpressions: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val converters = context.getBeansOfType(JwtAuthenticationConverter::class.java)
        if (converters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                expectedValue = ">= 1 JwtAuthenticationConverter bean",
                actualValue = "0 JwtAuthenticationConverter beans",
                beanName = null,
                description = "JWT claim/authority converter properties are configured under spring.security.oauth2.resourceserver.jwt.*, but zero JwtAuthenticationConverter beans exist in the live ApplicationContext.",
                remediation = OAuth2ResourceServerLiveCheckHelper.CONVERTER_REMEDIATION,
                severity = severity,
            )
            return
        }

        val (beanName, converter) = converters.entries.first()
        val probeJwt = OAuth2JwtProbeHelper.buildProbeJwt(
            principalClaim = principalClaim,
            authoritiesClaim = authoritiesClaim,
            authoritiesDelimiter = authoritiesDelimiter,
        )
        val token = runCatching { converter.convert(probeJwt) }.getOrNull() ?: return
        OAuth2ResourceServerLiveCheckHelper.checkConvertedToken(
            checkId = checkId,
            severity = severity,
            beanName = beanName,
            principalName = token.name,
            authorities = token.authorities.mapNotNull { it.authority }.toSet(),
            principalClaim = principalClaim,
            authoritiesClaim = authoritiesClaim,
            authorityPrefix = authorityPrefix,
            authoritiesDelimiter = authoritiesDelimiter,
            hasExpressions = hasExpressions,
            violations = violations,
        )
    }
}

private object OAuth2ResourceServerReactiveHelper {
    fun verifyReactiveJwtConverter(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        principalClaim: String?,
        authoritiesClaim: String?,
        authorityPrefix: String?,
        authoritiesDelimiter: String?,
        hasExpressions: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val converters = context.getBeansOfType(ReactiveJwtAuthenticationConverter::class.java)
        if (converters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                expectedValue = ">= 1 ReactiveJwtAuthenticationConverter bean",
                actualValue = "0 ReactiveJwtAuthenticationConverter beans",
                beanName = null,
                description = "JWT claim/authority converter properties are configured under spring.security.oauth2.resourceserver.jwt.*, but zero ReactiveJwtAuthenticationConverter beans exist in the live reactive ApplicationContext.",
                remediation = OAuth2ResourceServerLiveCheckHelper.CONVERTER_REMEDIATION,
                severity = severity,
            )
            return
        }

        val (beanName, converter) = converters.entries.first()
        val probeJwt = OAuth2JwtProbeHelper.buildProbeJwt(
            principalClaim = principalClaim,
            authoritiesClaim = authoritiesClaim,
            authoritiesDelimiter = authoritiesDelimiter,
        )
        val token = runCatching { converter.convert(probeJwt).block(Duration.ofSeconds(2)) }.getOrNull() ?: return
        OAuth2ResourceServerLiveCheckHelper.checkConvertedToken(
            checkId = checkId,
            severity = severity,
            beanName = beanName,
            principalName = token.name,
            authorities = token.authorities.mapNotNull { it.authority }.toSet(),
            principalClaim = principalClaim,
            authoritiesClaim = authoritiesClaim,
            authorityPrefix = authorityPrefix,
            authoritiesDelimiter = authoritiesDelimiter,
            hasExpressions = hasExpressions,
            violations = violations,
        )
    }
}

private object OAuth2ClientLiveCheckHelper {

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-security-oauth2-client, verify spring.security.oauth2.client.registration.<id>.* entries are defined, and remove custom ClientRegistrationRepository / ReactiveClientRegistrationRepository beans that shadow YAML registrations (or load all configured registrations explicitly)."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val cl = context.classLoader
        val servletRepos = if (ClassUtils.isPresent(
                "org.springframework.security.oauth2.client.registration.ClientRegistrationRepository",
                cl,
            )
        ) {
            context.getBeansOfType(ClientRegistrationRepository::class.java)
        } else {
            emptyMap()
        }

        val hasReactiveRepoApi = ClassUtils.isPresent("reactor.core.publisher.Mono", cl) &&
            ClassUtils.isPresent(
                "org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository",
                cl,
            )
        val reactiveRepos = if (hasReactiveRepoApi) {
            OAuth2ClientReactiveHelper.findRepositories(context)
        } else {
            emptyMap()
        }

        if (servletRepos.isEmpty() && reactiveRepos.isEmpty()) {
            return listOf(
                LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.client.*",
                    expectedValue = ">= 1 ClientRegistrationRepository or ReactiveClientRegistrationRepository bean",
                    actualValue = "0 OAuth2 client registration repository beans",
                    beanName = null,
                    description = "spring.security.oauth2.client.* properties are configured, but zero ClientRegistrationRepository / ReactiveClientRegistrationRepository beans exist in the live ApplicationContext.",
                    remediation = REMEDIATION,
                    severity = severity,
                ),
            )
        }

        val registrationsMap: Map<String, Map<String, String>> = bindRegistrationProperties(context.environment)
        if (registrationsMap.isEmpty()) {
            return emptyList()
        }

        val violations = mutableListOf<LiveVerificationViolation>()
        val repoName: String
        val lookup: (String) -> ClientRegistration?

        if (servletRepos.isNotEmpty()) {
            val (name, repo) = selectPrimaryRepo(context, servletRepos, ClientRegistrationRepository::class.java)
            repoName = name
            lookup = { id -> runCatching { repo.findByRegistrationId(id) }.getOrNull() }
        } else {
            val (name, resolver) = OAuth2ClientReactiveHelper.selectPrimaryLookup(context, reactiveRepos)
            repoName = name
            lookup = resolver
        }

        for ((registrationId, props) in registrationsMap) {
            val live = lookup(registrationId)
            if (live == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.client.registration.$registrationId",
                    expectedValue = "ClientRegistration '$registrationId' present in live repository",
                    actualValue = "null (missing from '$repoName')",
                    beanName = repoName,
                    description = "Configured OAuth2 client registration '$registrationId' is missing from live repository '$repoName' (e.g., custom repository bean shadowed spring.security.oauth2.client.registration.*).",
                    remediation = REMEDIATION,
                    severity = severity,
                )
                continue
            }

            val expectedClientId = findNormalized(props, "client-id")
            if (expectedClientId != null && live.clientId != expectedClientId) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.client.registration.$registrationId.client-id",
                    expectedValue = expectedClientId,
                    actualValue = live.clientId,
                    beanName = repoName,
                    description = "Live ClientRegistration '$registrationId' in '$repoName' has clientId='${live.clientId}' instead of configured '$expectedClientId'.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }

            val expectedGrantType = findNormalized(props, "authorization-grant-type")
            val actualGrantType = live.authorizationGrantType.value
            if (expectedGrantType != null && actualGrantType != expectedGrantType) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.client.registration.$registrationId.authorization-grant-type",
                    expectedValue = expectedGrantType,
                    actualValue = actualGrantType,
                    beanName = repoName,
                    description = "Live ClientRegistration '$registrationId' in '$repoName' has authorizationGrantType='$actualGrantType' instead of configured '$expectedGrantType'.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }

            val expectedRedirectUri = findNormalized(props, "redirect-uri")
            if (expectedRedirectUri != null && live.redirectUri != expectedRedirectUri) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.client.registration.$registrationId.redirect-uri",
                    expectedValue = expectedRedirectUri,
                    actualValue = live.redirectUri ?: "null",
                    beanName = repoName,
                    description = "Live ClientRegistration '$registrationId' in '$repoName' has redirectUri='${live.redirectUri}' instead of configured '$expectedRedirectUri'.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        return violations
    }

    private fun bindRegistrationProperties(environment: ConfigurableEnvironment): Map<String, Map<String, String>> {
        val innerMapType = ResolvableType.forClassWithGenerics(
            Map::class.java,
            String::class.java,
            Any::class.java,
        )
        val outerMapType = ResolvableType.forClassWithGenerics(
            Map::class.java,
            ResolvableType.forClass(String::class.java),
            innerMapType,
        )
        val raw: Map<String, Map<String, Any>> = runCatching {
            Binder.get(environment)
                .bind(
                    "spring.security.oauth2.client.registration",
                    Bindable.of<Map<String, Map<String, Any>>>(outerMapType),
                )
                .orElse(emptyMap())
        }.getOrNull() ?: emptyMap()

        val result = linkedMapOf<String, Map<String, String>>()
        for ((regId, entry) in raw) {
            if (regId.isBlank()) continue
            val stringProps = linkedMapOf<String, String>()
            for ((k, v) in entry) {
                val keyStr = k.trim().takeIf { it.isNotEmpty() } ?: continue
                val valStr = v.toString().trim().takeIf { it.isNotEmpty() } ?: continue
                stringProps[keyStr] = valStr
            }
            if (stringProps.isNotEmpty()) {
                result[regId] = stringProps
            }
        }
        return result
    }

    private fun findNormalized(props: Map<String, String>, canonicalKey: String): String? {
        val target = OrphanedPropertyGuard.normalizeKey(canonicalKey)
        return props.entries.firstOrNull { (k, _) ->
            OrphanedPropertyGuard.normalizeKey(k) == target
        }?.value
    }

    private fun <T : Any> selectPrimaryRepo(
        context: ConfigurableApplicationContext,
        repos: Map<String, T>,
        type: Class<T>,
    ): Pair<String, T> {
        if (repos.size == 1) {
            val entry = repos.entries.single()
            return entry.key to entry.value
        }
        val primary = runCatching { context.getBean(type) }.getOrNull()
        if (primary != null) {
            val name = repos.entries.firstOrNull { it.value === primary }?.key ?: repos.keys.first()
            return name to primary
        }
        val first = repos.entries.first()
        return first.key to first.value
    }
}

private object OAuth2ClientReactiveHelper {
    fun findRepositories(context: ConfigurableApplicationContext): Map<String, ReactiveClientRegistrationRepository> =
        context.getBeansOfType(ReactiveClientRegistrationRepository::class.java)

    fun selectPrimaryLookup(
        context: ConfigurableApplicationContext,
        repos: Map<String, ReactiveClientRegistrationRepository>,
    ): Pair<String, (String) -> ClientRegistration?> {
        val (name, repo) = if (repos.size == 1) {
            val entry = repos.entries.single()
            entry.key to entry.value
        } else {
            val primary = runCatching {
                context.getBean(ReactiveClientRegistrationRepository::class.java)
            }.getOrNull()
            if (primary != null) {
                val matchedName = repos.entries.firstOrNull { it.value === primary }?.key ?: repos.keys.first()
                matchedName to primary
            } else {
                val first = repos.entries.first()
                first.key to first.value
            }
        }
        return name to { id ->
            runCatching { repo.findByRegistrationId(id).block(Duration.ofSeconds(2)) }.getOrNull()
        }
    }
}

private object SslBundlesLiveCheckHelper {

    private const val BUNDLE_REMEDIATION =
        "Register programmatic SSL bundles via an SslBundleRegistrar bean instead of overriding SslBundles / SslBundleRegistry, verify spring.ssl.bundle.<pem|jks>.<name>.* matches every referenced bundle name, and replace any expired or not-yet-valid certificates."

    private const val SERVER_SSL_REMEDIATION =
        "Ensure server.ssl.bundle references an existing bundle in SslBundles, do not overwrite factory.ssl / clientAuth in custom WebServerFactory beans or customizers, and verify SslAutoConfiguration is active."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val hasSpringBundles = BuiltInLiveChecks.hasAnyPrefix(configured, "spring.ssl.bundle")
        val serverSslDisabled = BuiltInLiveChecks.resolveProperty(env, configured, "server.ssl.enabled")
            ?.trim()?.equals("false", ignoreCase = true) == true
        val serverBundleName = if (serverSslDisabled) {
            null
        } else {
            BuiltInLiveChecks.resolveProperty(env, configured, "server.ssl.bundle")
                ?.trim()?.takeIf { it.isNotEmpty() }
        }
        val serverNameBundles = if (serverSslDisabled) {
            emptyList()
        } else {
            bindServerNameBundles(env)
        }

        if (!hasSpringBundles && serverBundleName == null && serverNameBundles.isEmpty()) {
            return emptyList()
        }

        val sslBundlesBeans = context.getBeansOfType(SslBundles::class.java)
        if (sslBundlesBeans.isEmpty()) {
            val propertyKey = if (hasSpringBundles) "spring.ssl.bundle.*" else "server.ssl.bundle"
            return listOf(
                LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = propertyKey,
                    expectedValue = ">= 1 SslBundles bean",
                    actualValue = "0 SslBundles beans",
                    beanName = null,
                    description = "TLS/mTLS SSL bundle properties are configured under $propertyKey, but zero SslBundles beans exist in the live ApplicationContext.",
                    remediation = BUNDLE_REMEDIATION,
                    severity = severity,
                ),
            )
        }

        val (beanName, sslBundles) = selectPrimarySslBundles(context, sslBundlesBeans)
        val violations = mutableListOf<LiveVerificationViolation>()
        val sslInfo = runCatching { SslInfo(sslBundles) }.getOrNull()
        val validatedCertificatesForBundles = mutableSetOf<String>()

        if (hasSpringBundles) {
            val sslProperties = runCatching {
                Binder.get(env).bind("spring.ssl", SslProperties::class.java).orElse(null)
            }.getOrNull()

            if (sslProperties != null) {
                for ((name, props) in sslProperties.bundle.pem) {
                    verifyConfiguredBundle(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        sslBundles = sslBundles,
                        sslInfo = sslInfo,
                        configured = configured,
                        kind = "pem",
                        bundleName = name,
                        props = props,
                        expectsKeystore = !props.keystore.certificate.isNullOrBlank(),
                        expectsTruststore = !props.truststore.certificate.isNullOrBlank(),
                        validatedCertBundles = validatedCertificatesForBundles,
                        violations = violations,
                    )
                }
                for ((name, props) in sslProperties.bundle.jks) {
                    verifyConfiguredBundle(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        sslBundles = sslBundles,
                        sslInfo = sslInfo,
                        configured = configured,
                        kind = "jks",
                        bundleName = name,
                        props = props,
                        expectsKeystore = !props.keystore.location.isNullOrBlank(),
                        expectsTruststore = !props.truststore.location.isNullOrBlank(),
                        validatedCertBundles = validatedCertificatesForBundles,
                        violations = violations,
                    )
                }
            }
        }

        if (serverBundleName != null) {
            val liveServerBundle = runCatching { sslBundles.getBundle(serverBundleName) }.getOrNull()
            if (liveServerBundle == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "server.ssl.bundle",
                    expectedValue = "SslBundle '$serverBundleName' registered in SslBundles",
                    actualValue = "missing (registered bundles: ${sslBundles.bundleNames.sorted()})",
                    beanName = beanName,
                    description = "server.ssl.bundle='$serverBundleName' references an SSL bundle that is not registered in live SslBundles bean '$beanName'.",
                    remediation = SERVER_SSL_REMEDIATION,
                    severity = severity,
                )
            } else if (validatedCertificatesForBundles.add(serverBundleName)) {
                verifyCertificateValidity(
                    checkId, severity, beanName, sslInfo, serverBundleName, "server.ssl.bundle", violations,
                )
            }

            if (ClassUtils.isPresent(
                    "org.springframework.boot.web.server.AbstractConfigurableWebServerFactory",
                    context.classLoader,
                )
            ) {
                val expectedClientAuth = BuiltInLiveChecks.resolveProperty(env, configured, "server.ssl.client-auth")
                    ?.trim()?.takeIf { it.isNotEmpty() }
                SslWebServerLiveCheckHelper.verifyWebServerFactorySsl(
                    checkId = checkId,
                    severity = severity,
                    context = context,
                    expectedBundleName = serverBundleName,
                    expectedClientAuth = expectedClientAuth,
                    violations = violations,
                )
            }
        }

        for ((index, sniBundleName) in serverNameBundles.withIndex()) {
            val liveSniBundle = runCatching { sslBundles.getBundle(sniBundleName) }.getOrNull()
            if (liveSniBundle == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "server.ssl.server-name-bundles[$index].bundle",
                    expectedValue = "SslBundle '$sniBundleName' registered in SslBundles",
                    actualValue = "missing (registered bundles: ${sslBundles.bundleNames.sorted()})",
                    beanName = beanName,
                    description = "SNI entry server.ssl.server-name-bundles[$index].bundle='$sniBundleName' references an SSL bundle not registered in live SslBundles bean '$beanName'.",
                    remediation = SERVER_SSL_REMEDIATION,
                    severity = severity,
                )
            } else if (validatedCertificatesForBundles.add(sniBundleName)) {
                verifyCertificateValidity(
                    checkId,
                    severity,
                    beanName,
                    sslInfo,
                    sniBundleName,
                    "server.ssl.server-name-bundles[$index].bundle",
                    violations,
                )
            }
        }

        return violations
    }

    private fun verifyConfiguredBundle(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        sslBundles: SslBundles,
        sslInfo: SslInfo?,
        configured: Set<String>,
        kind: String,
        bundleName: String,
        props: SslBundleProperties,
        expectsKeystore: Boolean,
        expectsTruststore: Boolean,
        validatedCertBundles: MutableSet<String>,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val basePrefix = "spring.ssl.bundle.$kind.$bundleName"
        val liveBundle: SslBundle? = runCatching { sslBundles.getBundle(bundleName) }.getOrNull()
        if (liveBundle == null) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = basePrefix,
                expectedValue = "SslBundle '$bundleName' registered in SslBundles",
                actualValue = "missing (registered bundles: ${sslBundles.bundleNames.sorted()})",
                beanName = beanName,
                description = "Configured SSL bundle '$bundleName' ($basePrefix.*) is missing from live SslBundles bean '$beanName' (e.g., custom SslBundles/SslBundleRegistry shadowed YAML bundle definitions).",
                remediation = BUNDLE_REMEDIATION,
                severity = severity,
            )
            return
        }

        val protocolExplicitlySet = BuiltInLiveChecks.hasAnyPrefix(configured, "$basePrefix.protocol")
        if (protocolExplicitlySet && !liveBundle.protocol.equals(props.protocol, ignoreCase = true)) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "$basePrefix.protocol",
                expectedValue = props.protocol,
                actualValue = liveBundle.protocol,
                beanName = beanName,
                description = "Live SslBundle '$bundleName' in '$beanName' has protocol='${liveBundle.protocol}' instead of configured '${props.protocol}'.",
                remediation = BUNDLE_REMEDIATION,
                severity = severity,
            )
        }

        val expectedEnabledProtocols = props.options.enabledProtocols
        if (!expectedEnabledProtocols.isNullOrEmpty()) {
            val actualProtocols = SslOptions.asSet(liveBundle.options.enabledProtocols).orEmpty()
            if (actualProtocols != expectedEnabledProtocols) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "$basePrefix.options.enabled-protocols",
                    expectedValue = expectedEnabledProtocols.sorted().joinToString(),
                    actualValue = actualProtocols.sorted().joinToString().ifEmpty { "default (unrestricted)" },
                    beanName = beanName,
                    description = "Live SslBundle '$bundleName' in '$beanName' enabledProtocols=${actualProtocols.sorted()} does not match configured ${expectedEnabledProtocols.sorted()}.",
                    remediation = BUNDLE_REMEDIATION,
                    severity = severity,
                )
            }
        }

        val expectedCiphers = props.options.ciphers
        if (!expectedCiphers.isNullOrEmpty()) {
            val actualCiphers = SslOptions.asSet(liveBundle.options.ciphers).orEmpty()
            if (actualCiphers != expectedCiphers) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "$basePrefix.options.ciphers",
                    expectedValue = expectedCiphers.sorted().joinToString(),
                    actualValue = actualCiphers.sorted().joinToString().ifEmpty { "default (unrestricted)" },
                    beanName = beanName,
                    description = "Live SslBundle '$bundleName' in '$beanName' ciphers=${actualCiphers.sorted()} does not match configured ${expectedCiphers.sorted()}.",
                    remediation = BUNDLE_REMEDIATION,
                    severity = severity,
                )
            }
        }

        if (expectsKeystore && liveBundle.stores.keyStore == null) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "$basePrefix.keystore",
                expectedValue = "non-null KeyStore loaded in SslBundle '$bundleName'",
                actualValue = "null KeyStore",
                beanName = beanName,
                description = "Configured keystore for SSL bundle '$bundleName' ($basePrefix.keystore.*) was not loaded into live SslBundle '$bundleName'.",
                remediation = BUNDLE_REMEDIATION,
                severity = severity,
            )
        }

        if (expectsTruststore && liveBundle.stores.trustStore == null) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "$basePrefix.truststore",
                expectedValue = "non-null TrustStore loaded in SslBundle '$bundleName'",
                actualValue = "null TrustStore",
                beanName = beanName,
                description = "Configured mTLS/TLS truststore for SSL bundle '$bundleName' ($basePrefix.truststore.*) was not loaded into live SslBundle '$bundleName'.",
                remediation = BUNDLE_REMEDIATION,
                severity = severity,
            )
        }

        if (validatedCertBundles.add(bundleName)) {
            verifyCertificateValidity(checkId, severity, beanName, sslInfo, bundleName, basePrefix, violations)
        }
    }

    private fun verifyCertificateValidity(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        sslInfo: SslInfo?,
        bundleName: String,
        propertyKey: String,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val bundleInfo = runCatching { sslInfo?.getBundle(bundleName) }.getOrNull() ?: return
        val allChains = buildList {
            addAll(bundleInfo.certificateChains.map { "keystore" to it })
            addAll(bundleInfo.trustStoreCertificateChains.map { "truststore" to it })
        }
        for ((storeKind, chain) in allChains) {
            for (cert in chain.certificates) {
                val validity = cert.validity ?: continue
                if (!validity.status.isValid) {
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "$propertyKey.$storeKind",
                        expectedValue = "VALID certificate in bundle '$bundleName' ($storeKind alias '${chain.alias}')",
                        actualValue = "${validity.status} (subject='${cert.subject}', validityEnds=${cert.validityEnds})",
                        beanName = beanName,
                        description = "SSL bundle '$bundleName' ($storeKind alias '${chain.alias}') contains a ${validity.status} certificate: ${validity.message ?: cert.subject}.",
                        remediation = BUNDLE_REMEDIATION,
                        severity = severity,
                    )
                }
            }
        }
    }

    private fun bindServerNameBundles(environment: ConfigurableEnvironment): List<String> {
        val entryMapType = ResolvableType.forClassWithGenerics(Map::class.java, String::class.java, String::class.java)
        val listType = ResolvableType.forClassWithGenerics(List::class.java, entryMapType)
        val entries: List<Map<String, String>> = runCatching {
            Binder.get(environment)
                .bind("server.ssl.server-name-bundles", Bindable.of<List<Map<String, String>>>(listType))
                .orElse(emptyList())
        }.getOrNull() ?: emptyList()

        return entries.mapNotNull { entry ->
            entry.entries.firstOrNull { (k, _) ->
                OrphanedPropertyGuard.normalizeKey(k) == "bundle"
            }?.value?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    private fun selectPrimarySslBundles(
        context: ConfigurableApplicationContext,
        beans: Map<String, SslBundles>,
    ): Pair<String, SslBundles> {
        if (beans.size == 1) {
            val entry = beans.entries.single()
            return entry.key to entry.value
        }
        val primary = runCatching { context.getBean(SslBundles::class.java) }.getOrNull()
        if (primary != null) {
            val name = beans.entries.firstOrNull { it.value === primary }?.key ?: beans.keys.first()
            return name to primary
        }
        val first = beans.entries.first()
        return first.key to first.value
    }

    internal const val SERVER_REMEDIATION = SERVER_SSL_REMEDIATION
}

private object SslWebServerLiveCheckHelper {
    fun verifyWebServerFactorySsl(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        expectedBundleName: String,
        expectedClientAuth: String?,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val factories = context.getBeansOfType(AbstractConfigurableWebServerFactory::class.java)
        if (factories.isEmpty()) return

        for ((beanName, factory) in factories) {
            val ssl = factory.ssl
            if (ssl == null || !ssl.isEnabled || ssl.bundle != expectedBundleName) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "server.ssl.bundle",
                    expectedValue = "enabled SSL using bundle '$expectedBundleName'",
                    actualValue = when {
                        ssl == null -> "null Ssl (TLS disabled)"
                        !ssl.isEnabled -> "Ssl(enabled=false, bundle=${ssl.bundle})"
                        else -> "Ssl(enabled=true, bundle=${ssl.bundle})"
                    },
                    beanName = beanName,
                    description = "Configured server.ssl.bundle='$expectedBundleName' was not applied to live WebServerFactory '$beanName' (observed ssl=${ssl?.let { "enabled=${it.isEnabled}, bundle=${it.bundle}" } ?: "null"}).",
                    remediation = SslBundlesLiveCheckHelper.SERVER_REMEDIATION,
                    severity = severity,
                )
            } else if (factory.sslBundles == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "server.ssl.bundle",
                    expectedValue = "non-null SslBundles attached to WebServerFactory '$beanName'",
                    actualValue = "null SslBundles",
                    beanName = beanName,
                    description = "WebServerFactory '$beanName' references server.ssl.bundle='$expectedBundleName' but has no SslBundles attached.",
                    remediation = SslBundlesLiveCheckHelper.SERVER_REMEDIATION,
                    severity = severity,
                )
            }

            if (expectedClientAuth != null) {
                val actualClientAuth = ssl?.clientAuth?.name
                if (actualClientAuth == null || !actualClientAuth.equals(expectedClientAuth, ignoreCase = true)) {
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "server.ssl.client-auth",
                        expectedValue = expectedClientAuth.uppercase(Locale.ROOT),
                        actualValue = actualClientAuth ?: "NONE",
                        beanName = beanName,
                        description = "Configured mTLS server.ssl.client-auth=$expectedClientAuth was not applied to live WebServerFactory '$beanName' (actual clientAuth=${actualClientAuth ?: "NONE"}).",
                        remediation = SslBundlesLiveCheckHelper.SERVER_REMEDIATION,
                        severity = severity,
                    )
                }
            }
        }
    }
}

private object OtlpTracingLiveCheckHelper {

    private const val REMEDIATION =
        "In Spring Boot 4.1+, migrate legacy management.otlp.tracing.* keys to management.opentelemetry.tracing.export.otlp.*, ensure spring-boot-starter-opentelemetry is on the classpath, configure management.opentelemetry.tracing.export.otlp.endpoint (or shared management.opentelemetry.otlp.endpoint), and verify transport (http vs grpc) and SSL bundle names."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val hasLegacyKeys = BuiltInLiveChecks.hasAnyPrefix(configured, "management.otlp.tracing")
        val hasBoot41Keys = BuiltInLiveChecks.hasAnyPrefix(configured, "management.opentelemetry.tracing.export.otlp")
        val configuredTransport = (
            BuiltInLiveChecks.resolveProperty(env, configured, "management.opentelemetry.tracing.export.otlp.transport")
                ?: BuiltInLiveChecks.resolveProperty(env, configured, "management.otlp.tracing.transport")
            )?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "http"

        val httpExporters = context.getBeansOfType(OtlpHttpSpanExporter::class.java)
        val grpcExporters = context.getBeansOfType(OtlpGrpcSpanExporter::class.java)
        val violations = mutableListOf<LiveVerificationViolation>()
        val primaryPropertyKey = if (hasBoot41Keys) {
            "management.opentelemetry.tracing.export.otlp.*"
        } else {
            "management.otlp.tracing.*"
        }

        if (httpExporters.isEmpty() && grpcExporters.isEmpty()) {
            val legacyHint = if (hasLegacyKeys && !hasBoot41Keys) {
                " Note: in Spring Boot 4.1+, management.otlp.tracing.* was renamed to management.opentelemetry.tracing.export.otlp.* and legacy keys are silently ignored."
            } else {
                ""
            }
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = primaryPropertyKey,
                expectedValue = if (configuredTransport == "grpc") {
                    ">= 1 OtlpGrpcSpanExporter bean"
                } else {
                    ">= 1 OtlpHttpSpanExporter bean"
                },
                actualValue = "0 OTLP SpanExporter beans (traces are not exported over OTLP)",
                beanName = null,
                description = "OTLP tracing export properties are configured ($primaryPropertyKey), but zero OtlpHttpSpanExporter / OtlpGrpcSpanExporter beans exist in the live ApplicationContext.$legacyHint",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        val transportKey = if (BuiltInLiveChecks.resolveProperty(
                env,
                configured,
                "management.opentelemetry.tracing.export.otlp.transport",
            ) != null
        ) {
            "management.opentelemetry.tracing.export.otlp.transport"
        } else {
            "management.otlp.tracing.transport"
        }

        if (configuredTransport == "grpc" && grpcExporters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = transportKey,
                expectedValue = "OtlpGrpcSpanExporter (transport=grpc)",
                actualValue = "OtlpHttpSpanExporter (${httpExporters.keys.sorted()})",
                beanName = httpExporters.keys.sorted().firstOrNull(),
                description = "OTLP tracing transport is configured as 'grpc', but live context only contains OtlpHttpSpanExporter bean(s) ${httpExporters.keys.sorted()}.",
                remediation = REMEDIATION,
                severity = severity,
            )
        } else if (configuredTransport == "http" && httpExporters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = transportKey,
                expectedValue = "OtlpHttpSpanExporter (transport=http)",
                actualValue = "OtlpGrpcSpanExporter (${grpcExporters.keys.sorted()})",
                beanName = grpcExporters.keys.sorted().firstOrNull(),
                description = "OTLP tracing transport is configured as 'http', but live context only contains OtlpGrpcSpanExporter bean(s) ${grpcExporters.keys.sorted()}.",
                remediation = REMEDIATION,
                severity = severity,
            )
        }

        val sslBundleName = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "management.opentelemetry.tracing.export.otlp.ssl.bundle",
        )?.trim()?.takeIf { it.isNotEmpty() }
        if (sslBundleName != null) {
            verifyOtlpSslBundle(
                checkId = checkId,
                severity = severity,
                context = context,
                propertyKey = "management.opentelemetry.tracing.export.otlp.ssl.bundle",
                bundleName = sslBundleName,
                remediation = REMEDIATION,
                violations = violations,
            )
        }

        return violations
    }

    internal fun verifyOtlpSslBundle(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        propertyKey: String,
        bundleName: String,
        remediation: String,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        if (!ClassUtils.isPresent("org.springframework.boot.ssl.SslBundles", context.classLoader)) return
        val sslBundlesBeans = context.getBeansOfType(SslBundles::class.java)
        if (sslBundlesBeans.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = propertyKey,
                expectedValue = "SslBundles containing '$bundleName'",
                actualValue = "0 SslBundles beans",
                beanName = null,
                description = "$propertyKey='$bundleName' is configured, but zero SslBundles beans exist in the live ApplicationContext.",
                remediation = remediation,
                severity = severity,
            )
            return
        }
        val (beanName, sslBundles) = sslBundlesBeans.entries.first()
        val liveBundle = runCatching { sslBundles.getBundle(bundleName) }.getOrNull()
        if (liveBundle == null) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = propertyKey,
                expectedValue = "SslBundle '$bundleName' registered in SslBundles",
                actualValue = "missing (registered bundles: ${sslBundles.bundleNames.sorted()})",
                beanName = beanName,
                description = "$propertyKey='$bundleName' references an SSL bundle not registered in live SslBundles bean '$beanName'.",
                remediation = remediation,
                severity = severity,
            )
        }
    }
}

private object OtlpLoggingLiveCheckHelper {

    private const val REMEDIATION =
        "In Spring Boot 4.1+, migrate legacy management.otlp.logging.* keys to management.opentelemetry.logging.export.otlp.*, ensure spring-boot-starter-opentelemetry is on the classpath, configure management.opentelemetry.logging.export.otlp.endpoint (or shared management.opentelemetry.otlp.endpoint), and verify transport (http vs grpc) and SSL bundle names."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val hasLegacyKeys = BuiltInLiveChecks.hasAnyPrefix(configured, "management.otlp.logging")
        val hasBoot41Keys = BuiltInLiveChecks.hasAnyPrefix(configured, "management.opentelemetry.logging.export.otlp")
        val configuredTransport = (
            BuiltInLiveChecks.resolveProperty(env, configured, "management.opentelemetry.logging.export.otlp.transport")
                ?: BuiltInLiveChecks.resolveProperty(env, configured, "management.otlp.logging.transport")
            )?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "http"

        val httpExporters = context.getBeansOfType(OtlpHttpLogRecordExporter::class.java)
        val grpcExporters = context.getBeansOfType(OtlpGrpcLogRecordExporter::class.java)
        val violations = mutableListOf<LiveVerificationViolation>()
        val primaryPropertyKey = if (hasBoot41Keys) {
            "management.opentelemetry.logging.export.otlp.*"
        } else {
            "management.otlp.logging.*"
        }

        if (httpExporters.isEmpty() && grpcExporters.isEmpty()) {
            val legacyHint = if (hasLegacyKeys && !hasBoot41Keys) {
                " Note: in Spring Boot 4.1+, management.otlp.logging.* was renamed to management.opentelemetry.logging.export.otlp.* and legacy keys are silently ignored."
            } else {
                ""
            }
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = primaryPropertyKey,
                expectedValue = if (configuredTransport == "grpc") {
                    ">= 1 OtlpGrpcLogRecordExporter bean"
                } else {
                    ">= 1 OtlpHttpLogRecordExporter bean"
                },
                actualValue = "0 OTLP LogRecordExporter beans (logs are not exported over OTLP)",
                beanName = null,
                description = "OTLP logging export properties are configured ($primaryPropertyKey), but zero OtlpHttpLogRecordExporter / OtlpGrpcLogRecordExporter beans exist in the live ApplicationContext.$legacyHint",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        val transportKey = if (BuiltInLiveChecks.resolveProperty(
                env,
                configured,
                "management.opentelemetry.logging.export.otlp.transport",
            ) != null
        ) {
            "management.opentelemetry.logging.export.otlp.transport"
        } else {
            "management.otlp.logging.transport"
        }

        if (configuredTransport == "grpc" && grpcExporters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = transportKey,
                expectedValue = "OtlpGrpcLogRecordExporter (transport=grpc)",
                actualValue = "OtlpHttpLogRecordExporter (${httpExporters.keys.sorted()})",
                beanName = httpExporters.keys.sorted().firstOrNull(),
                description = "OTLP logging transport is configured as 'grpc', but live context only contains OtlpHttpLogRecordExporter bean(s) ${httpExporters.keys.sorted()}.",
                remediation = REMEDIATION,
                severity = severity,
            )
        } else if (configuredTransport == "http" && httpExporters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = transportKey,
                expectedValue = "OtlpHttpLogRecordExporter (transport=http)",
                actualValue = "OtlpGrpcLogRecordExporter (${grpcExporters.keys.sorted()})",
                beanName = grpcExporters.keys.sorted().firstOrNull(),
                description = "OTLP logging transport is configured as 'http', but live context only contains OtlpGrpcLogRecordExporter bean(s) ${grpcExporters.keys.sorted()}.",
                remediation = REMEDIATION,
                severity = severity,
            )
        }

        val sslBundleName = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "management.opentelemetry.logging.export.otlp.ssl.bundle",
        )?.trim()?.takeIf { it.isNotEmpty() }
        if (sslBundleName != null) {
            OtlpTracingLiveCheckHelper.verifyOtlpSslBundle(
                checkId = checkId,
                severity = severity,
                context = context,
                propertyKey = "management.opentelemetry.logging.export.otlp.ssl.bundle",
                bundleName = sslBundleName,
                remediation = REMEDIATION,
                violations = violations,
            )
        }

        return violations
    }
}

private object HttpClientLiveCheckHelper {

    private const val REMEDIATION =
        "Add spring-boot-starter-restclient / spring-boot-starter-webclient, migrate legacy spring.http.client.* / spring.http.reactiveclient.* properties to spring.http.clients.*, and customize clients via RestClientCustomizer, WebClientCustomizer, ClientHttpRequestFactoryBuilderCustomizer, or ClientHttpConnectorBuilderCustomizer instead of defining bare HttpClientSettings / RestClient.Builder / WebClient.Builder / ClientHttpRequestFactory / ClientHttpConnector beans."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val settingsBeans = context.getBeansOfType(HttpClientSettings::class.java)
        val violations = mutableListOf<LiveVerificationViolation>()

        if (settingsBeans.isEmpty()) {
            val primaryKey = when {
                BuiltInLiveChecks.hasAnyPrefix(configured, "spring.http.clients") -> "spring.http.clients.*"
                BuiltInLiveChecks.hasAnyPrefix(configured, "spring.http.client") -> "spring.http.client.*"
                else -> "spring.http.reactiveclient.*"
            }
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = primaryKey,
                expectedValue = ">= 1 HttpClientSettings bean",
                actualValue = "0 HttpClientSettings beans",
                beanName = null,
                description = "HTTP client settings are configured under $primaryKey, but zero HttpClientSettings beans exist in the live ApplicationContext (in Spring Boot 4, spring-boot-starter-webmvc / webflux do not include spring-boot-starter-restclient / spring-boot-starter-webclient).",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        val (beanName, settings) = selectPrimarySettings(context, settingsBeans)

        val connectTimeout = resolveFirstWithKey(
            env,
            configured,
            "spring.http.clients.connect-timeout",
            "spring.http.client.connect-timeout",
            "spring.http.reactiveclient.connect-timeout",
        )
        if (connectTimeout != null) {
            val (key, rawVal) = connectTimeout
            val expectedMs = BuiltInLiveChecks.parseDurationMillis(rawVal)
            val actualMs = settings.connectTimeout()?.toMillis()
            if (expectedMs != null && actualMs != expectedMs) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = key,
                    expectedValue = "${expectedMs}ms",
                    actualValue = actualMs?.let { "${it}ms" } ?: "null (default/unbounded)",
                    beanName = beanName,
                    description = "Configured $key=$rawVal was not applied to live HttpClientSettings '$beanName' (observed connectTimeout=${actualMs?.let { "${it}ms" } ?: "null"})${legacyHint(key)}.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        val readTimeout = resolveFirstWithKey(
            env,
            configured,
            "spring.http.clients.read-timeout",
            "spring.http.client.read-timeout",
            "spring.http.reactiveclient.read-timeout",
        )
        if (readTimeout != null) {
            val (key, rawVal) = readTimeout
            val expectedMs = BuiltInLiveChecks.parseDurationMillis(rawVal)
            val actualMs = settings.readTimeout()?.toMillis()
            if (expectedMs != null && actualMs != expectedMs) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = key,
                    expectedValue = "${expectedMs}ms",
                    actualValue = actualMs?.let { "${it}ms" } ?: "null (default/unbounded)",
                    beanName = beanName,
                    description = "Configured $key=$rawVal was not applied to live HttpClientSettings '$beanName' (observed readTimeout=${actualMs?.let { "${it}ms" } ?: "null"})${legacyHint(key)}.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        val redirects = resolveFirstWithKey(
            env,
            configured,
            "spring.http.clients.redirects",
            "spring.http.client.redirects",
            "spring.http.reactiveclient.redirects",
        )
        if (redirects != null) {
            val (key, rawVal) = redirects
            val expectedToken = normalizeEnumToken(rawVal)
            val actualName = settings.redirects()?.name
            if (actualName == null || normalizeEnumToken(actualName) != expectedToken) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = key,
                    expectedValue = rawVal,
                    actualValue = actualName ?: "null (default)",
                    beanName = beanName,
                    description = "Configured $key=$rawVal was not applied to live HttpClientSettings '$beanName' (observed redirects=${actualName ?: "null"})${legacyHint(key)}.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        val cookieHandling = resolveFirstWithKey(
            env,
            configured,
            "spring.http.clients.cookie-handling",
        )
        if (cookieHandling != null) {
            val (key, rawVal) = cookieHandling
            val expectedToken = normalizeEnumToken(rawVal)
            val actualName = settings.cookieHandling()?.name
            if (actualName == null || normalizeEnumToken(actualName) != expectedToken) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = key,
                    expectedValue = rawVal,
                    actualValue = actualName ?: "null (default)",
                    beanName = beanName,
                    description = "Configured $key=$rawVal was not applied to live HttpClientSettings '$beanName' (observed cookieHandling=${actualName ?: "null"}).",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        val sslBundle = resolveFirstWithKey(
            env,
            configured,
            "spring.http.clients.ssl.bundle",
            "spring.http.client.ssl.bundle",
            "spring.http.reactiveclient.ssl.bundle",
        )
        if (sslBundle != null) {
            val (key, bundleName) = sslBundle
            if (settings.sslBundle() == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = key,
                    expectedValue = "non-null SslBundle '$bundleName' wired into HttpClientSettings",
                    actualValue = "null SslBundle",
                    beanName = beanName,
                    description = "Configured $key='$bundleName' was not applied to live HttpClientSettings '$beanName' (sslBundle is null)${legacyHint(key)}.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        // Check for custom @Bean RestClient.Builder / WebClient.Builder / ClientHttpRequestFactory / ClientHttpConnector
        // silently backing off Spring Boot's auto-configured wiring that applies HttpClientSettings & customizers.
        checkCustomClientBeanBackOffs(checkId, severity, context, violations)

        return violations
    }

    private fun checkCustomClientBeanBackOffs(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val report = runCatching { ConditionEvaluationReport.get(context.beanFactory) }.getOrNull() ?: return
        val watchedMethods = listOf(
            "RestClientAutoConfiguration#restClientBuilder" to "RestClient.Builder",
            "WebClientAutoConfiguration#webClientBuilder" to "WebClient.Builder",
            "ImperativeHttpClientAutoConfiguration#clientHttpRequestFactory" to "ClientHttpRequestFactory",
            "ReactiveHttpClientAutoConfiguration#clientHttpConnector" to "ClientHttpConnector",
        )
        for ((pattern, beanTypeLabel) in watchedMethods) {
            for ((source, outcomes) in report.conditionAndOutcomesBySource) {
                if (!outcomes.isFullMatch && OrphanedPropertyGuard.matchesSourceName(source, pattern)) {
                    val missingBeanReason = outcomes
                        .filter { !it.outcome.isMatch }
                        .mapNotNull { it.outcome.message }
                        .firstOrNull { msg ->
                            msg.contains("ConditionalOnMissingBean", ignoreCase = true) ||
                                msg.contains("found bean", ignoreCase = true)
                        }
                    if (missingBeanReason != null) {
                        violations += LiveVerificationViolation(
                            checkId = checkId,
                            propertyKey = "spring.http.clients.*",
                            expectedValue = "Auto-configured $pattern applying HttpClientSettings & customizers",
                            actualValue = "BACKED_OFF ($missingBeanReason)",
                            beanName = beanTypeLabel,
                            description = "spring.http.clients.* is configured, but $pattern backed off due to a custom @Bean $beanTypeLabel ($missingBeanReason), which can silently bypass auto-configured timeouts, SSL bundles, and RestClientCustomizer/WebClientCustomizer beans.",
                            remediation = REMEDIATION,
                            severity = severity,
                        )
                    }
                }
            }
        }
    }

    private fun resolveFirstWithKey(
        env: ConfigurableEnvironment,
        configured: Set<String>,
        vararg keys: String,
    ): Pair<String, String>? {
        for (key in keys) {
            val value = BuiltInLiveChecks.resolveProperty(env, configured, key)?.trim()?.takeIf { it.isNotEmpty() }
            if (value != null) return key to value
        }
        return null
    }

    private fun legacyHint(key: String): String =
        if (key.startsWith("spring.http.client.") || key.startsWith("spring.http.reactiveclient.")) {
            " (in Spring Boot 4, '$key' was replaced by 'spring.http.clients.*' and is no longer bound into HttpClientsProperties)"
        } else {
            ""
        }

    private fun normalizeEnumToken(raw: String): String =
        raw.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)

    private fun selectPrimarySettings(
        context: ConfigurableApplicationContext,
        beans: Map<String, HttpClientSettings>,
    ): Pair<String, HttpClientSettings> {
        if (beans.size == 1) {
            val entry = beans.entries.single()
            return entry.key to entry.value
        }
        val primary = runCatching { context.getBean(HttpClientSettings::class.java) }.getOrNull()
        if (primary != null) {
            val name = beans.entries.firstOrNull { it.value === primary }?.key ?: beans.keys.first()
            return name to primary
        }
        val first = beans.entries.first()
        return first.key to first.value
    }
}

private object Resilience4jLiveCheckHelper {

    internal const val REMEDIATION =
        "Add io.github.resilience4j:resilience4j-spring-boot4 (on Spring Boot 4) and customize instances via Resilience4j *ConfigCustomizer beans instead of defining a custom Registry bean that silently ignores YAML resilience4j.* settings."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val cl = context.classLoader
        val violations = mutableListOf<LiveVerificationViolation>()

        if (BuiltInLiveChecks.hasAnyPrefix(configured, "resilience4j.circuitbreaker") &&
            ClassUtils.isPresent("io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry", cl)
        ) {
            Resilience4jCircuitBreakerHelper.verify(checkId, severity, context, violations)
        }

        if (BuiltInLiveChecks.hasAnyPrefix(configured, "resilience4j.retry") &&
            ClassUtils.isPresent("io.github.resilience4j.retry.RetryRegistry", cl)
        ) {
            Resilience4jRetryHelper.verify(checkId, severity, context, violations)
        }

        if (BuiltInLiveChecks.hasAnyPrefix(configured, "resilience4j.ratelimiter") &&
            ClassUtils.isPresent("io.github.resilience4j.ratelimiter.RateLimiterRegistry", cl)
        ) {
            Resilience4jRateLimiterHelper.verify(checkId, severity, context, violations)
        }

        if (BuiltInLiveChecks.hasAnyPrefix(configured, "resilience4j.bulkhead") &&
            ClassUtils.isPresent("io.github.resilience4j.bulkhead.BulkheadRegistry", cl)
        ) {
            Resilience4jBulkheadHelper.verify(checkId, severity, context, violations)
        }

        if (BuiltInLiveChecks.hasAnyPrefix(configured, "resilience4j.thread-pool-bulkhead") &&
            ClassUtils.isPresent("io.github.resilience4j.bulkhead.ThreadPoolBulkheadRegistry", cl)
        ) {
            Resilience4jThreadPoolBulkheadHelper.verify(checkId, severity, context, violations)
        }

        if (BuiltInLiveChecks.hasAnyPrefix(configured, "resilience4j.timelimiter") &&
            ClassUtils.isPresent("io.github.resilience4j.timelimiter.TimeLimiterRegistry", cl)
        ) {
            Resilience4jTimeLimiterHelper.verify(checkId, severity, context, violations)
        }

        return violations
    }

    internal fun bindInstances(environment: ConfigurableEnvironment, prefix: String): Map<String, Map<String, String>> {
        val innerMapType = ResolvableType.forClassWithGenerics(Map::class.java, String::class.java, Any::class.java)
        val outerMapType = ResolvableType.forClassWithGenerics(
            Map::class.java,
            ResolvableType.forClass(String::class.java),
            innerMapType,
        )
        val raw: Map<String, Map<String, Any>> = runCatching {
            Binder.get(environment)
                .bind("$prefix.instances", Bindable.of<Map<String, Map<String, Any>>>(outerMapType))
                .orElse(emptyMap())
        }.getOrNull() ?: emptyMap()

        val result = linkedMapOf<String, Map<String, String>>()
        for ((instanceName, props) in raw) {
            if (instanceName.isBlank()) continue
            val map = linkedMapOf<String, String>()
            for ((k, v) in props) {
                val key = k.trim().takeIf { it.isNotEmpty() } ?: continue
                val value = v.toString().trim().takeIf { it.isNotEmpty() } ?: continue
                map[key] = value
            }
            if (map.isNotEmpty()) {
                result[instanceName] = map
            }
        }
        return result
    }

    internal fun findProp(props: Map<String, String>, canonicalKey: String): String? {
        val target = OrphanedPropertyGuard.normalizeKey(canonicalKey)
        return props.entries.firstOrNull { (k, _) ->
            OrphanedPropertyGuard.normalizeKey(k) == target
        }?.value
    }

    internal fun <T : Any> selectPrimaryBean(
        context: ConfigurableApplicationContext,
        beans: Map<String, T>,
        type: Class<T>,
    ): Pair<String, T> {
        if (beans.size == 1) {
            val entry = beans.entries.single()
            return entry.key to entry.value
        }
        val primary = runCatching { context.getBean(type) }.getOrNull()
        if (primary != null) {
            val name = beans.entries.firstOrNull { it.value === primary }?.key ?: beans.keys.first()
            return name to primary
        }
        val first = beans.entries.first()
        return first.key to first.value
    }
}

private object Resilience4jCircuitBreakerHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = context.getBeansOfType(CircuitBreakerRegistry::class.java)
        if (registries.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "resilience4j.circuitbreaker.*",
                expectedValue = ">= 1 CircuitBreakerRegistry bean",
                actualValue = "0 CircuitBreakerRegistry beans",
                beanName = null,
                description = "resilience4j.circuitbreaker.* properties are configured, but zero CircuitBreakerRegistry beans exist in the live ApplicationContext.",
                remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                severity = severity,
            )
            return
        }

        val (beanName, registry) = Resilience4jLiveCheckHelper.selectPrimaryBean(
            context,
            registries,
            CircuitBreakerRegistry::class.java,
        )
        val instances = Resilience4jLiveCheckHelper.bindInstances(context.environment, "resilience4j.circuitbreaker")
        for ((name, props) in instances) {
            val cb = registry.find(name).orElse(null)
            if (cb == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.circuitbreaker.instances.$name",
                    expectedValue = "CircuitBreaker '$name' registered in CircuitBreakerRegistry",
                    actualValue = "missing from '$beanName'",
                    beanName = beanName,
                    description = "Configured CircuitBreaker instance '$name' is missing from live CircuitBreakerRegistry '$beanName'.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
                continue
            }

            val cfg = cb.circuitBreakerConfig
            val expectedThreshold = Resilience4jLiveCheckHelper.findProp(props, "failure-rate-threshold")?.toFloatOrNull()
            if (expectedThreshold != null && cfg.failureRateThreshold != expectedThreshold) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.circuitbreaker.instances.$name.failure-rate-threshold",
                    expectedValue = expectedThreshold.toString(),
                    actualValue = cfg.failureRateThreshold.toString(),
                    beanName = beanName,
                    description = "Live CircuitBreaker '$name' failureRateThreshold=${cfg.failureRateThreshold} does not match configured $expectedThreshold.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
            }

            val expectedWindow = Resilience4jLiveCheckHelper.findProp(props, "sliding-window-size")?.toIntOrNull()
            if (expectedWindow != null && cfg.slidingWindowSize != expectedWindow) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.circuitbreaker.instances.$name.sliding-window-size",
                    expectedValue = expectedWindow.toString(),
                    actualValue = cfg.slidingWindowSize.toString(),
                    beanName = beanName,
                    description = "Live CircuitBreaker '$name' slidingWindowSize=${cfg.slidingWindowSize} does not match configured $expectedWindow.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
            }

            val expectedMinCalls = Resilience4jLiveCheckHelper.findProp(props, "minimum-number-of-calls")?.toIntOrNull()
            if (expectedMinCalls != null && cfg.minimumNumberOfCalls != expectedMinCalls) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.circuitbreaker.instances.$name.minimum-number-of-calls",
                    expectedValue = expectedMinCalls.toString(),
                    actualValue = cfg.minimumNumberOfCalls.toString(),
                    beanName = beanName,
                    description = "Live CircuitBreaker '$name' minimumNumberOfCalls=${cfg.minimumNumberOfCalls} does not match configured $expectedMinCalls.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
            }
        }
    }
}

private object Resilience4jRetryHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = context.getBeansOfType(RetryRegistry::class.java)
        if (registries.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "resilience4j.retry.*",
                expectedValue = ">= 1 RetryRegistry bean",
                actualValue = "0 RetryRegistry beans",
                beanName = null,
                description = "resilience4j.retry.* properties are configured, but zero RetryRegistry beans exist in the live ApplicationContext.",
                remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                severity = severity,
            )
            return
        }

        val (beanName, registry) = Resilience4jLiveCheckHelper.selectPrimaryBean(
            context,
            registries,
            RetryRegistry::class.java,
        )
        val instances = Resilience4jLiveCheckHelper.bindInstances(context.environment, "resilience4j.retry")
        for ((name, props) in instances) {
            val retry = registry.find(name).orElse(null)
            if (retry == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.retry.instances.$name",
                    expectedValue = "Retry '$name' registered in RetryRegistry",
                    actualValue = "missing from '$beanName'",
                    beanName = beanName,
                    description = "Configured Retry instance '$name' is missing from live RetryRegistry '$beanName'.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
                continue
            }

            val expectedAttempts = Resilience4jLiveCheckHelper.findProp(props, "max-attempts")?.toIntOrNull()
            if (expectedAttempts != null && retry.retryConfig.maxAttempts != expectedAttempts) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.retry.instances.$name.max-attempts",
                    expectedValue = expectedAttempts.toString(),
                    actualValue = retry.retryConfig.maxAttempts.toString(),
                    beanName = beanName,
                    description = "Live Retry '$name' maxAttempts=${retry.retryConfig.maxAttempts} does not match configured $expectedAttempts.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
            }
        }
    }
}

private object Resilience4jRateLimiterHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = context.getBeansOfType(RateLimiterRegistry::class.java)
        if (registries.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "resilience4j.ratelimiter.*",
                expectedValue = ">= 1 RateLimiterRegistry bean",
                actualValue = "0 RateLimiterRegistry beans",
                beanName = null,
                description = "resilience4j.ratelimiter.* properties are configured, but zero RateLimiterRegistry beans exist in the live ApplicationContext.",
                remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                severity = severity,
            )
            return
        }

        val (beanName, registry) = Resilience4jLiveCheckHelper.selectPrimaryBean(
            context,
            registries,
            RateLimiterRegistry::class.java,
        )
        val instances = Resilience4jLiveCheckHelper.bindInstances(context.environment, "resilience4j.ratelimiter")
        for ((name, props) in instances) {
            val rl = registry.find(name).orElse(null)
            if (rl == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.ratelimiter.instances.$name",
                    expectedValue = "RateLimiter '$name' registered in RateLimiterRegistry",
                    actualValue = "missing from '$beanName'",
                    beanName = beanName,
                    description = "Configured RateLimiter instance '$name' is missing from live RateLimiterRegistry '$beanName'.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
                continue
            }

            val expectedLimit = Resilience4jLiveCheckHelper.findProp(props, "limit-for-period")?.toIntOrNull()
            if (expectedLimit != null && rl.rateLimiterConfig.limitForPeriod != expectedLimit) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.ratelimiter.instances.$name.limit-for-period",
                    expectedValue = expectedLimit.toString(),
                    actualValue = rl.rateLimiterConfig.limitForPeriod.toString(),
                    beanName = beanName,
                    description = "Live RateLimiter '$name' limitForPeriod=${rl.rateLimiterConfig.limitForPeriod} does not match configured $expectedLimit.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
            }
        }
    }
}

private object Resilience4jBulkheadHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = context.getBeansOfType(BulkheadRegistry::class.java)
        if (registries.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "resilience4j.bulkhead.*",
                expectedValue = ">= 1 BulkheadRegistry bean",
                actualValue = "0 BulkheadRegistry beans",
                beanName = null,
                description = "resilience4j.bulkhead.* properties are configured, but zero BulkheadRegistry beans exist in the live ApplicationContext.",
                remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                severity = severity,
            )
            return
        }

        val (beanName, registry) = Resilience4jLiveCheckHelper.selectPrimaryBean(
            context,
            registries,
            BulkheadRegistry::class.java,
        )
        val instances = Resilience4jLiveCheckHelper.bindInstances(context.environment, "resilience4j.bulkhead")
        for ((name, props) in instances) {
            val bh = registry.find(name).orElse(null)
            if (bh == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.bulkhead.instances.$name",
                    expectedValue = "Bulkhead '$name' registered in BulkheadRegistry",
                    actualValue = "missing from '$beanName'",
                    beanName = beanName,
                    description = "Configured Bulkhead instance '$name' is missing from live BulkheadRegistry '$beanName'.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
                continue
            }

            val expectedCalls = Resilience4jLiveCheckHelper.findProp(props, "max-concurrent-calls")?.toIntOrNull()
            if (expectedCalls != null && bh.bulkheadConfig.maxConcurrentCalls != expectedCalls) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.bulkhead.instances.$name.max-concurrent-calls",
                    expectedValue = expectedCalls.toString(),
                    actualValue = bh.bulkheadConfig.maxConcurrentCalls.toString(),
                    beanName = beanName,
                    description = "Live Bulkhead '$name' maxConcurrentCalls=${bh.bulkheadConfig.maxConcurrentCalls} does not match configured $expectedCalls.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
            }
        }
    }
}

private object Resilience4jThreadPoolBulkheadHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = context.getBeansOfType(ThreadPoolBulkheadRegistry::class.java)
        if (registries.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "resilience4j.thread-pool-bulkhead.*",
                expectedValue = ">= 1 ThreadPoolBulkheadRegistry bean",
                actualValue = "0 ThreadPoolBulkheadRegistry beans",
                beanName = null,
                description = "resilience4j.thread-pool-bulkhead.* properties are configured, but zero ThreadPoolBulkheadRegistry beans exist in the live ApplicationContext.",
                remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                severity = severity,
            )
            return
        }

        val (beanName, registry) = Resilience4jLiveCheckHelper.selectPrimaryBean(
            context,
            registries,
            ThreadPoolBulkheadRegistry::class.java,
        )
        val instances = Resilience4jLiveCheckHelper.bindInstances(context.environment, "resilience4j.thread-pool-bulkhead")
        for ((name, props) in instances) {
            val bh = registry.find(name).orElse(null)
            if (bh == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.thread-pool-bulkhead.instances.$name",
                    expectedValue = "ThreadPoolBulkhead '$name' registered in ThreadPoolBulkheadRegistry",
                    actualValue = "missing from '$beanName'",
                    beanName = beanName,
                    description = "Configured ThreadPoolBulkhead instance '$name' is missing from live ThreadPoolBulkheadRegistry '$beanName'.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
                continue
            }

            val config = bh.bulkheadConfig
            val expectedMax = Resilience4jLiveCheckHelper.findProp(props, "max-thread-pool-size")?.toIntOrNull()
            if (expectedMax != null && config.maxThreadPoolSize != expectedMax) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.thread-pool-bulkhead.instances.$name.max-thread-pool-size",
                    expectedValue = expectedMax.toString(),
                    actualValue = config.maxThreadPoolSize.toString(),
                    beanName = beanName,
                    description = "Live ThreadPoolBulkhead '$name' maxThreadPoolSize=${config.maxThreadPoolSize} does not match configured $expectedMax.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
            }

            val expectedCore = Resilience4jLiveCheckHelper.findProp(props, "core-thread-pool-size")?.toIntOrNull()
            if (expectedCore != null && config.coreThreadPoolSize != expectedCore) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.thread-pool-bulkhead.instances.$name.core-thread-pool-size",
                    expectedValue = expectedCore.toString(),
                    actualValue = config.coreThreadPoolSize.toString(),
                    beanName = beanName,
                    description = "Live ThreadPoolBulkhead '$name' coreThreadPoolSize=${config.coreThreadPoolSize} does not match configured $expectedCore.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
            }

            val expectedQueue = Resilience4jLiveCheckHelper.findProp(props, "queue-capacity")?.toIntOrNull()
            if (expectedQueue != null && config.queueCapacity != expectedQueue) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.thread-pool-bulkhead.instances.$name.queue-capacity",
                    expectedValue = expectedQueue.toString(),
                    actualValue = config.queueCapacity.toString(),
                    beanName = beanName,
                    description = "Live ThreadPoolBulkhead '$name' queueCapacity=${config.queueCapacity} does not match configured $expectedQueue.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
            }
        }
    }
}

private object Resilience4jTimeLimiterHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = context.getBeansOfType(TimeLimiterRegistry::class.java)
        if (registries.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "resilience4j.timelimiter.*",
                expectedValue = ">= 1 TimeLimiterRegistry bean",
                actualValue = "0 TimeLimiterRegistry beans",
                beanName = null,
                description = "resilience4j.timelimiter.* properties are configured, but zero TimeLimiterRegistry beans exist in the live ApplicationContext.",
                remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                severity = severity,
            )
            return
        }

        val (beanName, registry) = Resilience4jLiveCheckHelper.selectPrimaryBean(
            context,
            registries,
            TimeLimiterRegistry::class.java,
        )
        val instances = Resilience4jLiveCheckHelper.bindInstances(context.environment, "resilience4j.timelimiter")
        for ((name, props) in instances) {
            val tl = registry.find(name).orElse(null)
            if (tl == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.timelimiter.instances.$name",
                    expectedValue = "TimeLimiter '$name' registered in TimeLimiterRegistry",
                    actualValue = "missing from '$beanName'",
                    beanName = beanName,
                    description = "Configured TimeLimiter instance '$name' is missing from live TimeLimiterRegistry '$beanName'.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
                continue
            }

            val expectedTimeoutMs = Resilience4jLiveCheckHelper.findProp(props, "timeout-duration")
                ?.let(BuiltInLiveChecks::parseDurationMillis)
            val actualTimeoutMs = tl.timeLimiterConfig.timeoutDuration.toMillis()
            if (expectedTimeoutMs != null && actualTimeoutMs != expectedTimeoutMs) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "resilience4j.timelimiter.instances.$name.timeout-duration",
                    expectedValue = "${expectedTimeoutMs}ms",
                    actualValue = "${actualTimeoutMs}ms",
                    beanName = beanName,
                    description = "Live TimeLimiter '$name' timeoutDuration=${actualTimeoutMs}ms does not match configured ${expectedTimeoutMs}ms.",
                    remediation = Resilience4jLiveCheckHelper.REMEDIATION,
                    severity = severity,
                )
            }
        }
    }
}
