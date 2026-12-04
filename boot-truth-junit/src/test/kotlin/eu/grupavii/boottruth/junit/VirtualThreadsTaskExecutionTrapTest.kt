package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.core.task.TaskExecutor
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

/**
 * Trap proof (Spring Boot 4.0 / Java 21):
 * 1. Defining a custom platform `Executor` bean causes `applicationTaskExecutorVirtualThreads`
 *    to back off even when `spring.threads.virtual.enabled=true` is configured (`BT-VTHREADS-001` + `LIVE-VTHREADS-001`).
 * 2. Flipping `spring.threads.virtual.enabled=true` while leaving legacy `spring.task.execution.pool.*`
 *    settings in `application.yml` silently ignores all pool bounds (`BT-TASK-001` + `LIVE-TASK-001`),
 *    reverting concurrency to unbounded unless `spring.task.execution.simple.concurrency-limit` is set.
 */
class VirtualThreadsTaskExecutionTrapTest {

    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    class CustomPlatformExecutorConfig {
        @Bean
        fun customExecutor(): TaskExecutor = ThreadPoolTaskExecutor()
    }

    @Configuration(proxyBeanMethods = false)
    class NonDefaultAuxiliaryExecutorConfig {
        @Bean(defaultCandidate = false)
        fun reportingExecutor(): TaskExecutor = ThreadPoolTaskExecutor()
    }

    @Test
    fun `BT-VTHREADS-001 and LIVE-VTHREADS-001 catch custom Executor silently overriding Virtual Threads`() {
        runner
            .withUserConfiguration(CustomPlatformExecutorConfig::class.java)
            .withPropertyValues("spring.threads.virtual.enabled=true")
            .run { context ->
                assertThat(context.getBean(TaskExecutor::class.java))
                    .isInstanceOf(ThreadPoolTaskExecutor::class.java)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-VTHREADS-001")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-VTHREADS-001")
                    .hasMessageContaining("ThreadPoolTaskExecutor")
            }
    }

    @Test
    fun `BT-TASK-001 and LIVE-TASK-001 catch spring task execution pool settings silently ignored under Virtual Threads`() {
        runner
            .withPropertyValues(
                "spring.threads.virtual.enabled=true",
                "spring.task.execution.pool.core-size=8",
                "spring.task.execution.pool.max-size=32",
            )
            .run { context ->
                val executor = context.getBean("applicationTaskExecutor", TaskExecutor::class.java)
                assertThat(executor).isInstanceOf(SimpleAsyncTaskExecutor::class.java)
                assertThat((executor as SimpleAsyncTaskExecutor).concurrencyLimit)
                    .isEqualTo(SimpleAsyncTaskExecutor.UNBOUNDED_CONCURRENCY)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-TASK-001")
                    .hasMessageContaining("spring.task.execution.pool.max-size")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-TASK-001")
                    .hasMessageContaining("SimpleAsyncTaskExecutor")
            }
    }

    @Test
    fun `passes cleanly when Virtual Threads uses simple concurrency-limit and auxiliary executor is defaultCandidate=false`() {
        runner
            .withUserConfiguration(NonDefaultAuxiliaryExecutorConfig::class.java)
            .withPropertyValues(
                "spring.threads.virtual.enabled=true",
                "spring.task.execution.simple.concurrency-limit=64",
            )
            .run { context ->
                val executor = context.getBean("applicationTaskExecutor", SimpleAsyncTaskExecutor::class.java)
                assertThat(executor.concurrencyLimit).isEqualTo(64)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("TaskExecutorConfigurations\$TaskExecutorConfiguration#applicationTaskExecutorVirtualThreads")
            }
    }

    @Test
    fun `passes cleanly when platform pool properties are applied and virtual threads are explicitly disabled`() {
        runner
            .withPropertyValues(
                "spring.threads.virtual.enabled=false",
                "spring.task.execution.pool.core-size=8",
                "spring.task.execution.pool.max-size=32",
            )
            .run { context ->
                val executor = context.getBean("applicationTaskExecutor", ThreadPoolTaskExecutor::class.java)
                assertThat(executor.corePoolSize).isEqualTo(8)
                assertThat(executor.maxPoolSize).isEqualTo(32)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("TaskExecutorConfigurations\$TaskExecutorConfiguration#applicationTaskExecutor")
            }
    }
}
