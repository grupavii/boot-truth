package eu.grupavii.boottruth.diff

import tools.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.util.HexFormat
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.nameWithoutExtension

enum class FleetServiceStatus {
    CLEAN,
    DRIFT_DETECTED,
    MISSING_TARGET,
    NEW_SERVICE,
    ERROR,
}

data class FleetServiceSpec(
    val name: String,
    val baselinePath: Path?,
    val targetPath: Path?,
    val team: String? = null,
    val ignorePatterns: List<String> = emptyList(),
    val ignoreFile: Path? = null,
)

data class FleetManifest(
    val fleetName: String = "default-fleet",
    val baselineLabel: String = "baseline",
    val targetLabel: String = "target",
    val services: List<FleetServiceSpec>,
)

data class FleetServiceResult(
    val serviceName: String,
    val team: String? = null,
    val status: FleetServiceStatus,
    val baselinePath: String? = null,
    val targetPath: String? = null,
    val baselineSha256: String? = null,
    val targetSha256: String? = null,
    val diff: ConditionsDiffReport? = null,
    val errorMessage: String? = null,
) {
    val hasRegressions: Boolean
        get() = status == FleetServiceStatus.DRIFT_DETECTED ||
            status == FleetServiceStatus.MISSING_TARGET ||
            status == FleetServiceStatus.ERROR
}

data class FleetSummary(
    val totalServices: Int,
    val cleanServices: Int,
    val driftedServices: Int,
    val missingTargetServices: Int,
    val newServices: Int,
    val errorServices: Int,
    val totalRegressions: Int,
    val totalDisappeared: Int,
    val totalSplitWarnings: Int,
    val totalNewlyActivated: Int,
    val totalNewlyAdded: Int,
    val totalSuppressed: Int,
)

data class FleetHotspot(
    val source: String,
    val kind: DriftKind,
    val affectedServices: List<String>,
    val starterHint: String? = null,
)

data class FleetDiffReport(
    val schemaVersion: String = "1.0",
    val fleetName: String,
    val baselineLabel: String,
    val targetLabel: String,
    val generatedAt: String,
    val toolVersion: String,
    val normalizeBoot3ToBoot4Packages: Boolean,
    val verdict: String,
    val summary: FleetSummary,
    val hotspots: List<FleetHotspot>,
    val services: List<FleetServiceResult>,
) {
    val hasRegressions: Boolean
        get() = summary.driftedServices > 0 || summary.missingTargetServices > 0 || summary.errorServices > 0
}

data class FleetAttestationServiceRecord(
    val serviceName: String,
    val team: String? = null,
    val status: FleetServiceStatus,
    val baselinePath: String? = null,
    val baselineSha256: String? = null,
    val targetPath: String? = null,
    val targetSha256: String? = null,
    val regressionCount: Int,
    val disappearedCount: Int,
    val splitWarningCount: Int,
    val newlyActivatedCount: Int,
    val newlyAddedCount: Int,
    val suppressedCount: Int,
    val errorMessage: String? = null,
    val diff: ConditionsDiffReport? = null,
)

data class FleetAttestationPayload(
    val schemaVersion: String = "1.0",
    val predicateType: String = ATTESTATION_PREDICATE_TYPE,
    val fleetName: String,
    val baselineLabel: String,
    val targetLabel: String,
    val generatedAt: String,
    val toolVersion: String,
    val normalizeBoot3ToBoot4Packages: Boolean,
    val verdict: String,
    val summary: FleetSummary,
    val hotspots: List<FleetHotspot>,
    val services: List<FleetAttestationServiceRecord>,
) {
    companion object {
        const val ATTESTATION_PREDICATE_TYPE: String = "https://grupavii.eu/boottruth/fleet-attestation/v1"
    }
}

data class FleetAttestationDocument(
    val schemaVersion: String,
    val predicateType: String,
    val reportSha256: String,
    val payload: FleetAttestationPayload,
)

/**
 * Multi-service `/actuator/conditions` fleet diff aggregator for platform teams
 * running staging -> prod drift checks or Spring Boot 3 -> 4 fleet cutover gates.
 */
class FleetDiffEngine @JvmOverloads constructor(
    private val normalizeBoot3ToBoot4Packages: Boolean = true,
    private val globalIgnoreRules: DriftIgnoreRules = DriftIgnoreRules.EMPTY,
    private val clock: Clock = Clock.systemUTC(),
    private val parser: ActuatorConditionsParser = ActuatorConditionsParser(),
) {

    fun diffDirectories(
        baselineDir: Path,
        targetDir: Path,
        fleetName: String = "default-fleet",
        baselineLabel: String = baselineDir.fileName?.toString() ?: "baseline",
        targetLabel: String = targetDir.fileName?.toString() ?: "target",
    ): FleetDiffReport {
        require(Files.isDirectory(baselineDir)) { "Baseline directory does not exist: $baselineDir" }
        require(Files.isDirectory(targetDir)) { "Target directory does not exist: $targetDir" }

        val baselineFiles = listJsonSnapshots(baselineDir)
        val targetFiles = listJsonSnapshots(targetDir)
        val allNames = (baselineFiles.keys + targetFiles.keys).sorted()

        val specs = allNames.map { name ->
            FleetServiceSpec(
                name = name,
                baselinePath = baselineFiles[name],
                targetPath = targetFiles[name],
            )
        }
        return diffServices(
            specs = specs,
            fleetName = fleetName,
            baselineLabel = baselineLabel,
            targetLabel = targetLabel,
        )
    }

    fun diffManifest(
        manifestPath: Path,
        fleetNameOverride: String? = null,
        baselineLabelOverride: String? = null,
        targetLabelOverride: String? = null,
    ): FleetDiffReport {
        val manifest = parseManifest(manifestPath)
        return diffServices(
            specs = manifest.services,
            fleetName = fleetNameOverride ?: manifest.fleetName,
            baselineLabel = baselineLabelOverride ?: manifest.baselineLabel,
            targetLabel = targetLabelOverride ?: manifest.targetLabel,
        )
    }

    fun diffServices(
        specs: List<FleetServiceSpec>,
        fleetName: String = "default-fleet",
        baselineLabel: String = "baseline",
        targetLabel: String = "target",
    ): FleetDiffReport {
        val results = specs.sortedBy { it.name }.map { spec -> evaluateService(spec) }

        val cleanCount = results.count { it.status == FleetServiceStatus.CLEAN }
        val driftedCount = results.count { it.status == FleetServiceStatus.DRIFT_DETECTED }
        val missingTargetCount = results.count { it.status == FleetServiceStatus.MISSING_TARGET }
        val newServiceCount = results.count { it.status == FleetServiceStatus.NEW_SERVICE }
        val errorCount = results.count { it.status == FleetServiceStatus.ERROR }

        val summary = FleetSummary(
            totalServices = results.size,
            cleanServices = cleanCount,
            driftedServices = driftedCount,
            missingTargetServices = missingTargetCount,
            newServices = newServiceCount,
            errorServices = errorCount,
            totalRegressions = results.sumOf { it.diff?.regressions?.size ?: 0 },
            totalDisappeared = results.sumOf { it.diff?.disappeared?.size ?: 0 },
            totalSplitWarnings = results.sumOf { it.diff?.splitWarnings?.size ?: 0 },
            totalNewlyActivated = results.sumOf { it.diff?.newlyActivated?.size ?: 0 },
            totalNewlyAdded = results.sumOf { it.diff?.newlyAdded?.size ?: 0 },
            totalSuppressed = results.sumOf { it.diff?.suppressed?.size ?: 0 },
        )

        val hotspots = computeHotspots(results)
        val hasRegressions = driftedCount > 0 || missingTargetCount > 0 || errorCount > 0

        return FleetDiffReport(
            fleetName = fleetName,
            baselineLabel = baselineLabel,
            targetLabel = targetLabel,
            generatedAt = Instant.now(clock).toString(),
            toolVersion = ConditionsDiffEngine::class.java.`package`?.implementationVersion ?: "dev",
            normalizeBoot3ToBoot4Packages = normalizeBoot3ToBoot4Packages,
            verdict = if (hasRegressions) "FAIL" else "PASS",
            summary = summary,
            hotspots = hotspots,
            services = results,
        )
    }

    private fun evaluateService(spec: FleetServiceSpec): FleetServiceResult {
        val basePath = spec.baselinePath
        val targetPath = spec.targetPath

        if (basePath == null && targetPath != null) {
            if (!Files.isRegularFile(targetPath)) {
                return FleetServiceResult(
                    serviceName = spec.name,
                    team = spec.team,
                    status = FleetServiceStatus.ERROR,
                    targetPath = targetPath.toString(),
                    errorMessage = "Target snapshot does not exist: $targetPath",
                )
            }
            return FleetServiceResult(
                serviceName = spec.name,
                team = spec.team,
                status = FleetServiceStatus.NEW_SERVICE,
                targetPath = targetPath.toString(),
                targetSha256 = sha256OfFile(targetPath),
            )
        }

        if (basePath != null && targetPath == null) {
            val baseSha = if (Files.isRegularFile(basePath)) sha256OfFile(basePath) else null
            return FleetServiceResult(
                serviceName = spec.name,
                team = spec.team,
                status = FleetServiceStatus.MISSING_TARGET,
                baselinePath = basePath.toString(),
                baselineSha256 = baseSha,
                errorMessage = "Baseline snapshot exists without a matching target snapshot.",
            )
        }

        if (basePath == null || targetPath == null) {
            return FleetServiceResult(
                serviceName = spec.name,
                team = spec.team,
                status = FleetServiceStatus.ERROR,
                errorMessage = "Service '${spec.name}' has neither baseline nor target snapshot configured.",
            )
        }

        if (!Files.isRegularFile(basePath)) {
            return FleetServiceResult(
                serviceName = spec.name,
                team = spec.team,
                status = FleetServiceStatus.ERROR,
                baselinePath = basePath.toString(),
                targetPath = targetPath.toString(),
                errorMessage = "Baseline snapshot does not exist: $basePath",
            )
        }
        if (!Files.isRegularFile(targetPath)) {
            return FleetServiceResult(
                serviceName = spec.name,
                team = spec.team,
                status = FleetServiceStatus.MISSING_TARGET,
                baselinePath = basePath.toString(),
                targetPath = targetPath.toString(),
                baselineSha256 = sha256OfFile(basePath),
                errorMessage = "Target snapshot does not exist: $targetPath",
            )
        }

        val baselineSha = sha256OfFile(basePath)
        val targetSha = sha256OfFile(targetPath)

        val serviceIgnoreRules = try {
            var rules = globalIgnoreRules
            if (spec.ignoreFile != null) {
                if (!Files.isRegularFile(spec.ignoreFile)) {
                    return FleetServiceResult(
                        serviceName = spec.name,
                        team = spec.team,
                        status = FleetServiceStatus.ERROR,
                        baselinePath = basePath.toString(),
                        targetPath = targetPath.toString(),
                        baselineSha256 = baselineSha,
                        targetSha256 = targetSha,
                        errorMessage = "Service ignore file does not exist: ${spec.ignoreFile}",
                    )
                }
                rules += DriftIgnoreRules.fromFile(spec.ignoreFile)
            }
            if (spec.ignorePatterns.isNotEmpty()) {
                rules += DriftIgnoreRules.fromPatterns(spec.ignorePatterns)
            }
            rules
        } catch (ex: Exception) {
            return FleetServiceResult(
                serviceName = spec.name,
                team = spec.team,
                status = FleetServiceStatus.ERROR,
                baselinePath = basePath.toString(),
                targetPath = targetPath.toString(),
                baselineSha256 = baselineSha,
                targetSha256 = targetSha,
                errorMessage = "Failed to load ignore rules: ${ex.message}",
            )
        }

        val baseline = try {
            parser.parse(basePath)
        } catch (ex: Exception) {
            return FleetServiceResult(
                serviceName = spec.name,
                team = spec.team,
                status = FleetServiceStatus.ERROR,
                baselinePath = basePath.toString(),
                targetPath = targetPath.toString(),
                baselineSha256 = baselineSha,
                targetSha256 = targetSha,
                errorMessage = "Failed to parse baseline snapshot: ${ex.message}",
            )
        }

        val target = try {
            parser.parse(targetPath)
        } catch (ex: Exception) {
            return FleetServiceResult(
                serviceName = spec.name,
                team = spec.team,
                status = FleetServiceStatus.ERROR,
                baselinePath = basePath.toString(),
                targetPath = targetPath.toString(),
                baselineSha256 = baselineSha,
                targetSha256 = targetSha,
                errorMessage = "Failed to parse target snapshot: ${ex.message}",
            )
        }

        val report = ConditionsDiffEngine(
            normalizeBoot3ToBoot4Packages = normalizeBoot3ToBoot4Packages,
            ignoreRules = serviceIgnoreRules,
        ).diff(baseline, target)

        val status = if (report.hasRegressions) FleetServiceStatus.DRIFT_DETECTED else FleetServiceStatus.CLEAN
        return FleetServiceResult(
            serviceName = spec.name,
            team = spec.team,
            status = status,
            baselinePath = basePath.toString(),
            targetPath = targetPath.toString(),
            baselineSha256 = baselineSha,
            targetSha256 = targetSha,
            diff = report,
        )
    }

    private fun computeHotspots(results: List<FleetServiceResult>): List<FleetHotspot> {
        val grouped = linkedMapOf<Pair<String, DriftKind>, MutableSet<String>>()
        for (result in results) {
            val diff = result.diff ?: continue
            val blockingDrifts = diff.regressions + diff.disappeared + diff.splitWarnings
            for (drift in blockingDrifts) {
                val key = drift.source to drift.kind
                grouped.computeIfAbsent(key) { linkedSetOf() }.add(result.serviceName)
            }
        }
        return grouped.entries
            .map { (key, services) ->
                val (source, kind) = key
                FleetHotspot(
                    source = source,
                    kind = kind,
                    affectedServices = services.sorted(),
                    starterHint = if (kind == DriftKind.DISAPPEARED_FROM_REPORT) {
                        Boot3To4PackageMap.starterHintFor(source)
                    } else {
                        null
                    },
                )
            }
            .sortedWith(
                compareByDescending<FleetHotspot> { it.affectedServices.size }
                    .thenBy { it.kind.ordinal }
                    .thenBy { it.source },
            )
    }

    private fun listJsonSnapshots(dir: Path): Map<String, Path> {
        val result = linkedMapOf<String, Path>()
        Files.list(dir).use { stream ->
            stream
                .filter { it.isRegularFile() && it.extension.equals("json", ignoreCase = true) }
                .sorted()
                .forEach { file ->
                    result[file.nameWithoutExtension] = file
                }
        }
        return result
    }

    companion object {
        @JvmStatic
        fun parseManifest(manifestPath: Path, objectMapper: ObjectMapper = ObjectMapper()): FleetManifest {
            require(Files.isRegularFile(manifestPath)) { "Fleet manifest does not exist: $manifestPath" }
            val baseDir = manifestPath.toAbsolutePath().normalize().parent
            val root = objectMapper.readTree(Files.readString(manifestPath))
            require(root.isObject) { "Fleet manifest must be a JSON object: $manifestPath" }

            val fleetName = root.path("fleetName").asString("").trim().ifEmpty { "default-fleet" }
            val baselineLabel = root.path("baselineLabel").asString("").trim().ifEmpty { "baseline" }
            val targetLabel = root.path("targetLabel").asString("").trim().ifEmpty { "target" }
            val servicesNode = root.path("services")
            require(servicesNode.isArray) { "Fleet manifest must contain a 'services' array: $manifestPath" }

            val specs = buildList {
                servicesNode.forEachIndexed { idx, node ->
                    val name = node.path("name").asString("").trim()
                    require(name.isNotEmpty()) { "Fleet manifest service[$idx] is missing a non-empty 'name'." }
                    val team = node.path("team").asString("").trim().ifEmpty { null }
                    val baselineRaw = node.path("baseline").asString("").trim().ifEmpty { null }
                    val targetRaw = node.path("target").asString("").trim().ifEmpty { null }
                    val ignoreFileRaw = node.path("ignoreFile").asString("").trim().ifEmpty { null }
                    val ignorePatterns = buildList {
                        val arr = node.path("ignorePatterns")
                        if (arr.isArray) {
                            arr.forEach { item ->
                                val v = item.asString("").trim()
                                if (v.isNotEmpty()) add(v)
                            }
                        }
                    }
                    add(
                        FleetServiceSpec(
                            name = name,
                            baselinePath = baselineRaw?.let { resolveRelative(baseDir, it) },
                            targetPath = targetRaw?.let { resolveRelative(baseDir, it) },
                            team = team,
                            ignorePatterns = ignorePatterns,
                            ignoreFile = ignoreFileRaw?.let { resolveRelative(baseDir, it) },
                        ),
                    )
                }
            }
            return FleetManifest(
                fleetName = fleetName,
                baselineLabel = baselineLabel,
                targetLabel = targetLabel,
                services = specs,
            )
        }

        @JvmStatic
        fun buildAttestation(
            report: FleetDiffReport,
            objectMapper: ObjectMapper = ObjectMapper(),
        ): FleetAttestationDocument {
            val payload = FleetAttestationPayload(
                schemaVersion = report.schemaVersion,
                predicateType = FleetAttestationPayload.ATTESTATION_PREDICATE_TYPE,
                fleetName = report.fleetName,
                baselineLabel = report.baselineLabel,
                targetLabel = report.targetLabel,
                generatedAt = report.generatedAt,
                toolVersion = report.toolVersion,
                normalizeBoot3ToBoot4Packages = report.normalizeBoot3ToBoot4Packages,
                verdict = report.verdict,
                summary = report.summary,
                hotspots = report.hotspots,
                services = report.services.map { svc ->
                    FleetAttestationServiceRecord(
                        serviceName = svc.serviceName,
                        team = svc.team,
                        status = svc.status,
                        baselinePath = svc.baselinePath,
                        baselineSha256 = svc.baselineSha256,
                        targetPath = svc.targetPath,
                        targetSha256 = svc.targetSha256,
                        regressionCount = svc.diff?.regressions?.size ?: 0,
                        disappearedCount = svc.diff?.disappeared?.size ?: 0,
                        splitWarningCount = svc.diff?.splitWarnings?.size ?: 0,
                        newlyActivatedCount = svc.diff?.newlyActivated?.size ?: 0,
                        newlyAddedCount = svc.diff?.newlyAdded?.size ?: 0,
                        suppressedCount = svc.diff?.suppressed?.size ?: 0,
                        errorMessage = svc.errorMessage,
                        diff = svc.diff,
                    )
                },
            )
            val canonicalJson = objectMapper.writeValueAsString(payload)
            val reportSha256 = sha256Hex(canonicalJson.toByteArray(Charsets.UTF_8))
            return FleetAttestationDocument(
                schemaVersion = payload.schemaVersion,
                predicateType = payload.predicateType,
                reportSha256 = reportSha256,
                payload = payload,
            )
        }

        internal fun sha256OfFile(path: Path): String = sha256Hex(Files.readAllBytes(path))

        internal fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return HexFormat.of().formatHex(digest)
        }

        private fun resolveRelative(baseDir: Path?, rawPath: String): Path {
            val p = Path.of(rawPath)
            return if (p.isAbsolute || baseDir == null) p else baseDir.resolve(p).normalize()
        }
    }
}
