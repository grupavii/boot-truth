package eu.grupavii.boottruth.gradle

import eu.grupavii.boottruth.diff.DriftIgnoreRules
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Gradle plugin (`eu.grupavii.boottruth.diff`) registering the `bootTruthDiff` extension and verification task.
 */
public class BootTruthDiffPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val extension = project.extensions.create(EXTENSION_NAME, BootTruthDiffExtension::class.java).apply {
            format.convention("text")
            failOnRegression.convention(true)
            normalizeBoot3ToBoot4Packages.convention(true)
            ignorePatterns.convention(emptyList())
            fleet.format.convention("text")
            fleet.failOnRegression.convention(true)
            fleet.normalizeBoot3ToBoot4Packages.convention(true)
            fleet.ignorePatterns.convention(emptyList())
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

        project.tasks.register(FLEET_TASK_NAME, BootTruthFleetDiffTask::class.java) { task ->
            task.group = "verification"
            task.description = "Runs multi-service Spring Boot /actuator/conditions fleet drift checks and exports SHA-256 attestations."
            task.baselineDir.convention(extension.fleet.baselineDir)
            task.targetDir.convention(extension.fleet.targetDir)
            task.manifest.convention(extension.fleet.manifest)
            task.fleetName.convention(extension.fleet.fleetName)
            task.baselineLabel.convention(extension.fleet.baselineLabel)
            task.targetLabel.convention(extension.fleet.targetLabel)
            task.format.convention(extension.fleet.format)
            task.failOnRegression.convention(extension.fleet.failOnRegression)
            task.normalizeBoot3ToBoot4Packages.convention(extension.fleet.normalizeBoot3ToBoot4Packages)
            task.ignorePatterns.convention(extension.fleet.ignorePatterns)
            task.ignoreFile.convention(extension.fleet.ignoreFile)
            task.outputFile.convention(extension.fleet.outputFile)
            task.attestationOutputFile.convention(extension.fleet.attestationOutputFile)
            task.projectDirectory.convention(project.layout.projectDirectory)
        }
    }

    public companion object {
        public const val EXTENSION_NAME: String = "bootTruthDiff"
        public const val TASK_NAME: String = "bootTruthDiff"
        public const val FLEET_TASK_NAME: String = "bootTruthFleetDiff"
    }
}
