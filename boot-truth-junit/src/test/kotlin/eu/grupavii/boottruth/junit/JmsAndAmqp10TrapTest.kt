package eu.grupavii.boottruth.junit

import jakarta.jms.Connection
import jakarta.jms.ConnectionFactory
import jakarta.jms.JMSContext
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.amqp.client.AmqpConnectionFactory
import org.springframework.amqp.client.SingleAmqpConnectionFactory
import org.springframework.amqp.client.config.MethodAmqpMessageListenerContainerFactory
import org.springframework.boot.amqp.autoconfigure.AmqpAutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jms.autoconfigure.JmsAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jms.config.DefaultJmsListenerContainerFactory
import org.springframework.jms.core.JmsTemplate

/**
 * Executable Spring Boot 4.2 proof tests (zero Docker / zero broker) for:
 * - JMS (`BT-JMS-001`, `BT-JMS-002`, `LIVE-JMS-001`): missing `spring-boot-starter-jms` / `ConnectionFactory`,
 *   bare custom `@Bean DefaultJmsListenerContainerFactory` & `@Bean JmsTemplate` silently dropping YAML settings,
 *   and healthy `JmsAutoConfiguration`
 * - Spring Boot 4.2 AMQP 1.0 (`BT-AMQP-002`, `BT-AMQP-003`, `LIVE-AMQP-002`): missing `spring-boot-starter-amqp`,
 *   bare custom `@Bean AmqpConnectionFactory` & `@Bean MethodAmqpMessageListenerContainerFactory`,
 *   and healthy `AmqpAutoConfiguration`
 */
class JmsAndAmqp10TrapTest {

    private class StubJmsConnectionFactory : ConnectionFactory {
        override fun createConnection(): Connection = throw UnsupportedOperationException("stub")
        override fun createConnection(userName: String?, password: String?): Connection =
            throw UnsupportedOperationException("stub")
        override fun createContext(): JMSContext = throw UnsupportedOperationException("stub")
        override fun createContext(userName: String?, password: String?): JMSContext =
            throw UnsupportedOperationException("stub")
        override fun createContext(userName: String?, password: String?, sessionMode: Int): JMSContext =
            throw UnsupportedOperationException("stub")
        override fun createContext(sessionMode: Int): JMSContext = throw UnsupportedOperationException("stub")
    }

    @Configuration(proxyBeanMethods = false)
    class StubJmsConnectionFactoryConfig {
        @Bean
        fun connectionFactory(): ConnectionFactory = StubJmsConnectionFactory()
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomJmsBeansConfig {
        @Bean
        fun jmsListenerContainerFactory(cf: ConnectionFactory): DefaultJmsListenerContainerFactory =
            DefaultJmsListenerContainerFactory().apply {
                setConnectionFactory(cf)
            }

        @Bean
        fun jmsTemplate(cf: ConnectionFactory): JmsTemplate = JmsTemplate(cf)
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomAmqp10ListenerFactoryConfig {
        @Bean
        fun amqpListenerContainerFactory(cf: AmqpConnectionFactory): MethodAmqpMessageListenerContainerFactory =
            MethodAmqpMessageListenerContainerFactory(cf).apply {
                setAutoStartup(true)
            }
    }

    @Configuration(proxyBeanMethods = false)
    class CustomAmqp10ConnectionFactoryConfig {
        @Bean
        fun customAmqpConnectionFactory(): AmqpConnectionFactory = SingleAmqpConnectionFactory()
    }

    private val jmsRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JmsAutoConfiguration::class.java))
        .withUserConfiguration(StubJmsConnectionFactoryConfig::class.java)

    private val amqp10Runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(AmqpAutoConfiguration::class.java))

    @Test
    fun `emits zero false positives when JMS and AMQP 1_0 properties are not configured`() {
        jmsRunner.run { context ->
            assertThat(context).hasNotFailed()
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
        }

        amqp10Runner.run { context ->
            assertThat(context).hasNotFailed()
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
        }
    }

    @Test
    fun `BT-JMS-001, BT-JMS-002, and LIVE-JMS-001 catch missing starter or bare custom JMS factory and JmsTemplate`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "spring.jms.listener.min-concurrency=3",
                "spring.jms.template.receive-timeout=2s",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JMS-001")
                    .hasMessageContaining("BT-JMS-002")
                    .hasMessageContaining("ABSENT_FROM_REPORT")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-JMS-001")
                    .hasMessageContaining("0 JmsTemplate beans")
                    .hasMessageContaining("0 JmsListenerContainerFactory beans")
            }

        jmsRunner
            .withUserConfiguration(BareCustomJmsBeansConfig::class.java)
            .withPropertyValues(
                "spring.jms.pub-sub-domain=true",
                "spring.jms.listener.min-concurrency=3",
                "spring.jms.listener.max-concurrency=8",
                "spring.jms.listener.max-messages-per-task=20",
                "spring.jms.listener.auto-startup=false",
                "spring.jms.template.default-destination=orders.topic",
                "spring.jms.template.receive-timeout=5s",
                "spring.jms.template.delivery-delay=1s",
                "spring.jms.template.time-to-live=30s",
                "spring.jms.template.priority=7",
                "spring.jms.template.qos-enabled=true",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JMS-001")
                    .hasMessageContaining("BT-JMS-002")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-JMS-001")
                    .hasMessageContaining("spring.jms.listener.min-concurrency")
                    .hasMessageContaining("spring.jms.listener.max-concurrency")
                    .hasMessageContaining("spring.jms.listener.auto-startup")
                    .hasMessageContaining("spring.jms.template.default-destination")
                    .hasMessageContaining("spring.jms.template.receive-timeout")
                    .hasMessageContaining("spring.jms.pub-sub-domain")
            }
    }

    @Test
    fun `passes cleanly with auto-configured JmsAutoConfiguration`() {
        jmsRunner
            .withPropertyValues(
                "spring.jms.pub-sub-domain=true",
                "spring.jms.listener.min-concurrency=3",
                "spring.jms.listener.max-concurrency=8",
                "spring.jms.listener.max-messages-per-task=20",
                "spring.jms.listener.auto-startup=false",
                "spring.jms.template.default-destination=orders.topic",
                "spring.jms.template.receive-timeout=5s",
                "spring.jms.template.delivery-delay=1s",
                "spring.jms.template.time-to-live=30s",
                "spring.jms.template.priority=7",
                "spring.jms.template.qos-enabled=true",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("JmsAnnotationDrivenConfiguration#jmsListenerContainerFactory")
            }
    }

    @Test
    fun `BT-AMQP-002, BT-AMQP-003, and LIVE-AMQP-002 catch missing starter or custom AMQP 1_0 factory back-offs`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "spring.amqp.host=broker.internal",
                "spring.amqp.listener.concurrency=4",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-AMQP-002")
                    .hasMessageContaining("BT-AMQP-003")
                    .hasMessageContaining("ABSENT_FROM_REPORT")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-AMQP-002")
                    .hasMessageContaining("0 AmqpConnectionFactory beans")
            }

        amqp10Runner
            .withUserConfiguration(
                CustomAmqp10ConnectionFactoryConfig::class.java,
                BareCustomAmqp10ListenerFactoryConfig::class.java,
            )
            .withPropertyValues(
                "spring.amqp.host=broker.internal",
                "spring.amqp.listener.auto-startup=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-AMQP-002")
                    .hasMessageContaining("BT-AMQP-003")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-AMQP-002")
                    .hasMessageContaining("spring.amqp.listener.auto-startup")
            }
    }

    @Test
    fun `passes cleanly with auto-configured Spring Boot 4_2 AMQP 1_0 AmqpAutoConfiguration`() {
        amqp10Runner
            .withPropertyValues(
                "spring.amqp.host=broker.internal",
                "spring.amqp.port=5672",
                "spring.amqp.listener.concurrency=4",
                "spring.amqp.listener.auto-startup=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("AmqpAutoConfiguration\$AmqpConnectionFactoryConfiguration#amqpConnectionFactory")
                    .assertAutoConfigMatched("AmqpAnnotationDrivenConfiguration#amqpMessageListenerContainerFactory")
            }
    }
}
