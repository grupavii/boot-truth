plugins {
    application
}

dependencies {
    implementation(libs.jackson.databind)
}

application {
    mainClass.set("eu.grupavii.boottruth.diff.BootTruthDiffCliKt")
}

tasks.named<Jar>("jar") {
    manifest {
        attributes["Implementation-Version"] = project.version.toString()
    }
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}

tasks.register<Jar>("fatJar") {
    group = "distribution"
    description = "Builds a standalone executable fat JAR for boot-truth-diff."
    archiveClassifier.set("all")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes["Main-Class"] = application.mainClass.get()
        attributes["Implementation-Title"] = "boot-truth-diff"
        attributes["Implementation-Version"] = project.version.toString()
    }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.endsWith(".jar") }
            .map { zipTree(it) }
    }) {
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/MANIFEST.MF", "module-info.class")
    }
}
