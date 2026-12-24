package eu.grupavii.boottruth.diff

import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

internal const val CLI_USAGE =
    "Usage: boot-truth-diff <baseline-conditions.json> <target-conditions.json> " +
        "[--format text|markdown|json|sarif] [--fail-on-regression] [--no-boot4-normalize] " +
        "[--ignore <pattern>]... [--ignore-file <path>] [--help] [--version]\n" +
        "   or: boot-truth-diff fleet <baseline-dir> <target-dir> [fleet-options]\n" +
        "   or: boot-truth-diff fleet --manifest <fleet.json> [fleet-options]"

internal const val FLEET_CLI_USAGE =
    "Usage:\n" +
        "  boot-truth-diff fleet <baseline-dir> <target-dir> [options]\n" +
        "  boot-truth-diff fleet --manifest <fleet.json> [options]\n" +
        "Options:\n" +
        "  --fleet-name <name>           Fleet identifier for reports & attestation\n" +
        "  --baseline-label <label>      Baseline environment/version label\n" +
        "  --target-label <label>        Target environment/version label\n" +
        "  --format text|markdown|json|attestation|sarif\n" +
        "  --attestation-out <path>      Export JSON attestation document to file\n" +
        "  --fail-on-regression          Exit with code 2 on any drift, missing target, or error\n" +
        "  --no-boot4-normalize          Disable Spring Boot 3 -> 4 package normalization\n" +
        "  --ignore <pattern>            Repeatable fleet-wide drift allowlist pattern\n" +
        "  --ignore-file <path>          Fleet-wide allowlist file (auto-loads .boot-truth-ignore)\n" +
        "  --help, -h                    Show this help message"

internal data class FleetCliOptions(
    val baselineDir: Path? = null,
    val targetDir: Path? = null,
    val manifestPath: Path? = null,
    val fleetName: String? = null,
    val baselineLabel: String? = null,
    val targetLabel: String? = null,
    val format: String = "text",
    val attestationOutPath: Path? = null,
    val failOnRegression: Boolean = false,
    val normalizeBoot4: Boolean = true,
    val ignorePatterns: List<String> = emptyList(),
    val ignoreFilePath: Path? = null,
)

internal sealed interface FleetCliParseResult {
    data class Success(val options: FleetCliOptions) : FleetCliParseResult
    data class Help(val message: String) : FleetCliParseResult
    data class Version(val version: String) : FleetCliParseResult
    data class Error(val message: String) : FleetCliParseResult
}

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

internal fun parseFleetCliArgs(args: Array<String>): FleetCliParseResult {
    val positional = mutableListOf<String>()
    var manifestPath: Path? = null
    var fleetName: String? = null
    var baselineLabel: String? = null
    var targetLabel: String? = null
    var format = "text"
    var attestationOutPath: Path? = null
    var failOnRegression = false
    var normalizeBoot4 = true
    val ignorePatterns = mutableListOf<String>()
    var ignoreFilePath: Path? = null

    fun missingValue(flag: String): FleetCliParseResult.Error =
        FleetCliParseResult.Error("Missing value for $flag.\n$FLEET_CLI_USAGE")

    var index = 0
    while (index < args.size) {
        val arg = args[index]
        when {
            arg == "--help" || arg == "-h" -> return FleetCliParseResult.Help(FLEET_CLI_USAGE)
            arg == "--version" || arg == "-v" -> return FleetCliParseResult.Version(resolveCliVersion())
            arg == "--manifest" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--manifest")
                manifestPath = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--manifest=") -> {
                val value = arg.removePrefix("--manifest=")
                if (value.isBlank()) return missingValue("--manifest")
                manifestPath = Path.of(value)
            }
            arg == "--fleet-name" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--fleet-name")
                fleetName = args[index + 1]
                index += 2
                continue
            }
            arg.startsWith("--fleet-name=") -> {
                val value = arg.removePrefix("--fleet-name=")
                if (value.isBlank()) return missingValue("--fleet-name")
                fleetName = value
            }
            arg == "--baseline-label" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--baseline-label")
                baselineLabel = args[index + 1]
                index += 2
                continue
            }
            arg.startsWith("--baseline-label=") -> {
                val value = arg.removePrefix("--baseline-label=")
                if (value.isBlank()) return missingValue("--baseline-label")
                baselineLabel = value
            }
            arg == "--target-label" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--target-label")
                targetLabel = args[index + 1]
                index += 2
                continue
            }
            arg.startsWith("--target-label=") -> {
                val value = arg.removePrefix("--target-label=")
                if (value.isBlank()) return missingValue("--target-label")
                targetLabel = value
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
            arg == "--attestation-out" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--attestation-out")
                attestationOutPath = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--attestation-out=") -> {
                val value = arg.removePrefix("--attestation-out=")
                if (value.isBlank()) return missingValue("--attestation-out")
                attestationOutPath = Path.of(value)
            }
            arg == "--ignore" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--ignore")
                ignorePatterns += args[index + 1]
                index += 2
                continue
            }
            arg.startsWith("--ignore=") -> {
                val value = arg.removePrefix("--ignore=")
                if (value.isBlank()) return missingValue("--ignore")
                ignorePatterns += value
            }
            arg == "--ignore-file" -> {
                if (index + 1 >= args.size || args[index + 1].startsWith("-")) return missingValue("--ignore-file")
                ignoreFilePath = Path.of(args[index + 1])
                index += 2
                continue
            }
            arg.startsWith("--ignore-file=") -> {
                val value = arg.removePrefix("--ignore-file=")
                if (value.isBlank()) return missingValue("--ignore-file")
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
            arg.startsWith("-") -> return FleetCliParseResult.Error("Unknown option: $arg\n$FLEET_CLI_USAGE")
            else -> positional += arg
        }
        index++
    }

    if (manifestPath != null) {
        if (positional.isNotEmpty()) {
            return FleetCliParseResult.Error(
                "Cannot combine --manifest with positional directories (${positional.joinToString(", ")}).\n$FLEET_CLI_USAGE",
            )
        }
        return FleetCliParseResult.Success(
            FleetCliOptions(
                manifestPath = manifestPath,
                fleetName = fleetName,
                baselineLabel = baselineLabel,
                targetLabel = targetLabel,
                format = format,
                attestationOutPath = attestationOutPath,
                failOnRegression = failOnRegression,
                normalizeBoot4 = normalizeBoot4,
                ignorePatterns = ignorePatterns.toList(),
                ignoreFilePath = ignoreFilePath,
            ),
        )
    }

    if (positional.size < 2) {
        return FleetCliParseResult.Error(FLEET_CLI_USAGE)
    }
    if (positional.size > 2) {
        val extras = positional.drop(2).joinToString(", ")
        return FleetCliParseResult.Error("Unexpected extra argument(s): $extras\n$FLEET_CLI_USAGE")
    }

    return FleetCliParseResult.Success(
        FleetCliOptions(
            baselineDir = Path.of(positional[0]),
            targetDir = Path.of(positional[1]),
            fleetName = fleetName,
            baselineLabel = baselineLabel,
            targetLabel = targetLabel,
            format = format,
            attestationOutPath = attestationOutPath,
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
    if (args.firstOrNull() == "fleet") {
        return runFleetCli(args.drop(1).toTypedArray(), out, err, workingDirectory)
    }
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

    val targetUri = SarifReportFormatter.relativeArtifactUri(options.targetPath, workingDirectory)
    val output = try {
        DiffReportFormatter.format(report, options.format, targetArtifactUri = targetUri)
    } catch (ex: IllegalArgumentException) {
        err.println(ex.message)
        return 1
    }
    out.println(output)

    return if (options.failOnRegression && report.hasRegressions) 2 else 0
}

private fun runFleetCli(
    args: Array<String>,
    out: PrintStream,
    err: PrintStream,
    workingDirectory: Path,
): Int {
    val options = when (val parsed = parseFleetCliArgs(args)) {
        is FleetCliParseResult.Help -> {
            out.println(parsed.message)
            return 0
        }
        is FleetCliParseResult.Version -> {
            out.println("boot-truth-diff ${parsed.version}")
            return 0
        }
        is FleetCliParseResult.Error -> {
            err.println(parsed.message)
            return 1
        }
        is FleetCliParseResult.Success -> parsed.options
    }

    val combinedIgnoreRules = loadIgnoreRules(
        ignoreFilePath = options.ignoreFilePath,
        ignorePatterns = options.ignorePatterns,
        workingDirectory = workingDirectory,
        err = err,
    ) ?: return 1

    val engine = FleetDiffEngine(
        normalizeBoot3ToBoot4Packages = options.normalizeBoot4,
        globalIgnoreRules = combinedIgnoreRules,
    )

    val report = try {
        when {
            options.manifestPath != null -> engine.diffManifest(
                manifestPath = options.manifestPath,
                fleetNameOverride = options.fleetName,
                baselineLabelOverride = options.baselineLabel,
                targetLabelOverride = options.targetLabel,
            )
            options.baselineDir != null && options.targetDir != null -> engine.diffDirectories(
                baselineDir = options.baselineDir,
                targetDir = options.targetDir,
                fleetName = options.fleetName ?: "default-fleet",
                baselineLabel = options.baselineLabel ?: (options.baselineDir.fileName?.toString() ?: "baseline"),
                targetLabel = options.targetLabel ?: (options.targetDir.fileName?.toString() ?: "target"),
            )
            else -> {
                err.println(FLEET_CLI_USAGE)
                return 1
            }
        }
    } catch (ex: Exception) {
        err.println("Failed to run fleet diff: ${ex.message}")
        return 1
    }

    val output = try {
        FleetReportFormatter.format(report, options.format)
    } catch (ex: IllegalArgumentException) {
        err.println(ex.message)
        return 1
    }

    if (options.attestationOutPath != null) {
        try {
            val attestationJson = FleetReportFormatter.formatAttestationJson(report)
            options.attestationOutPath.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            Files.writeString(options.attestationOutPath, attestationJson)
        } catch (ex: Exception) {
            err.println("Failed to write attestation report to '${options.attestationOutPath}': ${ex.message}")
            return 1
        }
    }

    out.println(output)
    return if (options.failOnRegression && report.hasRegressions) 2 else 0
}

private fun loadIgnoreRules(
    ignoreFilePath: Path?,
    ignorePatterns: List<String>,
    workingDirectory: Path,
    err: PrintStream,
): DriftIgnoreRules? {
    val fileIgnoreRules = when {
        ignoreFilePath != null -> {
            if (!Files.isRegularFile(ignoreFilePath)) {
                err.println("Ignore file does not exist: $ignoreFilePath")
                return null
            }
            try {
                DriftIgnoreRules.fromFile(ignoreFilePath)
            } catch (ex: Exception) {
                err.println("Failed to parse ignore file '$ignoreFilePath': ${ex.message}")
                return null
            }
        }
        else -> {
            val defaultIgnoreFile = workingDirectory.resolve(DriftIgnoreRules.DEFAULT_IGNORE_FILE_NAME)
            if (Files.isRegularFile(defaultIgnoreFile)) {
                try {
                    DriftIgnoreRules.fromFile(defaultIgnoreFile)
                } catch (ex: Exception) {
                    err.println("Failed to parse ignore file '$defaultIgnoreFile': ${ex.message}")
                    return null
                }
            } else {
                DriftIgnoreRules.EMPTY
            }
        }
    }

    val cliIgnoreRules = try {
        DriftIgnoreRules.fromPatterns(ignorePatterns)
    } catch (ex: Exception) {
        err.println("Invalid --ignore pattern: ${ex.message}")
        return null
    }
    return fileIgnoreRules + cliIgnoreRules
}

private fun resolveCliVersion(): String =
    ConditionsDiffEngine::class.java.`package`?.implementationVersion ?: "dev"

fun main(args: Array<String>) {
    val exitCode = runCli(args)
    if (exitCode != 0) {
        exitProcess(exitCode)
    }
}
