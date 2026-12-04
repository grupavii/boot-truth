package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.BuiltInRules
import eu.grupavii.boottruth.core.OrphanedPropertyGuard
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean

@AutoConfiguration
@EnableConfigurationProperties(BootTruthProperties::class)
@ConditionalOnProperty(prefix = "boot-truth", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class BootTruthAutoConfiguration {

    private val logger = LoggerFactory.getLogger(BootTruthAutoConfiguration::class.java)

    @Bean
    @ConditionalOnMissingBean
    fun orphanedPropertyGuard(properties: BootTruthProperties): OrphanedPropertyGuard =
        OrphanedPropertyGuard(
            rules = BuiltInRules.defaults() + properties.customRules.map { it.toRule() },
            disabledRuleIds = properties.disabledRules,
        )

    @Bean
    fun bootTruthStartupVerifier(
        context: ConfigurableApplicationContext,
        guard: OrphanedPropertyGuard,
        properties: BootTruthProperties,
    ): SmartInitializingSingleton = SmartInitializingSingleton {
        val report = guard.inspect(context)
        if (!report.hasViolations) {
            logger.debug("{}", report.formatReport())
            return@SmartInitializingSingleton
        }

        val message = report.formatReport()
        when (properties.mode) {
            BootTruthProperties.Mode.WARN -> logger.warn("\n{}", message)
            BootTruthProperties.Mode.FAIL -> {
                if (report.hasErrors) {
                    throw BootTruthStartupFailureException(report)
                }
                logger.warn("\n{}", message)
            }
        }
    }
}
