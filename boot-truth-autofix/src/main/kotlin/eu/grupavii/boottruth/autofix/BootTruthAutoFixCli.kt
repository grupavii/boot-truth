package eu.grupavii.boottruth.autofix

import eu.grupavii.boottruth.diff.ActuatorConditionsParser
import eu.grupavii.boottruth.diff.ConditionsDiffEngine
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.system.exitProcess

internal const val AUTOFIX_CLI_USAGE =
    "Usage: boot-truth-autofix [--project <dir>] [options]\n" +
        "Options:\n" +
        "  --project <dir>               Target Spring Boot project/module directory (default: current directory)\n" +
        "  --diff-report <diff.json>     Path to a `boot-truth-diff --format json` report\n" +
        "  --baseline <b.json>           Baseline `/actuator/conditions` JSON (paired with --target)\n" +
        "  --target <t.json>             Target `/actuator/conditions` JSON (paired with --baseline)\n" +
        "  --no-boot4-normalize          Disable Boot 3 -> 4 package normalization when using --baseline/--target\n" +
        "  --diagnostics <boottruth.json> Path to a `/actuator/boottruth` JSON diagnostics response\n" +
        "  --include-build-files         Opt-in to patching build.gradle(.kts) / pom.xml for missing Boot 4 starters\n" +
        "  --recipe <id>                 Run only the specified recipe ID(s) (repeatable; enables opt-in recipes)\n" +
        "  --opt-in <id>                 Enable an opt-in recipe (e.g. FIX-JPA-001) alongside defaults (repeatable)\n" +
        "  --exclude-recipe <id>         Exclude a recipe ID (repeatable)\n" +
        "  --dry-run                     Preview changes without modifying files (default)\n" +
        "  --apply                       Write deterministic patches atomically to disk\n" +
        "  --format text|diff|markdown|json|agent-prompt|agent-json  Output format (default: text)\n" +
        "  --patch-out <file.patch>      Export combined `git apply`-compatible unified diff to a file\n" +
        "  --agent-prompt-out <file>     Export harness-agnostic agent remediation brief (.md or .json)\n" +
        "  --list-recipes                List all built-in remediation recipes and exit\n" +
        "  --help, -h                    Show this help message\n" +
        "  --version, -v                 Show CLI version"

internal data class AutoFixCliOptions(
    val projectDir: Path? = null,
    val diffReportPath: Path? = null,
    val baselinePath: Path? = null,
    val targetPath: Path? = null,
    val normalizeBoot4: Boolean = true,
    val diagnosticsPath: Path? = null,
    val includeBuildFiles: Boolean = false,
    val apply: Boolean = false,
    val enabledRecipeIds: Set<String> = emptySet(),
    val optInRecipeIds: Set<String> = emptySet(),
    val excludedRecipeIds: Set<String> = emptySet(),
    val format: String = "text",
    val patchOutPath: Path? = null,
    val agentPromptOutPath: Path? = null,
)

internal sealed interface AutoFixCliParseResult {
    data class Success(val options: AutoFixCliOptions) : AutoFixCliParseResult
    data class Help(val message: String) : AutoFixCliParseResult
    data class Version(val version: String) : AutoFixCliParseResult
    data class ListRecipes(val listing: String) : AutoFixCliParseResult
    data class Error(val message: String) : AutoFixCliParseResult
}

internal fun parseAutoFixCliArgs(args: Array<String>): AutoFixCliParseResult {
    var projectDir: Path? = null
    var diffReportPath: Path? = null
    var baselinePath: Path? = null
    var targetPath: Path? = null
    var normalizeBoot4 = true
    var diagnosticsPath: Path? = null
    var includeBuildFiles = false
    var apply = false
    val enabledRecipes = linkedSetOf<String>()
    val optInRecipes = linkedSetOf<String>()
    val excludedRecipes = linkedSetOf<String>()
    var format = "text"
    var patchOutPath: Path? = null
    var agentPromptOutPath: Path? = null
    val positional = mutableListOf<String>()

    fun missingValue(flag: String): AutoFixCliParseResult.Error =
        AutoFixCliParseResult.Error("Missing value for $flag.\n$AUTOFIX_CLI_USAGE")

    var index = 0
    while (index < args.size) {
        val arg = args[index]
        when {
            arg == "--help" || arg == "-h" -> return AutoFixCliParseResult.Help(AUTOFIX_CLI_USAGE)
            arg == "--version" || arg == "-v" -> return AutoFixCliParseResult.Version(resolveAutoFixVersion())
            arg == "--list-recipes" -> return AutoFixCliParseResult.ListRecipes(formatRecipeCatalog())
            arg == "--project" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--project")
                projectDir = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--project=") -> {
                val value = arg.removePrefix("--project=")
                if (value.isBlank()) return missingValue("--project")
                projectDir = Path.of(value)
            }
            arg == "--diff-report" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--diff-report")
                diffReportPath = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--diff-report=") -> {
                val value = arg.removePrefix("--diff-report=")
                if (value.isBlank()) return missingValue("--diff-report")
                diffReportPath = Path.of(value)
            }
            arg == "--baseline" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--baseline")
                baselinePath = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--baseline=") -> {
                val value = arg.removePrefix("--baseline=")
                if (value.isBlank()) return missingValue("--baseline")
                baselinePath = Path.of(value)
            }
            arg == "--target" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--target")
                targetPath = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--target=") -> {
                val value = arg.removePrefix("--target=")
                if (value.isBlank()) return missingValue("--target")
                targetPath = Path.of(value)
            }
            arg == "--diagnostics" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--diagnostics")
                diagnosticsPath = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--diagnostics=") -> {
                val value = arg.removePrefix("--diagnostics=")
                if (value.isBlank()) return missingValue("--diagnostics")
                diagnosticsPath = Path.of(value)
            }
            arg == "--recipe" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--recipe")
                enabledRecipes += args[index + 1].split(',').map { it.trim() }.filter { it.isNotEmpty() }
                index += 2
                continue
            }
            arg.startsWith("--recipe=") -> {
                val value = arg.removePrefix("--recipe=")
                if (value.isBlank()) return missingValue("--recipe")
                enabledRecipes += value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            }
            arg == "--opt-in" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--opt-in")
                optInRecipes += args[index + 1].split(',').map { it.trim() }.filter { it.isNotEmpty() }
                index += 2
                continue
            }
            arg.startsWith("--opt-in=") -> {
                val value = arg.removePrefix("--opt-in=")
                if (value.isBlank()) return missingValue("--opt-in")
                optInRecipes += value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            }
            arg == "--exclude-recipe" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--exclude-recipe")
                excludedRecipes += args[index + 1].split(',').map { it.trim() }.filter { it.isNotEmpty() }
                index += 2
                continue
            }
            arg.startsWith("--exclude-recipe=") -> {
                val value = arg.removePrefix("--exclude-recipe=")
                if (value.isBlank()) return missingValue("--exclude-recipe")
                excludedRecipes += value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            }
            arg == "--format" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--format")
                format = args[index + 1]
                index += 2
                continue
            }
            arg.startsWith("--format=") -> {
                val value = arg.removePrefix("--format=")
                if (value.isBlank()) return missingValue("--format")
                format = value
            }
            arg == "--patch-out" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--patch-out")
                patchOutPath = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--patch-out=") -> {
                val value = arg.removePrefix("--patch-out=")
                if (value.isBlank()) return missingValue("--patch-out")
                patchOutPath = Path.of(value)
            }
            arg == "--agent-prompt-out" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--agent-prompt-out")
                agentPromptOutPath = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--agent-prompt-out=") -> {
                val value = arg.removePrefix("--agent-prompt-out=")
                if (value.isBlank()) return missingValue("--agent-prompt-out")
                agentPromptOutPath = Path.of(value)
            }
            arg == "--include-build-files" -> includeBuildFiles = true
            arg == "--no-boot4-normalize" -> normalizeBoot4 = false
            arg == "--apply" -> apply = true
            arg == "--dry-run" -> apply = false
            arg == "--" -> {
                for (j in (index + 1) until args.size) positional += args[j]
                break
            }
            arg.startsWith("-") -> return AutoFixCliParseResult.Error("Unknown option: $arg\n$AUTOFIX_CLI_USAGE")
            else -> positional += arg
        }
        index++
    }

    if (projectDir != null && positional.isNotEmpty()) {
        return AutoFixCliParseResult.Error("Cannot combine --project with positional directory arguments.\n$AUTOFIX_CLI_USAGE")
    }
    if (positional.size > 1) {
        return AutoFixCliParseResult.Error("Unexpected extra argument(s): ${positional.drop(1).joinToString(", ")}\n$AUTOFIX_CLI_USAGE")
    }
    if (projectDir == null && positional.size == 1) {
        projectDir = Path.of(positional.single())
    }

    if (diffReportPath != null && (baselinePath != null || targetPath != null)) {
        return AutoFixCliParseResult.Error("Cannot combine --diff-report with --baseline/--target.\n$AUTOFIX_CLI_USAGE")
    }
    if ((baselinePath != null) xor (targetPath != null)) {
        return AutoFixCliParseResult.Error("Both --baseline and --target must be specified together.\n$AUTOFIX_CLI_USAGE")
    }

    return AutoFixCliParseResult.Success(
        AutoFixCliOptions(
            projectDir = projectDir,
            diffReportPath = diffReportPath,
            baselinePath = baselinePath,
            targetPath = targetPath,
            normalizeBoot4 = normalizeBoot4,
            diagnosticsPath = diagnosticsPath,
            includeBuildFiles = includeBuildFiles,
            apply = apply,
            enabledRecipeIds = enabledRecipes.toSet(),
            optInRecipeIds = optInRecipes.toSet(),
            excludedRecipeIds = excludedRecipes.toSet(),
            format = format,
            patchOutPath = patchOutPath,
            agentPromptOutPath = agentPromptOutPath,
        ),
    )
}

internal fun runAutoFixCli(
    args: Array<String>,
    out: PrintStream = System.out,
    err: PrintStream = System.err,
    workingDirectory: Path = Path.of("").toAbsolutePath().normalize(),
): Int {
    val options = when (val parsed = parseAutoFixCliArgs(args)) {
        is AutoFixCliParseResult.Help -> {
            out.println(parsed.message)
            return 0
        }
        is AutoFixCliParseResult.Version -> {
            out.println("boot-truth-autofix ${parsed.version}")
            return 0
        }
        is AutoFixCliParseResult.ListRecipes -> {
            out.println(parsed.listing)
            return 0
        }
        is AutoFixCliParseResult.Error -> {
            err.println(parsed.message)
            return 1
        }
        is AutoFixCliParseResult.Success -> parsed.options
    }

    val normalizedFormat = options.format.trim().lowercase(Locale.ROOT)
    if (normalizedFormat !in setOf("text", "txt", "diff", "patch", "markdown", "md", "json", "agent-prompt", "agent", "agent-json")) {
        err.println(
            "Unsupported BootTruth autofix format '${options.format}'. Supported values: text, diff (patch), markdown (md), json, agent-prompt, agent-json.",
        )
        return 1
    }

    val projectRoot = (options.projectDir ?: workingDirectory).toAbsolutePath().normalize()
    if (!Files.isDirectory(projectRoot)) {
        err.println("Project directory does not exist: $projectRoot")
        return 1
    }

    val diffReport = try {
        when {
            options.diffReportPath != null -> AutoFixInputs.parseDiffReport(options.diffReportPath)
            options.baselinePath != null && options.targetPath != null -> {
                val parser = ActuatorConditionsParser()
                val base = parser.parse(options.baselinePath)
                val target = parser.parse(options.targetPath)
                ConditionsDiffEngine(normalizeBoot3ToBoot4Packages = options.normalizeBoot4).diff(base, target)
            }
            else -> null
        }
    } catch (ex: Exception) {
        err.println("Failed to load diff input: ${ex.message}")
        return 1
    }

    val diagnostics = try {
        options.diagnosticsPath?.let { AutoFixInputs.parseDiagnostics(it) }
    } catch (ex: Exception) {
        err.println("Failed to load diagnostics input '${options.diagnosticsPath}': ${ex.message}")
        return 1
    }

    val plan = try {
        AutoFixEngine().plan(
            projectRoot = projectRoot,
            options = AutoFixOptions(
                includeBuildFiles = options.includeBuildFiles,
                apply = options.apply,
                enabledRecipeIds = options.enabledRecipeIds,
                excludedRecipeIds = options.excludedRecipeIds,
                optInRecipeIds = options.optInRecipeIds,
            ),
            diffReport = diffReport,
            diagnostics = diagnostics,
        )
    } catch (ex: Exception) {
        err.println("Failed to execute BootTruth AutoFix: ${ex.message}")
        return 1
    }

    if (options.patchOutPath != null) {
        try {
            if (Files.isSymbolicLink(options.patchOutPath)) {
                err.println("Refusing to write patch file to symbolic link '${options.patchOutPath}'.")
                return 1
            }
            options.patchOutPath.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            Files.writeString(options.patchOutPath, plan.combinedUnifiedDiff(), StandardCharsets.UTF_8)
        } catch (ex: Exception) {
            err.println("Failed to write patch file '${options.patchOutPath}': ${ex.message}")
            return 1
        }
    }

    if (options.agentPromptOutPath != null) {
        try {
            if (Files.isSymbolicLink(options.agentPromptOutPath)) {
                err.println("Refusing to write agent prompt to symbolic link '${options.agentPromptOutPath}'.")
                return 1
            }
            options.agentPromptOutPath.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            val content = if (options.agentPromptOutPath.fileName.toString().lowercase(Locale.ROOT).endsWith(".json")) {
                AutoFixReportFormatter.formatAgentJson(plan)
            } else {
                AutoFixReportFormatter.formatAgentPrompt(plan)
            }
            Files.writeString(options.agentPromptOutPath, content, StandardCharsets.UTF_8)
        } catch (ex: Exception) {
            err.println("Failed to write agent prompt file '${options.agentPromptOutPath}': ${ex.message}")
            return 1
        }
    }

    val rendered = AutoFixReportFormatter.format(plan, options.format)
    if (rendered.isNotEmpty()) {
        out.println(rendered)
    }

    return if (!options.apply && plan.hasApplicablePatches) 2 else 0
}

private fun formatRecipeCatalog(): String = buildString {
    appendLine("BootTruth AutoFix Built-In Recipes")
    appendLine("==================================")
    for (recipe in BuiltInFixRecipes.defaults()) {
        val optInTag = if (recipe.optInOnly) " [OPT-IN]" else ""
        appendLine("  ${recipe.id.padEnd(16)} [${recipe.confidence}]$optInTag (${recipe.ruleId}) - ${recipe.description}")
    }
}.trimEnd()

private fun resolveAutoFixVersion(): String =
    AutoFixEngine::class.java.`package`?.implementationVersion ?: "dev"

public fun main(args: Array<String>) {
    val exitCode = runAutoFixCli(args)
    if (exitCode != 0) {
        exitProcess(exitCode)
    }
}
