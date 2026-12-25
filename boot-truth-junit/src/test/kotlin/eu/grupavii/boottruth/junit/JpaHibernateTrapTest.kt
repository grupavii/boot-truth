package eu.grupavii.boottruth.junit

import eu.grupavii.boottruth.core.BuiltInLiveChecks
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter
import javax.sql.DataSource

/**
 * Executable Spring Boot 4.2 proof tests for JPA / Hibernate silent @Conditional traps:
 * - Missing `spring-boot-starter-data-jpa` (`HibernateJpaAutoConfiguration` absent)
 * - Custom bare `@Bean LocalContainerEntityManagerFactoryBean` dropping `spring.jpa.*` settings
 * - Explicit `spring.jpa.open-in-view=false` bypassed by manual `OpenEntityManagerInViewInterceptor`
 * - Optional `LIVE-JPA-002` warning when Servlet OSIV is left enabled by default
 */
class JpaHibernateTrapTest {

    private val jpaRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DataSourceAutoConfiguration::class.java,
                HibernateJpaAutoConfiguration::class.java,
            ),
        )

    @Configuration(proxyBeanMethods = false)
    class BareCustomEntityManagerFactoryConfig {
        @Bean
        fun entityManagerFactory(dataSource: DataSource): LocalContainerEntityManagerFactoryBean =
            LocalContainerEntityManagerFactoryBean().apply {
                this.dataSource = dataSource
                jpaVendorAdapter = HibernateJpaVendorAdapter()
                setPackagesToScan("eu.grupavii.boottruth.junit")
            }
    }

    @Configuration(proxyBeanMethods = false)
    class ManualOsivInterceptorConfig {
        @Bean
        fun manualOsivInterceptor(entityManagerFactory: EntityManagerFactory): OpenEntityManagerInViewInterceptor =
            OpenEntityManagerInViewInterceptor().apply {
                setEntityManagerFactory(entityManagerFactory)
            }
    }

    @Configuration(proxyBeanMethods = false)
    class RecommendedHibernateCustomizerConfig {
        @Bean
        fun customHibernatePropertiesCustomizer(): HibernatePropertiesCustomizer =
            HibernatePropertiesCustomizer { props ->
                props["hibernate.generate_statistics"] = false
            }
    }

    @Test
    fun `emits zero false positives when spring jpa properties are not explicitly configured`() {
        jpaRunner
            .withPropertyValues("spring.datasource.url=jdbc:h2:mem:jpa_clean;DB_CLOSE_DELAY=-1")
            .run { context ->
                assertThat(context).hasNotFailed()
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }

    @Test
    fun `BT-JPA-001 and LIVE-JPA-001 catch missing spring-boot-starter-data-jpa auto-configuration`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration::class.java))
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:jpa_missing;DB_CLOSE_DELAY=-1",
                "spring.jpa.hibernate.ddl-auto=validate",
                "spring.jpa.properties.hibernate.jdbc.batch_size=50",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JPA-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring-boot-starter-data-jpa")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-JPA-001")
                    .hasMessageContaining("0 EntityManagerFactory beans")
            }
    }

    @Test
    fun `BT-JPA-001 and LIVE-JPA-001 catch bare custom LocalContainerEntityManagerFactoryBean dropping spring jpa settings`() {
        jpaRunner
            .withUserConfiguration(BareCustomEntityManagerFactoryConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:jpa_custom_emf;DB_CLOSE_DELAY=-1",
                "spring.jpa.hibernate.ddl-auto=validate",
                "spring.jpa.show-sql=true",
                "spring.jpa.properties.hibernate.jdbc.batch_size=50",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JPA-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("entityManagerFactory")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-JPA-001")
                    .hasMessageContaining("spring.jpa.hibernate.ddl-auto")
                    .hasMessageContaining("spring.jpa.show-sql")
                    .hasMessageContaining("spring.jpa.properties.hibernate.jdbc.batch_size")
            }
    }

    @Test
    fun `LIVE-JPA-001 catches explicit spring jpa open-in-view=false bypassed by manual OpenEntityManagerInViewInterceptor`() {
        jpaRunner
            .withUserConfiguration(ManualOsivInterceptorConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:jpa_manual_osiv;DB_CLOSE_DELAY=-1",
                "spring.jpa.open-in-view=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-JPA-001")
                    .hasMessageContaining("spring.jpa.open-in-view")
                    .hasMessageContaining("manualOsivInterceptor")
            }
    }

    @Test
    fun `opt-in LIVE-JPA-002 flags default Servlet OSIV without causing false positives in defaults`() {
        val webRunner = WebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    WebMvcAutoConfiguration::class.java,
                    DataSourceAutoConfiguration::class.java,
                    HibernateJpaAutoConfiguration::class.java,
                ),
            )
            .withPropertyValues("spring.datasource.url=jdbc:h2:mem:jpa_web_osiv;DB_CLOSE_DELAY=-1")

        // Unset spring.jpa.open-in-view: defaults pass cleanly; opt-in LIVE-JPA-002 warns
        webRunner.run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context).hasSingleBean(OpenEntityManagerInViewInterceptor::class.java)

            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()

            assertThatThrownBy {
                BootTruthAssertions.verify(context)
                    .withCustomLiveChecks(BuiltInLiveChecks.JPA_OPEN_IN_VIEW_WARNING)
                    .assertLivePropertiesApplied()
            }
                .isInstanceOf(AssertionError::class.java)
                .hasMessageContaining("LIVE-JPA-002")
                .hasMessageContaining("spring.jpa.open-in-view=false")
        }

        // Explicitly disabled spring.jpa.open-in-view=false: opt-in LIVE-JPA-002 passes cleanly
        webRunner
            .withPropertyValues("spring.jpa.open-in-view=false")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(OpenEntityManagerInViewInterceptor::class.java)

                BootTruthAssertions.verify(context)
                    .withCustomLiveChecks(BuiltInLiveChecks.JPA_OPEN_IN_VIEW_WARNING)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }

    @Test
    fun `passes cleanly with auto-configured HibernateJpaAutoConfiguration and HibernatePropertiesCustomizer`() {
        jpaRunner
            .withUserConfiguration(RecommendedHibernateCustomizerConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:jpa_healthy;DB_CLOSE_DELAY=-1",
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.jpa.show-sql=true",
                "spring.jpa.properties.hibernate.jdbc.batch_size=50",
                "spring.jpa.open-in-view=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("JpaBaseConfiguration#entityManagerFactory")
            }
    }
}
