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
public abstract class BootTruthDiffExtension {
    public abstract val baseline: RegularFileProperty
    public abstract val target: RegularFileProperty
    public abstract val format: Property<String>
    public abstract val failOnRegression: Property<Boolean>
    public abstract val normalizeBoot3ToBoot4Packages: Property<Boolean>
    public abstract val ignorePatterns: ListProperty<String>
    public abstract val ignoreFile: RegularFileProperty
    public abstract val outputFile: RegularFileProperty

    @get:Nested
    public abstract val fleet: BootTruthFleetDiffExtension

    public fun fleet(action: Action<in BootTruthFleetDiffExtension>) {
        action.execute(fleet)
    }
}

public abstract class BootTruthFleetDiffExtension {
    public abstract val baselineDir: DirectoryProperty
    public abstract val targetDir: DirectoryProperty
    public abstract val manifest: RegularFileProperty
    public abstract val fleetName: Property<String>
    public abstract val baselineLabel: Property<String>
    public abstract val targetLabel: Property<String>
    public abstract val format: Property<String>
    public abstract val failOnRegression: Property<Boolean>
    public abstract val normalizeBoot3ToBoot4Packages: Property<Boolean>
    public abstract val ignorePatterns: ListProperty<String>
    public abstract val ignoreFile: RegularFileProperty
    public abstract val outputFile: RegularFileProperty
    public abstract val attestationOutputFile: RegularFileProperty
}
