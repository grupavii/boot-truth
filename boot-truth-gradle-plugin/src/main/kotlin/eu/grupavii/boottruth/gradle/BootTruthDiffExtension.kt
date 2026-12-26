package eu.grupavii.boottruth.gradle

import org.gradle.api.Action
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Nested

/**
 * Gradle DSL configuration extension for the `eu.grupavii.boottruth.diff` plugin.
 *
 * Example usage in `build.gradle.kts`:
 * ```kotlin
 * bootTruthDiff {
 *     baseline.set(file("samples/baseline-boot3.json"))
 *     target.set(file("samples/target-boot4.json"))
 *     format.set("markdown")
 *     failOnRegression.set(true)
 *     ignorePatterns.addAll("disappeared:KafkaAutoConfiguration", "CaffeineCacheConfiguration")
 *     ignoreFile.set(file(".boot-truth-ignore"))
 *     outputFile.set(layout.buildDirectory.file("reports/boot-truth/diff.md"))
 *
 *     fleet {
 *         baselineDir.set(file("snapshots/boot3"))
 *         targetDir.set(file("snapshots/boot4"))
 *         fleetName.set("payments-fleet")
 *         format.set("markdown")
 *         attestationOutputFile.set(layout.buildDirectory.file("reports/boot-truth/attestation.json"))
 *     }
 * }
 * ```
 */
abstract class BootTruthDiffExtension {
    abstract val baseline: RegularFileProperty
    abstract val target: RegularFileProperty
    abstract val format: Property<String>
    abstract val failOnRegression: Property<Boolean>
    abstract val normalizeBoot3ToBoot4Packages: Property<Boolean>
    abstract val ignorePatterns: ListProperty<String>
    abstract val ignoreFile: RegularFileProperty
    abstract val outputFile: RegularFileProperty

    @get:Nested
    abstract val fleet: BootTruthFleetDiffExtension

    fun fleet(action: Action<in BootTruthFleetDiffExtension>) {
        action.execute(fleet)
    }
}

abstract class BootTruthFleetDiffExtension {
    abstract val baselineDir: DirectoryProperty
    abstract val targetDir: DirectoryProperty
    abstract val manifest: RegularFileProperty
    abstract val fleetName: Property<String>
    abstract val baselineLabel: Property<String>
    abstract val targetLabel: Property<String>
    abstract val format: Property<String>
    abstract val failOnRegression: Property<Boolean>
    abstract val normalizeBoot3ToBoot4Packages: Property<Boolean>
    abstract val ignorePatterns: ListProperty<String>
    abstract val ignoreFile: RegularFileProperty
    abstract val outputFile: RegularFileProperty
    abstract val attestationOutputFile: RegularFileProperty
}
