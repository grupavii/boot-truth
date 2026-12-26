package eu.grupavii.boottruth.core

import org.springframework.amqp.client.AmqpClient
import org.springframework.amqp.client.AmqpConnectionFactory
import org.springframework.amqp.client.config.AmqpMessageListenerContainerFactory
import org.springframework.amqp.client.config.SimpleAmqpListenerEndpoint
import org.springframework.beans.BeansException
import org.springframework.context.ConfigurableApplicationContext

internal object Amqp10LiveCheckHelper {

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-amqp (Spring Boot 4.2+ AMQP 1.0 starter), " +
            "customize connections via ConnectionOptionsCustomizer, and inject " +
            "AmqpMessageListenerContainerFactoryConfigurer instead of constructing a bare listener factory bean."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val violations = mutableListOf<LiveVerificationViolation>()

        // 1. Verify AmqpConnectionFactory bean exists
        val connectionFactories = LiveCheckSupport.findActiveSingletons(context, AmqpConnectionFactory::class.java)
        if (connectionFactories.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.amqp.*",
                expectedValue = ">= 1 AmqpConnectionFactory bean",
                actualValue = "0 AmqpConnectionFactory beans",
                beanName = null,
                description = "spring.amqp.* (AMQP 1.0) properties are configured, but zero AmqpConnectionFactory beans exist in the live ApplicationContext.",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        // 2. Verify AmqpClient exists when spring.amqp.client.* is configured
        if (BuiltInLiveChecks.hasAnyPrefix(configured, "spring.amqp.client")) {
            val clients = LiveCheckSupport.findActiveSingletons(context, AmqpClient::class.java)
            if (clients.isEmpty()) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.amqp.client.*",
                    expectedValue = ">= 1 AmqpClient bean",
                    actualValue = "0 AmqpClient beans",
                    beanName = null,
                    description = "spring.amqp.client.* properties are configured, but zero AmqpClient beans exist in the live ApplicationContext.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        // 3. Verify AmqpMessageListenerContainerFactory & listener auto-startup via public createContainer API
        if (BuiltInLiveChecks.hasAnyPrefix(configured, "spring.amqp.listener")) {
            val factories = LiveCheckSupport.findActiveSingletons(context, AmqpMessageListenerContainerFactory::class.java)
            if (factories.isEmpty()) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.amqp.listener.*",
                    expectedValue = ">= 1 AmqpMessageListenerContainerFactory bean",
                    actualValue = "0 AmqpMessageListenerContainerFactory beans",
                    beanName = null,
                    description = "spring.amqp.listener.* properties are configured, but zero AmqpMessageListenerContainerFactory beans exist in the live ApplicationContext.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            } else {
                val (beanName, factory) = LiveCheckSupport.selectPreferredOrPrimary(
                    context,
                    factories,
                    AmqpMessageListenerContainerFactory::class.java,
                    "amqpListenerContainerFactory",
                ) ?: return violations

                val expectedAutoStartup = BuiltInLiveChecks.resolveProperty(env, configured, "spring.amqp.listener.auto-startup")
                    ?.trim()?.lowercase()?.toBooleanStrictOrNull()
                if (expectedAutoStartup != null) {
                    val probeEndpoint = SimpleAmqpListenerEndpoint({ _ -> }, "boot-truth-probe").apply {
                        setId("boot-truth-amqp10-probe")
                    }
                    val container = runCatching { factory.createContainer(probeEndpoint) }.getOrNull()
                    if (container != null && container.isAutoStartup != expectedAutoStartup) {
                        violations += LiveVerificationViolation(
                            checkId = checkId,
                            propertyKey = "spring.amqp.listener.auto-startup",
                            expectedValue = expectedAutoStartup.toString(),
                            actualValue = container.isAutoStartup.toString(),
                            beanName = beanName,
                            description = "Live AmqpMessageListenerContainerFactory '$beanName' autoStartup=${container.isAutoStartup} does not match configured spring.amqp.listener.auto-startup=$expectedAutoStartup.",
                            remediation = REMEDIATION,
                            severity = severity,
                        )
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
}
