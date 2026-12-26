package eu.grupavii.boottruth.autofix

import tools.jackson.databind.ObjectMapper
import java.util.Locale

/**
 * Renders [AutoFixPlan] outputs as standard unified diffs (`diff`), terminal summaries (`text`),
 * PR-ready Markdown (`markdown`), or machine-readable JSON (`json`).
 */
public object AutoFixReportFormatter {

    @JvmStatic
    @JvmOverloads
    public fun format(
        plan: AutoFixPlan,
        format: String,
        objectMapper: ObjectMapper = ObjectMapper(),
    ): String = when (format.trim().lowercase(Locale.ROOT)) {
        "diff", "patch" -> formatDiff(plan)
        "text", "txt" -> formatText(plan)
        "markdown", "md" -> formatMarkdown(plan)
        "json" -> formatJson(plan, objectMapper)
        "agent-prompt", "agent" -> formatAgentPrompt(plan)
        "agent-json" -> formatAgentJson(plan, objectMapper)
        else -> throw IllegalArgumentException(
            "Unsupported BootTruth autofix format '$format'. Supported values: text, diff (patch), markdown (md), json, agent-prompt, agent-json.",
        )
    }

    @JvmStatic
    public fun formatAgentPrompt(plan: AutoFixPlan): String =
        AgentPromptFormatter.formatMarkdown(resolveAgentBrief(plan))

    @JvmStatic
    @JvmOverloads
    public fun formatAgentJson(plan: AutoFixPlan, objectMapper: ObjectMapper = ObjectMapper()): String =
        AgentPromptFormatter.formatJson(resolveAgentBrief(plan), objectMapper)

    private fun resolveAgentBrief(plan: AutoFixPlan): AgentRemediationBrief =
        plan.agentBrief ?: AgentRemediationBrief(
            projectName = plan.projectRoot.substringAfterLast('/').substringAfterLast('\\').ifBlank { "spring-boot-project" },
            buildTool = "unknown",
            deterministicPatchCount = plan.patches.sumOf { it.actions.size },
            deterministicPatchesApplied = plan.applied,
            deterministicPatchedFiles = plan.patches.map { it.relativePath },
        )

    @JvmStatic
    public fun formatDiff(plan: AutoFixPlan): String = plan.combinedUnifiedDiff()

    @JvmStatic
    public fun formatText(plan: AutoFixPlan): String = buildString {
        val mode = if (plan.applied) "APPLIED" else "DRY-RUN"
        val patchActions = plan.patches.sumOf { it.actions.size }
        appendLine("BootTruth AutoFix Plan ($mode)")
        appendLine("======================================")
        appendLine("Files to patch     : ${plan.patches.size} ($patchActions action(s))")
        appendLine("Skipped conflicts  : ${plan.skippedConflicts.size}")
        appendLine("Advisories         : ${plan.advisories.size}")

        if (plan.patches.isEmpty() && plan.advisories.isEmpty() && plan.skippedConflicts.isEmpty()) {
            appendLine()
            append("No BootTruth auto-fixes needed.")
            return@buildString
        }

        if (plan.patches.isNotEmpty()) {
            appendLine()
            appendLine("--- FILE PATCHES ---")
            for (patch in plan.patches) {
                appendLine("  * ${patch.relativePath}")
                for (action in patch.actions) {
                    appendLine("      [${action.status}] ${action.recipeId} (${action.ruleId}): ${action.summary}")
                }
            }
            appendLine()
            appendLine("--- UNIFIED DIFF ---")
            appendLine(plan.combinedUnifiedDiff())
        }

        if (plan.skippedConflicts.isNotEmpty()) {
            appendLine()
            appendLine("--- SKIPPED CONFLICTS (MANUAL REVIEW REQUIRED) ---")
            for (conflict in plan.skippedConflicts) {
                val loc = conflict.relativePath?.let { " [$it]" }.orEmpty()
                appendLine("  ! ${conflict.recipeId}$loc: ${conflict.summary}")
                appendLine("      ${conflict.reason}")
            }
        }

        if (plan.advisories.isNotEmpty()) {
            appendLine()
            appendLine("--- ADVISORIES ---")
            for (adv in plan.advisories) {
                val loc = adv.relativePath?.let { " [$it]" }.orEmpty()
                appendLine("  - ${adv.recipeId} (${adv.ruleId})$loc: ${adv.summary}")
                appendLine("      ${adv.reason}")
                if (!adv.manualSnippet.isNullOrBlank()) {
                    adv.manualSnippet.lineSequence().forEach { line ->
                        appendLine("      | $line")
                    }
                }
            }
        }
    }.trimEnd()

    @JvmStatic
    public fun formatMarkdown(plan: AutoFixPlan): String = buildString {
        val status = when {
            plan.applied -> "APPLIED"
            plan.hasApplicablePatches -> "PATCHES READY (DRY-RUN)"
            plan.skippedConflicts.isNotEmpty() || plan.advisories.isNotEmpty() -> "ADVISORIES ONLY"
            else -> "CLEAN"
        }
        val patchActions = plan.patches.sumOf { it.actions.size }
        appendLine("## BootTruth AutoFix — `$status`")
        appendLine()
        appendLine("| Category | Count |")
        appendLine("|---|---|")
        appendLine("| Files Patched | **${plan.patches.size}** ($patchActions action(s)) |")
        appendLine("| Skipped Conflicts | ${plan.skippedConflicts.size} |")
        appendLine("| Advisories | ${plan.advisories.size} |")

        if (plan.patches.isNotEmpty()) {
            appendLine()
            appendLine("### Planned File Patches")
            for (patch in plan.patches) {
                appendLine("- **${escapeCode(patch.relativePath)}**")
                for (action in patch.actions) {
                    appendLine("  - `${action.recipeId}` (`${action.ruleId}`): ${escapeText(action.summary)}")
                }
            }
            appendLine()
            appendLine("### Unified Diff Preview")
            appendLine()
            appendLine("```diff")
            appendLine(plan.combinedUnifiedDiff())
            appendLine("```")
        }

        if (plan.skippedConflicts.isNotEmpty()) {
            appendLine()
            appendLine("### Skipped Conflicts")
            for (c in plan.skippedConflicts) {
                val loc = c.relativePath?.let { " (${escapeCode(it)})" }.orEmpty()
                appendLine("- **`${c.recipeId}`**$loc: ${escapeText(c.summary)} — ${escapeText(c.reason)}")
            }
        }

        if (plan.advisories.isNotEmpty()) {
            appendLine()
            appendLine("### Advisories (Manual Action)")
            for (adv in plan.advisories) {
                val loc = adv.relativePath?.let { " (${escapeCode(it)})" }.orEmpty()
                appendLine("- **`${adv.recipeId}`** (`${adv.ruleId}`)$loc: ${escapeText(adv.summary)} — ${escapeText(adv.reason)}")
                if (!adv.manualSnippet.isNullOrBlank()) {
                    appendLine("  ```")
                    adv.manualSnippet.lineSequence().forEach { line ->
                        appendLine("  $line")
                    }
                    appendLine("  ```")
                }
            }
        }
    }.trimEnd()

    @JvmStatic
    @JvmOverloads
    public fun formatJson(plan: AutoFixPlan, objectMapper: ObjectMapper = ObjectMapper()): String {
        val dto = linkedMapOf<String, Any>(
            "applied" to plan.applied,
            "hasApplicablePatches" to plan.hasApplicablePatches,
            "summary" to mapOf(
                "filesPatched" to plan.patches.size,
                "patchActions" to plan.patches.sumOf { it.actions.size },
                "skippedConflicts" to plan.skippedConflicts.size,
                "advisories" to plan.advisories.size,
            ),
            "patches" to plan.patches.map { patch ->
                mapOf(
                    "relativePath" to patch.relativePath,
                    "unifiedDiff" to patch.unifiedDiff,
                    "actions" to patch.actions,
                )
            },
            "skippedConflicts" to plan.skippedConflicts,
            "advisories" to plan.advisories,
        )
        return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(dto)
    }

    private fun escapeCode(value: String): String {
        val cleaned = value.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace("<", "").replace(">", "")
        val maxTicks = Regex("`+").findAll(cleaned).maxOfOrNull { it.value.length } ?: 0
        val fence = "`".repeat(maxTicks + 1)
        return "$fence$cleaned$fence"
    }

    private fun escapeText(value: String): String =
        value
            .replace("\r\n", " ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("|", "\\|")
}
