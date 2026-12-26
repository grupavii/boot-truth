package eu.grupavii.boottruth.diff

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.ObjectMapper
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class SarifReportFormatterTest {

    private val mapper = ObjectMapper()
    private val parser = ActuatorConditionsParser()

    @Test
    fun `emits GitHub Code Scanning compliant SARIF 2_1_0 for single-service diff including suppressions and deterministic fingerprints`() {
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val baseline = parser.parse(repoRoot.resolve("samples/baseline-boot3.json"))
        val target = parser.parse(repoRoot.resolve("samples/target-boot4.json"))

        val ignoreRules = DriftIgnoreRules.fromPatterns(listOf("disappeared:KafkaAutoConfiguration"))
        val report = ConditionsDiffEngine(ignoreRules = ignoreRules).diff(baseline, target)

        val sarifJson = DiffReportFormatter.format(report, "sarif", targetArtifactUri = "samples\\target-boot4.json")
        val root = mapper.readTree(sarifJson)

        assertThat(root.path("\$schema").asString()).isEqualTo(SarifReportFormatter.SARIF_SCHEMA)
        assertThat(root.path("version").asString()).isEqualTo("2.1.0")
        assertThat(root.path("runs")).hasSize(1)

        val run = root.path("runs").get(0)
        val driver = run.path("tool").path("driver")
        assertThat(driver.path("name").asString()).isEqualTo("BootTruth")
        assertThat(driver.path("informationUri").asString()).contains("boot-truth")
        assertThat(driver.path("semanticVersion").asString()).isNotBlank()

        val declaredRuleIds = buildSet {
            driver.path("rules").forEach { add(it.path("id").asString()) }
        }
        assertThat(declaredRuleIds).containsExactlyInAnyOrder(
            SarifReportFormatter.RULE_REGRESSION,
            SarifReportFormatter.RULE_DISAPPEARED,
            SarifReportFormatter.RULE_SPLIT_WARNING,
            SarifReportFormatter.RULE_NEWLY_ACTIVATED,
            SarifReportFormatter.RULE_FLEET_SNAPSHOT_ERROR,
        )

        val results = run.path("results")
        assertThat(results.size()).isGreaterThanOrEqualTo(3)

        val ruleIdsInResults = mutableListOf<String>()
        var foundSuppressedKafka = false
        results.forEach { result ->
            val ruleId = result.path("ruleId").asString()
            ruleIdsInResults += ruleId
            assertThat(declaredRuleIds).contains(ruleId)
            assertThat(result.path("level").asString()).isIn("error", "warning", "note")
            assertThat(result.path("message").path("text").asString()).isNotBlank()

            val location = result.path("locations").get(0).path("physicalLocation")
            assertThat(location.path("artifactLocation").path("uri").asString())
                .isEqualTo("samples/target-boot4.json")
            assertThat(location.path("region").path("startLine").asInt()).isEqualTo(1)
            assertThat(result.path("partialFingerprints").path("primaryLocationLineHash").asString()).hasSize(64)

            if (result.path("properties").path("autoConfiguration").asString().contains("KafkaAutoConfiguration")) {
                foundSuppressedKafka = true
                assertThat(result.path("suppressions")).hasSize(1)
                assertThat(result.path("suppressions").get(0).path("kind").asString()).isEqualTo("external")
            }
        }
        assertThat(ruleIdsInResults).contains(
            SarifReportFormatter.RULE_REGRESSION,
            SarifReportFormatter.RULE_DISAPPEARED,
            SarifReportFormatter.RULE_SPLIT_WARNING,
            SarifReportFormatter.RULE_NEWLY_ACTIVATED,
        )
        assertThat(foundSuppressedKafka).isTrue()

        // Deterministic output & fingerprints
        val secondRun = DiffReportFormatter.format(report, "sarif", targetArtifactUri = "samples/target-boot4.json")
        assertThat(secondRun).isEqualTo(sarifJson)
    }

    @Test
    fun `emits valid SARIF 2_1_0 with empty results array when diff is clean`() {
        val cleanSnapshot = ConditionsSnapshot(
            positiveMatches = mapOf("org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration" to listOf("matched")),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )
        val report = ConditionsDiffEngine().diff(cleanSnapshot, cleanSnapshot)
        val root = mapper.readTree(DiffReportFormatter.formatSarif(report))

        assertThat(root.path("version").asString()).isEqualTo("2.1.0")
        assertThat(root.path("runs").get(0).path("results")).isEmpty()
    }

    @Test
    fun `CLI supports --format sarif for both single-service diff and fleet diff`(@TempDir tempDir: Path) {
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val baseline = repoRoot.resolve("samples/baseline-boot3.json")
        val target = repoRoot.resolve("samples/target-boot4.json")

        val singleOut = ByteArrayOutputStream()
        val singleErr = ByteArrayOutputStream()
        val singleCode = runCli(
            args = arrayOf("--format", "sarif", "--fail-on-regression", baseline.toString(), target.toString()),
            out = PrintStream(singleOut, true, StandardCharsets.UTF_8),
            err = PrintStream(singleErr, true, StandardCharsets.UTF_8),
            workingDirectory = repoRoot,
        )

        assertThat(singleCode).isEqualTo(2)
        assertThat(singleErr.toString(StandardCharsets.UTF_8)).isEmpty()
        val singleSarif = mapper.readTree(singleOut.toString(StandardCharsets.UTF_8))
        assertThat(singleSarif.path("version").asString()).isEqualTo("2.1.0")
        assertThat(singleSarif.path("runs").get(0).path("results").get(0)
            .path("locations").get(0).path("physicalLocation").path("artifactLocation").path("uri").asString())
            .isEqualTo("samples/target-boot4.json")

        // Fleet mode --format sarif
        val baseDir = Files.createDirectories(tempDir.resolve("base"))
        val targetDir = Files.createDirectories(tempDir.resolve("target"))
        Files.copy(baseline, baseDir.resolve("orders-api.json"))
        Files.copy(target, targetDir.resolve("orders-api.json"))
        Files.copy(baseline, baseDir.resolve("missing-target-svc.json"))

        val fleetOut = ByteArrayOutputStream()
        val fleetErr = ByteArrayOutputStream()
        val fleetCode = runCli(
            args = arrayOf(
                "fleet",
                baseDir.toString(),
                targetDir.toString(),
                "--fleet-name", "payments-fleet",
                "--format", "sarif",
                "--fail-on-regression",
            ),
            out = PrintStream(fleetOut, true, StandardCharsets.UTF_8),
            err = PrintStream(fleetErr, true, StandardCharsets.UTF_8),
            workingDirectory = tempDir,
        )

        assertThat(fleetCode).isEqualTo(2)
        assertThat(fleetErr.toString(StandardCharsets.UTF_8)).isEmpty()
        val fleetSarif = mapper.readTree(fleetOut.toString(StandardCharsets.UTF_8))
        val fleetRun = fleetSarif.path("runs").get(0)
        assertThat(fleetRun.path("properties").path("fleetName").asString()).isEqualTo("payments-fleet")
        assertThat(fleetRun.path("properties").path("verdict").asString()).isEqualTo("FAIL")

        val fleetRuleIds = buildSet {
            fleetRun.path("results").forEach { add(it.path("ruleId").asString()) }
        }
        assertThat(fleetRuleIds).contains(
            SarifReportFormatter.RULE_REGRESSION,
            SarifReportFormatter.RULE_DISAPPEARED,
            SarifReportFormatter.RULE_SPLIT_WARNING,
            SarifReportFormatter.RULE_FLEET_SNAPSHOT_ERROR,
        )
    }

    @Test
    fun `normalizeArtifactUri strips Windows drive letters and converts backslashes to POSIX slashes`() {
        assertThat(SarifReportFormatter.normalizeArtifactUri("C:\\repo\\samples\\target-boot4.json"))
            .isEqualTo("repo/samples/target-boot4.json")
        assertThat(SarifReportFormatter.normalizeArtifactUri("/var/ci/target.json"))
            .isEqualTo("var/ci/target.json")
    }
}
