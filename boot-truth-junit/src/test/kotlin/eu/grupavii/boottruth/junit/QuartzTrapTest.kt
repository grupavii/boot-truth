package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.quartz.Scheduler
import org.quartz.simpl.RAMJobStore
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration
import org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration
import org.springframework.boot.quartz.autoconfigure.SchedulerFactoryBeanCustomizer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.quartz.LocalDataSourceJobStore
import org.springframework.scheduling.quartz.SchedulerFactoryBean

/**
 * Executable Spring Boot 4.2 proof tests (zero Docker) for Quartz Scheduler silent traps:
 * - Missing `spring-boot-starter-quartz` (`QuartzAutoConfiguration`)
 * - Bare custom `@Bean SchedulerFactoryBean` silently dropping `scheduler-name`, `auto-startup`, and `threadCount`
 * - Silent JDBC → `RAMJobStore` fallback when `spring.quartz.job-store-type=jdbc` has no primary `DataSource`
 * - Silent `spring.quartz.jdbc.*` ignored when `spring.quartz.job-store-type=jdbc` is omitted (defaults to `MEMORY`)
 * - Healthy `memory` and `jdbc` (H2 + `LocalDataSourceJobStore` + clustering) configurations
 */
class QuartzTrapTest {

    private val memoryQuartzRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(QuartzAutoConfiguration::class.java))

    private val jdbcQuartzRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DataSourceAutoConfiguration::class.java,
                DataSourceTransactionManagerAutoConfiguration::class.java,
                QuartzAutoConfiguration::class.java,
            ),
        )
        .withPropertyValues(
            "spring.datasource.url=jdbc:h2:mem:quartz_test;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
        )

    @Configuration(proxyBeanMethods = false)
    class BareCustomSchedulerFactoryConfig {
        @Bean
        fun customSchedulerFactoryBean(): SchedulerFactoryBean = SchedulerFactoryBean().apply {
            setSchedulerName("hardcodedBareScheduler")
            isAutoStartup = true
        }
    }

    @Configuration(proxyBeanMethods = false)
    class RecommendedQuartzCustomizerConfig {
        @Bean
        fun quartzCustomizer(): SchedulerFactoryBeanCustomizer = SchedulerFactoryBeanCustomizer { factory ->
            factory.setApplicationContextSchedulerContextKey("applicationContext")
        }
    }

    @Test
    fun `emits zero false positives when spring quartz properties are not configured`() {
        memoryQuartzRunner
            .run { context ->
                assertThat(context).hasNotFailed()
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }

    @Test
    fun `BT-QUARTZ-001 and LIVE-QUARTZ-001 catch missing spring-boot-starter-quartz auto-configuration`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "spring.quartz.scheduler-name=billingScheduler",
                "spring.quartz.auto-startup=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-QUARTZ-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring-boot-starter-quartz")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-QUARTZ-001")
                    .hasMessageContaining("0 Scheduler beans")
            }
    }

    @Test
    fun `BT-QUARTZ-001 and LIVE-QUARTZ-001 catch bare custom SchedulerFactoryBean dropping name, auto-startup, clustering, and threadCount`() {
        memoryQuartzRunner
            .withUserConfiguration(BareCustomSchedulerFactoryConfig::class.java)
            .withPropertyValues(
                "spring.quartz.scheduler-name=billingScheduler",
                "spring.quartz.auto-startup=false",
                "spring.quartz.properties.org.quartz.jobStore.isClustered=true",
                "spring.quartz.properties.org.quartz.threadPool.threadCount=7",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-QUARTZ-001")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-QUARTZ-001")
                    .hasMessageContaining("spring.quartz.scheduler-name")
                    .hasMessageContaining("spring.quartz.auto-startup")
                    .hasMessageContaining("isClustered")
                    .hasMessageContaining("spring.quartz.properties.org.quartz.threadPool.threadCount")
            }
    }

    @Test
    fun `BT-QUARTZ-002 and LIVE-QUARTZ-001 catch silent fallback to RAMJobStore when job-store-type is jdbc without DataSource`() {
        memoryQuartzRunner
            .withPropertyValues(
                "spring.quartz.job-store-type=jdbc",
                "spring.quartz.auto-startup=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val scheduler = context.getBean(Scheduler::class.java)
                // Spring Boot silently starts RAMJobStore in memory without throwing!
                assertThat(scheduler.metaData.jobStoreClass).isEqualTo(RAMJobStore::class.java)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-QUARTZ-002")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-QUARTZ-001")
                    .hasMessageContaining("RAMJobStore")
            }
    }

    @Test
    fun `BT-QUARTZ-002 and LIVE-QUARTZ-001 catch spring quartz jdbc properties orphaned when job-store-type is left at default MEMORY`() {
        jdbcQuartzRunner
            .withPropertyValues(
                "spring.quartz.jdbc.initialize-schema=always",
                "spring.quartz.auto-startup=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val scheduler = context.getBean(Scheduler::class.java)
                assertThat(scheduler.metaData.jobStoreClass).isEqualTo(RAMJobStore::class.java)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-QUARTZ-002")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-QUARTZ-001")
                    .hasMessageContaining("spring.quartz.jdbc.*")
                    .hasMessageContaining("RAMJobStore")
            }
    }

    @Test
    fun `passes cleanly with auto-configured memory and H2 JDBC clustered Quartz schedulers`() {
        memoryQuartzRunner
            .withUserConfiguration(RecommendedQuartzCustomizerConfig::class.java)
            .withPropertyValues(
                "spring.quartz.job-store-type=memory",
                "spring.quartz.scheduler-name=inMemoryScheduler",
                "spring.quartz.auto-startup=false",
                "spring.quartz.properties.org.quartz.threadPool.threadCount=5",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val meta = context.getBean(Scheduler::class.java).metaData
                assertThat(meta.schedulerName).isEqualTo("inMemoryScheduler")
                assertThat(meta.threadPoolSize).isEqualTo(5)
                assertThat(meta.isJobStoreSupportsPersistence).isFalse()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("QuartzAutoConfiguration#quartzScheduler")
            }

        jdbcQuartzRunner
            .withUserConfiguration(RecommendedQuartzCustomizerConfig::class.java)
            .withPropertyValues(
                "spring.quartz.job-store-type=jdbc",
                "spring.quartz.jdbc.initialize-schema=always",
                "spring.quartz.scheduler-name=clusterScheduler",
                "spring.quartz.auto-startup=false",
                "spring.quartz.properties.org.quartz.jobStore.isClustered=true",
                "spring.quartz.properties.org.quartz.threadPool.threadCount=6",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val meta = context.getBean(Scheduler::class.java).metaData
                assertThat(meta.schedulerName).isEqualTo("clusterScheduler")
                assertThat(meta.jobStoreClass).isEqualTo(LocalDataSourceJobStore::class.java)
                assertThat(meta.isJobStoreSupportsPersistence).isTrue()
                assertThat(meta.isJobStoreClustered).isTrue()
                assertThat(meta.threadPoolSize).isEqualTo(6)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("QuartzAutoConfiguration#quartzScheduler")
            }
    }
}
