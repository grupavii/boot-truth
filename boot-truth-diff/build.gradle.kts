plugins {
    application
}

dependencies {
    implementation(libs.jackson.databind)
}

application {
    mainClass.set("eu.grupavii.boottruth.diff.BootTruthDiffCliKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}
