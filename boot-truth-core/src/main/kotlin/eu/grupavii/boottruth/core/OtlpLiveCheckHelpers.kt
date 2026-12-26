package eu.grupavii.boottruth.core

import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter
import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporter
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter
import org.springframework.boot.ssl.SslBundle
import org.springframework.boot.ssl.SslBundles
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.util.ClassUtils
import java.util.Locale

internal object OtlpTracingLiveCheckHelper {

    private const val REMEDIATION =
        "In Spring Boot 4.1+, migrate legacy management.otlp.tracing.* keys to management.opentelemetry.tracing.export.otlp.*, ensure spring-boot-starter-opentelemetry is on the classpath, configure management.opentelemetry.tracing.export.otlp.endpoint (or shared management.opentelemetry.otlp.endpoint), and verify transport (http vs grpc) and SSL bundle names."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val hasLegacyKeys = BuiltInLiveChecks.hasAnyPrefix(configured, "management.otlp.tracing")
        val hasBoot41Keys = BuiltInLiveChecks.hasAnyPrefix(configured, "management.opentelemetry.tracing.export.otlp")
        val configuredTransport = (
            BuiltInLiveChecks.resolveProperty(env, configured, "management.opentelemetry.tracing.export.otlp.transport")
                ?: BuiltInLiveChecks.resolveProperty(env, configured, "management.otlp.tracing.transport")
            )?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "http"

        val httpExporters = LiveCheckSupport.findActiveSingletons(context, OtlpHttpSpanExporter::class.java)
        val grpcExporters = LiveCheckSupport.findActiveSingletons(context, OtlpGrpcSpanExporter::class.java)
        val violations = mutableListOf<LiveVerificationViolation>()
        val primaryPropertyKey = if (hasBoot41Keys) {
            "management.opentelemetry.tracing.export.otlp.*"
        } else {
            "management.otlp.tracing.*"
        }

        if (httpExporters.isEmpty() && grpcExporters.isEmpty()) {
            val legacyHint = if (hasLegacyKeys && !hasBoot41Keys) {
                " Note: in Spring Boot 4.1+, management.otlp.tracing.* was renamed to management.opentelemetry.tracing.export.otlp.* and legacy keys are silently ignored."
            } else {
                ""
            }
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = primaryPropertyKey,
                expectedValue = if (configuredTransport == "grpc") {
                    ">= 1 OtlpGrpcSpanExporter bean"
                } else {
                    ">= 1 OtlpHttpSpanExporter bean"
                },
                actualValue = "0 OTLP SpanExporter beans (traces are not exported over OTLP)",
                beanName = null,
                description = "OTLP tracing export properties are configured ($primaryPropertyKey), but zero OtlpHttpSpanExporter / OtlpGrpcSpanExporter beans exist in the live ApplicationContext.$legacyHint",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        val transportKey = if (BuiltInLiveChecks.resolveProperty(
                env,
                configured,
                "management.opentelemetry.tracing.export.otlp.transport",
            ) != null
        ) {
            "management.opentelemetry.tracing.export.otlp.transport"
        } else {
            "management.otlp.tracing.transport"
        }

        if (configuredTransport == "grpc" && grpcExporters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = transportKey,
                expectedValue = "OtlpGrpcSpanExporter (transport=grpc)",
                actualValue = "OtlpHttpSpanExporter (${httpExporters.keys.sorted()})",
                beanName = httpExporters.keys.sorted().firstOrNull(),
                description = "OTLP tracing transport is configured as 'grpc', but live context only contains OtlpHttpSpanExporter bean(s) ${httpExporters.keys.sorted()}.",
                remediation = REMEDIATION,
                severity = severity,
            )
        } else if (configuredTransport == "http" && httpExporters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = transportKey,
                expectedValue = "OtlpHttpSpanExporter (transport=http)",
                actualValue = "OtlpGrpcSpanExporter (${grpcExporters.keys.sorted()})",
                beanName = grpcExporters.keys.sorted().firstOrNull(),
                description = "OTLP tracing transport is configured as 'http', but live context only contains OtlpGrpcSpanExporter bean(s) ${grpcExporters.keys.sorted()}.",
                remediation = REMEDIATION,
                severity = severity,
            )
        }

        val sslBundleName = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "management.opentelemetry.tracing.export.otlp.ssl.bundle",
        )?.trim()?.takeIf { it.isNotEmpty() }
        if (sslBundleName != null) {
            verifyOtlpSslBundle(
                checkId = checkId,
                severity = severity,
                context = context,
                propertyKey = "management.opentelemetry.tracing.export.otlp.ssl.bundle",
                bundleName = sslBundleName,
                remediation = REMEDIATION,
                violations = violations,
            )
        }

        return violations
    }

    internal fun verifyOtlpSslBundle(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        propertyKey: String,
        bundleName: String,
        remediation: String,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        if (!ClassUtils.isPresent("org.springframework.boot.ssl.SslBundles", context.classLoader)) return
        val sslBundlesBeans = LiveCheckSupport.findActiveSingletons(context, SslBundles::class.java)
        if (sslBundlesBeans.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = propertyKey,
                expectedValue = "SslBundles containing '$bundleName'",
                actualValue = "0 SslBundles beans",
                beanName = null,
                description = "$propertyKey='$bundleName' is configured, but zero SslBundles beans exist in the live ApplicationContext.",
                remediation = remediation,
                severity = severity,
            )
            return
        }
        val (beanName, sslBundles) = sslBundlesBeans.entries.first()
        val liveBundle = runCatching { sslBundles.getBundle(bundleName) }.getOrNull()
        if (liveBundle == null) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = propertyKey,
                expectedValue = "SslBundle '$bundleName' registered in SslBundles",
                actualValue = "missing (registered bundles: ${sslBundles.bundleNames.sorted()})",
                beanName = beanName,
                description = "$propertyKey='$bundleName' references an SSL bundle not registered in live SslBundles bean '$beanName'.",
                remediation = remediation,
                severity = severity,
            )
        }
    }
}

internal object OtlpLoggingLiveCheckHelper {

    private const val REMEDIATION =
        "In Spring Boot 4.1+, migrate legacy management.otlp.logging.* keys to management.opentelemetry.logging.export.otlp.*, ensure spring-boot-starter-opentelemetry is on the classpath, configure management.opentelemetry.logging.export.otlp.endpoint (or shared management.opentelemetry.otlp.endpoint), and verify transport (http vs grpc) and SSL bundle names."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val hasLegacyKeys = BuiltInLiveChecks.hasAnyPrefix(configured, "management.otlp.logging")
        val hasBoot41Keys = BuiltInLiveChecks.hasAnyPrefix(configured, "management.opentelemetry.logging.export.otlp")
        val configuredTransport = (
            BuiltInLiveChecks.resolveProperty(env, configured, "management.opentelemetry.logging.export.otlp.transport")
                ?: BuiltInLiveChecks.resolveProperty(env, configured, "management.otlp.logging.transport")
            )?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "http"

        val httpExporters = LiveCheckSupport.findActiveSingletons(context, OtlpHttpLogRecordExporter::class.java)
        val grpcExporters = LiveCheckSupport.findActiveSingletons(context, OtlpGrpcLogRecordExporter::class.java)
        val violations = mutableListOf<LiveVerificationViolation>()
        val primaryPropertyKey = if (hasBoot41Keys) {
            "management.opentelemetry.logging.export.otlp.*"
        } else {
            "management.otlp.logging.*"
        }

        if (httpExporters.isEmpty() && grpcExporters.isEmpty()) {
            val legacyHint = if (hasLegacyKeys && !hasBoot41Keys) {
                " Note: in Spring Boot 4.1+, management.otlp.logging.* was renamed to management.opentelemetry.logging.export.otlp.* and legacy keys are silently ignored."
            } else {
                ""
            }
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = primaryPropertyKey,
                expectedValue = if (configuredTransport == "grpc") {
                    ">= 1 OtlpGrpcLogRecordExporter bean"
                } else {
                    ">= 1 OtlpHttpLogRecordExporter bean"
                },
                actualValue = "0 OTLP LogRecordExporter beans (logs are not exported over OTLP)",
                beanName = null,
                description = "OTLP logging export properties are configured ($primaryPropertyKey), but zero OtlpHttpLogRecordExporter / OtlpGrpcLogRecordExporter beans exist in the live ApplicationContext.$legacyHint",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        val transportKey = if (BuiltInLiveChecks.resolveProperty(
                env,
                configured,
                "management.opentelemetry.logging.export.otlp.transport",
            ) != null
        ) {
            "management.opentelemetry.logging.export.otlp.transport"
        } else {
            "management.otlp.logging.transport"
        }

        if (configuredTransport == "grpc" && grpcExporters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = transportKey,
                expectedValue = "OtlpGrpcLogRecordExporter (transport=grpc)",
                actualValue = "OtlpHttpLogRecordExporter (${httpExporters.keys.sorted()})",
                beanName = httpExporters.keys.sorted().firstOrNull(),
                description = "OTLP logging transport is configured as 'grpc', but live context only contains OtlpHttpLogRecordExporter bean(s) ${httpExporters.keys.sorted()}.",
                remediation = REMEDIATION,
                severity = severity,
            )
        } else if (configuredTransport == "http" && httpExporters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = transportKey,
                expectedValue = "OtlpHttpLogRecordExporter (transport=http)",
                actualValue = "OtlpGrpcLogRecordExporter (${grpcExporters.keys.sorted()})",
                beanName = grpcExporters.keys.sorted().firstOrNull(),
                description = "OTLP logging transport is configured as 'http', but live context only contains OtlpGrpcLogRecordExporter bean(s) ${grpcExporters.keys.sorted()}.",
                remediation = REMEDIATION,
                severity = severity,
            )
        }

        val sslBundleName = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "management.opentelemetry.logging.export.otlp.ssl.bundle",
        )?.trim()?.takeIf { it.isNotEmpty() }
        if (sslBundleName != null) {
            OtlpTracingLiveCheckHelper.verifyOtlpSslBundle(
                checkId = checkId,
                severity = severity,
                context = context,
                propertyKey = "management.opentelemetry.logging.export.otlp.ssl.bundle",
                bundleName = sslBundleName,
                remediation = REMEDIATION,
                violations = violations,
            )
        }

        return violations
    }
}

