package eu.grupavii.boottruth.core

import org.springframework.beans.factory.config.ConfigurableListableBeanFactory
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.ConfigurableEnvironment

/**
 * Evaluates configured properties in a Spring [ConfigurableEnvironment] against
 * the actual runtime [ConditionEvaluationReport] (and, when available, active
 * [ConfigurableListableBeanFactory] bean definitions) to detect silently orphaned settings.
 */
public class OrphanedPropertyGuard @JvmOverloads constructor(
    private val rules: List<PropertyConsumerRule> = BuiltInRules.defaults(),
    private val disabledRuleIds: Set<String> = emptySet(),
) {

    public fun inspect(context: ConfigurableApplicationContext): GuardReport =
        inspect(context.environment, context.beanFactory)

    public fun inspect(
        environment: ConfigurableEnvironment,
        beanFactory: ConfigurableListableBeanFactory,
    ): GuardReport = inspectInternal(
        environment = environment,
        report = ConditionEvaluationReport.get(beanFactory),
        beanFactory = beanFactory,
    )

    public fun inspect(
        environment: ConfigurableEnvironment,
        report: ConditionEvaluationReport,
    ): GuardReport = inspectInternal(
        environment = environment,
        report = report,
        beanFactory = null,
    )

    private fun inspectInternal(
        environment: ConfigurableEnvironment,
        report: ConditionEvaluationReport,
        beanFactory: ConfigurableListableBeanFactory?,
    ): GuardReport {
        val activeRules = rules.filterNot { it.id in disabledRuleIds }
        val watchedPrefixes = activeRules
            .flatMap { rule ->
                rule.propertyPrefixes + rule.requiredPropertyValues.keys + rule.disabledWhenPropertyValues.keys
            }
            .distinct()
        val configuredKeys = EnvironmentPropertyLookup.collectConfiguredKeys(environment, watchedPrefixes)
        val violations = mutableListOf<OrphanedPropertyViolation>()

        for (rule in activeRules) {
            val matchedKeys = EnvironmentPropertyLookup.findKeysMatchingPrefixes(configuredKeys, rule.propertyPrefixes)
            if (matchedKeys.isEmpty()) {
                // Zero-false-positive invariant: never alert when the user didn't configure the prefix.
                continue
            }

            if (rule.requiredPropertyValues.isNotEmpty() &&
                !allPropertyValuesMatch(environment, configuredKeys, rule.requiredPropertyValues)
            ) {
                continue
            }

            if (rule.disabledWhenPropertyValues.isNotEmpty() &&
                anyPropertyValueMatches(environment, configuredKeys, rule.disabledWhenPropertyValues)
            ) {
                continue
            }

            val evaluation = evaluateConsumers(rule.expectedConsumers, report, beanFactory)
            if (evaluation.status == ConsumerStatus.ABSENT_FROM_REPORT && rule.ignoreWhenAbsentFromReport) {
                continue
            }
            if (evaluation.status != ConsumerStatus.MATCHED) {
                violations += OrphanedPropertyViolation(
                    rule = rule,
                    configuredProperties = matchedKeys.sorted(),
                    consumerStatus = evaluation.status,
                    unmetReasons = evaluation.reasons,
                )
            }
        }

        return GuardReport(
            evaluatedRules = activeRules.size,
            violations = violations,
        )
    }

    private fun allPropertyValuesMatch(
        environment: ConfigurableEnvironment,
        configuredKeys: Set<String>,
        expected: Map<String, String>,
    ): Boolean = expected.all { (key, expectedValue) ->
        resolveConfiguredValue(environment, configuredKeys, key)
            ?.trim()
            ?.equals(expectedValue, ignoreCase = true) == true
    }

    private fun anyPropertyValueMatches(
        environment: ConfigurableEnvironment,
        configuredKeys: Set<String>,
        disabledConditions: Map<String, String>,
    ): Boolean = disabledConditions.any { (key, disabledValue) ->
        resolveConfiguredValue(environment, configuredKeys, key)
            ?.trim()
            ?.equals(disabledValue, ignoreCase = true) == true
    }

    private fun resolveConfiguredValue(
        environment: ConfigurableEnvironment,
        configuredKeys: Set<String>,
        canonicalKey: String,
    ): String? = EnvironmentPropertyLookup.resolveProperty(environment, configuredKeys, canonicalKey)

    private data class ConsumerEvaluation(
        val status: ConsumerStatus,
        val reasons: List<String>,
    )

    private fun evaluateConsumers(
        expectedConsumers: List<String>,
        report: ConditionEvaluationReport,
        beanFactory: ConfigurableListableBeanFactory?,
    ): ConsumerEvaluation {
        val reportChain = generateSequence(report) { it.parent }.toList()
        val outcomesBySource = linkedMapOf<String, ConditionEvaluationReport.ConditionAndOutcomes>()
        val allExclusions = linkedSetOf<String>()
        for (currentReport in reportChain) {
            for ((source, outcomes) in currentReport.conditionAndOutcomesBySource) {
                val existing = outcomesBySource[source]
                if (existing == null || (!existing.isFullMatch && outcomes.isFullMatch)) {
                    outcomesBySource[source] = outcomes
                }
            }
            allExclusions += currentReport.exclusions
        }
        val matchedSources = mutableListOf<String>()
        val backedOffReasons = mutableListOf<String>()

        for ((source, outcomes) in outcomesBySource) {
            if (expectedConsumers.any { matchesSourceName(source, it) }) {
                if (outcomes.isFullMatch) {
                    matchedSources += source
                } else {
                    val reasons = outcomes
                        .filter { !it.outcome.isMatch }
                        .map { "${shortSourceName(source)}: ${it.outcome.message}" }
                    backedOffReasons += reasons.ifEmpty { listOf("${shortSourceName(source)}: condition did not match") }
                }
            }
        }

        if (matchedSources.isNotEmpty()) {
            // Spring Boot subtlety: an @Import-ed nested @Configuration (e.g. DataSourceConfiguration$Hikari)
            // can pass PARSE_CONFIGURATION conditions and appear in positiveMatches while its importing parent
            // (e.g. DataSourceAutoConfiguration$PooledDataSourceConfiguration) backs off in REGISTER_BEAN,
            // leaving zero beans actually registered in the BeanFactory. Verify live registration when available!
            if (beanFactory == null || isAnySourceRegisteredInBeanFactory(matchedSources, beanFactory)) {
                return ConsumerEvaluation(ConsumerStatus.MATCHED, emptyList())
            }

            val parentReasons = findRelatedNegativeReasons(matchedSources, outcomesBySource)
            return ConsumerEvaluation(
                ConsumerStatus.BACKED_OFF,
                parentReasons.ifEmpty {
                    matchedSources.map {
                        "${shortSourceName(it)} matched parse-phase conditions but registered no bean definition (parent configuration backed off)."
                    }
                },
            )
        }

        val enclosingClassPatterns = enclosingClassPatternsFor(expectedConsumers)

        val excludedMatches = allExclusions.filter { exclusion ->
            expectedConsumers.any { matchesSourceName(exclusion, it) } ||
                enclosingClassPatterns.any { matchesSourceName(exclusion, it) }
        }
        if (excludedMatches.isNotEmpty()) {
            return ConsumerEvaluation(
                ConsumerStatus.EXCLUDED,
                excludedMatches.map { "Explicitly excluded: $it" },
            )
        }

        if (backedOffReasons.isNotEmpty()) {
            val reasons = if (enclosingClassPatterns.isNotEmpty()) {
                (collectEnclosingBackOffReasons(enclosingClassPatterns, outcomesBySource) + backedOffReasons).distinct()
            } else {
                backedOffReasons
            }
            return ConsumerEvaluation(ConsumerStatus.BACKED_OFF, reasons)
        }

        // If an expected consumer targets a @Bean method (Class#method) or nested @Configuration
        // (Outer$Inner) and an enclosing @Configuration class backed off at class-level @Conditional,
        // Spring never evaluates the inner class or method itself. Classify that as BACKED_OFF with
        // the enclosing class's reasons.
        if (enclosingClassPatterns.isNotEmpty()) {
            val enclosingBackOffReasons = collectEnclosingBackOffReasons(enclosingClassPatterns, outcomesBySource)
            if (enclosingBackOffReasons.isNotEmpty()) {
                return ConsumerEvaluation(ConsumerStatus.BACKED_OFF, enclosingBackOffReasons)
            }
        }

        return ConsumerEvaluation(
            ConsumerStatus.ABSENT_FROM_REPORT,
            listOf("Expected consumer was not evaluated at all (missing Spring Boot 4 modular starter JAR or auto-configuration not imported)."),
        )
    }

    private fun collectEnclosingBackOffReasons(
        enclosingClassPatterns: List<String>,
        outcomesBySource: Map<String, ConditionEvaluationReport.ConditionAndOutcomes>,
    ): List<String> {
        val enclosingBackOffReasons = mutableListOf<String>()
        for ((source, outcomes) in outcomesBySource) {
            if (!outcomes.isFullMatch && enclosingClassPatterns.any { matchesSourceName(source, it) }) {
                val reasons = outcomes
                    .filter { !it.outcome.isMatch }
                    .map { "${shortSourceName(source)}: ${it.outcome.message}" }
                enclosingBackOffReasons += reasons.ifEmpty { listOf("${shortSourceName(source)}: condition did not match") }
            }
        }
        return enclosingBackOffReasons
    }

    private fun enclosingClassPatternsFor(expectedConsumers: List<String>): List<String> {
        val patterns = linkedSetOf<String>()
        for (consumer in expectedConsumers) {
            var current = consumer
            if ('#' in current) {
                current = current.substringBefore('#')
                patterns += current
            }
            while ('$' in current) {
                current = current.substringBeforeLast('$')
                patterns += current
            }
        }
        return patterns.toList()
    }

    private fun isAnySourceRegisteredInBeanFactory(
        matchedSources: List<String>,
        beanFactory: ConfigurableListableBeanFactory,
    ): Boolean {
        val factories = generateSequence<ConfigurableListableBeanFactory>(beanFactory) {
            it.parentBeanFactory as? ConfigurableListableBeanFactory
        }.toList()

        return matchedSources.any { source ->
            val className = source.substringBefore('#')
            val methodName = source.substringAfter('#', missingDelimiterValue = "")
            factories.any { currentFactory ->
                currentFactory.beanDefinitionNames.any { beanName ->
                    val bd = currentFactory.getBeanDefinition(beanName)
                    val classMatches = bd.beanClassName == className ||
                        beanName == className ||
                        bd.factoryBeanName == className
                    if (methodName.isNotEmpty()) {
                        bd.factoryMethodName == methodName && (
                            factoryBeanMatchesClass(bd.factoryBeanName, className, currentFactory) ||
                                (bd.factoryBeanName == null && classNameMatches(bd.beanClassName, className))
                            )
                    } else {
                        classMatches
                    }
                }
            }
        }
    }

    private fun classNameMatches(actualClassName: String?, expectedClassName: String): Boolean {
        if (actualClassName == null) return false
        if (actualClassName == expectedClassName) return true
        val expectedSimple = shortSourceName(expectedClassName)
        return actualClassName.endsWith(".$expectedSimple") || actualClassName.endsWith("\$$expectedSimple")
    }

    private fun factoryBeanMatchesClass(
        factoryBeanName: String?,
        expectedClassName: String,
        beanFactory: ConfigurableListableBeanFactory,
    ): Boolean {
        if (factoryBeanName == null) return false
        val expectedSimple = shortSourceName(expectedClassName)
        if (factoryBeanName == expectedClassName || factoryBeanName.endsWith(".$expectedSimple")) {
            return true
        }
        val factoryType = runCatching { beanFactory.getType(factoryBeanName, false) }.getOrNull()
            ?: return false
        return generateSequence<Class<*>>(factoryType) { it.superclass }.any { superClass ->
            superClass.name == expectedClassName || superClass.simpleName == expectedSimple
        }
    }

    private fun findRelatedNegativeReasons(
        matchedSources: List<String>,
        outcomesBySource: Map<String, ConditionEvaluationReport.ConditionAndOutcomes>,
    ): List<String> {
        val packages = matchedSources.map { it.substringBefore('#').substringBeforeLast('.', "") }
            .filter { it.isNotBlank() }
            .toSet()

        val allPackageNegatives = outcomesBySource.entries
            .filter { (source, outcomes) ->
                !outcomes.isFullMatch && packages.any { pkg -> source.startsWith("$pkg.") }
            }
            .flatMap { (source, outcomes) ->
                outcomes.filter { !it.outcome.isMatch }
                    .map { source to "${shortSourceName(source)}: ${it.outcome.message}" }
            }

        val highSignal = allPackageNegatives
            .filter { (source, msg) ->
                source.contains("AutoConfiguration") || msg.contains("ConditionalOnMissingBean") || msg.contains("found bean")
            }
            .map { it.second }
            .distinct()

        return highSignal.ifEmpty { allPackageNegatives.map { it.second }.distinct() }
    }

    public companion object {
        internal fun normalizeKey(key: String): String =
            EnvironmentPropertyLookup.normalizeKey(key)

        internal fun matchesSourceName(actualSource: String, expectedPattern: String): Boolean {
            if (actualSource == expectedPattern) return true
            if (actualSource.endsWith(".$expectedPattern")) return true
            if (actualSource.endsWith("\$$expectedPattern")) return true
            return false
        }

        internal fun isAnySourceRegistered(
            matchedSources: List<String>,
            beanFactory: ConfigurableListableBeanFactory,
        ): Boolean = OrphanedPropertyGuard(emptyList()).isAnySourceRegisteredInBeanFactory(matchedSources, beanFactory)

        private fun shortSourceName(source: String): String =
            source.substringAfterLast('.')
    }
}
