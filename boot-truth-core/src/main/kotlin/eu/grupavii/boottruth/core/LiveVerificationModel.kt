package eu.grupavii.boottruth.core

import org.springframework.context.ConfigurableApplicationContext

/**
 * SPI for verifying that explicitly configured property values actually took effect
 * on live Spring beans inside a running [ConfigurableApplicationContext].
 *
 * Implementations must honor BootTruth's zero-false-positive invariant: never emit a
 * violation when the user did not explicitly configure the relevant property.
 */
interface LivePropertyCheck {
    val id: String
    val severity: RuleSeverity
        get() = RuleSeverity.ERROR

    fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation>
}

data class LiveVerificationViolation @JvmOverloads constructor(
    val checkId: String,
    val propertyKey: String,
    val expectedValue: String,
    val actualValue: String,
    val beanName: String?,
    val description: String,
    val remediation: String,
    val severity: RuleSeverity = RuleSeverity.ERROR,
) {
    fun formatSummary(): String = buildString {
        append("[$severity] $checkId: $description\n")
        append("  Configured property   : $propertyKey\n")
        append("  Expected live value   : $expectedValue\n")
        append("  Observed live value   : $actualValue\n")
        if (!beanName.isNullOrBlank()) {
            append("  Inspected bean        : $beanName\n")
        }
        append("  Remediation           : $remediation")
    }
}

data class LiveVerificationReport(
    val evaluatedChecks: Int,
    val violations: List<LiveVerificationViolation>,
) {
    val hasViolations: Boolean get() = violations.isNotEmpty()
    val hasErrors: Boolean get() = violations.any { it.severity == RuleSeverity.ERROR }

    fun formatReport(): String {
        if (violations.isEmpty()) {
            return "BootTruth live verification: $evaluatedChecks checks evaluated, 0 property-value mismatches detected."
        }
        return buildString {
            appendLine("BootTruth live verification detected ${violations.size} mismatch(es) ($evaluatedChecks checks evaluated):")
            violations.forEach { violation ->
                appendLine()
                appendLine(violation.formatSummary())
            }
        }.trimEnd()
    }
}
