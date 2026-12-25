package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.kafka.autoconfigure.ConcurrentKafkaListenerContainerFactoryConfigurer
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration
import org.springframework.boot.kafka.autoconfigure.KafkaProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory
import org.springframework.kafka.core.ConsumerFactory

/**
 * Trap proof: Kafka listener concurrency and Virtual Threads silently dropped
 * when a custom `kafkaListenerContainerFactory` bean is defined without injecting
 * [ConcurrentKafkaListenerContainerFactoryConfigurer].
 */
class KafkaListenerAndVirtualThreadsTrapTest {

    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    class NaiveCustomKafkaFactoryConfig {
        @Bean
        fun kafkaListenerContainerFactory(
            consumerFactory: ConsumerFactory<Any, Any>,
        ): ConcurrentKafkaListenerContainerFactory<Any, Any> =
            ConcurrentKafkaListenerContainerFactory<Any, Any>().apply {
                setConsumerFactory(consumerFactory)
            }
    }

    @Configuration(proxyBeanMethods = false)
    class PlatformSimpleAsyncKafkaFactoryConfig {
        @Bean
        fun kafkaListenerContainerFactory(
            consumerFactory: ConsumerFactory<Any, Any>,
        ): ConcurrentKafkaListenerContainerFactory<Any, Any> =
            ConcurrentKafkaListenerContainerFactory<Any, Any>().apply {
                setConsumerFactory(consumerFactory)
                setConcurrency(4)
                containerProperties.listenerTaskExecutor = SimpleAsyncTaskExecutor("platform-kafka-")
            }
    }

    @Configuration(proxyBeanMethods = false)
    class ProperlyConfiguredKafkaFactoryConfig {
        @Bean
        fun kafkaListenerContainerFactory(
            configurer: ConcurrentKafkaListenerContainerFactoryConfigurer,
            consumerFactory: ConsumerFactory<Any, Any>,
        ): ConcurrentKafkaListenerContainerFactory<Any, Any> =
            ConcurrentKafkaListenerContainerFactory<Any, Any>().also { factory ->
                configurer.configure(factory, consumerFactory)
            }
    }

    @Test
    fun `auto-configured kafkaListenerContainerFactory applies YAML concurrency and Virtual Threads`() {
        runner
            .withPropertyValues(
                "spring.kafka.bootstrap-servers=localhost:9092",
                "spring.kafka.listener.concurrency=4",
                "spring.threads.virtual.enabled=true",
            )
            .run { context ->
                val factory = context.getBean("kafkaListenerContainerFactory", ConcurrentKafkaListenerContainerFactory::class.java)
                assertThat(factory.containerProperties.listenerTaskExecutor)
                    .isInstanceOf(SimpleAsyncTaskExecutor::class.java)
                assertThat(factory.createContainer("__boot-truth-test-probe__").concurrency).isEqualTo(4)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertKafkaListenerConfigApplied(expectedConcurrency = 4, expectVirtualThreads = true)
            }
    }

    @Test
    fun `custom kafkaListenerContainerFactory without Configurer silently drops concurrency and Virtual Threads`() {
        runner
            .withUserConfiguration(NaiveCustomKafkaFactoryConfig::class.java)
            .withPropertyValues(
                "spring.kafka.bootstrap-servers=localhost:9092",
                "spring.kafka.listener.concurrency=4",
                "spring.threads.virtual.enabled=true",
            )
            .run { context ->
                // 1. YAML bound cleanly into KafkaProperties
                val kafkaProperties = context.getBean(KafkaProperties::class.java)
                assertThat(kafkaProperties.listener.concurrency).isEqualTo(4)

                // 2. Live factory silently reverted to concurrency=1 and lost Virtual Threads (verified via public API)
                assertThatThrownBy {
                    BootTruthAssertions.verify(context)
                        .assertKafkaListenerConfigApplied(expectedConcurrency = 4, expectVirtualThreads = true)
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("concurrency=4")
                    .hasMessageContaining("concurrency=1")

                // 3. LIVE-KAFKA-001 catches both concurrency and Virtual Threads mismatches without reflection
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-KAFKA-001")
                    .hasMessageContaining("spring.kafka.listener.concurrency")
                    .hasMessageContaining("spring.threads.virtual.enabled")

                // 4. BootTruth flags BT-KAFKA-001 because KafkaAnnotationDrivenConfiguration#kafkaListenerContainerFactory backed off
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-KAFKA-001")
                    .hasMessageContaining("spring.kafka.listener.concurrency")
            }
    }

    @Test
    fun `injecting ConcurrentKafkaListenerContainerFactoryConfigurer restores YAML concurrency and Virtual Threads`() {
        runner
            .withUserConfiguration(ProperlyConfiguredKafkaFactoryConfig::class.java)
            .withPropertyValues(
                "spring.kafka.bootstrap-servers=localhost:9092",
                "spring.kafka.listener.concurrency=4",
                "spring.threads.virtual.enabled=true",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .ignoringRules("BT-KAFKA-001")
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertKafkaListenerConfigApplied(expectedConcurrency = 4, expectVirtualThreads = true)
            }
    }

    @Test
    fun `rejects platform SimpleAsyncTaskExecutor when expectVirtualThreads is true`() {
        runner
            .withUserConfiguration(PlatformSimpleAsyncKafkaFactoryConfig::class.java)
            .withPropertyValues(
                "spring.kafka.bootstrap-servers=localhost:9092",
                "spring.kafka.listener.concurrency=4",
                "spring.threads.virtual.enabled=true",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context)
                        .assertKafkaListenerConfigApplied(expectedConcurrency = 4, expectVirtualThreads = true)
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("virtual-thread TaskExecutor")
                    .hasMessageContaining("platform threads")
            }
    }
}
