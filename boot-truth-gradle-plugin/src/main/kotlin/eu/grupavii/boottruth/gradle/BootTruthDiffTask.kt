package eu.grupavii.boottruth.gradle

import eu.grupavii.boottruth.diff.ActuatorConditionsParser
import eu.grupavii.boottruth.diff.ConditionsDiffEngine
import eu.grupavii.boottruth.diff.DiffReportFormatter
import eu.grupavii.boottruth.diff.DriftIgnoreRules
import eu.grupavii.boottruth.diff.SarifReportFormatter
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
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
 * Configuration-cache-friendly Gradle task comparing two `/actuator/conditions` JSON snapshots
 * using `boot-truth-diff`.
 */
public abstract class BootTruthDiffTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val baseline: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    public abstract val target: RegularFileProperty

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

    @get:Internal
    public abstract val projectDirectory: DirectoryProperty

    @TaskAction
    public fun diff() {
        val baselinePath = baseline.get().asFile.toPath()
        val targetPath = target.get().asFile.toPath()

        val parser = ActuatorConditionsParser()
        val baselineSnapshot = try {
            parser.parse(baselinePath)
        } catch (ex: Exception) {
            throw GradleException("Failed to parse baseline snapshot '$baselinePath': ${ex.message}", ex)
        }
        val targetSnapshot = try {
            parser.parse(targetPath)
        } catch (ex: Exception) {
            throw GradleException("Failed to parse target snapshot '$targetPath': ${ex.message}", ex)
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

        val engine = ConditionsDiffEngine(
            normalizeBoot3ToBoot4Packages = normalizeBoot3ToBoot4Packages.get(),
            ignoreRules = fileRules + inlineRules,
        )
        val report = engine.diff(baselineSnapshot, targetSnapshot)

        val targetUri = SarifReportFormatter.relativeArtifactUri(targetPath, baseDir)
        val rendered = try {
            DiffReportFormatter.format(report, format.get(), targetArtifactUri = targetUri)
        } catch (ex: IllegalArgumentException) {
            throw GradleException(ex.message ?: "Invalid BootTruth diff format.", ex)
        }

        logger.lifecycle(rendered)

        if (outputFile.isPresent) {
            val outPath = outputFile.get().asFile.toPath()
            outPath.parent?.let { Files.createDirectories(it) }
            Files.writeString(outPath, rendered, StandardCharsets.UTF_8)
        }

        if (failOnRegression.get() && report.hasRegressions) {
            throw GradleException(DiffReportFormatter.formatFailureSummary(report))
        }
    }
}
