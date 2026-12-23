package eu.grupavii.boottruth.junit

import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter
import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporter
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpTracingAutoConfiguration
import org.springframework.boot.opentelemetry.autoconfigure.logging.otlp.OtlpLoggingAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Real Spring Boot 4.2 executable trap proofs for OpenTelemetry OTLP Tracing & Logging
 * (`BT-OBS-003`, `LIVE-OBS-002`, `BT-OBS-004`, `LIVE-OBS-003`):
 * 1. Keeping legacy Boot 3 / Boot 4.0 `management.otlp.tracing.*` or `management.otlp.logging.*`
 *    keys on Spring Boot 4.1/4.2 silently skips creating any SpanExporter / LogRecordExporter!
 * 2. Missing `spring-boot-starter-opentelemetry` leaves OTLP tracing & logging absent from the report.
 * 3. Configuring OTLP tuning (`timeout`, `headers`, `compression`) without an `endpoint` silently backs off.
 * 4. Custom `@Bean OtlpHttpSpanExporter` / `@Bean OtlpHttpLogRecordExporter` causes Boot's exporters to back off
 *    and breaks `transport=grpc` parity.
 * 5. Passes cleanly with zero false positives for HTTP, gRPC, shared `management.opentelemetry.otlp.endpoint`,
 *    and explicit export disable switches.
 */
class OpenTelemetryTracingAndLoggingTrapTest {

    private val otlpTracingAndLoggingRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                OtlpTracingAutoConfiguration::class.java,
                OtlpLoggingAutoConfiguration::class.java,
            ),
        )

    @Configuration(proxyBeanMethods = false)
    class CustomHttpExportersConfig {
        @Bean
        fun customSpanExporter(): OtlpHttpSpanExporter = OtlpHttpSpanExporter.builder().build()

        @Bean
        fun customLogRecordExporter(): OtlpHttpLogRecordExporter = OtlpHttpLogRecordExporter.builder().build()
    }

    @Test
    fun `BT-OBS-003, BT-OBS-004, LIVE-OBS-002, and LIVE-OBS-003 catch legacy Boot 3 or 4_0 management otlp tracing and logging keys silently ignored on Boot 4_2`() {
        otlpTracingAndLoggingRunner
            .withPropertyValues(
                "management.otlp.tracing.endpoint=http://otel-collector:4318/v1/traces",
                "management.otlp.logging.endpoint=http://otel-collector:4318/v1/logs",
            )
            .run { context ->
                // Proof of the silent Boot 4.1/4.2 upgrade trap: context boots cleanly with ZERO OTLP exporters!
                assertThat(context.getBeansOfType(OtlpHttpSpanExporter::class.java)).isEmpty()
                assertThat(context.getBeansOfType(OtlpGrpcSpanExporter::class.java)).isEmpty()
                assertThat(context.getBeansOfType(OtlpHttpLogRecordExporter::class.java)).isEmpty()
                assertThat(context.getBeansOfType(OtlpGrpcLogRecordExporter::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OBS-003")
                    .hasMessageContaining("BT-OBS-004")
                    .hasMessageContaining("management.opentelemetry.tracing.export.otlp.*")
                    .hasMessageContaining("management.opentelemetry.logging.export.otlp.*")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OBS-002")
                    .hasMessageContaining("LIVE-OBS-003")
                    .hasMessageContaining("management.opentelemetry.tracing.export.otlp.*")
                    .hasMessageContaining("management.opentelemetry.logging.export.otlp.*")
            }
    }

    @Test
    fun `BT-OBS-003 and BT-OBS-004 catch missing spring-boot-starter-opentelemetry auto-configurations`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "management.opentelemetry.tracing.export.otlp.endpoint=http://otel-collector:4318/v1/traces",
                "management.opentelemetry.logging.export.otlp.endpoint=http://otel-collector:4318/v1/logs",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OBS-003")
                    .hasMessageContaining("BT-OBS-004")
                    .hasMessageContaining("ABSENT_FROM_REPORT")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OBS-002")
                    .hasMessageContaining("LIVE-OBS-003")
            }
    }

    @Test
    fun `BT-OBS-003 and BT-OBS-004 catch OTLP tuning properties configured without an endpoint`() {
        otlpTracingAndLoggingRunner
            .withPropertyValues(
                "management.opentelemetry.tracing.export.otlp.timeout=5s",
                "management.opentelemetry.tracing.export.otlp.compression=gzip",
                "management.opentelemetry.logging.export.otlp.timeout=5s",
                "management.opentelemetry.logging.export.otlp.compression=gzip",
            )
            .run { context ->
                assertThat(context.getBeansOfType(OtlpHttpSpanExporter::class.java)).isEmpty()
                assertThat(context.getBeansOfType(OtlpHttpLogRecordExporter::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OBS-003")
                    .hasMessageContaining("BT-OBS-004")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OBS-002")
                    .hasMessageContaining("LIVE-OBS-003")
            }
    }

    @Test
    fun `custom HTTP exporter beans cause Boot exporters to back off and trigger transport mismatch when transport=grpc`() {
        otlpTracingAndLoggingRunner
            .withUserConfiguration(CustomHttpExportersConfig::class.java)
            .withPropertyValues(
                "management.opentelemetry.tracing.export.otlp.endpoint=http://otel-collector:4317",
                "management.opentelemetry.tracing.export.otlp.transport=grpc",
                "management.opentelemetry.logging.export.otlp.endpoint=http://otel-collector:4317",
                "management.opentelemetry.logging.export.otlp.transport=grpc",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OBS-003")
                    .hasMessageContaining("BT-OBS-004")
                    .hasMessageContaining("customSpanExporter")
                    .hasMessageContaining("customLogRecordExporter")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OBS-002")
                    .hasMessageContaining("LIVE-OBS-003")
                    .hasMessageContaining("OtlpGrpcSpanExporter")
                    .hasMessageContaining("OtlpGrpcLogRecordExporter")
            }
    }

    @Test
    fun `passes cleanly for auto-configured HTTP, gRPC, shared endpoint, and explicitly disabled OTLP exports`() {
        // HTTP exporters
        otlpTracingAndLoggingRunner
            .withPropertyValues(
                "management.opentelemetry.tracing.export.otlp.endpoint=http://localhost:4318/v1/traces",
                "management.opentelemetry.logging.export.otlp.endpoint=http://localhost:4318/v1/logs",
            )
            .run { context ->
                assertThat(context).hasSingleBean(OtlpHttpSpanExporter::class.java)
                assertThat(context).hasSingleBean(OtlpHttpLogRecordExporter::class.java)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("OtlpTracingConfigurations\$Exporters#otlpHttpSpanExporter")
                    .assertAutoConfigMatched("OtlpLoggingConfigurations\$Exporters#otlpHttpLogRecordExporter")
            }

        // gRPC exporters with shared management.opentelemetry.otlp.endpoint
        otlpTracingAndLoggingRunner
            .withPropertyValues(
                "management.opentelemetry.otlp.endpoint=http://localhost:4317",
                "management.opentelemetry.tracing.export.otlp.transport=grpc",
                "management.opentelemetry.logging.export.otlp.transport=grpc",
            )
            .run { context ->
                assertThat(context).hasSingleBean(OtlpGrpcSpanExporter::class.java)
                assertThat(context).hasSingleBean(OtlpGrpcLogRecordExporter::class.java)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("OtlpTracingConfigurations\$Exporters#otlpGrpcSpanExporter")
                    .assertAutoConfigMatched("OtlpLoggingConfigurations\$Exporters#otlpGrpcLogRecordExporter")
            }

        // Zero false positives when explicitly disabled
        otlpTracingAndLoggingRunner
            .withPropertyValues(
                "management.opentelemetry.tracing.export.otlp.endpoint=http://localhost:4318/v1/traces",
                "management.tracing.export.otlp.enabled=false",
                "management.opentelemetry.logging.export.otlp.endpoint=http://localhost:4318/v1/logs",
                "management.logging.export.otlp.enabled=false",
            )
            .run { context ->
                assertThat(context.getBeansOfType(OtlpHttpSpanExporter::class.java)).isEmpty()
                assertThat(context.getBeansOfType(OtlpHttpLogRecordExporter::class.java)).isEmpty()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }
}
