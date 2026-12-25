package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.ClassicBridgeArtifact
import eu.grupavii.boottruth.core.ClassicBridgeDetector
import eu.grupavii.boottruth.core.LivePropertyVerifier
import eu.grupavii.boottruth.core.LiveVerificationViolation
import eu.grupavii.boottruth.core.OrphanedPropertyGuard
import eu.grupavii.boottruth.core.OrphanedPropertyViolation
import eu.grupavii.boottruth.core.RuleSeverity
import org.jspecify.annotations.Nullable
import org.springframework.boot.actuate.endpoint.Access
import org.springframework.boot.actuate.endpoint.OperationResponseBody
import org.springframework.boot.actuate.endpoint.annotation.Endpoint
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation
import org.springframework.context.ConfigurableApplicationContext
import java.time.Instant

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

    @ReadOperation
    fun diagnostics(includeLiveVerification: @Nullable Boolean? = null): BootTruthDiagnosticsDescriptor {
        val guardReport = guard.inspect(context)
        val runLiveVerification = includeLiveVerification ?: properties.liveVerification.enabled
        val liveReport = if (runLiveVerification) {
            liveVerifier.verify(context)
        } else {
            null
        }

        val classicBridgeEnabled = properties.classicBridge.enabled &&
            ClassicBridgeDetector.RULE_ID !in properties.disabledRules
        val classicBridgeReport = if (classicBridgeEnabled) {
            classicBridgeDetector.inspect(
                context = context,
                severity = properties.classicBridge.severity,
                includeTestBridges = properties.classicBridge.includeTestBridges,
            )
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

    private fun toLiveView(violation: LiveVerificationViolation): LiveVerificationViolationView =
        LiveVerificationViolationView(
            checkId = violation.checkId,
            severity = violation.severity.name,
            propertyKey = violation.propertyKey,
            expectedValue = violation.expectedValue,
            actualValue = violation.actualValue,
            beanName = violation.beanName,
            description = violation.description,
            remediation = violation.remediation,
        )

    private fun toClassicBridgeView(artifact: ClassicBridgeArtifact): ClassicBridgeArtifactView =
        ClassicBridgeArtifactView(
            artifactId = artifact.artifactId,
            coordinates = artifact.coordinates(),
            automaticModuleName = artifact.automaticModuleName,
            version = artifact.version,
            kind = artifact.kind.name,
            location = artifact.location,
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
