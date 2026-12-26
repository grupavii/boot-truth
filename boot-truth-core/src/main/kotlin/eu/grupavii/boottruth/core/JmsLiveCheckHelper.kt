package eu.grupavii.boottruth.core

import org.springframework.beans.BeansException
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jms.config.DefaultJmsListenerContainerFactory
import org.springframework.jms.config.JmsListenerContainerFactory
import org.springframework.jms.config.SimpleJmsListenerEndpoint
import org.springframework.jms.core.JmsTemplate

internal object JmsLiveCheckHelper {

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-jms with a jakarta.jms.ConnectionFactory bean, " +
            "inject DefaultJmsListenerContainerFactoryConfigurer instead of building a bare listener factory bean, " +
            "and avoid defining a bare custom @Bean JmsTemplate that silently drops spring.jms.template.* settings."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val violations = mutableListOf<LiveVerificationViolation>()

        val hasTemplateProps = BuiltInLiveChecks.hasAnyPrefix(
            configured,
            "spring.jms.template",
            "spring.jms.pub-sub-domain",
        )
        val hasListenerProps = BuiltInLiveChecks.hasAnyPrefix(configured, "spring.jms.listener")
        val expectedPubSub = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.pub-sub-domain")
            ?.trim()?.lowercase()?.toBooleanStrictOrNull()

        // 1. Verify JmsTemplate live properties
        if (hasTemplateProps) {
            val templates = LiveCheckSupport.findActiveSingletons(context, JmsTemplate::class.java)
            if (templates.isEmpty()) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = if (BuiltInLiveChecks.hasAnyPrefix(configured, "spring.jms.template")) "spring.jms.template.*" else "spring.jms.pub-sub-domain",
                    expectedValue = ">= 1 JmsTemplate bean",
                    actualValue = "0 JmsTemplate beans",
                    beanName = null,
                    description = "JMS template properties are configured, but zero JmsTemplate beans exist in the live ApplicationContext.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            } else {
                val (beanName, template) = LiveCheckSupport.selectPrimaryOrNull(context, templates, JmsTemplate::class.java)
                    ?: return violations

                val expectedDest = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.template.default-destination")
                    ?.trim()?.takeIf { it.isNotEmpty() }
                if (expectedDest != null && template.defaultDestinationName != expectedDest) {
                    violations += mismatch(
                        checkId, severity, beanName,
                        "spring.jms.template.default-destination",
                        expectedDest,
                        template.defaultDestinationName ?: "<null>",
                        "Live JmsTemplate '$beanName' defaultDestinationName='${template.defaultDestinationName ?: "<null>"}' does not match configured spring.jms.template.default-destination='$expectedDest'.",
                    )
                }

                val expectedReceiveTimeout = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.template.receive-timeout")
                    ?.let(BuiltInLiveChecks::parseDurationMillis)
                if (expectedReceiveTimeout != null && template.receiveTimeout != expectedReceiveTimeout) {
                    violations += mismatch(
                        checkId, severity, beanName,
                        "spring.jms.template.receive-timeout",
                        "${expectedReceiveTimeout}ms",
                        "${template.receiveTimeout}ms",
                        "Live JmsTemplate '$beanName' receiveTimeout=${template.receiveTimeout}ms does not match configured spring.jms.template.receive-timeout=${expectedReceiveTimeout}ms.",
                    )
                }

                val expectedDeliveryDelay = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.template.delivery-delay")
                    ?.let(BuiltInLiveChecks::parseDurationMillis)
                if (expectedDeliveryDelay != null && template.deliveryDelay != expectedDeliveryDelay) {
                    violations += mismatch(
                        checkId, severity, beanName,
                        "spring.jms.template.delivery-delay",
                        "${expectedDeliveryDelay}ms",
                        "${template.deliveryDelay}ms",
                        "Live JmsTemplate '$beanName' deliveryDelay=${template.deliveryDelay}ms does not match configured spring.jms.template.delivery-delay=${expectedDeliveryDelay}ms.",
                    )
                }

                val expectedTtl = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.template.time-to-live")
                    ?.let(BuiltInLiveChecks::parseDurationMillis)
                if (expectedTtl != null && template.timeToLive != expectedTtl) {
                    violations += mismatch(
                        checkId, severity, beanName,
                        "spring.jms.template.time-to-live",
                        "${expectedTtl}ms",
                        "${template.timeToLive}ms",
                        "Live JmsTemplate '$beanName' timeToLive=${template.timeToLive}ms does not match configured spring.jms.template.time-to-live=${expectedTtl}ms.",
                    )
                }

                val expectedPriority = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.template.priority")
                    ?.trim()?.toIntOrNull()
                if (expectedPriority != null && template.priority != expectedPriority) {
                    violations += mismatch(
                        checkId, severity, beanName,
                        "spring.jms.template.priority",
                        expectedPriority.toString(),
                        template.priority.toString(),
                        "Live JmsTemplate '$beanName' priority=${template.priority} does not match configured spring.jms.template.priority=$expectedPriority.",
                    )
                }

                val expectedQos = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.template.qos-enabled")
                    ?.trim()?.lowercase()?.toBooleanStrictOrNull()
                if (expectedQos != null && template.isExplicitQosEnabled != expectedQos) {
                    violations += mismatch(
                        checkId, severity, beanName,
                        "spring.jms.template.qos-enabled",
                        expectedQos.toString(),
                        template.isExplicitQosEnabled.toString(),
                        "Live JmsTemplate '$beanName' explicitQosEnabled=${template.isExplicitQosEnabled} does not match configured spring.jms.template.qos-enabled=$expectedQos.",
                    )
                }

                if (expectedPubSub != null && template.isPubSubDomain != expectedPubSub) {
                    violations += mismatch(
                        checkId, severity, beanName,
                        "spring.jms.pub-sub-domain",
                        expectedPubSub.toString(),
                        template.isPubSubDomain.toString(),
                        "Live JmsTemplate '$beanName' pubSubDomain=${template.isPubSubDomain} does not match configured spring.jms.pub-sub-domain=$expectedPubSub.",
                    )
                }
            }
        }

        // 2. Verify JmsListenerContainerFactory live properties via public createListenerContainer API
        if (hasListenerProps) {
            val factories = LiveCheckSupport.findActiveSingletons(context, JmsListenerContainerFactory::class.java)
            if (factories.isEmpty()) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.jms.listener.*",
                    expectedValue = ">= 1 JmsListenerContainerFactory bean",
                    actualValue = "0 JmsListenerContainerFactory beans",
                    beanName = null,
                    description = "spring.jms.listener.* properties are configured, but zero JmsListenerContainerFactory beans exist in the live ApplicationContext.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            } else {
                val (beanName, factory) = LiveCheckSupport.selectPreferredOrPrimary(
                    context,
                    factories,
                    JmsListenerContainerFactory::class.java,
                    "jmsListenerContainerFactory",
                ) ?: return violations

                if (factory is DefaultJmsListenerContainerFactory) {
                    val probeEndpoint = SimpleJmsListenerEndpoint().apply {
                        id = "boot-truth-jms-probe"
                        destination = "boot-truth-probe"
                        messageListener = jakarta.jms.MessageListener { _ -> }
                    }
                    val container = runCatching { factory.createListenerContainer(probeEndpoint) }.getOrNull()
                    if (container != null) {
                        val expectedMin = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.listener.min-concurrency")
                            ?.trim()?.toIntOrNull()
                        if (expectedMin != null && container.concurrentConsumers != expectedMin) {
                            violations += mismatch(
                                checkId, severity, beanName,
                                "spring.jms.listener.min-concurrency",
                                expectedMin.toString(),
                                container.concurrentConsumers.toString(),
                                "Live DefaultJmsListenerContainerFactory '$beanName' concurrentConsumers=${container.concurrentConsumers} does not match configured spring.jms.listener.min-concurrency=$expectedMin.",
                            )
                        }

                        val expectedMax = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.listener.max-concurrency")
                            ?.trim()?.toIntOrNull()
                        if (expectedMax != null && container.maxConcurrentConsumers != expectedMax) {
                            violations += mismatch(
                                checkId, severity, beanName,
                                "spring.jms.listener.max-concurrency",
                                expectedMax.toString(),
                                container.maxConcurrentConsumers.toString(),
                                "Live DefaultJmsListenerContainerFactory '$beanName' maxConcurrentConsumers=${container.maxConcurrentConsumers} does not match configured spring.jms.listener.max-concurrency=$expectedMax.",
                            )
                        }

                        val expectedMaxMsgs = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.listener.max-messages-per-task")
                            ?.trim()?.toIntOrNull()
                        if (expectedMaxMsgs != null && container.maxMessagesPerTask != expectedMaxMsgs) {
                            violations += mismatch(
                                checkId, severity, beanName,
                                "spring.jms.listener.max-messages-per-task",
                                expectedMaxMsgs.toString(),
                                container.maxMessagesPerTask.toString(),
                                "Live DefaultJmsListenerContainerFactory '$beanName' maxMessagesPerTask=${container.maxMessagesPerTask} does not match configured spring.jms.listener.max-messages-per-task=$expectedMaxMsgs.",
                            )
                        }

                        val expectedAutoStartup = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jms.listener.auto-startup")
                            ?.trim()?.lowercase()?.toBooleanStrictOrNull()
                        if (expectedAutoStartup != null && container.isAutoStartup != expectedAutoStartup) {
                            violations += mismatch(
                                checkId, severity, beanName,
                                "spring.jms.listener.auto-startup",
                                expectedAutoStartup.toString(),
                                container.isAutoStartup.toString(),
                                "Live DefaultJmsListenerContainerFactory '$beanName' autoStartup=${container.isAutoStartup} does not match configured spring.jms.listener.auto-startup=$expectedAutoStartup.",
                            )
                        }

                        if (expectedPubSub != null && container.isPubSubDomain != expectedPubSub) {
                            violations += mismatch(
                                checkId, severity, beanName,
                                "spring.jms.pub-sub-domain",
                                expectedPubSub.toString(),
                                container.isPubSubDomain.toString(),
                                "Live DefaultJmsListenerContainerFactory '$beanName' pubSubDomain=${container.isPubSubDomain} does not match configured spring.jms.pub-sub-domain=$expectedPubSub.",
                            )
                        }
                    }
                }
            }
        }

        return violations
    }

    private fun <T : Any> selectPrimary(
        context: ConfigurableApplicationContext,
        beans: Map<String, T>,
        type: Class<T>,
    ): Pair<String, T> {
        if (beans.size == 1) {
            val only = beans.entries.first()
            return only.key to only.value
        }
        try {
            val primary = context.getBean(type)
            val matched = beans.entries.firstOrNull { it.value === primary }
            if (matched != null) return matched.key to matched.value
        } catch (_: BeansException) {
            // Multiple non-primary beans
        }
        val first = beans.entries.first()
        return first.key to first.value
    }

    private fun mismatch(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        propertyKey: String,
        expectedValue: String,
        actualValue: String,
        description: String,
    ): LiveVerificationViolation = LiveVerificationViolation(
        checkId = checkId,
        propertyKey = propertyKey,
        expectedValue = expectedValue,
        actualValue = actualValue,
        beanName = beanName,
        description = description,
        remediation = REMEDIATION,
        severity = severity,
    )
}
