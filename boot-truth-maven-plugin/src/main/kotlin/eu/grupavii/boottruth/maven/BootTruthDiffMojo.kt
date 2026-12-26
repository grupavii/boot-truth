package eu.grupavii.boottruth.maven

import eu.grupavii.boottruth.diff.ActuatorConditionsParser
import eu.grupavii.boottruth.diff.ConditionsDiffEngine
import eu.grupavii.boottruth.diff.DiffReportFormatter
import eu.grupavii.boottruth.diff.DriftIgnoreRules
import eu.grupavii.boottruth.diff.SarifReportFormatter
import org.apache.maven.plugin.AbstractMojo
import org.apache.maven.plugin.MojoExecutionException
import org.apache.maven.plugin.MojoFailureException
import org.apache.maven.plugins.annotations.LifecyclePhase
import org.apache.maven.plugins.annotations.Mojo
import org.apache.maven.plugins.annotations.Parameter
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Maven goal (`boot-truth:diff`) comparing two Spring Boot `/actuator/conditions` JSON snapshots
 * (e.g. Spring Boot 3 -> Boot 4 upgrade or staging -> prod) directly in Maven build pipelines.
 */
@Mojo(
    name = "diff",
    defaultPhase = LifecyclePhase.VERIFY,
    requiresProject = false,
    threadSafe = true,
)
public class BootTruthDiffMojo : AbstractMojo() {

    @field:Parameter(property = "bootTruth.baseline", required = true)
    public var baseline: File? = null

    @field:Parameter(property = "bootTruth.target", required = true)
    public var target: File? = null

    @field:Parameter(property = "bootTruth.format", defaultValue = "text")
    public var format: String = "text"

    @field:Parameter(property = "bootTruth.failOnRegression", defaultValue = "true")
    public var failOnRegression: Boolean = true

    @field:Parameter(property = "bootTruth.normalizeBoot3ToBoot4Packages", defaultValue = "true")
    public var normalizeBoot3ToBoot4Packages: Boolean = true

    @field:Parameter(property = "bootTruth.ignorePatterns")
    public var ignorePatterns: List<String>? = null

    @field:Parameter(property = "bootTruth.ignoreFile")
    public var ignoreFile: File? = null

    @field:Parameter(property = "bootTruth.outputFile")
    public var outputFile: File? = null

    @field:Parameter(property = "bootTruth.skip", defaultValue = "false")
    public var skip: Boolean = false

    @field:Parameter(defaultValue = "\${project.basedir}", readonly = true)
    public var projectBaseDir: File? = null

    @Throws(MojoExecutionException::class, MojoFailureException::class)
    override fun execute() {
        if (skip) {
            log.info("Skipping BootTruth conditions diff (bootTruth.skip=true).")
            return
        }

        val baselineFile = baseline
            ?: throw MojoExecutionException("Parameter 'baseline' is required (e.g. -DbootTruth.baseline=samples/baseline-boot3.json).")
        val targetFile = target
            ?: throw MojoExecutionException("Parameter 'target' is required (e.g. -DbootTruth.target=samples/target-boot4.json).")

        if (!baselineFile.isFile) {
            throw MojoExecutionException("Baseline conditions snapshot does not exist: ${baselineFile.absolutePath}")
        }
        if (!targetFile.isFile) {
            throw MojoExecutionException("Target conditions snapshot does not exist: ${targetFile.absolutePath}")
        }

        val parser = ActuatorConditionsParser()
        val baselineSnapshot = try {
            parser.parse(baselineFile.toPath())
        } catch (ex: Exception) {
            throw MojoExecutionException("Failed to parse baseline snapshot: ${baselineFile.absolutePath}", ex)
        }
        val targetSnapshot = try {
            parser.parse(targetFile.toPath())
        } catch (ex: Exception) {
            throw MojoExecutionException("Failed to parse target snapshot: ${targetFile.absolutePath}", ex)
        }

        val effectiveBaseDir: Path = projectBaseDir?.toPath()?.toAbsolutePath()?.normalize()
            ?: Path.of("").toAbsolutePath().normalize()

        val fileRules = when {
            ignoreFile != null -> {
                val file = ignoreFile!!
                if (!file.isFile) {
                    throw MojoExecutionException("BootTruth ignore file does not exist: ${file.absolutePath}")
                }
                try {
                    DriftIgnoreRules.fromFile(file.toPath())
                } catch (ex: Exception) {
                    throw MojoExecutionException("Failed to parse BootTruth ignore file: ${file.absolutePath}", ex)
                }
            }
            else -> {
                val defaultFile = effectiveBaseDir.resolve(DriftIgnoreRules.DEFAULT_IGNORE_FILE_NAME)
                if (Files.isRegularFile(defaultFile)) {
                    try {
                        DriftIgnoreRules.fromFile(defaultFile)
                    } catch (ex: Exception) {
                        throw MojoExecutionException("Failed to parse BootTruth ignore file: $defaultFile", ex)
                    }
                } else {
                    DriftIgnoreRules.EMPTY
                }
            }
        }
        val inlineRules = try {
            DriftIgnoreRules.fromPatterns(ignorePatterns.orEmpty())
        } catch (ex: Exception) {
            throw MojoExecutionException("Invalid BootTruth ignorePatterns entry: ${ex.message}", ex)
        }

        val engine = ConditionsDiffEngine(
            normalizeBoot3ToBoot4Packages = normalizeBoot3ToBoot4Packages,
            ignoreRules = fileRules + inlineRules,
        )
        val report = engine.diff(baselineSnapshot, targetSnapshot)

        val targetUri = SarifReportFormatter.relativeArtifactUri(
            targetFile.toPath(),
            effectiveBaseDir,
        )
        val rendered = try {
            DiffReportFormatter.format(report, format, targetArtifactUri = targetUri)
        } catch (ex: IllegalArgumentException) {
            throw MojoExecutionException(ex.message ?: "Invalid BootTruth diff format.", ex)
        }

        rendered.lineSequence().forEach { line -> log.info(line) }

        outputFile?.let { file ->
            try {
                val outPath = file.toPath()
                outPath.parent?.let { Files.createDirectories(it) }
                Files.writeString(outPath, rendered, StandardCharsets.UTF_8)
            } catch (ex: Exception) {
                throw MojoExecutionException("Failed to write BootTruth diff report to ${file.absolutePath}", ex)
            }
        }

        if (failOnRegression && report.hasRegressions) {
            throw MojoFailureException(DiffReportFormatter.formatFailureSummary(report))
        }
    }
}
