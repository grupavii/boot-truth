package eu.grupavii.boottruth.junit

import liquibase.Liquibase
import liquibase.integration.spring.Customizer
import liquibase.integration.spring.SpringLiquibase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.ConnectionCallback
import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicBoolean
import javax.sql.DataSource

/**
 * Trap proof:
 * In Spring Boot 4, Liquibase auto-configuration moved to modular `spring-boot-starter-liquibase`
 * (`org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration$LiquibaseConfiguration`).
 *
 * `BT-LIQUIBASE-001` catches:
 * - Missing `spring-boot-starter-liquibase` when raw `org.liquibase:liquibase-core` is kept across a Boot 3 -> 4 upgrade
 * - A custom `@Bean SpringLiquibase` causing `LiquibaseAutoConfiguration$LiquibaseConfiguration` to back off and silently kill all `spring.liquibase.*` settings
 * - Missing JDBC `DataSource` / `spring.liquibase.url` (common in R2DBC-only services expecting Liquibase migrations to run)
 * - Classpath back-offs when `liquibase.integration.spring.SpringLiquibase` or `org.springframework.jdbc.core.ConnectionCallback` is absent
 * - Explicit exclusion of `LiquibaseAutoConfiguration`
 */
class LiquibaseTrapTest {

    private val liquibaseWithDataSourceRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DataSourceAutoConfiguration::class.java,
                LiquibaseAutoConfiguration::class.java,
            ),
        )

    private val dataSourceOnlyRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration::class.java))

    private val liquibaseWithoutDataSourceRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(LiquibaseAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    class CustomSpringLiquibaseBeanConfig {
        @Bean
        fun customLiquibase(dataSource: DataSource): SpringLiquibase =
            SpringLiquibase().apply {
                this.dataSource = dataSource
                this.changeLog = "classpath:db/liquibase-test/db.changelog-empty.xml"
            }
    }

    @Configuration(proxyBeanMethods = false)
    class NonDefaultCandidateSpringLiquibaseBeanConfig {
        @Bean(defaultCandidate = false)
        fun auxiliaryLiquibase(dataSource: DataSource): SpringLiquibase =
            SpringLiquibase().apply {
                this.dataSource = dataSource
                this.changeLog = "classpath:db/liquibase-test/db.changelog-empty.xml"
                this.setShouldRun(false)
            }
    }

    @Configuration(proxyBeanMethods = false)
    class LiquibaseCustomizerConfig {
        @Bean
        fun customizerInvokedFlag(): AtomicBoolean = AtomicBoolean(false)

        @Bean
        fun customLiquibaseCustomizer(customizerInvokedFlag: AtomicBoolean): Customizer<Liquibase> =
            Customizer { liquibase ->
                liquibase.setChangeLogParameter("bootTruthMarker", "applied")
                customizerInvokedFlag.set(true)
            }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(
        classes = [DataSourceAutoConfiguration::class, LiquibaseAutoConfiguration::class],
        exclude = [LiquibaseAutoConfiguration::class],
    )
    class ExcludeLiquibaseConfig

    @Test
    fun `BT-LIQUIBASE-001 catches missing spring-boot-starter-liquibase when raw liquibase-core is present without LiquibaseAutoConfiguration`() {
        dataSourceOnlyRunner
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:liquibase_missing_starter;DB_CLOSE_DELAY=-1",
                "spring.liquibase.change-log=classpath:db/liquibase-test/db.changelog-proof.xml",
                "spring.liquibase.database-change-log-table=custom_liquibase_log",
                "spring.liquibase.contexts=prod",
            )
            .run { context ->
                // Proof of the silent Boot 4 modular starter trap: app boots with H2 DataSource,
                // zero SpringLiquibase beans, and migrations never execute while spring.liquibase.* stays silent.
                assertThat(context.getBeansOfType(SpringLiquibase::class.java)).isEmpty()
                assertThat(tableExists(context.getBean(DataSource::class.java), "BT_LIQUIBASE_PROOF")).isFalse()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-LIQUIBASE-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring.liquibase.change-log")
                    .hasMessageContaining("spring-boot-starter-liquibase")
            }
    }

    @Test
    fun `BT-LIQUIBASE-001 catches a custom SpringLiquibase bean silently killing all spring liquibase settings`() {
        liquibaseWithDataSourceRunner
            .withUserConfiguration(CustomSpringLiquibaseBeanConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:liquibase_custom_bean;DB_CLOSE_DELAY=-1",
                "spring.liquibase.change-log=classpath:db/liquibase-test/db.changelog-proof.xml",
                "spring.liquibase.database-change-log-table=custom_liquibase_log",
                "spring.liquibase.contexts=prod",
            )
            .run { context ->
                val liquibase = context.getBean(SpringLiquibase::class.java)
                // Proof of the silent trap: custom SpringLiquibase dropped all spring.liquibase.* settings
                // (change-log, database-change-log-table, contexts) and never applied db.changelog-proof.xml!
                assertThat(liquibase.changeLog).isEqualTo("classpath:db/liquibase-test/db.changelog-empty.xml")
                assertThat(liquibase.databaseChangeLogTable).isNull()
                assertThat(liquibase.contexts).isNull()
                assertThat(tableExists(context.getBean(DataSource::class.java), "BT_LIQUIBASE_PROOF")).isFalse()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-LIQUIBASE-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customLiquibase")
                    .hasMessageContaining("spring.liquibase.database-change-log-table")
            }
    }

    @Test
    fun `BT-LIQUIBASE-001 catches LiquibaseDataSourceCondition back-off when no JDBC DataSource or spring liquibase url exists`() {
        liquibaseWithoutDataSourceRunner
            .withPropertyValues(
                "spring.liquibase.change-log=classpath:db/liquibase-test/db.changelog-proof.xml",
                "spring.liquibase.contexts=prod",
            )
            .run { context ->
                // Common in R2DBC-only services: Liquibase starter is on the classpath, but without a JDBC DataSource
                // or spring.liquibase.url, LiquibaseAutoConfiguration silently backs off and migrations never run.
                assertThat(context.getBeansOfType(SpringLiquibase::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-LIQUIBASE-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("LiquibaseAutoConfiguration")
                    .hasMessageContaining("LiquibaseDataSourceCondition")
            }
    }

    @Test
    fun `passes cleanly when spring liquibase url is configured without a JDBC DataSource bean`() {
        val url = "jdbc:h2:mem:liquibase_r2dbc_url_only;DB_CLOSE_DELAY=-1"
        liquibaseWithoutDataSourceRunner
            .withPropertyValues(
                "spring.liquibase.url=$url",
                "spring.liquibase.user=sa",
                "spring.liquibase.change-log=classpath:db/liquibase-test/db.changelog-proof.xml",
                "spring.liquibase.database-change-log-table=r2dbc_liquibase_log",
                "spring.liquibase.contexts=prod",
            )
            .run { context ->
                val liquibase = context.getBean(SpringLiquibase::class.java)
                assertThat(liquibase.changeLog).isEqualTo("classpath:db/liquibase-test/db.changelog-proof.xml")
                assertThat(liquibase.databaseChangeLogTable).isEqualTo("r2dbc_liquibase_log")
                assertThat(liquibase.contexts).isEqualTo("prod")
                assertThat(tableExists(url, "BT_LIQUIBASE_PROOF")).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("LiquibaseAutoConfiguration\$LiquibaseConfiguration")
            }
    }

    @Test
    fun `BT-LIQUIBASE-001 reports BACKED_OFF with exact reason when SpringLiquibase or ConnectionCallback classes are missing from classpath`() {
        liquibaseWithDataSourceRunner
            .withClassLoader(FilteredClassLoader(SpringLiquibase::class.java))
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:liquibase_missing_liquibase_class;DB_CLOSE_DELAY=-1",
                "spring.liquibase.change-log=classpath:db/liquibase-test/db.changelog-proof.xml",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-LIQUIBASE-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("liquibase.integration.spring.SpringLiquibase")
            }

        liquibaseWithDataSourceRunner
            .withClassLoader(FilteredClassLoader(ConnectionCallback::class.java))
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:liquibase_missing_jdbc_class;DB_CLOSE_DELAY=-1",
                "spring.liquibase.change-log=classpath:db/liquibase-test/db.changelog-proof.xml",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-LIQUIBASE-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("ConnectionCallback")
            }
    }

    @Test
    fun `BT-LIQUIBASE-001 reports EXCLUDED when LiquibaseAutoConfiguration is explicitly excluded`() {
        ApplicationContextRunner()
            .withUserConfiguration(ExcludeLiquibaseConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:liquibase_excluded;DB_CLOSE_DELAY=-1",
                "spring.liquibase.change-log=classpath:db/liquibase-test/db.changelog-proof.xml",
            )
            .run { context ->
                assertThat(context.getBeansOfType(SpringLiquibase::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-LIQUIBASE-001")
                    .hasMessageContaining("EXCLUDED")
                    .hasMessageContaining("LiquibaseAutoConfiguration")
            }
    }

    @Test
    fun `passes cleanly when LiquibaseAutoConfiguration is active and customized via Customizer bean`() {
        liquibaseWithDataSourceRunner
            .withUserConfiguration(LiquibaseCustomizerConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:liquibase_healthy_customizer;DB_CLOSE_DELAY=-1",
                "spring.liquibase.change-log=classpath:db/liquibase-test/db.changelog-proof.xml",
                "spring.liquibase.database-change-log-table=custom_liquibase_log",
                "spring.liquibase.contexts=prod",
            )
            .run { context ->
                val liquibase = context.getBean(SpringLiquibase::class.java)
                val customizerInvoked = context.getBean("customizerInvokedFlag", AtomicBoolean::class.java)
                assertThat(liquibase.databaseChangeLogTable).isEqualTo("custom_liquibase_log")
                assertThat(liquibase.contexts).isEqualTo("prod")
                assertThat(customizerInvoked.get()).isTrue()
                assertThat(tableExists(context.getBean(DataSource::class.java), "BT_LIQUIBASE_PROOF")).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("LiquibaseAutoConfiguration\$LiquibaseConfiguration")
            }
    }

    @Test
    fun `passes cleanly when auxiliary SpringLiquibase bean is marked defaultCandidate=false`() {
        liquibaseWithDataSourceRunner
            .withUserConfiguration(NonDefaultCandidateSpringLiquibaseBeanConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:liquibase_non_default_candidate;DB_CLOSE_DELAY=-1",
                "spring.liquibase.change-log=classpath:db/liquibase-test/db.changelog-proof.xml",
                "spring.liquibase.database-change-log-table=custom_liquibase_log",
                "spring.liquibase.contexts=prod",
            )
            .run { context ->
                val primary = context.getBean(SpringLiquibase::class.java)
                assertThat(primary.changeLog).isEqualTo("classpath:db/liquibase-test/db.changelog-proof.xml")
                assertThat(primary.databaseChangeLogTable).isEqualTo("custom_liquibase_log")
                assertThat(primary.contexts).isEqualTo("prod")
                assertThat(tableExists(context.getBean(DataSource::class.java), "BT_LIQUIBASE_PROOF")).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("LiquibaseAutoConfiguration\$LiquibaseConfiguration")
            }
    }

    @Test
    fun `emits zero false positives without spring liquibase properties or when spring liquibase enabled=false`() {
        liquibaseWithDataSourceRunner
            .withUserConfiguration(CustomSpringLiquibaseBeanConfig::class.java)
            .withPropertyValues("spring.datasource.url=jdbc:h2:mem:liquibase_no_props;DB_CLOSE_DELAY=-1")
            .run { context ->
                BootTruthAssertions.verify(context).assertNoOrphanedProperties()
            }

        liquibaseWithDataSourceRunner
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:liquibase_disabled;DB_CLOSE_DELAY=-1",
                "spring.liquibase.change-log=classpath:db/liquibase-test/db.changelog-proof.xml",
                "spring.liquibase.enabled=false",
            )
            .run { context ->
                assertThat(context.getBeansOfType(SpringLiquibase::class.java)).isEmpty()
                BootTruthAssertions.verify(context).assertNoOrphanedProperties()
            }
    }

    private fun tableExists(dataSource: DataSource, tableName: String): Boolean =
        dataSource.connection.use { connection ->
            connection.metaData.getTables(null, null, tableName, arrayOf("TABLE")).use { rs ->
                rs.next()
            }
        }

    private fun tableExists(jdbcUrl: String, tableName: String): Boolean =
        DriverManager.getConnection(jdbcUrl, "sa", "").use { connection ->
            connection.metaData.getTables(null, null, tableName, arrayOf("TABLE")).use { rs ->
                rs.next()
            }
        }
}
