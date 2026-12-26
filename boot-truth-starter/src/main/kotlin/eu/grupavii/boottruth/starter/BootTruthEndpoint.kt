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
public class BootTruthEndpoint(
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
    public fun diagnostics(includeLiveVerification: @Nullable Boolean? = null): BootTruthDiagnosticsDescriptor {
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

    public data class BootTruthDiagnosticsDescriptor(
        public val status: String,
        public val mode: String,
        public val evaluatedAt: Instant,
        public val summary: DiagnosticsSummary,
        public val orphanedProperties: OrphanedPropertiesSection,
        public val liveVerification: LiveVerificationSection,
        public val classicBridge: ClassicBridgeSection,
    ) : OperationResponseBody

    public data class DiagnosticsSummary(
        public val totalViolations: Int,
        public val errorCount: Int,
        public val warningCount: Int,
        public val evaluatedRules: Int,
        public val evaluatedLiveChecks: Int,
        public val classicBridgeArtifacts: Int,
    )

    public data class OrphanedPropertiesSection(
        public val evaluatedRules: Int,
        public val violationCount: Int,
        public val violations: List<OrphanedPropertyViolationView>,
    )

    public data class OrphanedPropertyViolationView(
        public val ruleId: String,
        public val severity: String,
        public val description: String,
        public val configuredProperties: List<String>,
        public val expectedConsumers: List<String>,
        public val consumerStatus: String,
        public val unmetReasons: List<String>,
        public val remediation: String,
    )

    public data class LiveVerificationSection(
        public val enabled: Boolean,
        public val evaluatedChecks: Int,
        public val violationCount: Int,
        public val violations: List<LiveVerificationViolationView>,
    )

    public data class LiveVerificationViolationView(
        public val checkId: String,
        public val severity: String,
        public val propertyKey: String,
        public val expectedValue: String,
        public val actualValue: String,
        public val beanName: String?,
        public val description: String,
        public val remediation: String,
    )

    public data class ClassicBridgeSection(
        public val enabled: Boolean,
        public val severity: String,
        public val detectedCount: Int,
        public val artifacts: List<ClassicBridgeArtifactView>,
    )

    public data class ClassicBridgeArtifactView(
        public val artifactId: String,
        public val coordinates: String,
        public val automaticModuleName: String,
        public val version: String?,
        public val kind: String,
        public val location: String,
    )
}
