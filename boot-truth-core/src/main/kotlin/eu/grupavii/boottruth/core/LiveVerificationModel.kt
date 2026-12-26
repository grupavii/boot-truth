package eu.grupavii.boottruth.core

import org.springframework.context.ConfigurableApplicationContext

/**
 * SPI for verifying that explicitly configured property values actually took effect
 * on live Spring beans inside a running [ConfigurableApplicationContext].
 *
 * Implementations must honor BootTruth's zero-false-positive invariant: never emit a
 * violation when the user did not explicitly configure the relevant property.
 */
public interface LivePropertyCheck {
    public val id: String
    public val severity: RuleSeverity
        get() = RuleSeverity.ERROR

    public fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation>
}

public data class LiveVerificationViolation @JvmOverloads constructor(
    public val checkId: String,
    public val propertyKey: String,
    public val expectedValue: String,
    public val actualValue: String,
    public val beanName: String?,
    public val description: String,
    public val remediation: String,
    public val severity: RuleSeverity = RuleSeverity.ERROR,
) {
    public fun formatSummary(): String = buildString {
        append("[$severity] $checkId: $description\n")
        append("  Configured property   : $propertyKey\n")
        append("  Expected live value   : $expectedValue\n")
        append("  Observed live value   : $actualValue\n")
        if (!beanName.isNullOrBlank()) {
            append("  Inspected bean        : $beanName\n")
        }
        append("  Remediation           : $remediation")
    }

    public class Builder internal constructor(private val checkId: String) {
        private var propertyKey: String = ""
        private var expectedValue: String = ""
        private var actualValue: String = ""
        private var beanName: String? = null
        private var description: String = ""
        private var remediation: String = ""
        private var severity: RuleSeverity = RuleSeverity.ERROR

        public fun propertyKey(propertyKey: String): Builder = apply { this.propertyKey = propertyKey }
        public fun expectedValue(expectedValue: String): Builder = apply { this.expectedValue = expectedValue }
        public fun actualValue(actualValue: String): Builder = apply { this.actualValue = actualValue }
        public fun beanName(beanName: String?): Builder = apply { this.beanName = beanName }
        public fun description(description: String): Builder = apply { this.description = description }
        public fun remediation(remediation: String): Builder = apply { this.remediation = remediation }
        public fun severity(severity: RuleSeverity): Builder = apply { this.severity = severity }

        public fun build(): LiveVerificationViolation = LiveVerificationViolation(
            checkId = checkId,
            propertyKey = propertyKey,
            expectedValue = expectedValue,
            actualValue = actualValue,
            beanName = beanName,
            description = description,
            remediation = remediation,
            severity = severity,
        )
    }

    public companion object {
        @JvmStatic
        public fun builder(checkId: String): Builder = Builder(checkId)
    }
}

public data class LiveVerificationReport(
    public val evaluatedChecks: Int,
    public val violations: List<LiveVerificationViolation>,
) {
    public val hasViolations: Boolean get() = violations.isNotEmpty()
    public val hasErrors: Boolean get() = violations.any { it.severity == RuleSeverity.ERROR }

    public fun formatReport(): String {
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
