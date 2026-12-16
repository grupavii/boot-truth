package eu.grupavii.boottruth.core

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

class ClassicBridgeDetectorTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `emits zero false positives on clean classpath and unrelated classic JARs like logback-classic`() {
        val logbackLikeJar = createManifestJar(
            fileName = "logback-classic-1.5.0.jar",
            automaticModuleName = "ch.qos.logback.classic",
            implementationTitle = "Logback Classic Module",
            implementationVersion = "1.5.0",
        )
        val unrelatedClassicJar = createManifestJar(
            fileName = "acme-classic-client-2.0.0.jar",
            automaticModuleName = "com.acme.classic.client",
            implementationTitle = "Acme Classic HTTP Client",
            implementationVersion = "2.0.0",
        )

        URLClassLoader(
            arrayOf(logbackLikeJar.toUri().toURL(), unrelatedClassicJar.toUri().toURL()),
            this::class.java.classLoader,
        ).use { loader ->
            val report = ClassicBridgeDetector().inspect(loader)
            assertThat(report.hasClassicBridgeJars).isFalse()
            assertThat(report.hasRuntimeBridgeJars).isFalse()
            assertThat(report.hasTestBridgeJars).isFalse()
            assertThat(report.hasErrors).isFalse()
            assertThat(report.detectedArtifacts).isEmpty()
            assertThat(report.formatReport()).contains("0 Spring Boot 4 classic bridge JARs detected")
        }
    }

    @Test
    fun `detects all Spring Boot 4 runtime and test classic bridge JARs with deterministic ordering and deduplication`() {
        val jars = listOf(
            createManifestJar(
                fileName = "spring-boot-starter-test-classic-4.2.0.jar",
                automaticModuleName = "spring.boot.starter.test.classic",
                implementationTitle = "Classic starter for testing Spring Boot applications",
                implementationVersion = "4.2.0",
            ),
            createManifestJar(
                fileName = "spring-boot-autoconfigure-classic-4.2.0.jar",
                automaticModuleName = "spring.boot.autoconfigure.classic",
                implementationTitle = "Spring Boot AutoConfigure Classic",
                implementationVersion = "4.2.0",
            ),
            createManifestJar(
                fileName = "spring-boot-autoconfigure-classic-duplicate-4.2.0.jar",
                automaticModuleName = "spring.boot.autoconfigure.classic",
                implementationTitle = "Spring Boot AutoConfigure Classic",
                implementationVersion = "4.2.0",
            ),
            createManifestJar(
                fileName = "spring-boot-autoconfigure-classic-modules-4.2.0.jar",
                automaticModuleName = "spring.boot.autoconfigure.classic.modules",
                implementationTitle = "Spring Boot AutoConfigure Classic Modules",
                implementationVersion = "4.2.0",
            ),
            createManifestJar(
                fileName = "spring-boot-starter-classic-4.2.0.jar",
                automaticModuleName = "spring.boot.starter.classic",
                implementationTitle = "Core classic starter, including full auto-configuration support, logging and YAML",
                implementationVersion = "4.2.0",
            ),
            createManifestJar(
                fileName = "spring-boot-test-classic-modules-4.2.0.jar",
                automaticModuleName = "spring.boot.test.classic.modules",
                implementationTitle = "Spring Boot Test Classic Modules",
                implementationVersion = "4.2.0",
            ),
        )

        URLClassLoader(jars.map { it.toUri().toURL() }.toTypedArray(), this::class.java.classLoader).use { loader ->
            val warnReport = ClassicBridgeDetector().inspect(loader)
            assertThat(warnReport.hasClassicBridgeJars).isTrue()
            assertThat(warnReport.hasRuntimeBridgeJars).isTrue()
            assertThat(warnReport.hasTestBridgeJars).isTrue()
            assertThat(warnReport.hasErrors).isFalse()
            assertThat(warnReport.detectedArtifacts.map { it.artifactId }).containsExactly(
                "spring-boot-autoconfigure-classic",
                "spring-boot-autoconfigure-classic-modules",
                "spring-boot-starter-classic",
                "spring-boot-starter-test-classic",
                "spring-boot-test-classic-modules",
            )
            assertThat(warnReport.formatReport())
                .contains("[WARN] BT-CLASSIC-001")
                .contains("org.springframework.boot:spring-boot-autoconfigure-classic:4.2.0 [RUNTIME]")
                .contains("org.springframework.boot:spring-boot-starter-test-classic:4.2.0 [TEST]")

            val runtimeOnlyReport = ClassicBridgeDetector().inspect(
                classLoader = loader,
                severity = RuleSeverity.ERROR,
                includeTestBridges = false,
            )
            assertThat(runtimeOnlyReport.hasErrors).isTrue()
            assertThat(runtimeOnlyReport.hasRuntimeBridgeJars).isTrue()
            assertThat(runtimeOnlyReport.hasTestBridgeJars).isFalse()
            assertThat(runtimeOnlyReport.detectedArtifacts.map { it.artifactId }).containsExactly(
                "spring-boot-autoconfigure-classic",
                "spring-boot-autoconfigure-classic-modules",
                "spring-boot-starter-classic",
            )
            assertThat(runtimeOnlyReport.formatReport()).contains("[ERROR] BT-CLASSIC-001")
        }
    }

    @Test
    fun `falls back to exact Spring Implementation-Title when Automatic-Module-Name is absent`() {
        val titleOnlyJar = createManifestJar(
            fileName = "repackaged-classic.jar",
            automaticModuleName = null,
            implementationTitle = "Spring Boot AutoConfigure Classic",
            implementationVersion = "4.0.10",
        )

        URLClassLoader(arrayOf(titleOnlyJar.toUri().toURL()), this::class.java.classLoader).use { loader ->
            val report = ClassicBridgeDetector().inspect(loader)
            assertThat(report.detectedArtifacts).hasSize(1)
            val artifact = report.detectedArtifacts.single()
            assertThat(artifact.artifactId).isEqualTo("spring-boot-autoconfigure-classic")
            assertThat(artifact.automaticModuleName).isEqualTo("spring.boot.autoconfigure.classic")
            assertThat(artifact.version).isEqualTo("4.0.10")
            assertThat(artifact.kind).isEqualTo(ClassicBridgeKind.RUNTIME)
        }
    }

    private fun createManifestJar(
        fileName: String,
        automaticModuleName: String?,
        implementationTitle: String?,
        implementationVersion: String?,
    ): Path {
        val jarPath = tempDir.resolve(fileName)
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            if (automaticModuleName != null) {
                mainAttributes.putValue("Automatic-Module-Name", automaticModuleName)
            }
            if (implementationTitle != null) {
                mainAttributes.putValue("Implementation-Title", implementationTitle)
            }
            if (implementationVersion != null) {
                mainAttributes.putValue("Implementation-Version", implementationVersion)
            }
        }
        JarOutputStream(Files.newOutputStream(jarPath), manifest).use { /* manifest-only bridge JAR */ }
        return jarPath
    }
}
