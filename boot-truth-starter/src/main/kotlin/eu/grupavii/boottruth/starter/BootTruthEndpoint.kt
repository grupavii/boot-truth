package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.ClassicBridgeArtifact
import eu.grupavii.boottruth.core.ClassicBridgeDetector
import eu.grupavii.boottruth.core.ClassicBridgeReport
import eu.grupavii.boottruth.core.LivePropertyVerifier
import eu.grupavii.boottruth.core.LiveVerificationReport
import eu.grupavii.boottruth.core.LiveVerificationViolation
import eu.grupavii.boottruth.core.OrphanedPropertyGuard
import eu.grupavii.boottruth.core.OrphanedPropertyViolation
import eu.grupavii.boottruth.core.RuleSeverity
import eu.grupavii.boottruth.core.SensitiveValueSanitizer
import org.jspecify.annotations.Nullable
import org.springframework.boot.actuate.endpoint.Access
import org.springframework.boot.actuate.endpoint.OperationResponseBody
import org.springframework.boot.actuate.endpoint.annotation.Endpoint
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation
import org.springframework.context.ConfigurableApplicationContext
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Optional read-only Spring Boot Actuator endpoint (`/actuator/boottruth`) exposing
 * live BootTruth diagnostics: orphaned property guard findings, live bean verification
 * mismatches, and Spring Boot 4 classic bridge JAR detection.
 *
 * Only activated when Spring Boot Actuator is present on the classpath (zero runtime bloat
 * for applications that do not include `spring-boot-starter-actuator`).
 */
@Endpoint(id = "boottruth", defaultAccess = Access.READ_ONLY)
class BootTruthEndpoint(
    private val context: ConfigurableApplicationContext,
    private val guard: OrphanedPropertyGuard,
    private val liveVerifier: LivePropertyVerifier,
    private val classicBridgeDetector: ClassicBridgeDetector,
    private val properties: BootTruthProperties,
) {

    private data class CachedEntry(
        val descriptor: BootTruthDiagnosticsDescriptor,
        val expiresAtMillis: Long,
    )

    private val cachedClassicBridgeReport = AtomicReference<ClassicBridgeReport?>()
    private val cachedDescriptors = ConcurrentHashMap<Boolean, CachedEntry>()

    @ReadOperation
    fun diagnostics(includeLiveVerification: @Nullable Boolean? = null): BootTruthDiagnosticsDescriptor {
        val requestedLive = includeLiveVerification ?: properties.liveVerification.enabled
        val runLiveVerification = if (requestedLive && !properties.liveVerification.enabled && !properties.endpoint.allowLiveOverride) {
            false
        } else {
            requestedLive
        }

        val ttlMillis = properties.endpoint.cacheTtl.toMillis().coerceAtLeast(0L)
        if (ttlMillis > 0L) {
            val now = System.currentTimeMillis()
            val cached = cachedDescriptors[runLiveVerification]
            if (cached != null && now < cached.expiresAtMillis) {
                return cached.descriptor
            }
        }

        val descriptor = computeDiagnostics(runLiveVerification)
        if (ttlMillis > 0L) {
            cachedDescriptors[runLiveVerification] = CachedEntry(
                descriptor = descriptor,
                expiresAtMillis = System.currentTimeMillis() + ttlMillis,
            )
        }
        return descriptor
    }

    private fun computeDiagnostics(runLiveVerification: Boolean): BootTruthDiagnosticsDescriptor {
        val guardReport = guard.inspect(context)
        val liveReport = if (runLiveVerification) {
            runLiveVerificationSafely()
        } else {
            null
        }

        val classicBridgeEnabled = properties.classicBridge.enabled &&
            ClassicBridgeDetector.RULE_ID !in properties.disabledRules
        val classicBridgeReport = if (classicBridgeEnabled) {
            cachedClassicBridgeReport.get() ?: classicBridgeDetector.inspect(
                context = context,
                severity = properties.classicBridge.severity,
                includeTestBridges = properties.classicBridge.includeTestBridges,
            ).also { computed ->
                cachedClassicBridgeReport.compareAndSet(null, computed)
            }
        } else {
            null
        }

        val orphanedViews = guardReport.violations.map(::toOrphanedView)
        val liveViews = liveReport?.violations?.map(::toLiveView).orEmpty()
        val classicArtifacts = classicBridgeReport?.detectedArtifacts?.map(::toClassicBridgeView).orEmpty()

        val orphanedErrors = guardReport.violations.count { it.rule.severity == RuleSeverity.ERROR }
        val orphanedWarnings = guardReport.violations.count { it.rule.severity == RuleSeverity.WARN }
        val liveErrors = liveReport?.violations?.count { it.severity == RuleSeverity.ERROR } ?: 0
        val liveWarnings = liveReport?.violations?.count { it.severity == RuleSeverity.WARN } ?: 0
        val classicErrors = if (classicBridgeReport?.hasErrors == true) 1 else 0
        val classicWarnings = if (classicBridgeReport?.hasClassicBridgeJars == true && !classicBridgeReport.hasErrors) 1 else 0

        val totalErrors = orphanedErrors + liveErrors + classicErrors
        val totalWarnings = orphanedWarnings + liveWarnings + classicWarnings
        val status = when {
            totalErrors > 0 -> "ERROR"
            totalWarnings > 0 -> "WARN"
            else -> "CLEAN"
        }

        return BootTruthDiagnosticsDescriptor(
            status = status,
            mode = properties.mode.name,
            evaluatedAt = Instant.now(),
            summary = DiagnosticsSummary(
                totalViolations = totalErrors + totalWarnings,
                errorCount = totalErrors,
                warningCount = totalWarnings,
                evaluatedRules = guardReport.evaluatedRules,
                evaluatedLiveChecks = liveReport?.evaluatedChecks ?: 0,
                classicBridgeArtifacts = classicArtifacts.size,
            ),
            orphanedProperties = OrphanedPropertiesSection(
                evaluatedRules = guardReport.evaluatedRules,
                violationCount = orphanedViews.size,
                violations = orphanedViews,
            ),
            liveVerification = LiveVerificationSection(
                enabled = runLiveVerification,
                evaluatedChecks = liveReport?.evaluatedChecks ?: 0,
                violationCount = liveViews.size,
                violations = liveViews,
            ),
            classicBridge = ClassicBridgeSection(
                enabled = classicBridgeEnabled,
                severity = properties.classicBridge.severity.name,
                detectedCount = classicArtifacts.size,
                artifacts = classicArtifacts,
            ),
        )
    }

    private fun runLiveVerificationSafely(): LiveVerificationReport {
        val isNonBlocking = Thread.currentThread().javaClass.interfaces.any {
            it.name == "reactor.core.scheduler.NonBlocking"
        } || Thread.currentThread().name.startsWith("reactor-http-")
        if (!isNonBlocking) {
            return liveVerifier.verify(context)
        }
        val executor = Executors.newVirtualThreadPerTaskExecutor()
        return try {
            executor.submit(Callable { liveVerifier.verify(context) }).get(10L, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun toOrphanedView(violation: OrphanedPropertyViolation): OrphanedPropertyViolationView =
        OrphanedPropertyViolationView(
            ruleId = violation.rule.id,
            severity = violation.rule.severity.name,
            description = violation.rule.description,
            configuredProperties = violation.configuredProperties,
            expectedConsumers = violation.rule.expectedConsumers,
            consumerStatus = violation.consumerStatus.name,
            unmetReasons = violation.unmetReasons,
            remediation = violation.rule.remediation,
        )

    private fun toLiveView(violation: LiveVerificationViolation): LiveVerificationViolationView {
        val safeExpected = SensitiveValueSanitizer.sanitizeValue(violation.propertyKey, violation.expectedValue)
        val safeActual = SensitiveValueSanitizer.sanitizeValue(violation.propertyKey, violation.actualValue)
        val safeDescription = if (SensitiveValueSanitizer.isSensitiveKey(violation.propertyKey)) {
            "Live property mismatch on '${violation.propertyKey}' (values redacted)."
        } else {
            SensitiveValueSanitizer.sanitizeEmbeddedSecrets(violation.description)
        }
        return LiveVerificationViolationView(
            checkId = violation.checkId,
            severity = violation.severity.name,
            propertyKey = violation.propertyKey,
            expectedValue = safeExpected,
            actualValue = safeActual,
            beanName = violation.beanName,
            description = safeDescription,
            remediation = violation.remediation,
        )
    }

    private fun toClassicBridgeView(artifact: ClassicBridgeArtifact): ClassicBridgeArtifactView =
        ClassicBridgeArtifactView(
            artifactId = artifact.artifactId,
            coordinates = artifact.coordinates(),
            automaticModuleName = artifact.automaticModuleName,
            version = artifact.version,
            kind = artifact.kind.name,
            location = SensitiveValueSanitizer.sanitizeClasspathLocation(artifact.location),
        )

    data class BootTruthDiagnosticsDescriptor(
        val status: String,
        val mode: String,
        val evaluatedAt: Instant,
        val summary: DiagnosticsSummary,
        val orphanedProperties: OrphanedPropertiesSection,
        val liveVerification: LiveVerificationSection,
        val classicBridge: ClassicBridgeSection,
    ) : OperationResponseBody

    data class DiagnosticsSummary(
        val totalViolations: Int,
        val errorCount: Int,
        val warningCount: Int,
        val evaluatedRules: Int,
        val evaluatedLiveChecks: Int,
        val classicBridgeArtifacts: Int,
    )

    data class OrphanedPropertiesSection(
        val evaluatedRules: Int,
        val violationCount: Int,
        val violations: List<OrphanedPropertyViolationView>,
    )

    data class OrphanedPropertyViolationView(
        val ruleId: String,
        val severity: String,
        val description: String,
        val configuredProperties: List<String>,
        val expectedConsumers: List<String>,
        val consumerStatus: String,
        val unmetReasons: List<String>,
        val remediation: String,
    )

    data class LiveVerificationSection(
        val enabled: Boolean,
        val evaluatedChecks: Int,
        val violationCount: Int,
        val violations: List<LiveVerificationViolationView>,
    )

    data class LiveVerificationViolationView(
        val checkId: String,
        val severity: String,
        val propertyKey: String,
        val expectedValue: String,
        val actualValue: String,
        val beanName: String?,
        val description: String,
        val remediation: String,
    )

    data class ClassicBridgeSection(
        val enabled: Boolean,
        val severity: String,
        val detectedCount: Int,
        val artifacts: List<ClassicBridgeArtifactView>,
    )

    data class ClassicBridgeArtifactView(
        val artifactId: String,
        val coordinates: String,
        val automaticModuleName: String,
        val version: String?,
        val kind: String,
        val location: String,
    )
}
