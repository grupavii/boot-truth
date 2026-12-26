package eu.grupavii.boottruth.autofix

/**
 * Execution priority for an [AgentRemediationTask] emitted for non-deterministic
 * Spring Boot 3 -> 4 migration or `@Conditional` back-off issues.
 */
public enum class AgentTaskPriority {
    /** Active runtime failure, security/split regression, or silently ignored critical config. */
    HIGH,

    /** Advisory cleanup, build catalog update, or non-blocking warning. */
    MEDIUM,
}

/**
 * High-level classification guiding an AI coding agent or human engineer on the kind of
 * non-deterministic remediation required.
 */
public enum class AgentTaskCategory {
    CODE_REFACTOR,
    LIVE_MISMATCH,
    SPLIT_EXCLUSION,
    CONFIG_CONFLICT,
    BUILD_CATALOG,
    CLASSIC_BRIDGE_REMOVAL,
    REGRESSION_INVESTIGATION,
}

/**
 * Deterministically located read-only source, configuration, or build-file reference
 * pointing an agent directly to the relevant file and line number.
 */
public data class SourceEvidence(
    public val relativePath: String,
    public val lineNumber: Int,
    public val matchedSignal: String,
    public val snippet: String,
)

/**
 * Single actionable, grounded remediation task for a coding agent when a BootTruth issue
 * cannot be patched safely via deterministic text edits alone.
 */
public data class AgentRemediationTask @JvmOverloads constructor(
    public val taskId: String,
    public val ruleId: String,
    public val priority: AgentTaskPriority,
    public val category: AgentTaskCategory,
    public val title: String,
    public val symptom: String,
    public val evidence: List<String> = emptyList(),
    public val suspectedLocations: List<SourceEvidence> = emptyList(),
    public val recommendedSteps: List<String> = emptyList(),
    public val doNotDo: List<String> = emptyList(),
    public val referenceSnippet: String? = null,
    public val verificationSteps: List<String> = emptyList(),
)

/**
 * Harness-agnostic, prompt-injection-safe, secret-redacted remediation brief summarizing
 * every non-deterministic issue remaining after (or alongside) deterministic BootTruth patches.
 */
public data class AgentRemediationBrief @JvmOverloads constructor(
    public val schemaVersion: String = "1.0",
    public val projectName: String,
    public val buildTool: String,
    public val deterministicPatchCount: Int,
    public val deterministicPatchesApplied: Boolean,
    public val deterministicPatchedFiles: List<String> = emptyList(),
    public val globalGuardrails: List<String> = emptyList(),
    public val tasks: List<AgentRemediationTask> = emptyList(),
) {
    public val hasTasks: Boolean get() = tasks.isNotEmpty()
}
