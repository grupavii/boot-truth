package eu.grupavii.boottruth.gradle

import eu.grupavii.boottruth.diff.DriftIgnoreRules
import eu.grupavii.boottruth.diff.FleetDiffEngine
import eu.grupavii.boottruth.diff.FleetReportFormatter
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Configuration-cache-friendly Gradle task running multi-service `/actuator/conditions` fleet
 * diffs and SHA-256 attestation exports via `boot-truth-diff`.
 */
public abstract class BootTruthFleetDiffTask : DefaultTask() {

    @get:Optional
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val baselineDir: DirectoryProperty

    @get:Optional
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val targetDir: DirectoryProperty

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val manifest: RegularFileProperty

    @get:Optional
    @get:Input
    public abstract val fleetName: Property<String>

    @get:Optional
    @get:Input
    public abstract val baselineLabel: Property<String>

    @get:Optional
    @get:Input
    public abstract val targetLabel: Property<String>

    @get:Input
    public abstract val format: Property<String>

    @get:Input
    public abstract val failOnRegression: Property<Boolean>

    @get:Input
    public abstract val normalizeBoot3ToBoot4Packages: Property<Boolean>

    @get:Input
    public abstract val ignorePatterns: ListProperty<String>

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val ignoreFile: RegularFileProperty

    @get:Optional
    @get:OutputFile
    public abstract val outputFile: RegularFileProperty

    @get:Optional
    @get:OutputFile
    public abstract val attestationOutputFile: RegularFileProperty

    @get:Internal
    public abstract val projectDirectory: DirectoryProperty

    @TaskAction
    public fun diffFleet() {
        val hasManifest = manifest.isPresent
        val hasDirs = baselineDir.isPresent || targetDir.isPresent
        if (hasManifest && hasDirs) {
            throw GradleException(
                "Configure either 'manifest' or 'baselineDir'+'targetDir' for bootTruthFleetDiff, not both.",
            )
        }
        if (!hasManifest && (!baselineDir.isPresent || !targetDir.isPresent)) {
            throw GradleException(
                "bootTruthFleetDiff requires either 'manifest' or both 'baselineDir' and 'targetDir'.",
            )
        }

        val baseDir = if (projectDirectory.isPresent) {
            projectDirectory.get().asFile.toPath()
        } else {
            Path.of("").toAbsolutePath().normalize()
        }

        val fileRules = when {
            ignoreFile.isPresent -> {
                try {
                    DriftIgnoreRules.fromFile(ignoreFile.get().asFile.toPath())
                } catch (ex: Exception) {
                    throw GradleException(
                        "Failed to load BootTruth ignore file '${ignoreFile.get().asFile}': ${ex.message}",
                        ex,
                    )
                }
            }
            else -> {
                val defaultIgnorePath = baseDir.resolve(DriftIgnoreRules.DEFAULT_IGNORE_FILE_NAME)
                if (Files.isRegularFile(defaultIgnorePath)) {
                    try {
                        DriftIgnoreRules.fromFile(defaultIgnorePath)
                    } catch (ex: Exception) {
                        throw GradleException(
                            "Failed to load BootTruth ignore file '$defaultIgnorePath': ${ex.message}",
                            ex,
                        )
                    }
                } else {
                    DriftIgnoreRules.EMPTY
                }
            }
        }
        val inlineRules = try {
            DriftIgnoreRules.fromPatterns(ignorePatterns.getOrElse(emptyList()))
        } catch (ex: Exception) {
            throw GradleException("Invalid BootTruth ignorePatterns entry: ${ex.message}", ex)
        }

        val engine = FleetDiffEngine(
            normalizeBoot3ToBoot4Packages = normalizeBoot3ToBoot4Packages.get(),
            globalIgnoreRules = fileRules + inlineRules,
        )

        val report = try {
            if (hasManifest) {
                engine.diffManifest(
                    manifestPath = manifest.get().asFile.toPath(),
                    fleetNameOverride = fleetName.orNull?.takeIf { it.isNotBlank() },
                    baselineLabelOverride = baselineLabel.orNull?.takeIf { it.isNotBlank() },
                    targetLabelOverride = targetLabel.orNull?.takeIf { it.isNotBlank() },
                )
            } else {
                val bDir = baselineDir.get().asFile.toPath()
                val tDir = targetDir.get().asFile.toPath()
                engine.diffDirectories(
                    baselineDir = bDir,
                    targetDir = tDir,
                    fleetName = fleetName.orNull?.takeIf { it.isNotBlank() } ?: "default-fleet",
                    baselineLabel = baselineLabel.orNull?.takeIf { it.isNotBlank() }
                        ?: (bDir.fileName?.toString() ?: "baseline"),
                    targetLabel = targetLabel.orNull?.takeIf { it.isNotBlank() }
                        ?: (tDir.fileName?.toString() ?: "target"),
                )
            }
        } catch (ex: Exception) {
            throw GradleException("Failed to execute BootTruth fleet diff: ${ex.message}", ex)
        }

        val rendered = try {
            FleetReportFormatter.format(report, format.get(), workingDirectory = baseDir)
        } catch (ex: IllegalArgumentException) {
            throw GradleException(ex.message ?: "Invalid BootTruth fleet diff format.", ex)
        }

        logger.lifecycle(rendered)

        if (outputFile.isPresent) {
            val outPath = outputFile.get().asFile.toPath()
            outPath.parent?.let { Files.createDirectories(it) }
            Files.writeString(outPath, rendered, StandardCharsets.UTF_8)
        }

        if (attestationOutputFile.isPresent) {
            val attPath = attestationOutputFile.get().asFile.toPath()
            if (Files.isSymbolicLink(attPath)) {
                throw GradleException("Refusing to write attestation report to symbolic link: $attPath")
            }
            attPath.parent?.let { Files.createDirectories(it) }
            val attestationJson = FleetReportFormatter.formatAttestationJson(report)
            Files.writeString(attPath, attestationJson, StandardCharsets.UTF_8)
        }

        if (failOnRegression.get() && report.hasRegressions) {
            throw GradleException(
                "BootTruth fleet diff '${report.fleetName}' failed (${report.verdict}): " +
                    "${report.summary.driftedServices} drifted, " +
                    "${report.summary.missingTargetServices} missing target, " +
                    "${report.summary.errorServices} error service(s).",
            )
        }
    }
}
