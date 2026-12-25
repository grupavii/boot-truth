package eu.grupavii.boottruth.gradle

import eu.grupavii.boottruth.diff.DriftIgnoreRules
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Gradle plugin (`eu.grupavii.boottruth.diff`) registering the `bootTruthDiff` extension and verification task.
 */
class BootTruthDiffPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val defaultIgnoreFile = project.layout.projectDirectory.file(DriftIgnoreRules.DEFAULT_IGNORE_FILE_NAME)
        val extension = project.extensions.create(EXTENSION_NAME, BootTruthDiffExtension::class.java).apply {
            format.convention("text")
            failOnRegression.convention(true)
            normalizeBoot3ToBoot4Packages.convention(true)
            ignorePatterns.convention(emptyList())
            if (defaultIgnoreFile.asFile.isFile) {
                ignoreFile.convention(defaultIgnoreFile)
            }
        }

        project.tasks.register(TASK_NAME, BootTruthDiffTask::class.java) { task ->
            task.group = "verification"
            task.description = "Compares two Spring Boot /actuator/conditions JSON snapshots and detects auto-configuration drift."
            task.baseline.convention(extension.baseline)
            task.target.convention(extension.target)
            task.format.convention(extension.format)
            task.failOnRegression.convention(extension.failOnRegression)
            task.normalizeBoot3ToBoot4Packages.convention(extension.normalizeBoot3ToBoot4Packages)
            task.ignorePatterns.convention(extension.ignorePatterns)
            task.ignoreFile.convention(extension.ignoreFile)
            task.outputFile.convention(extension.outputFile)
            task.projectDirectory.convention(project.layout.projectDirectory)
        }
    }

    companion object {
        const val EXTENSION_NAME: String = "bootTruthDiff"
        const val TASK_NAME: String = "bootTruthDiff"
    }
}
