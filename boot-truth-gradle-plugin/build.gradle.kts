plugins {
    alias(libs.plugins.gradle.plugin.publish)
}

dependencies {
    implementation(project(":boot-truth-diff"))
}

gradlePlugin {
    website.set("https://github.com/grupavii/boot-truth")
    vcsUrl.set("https://github.com/grupavii/boot-truth.git")

    plugins {
        create("bootTruthDiff") {
            id = "eu.grupavii.boottruth.diff"
            displayName = "BootTruth Conditions Diff Plugin"
            description = "Diffs Spring Boot /actuator/conditions snapshots (single-service and fleet mode with SHA-256 attestations) directly in Gradle builds."
            implementationClass = "eu.grupavii.boottruth.gradle.BootTruthDiffPlugin"
            tags.set(listOf("spring-boot", "spring-boot-4", "actuator", "conditions", "drift", "verification"))
        }
    }
}
