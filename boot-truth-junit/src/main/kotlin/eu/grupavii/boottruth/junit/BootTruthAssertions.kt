package eu.grupavii.boottruth.junit

import com.zaxxer.hikari.HikariDataSource
import eu.grupavii.boottruth.core.BuiltInRules
import eu.grupavii.boottruth.core.ConditionReportAssert
import eu.grupavii.boottruth.core.OrphanedPropertyGuard
import eu.grupavii.boottruth.core.PropertyConsumerRule
import org.springframework.cache.CacheManager
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.context.ConfigurableApplicationContext
import javax.sql.DataSource

/**
 * High-level fluent contract verifier for `@SpringBootTest` and `ApplicationContextRunner` tests.
 */
class BootTruthAssertions private constructor(
    private val context: ConfigurableApplicationContext,
    private val customRules: MutableList<PropertyConsumerRule> = mutableListOf(),
    private val ignoredRuleIds: MutableSet<String> = mutableSetOf(),
) {

    fun withCustomRules(vararg rules: PropertyConsumerRule): BootTruthAssertions = apply {
        customRules += rules
    }

    fun ignoringRules(vararg ruleIds: String): BootTruthAssertions = apply {
        ignoredRuleIds += ruleIds
    }

    fun assertNoOrphanedProperties(): BootTruthAssertions = apply {
        val guard = OrphanedPropertyGuard(
            rules = BuiltInRules.defaults() + customRules,
            disabledRuleIds = ignoredRuleIds,
        )
        val report = guard.inspect(context)
        if (report.hasViolations) {
            throw AssertionError(report.formatReport())
        }
    }

    fun assertAutoConfigMatched(classNameOrSuffix: String): BootTruthAssertions = apply {
        ConditionReportAssert.from(context).assertAutoConfigMatched(classNameOrSuffix)
    }

    fun assertAutoConfigBackedOff(classNameOrSuffix: String): BootTruthAssertions = apply {
        ConditionReportAssert.from(context).assertAutoConfigBackedOff(classNameOrSuffix)
    }

    /**
     * Verifies that the active [CacheManager] did NOT silently degrade to an unbounded
     * [ConcurrentMapCacheManager] (SimpleCacheConfiguration fallback).
     */
    fun assertNoSilentCacheFallback(): BootTruthAssertions = apply {
        val managers = context.getBeansOfType(CacheManager::class.java)
        if (managers.isEmpty()) {
            throw AssertionError("Expected a CacheManager bean to be registered, but none was found.")
        }
        val fallbackBeans = managers.filterValues { it is ConcurrentMapCacheManager }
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
    fun assertHikariPoolConfigApplied(
        expectedMaxPoolSize: Int,
        expectedConnectionTimeoutMs: Long? = null,
    ): BootTruthAssertions = apply {
        val dataSource = context.getBean(DataSource::class.java)
        if (dataSource !is HikariDataSource) {
            throw AssertionError(
                "Expected primary DataSource to be HikariDataSource, but got ${dataSource.javaClass.name}.",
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

    companion object {
        @JvmStatic
        fun verify(context: ConfigurableApplicationContext): BootTruthAssertions =
            BootTruthAssertions(context)
    }
}
