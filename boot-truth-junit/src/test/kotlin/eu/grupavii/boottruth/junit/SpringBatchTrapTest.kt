package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.batch.core.configuration.annotation.EnableBatchProcessing
import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.repository.support.ResourcelessJobRepository
import org.springframework.batch.core.step.builder.StepBuilder
import org.springframework.batch.infrastructure.repeat.RepeatStatus
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.batch.autoconfigure.BatchAutoConfiguration
import org.springframework.boot.batch.autoconfigure.BatchJobLauncherAutoConfiguration
import org.springframework.boot.batch.jdbc.autoconfigure.BatchJdbcAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.transaction.PlatformTransactionManager

/**
 * Executable Spring Boot 4.2 + Spring Batch 6.1 proof tests (zero Docker) for Spring Batch silent traps:
 * - Missing `spring-boot-starter-batch`
 * - `@EnableBatchProcessing` unexpectedly disabling Boot's `BatchAutoConfiguration` & `BatchJdbcAutoConfiguration`
 * - Keeping only `spring-boot-starter-batch` without Boot 4's modular `spring-boot-starter-batch-jdbc`
 *   when `spring.batch.jdbc.*` is configured (silently falling back to in-memory `ResourcelessJobRepository`!)
 * - Healthy resourceless (`BatchAutoConfiguration`) and H2 JDBC (`BatchJdbcAutoConfiguration`) setups
 */
class SpringBatchTrapTest {

    private val defaultBatchRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                BatchAutoConfiguration::class.java,
                BatchJobLauncherAutoConfiguration::class.java,
            ),
        )

    private val jdbcBatchRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DataSourceAutoConfiguration::class.java,
                DataSourceTransactionManagerAutoConfiguration::class.java,
                BatchJdbcAutoConfiguration::class.java,
                BatchAutoConfiguration::class.java,
                BatchJobLauncherAutoConfiguration::class.java,
            ),
        )
        .withPropertyValues(
            "spring.datasource.url=jdbc:h2:mem:batch_test;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
        )

    @Configuration(proxyBeanMethods = false)
    @EnableBatchProcessing
    class LegacyEnableBatchProcessingConfig

    @Configuration(proxyBeanMethods = false)
    class SampleBatchJobConfig {
        @Bean
        fun dailySettlement(
            jobRepository: JobRepository,
            transactionManager: PlatformTransactionManager,
        ): Job {
            val step = StepBuilder("noopStep", jobRepository)
                .tasklet({ _, _ -> RepeatStatus.FINISHED }, transactionManager)
                .build()
            return JobBuilder("dailySettlement", jobRepository)
                .start(step)
                .build()
        }
    }

    @Test
    fun `emits zero false positives when spring batch properties are not configured`() {
        defaultBatchRunner.run { context ->
            assertThat(context).hasNotFailed()
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
        }
    }

    @Test
    fun `BT-BATCH-001 and LIVE-BATCH-001 catch missing spring-boot-starter-batch`() {
        ApplicationContextRunner()
            .withPropertyValues("spring.batch.job.name=dailySettlement")
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-BATCH-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-BATCH-001")
                    .hasMessageContaining("0 JobRepository beans")
            }
    }

    @Test
    fun `BT-BATCH-001 and BT-BATCH-002 catch EnableBatchProcessing disabling Boot Batch auto-configuration`() {
        jdbcBatchRunner
            .withUserConfiguration(
                LegacyEnableBatchProcessingConfig::class.java,
                SampleBatchJobConfig::class.java,
            )
            .withPropertyValues(
                "spring.batch.jdbc.initialize-schema=always",
                "spring.batch.job.name=dailySettlement",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-BATCH-001")
                    .hasMessageContaining("BT-BATCH-002")
                    .hasMessageContaining("BACKED_OFF")
            }
    }

    @Test
    fun `BT-BATCH-002 and LIVE-BATCH-001 catch missing spring-boot-starter-batch-jdbc silently reverting to ResourcelessJobRepository`() {
        defaultBatchRunner
            .withPropertyValues(
                "spring.batch.jdbc.initialize-schema=always",
                "spring.batch.jdbc.table-prefix=CUSTOM_BATCH_",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val repo = context.getBean(JobRepository::class.java)
                assertThat(repo).isInstanceOf(ResourcelessJobRepository::class.java)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-BATCH-002")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring-boot-starter-batch-jdbc")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-BATCH-001")
                    .hasMessageContaining("ResourcelessJobRepository")
            }
    }

    @Test
    fun `passes cleanly with auto-configured default BatchAutoConfiguration and H2 BatchJdbcAutoConfiguration`() {
        defaultBatchRunner
            .withPropertyValues(
                "spring.batch.job.name=inMemoryJob",
                "spring.batch.job.enabled=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("BatchAutoConfiguration")
            }

        jdbcBatchRunner
            .withUserConfiguration(SampleBatchJobConfig::class.java)
            .withPropertyValues(
                "spring.batch.jdbc.initialize-schema=always",
                "spring.batch.job.name=dailySettlement",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val repo = context.getBean(JobRepository::class.java)
                assertThat(repo).isNotInstanceOf(ResourcelessJobRepository::class.java)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("BatchJdbcAutoConfiguration")
            }
    }
}
