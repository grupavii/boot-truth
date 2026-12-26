package eu.grupavii.boottruth.core

public enum class RuleSeverity {
    ERROR,
    WARN,
}

public enum class ConsumerStatus {
    MATCHED,
    BACKED_OFF,
    EXCLUDED,
    ABSENT_FROM_REPORT,
}

public data class PropertyConsumerRule @JvmOverloads constructor(
    public val id: String,
    public val propertyPrefixes: List<String>,
    public val expectedConsumers: List<String>,
    public val description: String,
    public val remediation: String,
    public val severity: RuleSeverity = RuleSeverity.ERROR,
    public val requiredPropertyValues: Map<String, String> = emptyMap(),
    public val disabledWhenPropertyValues: Map<String, String> = emptyMap(),
    public val ignoreWhenAbsentFromReport: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "Rule id must not be blank" }
        require(propertyPrefixes.isNotEmpty()) { "Rule $id must watch at least one property prefix" }
        require(expectedConsumers.isNotEmpty()) { "Rule $id must define at least one expected consumer" }
    }

    public class Builder internal constructor(private val id: String) {
        private val propertyPrefixes: MutableList<String> = mutableListOf()
        private val expectedConsumers: MutableList<String> = mutableListOf()
        private var description: String = "Configured properties have no active auto-configuration consumer."
        private var remediation: String = "Check @Conditional negative matches in /actuator/conditions or --debug output."
        private var severity: RuleSeverity = RuleSeverity.ERROR
        private val requiredPropertyValues: MutableMap<String, String> = linkedMapOf()
        private val disabledWhenPropertyValues: MutableMap<String, String> = linkedMapOf()
        private var ignoreWhenAbsentFromReport: Boolean = false

        public fun propertyPrefix(prefix: String): Builder = apply { propertyPrefixes += prefix }
        public fun propertyPrefixes(prefixes: Collection<String>): Builder = apply { propertyPrefixes += prefixes }
        public fun expectedConsumer(consumer: String): Builder = apply { expectedConsumers += consumer }
        public fun expectedConsumers(consumers: Collection<String>): Builder = apply { expectedConsumers += consumers }
        public fun description(description: String): Builder = apply { this.description = description }
        public fun remediation(remediation: String): Builder = apply { this.remediation = remediation }
        public fun severity(severity: RuleSeverity): Builder = apply { this.severity = severity }
        public fun requirePropertyValue(key: String, value: String): Builder = apply { requiredPropertyValues[key] = value }
        public fun disableWhenPropertyValue(key: String, value: String): Builder = apply { disabledWhenPropertyValues[key] = value }
        public fun ignoreWhenAbsentFromReport(ignore: Boolean): Builder = apply { this.ignoreWhenAbsentFromReport = ignore }

        public fun build(): PropertyConsumerRule = PropertyConsumerRule(
            id = id,
            propertyPrefixes = propertyPrefixes.toList(),
            expectedConsumers = expectedConsumers.toList(),
            description = description,
            remediation = remediation,
            severity = severity,
            requiredPropertyValues = requiredPropertyValues.toMap(),
            disabledWhenPropertyValues = disabledWhenPropertyValues.toMap(),
            ignoreWhenAbsentFromReport = ignoreWhenAbsentFromReport,
        )
    }

    public companion object {
        @JvmStatic
        public fun builder(id: String): Builder = Builder(id)
    }
}

public data class OrphanedPropertyViolation(
    public val rule: PropertyConsumerRule,
    public val configuredProperties: List<String>,
    public val consumerStatus: ConsumerStatus,
    public val unmetReasons: List<String>,
) {
    public fun formatSummary(): String = buildString {
        append("[${rule.severity}] ${rule.id}: ${rule.description}\n")
        append("  Configured properties : ${configuredProperties.joinToString(", ")}\n")
        append("  Expected consumers    : ${rule.expectedConsumers.joinToString(" OR ")}\n")
        append("  Observed status       : $consumerStatus\n")
        if (unmetReasons.isNotEmpty()) {
            append("  Condition details     : ${unmetReasons.joinToString(" | ")}\n")
        }
        append("  Remediation           : ${rule.remediation}")
    }
}

public data class GuardReport(
    public val evaluatedRules: Int,
    public val violations: List<OrphanedPropertyViolation>,
) {
    public val hasViolations: Boolean get() = violations.isNotEmpty()
    public val hasErrors: Boolean get() = violations.any { it.rule.severity == RuleSeverity.ERROR }

    public fun formatReport(): String {
        if (violations.isEmpty()) {
            return "BootTruth: $evaluatedRules rules evaluated, 0 orphaned property violations detected."
        }
        return buildString {
            appendLine("BootTruth detected ${violations.size} orphaned property violation(s) ($evaluatedRules rules evaluated):")
            violations.forEach { violation ->
                appendLine()
                appendLine(violation.formatSummary())
            }
        }.trimEnd()
    }
}
