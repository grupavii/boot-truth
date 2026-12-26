package eu.grupavii.boottruth.starter

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer
import org.springframework.boot.diagnostics.FailureAnalysis

/**
 * Formats [BootTruthStartupFailureException] into a concise, actionable Spring Boot
 * `APPLICATION FAILED TO START` banner in `boot-truth.mode=FAIL`.
 */
public class BootTruthStartupFailureAnalyzer : AbstractFailureAnalyzer<BootTruthStartupFailureException>() {

    override fun analyze(
        rootFailure: Throwable,
        cause: BootTruthStartupFailureException,
    ): FailureAnalysis {
        val description = cause.message ?: "BootTruth detected critical Spring Boot configuration drift at startup."
        val action = buildString {
            append("Resolve the BootTruth violation(s) listed above (add missing Boot 4 modular starters, ")
            append("switch custom beans to Boot customizer/configurer callbacks, or mark auxiliary beans ")
            append("with @Bean(defaultCandidate = false)). To temporarily log without aborting startup, ")
            append("set boot-truth.mode=WARN or disable specific rule/check IDs via ")
            append("boot-truth.disabled-rules / boot-truth.live-verification.disabled-checks.")
        }
        return FailureAnalysis(description, action, cause)
    }
}
