package eu.grupavii.boottruth.core

import com.zaxxer.hikari.HikariDataSource
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.composite.CompositeMeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.r2dbc.pool.ConnectionPool
import org.springframework.amqp.rabbit.config.AbstractRabbitListenerContainerFactory
import org.springframework.amqp.rabbit.listener.DirectMessageListenerContainer
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer
import org.springframework.beans.BeansException
import org.springframework.beans.DirectFieldAccessor
import org.springframework.cache.CacheManager
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.VirtualThreadTaskExecutor
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory
import java.util.concurrent.Executor
import javax.sql.DataSource

internal object HikariLiveCheckHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val dsBeans = LiveCheckSupport.findActiveSingletons(context, DataSource::class.java)
        if (dsBeans.isEmpty()) return emptyList()

        val (primaryBeanName, rawPrimaryDs) = LiveCheckSupport.selectPrimaryOrNull(
            context = context,
            beans = dsBeans,
            type = DataSource::class.java,
        ) ?: return emptyList()

        val primaryDs: HikariDataSource? = when {
            rawPrimaryDs is HikariDataSource -> rawPrimaryDs
            runCatching { rawPrimaryDs.isWrapperFor(HikariDataSource::class.java) }.getOrDefault(false) ->
                runCatching { rawPrimaryDs.unwrap(HikariDataSource::class.java) }.getOrNull()
            else -> null
        }

        if (primaryDs == null) {
            return listOf(
                LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.datasource.hikari.*",
                    expectedValue = HikariDataSource::class.java.name,
                    actualValue = rawPrimaryDs.javaClass.name,
                    beanName = primaryBeanName,
                    description = "spring.datasource.hikari.* properties are configured, but primary DataSource '$primaryBeanName' is ${rawPrimaryDs.javaClass.simpleName} instead of HikariDataSource.",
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

internal object CacheLiveCheckHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val managers = LiveCheckSupport.findActiveSingletons(context, CacheManager::class.java)
        if (managers.isEmpty()) return emptyList()

        val primary = LiveCheckSupport.selectPrimaryOrNull(context, managers, CacheManager::class.java)
        val fallbackBeans = if (primary != null) {
            if (primary.second is ConcurrentMapCacheManager) mapOf(primary.first to primary.second) else emptyMap()
        } else {
            managers.filterValues { it is ConcurrentMapCacheManager }
        }
        if (fallbackBeans.isEmpty()) return emptyList()

        val configuredKey = configured.firstOrNull {
            EnvironmentPropertyLookup.hasAnyPrefix(
                setOf(it),
                "spring.cache.caffeine",
                "spring.cache.redis",
                "spring.cache.type",
            )
        } ?: "spring.cache.*"

        return fallbackBeans.keys.map { beanName ->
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

internal object KafkaLiveCheckHelper {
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

internal object AmqpLiveCheckHelper {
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
        fun readIntField(fieldName: String): Pair<Boolean, Int?> =
            runCatching { true to (accessor.getPropertyValue(fieldName) as? Int) }
                .getOrDefault(false to null)

        val violations = mutableListOf<LiveVerificationViolation>()

        when (container) {
            is SimpleMessageListenerContainer -> {
                if (expectedSimpleConcurrency != null) {
                    val (readable, actual) = readIntField("concurrentConsumers")
                    if (readable && actual != expectedSimpleConcurrency) {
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
                    val (readable, actual) = readIntField("maxConcurrentConsumers")
                    if (readable && actual != expectedSimpleMaxConcurrency) {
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
                    val (readable, actual) = readIntField("prefetchCount")
                    if (readable && actual != expectedSimplePrefetch) {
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
                    val (readable, actual) = readIntField("consumersPerQueue")
                    if (readable && actual != expectedDirectConsumersPerQueue) {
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
                    val (readable, actual) = readIntField("prefetchCount")
                    if (readable && actual != expectedDirectPrefetch) {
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
            val executorRead = runCatching { true to (accessor.getPropertyValue("taskExecutor") as? Executor) }
                .getOrDefault(false to null)
            if (executorRead.first && !BuiltInLiveChecks.isVirtualThreadExecutor(executorRead.second)) {
                val taskExecutor = executorRead.second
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

internal object R2dbcLiveCheckHelper {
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

internal object MetricsLiveCheckHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        otlpConfigured: Boolean,
        prometheusConfigured: Boolean,
    ): List<LiveVerificationViolation> {
        val registries = LiveCheckSupport.findActiveSingletons(context, MeterRegistry::class.java)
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

