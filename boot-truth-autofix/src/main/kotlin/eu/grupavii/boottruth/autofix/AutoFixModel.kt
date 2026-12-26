package eu.grupavii.boottruth.autofix

import eu.grupavii.boottruth.diff.ConditionsDiffReport
import java.nio.file.Path

/**
 * Confidence classification controlling whether a remediation is applied automatically by default,
 * requires explicit build-file opt-in, or is emitted strictly as an advisory code snippet.
 */
enum class FixConfidence {
    /** Deterministic 1:1 YAML / `.properties` migration or guard pin (enabled by default). */
    SAFE_AUTO,

    /** Deterministic `build.gradle(.kts)` / `pom.xml` dependency patch (opt-in via `--include-build-files`). */
    BUILD_PATCH,

    /** Code-level or ambiguous refactor — never auto-edited, reported with an actionable snippet. */
    ADVISORY_ONLY,
}

enum class FixStatus {
    READY,
    APPLIED,
    SKIPPED_CONFLICT,
    ADVISORY,
}

data class FixAction @JvmOverloads constructor(
    val recipeId: String,
    val ruleId: String,
    val confidence: FixConfidence,
    val status: FixStatus,
    val relativePath: String?,
    val summary: String,
    val reason: String,
    val manualSnippet: String? = null,
)

data class FilePatch(
    val relativePath: String,
    val originalContent: String,
    val patchedContent: String,
    val unifiedDiff: String,
    val actions: List<FixAction>,
) {
    val hasChanges: Boolean get() = originalContent != patchedContent
}

data class AutoFixPlan(
    val projectRoot: String,
    val applied: Boolean,
    val patches: List<FilePatch>,
    val advisories: List<FixAction>,
    val skippedConflicts: List<FixAction>,
) {
    val hasApplicablePatches: Boolean get() = patches.any { it.hasChanges }
    val totalActions: Int get() = patches.sumOf { it.actions.size } + advisories.size + skippedConflicts.size

    fun combinedUnifiedDiff(): String =
        patches.filter { it.hasChanges }.joinToString(separator = "\n") { it.unifiedDiff }
}

data class AutoFixOptions @JvmOverloads constructor(
    val includeBuildFiles: Boolean = false,
    val apply: Boolean = false,
    val enabledRecipeIds: Set<String> = emptySet(),
    val excludedRecipeIds: Set<String> = emptySet(),
    val optInRecipeIds: Set<String> = emptySet(),
)

/**
 * Parsed diagnostics from `/actuator/boottruth` JSON output (or compatible JSON exports).
 */
data class BootTruthDiagnosticsInput(
    val orphanedViolations: List<OrphanedDiagnosticItem> = emptyList(),
    val liveViolations: List<LiveDiagnosticItem> = emptyList(),
    val classicBridgeArtifacts: List<String> = emptyList(),
)

data class OrphanedDiagnosticItem(
    val ruleId: String,
    val configuredProperties: List<String>,
    val consumerStatus: String,
)

data class LiveDiagnosticItem(
    val checkId: String,
    val propertyKey: String,
    val beanName: String? = null,
)

/**
 * Signal bundle provided to [FixRecipe] implementations during a single [AutoFixEngine.plan] run.
 */
data class AutoFixContext(
    val projectRoot: Path,
    val options: AutoFixOptions,
    val configFiles: List<ProjectTextFile>,
    val buildFiles: List<ProjectTextFile>,
    val hasVersionCatalog: Boolean,
    val diffReport: ConditionsDiffReport? = null,
    val diagnostics: BootTruthDiagnosticsInput? = null,
)

data class ProjectTextFile(
    val path: Path,
    val relativePath: String,
    val content: String,
    val kind: ProjectFileKind,
)

enum class ProjectFileKind {
    YAML,
    PROPERTIES,
    GRADLE_KTS,
    GRADLE_GROOVY,
    MAVEN_POM,
}

/**
 * Extensible SPI for deterministic BootTruth auto-remediation recipes.
 */
interface FixRecipe {
    val id: String
    val ruleId: String
    val confidence: FixConfidence
    val optInOnly: Boolean
        get() = false
    val description: String

    fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext)
}

/**
 * Mutable in-memory file buffer shared across recipes so multiple recipes targeting the same
 * `application.yml` or `build.gradle.kts` compose cleanly into a single unified diff.
 */
class MutableFixWorkspace(
    initialFiles: List<ProjectTextFile>,
) {
    private val originals = linkedMapOf<String, ProjectTextFile>()
    private val currentContents = linkedMapOf<String, String>()
    private val fileActions = linkedMapOf<String, MutableList<FixAction>>()
    private val _advisories = mutableListOf<FixAction>()
    private val _skippedConflicts = mutableListOf<FixAction>()

    init {
        for (file in initialFiles) {
            originals[file.relativePath] = file
            currentContents[file.relativePath] = file.content
        }
    }

    fun filesOfKind(vararg kinds: ProjectFileKind): List<ProjectTextFile> {
        val kindSet = kinds.toSet()
        return originals.values
            .filter { it.kind in kindSet }
            .map { file -> file.copy(content = currentContents.getValue(file.relativePath)) }
    }

    fun currentContent(relativePath: String): String =
        currentContents[relativePath]
            ?: throw IllegalArgumentException("Unknown workspace file: $relativePath")

    fun updateFile(relativePath: String, newContent: String, action: FixAction) {
        require(relativePath in originals) { "Unknown workspace file: $relativePath" }
        currentContents[relativePath] = newContent
        fileActions.computeIfAbsent(relativePath) { mutableListOf() }.add(action)
    }

    fun recordAdvisory(action: FixAction) {
        _advisories += action
    }

    fun recordConflict(action: FixAction) {
        _skippedConflicts += action
    }

    internal fun buildPatches(): List<FilePatch> =
        originals.values.mapNotNull { original ->
            val current = currentContents.getValue(original.relativePath)
            val actions = fileActions[original.relativePath].orEmpty()
            if (current == original.content || actions.isEmpty()) {
                null
            } else {
                FilePatch(
                    relativePath = original.relativePath,
                    originalContent = original.content,
                    patchedContent = current,
                    unifiedDiff = UnifiedDiffGenerator.generate(
                        relativePath = original.relativePath,
                        originalText = original.content,
                        patchedText = current,
                    ),
                    actions = actions.toList(),
                )
            }
        }

    internal fun advisories(): List<FixAction> = _advisories.toList()
    internal fun skippedConflicts(): List<FixAction> = _skippedConflicts.toList()
    internal fun resolveOriginalPath(relativePath: String): Path = originals.getValue(relativePath).path
}
