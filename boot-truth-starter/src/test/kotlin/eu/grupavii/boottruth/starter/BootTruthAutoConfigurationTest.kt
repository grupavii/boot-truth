package eu.grupavii.boottruth.starter

import com.zaxxer.hikari.HikariDataSource
import eu.grupavii.boottruth.core.LivePropertyCheck
import eu.grupavii.boottruth.core.LivePropertyVerifier
import eu.grupavii.boottruth.core.LiveVerificationViolation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration
import org.springframework.boot.jdbc.DataSourceBuilder
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import javax.sql.DataSource

class BootTruthAutoConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    class CustomDataSourceConfig {
        @Bean
        fun customDataSource(): DataSource =
            DataSourceBuilder.create()
                .type(HikariDataSource::class.java)
                .url("jdbc:h2:mem:custom")
                .build()
    }

    @Configuration(proxyBeanMethods = false)
    class CustomLiveCheckConfig {
        @Bean
        fun customLiveCheck(): LivePropertyCheck = object : LivePropertyCheck {
            override val id: String = "CUSTOM-LIVE-001"
            override fun verify(context: ConfigurableApplicationContext): List<LiveVerificationViolation> = listOf(
                LiveVerificationViolation(
                    checkId = id,
                    propertyKey = "app.feature.threads",
                    expectedValue = "16",
                    actualValue = "2",
                    beanName = "customBean",
                    description = "Custom bean did not apply configured thread count.",
                    remediation = "Wire AppProperties into customBean.",
                ),
            )
        }
    }

    @Configuration(proxyBeanMethods = false)
    class CustomPlatformExecutorConfig {
        @Bean
        fun applicationTaskExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor()
    }

    private val runner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DataSourceAutoConfiguration::class.java,
                BootTruthAutoConfiguration::class.java,
            ),
        )

    @Test
    fun `aborts startup in FAIL mode when hikari pool properties are silently orphaned`() {
        runner
            .withUserConfiguration(CustomDataSourceConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=FAIL",
                "spring.datasource.hikari.maximum-pool-size=30",
            )
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .isInstanceOf(BootTruthStartupFailureException::class.java)
                    .hasMessageContaining("BT-JDBC-001")
                    .hasMessageContaining("customDataSource")
            }
    }

    @Test
    fun `allows startup in default WARN mode while keeping guard and live verifier beans available`() {
        runner
            .withUserConfiguration(CustomDataSourceConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=WARN",
                "spring.datasource.hikari.maximum-pool-size=30",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(BootTruthAutoConfiguration::class.java)
                assertThat(context).hasSingleBean(LivePropertyVerifier::class.java)
            }
    }

    @Test
    fun `backs off completely when boot-truth enabled is false`() {
        runner
            .withUserConfiguration(CustomDataSourceConfig::class.java)
            .withPropertyValues(
                "boot-truth.enabled=false",
                "boot-truth.mode=FAIL",
                "spring.datasource.hikari.maximum-pool-size=30",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(BootTruthAutoConfiguration::class.java)
            }
    }

    @Test
    fun `live verification is opt-in and aborts startup in FAIL mode on live Hikari mismatch even when BT-JDBC-001 is disabled`() {
        // Default: live-verification.enabled=false -> disabling BT-JDBC-001 allows startup
        runner
            .withUserConfiguration(CustomDataSourceConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=FAIL",
                "boot-truth.disabled-rules=BT-JDBC-001",
                "spring.datasource.hikari.maximum-pool-size=30",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
            }

        // Opt-in: live-verification.enabled=true -> catches live maximumPoolSize=10 != 30
        runner
            .withUserConfiguration(CustomDataSourceConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=FAIL",
                "boot-truth.disabled-rules=BT-JDBC-001",
                "boot-truth.live-verification.enabled=true",
                "spring.datasource.hikari.maximum-pool-size=30",
            )
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .isInstanceOf(BootTruthStartupFailureException::class.java)
                    .hasMessageContaining("LIVE-JDBC-001")
                    .hasMessageContaining("30")
                    .hasMessageContaining("10")
                val failure = context.startupFailure as BootTruthStartupFailureException
                assertThat(failure.liveReport).isNotNull
                assertThat(failure.liveReport!!.violations).hasSize(1)
            }
    }

    @Test
    fun `live verification respects disabled-checks allowlist and WARN mode`() {
        runner
            .withUserConfiguration(CustomDataSourceConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=FAIL",
                "boot-truth.disabled-rules=BT-JDBC-001",
                "boot-truth.live-verification.enabled=true",
                "boot-truth.live-verification.disabled-checks=LIVE-JDBC-001",
                "spring.datasource.hikari.maximum-pool-size=30",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
            }

        runner
            .withUserConfiguration(CustomDataSourceConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=WARN",
                "boot-truth.disabled-rules=BT-JDBC-001",
                "boot-truth.live-verification.enabled=true",
                "spring.datasource.hikari.maximum-pool-size=30",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
            }
    }

    @Test
    fun `auto-discovers user-registered LivePropertyCheck beans when live verification is enabled`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(BootTruthAutoConfiguration::class.java))
            .withUserConfiguration(CustomLiveCheckConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=FAIL",
                "boot-truth.live-verification.enabled=true",
            )
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .isInstanceOf(BootTruthStartupFailureException::class.java)
                    .hasMessageContaining("CUSTOM-LIVE-001")
                    .hasMessageContaining("app.feature.threads")
            }
    }

    @Test
    fun `catches custom platform TaskExecutor overriding Virtual Threads at startup with live verification`() {
        ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    TaskExecutionAutoConfiguration::class.java,
                    BootTruthAutoConfiguration::class.java,
                ),
            )
            .withUserConfiguration(CustomPlatformExecutorConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=FAIL",
                "boot-truth.live-verification.enabled=true",
                "spring.threads.virtual.enabled=true",
            )
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .isInstanceOf(BootTruthStartupFailureException::class.java)
                    .hasMessageContaining("BT-VTHREADS-001")
                    .hasMessageContaining("LIVE-VTHREADS-001")
            }
    }
}
