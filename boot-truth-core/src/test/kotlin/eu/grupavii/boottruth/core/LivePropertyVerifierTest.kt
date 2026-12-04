package eu.grupavii.boottruth.core

import com.zaxxer.hikari.HikariDataSource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.context.support.GenericApplicationContext
import org.springframework.core.env.MapPropertySource
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

class LivePropertyVerifierTest {

    @Test
    fun `emits zero violations when no watched properties are configured`() {
        GenericApplicationContext().use { context ->
            context.beanFactory.registerSingleton("dataSource", HikariDataSource())
            context.beanFactory.registerSingleton("cacheManager", ConcurrentMapCacheManager())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)

            assertThat(report.hasViolations).isFalse()
            assertThat(report.evaluatedChecks).isEqualTo(BuiltInLiveChecks.defaults().size)
        }
    }

    @Test
    fun `LIVE-JDBC-001 detects live HikariDataSource pool and timeout mismatches including Duration syntax`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.datasource.hikari.maximum-pool-size" to "25",
                        "spring.datasource.hikari.connection-timeout" to "5s",
                    ),
                ),
            )
            context.beanFactory.registerSingleton(
                "customDataSource",
                HikariDataSource().apply {
                    maximumPoolSize = 10
                    connectionTimeout = 30_000L
                },
            )
            context.refresh()

            val report = LivePropertyVerifier().verify(context)

            assertThat(report.violations).hasSize(2)
            assertThat(report.violations.map { it.checkId }).containsOnly("LIVE-JDBC-001")
            assertThat(report.violations.map { it.propertyKey }).containsExactlyInAnyOrder(
                "spring.datasource.hikari.maximum-pool-size",
                "spring.datasource.hikari.connection-timeout",
            )
            assertThat(report.formatReport()).contains("25").contains("10").contains("5000ms")
        }
    }

    @Test
    fun `LIVE-CACHE-001 catches silent fallback to ConcurrentMapCacheManager when caffeine props configured`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.cache.caffeine.spec" to "maximumSize=500"),
                ),
            )
            context.beanFactory.registerSingleton("cacheManager", ConcurrentMapCacheManager())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)

            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-CACHE-001")
            assertThat(report.violations.single().actualValue).contains("ConcurrentMapCacheManager")
        }
    }

    @Test
    fun `LIVE-VTHREADS-001 catches ThreadPoolTaskExecutor when virtual threads enabled`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.threads.virtual.enabled" to "true"),
                ),
            )
            context.beanFactory.registerSingleton("applicationTaskExecutor", ThreadPoolTaskExecutor())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)

            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-VTHREADS-001")
            assertThat(report.violations.single().actualValue).contains("ThreadPoolTaskExecutor")
        }
    }

    @Test
    fun `LIVE-TASK-001 catches ignored task execution pool sizing when SimpleAsyncTaskExecutor is active`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.threads.virtual.enabled" to "true",
                        "spring.task.execution.pool.max-size" to "40",
                    ),
                ),
            )
            context.beanFactory.registerSingleton("applicationTaskExecutor", SimpleAsyncTaskExecutor())
            context.refresh()

            val report = LivePropertyVerifier().verify(context)

            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-TASK-001")
            assertThat(report.violations.single().propertyKey).isEqualTo("spring.task.execution.pool.max-size")
        }
    }

    @Test
    fun `respects disabledCheckIds allowlist and custom LivePropertyCheck implementations`() {
        GenericApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.cache.caffeine.spec" to "maximumSize=500"),
                ),
            )
            context.beanFactory.registerSingleton("cacheManager", ConcurrentMapCacheManager())
            context.refresh()

            val customCheck = object : LivePropertyCheck {
                override val id: String = "CUSTOM-LIVE-001"
                override fun verify(context: org.springframework.context.ConfigurableApplicationContext) = listOf(
                    LiveVerificationViolation(
                        checkId = id,
                        propertyKey = "app.custom.limit",
                        expectedValue = "100",
                        actualValue = "10",
                        beanName = "customService",
                        description = "Custom bean did not apply app.custom.limit",
                        remediation = "Bind CustomProperties onto customService.",
                    ),
                )
            }

            val verifier = LivePropertyVerifier(
                checks = BuiltInLiveChecks.defaults() + customCheck,
                disabledCheckIds = setOf("LIVE-CACHE-001"),
            )
            val report = verifier.verify(context)

            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("CUSTOM-LIVE-001")
        }
    }
}
