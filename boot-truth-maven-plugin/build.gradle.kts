import org.apache.tools.ant.filters.ReplaceTokens

dependencies {
    implementation(project(":boot-truth-diff"))
    compileOnly(libs.maven.plugin.api)
    compileOnly(libs.maven.plugin.annotations)

    testImplementation(libs.maven.plugin.api)
    testImplementation(libs.maven.plugin.annotations)
}

tasks.named<ProcessResources>("processResources") {
    val pluginVersion = project.version.toString()
    inputs.property("pluginVersion", pluginVersion)
    filesMatching("META-INF/maven/plugin.xml") {
        filter(mapOf("tokens" to mapOf("projectVersion" to pluginVersion)), ReplaceTokens::class.java)
    }
}
