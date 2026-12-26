plugins {
    application
    `java-library`
}

dependencies {
    api(project(":boot-truth-diff"))
    implementation(libs.jackson.databind)
}

application {
    mainClass.set("eu.grupavii.boottruth.autofix.BootTruthAutoFixCliKt")
}

tasks.named<Jar>("jar") {
    manifest {
        attributes["Implementation-Version"] = project.version.toString()
    }
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}
