package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.support.JdbcUtils
import javax.sql.DataSource

/**
 * Trap proof:
 * In Spring Boot 4, Flyway auto-configuration moved to modular `spring-boot-starter-flyway`
 * (`org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration$FlywayConfiguration`).
 *
 * `BT-FLYWAY-001` catches:
 * - Missing `spring-boot-starter-flyway` when raw `org.flywaydb:flyway-core` is kept across a Boot 3 -> 4 upgrade
 * - A custom `@Bean Flyway` causing `FlywayAutoConfiguration$FlywayConfiguration` to back off and silently kill all `spring.flyway.*` settings
 * - Missing JDBC `DataSource` / `spring.flyway.url` (common in R2DBC-only services expecting Flyway migrations to run)
 * - Classpath back-offs when `org.flywaydb.core.Flyway` or `org.springframework.jdbc.support.JdbcUtils` is absent
 * - Explicit exclusion of `FlywayAutoConfiguration`
 */
class FlywayTrapTest {

    private val flywayWithDataSourceRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DataSourceAutoConfiguration::class.java,
                FlywayAutoConfiguration::class.java,
            ),
        )

    private val dataSourceOnlyRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration::class.java))

    private val flywayWithoutDataSourceRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    class CustomFlywayBeanConfig {
        @Bean
        fun customFlyway(dataSource: DataSource): Flyway =
            Flyway.configure()
                .dataSource(dataSource)
                .load()
    }

    @Configuration(proxyBeanMethods = false)
    class NonDefaultCandidateFlywayBeanConfig {
        @Bean(defaultCandidate = false)
        fun auxiliaryFlyway(dataSource: DataSource): Flyway =
            Flyway.configure()
                .dataSource(dataSource)
                .load()
    }

    @Configuration(proxyBeanMethods = false)
    class FlywayCustomizerConfig {
        @Bean
        fun customFlywayCustomizer(): FlywayConfigurationCustomizer =
            FlywayConfigurationCustomizer { configuration ->
                configuration.placeholders(mapOf("bootTruthMarker" to "applied"))
            }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(
        classes = [DataSourceAutoConfiguration::class, FlywayAutoConfiguration::class],
        exclude = [FlywayAutoConfiguration::class],
    )
    class ExcludeFlywayConfig

    @Test
    fun `BT-FLYWAY-001 catches missing spring-boot-starter-flyway when raw flyway-core is present without FlywayAutoConfiguration`() {
        dataSourceOnlyRunner
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:flyway_missing_starter;DB_CLOSE_DELAY=-1",
                "spring.flyway.locations=classpath:db/flyway-test",
                "spring.flyway.table=custom_flyway_history",
                "spring.flyway.baseline-on-migrate=true",
            )
            .run { context ->
                // Proof of the silent Boot 4 modular starter trap: app boots with H2 DataSource,
                // zero Flyway beans, and migrations never execute while spring.flyway.* stays silent.
                assertThat(context.getBeansOfType(Flyway::class.java)).isEmpty()
                assertThat(tableExists(context.getBean(DataSource::class.java), "BT_FLYWAY_PROOF")).isFalse()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-FLYWAY-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring.flyway.locations")
                    .hasMessageContaining("spring-boot-starter-flyway")
            }
    }

    @Test
    fun `BT-FLYWAY-001 catches a custom Flyway bean silently killing all spring flyway settings and auto-migration`() {
        flywayWithDataSourceRunner
            .withUserConfiguration(CustomFlywayBeanConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:flyway_custom_bean;DB_CLOSE_DELAY=-1",
                "spring.flyway.locations=classpath:db/flyway-test",
                "spring.flyway.table=custom_flyway_history",
                "spring.flyway.baseline-on-migrate=true",
            )
            .run { context ->
                val flyway = context.getBean(Flyway::class.java)
                // Proof of the silent trap: custom Flyway bean dropped all spring.flyway.* settings
                // and backed off FlywayMigrationInitializer so migrations never ran!
                assertThat(flyway.configuration.table).isEqualTo("flyway_schema_history")
                assertThat(flyway.configuration.isBaselineOnMigrate).isFalse()
                assertThat(tableExists(context.getBean(DataSource::class.java), "BT_FLYWAY_PROOF")).isFalse()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-FLYWAY-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customFlyway")
                    .hasMessageContaining("spring.flyway.table")
            }
    }

    @Test
    fun `BT-FLYWAY-001 catches FlywayDataSourceCondition back-off when no JDBC DataSource or spring flyway url exists`() {
        flywayWithoutDataSourceRunner
            .withPropertyValues(
                "spring.flyway.locations=classpath:db/flyway-test",
                "spring.flyway.baseline-on-migrate=true",
            )
            .run { context ->
                // Common in R2DBC-only services: Flyway starter is on the classpath, but without a JDBC DataSource
                // or spring.flyway.url, FlywayAutoConfiguration silently backs off and migrations never run.
                assertThat(context.getBeansOfType(Flyway::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-FLYWAY-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("FlywayAutoConfiguration")
                    .hasMessageContaining("FlywayDataSourceCondition")
            }
    }

    @Test
    fun `passes cleanly when spring flyway url is configured without a JDBC DataSource bean`() {
        flywayWithoutDataSourceRunner
            .withPropertyValues(
                "spring.flyway.url=jdbc:h2:mem:flyway_r2dbc_url_only;DB_CLOSE_DELAY=-1",
                "spring.flyway.locations=classpath:db/flyway-test",
                "spring.flyway.table=r2dbc_flyway_history",
                "spring.flyway.baseline-on-migrate=true",
            )
            .run { context ->
                val flyway = context.getBean(Flyway::class.java)
                assertThat(flyway.configuration.table).isEqualTo("r2dbc_flyway_history")
                assertThat(flyway.configuration.isBaselineOnMigrate).isTrue()
                assertThat(flyway.info().applied()).hasSize(1)
                assertThat(tableExists(flyway.configuration.dataSource, "BT_FLYWAY_PROOF")).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("FlywayAutoConfiguration\$FlywayConfiguration")
            }
    }

    @Test
    fun `BT-FLYWAY-001 reports BACKED_OFF with exact reason when Flyway or JdbcUtils classes are missing from classpath`() {
        flywayWithDataSourceRunner
            .withClassLoader(FilteredClassLoader(Flyway::class.java))
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:flyway_missing_flyway_class;DB_CLOSE_DELAY=-1",
                "spring.flyway.locations=classpath:db/flyway-test",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-FLYWAY-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("org.flywaydb.core.Flyway")
            }

        flywayWithDataSourceRunner
            .withClassLoader(FilteredClassLoader(JdbcUtils::class.java))
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:flyway_missing_jdbcutils_class;DB_CLOSE_DELAY=-1",
                "spring.flyway.locations=classpath:db/flyway-test",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-FLYWAY-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("JdbcUtils")
            }
    }

    @Test
    fun `BT-FLYWAY-001 reports EXCLUDED when FlywayAutoConfiguration is explicitly excluded`() {
        ApplicationContextRunner()
            .withUserConfiguration(ExcludeFlywayConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:flyway_excluded;DB_CLOSE_DELAY=-1",
                "spring.flyway.locations=classpath:db/flyway-test",
            )
            .run { context ->
                assertThat(context.getBeansOfType(Flyway::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-FLYWAY-001")
                    .hasMessageContaining("EXCLUDED")
                    .hasMessageContaining("FlywayAutoConfiguration")
            }
    }

    @Test
    fun `passes cleanly when FlywayAutoConfiguration is active and customized via FlywayConfigurationCustomizer`() {
        flywayWithDataSourceRunner
            .withUserConfiguration(FlywayCustomizerConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:flyway_healthy_customizer;DB_CLOSE_DELAY=-1",
                "spring.flyway.locations=classpath:db/flyway-test",
                "spring.flyway.table=custom_flyway_history",
                "spring.flyway.baseline-on-migrate=true",
            )
            .run { context ->
                val flyway = context.getBean(Flyway::class.java)
                assertThat(flyway.configuration.table).isEqualTo("custom_flyway_history")
                assertThat(flyway.configuration.isBaselineOnMigrate).isTrue()
                assertThat(flyway.configuration.placeholders).containsEntry("bootTruthMarker", "applied")
                assertThat(flyway.info().applied()).hasSize(1)
                assertThat(tableExists(context.getBean(DataSource::class.java), "BT_FLYWAY_PROOF")).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("FlywayAutoConfiguration\$FlywayConfiguration")
            }
    }

    @Test
    fun `passes cleanly when auxiliary Flyway bean is marked defaultCandidate=false`() {
        flywayWithDataSourceRunner
            .withUserConfiguration(NonDefaultCandidateFlywayBeanConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:flyway_non_default_candidate;DB_CLOSE_DELAY=-1",
                "spring.flyway.locations=classpath:db/flyway-test",
                "spring.flyway.table=custom_flyway_history",
                "spring.flyway.baseline-on-migrate=true",
            )
            .run { context ->
                val primary = context.getBean(Flyway::class.java)
                assertThat(primary.configuration.table).isEqualTo("custom_flyway_history")
                assertThat(primary.configuration.isBaselineOnMigrate).isTrue()
                assertThat(tableExists(context.getBean(DataSource::class.java), "BT_FLYWAY_PROOF")).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("FlywayAutoConfiguration\$FlywayConfiguration")
            }
    }

    @Test
    fun `emits zero false positives without spring flyway properties or when spring flyway enabled=false`() {
        flywayWithDataSourceRunner
            .withUserConfiguration(CustomFlywayBeanConfig::class.java)
            .withPropertyValues("spring.datasource.url=jdbc:h2:mem:flyway_no_props;DB_CLOSE_DELAY=-1")
            .run { context ->
                BootTruthAssertions.verify(context).assertNoOrphanedProperties()
            }

        flywayWithDataSourceRunner
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:flyway_disabled;DB_CLOSE_DELAY=-1",
                "spring.flyway.locations=classpath:db/flyway-test",
                "spring.flyway.enabled=false",
            )
            .run { context ->
                assertThat(context.getBeansOfType(Flyway::class.java)).isEmpty()
                BootTruthAssertions.verify(context).assertNoOrphanedProperties()
            }
    }

    private fun tableExists(dataSource: DataSource, tableName: String): Boolean =
        dataSource.connection.use { connection ->
            connection.metaData.getTables(null, null, tableName, arrayOf("TABLE")).use { rs ->
                rs.next()
            }
        }
}
