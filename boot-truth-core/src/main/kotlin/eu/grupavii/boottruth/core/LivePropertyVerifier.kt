package eu.grupavii.boottruth.core

import org.slf4j.LoggerFactory
import org.springframework.context.ConfigurableApplicationContext

/**
 * Runs [LivePropertyCheck] instances against a live [ConfigurableApplicationContext]
 * to verify that explicitly configured YAML/environment values actually took effect
 * on the instantiated Spring beans.
 */
public class LivePropertyVerifier @JvmOverloads constructor(
    private val checks: List<LivePropertyCheck> = BuiltInLiveChecks.defaults(),
    private val disabledCheckIds: Set<String> = emptySet(),
) {

    private val logger = LoggerFactory.getLogger(LivePropertyVerifier::class.java)

    public fun verify(context: ConfigurableApplicationContext): LiveVerificationReport {
        val activeChecks = checks.filterNot { it.id in disabledCheckIds }
        val violations = EnvironmentPropertyLookup.withScopedCache(context.environment) {
            activeChecks.flatMap { check ->
                try {
                    check.verify(context)
                } catch (ex: Exception) {
                    logger.warn(
                        "BootTruth live check '{}' threw {} during verification and was skipped: {}",
                        check.id,
                        ex.javaClass.simpleName,
                        ex.message,
                    )
                    emptyList()
                }
            }
        }
        return LiveVerificationReport(
            evaluatedChecks = activeChecks.size,
            violations = violations,
        )
    }
}
