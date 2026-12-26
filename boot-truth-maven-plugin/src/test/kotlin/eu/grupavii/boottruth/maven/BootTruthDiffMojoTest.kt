package eu.grupavii.boottruth.maven

import org.apache.maven.plugin.MojoExecutionException
import org.apache.maven.plugin.MojoFailureException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory

class BootTruthDiffMojoTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `succeeds on clean Boot 3 to Boot 4 package relocations and writes output report`() {
        val baseline = tempDir.resolve("baseline.json")
        val target = tempDir.resolve("target.json")
        val output = tempDir.resolve("reports/boot-truth/diff.md")

        Files.writeString(
            baseline,
            """
            {
              "contexts": {
                "application": {
                  "positiveMatches": {
                    "org.springframework.boot.autoconfigure.jdbc.DataSourceConfiguration${'$'}Hikari": [
                      { "condition": "OnMissingBeanCondition", "message": "did not find any beans" }
                    ]
                  },
                  "negativeMatches": {},
                  "exclusions": []
                }
              }
            }
            """.trimIndent(),
        )
        Files.writeString(
            target,
            """
            {
              "contexts": {
                "application": {
                  "positiveMatches": {
                    "org.springframework.boot.jdbc.autoconfigure.DataSourceConfiguration${'$'}Hikari": [
                      { "condition": "OnMissingBeanCondition", "message": "did not find any beans" }
                    ]
                  },
                  "negativeMatches": {},
                  "exclusions": []
                }
              }
            }
            """.trimIndent(),
        )

        val mojo = BootTruthDiffMojo().apply {
            this.baseline = baseline.toFile()
            this.target = target.toFile()
            this.format = "markdown"
            this.failOnRegression = true
            this.outputFile = output.toFile()
        }

        mojo.execute()

        assertThat(output).exists()
        assertThat(Files.readString(output)).contains("BootTruth Conditions Diff - `CLEAN`")
    }

    @Test
    fun `throws MojoFailureException on sample Boot 3 to Boot 4 drift after writing Markdown report`() {
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val output = tempDir.resolve("diff.md")

        val mojo = BootTruthDiffMojo().apply {
            baseline = repoRoot.resolve("samples/baseline-boot3.json").toFile()
            target = repoRoot.resolve("samples/target-boot4.json").toFile()
            format = "markdown"
            failOnRegression = true
            outputFile = output.toFile()
        }

        assertThatThrownBy { mojo.execute() }
            .isInstanceOf(MojoFailureException::class.java)
            .hasMessageContaining("BootTruth detected Spring Boot auto-configuration drift")

        assertThat(output).exists()
        assertThat(Files.readString(output))
            .contains("DRIFT DETECTED")
            .contains("CaffeineCacheConfiguration")
            .contains("spring-boot-starter-kafka")
            .contains("ServletWebSecurityAutoConfiguration")
    }

    @Test
    fun `allows drift when failOnRegression is false and writes JSON report`() {
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val output = tempDir.resolve("diff.json")

        val mojo = BootTruthDiffMojo().apply {
            baseline = repoRoot.resolve("samples/baseline-boot3.json").toFile()
            target = repoRoot.resolve("samples/target-boot4.json").toFile()
            format = "json"
            failOnRegression = false
            outputFile = output.toFile()
        }

        mojo.execute()

        assertThat(output).exists()
        assertThat(Files.readString(output))
            .contains("\"regressions\"")
            .contains("\"disappeared\"")
            .contains("\"splitWarnings\"")
    }

    @Test
    fun `suppresses allowlisted drifts via ignoreFile and ignorePatterns so failOnRegression succeeds cleanly`() {
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val output = tempDir.resolve("diff-suppressed.md")
        val ignoreFile = tempDir.resolve(".boot-truth-ignore")
        Files.writeString(
            ignoreFile,
            """
            # Approved Boot 3 -> 4 suppressions
            regression:CaffeineCacheConfiguration
            disappeared:KafkaAutoConfiguration
            """.trimIndent(),
        )

        val mojo = BootTruthDiffMojo().apply {
            baseline = repoRoot.resolve("samples/baseline-boot3.json").toFile()
            target = repoRoot.resolve("samples/target-boot4.json").toFile()
            format = "markdown"
            failOnRegression = true
            this.ignoreFile = ignoreFile.toFile()
            this.ignorePatterns = listOf("split:SecurityAutoConfiguration")
            outputFile = output.toFile()
        }

        mojo.execute()

        assertThat(output).exists()
        assertThat(Files.readString(output))
            .contains("BootTruth Conditions Diff - `CLEAN`")
            .contains("Suppressed (Allowlisted)")
            .contains("KafkaAutoConfiguration")

        val missingIgnoreMojo = BootTruthDiffMojo().apply {
            baseline = repoRoot.resolve("samples/baseline-boot3.json").toFile()
            target = repoRoot.resolve("samples/target-boot4.json").toFile()
            this.ignoreFile = tempDir.resolve("missing.ignore").toFile()
        }
        assertThatThrownBy { missingIgnoreMojo.execute() }
            .isInstanceOf(MojoExecutionException::class.java)
            .hasMessageContaining("BootTruth ignore file does not exist")
    }

    @Test
    fun `skips execution when skip is true`() {
        val mojo = BootTruthDiffMojo().apply {
            skip = true
        }

        mojo.execute()
    }

    @Test
    fun `throws MojoExecutionException for missing files or invalid format`() {
        val missingBaseline = BootTruthDiffMojo().apply {
            baseline = tempDir.resolve("missing.json").toFile()
            target = tempDir.resolve("also-missing.json").toFile()
        }
        assertThatThrownBy { missingBaseline.execute() }
            .isInstanceOf(MojoExecutionException::class.java)
            .hasMessageContaining("Baseline conditions snapshot does not exist")

        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val invalidFormat = BootTruthDiffMojo().apply {
            baseline = repoRoot.resolve("samples/baseline-boot3.json").toFile()
            target = repoRoot.resolve("samples/target-boot4.json").toFile()
            format = "xml"
        }
        assertThatThrownBy { invalidFormat.execute() }
            .isInstanceOf(MojoExecutionException::class.java)
            .hasMessageContaining("Unsupported BootTruth diff format")
    }

    @Test
    fun `Maven plugin descriptor stays synchronized with all BootTruth Mojo classes and parameters`() {
        val stream = javaClass.classLoader.getResourceAsStream("META-INF/maven/plugin.xml")
        assertThat(stream).isNotNull()

        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stream!!)
        val version = document.getElementsByTagName("version").item(0).textContent.trim()
        val goalPrefix = document.getElementsByTagName("goalPrefix").item(0).textContent.trim()
        assertThat(version).doesNotContain("@projectVersion@").isNotBlank()
        assertThat(goalPrefix).isEqualTo("boot-truth")

        val mojoNodes = document.getElementsByTagName("mojo")
        val declaredGoals = mutableListOf<String>()
        for (m in 0 until mojoNodes.length) {
            val mojoElem = mojoNodes.item(m) as org.w3c.dom.Element
            val goal = mojoElem.getElementsByTagName("goal").item(0).textContent.trim()
            val implementation = mojoElem.getElementsByTagName("implementation").item(0).textContent.trim()
            declaredGoals += goal

            val mojoClass = Class.forName(implementation)
            val paramNodes = mojoElem.getElementsByTagName("parameter")
            val xmlParamNames = mutableListOf<String>()
            for (i in 0 until paramNodes.length) {
                val element = paramNodes.item(i) as org.w3c.dom.Element
                val name = element.getElementsByTagName("name").item(0).textContent.trim()
                val declaredType = element.getElementsByTagName("type").item(0).textContent.trim()
                xmlParamNames += name
                val field = mojoClass.getDeclaredField(name)
                assertThat(field.type.name)
                    .withFailMessage("Mojo '$goal' field '$name' type mismatch with META-INF/maven/plugin.xml")
                    .isEqualTo(declaredType)
            }

            val mojoFieldNames = mojoClass.declaredFields
                .filterNot { it.isSynthetic }
                .map { it.name }
                .sorted()

            assertThat(xmlParamNames.sorted())
                .withFailMessage("Mojo '$goal' parameters out of sync with $implementation")
                .isEqualTo(mojoFieldNames)
        }

        assertThat(declaredGoals).containsExactlyInAnyOrder("diff", "fleet-diff")
    }

    @Test
    fun `resolves default boot-truth-ignore and SARIF relative URIs against module projectBaseDir`() {
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val moduleDir = Files.createDirectories(tempDir.resolve("payments-module"))
        val targetCopy = Files.createDirectories(moduleDir.resolve("snapshots")).resolve("target.json")
        Files.copy(repoRoot.resolve("samples/target-boot4.json"), targetCopy)
        Files.writeString(
            moduleDir.resolve(".boot-truth-ignore"),
            """
            regression:CaffeineCacheConfiguration
            disappeared:KafkaAutoConfiguration
            split:SecurityAutoConfiguration
            """.trimIndent(),
        )
        val sarifOut = moduleDir.resolve("target/boot-truth.sarif")

        val mojo = BootTruthDiffMojo().apply {
            baseline = repoRoot.resolve("samples/baseline-boot3.json").toFile()
            target = targetCopy.toFile()
            format = "sarif"
            failOnRegression = true
            outputFile = sarifOut.toFile()
            projectBaseDir = moduleDir.toFile()
        }

        mojo.execute()

        assertThat(sarifOut).exists()
        assertThat(Files.readString(sarifOut))
            .contains("\"version\" : \"2.1.0\"")
            .contains("\"uri\" : \"snapshots/target.json\"")
            .contains("\"kind\" : \"external\"")
    }
}
