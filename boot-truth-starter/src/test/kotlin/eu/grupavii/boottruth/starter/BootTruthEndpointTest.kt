package eu.grupavii.boottruth.starter

import com.zaxxer.hikari.HikariDataSource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.actuate.autoconfigure.endpoint.EndpointAutoConfiguration
import org.springframework.boot.actuate.autoconfigure.endpoint.jackson.JacksonEndpointAutoConfiguration
import org.springframework.boot.actuate.autoconfigure.endpoint.web.WebEndpointAutoConfiguration
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementContextAutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.jdbc.DataSourceBuilder
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.servlet.autoconfigure.actuate.web.ServletManagementContextAutoConfiguration
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import javax.sql.DataSource

class BootTruthEndpointTest {

    @Configuration(proxyBeanMethods = false)
    class CustomDataSourceConfig {
        @Bean
        fun customDataSource(): DataSource =
            DataSourceBuilder.create()
                .type(HikariDataSource::class.java)
                .url("jdbc:h2:mem:endpoint_custom")
                .build()
    }

    private val baseRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DataSourceAutoConfiguration::class.java,
                BootTruthAutoConfiguration::class.java,
                BootTruthEndpointAutoConfiguration::class.java,
            ),
        )

    @Test
    fun `zero-bloat guarantee backs off cleanly with no ClassNotFoundException when Spring Boot Actuator is absent`() {
        ApplicationContextRunner()
            .withClassLoader(FilteredClassLoader("org.springframework.boot.actuate"))
            .withConfiguration(
                AutoConfigurations.of(
                    BootTruthAutoConfiguration::class.java,
                    BootTruthEndpointAutoConfiguration::class.java,
                ),
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(BootTruthAutoConfiguration::class.java)
                assertThat(context).doesNotHaveBean("bootTruthEndpoint")
            }
    }

    @Test
    fun `respects Actuator availability and boot-truth enabled toggle`() {
        // Default web exposure does not expose custom endpoints unless included (or JMX enabled)
        baseRunner
            .withPropertyValues(
                "management.endpoints.jmx.exposure.exclude=*",
                "management.endpoints.web.exposure.include=health",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(BootTruthEndpoint::class.java)
            }

        // Explicitly disabled via standard management.endpoint.boottruth.access=NONE
        baseRunner
            .withPropertyValues(
                "management.endpoints.web.exposure.include=boottruth",
                "management.endpoint.boottruth.access=NONE",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(BootTruthEndpoint::class.java)
            }

        // Disabled when boot-truth.enabled=false
        baseRunner
            .withPropertyValues(
                "boot-truth.enabled=false",
                "management.endpoints.web.exposure.include=boottruth",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(BootTruthEndpoint::class.java)
            }

        // Clean context when exposed -> status CLEAN
        baseRunner
            .withPropertyValues("management.endpoints.web.exposure.include=boottruth")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(BootTruthEndpoint::class.java)
                val diagnostics = context.getBean(BootTruthEndpoint::class.java).diagnostics()
                assertThat(diagnostics.status).isEqualTo("CLEAN")
                assertThat(diagnostics.mode).isEqualTo("WARN")
                assertThat(diagnostics.summary.totalViolations).isEqualTo(0)
                assertThat(diagnostics.summary.evaluatedRules).isGreaterThan(0)
                assertThat(diagnostics.liveVerification.enabled).isFalse()
            }
    }

    @Test
    fun `reports orphaned property violations and supports on-demand live verification toggle`() {
        baseRunner
            .withUserConfiguration(CustomDataSourceConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=WARN",
                "management.endpoints.web.exposure.include=boottruth",
                "spring.datasource.hikari.maximum-pool-size=30",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val endpoint = context.getBean(BootTruthEndpoint::class.java)

                val defaultDiagnostics = endpoint.diagnostics()
                assertThat(defaultDiagnostics.status).isEqualTo("ERROR")
                assertThat(defaultDiagnostics.orphanedProperties.violationCount).isEqualTo(1)
                assertThat(defaultDiagnostics.orphanedProperties.violations.single().ruleId)
                    .isEqualTo("BT-JDBC-001")
                assertThat(defaultDiagnostics.liveVerification.enabled).isFalse()
                assertThat(defaultDiagnostics.liveVerification.violationCount).isEqualTo(0)

                val withLiveDiagnostics = endpoint.diagnostics(includeLiveVerification = true)
                assertThat(withLiveDiagnostics.status).isEqualTo("ERROR")
                assertThat(withLiveDiagnostics.liveVerification.enabled).isTrue()
                assertThat(withLiveDiagnostics.liveVerification.evaluatedChecks).isGreaterThan(0)
                assertThat(withLiveDiagnostics.liveVerification.violations.map { it.checkId })
                    .containsExactly("LIVE-JDBC-001")
                val liveViolation = withLiveDiagnostics.liveVerification.violations.single()
                assertThat(liveViolation.expectedValue).isEqualTo("30")
                assertThat(liveViolation.actualValue).isEqualTo("10")
                assertThat(liveViolation.beanName).isEqualTo("customDataSource")
                assertThat(withLiveDiagnostics.summary.errorCount).isEqualTo(2)
            }
    }

    @Test
    fun `reports WARN status when Spring Boot 4 classic bridge JAR is present`(@TempDir tempDir: Path) {
        val jarPath = tempDir.resolve("spring-boot-autoconfigure-classic-4.2.0.jar")
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue("Automatic-Module-Name", "spring.boot.autoconfigure.classic")
            mainAttributes.putValue("Built-By", "Spring")
            mainAttributes.putValue("Implementation-Title", "Spring Boot AutoConfigure Classic")
            mainAttributes.putValue("Implementation-Version", "4.2.0")
        }
        JarOutputStream(Files.newOutputStream(jarPath), manifest).use { /* manifest-only bridge JAR */ }

        URLClassLoader(arrayOf(jarPath.toUri().toURL()), this::class.java.classLoader).use { loader ->
            ApplicationContextRunner()
                .withClassLoader(loader)
                .withConfiguration(
                    AutoConfigurations.of(
                        BootTruthAutoConfiguration::class.java,
                        BootTruthEndpointAutoConfiguration::class.java,
                    ),
                )
                .withPropertyValues("management.endpoints.web.exposure.include=boottruth")
                .run { context ->
                    assertThat(context).hasNotFailed()
                    val diagnostics = context.getBean(BootTruthEndpoint::class.java).diagnostics()
                    assertThat(diagnostics.status).isEqualTo("WARN")
                    assertThat(diagnostics.summary.errorCount).isEqualTo(0)
                    assertThat(diagnostics.summary.warningCount).isEqualTo(1)
                    assertThat(diagnostics.classicBridge.detectedCount).isEqualTo(1)
                    assertThat(diagnostics.classicBridge.artifacts.single().coordinates)
                        .isEqualTo("org.springframework.boot:spring-boot-autoconfigure-classic:4.2.0")
                }
        }
    }

    @Test
    fun `serves JSON diagnostics over HTTP at actuator boottruth including query parameter`() {
        WebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    JacksonAutoConfiguration::class.java,
                    HttpMessageConvertersAutoConfiguration::class.java,
                    DispatcherServletAutoConfiguration::class.java,
                    WebMvcAutoConfiguration::class.java,
                    EndpointAutoConfiguration::class.java,
                    WebEndpointAutoConfiguration::class.java,
                    JacksonEndpointAutoConfiguration::class.java,
                    ManagementContextAutoConfiguration::class.java,
                    ServletManagementContextAutoConfiguration::class.java,
                    DataSourceAutoConfiguration::class.java,
                    BootTruthAutoConfiguration::class.java,
                    BootTruthEndpointAutoConfiguration::class.java,
                ),
            )
            .withUserConfiguration(CustomDataSourceConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=WARN",
                "management.endpoints.web.exposure.include=boottruth",
                "spring.datasource.hikari.maximum-pool-size=30",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val mockMvc = MockMvcBuilders.webAppContextSetup(context).build()

                mockMvc.perform(get("/actuator/boottruth"))
                    .andExpect(status().isOk)
                    .andExpect(jsonPath("$.status").value("ERROR"))
                    .andExpect(jsonPath("$.mode").value("WARN"))
                    .andExpect(jsonPath("$.orphanedProperties.violationCount").value(1))
                    .andExpect(jsonPath("$.orphanedProperties.violations[0].ruleId").value("BT-JDBC-001"))
                    .andExpect(jsonPath("$.liveVerification.enabled").value(false))

                mockMvc.perform(get("/actuator/boottruth").param("includeLiveVerification", "true"))
                    .andExpect(status().isOk)
                    .andExpect(jsonPath("$.status").value("ERROR"))
                    .andExpect(jsonPath("$.liveVerification.enabled").value(true))
                    .andExpect(jsonPath("$.liveVerification.violationCount").value(1))
                    .andExpect(jsonPath("$.liveVerification.violations[0].checkId").value("LIVE-JDBC-001"))
                    .andExpect(jsonPath("$.liveVerification.violations[0].expectedValue").value("30"))
                    .andExpect(jsonPath("$.liveVerification.violations[0].actualValue").value("10"))
            }
    }

    @Test
    fun `honors endpoint allow-live-override=false and sanitizes classic bridge host paths`(@TempDir tempDir: Path) {
        val jarPath = tempDir.resolve("spring-boot-autoconfigure-classic-4.2.0.jar")
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue("Automatic-Module-Name", "spring.boot.autoconfigure.classic")
            mainAttributes.putValue("Implementation-Title", "Spring Boot AutoConfigure Classic")
            mainAttributes.putValue("Implementation-Version", "4.2.0")
        }
        JarOutputStream(Files.newOutputStream(jarPath), manifest).use { }

        URLClassLoader(arrayOf(jarPath.toUri().toURL()), this::class.java.classLoader).use { loader ->
            ApplicationContextRunner()
                .withClassLoader(loader)
                .withConfiguration(
                    AutoConfigurations.of(
                        DataSourceAutoConfiguration::class.java,
                        BootTruthAutoConfiguration::class.java,
                        BootTruthEndpointAutoConfiguration::class.java,
                    ),
                )
                .withUserConfiguration(CustomDataSourceConfig::class.java)
                .withPropertyValues(
                    "boot-truth.mode=WARN",
                    "boot-truth.live-verification.enabled=false",
                    "boot-truth.endpoint.allow-live-override=false",
                    "management.endpoints.web.exposure.include=boottruth",
                    "spring.datasource.hikari.maximum-pool-size=30",
                )
                .run { context ->
                    val endpoint = context.getBean(BootTruthEndpoint::class.java)
                    val diagnostics = endpoint.diagnostics(includeLiveVerification = true)
                    assertThat(diagnostics.liveVerification.enabled).isFalse()
                    assertThat(diagnostics.liveVerification.violationCount).isEqualTo(0)
                    val location = diagnostics.classicBridge.artifacts.single().location
                    assertThat(location).isEqualTo("spring-boot-autoconfigure-classic-4.2.0.jar")
                    assertThat(location).doesNotContain(tempDir.toAbsolutePath().toString())
                }
        }
    }
}
