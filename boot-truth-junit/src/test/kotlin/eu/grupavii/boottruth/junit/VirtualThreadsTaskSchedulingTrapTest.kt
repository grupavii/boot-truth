package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

/**
 * Trap proof:
 * 1. Flipping `spring.threads.virtual.enabled=true` while leaving legacy `spring.task.scheduling.pool.size`
 *    configured silently switches Boot to `SimpleAsyncTaskScheduler` and ignores `pool.size`
 *    (`BT-SCHED-001` + `LIVE-SCHED-001`).
 * 2. Even when `spring.task.scheduling.simple.concurrency-limit` is configured (or left `-1` unbounded),
 *    `SimpleAsyncTaskScheduler` executes all `@Scheduled(fixedDelay = ...)` methods inline on a single
 *    scheduler thread (`fixedDelayExecutor`), capping concurrent fixed-delay execution to de-facto `1`
 *    (`LIVE-SCHED-002`, spring-framework#31900).
 */
class VirtualThreadsTaskSchedulingTrapTest {

    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    class MultipleFixedDelayJobsConfig {
        @Scheduled(fixedDelay = 60_000L, initialDelay = 3_600_000L)
        fun pollPayments() {
            // no-op for context verification
        }

        @Scheduled(fixedDelay = 60_000L, initialDelay = 3_600_000L)
        fun syncInventory() {
            // no-op for context verification
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    class FixedRateAndSingleFixedDelayJobsConfig {
        @Scheduled(fixedRate = 60_000L, initialDelay = 3_600_000L)
        fun metricsHeartbeat() {
            // no-op for context verification
        }

        @Scheduled(cron = "0 0 3 * * *")
        fun nightlyCleanup() {
            // no-op for context verification
        }

        @Scheduled(fixedDelay = 60_000L, initialDelay = 3_600_000L)
        fun singleSequentialPoller() {
            // no-op for context verification
        }
    }

    @Test
    fun `BT-SCHED-001 and LIVE-SCHED-001 catch spring task scheduling pool size silently ignored under Virtual Threads`() {
        runner
            .withUserConfiguration(FixedRateAndSingleFixedDelayJobsConfig::class.java)
            .withPropertyValues(
                "spring.threads.virtual.enabled=true",
                "spring.task.scheduling.pool.size=4",
            )
            .run { context ->
                val scheduler = context.getBean("taskScheduler", TaskScheduler::class.java)
                assertThat(scheduler).isInstanceOf(SimpleAsyncTaskScheduler::class.java)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-SCHED-001")
                    .hasMessageContaining("spring.task.scheduling.pool.size")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-SCHED-001")
                    .hasMessageContaining("SimpleAsyncTaskScheduler")
            }
    }

    @Test
    fun `LIVE-SCHED-002 catches multiple fixedDelay tasks serialized on SimpleAsyncTaskScheduler even when concurrency-limit is configured`() {
        runner
            .withUserConfiguration(MultipleFixedDelayJobsConfig::class.java)
            .withPropertyValues(
                "spring.threads.virtual.enabled=true",
                "spring.task.scheduling.simple.concurrency-limit=8",
            )
            .run { context ->
                val scheduler = context.getBean("taskScheduler", SimpleAsyncTaskScheduler::class.java)
                assertThat(scheduler.concurrencyLimit).isEqualTo(8)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-SCHED-002")
                    .hasMessageContaining("de-facto concurrency=1")
                    .hasMessageContaining("spring-framework#31900")
            }
    }

    @Test
    fun `passes cleanly on Virtual Threads when using fixedRate or cron triggers and at most one fixedDelay task`() {
        runner
            .withUserConfiguration(FixedRateAndSingleFixedDelayJobsConfig::class.java)
            .withPropertyValues(
                "spring.threads.virtual.enabled=true",
                "spring.task.scheduling.simple.concurrency-limit=8",
            )
            .run { context ->
                val scheduler = context.getBean("taskScheduler", SimpleAsyncTaskScheduler::class.java)
                assertThat(scheduler.concurrencyLimit).isEqualTo(8)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("TaskSchedulingConfigurations\$TaskSchedulerConfiguration#taskSchedulerVirtualThreads")
            }
    }

    @Test
    fun `passes cleanly on platform threads when ThreadPoolTaskScheduler applies pool size across multiple fixedDelay tasks`() {
        runner
            .withUserConfiguration(MultipleFixedDelayJobsConfig::class.java)
            .withPropertyValues(
                "spring.threads.virtual.enabled=false",
                "spring.task.scheduling.pool.size=4",
            )
            .run { context ->
                val scheduler = context.getBean("taskScheduler", ThreadPoolTaskScheduler::class.java)
                assertThat(scheduler.scheduledThreadPoolExecutor.corePoolSize).isEqualTo(4)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("TaskSchedulingConfigurations\$TaskSchedulerConfiguration#taskScheduler")
            }
    }

    @Test
    fun `passes cleanly on Virtual Threads with multiple fixedDelay tasks when concurrency-limit is explicitly pinned to 1`() {
        runner
            .withUserConfiguration(MultipleFixedDelayJobsConfig::class.java)
            .withPropertyValues(
                "spring.threads.virtual.enabled=true",
                "spring.task.scheduling.simple.concurrency-limit=1",
            )
            .run { context ->
                val scheduler = context.getBean("taskScheduler", SimpleAsyncTaskScheduler::class.java)
                assertThat(scheduler.concurrencyLimit).isEqualTo(1)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }
}
