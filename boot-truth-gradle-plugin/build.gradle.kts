plugins {
    `java-gradle-plugin`
}

dependencies {
    implementation(project(":boot-truth-diff"))
}

gradlePlugin {
    plugins {
        create("bootTruthDiff") {
            id = "eu.grupavii.boottruth.diff"
            displayName = "BootTruth Conditions Diff Plugin"
            description = "Diffs Spring Boot /actuator/conditions snapshots (Boot 3 -> Boot 4 or staging -> prod) directly in Gradle builds."
            implementationClass = "eu.grupavii.boottruth.gradle.BootTruthDiffPlugin"
        }
    }
}
