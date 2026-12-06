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
