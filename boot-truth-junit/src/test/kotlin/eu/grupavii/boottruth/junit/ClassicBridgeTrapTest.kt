package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.Attributes
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

/**
 * Trap proof:
 * Spring Boot 4 provides temporary migration bridge JARs (`spring-boot-autoconfigure-classic`,
 * `spring-boot-starter-classic`, `spring-boot-starter-test-classic`) that re-bundle all modular
 * auto-configurations. Keeping them permanently masks missing modular starters until removal.
 *
 * `BT-CLASSIC-001` (`ClassicBridgeDetector` + `BootTruthAssertions.assertNoClassicBridgeJars()`)
 * inspects `META-INF/MANIFEST.MF` entries via the context [ClassLoader] to catch permanent
 * migration crutches with zero false positives against clean modular Boot 4 classpaths.
 */
class ClassicBridgeTrapTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `passes cleanly when no Spring Boot 4 classic bridge JARs are on the classpath`() {
        ApplicationContextRunner()
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoClassicBridgeJars()
                    .assertNoClassicBridgeJars(includeTestBridges = false)
            }
    }

    @Test
    fun `BT-CLASSIC-001 catches spring-boot-autoconfigure-classic bridge JARs via assertNoClassicBridgeJars`() {
        val classicJar = createBridgeJar(
            fileName = "spring-boot-autoconfigure-classic-4.2.0.jar",
            automaticModuleName = "spring.boot.autoconfigure.classic",
            implementationTitle = "Spring Boot AutoConfigure Classic",
            implementationVersion = "4.2.0",
        )
        val modulesJar = createBridgeJar(
            fileName = "spring-boot-autoconfigure-classic-modules-4.2.0.jar",
            automaticModuleName = "spring.boot.autoconfigure.classic.modules",
            implementationTitle = "Spring Boot AutoConfigure Classic Modules",
            implementationVersion = "4.2.0",
        )

        URLClassLoader(
            arrayOf(classicJar.toUri().toURL(), modulesJar.toUri().toURL()),
            this::class.java.classLoader,
        ).use { loader ->
            ApplicationContextRunner()
                .withClassLoader(loader)
                .run { context ->
                    assertThatThrownBy {
                        BootTruthAssertions.verify(context).assertNoClassicBridgeJars()
                    }
                        .isInstanceOf(AssertionError::class.java)
                        .hasMessageContaining("BT-CLASSIC-001")
                        .hasMessageContaining("org.springframework.boot:spring-boot-autoconfigure-classic:4.2.0 [RUNTIME]")
                        .hasMessageContaining("org.springframework.boot:spring-boot-autoconfigure-classic-modules:4.2.0 [RUNTIME]")
                        .hasMessageContaining("modular starters")
                }
        }
    }

    @Test
    fun `assertNoClassicBridgeJars can optionally exclude test classic bridge JARs`() {
        val testClassicJar = createBridgeJar(
            fileName = "spring-boot-starter-test-classic-4.2.0.jar",
            automaticModuleName = "spring.boot.starter.test.classic",
            implementationTitle = "Classic starter for testing Spring Boot applications",
            implementationVersion = "4.2.0",
        )

        URLClassLoader(arrayOf(testClassicJar.toUri().toURL()), this::class.java.classLoader).use { loader ->
            ApplicationContextRunner()
                .withClassLoader(loader)
                .run { context ->
                    assertThatThrownBy {
                        BootTruthAssertions.verify(context).assertNoClassicBridgeJars()
                    }
                        .isInstanceOf(AssertionError::class.java)
                        .hasMessageContaining("BT-CLASSIC-001")
                        .hasMessageContaining("spring-boot-starter-test-classic:4.2.0 [TEST]")

                    BootTruthAssertions.verify(context)
                        .assertNoClassicBridgeJars(includeTestBridges = false)
                }
        }
    }

    private fun createBridgeJar(
        fileName: String,
        automaticModuleName: String,
        implementationTitle: String,
        implementationVersion: String,
    ): Path {
        val jarPath = tempDir.resolve(fileName)
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue("Automatic-Module-Name", automaticModuleName)
            mainAttributes.putValue("Built-By", "Spring")
            mainAttributes.putValue("Implementation-Title", implementationTitle)
            mainAttributes.putValue("Implementation-Version", implementationVersion)
        }
        JarOutputStream(Files.newOutputStream(jarPath), manifest).use { /* manifest-only bridge JAR */ }
        return jarPath
    }
}
