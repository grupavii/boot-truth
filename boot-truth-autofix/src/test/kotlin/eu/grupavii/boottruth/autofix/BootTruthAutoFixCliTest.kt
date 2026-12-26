package eu.grupavii.boottruth.autofix

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.ObjectMapper
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class BootTruthAutoFixCliTest {

    @Test
    fun `CLI dry-run exits 2 with unified diff, exports patch-out, and apply exits 0 idempotently`(@TempDir tempDir: Path) {
        val resources = Files.createDirectories(tempDir.resolve("src/main/resources"))
        val appYml = resources.resolve("application.yml")
        Files.writeString(
            appYml,
            """
            spring:
              graphql:
                path: /api/gql
              jpa:
                hibernate:
                  ddl-auto: validate
            """.trimIndent() + "\n",
        )

        val patchFile = tempDir.resolve("out/fix.patch")
        val dryOut = ByteArrayOutputStream()
        val dryErr = ByteArrayOutputStream()
        val dryCode = runAutoFixCli(
            args = arrayOf(
                "--project", tempDir.toString(),
                "--opt-in", "FIX-JPA-001",
                "--format", "markdown",
                "--patch-out", patchFile.toString(),
            ),
            out = PrintStream(dryOut, true, StandardCharsets.UTF_8),
            err = PrintStream(dryErr, true, StandardCharsets.UTF_8),
            workingDirectory = tempDir,
        )

        assertThat(dryCode).isEqualTo(2)
        assertThat(dryErr.toString(StandardCharsets.UTF_8)).isEmpty()
        assertThat(dryOut.toString(StandardCharsets.UTF_8))
            .contains("BootTruth AutoFix — `PATCHES READY (DRY-RUN)`")
            .contains("FIX-GRAPHQL-001")
            .contains("FIX-JPA-001")
        assertThat(patchFile).exists()
        assertThat(Files.readString(patchFile))
            .contains("--- a/src/main/resources/application.yml")
            .contains("+    open-in-view: false")

        // Apply mode exits 0 and writes JSON cleanly
        val applyOut = ByteArrayOutputStream()
        val applyCode = runAutoFixCli(
            args = arrayOf(
                "--project=${tempDir}",
                "--opt-in=FIX-JPA-001",
                "--apply",
                "--format=json",
            ),
            out = PrintStream(applyOut, true, StandardCharsets.UTF_8),
            err = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
            workingDirectory = tempDir,
        )
        assertThat(applyCode).isEqualTo(0)
        val json = ObjectMapper().readTree(applyOut.toString(StandardCharsets.UTF_8))
        assertThat(json.path("applied").asBoolean()).isTrue()
        assertThat(json.path("summary").path("filesPatched").asInt()).isEqualTo(1)

        // Subsequent dry-run exits 0 (clean / idempotent)
        val cleanCode = runAutoFixCli(
            args = arrayOf("--project", tempDir.toString(), "--opt-in", "FIX-JPA-001"),
            out = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
            err = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
            workingDirectory = tempDir,
        )
        assertThat(cleanCode).isEqualTo(0)
    }

    @Test
    fun `CLI supports --list-recipes, --help, --baseline+--target, --diagnostics, and rejects invalid arguments`(@TempDir tempDir: Path) {
        val listOut = ByteArrayOutputStream()
        assertThat(
            runAutoFixCli(
                args = arrayOf("--list-recipes"),
                out = PrintStream(listOut, true, StandardCharsets.UTF_8),
                err = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
            ),
        ).isEqualTo(0)
        assertThat(listOut.toString(StandardCharsets.UTF_8))
            .contains("FIX-MONGO-001")
            .contains("FIX-JPA-001")
            .contains("[OPT-IN]")

        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        Files.writeString(
            tempDir.resolve("build.gradle.kts"),
            "dependencies {\n    implementation(\"org.springframework.boot:spring-boot-starter-webmvc\")\n}\n",
        )
        val diagnosticsFile = tempDir.resolve("boottruth.json")
        Files.writeString(
            diagnosticsFile,
            """
            {
              "orphanedProperties": {
                "violations": [
                  {
                    "ruleId": "BT-JDBC-001",
                    "configuredProperties": ["spring.datasource.hikari.maximum-pool-size"],
                    "consumerStatus": "BACKED_OFF"
                  }
                ]
              },
              "liveVerification": { "violations": [] },
              "classicBridge": { "artifacts": [] }
            }
            """.trimIndent(),
        )

        val diffOut = ByteArrayOutputStream()
        val diffCode = runAutoFixCli(
            args = arrayOf(
                "--project", tempDir.toString(),
                "--baseline", repoRoot.resolve("samples/baseline-boot3.json").toString(),
                "--target", repoRoot.resolve("samples/target-boot4.json").toString(),
                "--diagnostics", diagnosticsFile.toString(),
                "--include-build-files",
                "--format", "text",
            ),
            out = PrintStream(diffOut, true, StandardCharsets.UTF_8),
            err = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
            workingDirectory = tempDir,
        )
        assertThat(diffCode).isEqualTo(2)
        assertThat(diffOut.toString(StandardCharsets.UTF_8))
            .contains("spring-boot-starter-kafka")
            .contains("BT-JDBC-001")
            .contains("defaultCandidate = false")

        // Invalid flags exit 1
        assertThat(
            runAutoFixCli(
                args = arrayOf("--format", "xml"),
                out = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                err = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                workingDirectory = tempDir,
            ),
        ).isEqualTo(1)

        assertThat(
            runAutoFixCli(
                args = arrayOf("--baseline", "only-baseline.json"),
                out = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                err = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                workingDirectory = tempDir,
            ),
        ).isEqualTo(1)
    }
}
