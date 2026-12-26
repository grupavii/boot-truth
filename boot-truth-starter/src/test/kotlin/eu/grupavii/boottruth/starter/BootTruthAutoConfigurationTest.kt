package eu.grupavii.boottruth.starter

import com.zaxxer.hikari.HikariDataSource
import eu.grupavii.boottruth.core.ClassicBridgeDetector
import eu.grupavii.boottruth.core.LivePropertyCheck
import eu.grupavii.boottruth.core.LivePropertyVerifier
import eu.grupavii.boottruth.core.LiveVerificationViolation
import eu.grupavii.boottruth.core.PropertyConsumerRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration
import org.springframework.boot.jdbc.DataSourceBuilder
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import javax.sql.DataSource

@ExtendWith(OutputCaptureExtension::class)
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
    class CustomRuleBeanConfig {
        @Bean
        fun customPropertyConsumerRule(): PropertyConsumerRule = PropertyConsumerRule(
            id = "CUSTOM-RULE-BEAN-001",
            propertyPrefixes = listOf("acme.payments.retry"),
            expectedConsumers = listOf("AcmePaymentsRetryAutoConfiguration"),
            description = "acme.payments.retry.* configured without AcmePaymentsRetryAutoConfiguration.",
            remediation = "Add acme-payments-spring-boot-starter to the classpath.",
        )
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
    fun `auto-discovers user-registered PropertyConsumerRule SPI beans and respects disabled-rules`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(BootTruthAutoConfiguration::class.java))
            .withUserConfiguration(CustomRuleBeanConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=FAIL",
                "acme.payments.retry.max-attempts=5",
            )
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .isInstanceOf(BootTruthStartupFailureException::class.java)
                    .hasMessageContaining("CUSTOM-RULE-BEAN-001")
                    .hasMessageContaining("acme.payments.retry.max-attempts")
            }

        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(BootTruthAutoConfiguration::class.java))
            .withUserConfiguration(CustomRuleBeanConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=FAIL",
                "boot-truth.disabled-rules=CUSTOM-RULE-BEAN-001",
                "acme.payments.retry.max-attempts=5",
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

    @Test
    fun `logs BT-CLASSIC-001 warning by default without aborting FAIL mode startup when classic bridge JAR is present`(
        @TempDir tempDir: Path,
        output: CapturedOutput,
    ) {
        val classicJar = createClassicBridgeJar(
            tempDir = tempDir,
            fileName = "spring-boot-autoconfigure-classic-4.2.0.jar",
            automaticModuleName = "spring.boot.autoconfigure.classic",
            implementationTitle = "Spring Boot AutoConfigure Classic",
            implementationVersion = "4.2.0",
        )

        URLClassLoader(arrayOf(classicJar.toUri().toURL()), this::class.java.classLoader).use { loader ->
            ApplicationContextRunner()
                .withClassLoader(loader)
                .withConfiguration(AutoConfigurations.of(BootTruthAutoConfiguration::class.java))
                .withPropertyValues("boot-truth.mode=FAIL")
                .run { context ->
                    assertThat(context).hasNotFailed()
                    assertThat(context).hasSingleBean(ClassicBridgeDetector::class.java)
                    assertThat(output.out + output.err)
                        .contains("[WARN] BT-CLASSIC-001")
                        .contains("org.springframework.boot:spring-boot-autoconfigure-classic:4.2.0 [RUNTIME]")
                }
        }
    }

    @Test
    fun `aborts FAIL mode startup when classic-bridge severity is ERROR and respects disabled-rules and include-test-bridges`(
        @TempDir tempDir: Path,
    ) {
        val classicJar = createClassicBridgeJar(
            tempDir = tempDir,
            fileName = "spring-boot-autoconfigure-classic-4.2.0.jar",
            automaticModuleName = "spring.boot.autoconfigure.classic",
            implementationTitle = "Spring Boot AutoConfigure Classic",
            implementationVersion = "4.2.0",
        )

        URLClassLoader(arrayOf(classicJar.toUri().toURL()), this::class.java.classLoader).use { loader ->
            ApplicationContextRunner()
                .withClassLoader(loader)
                .withConfiguration(AutoConfigurations.of(BootTruthAutoConfiguration::class.java))
                .withPropertyValues(
                    "boot-truth.mode=FAIL",
                    "boot-truth.classic-bridge.severity=ERROR",
                )
                .run { context ->
                    assertThat(context).hasFailed()
                    assertThat(context.startupFailure)
                        .isInstanceOf(BootTruthStartupFailureException::class.java)
                        .hasMessageContaining("[ERROR] BT-CLASSIC-001")
                        .hasMessageContaining("spring-boot-autoconfigure-classic:4.2.0")
                    val failure = context.startupFailure as BootTruthStartupFailureException
                    assertThat(failure.classicBridgeReport).isNotNull
                    assertThat(failure.classicBridgeReport!!.detectedArtifacts).hasSize(1)
                }

            // Suppress via boot-truth.disabled-rules=BT-CLASSIC-001
            ApplicationContextRunner()
                .withClassLoader(loader)
                .withConfiguration(AutoConfigurations.of(BootTruthAutoConfiguration::class.java))
                .withPropertyValues(
                    "boot-truth.mode=FAIL",
                    "boot-truth.classic-bridge.severity=ERROR",
                    "boot-truth.disabled-rules=BT-CLASSIC-001",
                )
                .run { context ->
                    assertThat(context).hasNotFailed()
                }

            // Suppress via boot-truth.classic-bridge.enabled=false
            ApplicationContextRunner()
                .withClassLoader(loader)
                .withConfiguration(AutoConfigurations.of(BootTruthAutoConfiguration::class.java))
                .withPropertyValues(
                    "boot-truth.mode=FAIL",
                    "boot-truth.classic-bridge.severity=ERROR",
                    "boot-truth.classic-bridge.enabled=false",
                )
                .run { context ->
                    assertThat(context).hasNotFailed()
                }
        }

        val testClassicJar = createClassicBridgeJar(
            tempDir = tempDir,
            fileName = "spring-boot-starter-test-classic-4.2.0.jar",
            automaticModuleName = "spring.boot.starter.test.classic",
            implementationTitle = "Classic starter for testing Spring Boot applications",
            implementationVersion = "4.2.0",
        )

        URLClassLoader(arrayOf(testClassicJar.toUri().toURL()), this::class.java.classLoader).use { loader ->
            ApplicationContextRunner()
                .withClassLoader(loader)
                .withConfiguration(AutoConfigurations.of(BootTruthAutoConfiguration::class.java))
                .withPropertyValues(
                    "boot-truth.mode=FAIL",
                    "boot-truth.classic-bridge.severity=ERROR",
                    "boot-truth.classic-bridge.include-test-bridges=false",
                )
                .run { context ->
                    assertThat(context).hasNotFailed()
                }
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    class MultipleFixedDelayTasksConfig {
        @Scheduled(fixedDelay = 60_000L, initialDelay = 3_600_000L)
        fun firstJob() {}

        @Scheduled(fixedDelay = 60_000L, initialDelay = 3_600_000L)
        fun secondJob() {}
    }

    @Test
    fun `detects LIVE-SCHED-002 during real starter startup via ContextRefreshedEvent and formats FailureAnalysis cleanly`() {
        ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    TaskSchedulingAutoConfiguration::class.java,
                    BootTruthAutoConfiguration::class.java,
                ),
            )
            .withUserConfiguration(MultipleFixedDelayTasksConfig::class.java)
            .withPropertyValues(
                "boot-truth.mode=FAIL",
                "boot-truth.live-verification.enabled=true",
                "spring.threads.virtual.enabled=true",
                "spring.task.scheduling.simple.concurrency-limit=4",
            )
            .run { context ->
                assertThat(context).hasFailed()
                val failure = context.startupFailure
                assertThat(failure)
                    .isInstanceOf(BootTruthStartupFailureException::class.java)
                    .hasMessageContaining("LIVE-SCHED-002")

                val analysis = BootTruthStartupFailureAnalyzer().analyze(failure!!)
                assertThat(analysis).isNotNull
                assertThat(analysis!!.description).contains("LIVE-SCHED-002")
                assertThat(analysis.action).contains("boot-truth.mode=WARN")
            }
    }

    private fun createClassicBridgeJar(
        tempDir: Path,
        fileName: String,
        automaticModuleName: String,
        implementationTitle: String,
        implementationVersion: String,
    ): Path {
        val jarPath = tempDir.resolve(fileName)
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue("Automatic-Module-Name", automaticModuleName)
            mainAttributes.putValue("Built-By", "Spring")
            mainAttributes.putValue("Implementation-Title", implementationTitle)
            mainAttributes.putValue("Implementation-Version", implementationVersion)
        }
        JarOutputStream(Files.newOutputStream(jarPath), manifest).use { /* manifest-only bridge JAR */ }
        return jarPath
    }
}
