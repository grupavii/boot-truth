package eu.grupavii.boottruth.junit

import io.github.resilience4j.bulkhead.BulkheadRegistry
import io.github.resilience4j.bulkhead.ThreadPoolBulkheadRegistry
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import io.github.resilience4j.common.circuitbreaker.configuration.CircuitBreakerConfigCustomizer
import io.github.resilience4j.ratelimiter.RateLimiterRegistry
import io.github.resilience4j.retry.RetryRegistry
import io.github.resilience4j.springboot.bulkhead.autoconfigure.BulkheadAutoConfiguration
import io.github.resilience4j.springboot.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration
import io.github.resilience4j.springboot.ratelimiter.autoconfigure.RateLimiterAutoConfiguration
import io.github.resilience4j.springboot.retry.autoconfigure.RetryAutoConfiguration
import io.github.resilience4j.springboot.timelimiter.autoconfigure.TimeLimiterAutoConfiguration
import io.github.resilience4j.timelimiter.TimeLimiterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Duration

/**
 * Real Spring Boot 4.2 + `resilience4j-spring-boot4` executable trap proofs
 * (`BT-R4J-001`..`BT-R4J-005`, `LIVE-R4J-001`):
 * 1. Missing `resilience4j-spring-boot4` (e.g., keeping raw resilience4j or `resilience4j-spring-boot3`
 *    on Spring Boot 4) leaves all `resilience4j.*` YAML settings silently orphaned (`ABSENT_FROM_REPORT`).
 * 2. Defining a custom `@Bean CircuitBreakerRegistry` causes `CircuitBreakerAutoConfiguration#circuitBreakerRegistry`
 *    to back off — silently reverting `failure-rate-threshold`, `sliding-window-size`, and `minimum-number-of-calls`
 *    to defaults (50% / 100 / 100) even when sibling `RetryAutoConfiguration` still matches.
 * 3. Custom `@Bean RetryRegistry`, `RateLimiterRegistry`, `BulkheadRegistry`, and `TimeLimiterRegistry`
 *    back-offs are each caught cleanly.
 * 4. Recommended `*ConfigCustomizer` beans + auto-configured registries across all 5 primitives pass cleanly.
 */
class Resilience4jTrapTest {

    private val resilience4jRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                CircuitBreakerAutoConfiguration::class.java,
                RetryAutoConfiguration::class.java,
                RateLimiterAutoConfiguration::class.java,
                BulkheadAutoConfiguration::class.java,
                TimeLimiterAutoConfiguration::class.java,
            ),
        )

    @Configuration(proxyBeanMethods = false)
    class CustomCircuitBreakerRegistryConfig {
        @Bean
        fun customCircuitBreakerRegistry(): CircuitBreakerRegistry =
            CircuitBreakerRegistry.ofDefaults().apply {
                // Instance exists, but with default 50% / 100 / 100 instead of YAML values!
                circuitBreaker("payments")
            }
    }

    @Configuration(proxyBeanMethods = false)
    class CustomOtherRegistriesConfig {
        @Bean
        fun customRetryRegistry(): RetryRegistry = RetryRegistry.ofDefaults()

        @Bean
        fun customRateLimiterRegistry(): RateLimiterRegistry = RateLimiterRegistry.ofDefaults()

        @Bean
        fun customBulkheadRegistry(): BulkheadRegistry = BulkheadRegistry.ofDefaults()

        @Bean
        fun customThreadPoolBulkheadRegistry(): ThreadPoolBulkheadRegistry = ThreadPoolBulkheadRegistry.ofDefaults()

        @Bean
        fun customTimeLimiterRegistry(): TimeLimiterRegistry = TimeLimiterRegistry.ofDefaults()
    }

    @Configuration(proxyBeanMethods = false)
    class RecommendedCustomizerConfig {
        @Bean
        fun paymentsCircuitBreakerCustomizer(): CircuitBreakerConfigCustomizer =
            CircuitBreakerConfigCustomizer.of("payments") { builder ->
                builder.waitDurationInOpenState(Duration.ofSeconds(15))
            }
    }

    @Test
    fun `BT-R4J-001 through BT-R4J-005 and LIVE-R4J-001 catch missing resilience4j-spring-boot4 auto-configurations`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "resilience4j.circuitbreaker.instances.payments.failure-rate-threshold=25",
                "resilience4j.retry.instances.payments.max-attempts=5",
                "resilience4j.ratelimiter.instances.payments.limit-for-period=10",
                "resilience4j.bulkhead.instances.payments.max-concurrent-calls=5",
                "resilience4j.thread-pool-bulkhead.instances.payments.core-thread-pool-size=2",
                "resilience4j.thread-pool-bulkhead.instances.payments.max-thread-pool-size=4",
                "resilience4j.timelimiter.instances.payments.timeout-duration=500ms",
            )
            .run { context ->
                assertThat(context.getBeansOfType(CircuitBreakerRegistry::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-R4J-001")
                    .hasMessageContaining("BT-R4J-002")
                    .hasMessageContaining("BT-R4J-003")
                    .hasMessageContaining("BT-R4J-004")
                    .hasMessageContaining("BT-R4J-005")
                    .hasMessageContaining("BT-R4J-006")
                    .hasMessageContaining("ABSENT_FROM_REPORT")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-R4J-001")
            }
    }

    @Test
    fun `BT-R4J-001 and LIVE-R4J-001 catch custom CircuitBreakerRegistry back-off even when sibling RetryRegistry matches`() {
        resilience4jRunner
            .withUserConfiguration(CustomCircuitBreakerRegistryConfig::class.java)
            .withPropertyValues(
                "resilience4j.circuitbreaker.instances.payments.failure-rate-threshold=25",
                "resilience4j.circuitbreaker.instances.payments.sliding-window-size=20",
                "resilience4j.circuitbreaker.instances.payments.minimum-number-of-calls=5",
                "resilience4j.retry.instances.payments.max-attempts=5",
            )
            .run { context ->
                val cb = context.getBean(CircuitBreakerRegistry::class.java).circuitBreaker("payments")
                // Proof of the silent trap: YAML 25% / 20 / 5 reverted to defaults 50% / 100 / 100!
                assertThat(cb.circuitBreakerConfig.failureRateThreshold).isEqualTo(50.0f)
                assertThat(cb.circuitBreakerConfig.slidingWindowSize).isEqualTo(100)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-R4J-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customCircuitBreakerRegistry")
                    .hasMessageNotContaining("BT-R4J-002")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-R4J-001")
                    .hasMessageContaining("failure-rate-threshold")
                    .hasMessageContaining("sliding-window-size")
                    .hasMessageContaining("minimum-number-of-calls")
            }
    }

    @Test
    fun `BT-R4J-002 through BT-R4J-005 and LIVE-R4J-001 catch custom Retry, RateLimiter, Bulkhead, and TimeLimiter registries`() {
        resilience4jRunner
            .withUserConfiguration(CustomOtherRegistriesConfig::class.java)
            .withPropertyValues(
                "resilience4j.retry.instances.payments.max-attempts=5",
                "resilience4j.ratelimiter.instances.payments.limit-for-period=10",
                "resilience4j.bulkhead.instances.payments.max-concurrent-calls=5",
                "resilience4j.thread-pool-bulkhead.instances.payments.core-thread-pool-size=2",
                "resilience4j.thread-pool-bulkhead.instances.payments.max-thread-pool-size=4",
                "resilience4j.timelimiter.instances.payments.timeout-duration=500ms",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-R4J-002")
                    .hasMessageContaining("BT-R4J-003")
                    .hasMessageContaining("BT-R4J-004")
                    .hasMessageContaining("BT-R4J-005")
                    .hasMessageContaining("BT-R4J-006")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-R4J-001")
                    .hasMessageContaining("resilience4j.retry.instances.payments")
                    .hasMessageContaining("resilience4j.ratelimiter.instances.payments")
                    .hasMessageContaining("resilience4j.bulkhead.instances.payments")
                    .hasMessageContaining("resilience4j.thread-pool-bulkhead.instances.payments")
                    .hasMessageContaining("resilience4j.timelimiter.instances.payments")
            }
    }

    @Test
    fun `passes cleanly across all 5 Resilience4j primitives with auto-configured registries and ConfigCustomizer`() {
        resilience4jRunner
            .withUserConfiguration(RecommendedCustomizerConfig::class.java)
            .withPropertyValues(
                "resilience4j.circuitbreaker.instances.payments.failure-rate-threshold=25",
                "resilience4j.circuitbreaker.instances.payments.sliding-window-size=20",
                "resilience4j.circuitbreaker.instances.payments.minimum-number-of-calls=5",
                "resilience4j.retry.instances.payments.max-attempts=5",
                "resilience4j.ratelimiter.instances.payments.limit-for-period=10",
                "resilience4j.bulkhead.instances.payments.max-concurrent-calls=5",
                "resilience4j.thread-pool-bulkhead.instances.payments.core-thread-pool-size=2",
                "resilience4j.thread-pool-bulkhead.instances.payments.max-thread-pool-size=4",
                "resilience4j.timelimiter.instances.payments.timeout-duration=500ms",
            )
            .run { context ->
                val cb = context.getBean(CircuitBreakerRegistry::class.java).find("payments").orElseThrow()
                assertThat(cb.circuitBreakerConfig.failureRateThreshold).isEqualTo(25.0f)
                assertThat(cb.circuitBreakerConfig.slidingWindowSize).isEqualTo(20)
                assertThat(cb.circuitBreakerConfig.minimumNumberOfCalls).isEqualTo(5)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("CircuitBreakerAutoConfiguration#circuitBreakerRegistry")
                    .assertAutoConfigMatched("RetryAutoConfiguration#retryRegistry")
                    .assertAutoConfigMatched("RateLimiterAutoConfiguration#rateLimiterRegistry")
                    .assertAutoConfigMatched("BulkheadAutoConfiguration#bulkheadRegistry")
                    .assertAutoConfigMatched("BulkheadAutoConfiguration#threadPoolBulkheadRegistry")
                    .assertAutoConfigMatched("TimeLimiterAutoConfiguration#timeLimiterRegistry")
            }
    }
}
