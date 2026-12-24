package eu.grupavii.boottruth.diff

import tools.jackson.databind.ObjectMapper

object FleetReportFormatter {

    fun format(report: FleetDiffReport, format: String): String = when (format.trim().lowercase()) {
        "text", "txt" -> formatText(report)
        "markdown", "md" -> formatMarkdown(report)
        "json" -> formatJson(report)
        "attestation" -> formatAttestationJson(report)
        "sarif" -> formatSarif(report)
        else -> throw IllegalArgumentException(
            "Unsupported BootTruth fleet diff format '$format'. Supported values: text, markdown (md), json, attestation, sarif.",
        )
    }

    fun formatSarif(report: FleetDiffReport, objectMapper: ObjectMapper = ObjectMapper()): String =
        SarifReportFormatter.formatFleet(report, objectMapper)

    fun formatText(report: FleetDiffReport): String = buildString {
        appendLine("BootTruth Fleet Conditions Diff Report - ${report.verdict}")
        appendLine("=====================================================")
        appendLine("Fleet              : ${report.fleetName}")
        appendLine("Comparison         : ${report.baselineLabel} -> ${report.targetLabel}")
        appendLine("Generated At (UTC) : ${report.generatedAt}")
        appendLine(
            "Services           : ${report.summary.totalServices} total " +
                "(${report.summary.cleanServices} clean, " +
                "${report.summary.driftedServices} drifted, " +
                "${report.summary.missingTargetServices} missing target, " +
                "${report.summary.newServices} new, " +
                "${report.summary.errorServices} error)",
        )
        appendLine(
            "Total Drift Counts : ${report.summary.totalRegressions} regression(s), " +
                "${report.summary.totalDisappeared} disappeared, " +
                "${report.summary.totalSplitWarnings} Boot 4 split warning(s), " +
                "${report.summary.totalSuppressed} suppressed",
        )

        if (report.hotspots.isNotEmpty()) {
            appendLine()
            appendLine("--- SYSTEMIC FLEET HOTSPOTS ---")
            report.hotspots.forEach { hotspot ->
                val hintSuffix = hotspot.starterHint?.let { " [verify: $it]" }.orEmpty()
                appendLine(
                    "  * [${hotspot.affectedServices.size} service(s)] ${hotspot.source} (${hotspot.kind})$hintSuffix",
                )
                appendLine("      services: ${hotspot.affectedServices.joinToString(", ")}")
            }
        }

        appendLine()
        appendLine("--- PER-SERVICE VERDICTS ---")
        report.services.forEach { svc ->
            val teamSuffix = svc.team?.let { " (team: $it)" }.orEmpty()
            val counts = svc.diff?.let { d ->
                "regressions=${d.regressions.size}, disappeared=${d.disappeared.size}, splits=${d.splitWarnings.size}, suppressed=${d.suppressed.size}"
            } ?: (svc.errorMessage ?: "no diff")
            appendLine("  [${svc.status}] ${svc.serviceName}$teamSuffix — $counts")
            svc.diff?.regressions?.forEach { d ->
                appendLine("      ! REGRESSION: ${d.source} (${d.details.joinToString("; ")})")
            }
            svc.diff?.disappeared?.forEach { d ->
                appendLine("      ! DISAPPEARED: ${d.source} (${d.details.joinToString("; ")})")
            }
            svc.diff?.splitWarnings?.forEach { d ->
                appendLine("      ! SPLIT: ${d.source} (${d.details.joinToString("; ")})")
            }
        }
    }.trimEnd()

    fun formatMarkdown(report: FleetDiffReport): String = buildString {
        appendLine("## BootTruth Fleet Conditions Diff (`${report.fleetName}`) — `${report.verdict}`")
        appendLine()
        appendLine("> **Comparison:** `${report.baselineLabel}` → `${report.targetLabel}` · **Generated:** `${report.generatedAt}`")
        appendLine()
        appendLine("| Metric | Count |")
        appendLine("|---|---|")
        appendLine("| Total Services | ${report.summary.totalServices} |")
        appendLine("| Clean Services | ${report.summary.cleanServices} |")
        appendLine("| Drifted Services | **${report.summary.driftedServices}** |")
        appendLine("| Missing Target Snapshots | **${report.summary.missingTargetServices}** |")
        appendLine("| New Services | ${report.summary.newServices} |")
        if (report.summary.errorServices > 0) {
            appendLine("| Error Services | **${report.summary.errorServices}** |")
        }
        appendLine("| Total Regressions | **${report.summary.totalRegressions}** |")
        appendLine("| Total Disappeared Auto-Configs | **${report.summary.totalDisappeared}** |")
        appendLine("| Total Boot 4 Split Warnings | **${report.summary.totalSplitWarnings}** |")
        if (report.summary.totalSuppressed > 0) {
            appendLine("| Total Suppressed (Allowlisted) | ${report.summary.totalSuppressed} |")
        }

        if (report.hotspots.isNotEmpty()) {
            appendLine()
            appendLine("### Systemic Fleet Hotspots")
            appendLine()
            appendLine("| Auto-Configuration | Category | Affected Services | Boot 4 Starter Hint |")
            appendLine("|---|---|---|---|")
            report.hotspots.forEach { hotspot ->
                val hint = hotspot.starterHint?.let { "`$it`" } ?: "—"
                val servicesList = hotspot.affectedServices.joinToString(", ") { "`$it`" }
                appendLine("| `${hotspot.source}` | `${hotspot.kind}` | **${hotspot.affectedServices.size}** ($servicesList) | $hint |")
            }
        }

        appendLine()
        appendLine("### Service Scorecard")
        appendLine()
        val hasTeams = report.services.any { it.team != null }
        if (hasTeams) {
            appendLine("| Service | Team | Status | Regressions | Disappeared | Splits | Suppressed |")
            appendLine("|---|---|---|---|---|---|---|")
        } else {
            appendLine("| Service | Status | Regressions | Disappeared | Splits | Suppressed |")
            appendLine("|---|---|---|---|---|---|")
        }
        report.services.forEach { svc ->
            val reg = svc.diff?.regressions?.size ?: 0
            val dis = svc.diff?.disappeared?.size ?: 0
            val spl = svc.diff?.splitWarnings?.size ?: 0
            val sup = svc.diff?.suppressed?.size ?: 0
            if (hasTeams) {
                appendLine("| `${svc.serviceName}` | ${svc.team ?: "—"} | `${svc.status}` | $reg | $dis | $spl | $sup |")
            } else {
                appendLine("| `${svc.serviceName}` | `${svc.status}` | $reg | $dis | $spl | $sup |")
            }
        }

        val failingServices = report.services.filter { it.hasRegressions }
        if (failingServices.isNotEmpty()) {
            appendLine()
            appendLine("### Blocking Service Details")
            failingServices.forEach { svc ->
                appendLine()
                appendLine("<details>")
                appendLine("<summary><strong>${svc.serviceName}</strong> — <code>${svc.status}</code></summary>")
                appendLine()
                if (svc.errorMessage != null) {
                    appendLine("- **Error:** ${svc.errorMessage}")
                }
                svc.diff?.let { diff ->
                    diff.regressions.forEach { d ->
                        appendLine("- **Regression:** `${d.source}` — ${d.details.joinToString("; ")}")
                    }
                    diff.disappeared.forEach { d ->
                        appendLine("- **Disappeared:** `${d.source}` — ${d.details.joinToString("; ")}")
                    }
                    diff.splitWarnings.forEach { d ->
                        appendLine("- **Boot 4 Split:** `${d.source}` — ${d.details.joinToString("; ")}")
                    }
                }
                appendLine()
                appendLine("</details>")
            }
        }
    }.trimEnd()

    fun formatJson(report: FleetDiffReport, objectMapper: ObjectMapper = ObjectMapper()): String =
        objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(report)

    fun formatAttestationJson(report: FleetDiffReport, objectMapper: ObjectMapper = ObjectMapper()): String {
        val attestation = FleetDiffEngine.buildAttestation(report, objectMapper)
        return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(attestation)
    }
}
