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

    @Test
    fun `parses repeatable --ignore and --ignore-file options and rejects missing values`() {
        val parsed = parseCliArgs(
            arrayOf(
                "--ignore", "CaffeineCacheConfiguration",
                "--ignore=disappeared:KafkaAutoConfiguration",
                "--ignore-file", ".boot-truth-ignore",
                "base.json",
                "target.json",
            ),
        )
        assertThat(parsed).isInstanceOf(CliParseResult.Success::class.java)
        val options = (parsed as CliParseResult.Success).options
        assertThat(options.ignorePatterns).containsExactly(
            "CaffeineCacheConfiguration",
            "disappeared:KafkaAutoConfiguration",
        )
        assertThat(options.ignoreFilePath).isEqualTo(Path.of(".boot-truth-ignore"))

        assertThat(parseCliArgs(arrayOf("base.json", "target.json", "--ignore")))
            .isInstanceOf(CliParseResult.Error::class.java)
        assertThat(parseCliArgs(arrayOf("base.json", "target.json", "--ignore=")))
            .isInstanceOf(CliParseResult.Error::class.java)
        assertThat(parseCliArgs(arrayOf("base.json", "target.json", "--ignore-file")))
            .isInstanceOf(CliParseResult.Error::class.java)
    }

    @Test
    fun `auto-loads dot-boot-truth-ignore and combines with --ignore to turn exit code 2 into 0`(@TempDir tempDir: Path) {
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val baseline = repoRoot.resolve("samples/baseline-boot3.json")
        val target = repoRoot.resolve("samples/target-boot4.json")

        Files.writeString(
            tempDir.resolve(DriftIgnoreRules.DEFAULT_IGNORE_FILE_NAME),
            """
            # Known Boot 3 -> 4 migration allowlist
            regression:CaffeineCacheConfiguration
            disappeared:KafkaAutoConfiguration # replaced by SQS
            """.trimIndent(),
        )

        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val exitCode = runCli(
            args = arrayOf(
                "--format", "markdown",
                "--fail-on-regression",
                "--ignore", "split:SecurityAutoConfiguration",
                baseline.toString(),
                target.toString(),
            ),
            out = PrintStream(out, true, StandardCharsets.UTF_8),
            err = PrintStream(err, true, StandardCharsets.UTF_8),
            workingDirectory = tempDir,
        )

        assertThat(exitCode).isEqualTo(0)
        assertThat(out.toString(StandardCharsets.UTF_8))
            .contains("BootTruth Conditions Diff - `CLEAN`")
            .contains("Suppressed (Allowlisted)")
            .contains("KafkaAutoConfiguration")
        assertThat(err.toString(StandardCharsets.UTF_8)).isEmpty()

        // Explicit missing --ignore-file returns exit code 1
        val missingErr = ByteArrayOutputStream()
        val missingCode = runCli(
            args = arrayOf(
                "--ignore-file", tempDir.resolve("does-not-exist.ignore").toString(),
                baseline.toString(),
                target.toString(),
            ),
            out = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
            err = PrintStream(missingErr, true, StandardCharsets.UTF_8),
            workingDirectory = tempDir,
        )
        assertThat(missingCode).isEqualTo(1)
        assertThat(missingErr.toString(StandardCharsets.UTF_8)).contains("Ignore file does not exist")
    }
}
