package eu.grupavii.boottruth.core

enum class RuleSeverity {
    ERROR,
    WARN,
}

enum class ConsumerStatus {
    MATCHED,
    BACKED_OFF,
    EXCLUDED,
    ABSENT_FROM_REPORT,
}

data class PropertyConsumerRule @JvmOverloads constructor(
    val id: String,
    val propertyPrefixes: List<String>,
    val expectedConsumers: List<String>,
    val description: String,
    val remediation: String,
    val severity: RuleSeverity = RuleSeverity.ERROR,
    val requiredPropertyValues: Map<String, String> = emptyMap(),
    val disabledWhenPropertyValues: Map<String, String> = emptyMap(),
    val ignoreWhenAbsentFromReport: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "Rule id must not be blank" }
        require(propertyPrefixes.isNotEmpty()) { "Rule $id must watch at least one property prefix" }
        require(expectedConsumers.isNotEmpty()) { "Rule $id must define at least one expected consumer" }
    }
}

data class OrphanedPropertyViolation(
    val rule: PropertyConsumerRule,
    val configuredProperties: List<String>,
    val consumerStatus: ConsumerStatus,
    val unmetReasons: List<String>,
) {
    fun formatSummary(): String = buildString {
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

data class GuardReport(
    val evaluatedRules: Int,
    val violations: List<OrphanedPropertyViolation>,
) {
    val hasViolations: Boolean get() = violations.isNotEmpty()
    val hasErrors: Boolean get() = violations.any { it.rule.severity == RuleSeverity.ERROR }

    fun formatReport(): String {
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
