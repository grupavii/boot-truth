package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.BuiltInLiveChecks
import eu.grupavii.boottruth.core.BuiltInRules
import eu.grupavii.boottruth.core.ClassicBridgeDetector
import eu.grupavii.boottruth.core.LivePropertyCheck
import eu.grupavii.boottruth.core.LivePropertyVerifier
import eu.grupavii.boottruth.core.OrphanedPropertyGuard
import eu.grupavii.boottruth.core.PropertyConsumerRule
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.ApplicationListener
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.event.ContextRefreshedEvent
import org.springframework.core.Ordered
import java.util.concurrent.atomic.AtomicBoolean

@AutoConfiguration
@EnableConfigurationProperties(BootTruthProperties::class)
@ConditionalOnProperty(prefix = "boot-truth", name = ["enabled"], havingValue = "true", matchIfMissing = true)
public class BootTruthAutoConfiguration {

    private val logger = LoggerFactory.getLogger(BootTruthAutoConfiguration::class.java)

    @Bean
    @ConditionalOnMissingBean
    public fun orphanedPropertyGuard(
        properties: BootTruthProperties,
        customRules: ObjectProvider<PropertyConsumerRule>,
    ): OrphanedPropertyGuard =
        OrphanedPropertyGuard(
            rules = BuiltInRules.defaults() +
                properties.customRules.map { it.toRule() } +
                customRules.orderedStream().toList(),
            disabledRuleIds = properties.disabledRules,
        )

    @Bean
    @ConditionalOnMissingBean
    public fun livePropertyVerifier(
        properties: BootTruthProperties,
        customChecks: ObjectProvider<LivePropertyCheck>,
    ): LivePropertyVerifier =
        LivePropertyVerifier(
            checks = BuiltInLiveChecks.defaults() + customChecks.orderedStream().toList(),
            disabledCheckIds = properties.liveVerification.disabledChecks,
        )

    @Bean
    @ConditionalOnMissingBean
    public fun classicBridgeDetector(): ClassicBridgeDetector = ClassicBridgeDetector()

    @Bean
    public fun bootTruthStartupVerifier(
        context: ConfigurableApplicationContext,
        guard: OrphanedPropertyGuard,
        liveVerifier: LivePropertyVerifier,
        classicBridgeDetector: ClassicBridgeDetector,
        properties: BootTruthProperties,
    ): ApplicationListener<ContextRefreshedEvent> = BootTruthStartupListener(
        context = context,
        guard = guard,
        liveVerifier = liveVerifier,
        classicBridgeDetector = classicBridgeDetector,
        properties = properties,
        logger = logger,
    )

    /**
     * Runs startup verification on [ContextRefreshedEvent] (after all `SmartInitializingSingleton`s,
     * `SmartLifecycle` beans, and `ScheduledAnnotationBeanPostProcessor` `@Scheduled` registrations
     * have completed, while still aborting `refresh()` cleanly in [BootTruthProperties.Mode.FAIL]).
     */
    private class BootTruthStartupListener(
        private val context: ConfigurableApplicationContext,
        private val guard: OrphanedPropertyGuard,
        private val liveVerifier: LivePropertyVerifier,
        private val classicBridgeDetector: ClassicBridgeDetector,
        private val properties: BootTruthProperties,
        private val logger: org.slf4j.Logger,
    ) : ApplicationListener<ContextRefreshedEvent>, Ordered {

        private val executed = AtomicBoolean(false)

        override fun getOrder(): Int = Ordered.LOWEST_PRECEDENCE

        override fun onApplicationEvent(event: ContextRefreshedEvent) {
            if (event.applicationContext !== context) {
                return
            }
            if (!executed.compareAndSet(false, true)) {
                return
            }

            val report = guard.inspect(context)
            val liveReport = if (properties.liveVerification.enabled) {
                liveVerifier.verify(context)
            } else {
                null
            }
            val classicBridgeDisabled = !properties.classicBridge.enabled ||
                ClassicBridgeDetector.RULE_ID in properties.disabledRules
            val classicBridgeReport = if (!classicBridgeDisabled) {
                classicBridgeDetector.inspect(
                    context = context,
                    severity = properties.classicBridge.severity,
                    includeTestBridges = properties.classicBridge.includeTestBridges,
                )
            } else {
                null
            }

            val hasAnyViolations = report.hasViolations ||
                (liveReport?.hasViolations == true) ||
                (classicBridgeReport?.hasClassicBridgeJars == true)
            if (!hasAnyViolations) {
                logger.debug("{}", report.formatReport())
                if (liveReport != null) {
                    logger.debug("{}", liveReport.formatReport())
                }
                if (classicBridgeReport != null) {
                    logger.debug("{}", classicBridgeReport.formatReport())
                }
                return
            }

            val message = BootTruthStartupFailureException.formatCombinedMessage(report, liveReport, classicBridgeReport)
            val hasAnyErrors = report.hasErrors ||
                (liveReport?.hasErrors == true) ||
                (classicBridgeReport?.hasErrors == true)
            when (properties.mode) {
                BootTruthProperties.Mode.WARN -> logger.warn("\n{}", message)
                BootTruthProperties.Mode.FAIL -> {
                    if (hasAnyErrors) {
                        throw BootTruthStartupFailureException(report, liveReport, classicBridgeReport)
                    }
                    logger.warn("\n{}", message)
                }
            }
        }
    }
}
