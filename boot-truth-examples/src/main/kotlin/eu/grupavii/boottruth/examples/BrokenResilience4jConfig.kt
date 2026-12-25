package eu.grupavii.boottruth.examples

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

/**
 * Activated under `--spring.profiles.active=broken-resilience4j` to demonstrate the
 * Resilience4j registry back-off trap: defining a bare `@Bean CircuitBreakerRegistry`
 * causes `CircuitBreakerAutoConfiguration#circuitBreakerRegistry` to back off, silently
 * reverting `resilience4j.circuitbreaker.instances.payments.*` back to library defaults.
 */
@Configuration
@Profile("broken-resilience4j")
class BrokenResilience4jConfig {

    @Bean
    fun customCircuitBreakerRegistry(): CircuitBreakerRegistry =
        CircuitBreakerRegistry.ofDefaults().apply {
            // Simulates code looking up or pre-registering the 'payments' circuit breaker
            // against a bare custom registry — silently getting default 50% / 100-call thresholds.
            circuitBreaker("payments")
        }
}
