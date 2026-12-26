package eu.grupavii.boottruth.core

import org.springframework.beans.factory.config.ConfigurableListableBeanFactory
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport
import org.springframework.context.ConfigurableApplicationContext

/**
 * Fluent assertion wrapper around Spring Boot's [ConditionEvaluationReport].
 */
public class ConditionReportAssert @JvmOverloads constructor(
    private val report: ConditionEvaluationReport,
    private val beanFactory: ConfigurableListableBeanFactory? = null,
) {
    public fun assertAutoConfigMatched(classNameOrSuffix: String): ConditionReportAssert {
        val allOutcomes = mergedOutcomes()
        val matchingEntries = allOutcomes.entries
            .filter { OrphanedPropertyGuard.matchesSourceName(it.key, classNameOrSuffix) }

        if (matchingEntries.isEmpty()) {
            throw AssertionError(
                "Expected auto-configuration matching '$classNameOrSuffix' to be matched, " +
                    "but it was completely absent from ConditionEvaluationReport (check modular starter dependencies).",
            )
        }

        val fullMatchSources = matchingEntries.filter { it.value.isFullMatch }.map { it.key }
        if (fullMatchSources.isEmpty()) {
            val reasons = matchingEntries.flatMap { (source, outcomes) ->
                outcomes.filter { !it.outcome.isMatch }.map { "$source -> ${it.outcome.message}" }
            }
            throw AssertionError(
                "Expected auto-configuration matching '$classNameOrSuffix' to match, " +
                    "but it backed off:\n  - ${reasons.joinToString("\n  - ")}",
            )
        }

        if (beanFactory != null && !OrphanedPropertyGuard.isAnySourceRegistered(fullMatchSources, beanFactory)) {
            throw AssertionError(
                "Expected auto-configuration matching '$classNameOrSuffix' to be active, " +
                    "but ${fullMatchSources.joinToString()} only matched parse-phase conditions and registered no bean definition in the BeanFactory (importing parent configuration backed off).",
            )
        }
        return this
    }

    public fun assertAutoConfigBackedOff(classNameOrSuffix: String): ConditionReportAssert {
        val allOutcomes = mergedOutcomes()
        val matchingEntries = allOutcomes.entries
            .filter { OrphanedPropertyGuard.matchesSourceName(it.key, classNameOrSuffix) }

        if (matchingEntries.isEmpty()) {
            throw AssertionError(
                "Expected auto-configuration matching '$classNameOrSuffix' to be in negative matches, " +
                    "but it was completely absent from ConditionEvaluationReport.",
            )
        }

        val fullMatchSources = matchingEntries.filter { it.value.isFullMatch }.map { it.key }
        val activeMatch = fullMatchSources.isNotEmpty() &&
            (beanFactory == null || OrphanedPropertyGuard.isAnySourceRegistered(fullMatchSources, beanFactory))
        if (activeMatch) {
            throw AssertionError(
                "Expected auto-configuration matching '$classNameOrSuffix' to back off, but it matched.",
            )
        }
        return this
    }

    public fun assertNotExcluded(classNameOrSuffix: String): ConditionReportAssert {
        val allExclusions = generateSequence(report) { it.parent }.flatMap { it.exclusions.asSequence() }.toSet()
        val excluded = allExclusions.filter {
            OrphanedPropertyGuard.matchesSourceName(it, classNameOrSuffix)
        }
        if (excluded.isNotEmpty()) {
            throw AssertionError(
                "Expected '$classNameOrSuffix' not to be excluded, but found in exclusions: $excluded",
            )
        }
        return this
    }

    private fun mergedOutcomes(): Map<String, ConditionEvaluationReport.ConditionAndOutcomes> {
        val merged = linkedMapOf<String, ConditionEvaluationReport.ConditionAndOutcomes>()
        for (current in generateSequence(report) { it.parent }) {
            for ((source, outcomes) in current.conditionAndOutcomesBySource) {
                val existing = merged[source]
                if (existing == null || (!existing.isFullMatch && outcomes.isFullMatch)) {
                    merged[source] = outcomes
                }
            }
        }
        return merged
    }

    public companion object {
        @JvmStatic
        public fun from(context: ConfigurableApplicationContext): ConditionReportAssert =
            ConditionReportAssert(ConditionEvaluationReport.get(context.beanFactory), context.beanFactory)

        @JvmStatic
        public fun from(beanFactory: ConfigurableListableBeanFactory): ConditionReportAssert =
            ConditionReportAssert(ConditionEvaluationReport.get(beanFactory), beanFactory)
    }
}
