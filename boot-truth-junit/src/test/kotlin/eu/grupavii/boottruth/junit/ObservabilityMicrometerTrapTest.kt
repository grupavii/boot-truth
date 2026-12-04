package eu.grupavii.boottruth.junit

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import io.micrometer.registry.otlp.OtlpMeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration
import org.springframework.boot.micrometer.metrics.autoconfigure.export.otlp.OtlpMetricsExportAutoConfiguration
import org.springframework.boot.micrometer.metrics.autoconfigure.export.prometheus.PrometheusMetricsExportAutoConfiguration
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetryProperties
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner

/**
 * Trap proof (Spring Boot 4.0):
 * 1. OTLP metrics export in Boot 4 requires BOTH `micrometer-registry-otlp` AND
 *    `spring-boot-starter-opentelemetry` (`OpenTelemetryProperties`). Migrating from Boot 3
 *    without adding the OpenTelemetry starter silently falls back to `SimpleMeterRegistry`.
 * 2. Prometheus metrics export silently falls back to `SimpleMeterRegistry` when
 *    `micrometer-registry-prometheus` is missing from the classpath.
 */
class ObservabilityMicrometerTrapTest {

    private val otlpRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                MetricsAutoConfiguration::class.java,
                OtlpMetricsExportAutoConfiguration::class.java,
                SimpleMetricsExportAutoConfiguration::class.java,
                CompositeMeterRegistryAutoConfiguration::class.java,
            ),
        )

    private val prometheusRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                MetricsAutoConfiguration::class.java,
                PrometheusMetricsExportAutoConfiguration::class.java,
                SimpleMetricsExportAutoConfiguration::class.java,
                CompositeMeterRegistryAutoConfiguration::class.java,
            ),
        )

    @Test
    fun `BT-OBS-001 catches missing Boot 4 OpenTelemetryProperties silently falling back to SimpleMeterRegistry`() {
        otlpRunner
            .withClassLoader(FilteredClassLoader(OpenTelemetryProperties::class.java))
            .withPropertyValues(
                "management.otlp.metrics.export.url=http://otel-collector:4318/v1/metrics",
                "management.otlp.metrics.export.step=30s",
            )
            .run { context ->
                // Boot 4 silently fell back to SimpleMeterRegistry — zero OTLP metrics exported!
                assertThat(context.getBean(MeterRegistry::class.java))
                    .isInstanceOf(SimpleMeterRegistry::class.java)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OBS-001")
                    .hasMessageContaining("management.otlp.metrics.export.url")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OBS-001")
                    .hasMessageContaining("SimpleMeterRegistry")
            }
    }

    @Test
    fun `BT-OBS-001 passes cleanly when OTLP and OpenTelemetry starters are present or export is disabled`() {
        otlpRunner
            .withPropertyValues(
                "management.otlp.metrics.export.url=http://localhost:4318/v1/metrics",
                "management.otlp.metrics.export.step=30s",
            )
            .run { context ->
                assertThat(context).hasSingleBean(OtlpMeterRegistry::class.java)
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("OtlpMetricsExportAutoConfiguration")
            }

        // Zero false positives when explicitly disabled
        otlpRunner
            .withClassLoader(FilteredClassLoader(OpenTelemetryProperties::class.java))
            .withPropertyValues(
                "management.otlp.metrics.export.url=http://otel-collector:4318/v1/metrics",
                "management.otlp.metrics.export.enabled=false",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }

    @Test
    fun `BT-OBS-002 catches missing PrometheusMeterRegistry silently falling back to SimpleMeterRegistry`() {
        prometheusRunner
            .withClassLoader(FilteredClassLoader(PrometheusMeterRegistry::class.java))
            .withPropertyValues("management.prometheus.metrics.export.step=30s")
            .run { context ->
                assertThat(context.getBean(MeterRegistry::class.java))
                    .isInstanceOf(SimpleMeterRegistry::class.java)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OBS-002")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OBS-001")
                    .hasMessageContaining("PrometheusMeterRegistry")
            }
    }

    @Test
    fun `BT-OBS-002 passes cleanly when PrometheusMeterRegistry is wired`() {
        prometheusRunner
            .withPropertyValues("management.prometheus.metrics.export.step=30s")
            .run { context ->
                assertThat(context).hasSingleBean(PrometheusMeterRegistry::class.java)
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("PrometheusMetricsExportAutoConfiguration")
            }
    }
}
