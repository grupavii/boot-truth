package eu.grupavii.boottruth.autofix

import eu.grupavii.boottruth.diff.ConditionDrift
import eu.grupavii.boottruth.diff.ConditionsDiffReport
import eu.grupavii.boottruth.diff.DriftKind
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitOption
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

internal data class ScannedProject(
    val projectRoot: Path,
    val configFiles: List<ProjectTextFile>,
    val buildFiles: List<ProjectTextFile>,
    val hasVersionCatalog: Boolean,
)

/**
 * Safely discovers project configuration/build files and parses external BootTruth signal reports
 * (`boot-truth-diff --format json` and `/actuator/boottruth` JSON).
 */
public object AutoFixInputs {

    private const val MAX_CONFIG_FILE_BYTES: Long = 2L * 1024L * 1024L
    private const val MAX_REPORT_FILE_BYTES: Long = 20L * 1024L * 1024L

    private val IGNORED_DIRS = setOf(
        ".git",
        ".gradle",
        ".idea",
        ".mvn",
        "build",
        "target",
        "out",
        "node_modules",
    )

    internal fun scanProject(projectRoot: Path): ScannedProject {
        require(Files.isDirectory(projectRoot)) { "Project directory does not exist: $projectRoot" }
        val realRoot = projectRoot.toAbsolutePath().normalize().toRealPath()

        val configFiles = mutableListOf<ProjectTextFile>()
        val buildFiles = mutableListOf<ProjectTextFile>()

        // Check module/project root build files first (never descend into unrelated nested test fixtures)
        for (name in listOf("build.gradle.kts", "build.gradle", "pom.xml")) {
            val candidate = realRoot.resolve(name)
            if (Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
                readBoundedFile(candidate, realRoot)?.let { content ->
                    val kind = when (name) {
                        "build.gradle.kts" -> ProjectFileKind.GRADLE_KTS
                        "build.gradle" -> ProjectFileKind.GRADLE_GROOVY
                        else -> ProjectFileKind.MAVEN_POM
                    }
                    buildFiles += ProjectTextFile(
                        path = candidate,
                        relativePath = name,
                        content = content,
                        kind = kind,
                    )
                }
            }
        }

        val hasVersionCatalog =
            Files.isRegularFile(realRoot.resolve("gradle/libs.versions.toml"), LinkOption.NOFOLLOW_LINKS) ||
                (realRoot.parent != null && Files.isRegularFile(realRoot.parent.resolve("gradle/libs.versions.toml"), LinkOption.NOFOLLOW_LINKS))

        // Discover Spring Boot application*.{yml,yaml,properties} files safely inside project root
        Files.walkFileTree(
            realRoot,
            emptySet<FileVisitOption>(),
            8,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (dir == realRoot) return FileVisitResult.CONTINUE
                    if (Files.isSymbolicLink(dir)) return FileVisitResult.SKIP_SUBTREE
                    val dirName = dir.fileName?.toString().orEmpty()
                    if (dirName in IGNORED_DIRS) return FileVisitResult.SKIP_SUBTREE
                    val relPosix = toPosixRelative(realRoot, dir)
                    if (relPosix == "src/test" || relPosix.endsWith("/src/test")) {
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (Files.isSymbolicLink(file) || !attrs.isRegularFile) {
                        return FileVisitResult.CONTINUE
                    }
                    val fileName = file.fileName?.toString().orEmpty()
                    val lower = fileName.lowercase(Locale.ROOT)
                    if (!lower.startsWith("application")) return FileVisitResult.CONTINUE
                    val kind = when {
                        lower.endsWith(".yml") || lower.endsWith(".yaml") -> ProjectFileKind.YAML
                        lower.endsWith(".properties") -> ProjectFileKind.PROPERTIES
                        else -> return FileVisitResult.CONTINUE
                    }
                    val relPath = toPosixRelative(realRoot, file)
                    val content = readBoundedFile(file, realRoot) ?: return FileVisitResult.CONTINUE
                    configFiles += ProjectTextFile(
                        path = file,
                        relativePath = relPath,
                        content = content,
                        kind = kind,
                    )
                    return FileVisitResult.CONTINUE
                }
            },
        )

        return ScannedProject(
            projectRoot = realRoot,
            configFiles = configFiles.sortedBy { it.relativePath },
            buildFiles = buildFiles.sortedBy { it.relativePath },
            hasVersionCatalog = hasVersionCatalog,
        )
    }

    @JvmStatic
    @JvmOverloads
    public fun parseDiffReport(path: Path, objectMapper: ObjectMapper = ObjectMapper()): ConditionsDiffReport {
        require(Files.isRegularFile(path)) { "Diff report JSON does not exist: $path" }
        require(Files.size(path) <= MAX_REPORT_FILE_BYTES) {
            "Diff report JSON exceeds maximum allowed size (${MAX_REPORT_FILE_BYTES / (1024 * 1024)} MB): $path"
        }
        return parseDiffReportJson(Files.readString(path, StandardCharsets.UTF_8), objectMapper)
    }

    @JvmStatic
    @JvmOverloads
    public fun parseDiffReportJson(json: String, objectMapper: ObjectMapper = ObjectMapper()): ConditionsDiffReport {
        val root = objectMapper.readTree(json)
        require(root != null && root.isObject) {
            "Invalid boot-truth-diff JSON report: root must be a JSON object."
        }
        val hasDiffFields = root.has("regressions") || root.has("disappeared") || root.has("splitWarnings")
        require(hasDiffFields) {
            "Invalid boot-truth-diff JSON report: expected 'regressions', 'disappeared', or 'splitWarnings'."
        }
        return ConditionsDiffReport(
            regressions = parseDriftArray(root.path("regressions")),
            disappeared = parseDriftArray(root.path("disappeared")),
            splitWarnings = parseDriftArray(root.path("splitWarnings")),
            newlyActivated = parseDriftArray(root.path("newlyActivated")),
            newlyAdded = parseDriftArray(root.path("newlyAdded")),
            suppressed = parseDriftArray(root.path("suppressed")),
        )
    }

    @JvmStatic
    @JvmOverloads
    public fun parseDiagnostics(path: Path, objectMapper: ObjectMapper = ObjectMapper()): BootTruthDiagnosticsInput {
        require(Files.isRegularFile(path)) { "BootTruth diagnostics JSON does not exist: $path" }
        require(Files.size(path) <= MAX_REPORT_FILE_BYTES) {
            "BootTruth diagnostics JSON exceeds maximum allowed size (${MAX_REPORT_FILE_BYTES / (1024 * 1024)} MB): $path"
        }
        return parseDiagnosticsJson(Files.readString(path, StandardCharsets.UTF_8), objectMapper)
    }

    @JvmStatic
    @JvmOverloads
    public fun parseDiagnosticsJson(json: String, objectMapper: ObjectMapper = ObjectMapper()): BootTruthDiagnosticsInput {
        val root = objectMapper.readTree(json)
        require(root != null && root.isObject) {
            "Invalid /actuator/boottruth JSON: root must be a JSON object."
        }
        val hasSection = root.has("orphanedProperties") || root.has("liveVerification") || root.has("classicBridge")
        require(hasSection) {
            "Invalid /actuator/boottruth JSON: expected 'orphanedProperties', 'liveVerification', or 'classicBridge'."
        }

        val orphaned = buildList {
            val violations = root.path("orphanedProperties").path("violations")
            if (violations.isArray) {
                for (node in violations) {
                    val ruleId = node.path("ruleId").asString("").trim()
                    if (ruleId.isEmpty()) continue
                    val props = buildList {
                        val arr = node.path("configuredProperties")
                        if (arr.isArray) arr.forEach { add(it.asString("")) }
                    }.filter { it.isNotBlank() }
                    val status = node.path("consumerStatus").asString("").trim()
                    add(OrphanedDiagnosticItem(ruleId = ruleId, configuredProperties = props, consumerStatus = status))
                }
            }
        }

        val live = buildList {
            val violations = root.path("liveVerification").path("violations")
            if (violations.isArray) {
                for (node in violations) {
                    val checkId = node.path("checkId").asString("").trim()
                    val propertyKey = node.path("propertyKey").asString("").trim()
                    if (checkId.isEmpty()) continue
                    val beanName = node.path("beanName").asString("").trim().ifEmpty { null }
                    val expectedValue = node.path("expectedValue").asString("").trim().ifEmpty { null }
                        ?.let { AutoFixSanitizer.sanitizeValueForSummary(propertyKey, it) }
                    val actualValue = node.path("actualValue").asString("").trim().ifEmpty { null }
                        ?.let { AutoFixSanitizer.sanitizeValueForSummary(propertyKey, it) }
                    add(
                        LiveDiagnosticItem(
                            checkId = checkId,
                            propertyKey = propertyKey,
                            beanName = beanName,
                            expectedValue = expectedValue,
                            actualValue = actualValue,
                        ),
                    )
                }
            }
        }

        val classicArtifacts = buildList {
            val artifacts = root.path("classicBridge").path("artifacts")
            if (artifacts.isArray) {
                for (node in artifacts) {
                    val artifactId = node.path("artifactId").asString("").trim()
                    if (artifactId.isNotEmpty()) add(artifactId)
                }
            }
        }

        return BootTruthDiagnosticsInput(
            orphanedViolations = orphaned,
            liveViolations = live,
            classicBridgeArtifacts = classicArtifacts,
        )
    }

    private fun parseDriftArray(node: JsonNode): List<ConditionDrift> {
        if (!node.isArray) return emptyList()
        return buildList {
            for (item in node) {
                val source = item.path("source").asString("").trim()
                val kindRaw = item.path("kind").asString("").trim()
                if (source.isEmpty() || kindRaw.isEmpty()) continue
                val kind = runCatching { DriftKind.valueOf(kindRaw) }.getOrNull() ?: continue
                val details = buildList {
                    val arr = item.path("details")
                    if (arr.isArray) arr.forEach { add(it.asString("")) }
                }
                add(ConditionDrift(source = source, kind = kind, details = details))
            }
        }
    }

    private fun readBoundedFile(file: Path, realRoot: Path): String? {
        val realFile = runCatching { file.toRealPath() }.getOrNull() ?: return null
        if (!realFile.startsWith(realRoot)) return null
        val size = runCatching { Files.size(realFile) }.getOrNull() ?: return null
        if (size > MAX_CONFIG_FILE_BYTES) return null
        return runCatching { Files.readString(realFile, StandardCharsets.UTF_8) }.getOrNull()
    }

    private fun toPosixRelative(root: Path, target: Path): String =
        root.relativize(target).toString().replace('\\', '/')
}
