package eu.grupavii.boottruth.core

import org.springframework.beans.BeansException
import org.springframework.boot.ssl.SslBundles
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.connection.lettuce.LettucePoolingClientConfiguration
import org.springframework.util.ClassUtils

internal object DataRedisLiveCheckHelper {

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-data-redis (plus org.apache.commons:commons-pool2 for Lettuce pooling) " +
            "and customize Redis via LettuceClientConfigurationBuilderCustomizer / LettuceClientOptionsBuilderCustomizer " +
            "instead of defining a bare RedisConnectionFactory bean that silently ignores spring.data.redis.* settings."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val factories = LiveCheckSupport.findActiveSingletons(context, RedisConnectionFactory::class.java)
        if (factories.isEmpty()) {
            return listOf(
                LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.data.redis.*",
                    expectedValue = ">= 1 RedisConnectionFactory bean",
                    actualValue = "0 RedisConnectionFactory beans",
                    beanName = null,
                    description = "spring.data.redis.* properties are configured, but zero RedisConnectionFactory beans exist in the live ApplicationContext.",
                    remediation = REMEDIATION,
                    severity = severity,
                ),
            )
        }

        val (beanName, factory) = LiveCheckSupport.selectPrimaryOrNull(context, factories, RedisConnectionFactory::class.java)
            ?: return emptyList()
        val cl = context.classLoader
        if (ClassUtils.isPresent("org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory", cl) &&
            factory is LettuceConnectionFactory
        ) {
            return LettuceLiveCheckHelper.verify(checkId, severity, context, configured, beanName, factory)
        }
        return emptyList()
    }

    private fun selectPrimaryBean(
        context: ConfigurableApplicationContext,
        beans: Map<String, RedisConnectionFactory>,
    ): Pair<String, RedisConnectionFactory> {
        if (beans.size == 1) {
            val only = beans.entries.first()
            return only.key to only.value
        }
        try {
            val primary = context.getBean(RedisConnectionFactory::class.java)
            val matched = beans.entries.firstOrNull { it.value === primary }
            if (matched != null) return matched.key to matched.value
        } catch (_: BeansException) {
            // Multiple non-primary factories
        }
        val first = beans.entries.first()
        return first.key to first.value
    }

    private object LettuceLiveCheckHelper {
        fun verify(
            checkId: String,
            severity: RuleSeverity,
            context: ConfigurableApplicationContext,
            configured: Set<String>,
            beanName: String,
            factory: LettuceConnectionFactory,
        ): List<LiveVerificationViolation> {
            val env = context.environment
            val clientConfig = factory.clientConfiguration
            val violations = mutableListOf<LiveVerificationViolation>()

            // 1. Command timeout (spring.data.redis.timeout)
            val expectedTimeoutMs = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.timeout")
                ?.let(BuiltInLiveChecks::parseDurationMillis)
            if (expectedTimeoutMs != null) {
                val actualTimeoutMs = clientConfig.commandTimeout.toMillis()
                if (actualTimeoutMs != expectedTimeoutMs) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.data.redis.timeout",
                        expectedValue = "${expectedTimeoutMs}ms",
                        actualValue = "${actualTimeoutMs}ms",
                        description = "Live LettuceConnectionFactory '$beanName' commandTimeout=${actualTimeoutMs}ms does not match configured spring.data.redis.timeout=${expectedTimeoutMs}ms.",
                    )
                }
            }

            // 2. Connect timeout (spring.data.redis.connect-timeout)
            val expectedConnectMs = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.connect-timeout")
                ?.let(BuiltInLiveChecks::parseDurationMillis)
            if (expectedConnectMs != null) {
                val actualConnectMs = clientConfig.clientOptions.orElse(null)?.socketOptions?.connectTimeout?.toMillis()
                if (actualConnectMs != expectedConnectMs) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.data.redis.connect-timeout",
                        expectedValue = "${expectedConnectMs}ms",
                        actualValue = actualConnectMs?.let { "${it}ms" } ?: "<default>",
                        description = "Live LettuceConnectionFactory '$beanName' socket connectTimeout=${actualConnectMs?.let { "${it}ms" } ?: "<default>"} does not match configured spring.data.redis.connect-timeout=${expectedConnectMs}ms.",
                    )
                }
            }

            // 3. Shutdown timeout (spring.data.redis.lettuce.shutdown-timeout)
            val expectedShutdownMs = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.lettuce.shutdown-timeout")
                ?.let(BuiltInLiveChecks::parseDurationMillis)
            if (expectedShutdownMs != null) {
                val actualShutdownMs = clientConfig.shutdownTimeout.toMillis()
                if (actualShutdownMs != expectedShutdownMs) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.data.redis.lettuce.shutdown-timeout",
                        expectedValue = "${expectedShutdownMs}ms",
                        actualValue = "${actualShutdownMs}ms",
                        description = "Live LettuceConnectionFactory '$beanName' shutdownTimeout=${actualShutdownMs}ms does not match configured spring.data.redis.lettuce.shutdown-timeout=${expectedShutdownMs}ms.",
                    )
                }
            }

            // 4. Client name (spring.data.redis.client-name)
            val expectedClientName = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.client-name")?.trim()
            if (!expectedClientName.isNullOrEmpty()) {
                val actualClientName = clientConfig.clientName.orElse(null)
                if (actualClientName != expectedClientName) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.data.redis.client-name",
                        expectedValue = expectedClientName,
                        actualValue = actualClientName ?: "<unset>",
                        description = "Live LettuceConnectionFactory '$beanName' clientName=${actualClientName ?: "<unset>"} does not match configured spring.data.redis.client-name=$expectedClientName.",
                    )
                }
            }

            // 5. Standalone host / port / database (when spring.data.redis.url is not set and not Sentinel/Cluster)
            val hasUrl = !BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.url").isNullOrBlank()
            if (!hasUrl && !factory.isRedisSentinelAware && !factory.isClusterAware) {
                val expectedHost = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.host")?.trim()
                if (!expectedHost.isNullOrEmpty() && factory.hostName != expectedHost) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.data.redis.host",
                        expectedValue = expectedHost,
                        actualValue = factory.hostName,
                        description = "Live LettuceConnectionFactory '$beanName' hostName='${factory.hostName}' does not match configured spring.data.redis.host='$expectedHost'.",
                    )
                }

                val expectedPort = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.port")
                    ?.trim()?.toIntOrNull()
                if (expectedPort != null && factory.port != expectedPort) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.data.redis.port",
                        expectedValue = expectedPort.toString(),
                        actualValue = factory.port.toString(),
                        description = "Live LettuceConnectionFactory '$beanName' port=${factory.port} does not match configured spring.data.redis.port=$expectedPort.",
                    )
                }

                val expectedDb = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.database")
                    ?.trim()?.toIntOrNull()
                if (expectedDb != null && factory.database != expectedDb) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.data.redis.database",
                        expectedValue = expectedDb.toString(),
                        actualValue = factory.database.toString(),
                        description = "Live LettuceConnectionFactory '$beanName' database=${factory.database} does not match configured spring.data.redis.database=$expectedDb.",
                    )
                }
            }

            // 6. SSL / TLS (spring.data.redis.ssl.enabled & spring.data.redis.ssl.bundle)
            val sslEnabledProp = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.ssl.enabled")
                ?.trim()?.lowercase()?.toBooleanStrictOrNull()
            val sslBundleName = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.ssl.bundle")?.trim()
            val expectSsl = sslEnabledProp == true || (!sslBundleName.isNullOrEmpty() && sslEnabledProp != false)
            if (expectSsl && !clientConfig.isUseSsl) {
                val propKey = if (!sslBundleName.isNullOrEmpty()) "spring.data.redis.ssl.bundle" else "spring.data.redis.ssl.enabled"
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = propKey,
                    expectedValue = "useSsl=true",
                    actualValue = "useSsl=false",
                    description = "Redis TLS/SSL is configured via $propKey, but live LettuceConnectionFactory '$beanName' has useSsl=false (TLS silently dropped).",
                )
            }
            if (!sslBundleName.isNullOrEmpty() && sslEnabledProp != false &&
                ClassUtils.isPresent("org.springframework.boot.ssl.SslBundles", context.classLoader)
            ) {
                val sslBundlesBean = runCatching { context.getBean(SslBundles::class.java) }.getOrNull()
                val bundleExists = sslBundlesBean?.let { bundles ->
                    runCatching {
                        bundles.getBundle(sslBundleName)
                        true
                    }.getOrDefault(false)
                } ?: false
                if (!bundleExists) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.data.redis.ssl.bundle",
                        expectedValue = "SSL bundle '$sslBundleName' registered in SslBundles",
                        actualValue = "missing from SslBundles",
                        description = "spring.data.redis.ssl.bundle='$sslBundleName' references an SSL bundle that is not registered in SslBundles.",
                    )
                }
            }

            // 7. Lettuce connection pooling (spring.data.redis.lettuce.pool.*)
            val poolEnabledProp = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.lettuce.pool.enabled")
                ?.trim()?.lowercase()?.toBooleanStrictOrNull()
            val hasPoolTuning = BuiltInLiveChecks.hasAnyPrefix(
                configured,
                "spring.data.redis.lettuce.pool.max-active",
                "spring.data.redis.lettuce.pool.max-idle",
                "spring.data.redis.lettuce.pool.min-idle",
                "spring.data.redis.lettuce.pool.max-wait",
                "spring.data.redis.lettuce.pool.time-between-eviction-runs",
            )
            if (poolEnabledProp != false && (poolEnabledProp == true || hasPoolTuning)) {
                val hasCommonsPool2 = ClassUtils.isPresent(
                    "org.apache.commons.pool2.impl.GenericObjectPoolConfig",
                    context.classLoader,
                )
                if (!hasCommonsPool2) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.data.redis.lettuce.pool.*",
                        expectedValue = "LettucePoolingClientConfiguration (commons-pool2 on classpath)",
                        actualValue = "unpooled (commons-pool2 missing from classpath)",
                        description = "spring.data.redis.lettuce.pool.* is configured, but org.apache.commons:commons-pool2 is absent from the classpath — Lettuce silently runs unpooled.",
                    )
                } else {
                    LettucePoolingLiveCheckHelper.verify(
                        checkId = checkId,
                        severity = severity,
                        env = env,
                        configured = configured,
                        beanName = beanName,
                        clientConfig = clientConfig,
                        violations = violations,
                    )
                }
            }

            return violations
        }
    }

    private object LettucePoolingLiveCheckHelper {
        fun verify(
            checkId: String,
            severity: RuleSeverity,
            env: org.springframework.core.env.ConfigurableEnvironment,
            configured: Set<String>,
            beanName: String,
            clientConfig: org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration,
            violations: MutableList<LiveVerificationViolation>,
        ) {
            if (clientConfig !is LettucePoolingClientConfiguration) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.data.redis.lettuce.pool.*",
                    expectedValue = "LettucePoolingClientConfiguration",
                    actualValue = clientConfig.javaClass.simpleName,
                    description = "spring.data.redis.lettuce.pool.* is configured, but live LettuceConnectionFactory '$beanName' does not use LettucePoolingClientConfiguration (pooling silently bypassed).",
                )
                return
            }

            val poolConfig = clientConfig.poolConfig
            val expectedMaxActive = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.lettuce.pool.max-active")
                ?.trim()?.toIntOrNull()
            if (expectedMaxActive != null && poolConfig.maxTotal != expectedMaxActive) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.data.redis.lettuce.pool.max-active",
                    expectedValue = expectedMaxActive.toString(),
                    actualValue = poolConfig.maxTotal.toString(),
                    description = "Live Lettuce pool maxTotal=${poolConfig.maxTotal} does not match configured spring.data.redis.lettuce.pool.max-active=$expectedMaxActive.",
                )
            }

            val expectedMaxIdle = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.lettuce.pool.max-idle")
                ?.trim()?.toIntOrNull()
            if (expectedMaxIdle != null && poolConfig.maxIdle != expectedMaxIdle) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.data.redis.lettuce.pool.max-idle",
                    expectedValue = expectedMaxIdle.toString(),
                    actualValue = poolConfig.maxIdle.toString(),
                    description = "Live Lettuce pool maxIdle=${poolConfig.maxIdle} does not match configured spring.data.redis.lettuce.pool.max-idle=$expectedMaxIdle.",
                )
            }

            val expectedMinIdle = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.lettuce.pool.min-idle")
                ?.trim()?.toIntOrNull()
            if (expectedMinIdle != null && poolConfig.minIdle != expectedMinIdle) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.data.redis.lettuce.pool.min-idle",
                    expectedValue = expectedMinIdle.toString(),
                    actualValue = poolConfig.minIdle.toString(),
                    description = "Live Lettuce pool minIdle=${poolConfig.minIdle} does not match configured spring.data.redis.lettuce.pool.min-idle=$expectedMinIdle.",
                )
            }

            val expectedMaxWaitMs = BuiltInLiveChecks.resolveProperty(env, configured, "spring.data.redis.lettuce.pool.max-wait")
                ?.let(BuiltInLiveChecks::parseDurationMillis)
            if (expectedMaxWaitMs != null) {
                val actualMaxWaitMs = poolConfig.maxWaitDuration.toMillis()
                if (actualMaxWaitMs != expectedMaxWaitMs) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.data.redis.lettuce.pool.max-wait",
                        expectedValue = "${expectedMaxWaitMs}ms",
                        actualValue = "${actualMaxWaitMs}ms",
                        description = "Live Lettuce pool maxWaitDuration=${actualMaxWaitMs}ms does not match configured spring.data.redis.lettuce.pool.max-wait=${expectedMaxWaitMs}ms.",
                    )
                }
            }
        }
    }

    private fun mismatch(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        propertyKey: String,
        expectedValue: String,
        actualValue: String,
        description: String,
    ): LiveVerificationViolation = LiveVerificationViolation(
        checkId = checkId,
        propertyKey = propertyKey,
        expectedValue = expectedValue,
        actualValue = actualValue,
        beanName = beanName,
        description = description,
        remediation = REMEDIATION,
        severity = severity,
    )
}
