package eu.grupavii.boottruth.diff

import tools.jackson.databind.ObjectMapper
import java.nio.charset.StandardCharsets
import java.nio.file.Path

/**
 * Generates GitHub Code Scanning–compatible SARIF 2.1.0 reports from single-service
 * [ConditionsDiffReport] and multi-service [FleetDiffReport] results.
 */
public object SarifReportFormatter {

    public const val SARIF_SCHEMA: String = "https://json.schemastore.org/sarif-2.1.0.json"
    public const val SARIF_VERSION: String = "2.1.0"
    public const val TOOL_NAME: String = "BootTruth"
    public const val TOOL_INFORMATION_URI: String = "https://github.com/grupavii/boot-truth"
    public const val HELP_URI: String = "https://github.com/grupavii/boot-truth/blob/main/TRAP_CATALOG.md"

    public const val RULE_REGRESSION: String = "BT-DIFF-001"
    public const val RULE_DISAPPEARED: String = "BT-DIFF-002"
    public const val RULE_SPLIT_WARNING: String = "BT-DIFF-003"
    public const val RULE_NEWLY_ACTIVATED: String = "BT-DIFF-004"
    public const val RULE_FLEET_SNAPSHOT_ERROR: String = "BT-DIFF-005"

    @JvmStatic
    @JvmOverloads
    public fun formatSingle(
        report: ConditionsDiffReport,
        targetArtifactUri: String = "target-conditions.json",
        objectMapper: ObjectMapper = ObjectMapper(),
    ): String {
        val normalizedUri = normalizeArtifactUri(targetArtifactUri)
        val results = mutableListOf<Map<String, Any>>()

        report.regressions.forEach { drift ->
            results += driftResult(drift, normalizedUri, serviceName = null, suppressed = false)
        }
        report.disappeared.forEach { drift ->
            results += driftResult(drift, normalizedUri, serviceName = null, suppressed = false)
        }
        report.splitWarnings.forEach { drift ->
            results += driftResult(drift, normalizedUri, serviceName = null, suppressed = false)
        }
        report.newlyActivated.forEach { drift ->
            results += driftResult(drift, normalizedUri, serviceName = null, suppressed = false)
        }
        report.suppressed.forEach { drift ->
            if (drift.kind != DriftKind.NEWLY_ADDED) {
                results += driftResult(drift, normalizedUri, serviceName = null, suppressed = true)
            }
        }

        val sarif = buildSarifDocument(results = results)
        return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(sarif)
    }

    @JvmStatic
    @JvmOverloads
    public fun formatFleet(
        report: FleetDiffReport,
        objectMapper: ObjectMapper = ObjectMapper(),
        workingDirectory: Path? = null,
    ): String {
        val results = mutableListOf<Map<String, Any>>()

        for (service in report.services) {
            val rawPath = service.targetPath ?: service.baselinePath ?: "${service.serviceName}.json"
            val uri = if (workingDirectory != null && (service.targetPath != null || service.baselinePath != null)) {
                relativeArtifactUri(Path.of(rawPath), workingDirectory)
            } else {
                normalizeArtifactUri(rawPath)
            }
            val servicePrefix = buildString {
                append("[")
                append(service.serviceName)
                if (!service.team.isNullOrBlank()) {
                    append(" / team:")
                    append(service.team)
                }
                append("] ")
            }

            if (service.status == FleetServiceStatus.MISSING_TARGET || service.status == FleetServiceStatus.ERROR) {
                val messageText = "${servicePrefix}${service.status}: ${service.errorMessage ?: "Fleet snapshot verification failed."}"
                results += mapOf(
                    "ruleId" to RULE_FLEET_SNAPSHOT_ERROR,
                    "level" to "error",
                    "message" to mapOf("text" to messageText),
                    "locations" to listOf(physicalLocation(uri)),
                    "partialFingerprints" to mapOf(
                        "primaryLocationLineHash" to fingerprint(RULE_FLEET_SNAPSHOT_ERROR, service.serviceName, service.status.name),
                    ),
                    "properties" to buildMap {
                        put("fleetName", report.fleetName)
                        put("serviceName", service.serviceName)
                        service.team?.let { put("team", it) }
                        put("status", service.status.name)
                    },
                )
                continue
            }

            val diff = service.diff ?: continue
            diff.regressions.forEach { drift ->
                results += driftResult(drift, uri, service.serviceName, suppressed = false, fleetName = report.fleetName, team = service.team)
            }
            diff.disappeared.forEach { drift ->
                results += driftResult(drift, uri, service.serviceName, suppressed = false, fleetName = report.fleetName, team = service.team)
            }
            diff.splitWarnings.forEach { drift ->
                results += driftResult(drift, uri, service.serviceName, suppressed = false, fleetName = report.fleetName, team = service.team)
            }
            diff.newlyActivated.forEach { drift ->
                results += driftResult(drift, uri, service.serviceName, suppressed = false, fleetName = report.fleetName, team = service.team)
            }
            diff.suppressed.forEach { drift ->
                if (drift.kind != DriftKind.NEWLY_ADDED) {
                    results += driftResult(drift, uri, service.serviceName, suppressed = true, fleetName = report.fleetName, team = service.team)
                }
            }
        }

        val sarif = buildSarifDocument(
            results = results,
            runProperties = mapOf(
                "fleetName" to report.fleetName,
                "baselineLabel" to report.baselineLabel,
                "targetLabel" to report.targetLabel,
                "verdict" to report.verdict,
            ),
        )
        return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(sarif)
    }

    private fun driftResult(
        drift: ConditionDrift,
        artifactUri: String,
        serviceName: String?,
        suppressed: Boolean,
        fleetName: String? = null,
        team: String? = null,
    ): Map<String, Any> {
        val ruleId = ruleIdFor(drift.kind)
        val level = levelFor(drift.kind)
        val prefix = if (serviceName != null) {
            if (!team.isNullOrBlank()) "[$serviceName / team:$team] " else "[$serviceName] "
        } else {
            ""
        }
        val detailText = drift.details.joinToString("; ").ifBlank { defaultDetailFor(drift.kind) }
        val messageText = "$prefix${drift.source}: $detailText"

        val result = linkedMapOf<String, Any>(
            "ruleId" to ruleId,
            "level" to level,
            "message" to mapOf("text" to messageText),
            "locations" to listOf(physicalLocation(artifactUri)),
            "partialFingerprints" to mapOf(
                "primaryLocationLineHash" to fingerprint(ruleId, serviceName.orEmpty(), drift.source),
            ),
        )
        if (suppressed) {
            result["suppressions"] = listOf(
                mapOf(
                    "kind" to "external",
                    "justification" to "Allowlisted via BootTruth --ignore / .boot-truth-ignore.",
                ),
            )
        }
        val props = linkedMapOf<String, Any>(
            "driftKind" to drift.kind.name,
            "autoConfiguration" to drift.source,
        )
        fleetName?.let { props["fleetName"] = it }
        serviceName?.let { props["serviceName"] = it }
        team?.let { props["team"] = it }
        result["properties"] = props
        return result
    }

    private fun buildSarifDocument(
        results: List<Map<String, Any>>,
        runProperties: Map<String, Any> = emptyMap(),
    ): Map<String, Any> {
        val driver = linkedMapOf<String, Any>(
            "name" to TOOL_NAME,
            "semanticVersion" to resolveSemanticVersion(),
            "informationUri" to TOOL_INFORMATION_URI,
            "rules" to buildRuleDescriptors(),
        )
        val run = linkedMapOf<String, Any>(
            "tool" to mapOf("driver" to driver),
            "results" to results,
        )
        if (runProperties.isNotEmpty()) {
            run["properties"] = runProperties
        }
        return linkedMapOf(
            "\$schema" to SARIF_SCHEMA,
            "version" to SARIF_VERSION,
            "runs" to listOf(run),
        )
    }

    private fun buildRuleDescriptors(): List<Map<String, Any>> = listOf(
        ruleDescriptor(
            id = RULE_REGRESSION,
            name = "AutoConfigurationRegression",
            shortDescription = "Spring Boot auto-configuration regressed from matched to negative",
            fullDescription = "An auto-configuration class that matched in the baseline /actuator/conditions snapshot backed off in the target snapshot.",
            helpText = "Inspect the unmet @Conditional condition details and verify dependencies, custom beans, or properties did not cause silent back-off.",
            level = "error",
            tags = listOf("spring-boot", "auto-configuration", "drift", "regression"),
        ),
        ruleDescriptor(
            id = RULE_DISAPPEARED,
            name = "DisappearedAutoConfiguration",
            shortDescription = "Spring Boot auto-configuration disappeared from target conditions report",
            fullDescription = "An auto-configuration class that matched in the baseline snapshot is completely absent in the target snapshot, commonly indicating a missing Spring Boot 4 modular starter JAR.",
            helpText = "Verify the corresponding Spring Boot 4 modular starter dependency is present on the classpath, or allowlist intentional removals via .boot-truth-ignore.",
            level = "error",
            tags = listOf("spring-boot", "spring-boot-4", "auto-configuration", "drift"),
        ),
        ruleDescriptor(
            id = RULE_SPLIT_WARNING,
            name = "Boot4SplitClassWarning",
            shortDescription = "Spring Boot 4 split auto-configuration exclusion or partial match warning",
            fullDescription = "A Spring Boot 3 auto-configuration class that was split into multiple classes in Spring Boot 4 has an incomplete exclusion or replacement match.",
            helpText = "Review Spring Boot 4 split replacements (such as SecurityAutoConfiguration -> ServletWebSecurityAutoConfiguration and UserDetailsServiceAutoConfiguration) and update exclusions.",
            level = "error",
            tags = listOf("spring-boot", "spring-boot-4", "security", "drift"),
        ),
        ruleDescriptor(
            id = RULE_NEWLY_ACTIVATED,
            name = "NewlyActivatedAutoConfiguration",
            shortDescription = "Spring Boot auto-configuration newly activated from negative to positive",
            fullDescription = "An auto-configuration class that previously backed off in the baseline snapshot is now active in the target snapshot (check for unexpected fallback beans such as SimpleCacheConfiguration).",
            helpText = "Confirm the newly activated auto-configuration is expected and not a silent fallback replacing a regressed provider.",
            level = "note",
            tags = listOf("spring-boot", "auto-configuration", "drift"),
        ),
        ruleDescriptor(
            id = RULE_FLEET_SNAPSHOT_ERROR,
            name = "FleetSnapshotMissingOrInvalid",
            shortDescription = "Fleet service target snapshot missing or unparseable",
            fullDescription = "A service present in the fleet baseline or manifest is missing a target snapshot or failed snapshot parsing.",
            helpText = "Ensure the service exports a valid /actuator/conditions snapshot in the target environment before cutover.",
            level = "error",
            tags = listOf("spring-boot", "fleet", "attestation"),
        ),
    )

    private fun ruleDescriptor(
        id: String,
        name: String,
        shortDescription: String,
        fullDescription: String,
        helpText: String,
        level: String,
        tags: List<String>,
    ): Map<String, Any> = linkedMapOf(
        "id" to id,
        "name" to name,
        "shortDescription" to mapOf("text" to shortDescription),
        "fullDescription" to mapOf("text" to fullDescription),
        "help" to mapOf("text" to helpText),
        "helpUri" to HELP_URI,
        "defaultConfiguration" to mapOf("level" to level),
        "properties" to mapOf("tags" to tags),
    )

    private fun physicalLocation(artifactUri: String): Map<String, Any> = mapOf(
        "physicalLocation" to mapOf(
            "artifactLocation" to mapOf("uri" to artifactUri),
            "region" to mapOf("startLine" to 1),
        ),
    )

    private fun ruleIdFor(kind: DriftKind): String = when (kind) {
        DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE -> RULE_REGRESSION
        DriftKind.DISAPPEARED_FROM_REPORT -> RULE_DISAPPEARED
        DriftKind.SPLIT_CLASS_WARNING -> RULE_SPLIT_WARNING
        DriftKind.ACTIVATED_NEGATIVE_TO_POSITIVE -> RULE_NEWLY_ACTIVATED
        DriftKind.NEWLY_ADDED -> RULE_NEWLY_ACTIVATED
    }

    private fun levelFor(kind: DriftKind): String = when (kind) {
        DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE,
        DriftKind.DISAPPEARED_FROM_REPORT,
        DriftKind.SPLIT_CLASS_WARNING -> "error"
        DriftKind.ACTIVATED_NEGATIVE_TO_POSITIVE,
        DriftKind.NEWLY_ADDED -> "note"
    }

    private fun defaultDetailFor(kind: DriftKind): String = when (kind) {
        DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE -> "Condition no longer matched in target snapshot."
        DriftKind.DISAPPEARED_FROM_REPORT -> "Absent from target snapshot."
        DriftKind.SPLIT_CLASS_WARNING -> "Spring Boot 4 split class warning."
        DriftKind.ACTIVATED_NEGATIVE_TO_POSITIVE -> "Condition newly matched in target snapshot."
        DriftKind.NEWLY_ADDED -> "Newly added in target snapshot."
    }

    internal fun normalizeArtifactUri(rawPath: String): String {
        val cleaned = rawPath.trim().replace('\\', '/')
        if (cleaned.isEmpty()) return "target-conditions.json"
        // GitHub Code Scanning prefers relative POSIX URIs without leading drive letters or slashes.
        val withoutDrive = if (cleaned.length >= 2 && cleaned[1] == ':') {
            cleaned.substring(2)
        } else {
            cleaned
        }
        return withoutDrive.trimStart('/').replace(" ", "%20").ifEmpty { "target-conditions.json" }
    }

    @JvmStatic
    public fun relativeArtifactUri(targetPath: Path, workingDirectory: Path): String =
        runCatching {
            val normalizedTarget = targetPath.toAbsolutePath().normalize()
            val normalizedWorkDir = workingDirectory.toAbsolutePath().normalize()
            if (normalizedTarget.startsWith(normalizedWorkDir)) {
                normalizeArtifactUri(normalizedWorkDir.relativize(normalizedTarget).toString())
            } else {
                normalizeArtifactUri(targetPath.toString())
            }
        }.getOrElse { normalizeArtifactUri(targetPath.toString()) }

    private fun fingerprint(ruleId: String, serviceName: String, source: String): String =
        FleetDiffEngine.sha256Hex("$ruleId|$serviceName|$source".toByteArray(StandardCharsets.UTF_8))

    private fun resolveSemanticVersion(): String {
        val raw = ConditionsDiffEngine::class.java.`package`?.implementationVersion?.trim()
        return if (!raw.isNullOrEmpty() && raw.first().isDigit()) raw else "0.0.0-dev"
    }
}
