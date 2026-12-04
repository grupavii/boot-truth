package eu.grupavii.boottruth.starter

import com.zaxxer.hikari.HikariDataSource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jdbc.DataSourceBuilder
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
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
    fun `allows startup in default WARN mode while keeping guard bean available`() {
        runner
            .withUserConfiguration(CustomDataSourceConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=WARN",
                "spring.datasource.hikari.maximum-pool-size=30",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(BootTruthAutoConfiguration::class.java)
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
}
