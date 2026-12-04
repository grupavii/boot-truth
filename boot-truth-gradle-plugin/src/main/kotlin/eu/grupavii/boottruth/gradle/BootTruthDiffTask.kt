package eu.grupavii.boottruth.gradle

import eu.grupavii.boottruth.diff.ActuatorConditionsParser
import eu.grupavii.boottruth.diff.ConditionsDiffEngine
import eu.grupavii.boottruth.diff.DiffReportFormatter
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * Configuration-cache-friendly Gradle task comparing two `/actuator/conditions` JSON snapshots
 * using `boot-truth-diff`.
 */
abstract class BootTruthDiffTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val baseline: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val target: RegularFileProperty

    @get:Input
    abstract val format: Property<String>

    @get:Input
    abstract val failOnRegression: Property<Boolean>

    @get:Input
    abstract val normalizeBoot3ToBoot4Packages: Property<Boolean>

    @get:Optional
    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun diff() {
        val baselinePath = baseline.get().asFile.toPath()
        val targetPath = target.get().asFile.toPath()

        val parser = ActuatorConditionsParser()
        val baselineSnapshot = parser.parse(baselinePath)
        val targetSnapshot = parser.parse(targetPath)

        val engine = ConditionsDiffEngine(
            normalizeBoot3ToBoot4Packages = normalizeBoot3ToBoot4Packages.get(),
        )
        val report = engine.diff(baselineSnapshot, targetSnapshot)

        val rendered = try {
            DiffReportFormatter.format(report, format.get())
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
