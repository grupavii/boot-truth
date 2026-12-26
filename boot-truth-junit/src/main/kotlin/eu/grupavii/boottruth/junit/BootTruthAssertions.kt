package eu.grupavii.boottruth.junit

import com.zaxxer.hikari.HikariDataSource
import eu.grupavii.boottruth.core.BuiltInLiveChecks
import eu.grupavii.boottruth.core.BuiltInRules
import eu.grupavii.boottruth.core.ClassicBridgeDetector
import eu.grupavii.boottruth.core.ConditionReportAssert
import eu.grupavii.boottruth.core.LivePropertyCheck
import eu.grupavii.boottruth.core.LivePropertyVerifier
import eu.grupavii.boottruth.core.OrphanedPropertyGuard
import eu.grupavii.boottruth.core.PropertyConsumerRule
import eu.grupavii.boottruth.core.RuleSeverity
import org.springframework.cache.CacheManager
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.context.ConfigurableApplicationContext
import java.nio.file.Path
import javax.sql.DataSource

/**
 * High-level fluent contract verifier for `@SpringBootTest` and `ApplicationContextRunner` tests.
 */
public class BootTruthAssertions private constructor(
    private val context: ConfigurableApplicationContext,
    private val customRules: MutableList<PropertyConsumerRule> = mutableListOf(),
    private val ignoredRuleIds: MutableSet<String> = mutableSetOf(),
    private val customLiveChecks: MutableList<LivePropertyCheck> = mutableListOf(),
    private val ignoredLiveCheckIds: MutableSet<String> = mutableSetOf(),
) {

    public fun withCustomRules(vararg rules: PropertyConsumerRule): BootTruthAssertions = apply {
        customRules += rules
    }

    public fun ignoringRules(vararg ruleIds: String): BootTruthAssertions = apply {
        ignoredRuleIds += ruleIds
    }

    public fun withCustomLiveChecks(vararg checks: LivePropertyCheck): BootTruthAssertions = apply {
        customLiveChecks += checks
    }

    public fun ignoringLiveChecks(vararg checkIds: String): BootTruthAssertions = apply {
        ignoredLiveCheckIds += checkIds
    }

    public fun assertNoOrphanedProperties(): BootTruthAssertions = apply {
        val guard = OrphanedPropertyGuard(
            rules = BuiltInRules.defaults() + customRules,
            disabledRuleIds = ignoredRuleIds,
        )
        val report = guard.inspect(context)
        if (report.hasViolations) {
            throw AssertionError(report.formatReport())
        }
    }

    /**
     * Verifies that explicitly configured YAML/environment property values actually took effect
     * on the live instantiated Spring beans via [LivePropertyVerifier].
     */
    public fun assertLivePropertiesApplied(): BootTruthAssertions = apply {
        val verifier = LivePropertyVerifier(
            checks = BuiltInLiveChecks.defaults() + customLiveChecks,
            disabledCheckIds = ignoredLiveCheckIds,
        )
        val report = verifier.verify(context)
        if (report.hasViolations) {
            throw AssertionError(report.formatReport())
        }
    }

    /**
     * Verifies that Spring Boot 4's temporary classic migration bridge JARs
     * (`spring-boot-autoconfigure-classic`, `spring-boot-autoconfigure-classic-modules`,
     * `spring-boot-starter-classic`, and optionally `spring-boot-starter-test-classic` /
     * `spring-boot-test-classic-modules`) are NOT present on the application classpath.
     */
    @JvmOverloads
    public fun assertNoClassicBridgeJars(includeTestBridges: Boolean = true): BootTruthAssertions = apply {
        val report = ClassicBridgeDetector().inspect(
            context = context,
            severity = RuleSeverity.ERROR,
            includeTestBridges = includeTestBridges,
        )
        if (report.hasClassicBridgeJars) {
            throw AssertionError(report.formatReport())
        }
    }

    /**
     * Exports a `/actuator/conditions`-compatible JSON snapshot directly from this
     * [ConfigurableApplicationContext] without requiring Actuator or an HTTP server.
     */
    public fun exportConditionsSnapshot(outputPath: Path): BootTruthAssertions = apply {
        ConditionsSnapshotExporter.export(context, outputPath)
    }

    public fun assertAutoConfigMatched(classNameOrSuffix: String): BootTruthAssertions = apply {
        ConditionReportAssert.from(context).assertAutoConfigMatched(classNameOrSuffix)
    }

    public fun assertAutoConfigBackedOff(classNameOrSuffix: String): BootTruthAssertions = apply {
        ConditionReportAssert.from(context).assertAutoConfigBackedOff(classNameOrSuffix)
    }

    public fun assertNotExcluded(classNameOrSuffix: String): BootTruthAssertions = apply {
        ConditionReportAssert.from(context).assertNotExcluded(classNameOrSuffix)
    }

    /**
     * Verifies that the active [CacheManager] did NOT silently degrade to an unbounded
     * [ConcurrentMapCacheManager] (SimpleCacheConfiguration fallback).
     */
    public fun assertNoSilentCacheFallback(): BootTruthAssertions = apply {
        val managers = context.getBeansOfType(CacheManager::class.java, false, false)
        if (managers.isEmpty()) {
            throw AssertionError("Expected a CacheManager bean to be registered, but none was found.")
        }
        val primary = runCatching { context.getBean(CacheManager::class.java) }.getOrNull()
        val fallbackBeans = if (primary != null) {
            if (primary is ConcurrentMapCacheManager) {
                managers.filterValues { it === primary }.ifEmpty { mapOf("cacheManager" to primary) }
            } else {
                emptyMap()
            }
        } else {
            managers.filterValues { it is ConcurrentMapCacheManager }
        }
        if (fallbackBeans.isNotEmpty()) {
            throw AssertionError(
                "Silent cache fallback detected! Active CacheManager bean(s) ${fallbackBeans.keys} " +
                    "resolved to unbounded ConcurrentMapCacheManager. Pin spring.cache.type explicitly and verify provider dependencies.",
            )
        }
    }

    /**
     * Verifies that the primary [DataSource] is a [HikariDataSource] with expected live pool tuning applied.
     */
    @JvmOverloads
    public fun assertHikariPoolConfigApplied(
        expectedMaxPoolSize: Int,
        expectedConnectionTimeoutMs: Long? = null,
    ): BootTruthAssertions = apply {
        val rawDataSource = context.getBean(DataSource::class.java)
        val dataSource: HikariDataSource = when {
            rawDataSource is HikariDataSource -> rawDataSource
            runCatching { rawDataSource.isWrapperFor(HikariDataSource::class.java) }.getOrDefault(false) ->
                rawDataSource.unwrap(HikariDataSource::class.java)
            else -> throw AssertionError(
                "Expected primary DataSource to be HikariDataSource, but got ${rawDataSource.javaClass.name}.",
            )
        }
        if (dataSource.maximumPoolSize != expectedMaxPoolSize) {
            throw AssertionError(
                "Expected Hikari maximumPoolSize=$expectedMaxPoolSize, but live bean has ${dataSource.maximumPoolSize}. " +
                    "Check if a custom DataSource bean caused DataSourceConfiguration.Hikari to back off.",
            )
        }
        if (expectedConnectionTimeoutMs != null && dataSource.connectionTimeout != expectedConnectionTimeoutMs) {
            throw AssertionError(
                "Expected Hikari connectionTimeout=${expectedConnectionTimeoutMs}ms, but live bean has ${dataSource.connectionTimeout}ms.",
            )
        }
    }

    /**
     * Verifies that the active Kafka listener container factory applies the expected YAML
     * concurrency and (optionally) Java 21 Virtual Threads (`SimpleAsyncTaskExecutor`).
     */
    @JvmOverloads
    public fun assertKafkaListenerConfigApplied(
        expectedConcurrency: Int? = null,
        expectVirtualThreads: Boolean = false,
        beanName: String = "kafkaListenerContainerFactory",
    ): BootTruthAssertions = apply {
        KafkaContractChecks.verify(context, beanName, expectedConcurrency, expectVirtualThreads)
    }

    /**
     * Verifies that at least one active Spring Security filter chain bean
     * (`SecurityFilterChain` for Servlet or `SecurityWebFilterChain` for WebFlux) is registered.
     */
    public fun assertSecurityFilterChainPresent(): BootTruthAssertions = apply {
        SecurityContractChecks.verifyFilterChainPresent(context)
    }

    /**
     * Verifies that at least one programmatic `RSocketServerCustomizer` bean is registered
     * (required for configuring `fragment(...)` over WebFlux WebSocket transport).
     */
    public fun assertRSocketCustomizerPresent(): BootTruthAssertions = apply {
        RSocketContractChecks.verifyCustomizerPresent(context)
    }

    public companion object {
        @JvmStatic
        public fun verify(context: ConfigurableApplicationContext): BootTruthAssertions =
            BootTruthAssertions(context)
    }
}

private object KafkaContractChecks {
    fun verify(
        context: ConfigurableApplicationContext,
        beanName: String,
        expectedConcurrency: Int?,
        expectVirtualThreads: Boolean,
    ) {
        if (!context.containsBean(beanName)) {
            throw AssertionError("Expected Kafka listener factory bean '$beanName' to exist, but none was found.")
        }
        val factory = context.getBean(
            beanName,
            org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory::class.java,
        )
        if (expectedConcurrency != null) {
            if (factory.consumerFactory == null) {
                throw AssertionError(
                    "Expected Kafka listener concurrency=$expectedConcurrency on '$beanName', " +
                        "but live factory has no ConsumerFactory configured.",
                )
            }
            val actualConcurrency = factory.createContainer("__boot-truth-concurrency-probe__").concurrency
            if (actualConcurrency != expectedConcurrency) {
                throw AssertionError(
                    "Expected Kafka listener concurrency=$expectedConcurrency on '$beanName', " +
                        "but live factory creates containers with concurrency=$actualConcurrency. " +
                        "Ensure ConcurrentKafkaListenerContainerFactoryConfigurer is applied.",
                )
            }
        }
        if (expectVirtualThreads) {
            val executor = factory.containerProperties.listenerTaskExecutor
            val isVirtual = eu.grupavii.boottruth.core.BuiltInLiveChecks.isVirtualThreadExecutor(executor)
            if (!isVirtual) {
                throw AssertionError(
                    "Expected Kafka listener '$beanName' to use a virtual-thread TaskExecutor (SimpleAsyncTaskExecutor with virtualThreads=true or VirtualThreadTaskExecutor), " +
                        "but live listenerTaskExecutor was ${executor?.javaClass?.name ?: "null"} (platform threads).",
                )
            }
        }
    }
}

private object SecurityContractChecks {
    fun verifyFilterChainPresent(context: ConfigurableApplicationContext) {
        val servletChains = beanCountIfClassPresent(context, "org.springframework.security.web.SecurityFilterChain")
        val reactiveChains = beanCountIfClassPresent(context, "org.springframework.security.web.server.SecurityWebFilterChain")
        if (servletChains + reactiveChains == 0) {
            throw AssertionError(
                "No active SecurityFilterChain or SecurityWebFilterChain bean found in ApplicationContext. " +
                    "Verify Servlet vs. Reactive security starter alignment and @ConditionalOnWebApplication annotations.",
            )
        }
    }

    private fun beanCountIfClassPresent(context: ConfigurableApplicationContext, className: String): Int =
        try {
            val clazz = Class.forName(className, false, context.classLoader)
            context.getBeanNamesForType(clazz).size
        } catch (_: ClassNotFoundException) {
            0
        }
}

private object RSocketContractChecks {
    fun verifyCustomizerPresent(context: ConfigurableApplicationContext) {
        val customizers = context.getBeansOfType(org.springframework.boot.rsocket.server.RSocketServerCustomizer::class.java)
        if (customizers.isEmpty()) {
            throw AssertionError(
                "Expected at least one RSocketServerCustomizer bean (e.g. calling server.fragment(bytes)), " +
                    "but none was registered in the ApplicationContext.",
            )
        }
    }
}
