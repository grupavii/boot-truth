package eu.grupavii.boottruth.core

import org.springframework.context.ConfigurableApplicationContext

/**
 * Runs [LivePropertyCheck] instances against a live [ConfigurableApplicationContext]
 * to verify that explicitly configured YAML/environment values actually took effect
 * on the instantiated Spring beans.
 */
class LivePropertyVerifier @JvmOverloads constructor(
    private val checks: List<LivePropertyCheck> = BuiltInLiveChecks.defaults(),
    private val disabledCheckIds: Set<String> = emptySet(),
) {

    fun verify(context: ConfigurableApplicationContext): LiveVerificationReport {
        val activeChecks = checks.filterNot { it.id in disabledCheckIds }
        val violations = activeChecks.flatMap { it.verify(context) }
        return LiveVerificationReport(
            evaluatedChecks = activeChecks.size,
            violations = violations,
        )
    }
}
