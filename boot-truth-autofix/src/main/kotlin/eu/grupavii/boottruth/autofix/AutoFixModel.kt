package eu.grupavii.boottruth.autofix

import eu.grupavii.boottruth.diff.ConditionsDiffReport
import java.nio.file.Path

/**
 * Confidence classification controlling whether a remediation is applied automatically by default,
 * requires explicit build-file opt-in, or is emitted strictly as an advisory code snippet.
 */
public enum class FixConfidence {
    /** Deterministic 1:1 YAML / `.properties` migration or guard pin (enabled by default). */
    SAFE_AUTO,

    /** Deterministic `build.gradle(.kts)` / `pom.xml` dependency patch (opt-in via `--include-build-files`). */
    BUILD_PATCH,

    /** Code-level or ambiguous refactor — never auto-edited, reported with an actionable snippet. */
    ADVISORY_ONLY,
}

public enum class FixStatus {
    READY,
    APPLIED,
    SKIPPED_CONFLICT,
    ADVISORY,
}

public data class FixAction @JvmOverloads constructor(
    public val recipeId: String,
    public val ruleId: String,
    public val confidence: FixConfidence,
    public val status: FixStatus,
    public val relativePath: String?,
    public val summary: String,
    public val reason: String,
    public val manualSnippet: String? = null,
)

public data class FilePatch(
    public val relativePath: String,
    public val originalContent: String,
    public val patchedContent: String,
    public val unifiedDiff: String,
    public val actions: List<FixAction>,
) {
    public val hasChanges: Boolean get() = originalContent != patchedContent
}

public data class AutoFixPlan @JvmOverloads constructor(
    public val projectRoot: String,
    public val applied: Boolean,
    public val patches: List<FilePatch>,
    public val advisories: List<FixAction>,
    public val skippedConflicts: List<FixAction>,
    public val agentBrief: AgentRemediationBrief? = null,
) {
    public val hasApplicablePatches: Boolean get() = patches.any { it.hasChanges }
    public val hasAgentTasks: Boolean get() = agentBrief?.hasTasks == true
    public val totalActions: Int get() = patches.sumOf { it.actions.size } + advisories.size + skippedConflicts.size

    public fun combinedUnifiedDiff(): String =
        patches.filter { it.hasChanges }.joinToString(separator = "\n") { it.unifiedDiff }
}

public data class AutoFixOptions @JvmOverloads constructor(
    public val includeBuildFiles: Boolean = false,
    public val apply: Boolean = false,
    public val enabledRecipeIds: Set<String> = emptySet(),
    public val excludedRecipeIds: Set<String> = emptySet(),
    public val optInRecipeIds: Set<String> = emptySet(),
) {
    public class Builder internal constructor() {
        private var includeBuildFiles: Boolean = false
        private var apply: Boolean = false
        private val enabledRecipeIds: MutableSet<String> = linkedSetOf()
        private val excludedRecipeIds: MutableSet<String> = linkedSetOf()
        private val optInRecipeIds: MutableSet<String> = linkedSetOf()

        public fun includeBuildFiles(include: Boolean): Builder = apply { this.includeBuildFiles = include }
        public fun apply(apply: Boolean): Builder = apply { this.apply = apply }
        public fun enableRecipe(recipeId: String): Builder = apply { enabledRecipeIds += recipeId }
        public fun excludeRecipe(recipeId: String): Builder = apply { excludedRecipeIds += recipeId }
        public fun optInRecipe(recipeId: String): Builder = apply { optInRecipeIds += recipeId }

        public fun build(): AutoFixOptions = AutoFixOptions(
            includeBuildFiles = includeBuildFiles,
            apply = apply,
            enabledRecipeIds = enabledRecipeIds.toSet(),
            excludedRecipeIds = excludedRecipeIds.toSet(),
            optInRecipeIds = optInRecipeIds.toSet(),
        )
    }

    public companion object {
        @JvmStatic
        public fun builder(): Builder = Builder()
    }
}

/**
 * Parsed diagnostics from `/actuator/boottruth` JSON output (or compatible JSON exports).
 */
public data class BootTruthDiagnosticsInput @JvmOverloads constructor(
    public val orphanedViolations: List<OrphanedDiagnosticItem> = emptyList(),
    public val liveViolations: List<LiveDiagnosticItem> = emptyList(),
    public val classicBridgeArtifacts: List<String> = emptyList(),
)

public data class OrphanedDiagnosticItem(
    public val ruleId: String,
    public val configuredProperties: List<String>,
    public val consumerStatus: String,
)

public data class LiveDiagnosticItem @JvmOverloads constructor(
    public val checkId: String,
    public val propertyKey: String,
    public val beanName: String? = null,
    public val expectedValue: String? = null,
    public val actualValue: String? = null,
)

/**
 * Signal bundle provided to [FixRecipe] implementations during a single [AutoFixEngine.plan] run.
 */
public data class AutoFixContext @JvmOverloads constructor(
    public val projectRoot: Path,
    public val options: AutoFixOptions,
    public val configFiles: List<ProjectTextFile>,
    public val buildFiles: List<ProjectTextFile>,
    public val hasVersionCatalog: Boolean,
    public val diffReport: ConditionsDiffReport? = null,
    public val diagnostics: BootTruthDiagnosticsInput? = null,
)

public data class ProjectTextFile(
    public val path: Path,
    public val relativePath: String,
    public val content: String,
    public val kind: ProjectFileKind,
)

public enum class ProjectFileKind {
    YAML,
    PROPERTIES,
    GRADLE_KTS,
    GRADLE_GROOVY,
    MAVEN_POM,
}

/**
 * Extensible SPI for deterministic BootTruth auto-remediation recipes.
 */
public interface FixRecipe {
    public val id: String
    public val ruleId: String
    public val confidence: FixConfidence
    public val optInOnly: Boolean
        get() = false
    public val description: String

    public fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext)
}

/**
 * Mutable in-memory file buffer shared across recipes so multiple recipes targeting the same
 * `application.yml` or `build.gradle.kts` compose cleanly into a single unified diff.
 */
public class MutableFixWorkspace(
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

    public fun filesOfKind(vararg kinds: ProjectFileKind): List<ProjectTextFile> {
        val kindSet = kinds.toSet()
        return originals.values
            .filter { it.kind in kindSet }
            .map { file -> file.copy(content = currentContents.getValue(file.relativePath)) }
    }

    public fun currentContent(relativePath: String): String =
        currentContents[relativePath]
            ?: throw IllegalArgumentException("Unknown workspace file: $relativePath")

    public fun updateFile(relativePath: String, newContent: String, action: FixAction) {
        require(relativePath in originals) { "Unknown workspace file: $relativePath" }
        currentContents[relativePath] = newContent
        fileActions.computeIfAbsent(relativePath) { mutableListOf() }.add(action)
    }

    public fun recordAdvisory(action: FixAction) {
        _advisories += action
    }

    public fun recordConflict(action: FixAction) {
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
