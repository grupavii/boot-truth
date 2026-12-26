package eu.grupavii.boottruth.core

import com.zaxxer.hikari.HikariDataSource
import io.micrometer.core.instrument.MeterRegistry
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter
import io.r2dbc.pool.ConnectionPool
import org.springframework.amqp.rabbit.config.AbstractRabbitListenerContainerFactory
import org.springframework.beans.BeansException
import org.springframework.boot.convert.DurationStyle
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.boot.ssl.SslBundles
import org.springframework.cache.CacheManager
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.core.task.TaskExecutor
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory
import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.scheduling.config.FixedDelayTask
import org.springframework.scheduling.config.ScheduledTaskHolder
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.web.SecurityFilterChain
import org.springframework.util.ClassUtils
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.concurrent.Executor

import javax.sql.DataSource

/**
 * Curated zero-bloat [LivePropertyCheck] catalog verifying that explicitly configured
 * properties actually took effect on live Spring Boot 4 beans.
 *
 * Every optional technology check guards class loading via [ClassUtils.isPresent] so
 * `boot-truth-core` never forces transitive dependencies onto services that don't use them.
 */
public object BuiltInLiveChecks {

    @JvmField
    public val HIKARI_POOL_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-JDBC-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.datasource.hikari")) return emptyList()
            if (!ClassUtils.isPresent("com.zaxxer.hikari.HikariDataSource", context.classLoader)) return emptyList()
            return HikariLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    @JvmField
    public val CACHE_NO_SILENT_FALLBACK: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val VIRTUAL_THREADS_EXECUTOR: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val TASK_POOL_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val KAFKA_LISTENER_VIRTUAL_THREADS: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val AMQP_RABBIT_LISTENER_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val RSOCKET_FRAGMENT_SIZE_CUSTOMIZER: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val SECURITY_FILTER_CHAIN: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val R2DBC_CONNECTION_POOL: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-R2DBC-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.r2dbc.pool")) return emptyList()
            val poolDisabled = resolveProperty(context.environment, configured, "spring.r2dbc.pool.enabled")
                ?.trim()?.equals("false", ignoreCase = true) == true
            if (poolDisabled) return emptyList()
            if (!ClassUtils.isPresent("io.r2dbc.spi.ConnectionFactory", context.classLoader)) return emptyList()

            val cfClass = ClassUtils.forName("io.r2dbc.spi.ConnectionFactory", context.classLoader)
            val cfBeans = LiveCheckSupport.findActiveSingletons(context, cfClass)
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

    @JvmField
    public val OBSERVABILITY_METRICS_EXPORT: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-OBS-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (isAnyDisabled(context.environment, configured, "management.defaults.metrics.export.enabled")) {
                return emptyList()
            }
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

    @JvmField
    public val TASK_SCHEDULING_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val VIRTUAL_THREADS_FIXED_DELAY_SCHEDULING: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-SCHED-002"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val schedulerEntry = findPrimaryTaskScheduler(context) ?: return emptyList()
            val (beanName, scheduler) = schedulerEntry
            if (scheduler !is SimpleAsyncTaskScheduler) return emptyList()

            val fixedDelayTasks = LiveCheckSupport.findActiveSingletons(context, ScheduledTaskHolder::class.java)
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

    @JvmField
    public val JACKSON_MAPPER_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
        override val id: String = "LIVE-JACKSON-001"

        override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> {
            val configured = configuredKeys(context.environment)
            if (!hasAnyPrefix(configured, "spring.jackson")) return emptyList()
            if (!ClassUtils.isPresent("tools.jackson.databind.json.JsonMapper", context.classLoader)) return emptyList()
            return JacksonLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    @JvmField
    public val OAUTH2_RESOURCE_SERVER_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val OAUTH2_CLIENT_REGISTRATIONS: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val SSL_BUNDLES_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val OBSERVABILITY_OTLP_TRACING_EXPORT: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val OBSERVABILITY_OTLP_LOGGING_EXPORT: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val HTTP_CLIENT_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val RESILIENCE4J_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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
                    "resilience4j.thread-pool-bulkhead",
                )
            ) {
                return emptyList()
            }
            return Resilience4jLiveCheckHelper.verify(id, severity, context, configured)
        }
    }

    @JvmField
    public val JPA_HIBERNATE_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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
    @JvmField
    public val JPA_OPEN_IN_VIEW_WARNING: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val DATA_REDIS_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val DATA_MONGODB_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val SPRING_SESSION_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val QUARTZ_SCHEDULER_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val MAIL_SENDER_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val GRAPHQL_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val BATCH_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val JMS_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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

    @JvmField
    public val AMQP_10_CONFIG: LivePropertyCheck = object : LivePropertyCheck {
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
    public fun defaults(): List<LivePropertyCheck> = listOf(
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
    ): Set<String> = EnvironmentPropertyLookup.collectConfiguredKeys(
        environment = environment,
        watchedPrefixes = if (watchedPrefixes.isEmpty()) {
            EnvironmentPropertyLookup.DEFAULT_LIVE_WATCHED_PREFIXES
        } else {
            EnvironmentPropertyLookup.DEFAULT_LIVE_WATCHED_PREFIXES + watchedPrefixes
        },
    )

    internal fun hasAnyPrefix(configuredKeys: Set<String>, vararg prefixes: String): Boolean =
        EnvironmentPropertyLookup.hasAnyPrefix(configuredKeys, *prefixes)

    internal fun resolveProperty(
        environment: ConfigurableEnvironment,
        configuredKeys: Set<String>,
        canonicalKey: String,
    ): String? = EnvironmentPropertyLookup.resolveProperty(environment, configuredKeys, canonicalKey)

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
        val executors = LiveCheckSupport.findActiveSingletons(context, TaskExecutor::class.java)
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
        val schedulers = LiveCheckSupport.findActiveSingletons(context, TaskScheduler::class.java)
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

    @JvmStatic
    public fun isVirtualThreadExecutor(executor: Executor?): Boolean =
        LiveCheckSupport.isVirtualThreadExecutor(executor)

    private fun countBeansOfClass(context: ConfigurableApplicationContext, className: String): Int =
        LiveCheckSupport.countBeansOfClass(context, className)
}

