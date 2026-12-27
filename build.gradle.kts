import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository
import org.gradle.api.tasks.bundling.Zip
import org.gradle.plugins.signing.SigningExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.spring) apply false
    alias(libs.plugins.spring.boot) apply false
}

val publishableModuleDescriptions = mapOf(
    "boot-truth-core" to "Core Spring Boot 4 @Conditional orphaned-property guard and live property-value verification engine.",
    "boot-truth-junit" to "Fluent JUnit 5 & AssertJ infrastructure contract assertions for Spring Boot tests.",
    "boot-truth-starter" to "Opt-in Spring Boot 4 auto-configuration starter verifying orphaned properties and live bean state at startup.",
    "boot-truth-diff" to "Standalone zero-Spring /actuator/conditions JSON snapshot diff engine and CLI for Spring Boot 3 to 4 upgrades.",
    "boot-truth-autofix" to "Standalone zero-Spring deterministic, format-preserving auto-remediation engine and CLI for Spring Boot 3 to 4 config and starter traps.",
    "boot-truth-gradle-plugin" to "Gradle plugin (eu.grupavii.boottruth.diff) for running /actuator/conditions drift checks in Gradle builds.",
    "boot-truth-maven-plugin" to "Maven plugin (boot-truth:diff) for running /actuator/conditions drift checks in Maven verify builds.",
)

val centralStagingDir = layout.buildDirectory.dir("central-staging")

val cleanCentralStaging = tasks.register<Delete>("cleanCentralStaging") {
    delete(centralStagingDir)
}

allprojects {
    group = providers.gradleProperty("group").getOrElse("eu.grupavii.boottruth")
    version = providers.gradleProperty("version").getOrElse("1.0.0")

    repositories {
        mavenCentral()
    }
}

subprojects {
    apply(plugin = "org.jetbrains.kotlin.jvm")

    dependencies {
        add("implementation", platform(rootProject.libs.spring.boot.dependencies))
        add("testImplementation", platform(rootProject.libs.spring.boot.dependencies))
        add("testImplementation", rootProject.libs.junit.jupiter)
        add("testImplementation", rootProject.libs.assertj.core)
        add("testRuntimeOnly", rootProject.libs.junit.platform.launcher)
    }

    extensions.configure<JavaPluginExtension> {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
            freeCompilerArgs.addAll("-Xjsr305=strict", "-java-parameters", "-Xemit-jvm-type-annotations")
        }
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }

    val moduleDescription = publishableModuleDescriptions[name]
    if (moduleDescription != null) {
        description = moduleDescription
        apply(plugin = "maven-publish")
        apply(plugin = "signing")

        extensions.configure<KotlinJvmProjectExtension> {
            explicitApi()
            @OptIn(ExperimentalAbiValidation::class)
            abiValidation()
        }

        extensions.configure<JavaPluginExtension> {
            withSourcesJar()
            withJavadocJar()
        }

        tasks.withType<PublishToMavenRepository>().configureEach {
            if (name.endsWith("ToCentralStagingRepository")) {
                mustRunAfter(cleanCentralStaging)
            }
        }

        afterEvaluate {
            val publishingExt = extensions.getByType<PublishingExtension>()
            publishingExt.repositories {
                maven {
                    name = "centralStaging"
                    url = uri(centralStagingDir)
                }
                maven {
                    name = "githubPackages"
                    val githubRepo = System.getenv("GITHUB_REPOSITORY")
                        ?.takeIf { it.isNotBlank() }
                        ?: "grupavii/boot-truth"
                    url = uri("https://maven.pkg.github.com/$githubRepo")
                    credentials {
                        username = System.getenv("GITHUB_ACTOR")
                            ?: project.findProperty("gpr.user")?.toString()
                        password = System.getenv("GITHUB_TOKEN")
                            ?: project.findProperty("gpr.key")?.toString()
                    }
                }
            }

            if (!plugins.hasPlugin("java-gradle-plugin")) {
                publishingExt.publications.create<MavenPublication>("mavenJava") {
                    from(components["java"])
                    if (project.name == "boot-truth-maven-plugin") {
                        pom.packaging = "maven-plugin"
                    }
                }
            }

            publishingExt.publications.withType<MavenPublication>().configureEach {
                versionMapping {
                    usage("java-api") {
                        fromResolutionOf("runtimeClasspath")
                    }
                    usage("java-runtime") {
                        fromResolutionResult()
                    }
                }
                pom {
                    if (!name.isPresent || name.get().isBlank()) {
                        name.set(project.name)
                    }
                    if (!description.isPresent || description.get().isBlank()) {
                        description.set(moduleDescription)
                    }
                    url.set("https://github.com/grupavii/boot-truth")
                    inceptionYear.set("2026")
                    licenses {
                        license {
                            name.set("Apache-2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                            distribution.set("repo")
                        }
                    }
                    developers {
                        developer {
                            id.set("szymonkaczorowski")
                            name.set("Szymon Kaczorowski")
                            organization.set("Grupa VII")
                            organizationUrl.set("https://grupavii.eu")
                        }
                    }
                    scm {
                        connection.set("scm:git:git://github.com/grupavii/boot-truth.git")
                        developerConnection.set("scm:git:ssh://git@github.com/grupavii/boot-truth.git")
                        url.set("https://github.com/grupavii/boot-truth")
                    }
                }
            }

            val signingKey = System.getenv("SIGNING_KEY")
                ?: project.findProperty("signingKey")?.toString()
            val signingPassword = System.getenv("SIGNING_PASSWORD")
                ?: project.findProperty("signingPassword")?.toString()
            val requireSigning = project.findProperty("requireSigning")?.toString()?.toBoolean() == true

            extensions.configure<SigningExtension> {
                isRequired = requireSigning
                if (!signingKey.isNullOrBlank()) {
                    useInMemoryPgpKeys(signingKey, signingPassword.orEmpty())
                    sign(publishingExt.publications)
                } else if (requireSigning) {
                    sign(publishingExt.publications)
                }
            }
        }
    }
}

val publishAllToGitHubPackages = tasks.register("publishAllToGitHubPackages") {
    group = "publishing"
    description = "Publishes all 7 release modules (including Gradle plugin marker) to GitHub Packages."
    publishableModuleDescriptions.keys.forEach { moduleName ->
        dependsOn(project(":$moduleName").tasks.named("publishAllPublicationsToGithubPackagesRepository"))
    }
}

val stageCentralPublications = tasks.register("stageCentralPublications") {
    group = "publishing"
    description = "Publishes all release modules to the local Maven Central staging directory."
    dependsOn(cleanCentralStaging)
    publishableModuleDescriptions.keys.forEach { moduleName ->
        val publishTask = project(":$moduleName").tasks.named("publishAllPublicationsToCentralStagingRepository")
        publishTask.configure {
            mustRunAfter(cleanCentralStaging)
        }
        dependsOn(publishTask)
    }
}

tasks.register<Zip>("packageCentralBundle") {
    group = "publishing"
    description = "Creates a Maven Central Portal upload ZIP bundle with POMs, sources, Javadoc, checksums, and signatures."
    dependsOn(stageCentralPublications)
    from(centralStagingDir) {
        exclude("**/maven-metadata.xml*")
    }
    archiveFileName.set("boot-truth-central-bundle-${project.version}.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
}
