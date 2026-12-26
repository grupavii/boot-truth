package eu.grupavii.boottruth.diff

import tools.jackson.databind.ObjectMapper
import java.util.Locale

public object DiffReportFormatter {

    @JvmStatic
    @JvmOverloads
    public fun format(
        report: ConditionsDiffReport,
        format: String,
        targetArtifactUri: String = "target-conditions.json",
    ): String = when (format.trim().lowercase(Locale.ROOT)) {
        "text", "txt" -> formatText(report)
        "markdown", "md" -> formatMarkdown(report)
        "json" -> formatJson(report)
        "sarif" -> formatSarif(report, targetArtifactUri)
        else -> throw IllegalArgumentException(
            "Unsupported BootTruth diff format '$format'. Supported values: text, markdown (md), json, sarif.",
        )
    }

    @JvmStatic
    @JvmOverloads
    public fun formatSarif(
        report: ConditionsDiffReport,
        targetArtifactUri: String = "target-conditions.json",
        objectMapper: ObjectMapper = ObjectMapper(),
    ): String = SarifReportFormatter.formatSingle(report, targetArtifactUri, objectMapper)

    @JvmStatic
    public fun formatFailureSummary(report: ConditionsDiffReport): String =
        "BootTruth detected Spring Boot auto-configuration drift: " +
            "${report.regressions.size} regression(s), " +
            "${report.disappeared.size} disappeared auto-configuration(s), " +
            "${report.splitWarnings.size} Boot 4 split class warning(s)."

    @JvmStatic
    public fun formatText(report: ConditionsDiffReport): String = buildString {
        appendLine("BootTruth /actuator/conditions Diff Report")
        appendLine("==========================================")
        appendLine("Regressions (Positive -> Negative) : ${report.regressions.size}")
        appendLine("Disappeared Auto-Configurations    : ${report.disappeared.size}")
        appendLine("Boot 4 Split Class Warnings        : ${report.splitWarnings.size}")
        appendLine("Newly Activated (Neg -> Positive)  : ${report.newlyActivated.size}")
        appendLine("Newly Added                        : ${report.newlyAdded.size}")
        if (report.suppressed.isNotEmpty()) {
            appendLine("Suppressed (Allowlisted)           : ${report.suppressed.size}")
        }

        appendSection("REGRESSIONS (Positive -> Negative)", report.regressions)
        appendSection("DISAPPEARED (Possible Missing Boot 4 Module)", report.disappeared)
        appendSection("BOOT 4 SPLIT CLASS WARNINGS", report.splitWarnings)
        appendSection("NEWLY ACTIVATED (Negative -> Positive)", report.newlyActivated)
        appendSection("SUPPRESSED (Allowlisted via --ignore / .boot-truth-ignore)", report.suppressed)
    }.trimEnd()

    @JvmStatic
    public fun formatMarkdown(report: ConditionsDiffReport): String = buildString {
        val status = if (report.hasRegressions) "DRIFT DETECTED" else "CLEAN"
        appendLine("## BootTruth Conditions Diff - `$status`")
        appendLine()
        appendLine("| Category | Count |")
        appendLine("|---|---|")
        appendLine("| Regressions (Positive -> Negative) | **${report.regressions.size}** |")
        appendLine("| Disappeared Auto-Configurations | **${report.disappeared.size}** |")
        appendLine("| Boot 4 Split Class Warnings | **${report.splitWarnings.size}** |")
        appendLine("| Newly Activated (Negative -> Positive) | ${report.newlyActivated.size} |")
        appendLine("| Newly Added | ${report.newlyAdded.size} |")
        if (report.suppressed.isNotEmpty()) {
            appendLine("| Suppressed (Allowlisted) | ${report.suppressed.size} |")
        }

        if (report.regressions.isNotEmpty()) {
            appendLine()
            appendLine("### Regressions (Positive -> Negative)")
            report.regressions.forEach { d ->
                val details = escapeMarkdownText(d.details.joinToString("; ").ifBlank { "Condition no longer matched" })
                appendLine("- **${escapeInlineCode(d.source)}**: $details")
            }
        }
        if (report.disappeared.isNotEmpty()) {
            appendLine()
            appendLine("### Disappeared Auto-Configurations (Check Boot 4 Modular Starters)")
            report.disappeared.forEach { d ->
                appendLine("- **${escapeInlineCode(d.source)}**: ${escapeMarkdownText(d.details.joinToString("; "))}")
            }
        }
        if (report.splitWarnings.isNotEmpty()) {
            appendLine()
            appendLine("### Boot 4 Split Class Warnings (Review Exclusions & Replacements)")
            report.splitWarnings.forEach { d ->
                appendLine("- **${escapeInlineCode(d.source)}**: ${escapeMarkdownText(d.details.joinToString("; "))}")
            }
        }
        if (report.newlyActivated.isNotEmpty()) {
            appendLine()
            appendLine("### Newly Activated (Negative -> Positive)")
            report.newlyActivated.forEach { d ->
                appendLine("- ${escapeInlineCode(d.source)}")
            }
        }
        if (report.suppressed.isNotEmpty()) {
            appendLine()
            appendLine("### Suppressed (Allowlisted)")
            report.suppressed.forEach { d ->
                appendLine("- ${escapeInlineCode(d.source)} (${escapeInlineCode(d.kind.name)})")
            }
        }
    }.trimEnd()

    @JvmStatic
    @JvmOverloads
    public fun formatJson(report: ConditionsDiffReport, objectMapper: ObjectMapper = ObjectMapper()): String =
        objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(report)

    internal fun escapeInlineCode(value: String): String {
        val singleLine = value
            .replace("\r\n", " ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace('|', '/')
            .replace("<", "")
            .replace(">", "")
        val maxTicks = Regex("`+").findAll(singleLine).maxOfOrNull { it.value.length } ?: 0
        val fence = "`".repeat(maxTicks + 1)
        val padded = if (singleLine.startsWith('`') || singleLine.endsWith('`')) " $singleLine " else singleLine
        return "$fence$padded$fence"
    }

    internal fun escapeMarkdownText(value: String): String =
        value
            .replace("\r\n", " ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("|", "\\|")
            .replace("[", "\\[")
            .replace("]", "\\]")

    internal fun escapeHtml(value: String): String =
        value
            .replace("\r\n", " ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

    private fun StringBuilder.appendSection(title: String, items: List<ConditionDrift>) {
        if (items.isEmpty()) return
        appendLine()
        appendLine("--- $title ---")
        items.forEach { item ->
            appendLine("  * ${item.source}")
            item.details.forEach { detail ->
                appendLine("      - $detail")
            }
        }
    }
}
