package eu.grupavii.boottruth.diff

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class BootTruthDiffCliTest {

    @Test
    fun `parses --format before positional arguments without corrupting baseline path`() {
        val result = parseCliArgs(
            arrayOf("--format", "markdown", "--fail-on-regression", "base.json", "target.json"),
        )

        assertThat(result).isInstanceOf(CliParseResult.Success::class.java)
        val options = (result as CliParseResult.Success).options
        assertThat(options.baselinePath).isEqualTo(Path.of("base.json"))
        assertThat(options.targetPath).isEqualTo(Path.of("target.json"))
        assertThat(options.format).isEqualTo("markdown")
        assertThat(options.failOnRegression).isTrue()
        assertThat(options.normalizeBoot4).isTrue()
    }

    @Test
    fun `supports --format=json and flags mixed between positional arguments`() {
        val result = parseCliArgs(
            arrayOf("base.json", "--format=json", "--no-boot4-normalize", "target.json"),
        )

        assertThat(result).isInstanceOf(CliParseResult.Success::class.java)
        val options = (result as CliParseResult.Success).options
        assertThat(options.baselinePath).isEqualTo(Path.of("base.json"))
        assertThat(options.targetPath).isEqualTo(Path.of("target.json"))
        assertThat(options.format).isEqualTo("json")
        assertThat(options.failOnRegression).isFalse()
        assertThat(options.normalizeBoot4).isFalse()
    }

    @Test
    fun `rejects missing --format value, unknown options, and extra positional arguments`() {
        assertThat(parseCliArgs(arrayOf("base.json", "target.json", "--format")))
            .isInstanceOf(CliParseResult.Error::class.java)
        assertThat(parseCliArgs(arrayOf("--format", "--fail-on-regression", "base.json", "target.json")))
            .isInstanceOf(CliParseResult.Error::class.java)
        assertThat(parseCliArgs(arrayOf("--unknown-flag", "base.json", "target.json")))
            .isInstanceOf(CliParseResult.Error::class.java)
        assertThat(parseCliArgs(arrayOf("a.json", "b.json", "c.json")))
            .isInstanceOf(CliParseResult.Error::class.java)
    }

    @Test
    fun `handles --help and --version with exit code 0`() {
        val helpOut = ByteArrayOutputStream()
        val helpErr = ByteArrayOutputStream()
        val helpCode = runCli(
            arrayOf("--help"),
            PrintStream(helpOut, true, StandardCharsets.UTF_8),
            PrintStream(helpErr, true, StandardCharsets.UTF_8),
        )
        assertThat(helpCode).isEqualTo(0)
        assertThat(helpOut.toString(StandardCharsets.UTF_8)).contains("Usage: boot-truth-diff")
        assertThat(helpErr.toString(StandardCharsets.UTF_8)).isEmpty()

        val versionOut = ByteArrayOutputStream()
        val versionCode = runCli(
            arrayOf("--version"),
            PrintStream(versionOut, true, StandardCharsets.UTF_8),
            PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
        )
        assertThat(versionCode).isEqualTo(0)
        assertThat(versionOut.toString(StandardCharsets.UTF_8)).contains("boot-truth-diff")
    }

    @Test
    fun `returns exit code 2 on regression even when --format precedes file paths`(@TempDir tempDir: Path) {
        val baseline = tempDir.resolve("baseline.json")
        val target = tempDir.resolve("target.json")
        Files.writeString(
            baseline,
            """
            {
              "contexts": {
                "application": {
                  "positiveMatches": {
                    "org.springframework.boot.autoconfigure.cache.CaffeineCacheConfiguration": [
                      { "condition": "OnClassCondition", "message": "matched" }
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
                  "positiveMatches": {},
                  "negativeMatches": {
                    "org.springframework.boot.cache.autoconfigure.CaffeineCacheConfiguration": {
                      "notMatched": [
                        { "condition": "OnClassCondition", "message": "did not find Caffeine" }
                      ]
                    }
                  },
                  "exclusions": []
                }
              }
            }
            """.trimIndent(),
        )

        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exitCode = runCli(
            arrayOf("--format", "markdown", "--fail-on-regression", baseline.toString(), target.toString()),
            PrintStream(out, true, StandardCharsets.UTF_8),
            PrintStream(err, true, StandardCharsets.UTF_8),
        )

        assertThat(exitCode).isEqualTo(2)
        assertThat(out.toString(StandardCharsets.UTF_8))
            .contains("## BootTruth Conditions Diff - `DRIFT DETECTED`")
            .contains("CaffeineCacheConfiguration")
        assertThat(err.toString(StandardCharsets.UTF_8)).isEmpty()
    }

    @Test
    fun `returns exit code 1 with clear error message when baseline file does not exist`(@TempDir tempDir: Path) {
        val missing = tempDir.resolve("missing.json")
        val target = tempDir.resolve("target.json")
        Files.writeString(target, """{"contexts":{"application":{"positiveMatches":{},"negativeMatches":{},"exclusions":[]}}}""")

        val err = ByteArrayOutputStream()
        val exitCode = runCli(
            arrayOf(missing.toString(), target.toString()),
            PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
            PrintStream(err, true, StandardCharsets.UTF_8),
        )

        assertThat(exitCode).isEqualTo(1)
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("Baseline conditions snapshot does not exist")
    }
}
