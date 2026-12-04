package eu.grupavii.boottruth.diff

import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val positional = args.filterNot { it.startsWith("--") }
    if (positional.size < 2) {
        System.err.println(
            "Usage: boot-truth-diff <baseline-conditions.json> <target-conditions.json> " +
                "[--format text|markdown|json] [--fail-on-regression] [--no-boot4-normalize]",
        )
        exitProcess(1)
    }

    val baselinePath = Path.of(positional[0])
    val targetPath = Path.of(positional[1])
    val format = args.indexOf("--format").takeIf { it >= 0 && it + 1 < args.size }?.let { args[it + 1] } ?: "text"
    val failOnRegression = "--fail-on-regression" in args
    val normalizeBoot4 = "--no-boot4-normalize" !in args

    val parser = ActuatorConditionsParser()
    val baseline = parser.parse(baselinePath)
    val target = parser.parse(targetPath)
    val report = ConditionsDiffEngine(normalizeBoot3ToBoot4Packages = normalizeBoot4).diff(baseline, target)

    val output = when (format.lowercase()) {
        "markdown", "md" -> DiffReportFormatter.formatMarkdown(report)
        "json" -> DiffReportFormatter.formatJson(report)
        else -> DiffReportFormatter.formatText(report)
    }
    println(output)

    if (failOnRegression && report.hasRegressions) {
        exitProcess(2)
    }
}
