package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory
import org.springframework.amqp.rabbit.connection.ConnectionFactory
import org.springframework.boot.rabbitmq.autoconfigure.RabbitAutoConfiguration
import org.springframework.boot.rabbitmq.autoconfigure.RabbitProperties
import org.springframework.boot.rabbitmq.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Trap proof: Defining a bare `rabbitListenerContainerFactory` bean
 * causes `RabbitAnnotationDrivenConfiguration#simpleRabbitListenerContainerFactory` to back off,
 * silently ignoring `spring.rabbitmq.listener.simple.*` concurrency, prefetch, and Virtual Threads.
 */
class AmqpRabbitListenerTrapTest {

    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(RabbitAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    class NaiveCustomRabbitFactoryConfig {
        @Bean
        fun rabbitListenerContainerFactory(
            connectionFactory: ConnectionFactory,
        ): SimpleRabbitListenerContainerFactory =
            SimpleRabbitListenerContainerFactory().apply {
                setConnectionFactory(connectionFactory)
            }
    }

    @Configuration(proxyBeanMethods = false)
    class ProperlyConfiguredRabbitFactoryConfig {
        @Bean
        fun rabbitListenerContainerFactory(
            configurer: SimpleRabbitListenerContainerFactoryConfigurer,
            connectionFactory: ConnectionFactory,
        ): SimpleRabbitListenerContainerFactory =
            SimpleRabbitListenerContainerFactory().also { factory ->
                configurer.configure(factory, connectionFactory)
            }
    }

    @Test
    fun `auto-configured rabbitListenerContainerFactory passes BT-AMQP-001 and LIVE-AMQP-001 cleanly for Simple and Direct containers`() {
        runner
            .withPropertyValues(
                "spring.rabbitmq.listener.simple.concurrency=4",
                "spring.rabbitmq.listener.simple.max-concurrency=10",
                "spring.rabbitmq.listener.simple.prefetch=25",
                "spring.threads.virtual.enabled=true",
            )
            .run { context ->
                val props = context.getBean(RabbitProperties::class.java)
                assertThat(props.listener.simple.concurrency).isEqualTo(4)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("RabbitAnnotationDrivenConfiguration#simpleRabbitListenerContainerFactory")
            }

        runner
            .withPropertyValues(
                "spring.rabbitmq.listener.type=direct",
                "spring.rabbitmq.listener.direct.consumers-per-queue=3",
                "spring.rabbitmq.listener.direct.prefetch=15",
                "spring.threads.virtual.enabled=true",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("RabbitAnnotationDrivenConfiguration#directRabbitListenerContainerFactory")
            }
    }

    @Test
    fun `custom bare rabbitListenerContainerFactory triggers both BT-AMQP-001 and LIVE-AMQP-001 while YAML still binds into RabbitProperties`() {
        runner
            .withUserConfiguration(NaiveCustomRabbitFactoryConfig::class.java)
            .withPropertyValues(
                "spring.rabbitmq.listener.simple.concurrency=4",
                "spring.rabbitmq.listener.simple.max-concurrency=10",
                "spring.rabbitmq.listener.simple.prefetch=25",
                "spring.threads.virtual.enabled=true",
            )
            .run { context ->
                val props = context.getBean(RabbitProperties::class.java)
                assertThat(props.listener.simple.concurrency).isEqualTo(4)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-AMQP-001")
                    .hasMessageContaining("spring.rabbitmq.listener.simple.concurrency")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-AMQP-001")
                    .hasMessageContaining("spring.rabbitmq.listener.simple.concurrency")
                    .hasMessageContaining("spring.rabbitmq.listener.simple.max-concurrency")
                    .hasMessageContaining("spring.rabbitmq.listener.simple.prefetch")
                    .hasMessageContaining("spring.threads.virtual.enabled")
            }
    }

    @Test
    fun `properly configured custom factory using Configurer passes LIVE-AMQP-001 and can explicitly allowlist BT-AMQP-001`() {
        runner
            .withUserConfiguration(ProperlyConfiguredRabbitFactoryConfig::class.java)
            .withPropertyValues(
                "spring.rabbitmq.listener.simple.concurrency=4",
                "spring.rabbitmq.listener.simple.max-concurrency=10",
                "spring.rabbitmq.listener.simple.prefetch=25",
                "spring.threads.virtual.enabled=true",
            )
            .run { context ->
                assertThat(context).hasBean("rabbitListenerContainerFactory")
                BootTruthAssertions.verify(context)
                    .ignoringRules("BT-AMQP-001")
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }
}
