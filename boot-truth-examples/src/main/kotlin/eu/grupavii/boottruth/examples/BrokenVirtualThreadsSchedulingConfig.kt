package eu.grupavii.boottruth.examples

import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled

/**
 * Activated under `--spring.profiles.active=broken-vthreads` alongside
 * `application-broken-vthreads.yml` (`spring.threads.virtual.enabled=true`) to demonstrate
 * two silent Spring Boot 4 Virtual Threads traps at once:
 *
 * 1. `BT-TASK-001` + `LIVE-TASK-001`: enabling Virtual Threads switches `@Async` to
 *    `SimpleAsyncTaskExecutor`, silently orphaning `spring.task.execution.pool.*` with
 *    unbounded concurrency.
 * 2. `LIVE-SCHED-002` (`spring-framework#31900`): `SimpleAsyncTaskScheduler` serializes
 *    multiple `@Scheduled(fixedDelay = ...)` jobs inline on a single scheduler thread
 *    (de-facto concurrency = 1).
 */
@Configuration
@Profile("broken-vthreads")
@EnableScheduling
class BrokenVirtualThreadsSchedulingConfig {

    @Scheduled(fixedDelay = 60_000L, initialDelay = 60_000L)
    fun reconcilePayments() {
        // Intentional no-op showcase job
    }

    @Scheduled(fixedDelay = 60_000L, initialDelay = 60_000L)
    fun refreshExchangeRates() {
        // Intentional no-op showcase job
    }
}
