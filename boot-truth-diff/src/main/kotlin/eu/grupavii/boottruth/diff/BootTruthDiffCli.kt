package eu.grupavii.boottruth.diff

import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

internal const val CLI_USAGE =
    "Usage: boot-truth-diff <baseline-conditions.json> <target-conditions.json> " +
        "[--format text|markdown|json] [--fail-on-regression] [--no-boot4-normalize] " +
        "[--ignore <pattern>]... [--ignore-file <path>] [--help] [--version]"

internal data class CliOptions(
    val baselinePath: Path,
    val targetPath: Path,
    val format: String = "text",
    val failOnRegression: Boolean = false,
    val normalizeBoot4: Boolean = true,
    val ignorePatterns: List<String> = emptyList(),
    val ignoreFilePath: Path? = null,
)

internal sealed interface CliParseResult {
    data class Success(val options: CliOptions) : CliParseResult
    data class Help(val message: String) : CliParseResult
    data class Version(val version: String) : CliParseResult
    data class Error(val message: String) : CliParseResult
}

internal fun parseCliArgs(args: Array<String>): CliParseResult {
    val positional = mutableListOf<String>()
    var format = "text"
    var failOnRegression = false
    var normalizeBoot4 = true
    val ignorePatterns = mutableListOf<String>()
    var ignoreFilePath: Path? = null

    var index = 0
    while (index < args.size) {
        val arg = args[index]
        when {
            arg == "--help" || arg == "-h" -> return CliParseResult.Help(CLI_USAGE)
            arg == "--version" || arg == "-v" -> return CliParseResult.Version(resolveCliVersion())
            arg == "--format" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) {
                    return CliParseResult.Error("Missing value for --format.\n$CLI_USAGE")
                }
                format = args[index + 1]
                index += 2
                continue
            }
            arg.startsWith("--format=") -> {
                val value = arg.removePrefix("--format=")
                if (value.isBlank()) {
                    return CliParseResult.Error("Missing value for --format.\n$CLI_USAGE")
                }
                format = value
            }
            arg == "--ignore" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) {
                    return CliParseResult.Error("Missing value for --ignore.\n$CLI_USAGE")
                }
                ignorePatterns += args[index + 1]
                index += 2
                continue
            }
            arg.startsWith("--ignore=") -> {
                val value = arg.removePrefix("--ignore=")
                if (value.isBlank()) {
                    return CliParseResult.Error("Missing value for --ignore.\n$CLI_USAGE")
                }
                ignorePatterns += value
            }
            arg == "--ignore-file" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) {
                    return CliParseResult.Error("Missing value for --ignore-file.\n$CLI_USAGE")
                }
                ignoreFilePath = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--ignore-file=") -> {
                val value = arg.removePrefix("--ignore-file=")
                if (value.isBlank()) {
                    return CliParseResult.Error("Missing value for --ignore-file.\n$CLI_USAGE")
                }
                ignoreFilePath = Path.of(value)
            }
            arg == "--fail-on-regression" -> failOnRegression = true
            arg == "--no-boot4-normalize" -> normalizeBoot4 = false
            arg == "--" -> {
                for (j in (index + 1) until args.size) {
                    positional += args[j]
                }
                break
            }
            arg.startsWith("-") -> return CliParseResult.Error("Unknown option: $arg\n$CLI_USAGE")
            else -> positional += arg
        }
        index++
    }

    if (positional.size < 2) {
        return CliParseResult.Error(CLI_USAGE)
    }
    if (positional.size > 2) {
        val extras = positional.drop(2).joinToString(", ")
        return CliParseResult.Error("Unexpected extra argument(s): $extras\n$CLI_USAGE")
    }

    return CliParseResult.Success(
        CliOptions(
            baselinePath = Path.of(positional[0]),
            targetPath = Path.of(positional[1]),
            format = format,
            failOnRegression = failOnRegression,
            normalizeBoot4 = normalizeBoot4,
            ignorePatterns = ignorePatterns.toList(),
            ignoreFilePath = ignoreFilePath,
        ),
    )
}

internal fun runCli(
    args: Array<String>,
    out: PrintStream = System.out,
    err: PrintStream = System.err,
    workingDirectory: Path = Path.of("").toAbsolutePath(),
): Int {
    val options = when (val parsed = parseCliArgs(args)) {
        is CliParseResult.Help -> {
            out.println(parsed.message)
            return 0
        }
        is CliParseResult.Version -> {
            out.println("boot-truth-diff ${parsed.version}")
            return 0
        }
        is CliParseResult.Error -> {
            err.println(parsed.message)
            return 1
        }
        is CliParseResult.Success -> parsed.options
    }

    if (!Files.isRegularFile(options.baselinePath)) {
        err.println("Baseline conditions snapshot does not exist: ${options.baselinePath}")
        return 1
    }
    if (!Files.isRegularFile(options.targetPath)) {
        err.println("Target conditions snapshot does not exist: ${options.targetPath}")
        return 1
    }

    val fileIgnoreRules = when {
        options.ignoreFilePath != null -> {
            if (!Files.isRegularFile(options.ignoreFilePath)) {
                err.println("Ignore file does not exist: ${options.ignoreFilePath}")
                return 1
            }
            try {
                DriftIgnoreRules.fromFile(options.ignoreFilePath)
            } catch (ex: Exception) {
                err.println("Failed to parse ignore file '${options.ignoreFilePath}': ${ex.message}")
                return 1
            }
        }
        else -> {
            val defaultIgnoreFile = workingDirectory.resolve(DriftIgnoreRules.DEFAULT_IGNORE_FILE_NAME)
            if (Files.isRegularFile(defaultIgnoreFile)) {
                try {
                    DriftIgnoreRules.fromFile(defaultIgnoreFile)
                } catch (ex: Exception) {
                    err.println("Failed to parse ignore file '$defaultIgnoreFile': ${ex.message}")
                    return 1
                }
            } else {
                DriftIgnoreRules.EMPTY
            }
        }
    }

    val cliIgnoreRules = try {
        DriftIgnoreRules.fromPatterns(options.ignorePatterns)
    } catch (ex: Exception) {
        err.println("Invalid --ignore pattern: ${ex.message}")
        return 1
    }
    val combinedIgnoreRules = fileIgnoreRules + cliIgnoreRules

    val parser = ActuatorConditionsParser()
    val baseline = try {
        parser.parse(options.baselinePath)
    } catch (ex: Exception) {
        err.println("Failed to parse baseline snapshot '${options.baselinePath}': ${ex.message}")
        return 1
    }
    val target = try {
        parser.parse(options.targetPath)
    } catch (ex: Exception) {
        err.println("Failed to parse target snapshot '${options.targetPath}': ${ex.message}")
        return 1
    }

    val report = ConditionsDiffEngine(
        normalizeBoot3ToBoot4Packages = options.normalizeBoot4,
        ignoreRules = combinedIgnoreRules,
    ).diff(baseline, target)

    val output = try {
        DiffReportFormatter.format(report, options.format)
    } catch (ex: IllegalArgumentException) {
        err.println(ex.message)
        return 1
    }
    out.println(output)

    return if (options.failOnRegression && report.hasRegressions) 2 else 0
}

private fun resolveCliVersion(): String =
    ConditionsDiffEngine::class.java.`package`?.implementationVersion ?: "dev"

fun main(args: Array<String>) {
    val exitCode = runCli(args)
    if (exitCode != 0) {
        exitProcess(exitCode)
    }
}
