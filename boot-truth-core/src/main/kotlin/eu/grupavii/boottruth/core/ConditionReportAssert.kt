package eu.grupavii.boottruth.core

import org.springframework.beans.factory.config.ConfigurableListableBeanFactory
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport
import org.springframework.context.ConfigurableApplicationContext

/**
 * Fluent assertion wrapper around Spring Boot's [ConditionEvaluationReport].
 */
class ConditionReportAssert(
    private val report: ConditionEvaluationReport,
) {
    fun assertAutoConfigMatched(classNameOrSuffix: String): ConditionReportAssert {
        val matchingEntries = report.conditionAndOutcomesBySource.entries
            .filter { OrphanedPropertyGuard.matchesSourceName(it.key, classNameOrSuffix) }

        if (matchingEntries.isEmpty()) {
            throw AssertionError(
                "Expected auto-configuration matching '$classNameOrSuffix' to be matched, " +
                    "but it was completely absent from ConditionEvaluationReport (check modular starter dependencies).",
            )
        }

        val anyFullMatch = matchingEntries.any { it.value.isFullMatch }
        if (!anyFullMatch) {
            val reasons = matchingEntries.flatMap { (source, outcomes) ->
                outcomes.filter { !it.outcome.isMatch }.map { "$source -> ${it.outcome.message}" }
            }
            throw AssertionError(
                "Expected auto-configuration matching '$classNameOrSuffix' to match, " +
                    "but it backed off:\n  - ${reasons.joinToString("\n  - ")}",
            )
        }
        return this
    }

    fun assertAutoConfigBackedOff(classNameOrSuffix: String): ConditionReportAssert {
        val matchingEntries = report.conditionAndOutcomesBySource.entries
            .filter { OrphanedPropertyGuard.matchesSourceName(it.key, classNameOrSuffix) }

        if (matchingEntries.isEmpty()) {
            throw AssertionError(
                "Expected auto-configuration matching '$classNameOrSuffix' to be in negative matches, " +
                    "but it was completely absent from ConditionEvaluationReport.",
            )
        }

        val allNegative = matchingEntries.all { !it.value.isFullMatch }
        if (!allNegative) {
            throw AssertionError(
                "Expected auto-configuration matching '$classNameOrSuffix' to back off, but it matched.",
            )
        }
        return this
    }

    fun assertNotExcluded(classNameOrSuffix: String): ConditionReportAssert {
        val excluded = report.exclusions.filter {
            OrphanedPropertyGuard.matchesSourceName(it, classNameOrSuffix)
        }
        if (excluded.isNotEmpty()) {
            throw AssertionError(
                "Expected '$classNameOrSuffix' not to be excluded, but found in exclusions: $excluded",
            )
        }
        return this
    }

    companion object {
        @JvmStatic
        fun from(context: ConfigurableApplicationContext): ConditionReportAssert =
            ConditionReportAssert(ConditionEvaluationReport.get(context.beanFactory))

        @JvmStatic
        fun from(beanFactory: ConfigurableListableBeanFactory): ConditionReportAssert =
            ConditionReportAssert(ConditionEvaluationReport.get(beanFactory))
    }
}
