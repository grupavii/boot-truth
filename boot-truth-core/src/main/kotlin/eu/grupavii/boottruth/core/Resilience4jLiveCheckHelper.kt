package eu.grupavii.boottruth.core

import io.github.resilience4j.bulkhead.BulkheadRegistry
import io.github.resilience4j.bulkhead.ThreadPoolBulkheadRegistry
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import io.github.resilience4j.ratelimiter.RateLimiterRegistry
import io.github.resilience4j.retry.RetryRegistry
import io.github.resilience4j.timelimiter.TimeLimiterRegistry
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.ResolvableType
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.util.ClassUtils
import java.time.Duration

internal object Resilience4jLiveCheckHelper {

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

internal object Resilience4jCircuitBreakerHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = LiveCheckSupport.findActiveSingletons(context, CircuitBreakerRegistry::class.java)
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

internal object Resilience4jRetryHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = LiveCheckSupport.findActiveSingletons(context, RetryRegistry::class.java)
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

internal object Resilience4jRateLimiterHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = LiveCheckSupport.findActiveSingletons(context, RateLimiterRegistry::class.java)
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

internal object Resilience4jBulkheadHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = LiveCheckSupport.findActiveSingletons(context, BulkheadRegistry::class.java)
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

internal object Resilience4jThreadPoolBulkheadHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = LiveCheckSupport.findActiveSingletons(context, ThreadPoolBulkheadRegistry::class.java)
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

internal object Resilience4jTimeLimiterHelper {
    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val registries = LiveCheckSupport.findActiveSingletons(context, TimeLimiterRegistry::class.java)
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
