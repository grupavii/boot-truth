package eu.grupavii.boottruth.maven

import eu.grupavii.boottruth.diff.DriftIgnoreRules
import eu.grupavii.boottruth.diff.FleetDiffEngine
import eu.grupavii.boottruth.diff.FleetReportFormatter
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
 * Maven goal (`boot-truth:fleet-diff`) running multi-service `/actuator/conditions` fleet
 * drift checks and SHA-256 attestation exports directly in Maven verification builds.
 */
@Mojo(
    name = "fleet-diff",
    defaultPhase = LifecyclePhase.VERIFY,
    requiresProject = false,
    threadSafe = true,
)
public class BootTruthFleetDiffMojo : AbstractMojo() {

    @field:Parameter(property = "bootTruth.baselineDir")
    public var baselineDir: File? = null

    @field:Parameter(property = "bootTruth.targetDir")
    public var targetDir: File? = null

    @field:Parameter(property = "bootTruth.manifest")
    public var manifest: File? = null

    @field:Parameter(property = "bootTruth.fleetName")
    public var fleetName: String? = null

    @field:Parameter(property = "bootTruth.baselineLabel")
    public var baselineLabel: String? = null

    @field:Parameter(property = "bootTruth.targetLabel")
    public var targetLabel: String? = null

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

    @field:Parameter(property = "bootTruth.attestationOutputFile")
    public var attestationOutputFile: File? = null

    @field:Parameter(property = "bootTruth.skip", defaultValue = "false")
    public var skip: Boolean = false

    @field:Parameter(defaultValue = "\${project.basedir}", readonly = true)
    public var projectBaseDir: File? = null

    @Throws(MojoExecutionException::class, MojoFailureException::class)
    override fun execute() {
        if (skip) {
            log.info("Skipping BootTruth fleet conditions diff (bootTruth.skip=true).")
            return
        }

        val hasManifest = manifest != null
        val hasDirs = baselineDir != null || targetDir != null
        if (hasManifest && hasDirs) {
            throw MojoExecutionException(
                "Configure either 'manifest' or 'baselineDir'+'targetDir' for boot-truth:fleet-diff, not both.",
            )
        }
        if (!hasManifest && (baselineDir == null || targetDir == null)) {
            throw MojoExecutionException(
                "boot-truth:fleet-diff requires either 'manifest' or both 'baselineDir' and 'targetDir'.",
            )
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

        val engine = FleetDiffEngine(
            normalizeBoot3ToBoot4Packages = normalizeBoot3ToBoot4Packages,
            globalIgnoreRules = fileRules + inlineRules,
        )

        val report = try {
            if (hasManifest) {
                val manifestFile = manifest!!
                if (!manifestFile.isFile) {
                    throw MojoExecutionException("Fleet manifest does not exist: ${manifestFile.absolutePath}")
                }
                engine.diffManifest(
                    manifestPath = manifestFile.toPath(),
                    fleetNameOverride = fleetName?.takeIf { it.isNotBlank() },
                    baselineLabelOverride = baselineLabel?.takeIf { it.isNotBlank() },
                    targetLabelOverride = targetLabel?.takeIf { it.isNotBlank() },
                )
            } else {
                val bDir = baselineDir!!
                val tDir = targetDir!!
                if (!bDir.isDirectory) {
                    throw MojoExecutionException("Baseline snapshots directory does not exist: ${bDir.absolutePath}")
                }
                if (!tDir.isDirectory) {
                    throw MojoExecutionException("Target snapshots directory does not exist: ${tDir.absolutePath}")
                }
                engine.diffDirectories(
                    baselineDir = bDir.toPath(),
                    targetDir = tDir.toPath(),
                    fleetName = fleetName?.takeIf { it.isNotBlank() } ?: "default-fleet",
                    baselineLabel = baselineLabel?.takeIf { it.isNotBlank() } ?: bDir.name,
                    targetLabel = targetLabel?.takeIf { it.isNotBlank() } ?: tDir.name,
                )
            }
        } catch (ex: MojoExecutionException) {
            throw ex
        } catch (ex: Exception) {
            throw MojoExecutionException("Failed to execute BootTruth fleet diff: ${ex.message}", ex)
        }

        val rendered = try {
            FleetReportFormatter.format(report, format, workingDirectory = effectiveBaseDir)
        } catch (ex: IllegalArgumentException) {
            throw MojoExecutionException(ex.message ?: "Invalid BootTruth fleet diff format.", ex)
        }

        rendered.lineSequence().forEach { line -> log.info(line) }

        outputFile?.let { file ->
            try {
                val outPath = file.toPath()
                outPath.parent?.let { Files.createDirectories(it) }
                Files.writeString(outPath, rendered, StandardCharsets.UTF_8)
            } catch (ex: Exception) {
                throw MojoExecutionException("Failed to write BootTruth fleet report to ${file.absolutePath}", ex)
            }
        }

        attestationOutputFile?.let { file ->
            try {
                val attPath = file.toPath()
                if (Files.isSymbolicLink(attPath)) {
                    throw MojoExecutionException("Refusing to write attestation report to symbolic link: ${file.absolutePath}")
                }
                attPath.parent?.let { Files.createDirectories(it) }
                Files.writeString(attPath, FleetReportFormatter.formatAttestationJson(report), StandardCharsets.UTF_8)
            } catch (ex: MojoExecutionException) {
                throw ex
            } catch (ex: Exception) {
                throw MojoExecutionException("Failed to write BootTruth fleet attestation to ${file.absolutePath}", ex)
            }
        }

        if (failOnRegression && report.hasRegressions) {
            throw MojoFailureException(
                "BootTruth fleet diff '${report.fleetName}' failed (${report.verdict}): " +
                    "${report.summary.driftedServices} drifted, " +
                    "${report.summary.missingTargetServices} missing target, " +
                    "${report.summary.errorServices} error service(s).",
            )
        }
    }
}
