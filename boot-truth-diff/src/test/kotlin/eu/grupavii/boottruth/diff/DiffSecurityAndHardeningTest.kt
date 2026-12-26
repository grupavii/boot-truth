package eu.grupavii.boottruth.diff

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path

class DiffSecurityAndHardeningTest {

    private val parser = ActuatorConditionsParser()

    private fun validSnapshot(extraPositive: String = ""): String = """
        {
          "contexts": {
            "application": {
              "positiveMatches": {
                "org.springframework.boot.jdbc.autoconfigure.DataSourceConfiguration${'$'}Hikari": [
                  { "condition": "OnMissingBeanCondition", "message": "matched" }
                ]$extraPositive
              },
              "negativeMatches": {},
              "exclusions": []
            }
          }
        }
    """.trimIndent()

    @Test
    fun `ActuatorConditionsParser rejects arbitrary or empty non-conditions JSON`() {
        for (invalid in listOf("{}", "[]", "\"hello\"", "123", """{"contexts":{}}""", """{"foo":"bar"}""")) {
            assertThatThrownBy { parser.parse(invalid) }
                .isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `DriftIgnoreRules glob matching is linear-time immune to ReDoS and supports tab comments and inner class globs`() {
        val pathologicalPattern = "a" + "*".repeat(50) + "b"
        val nonMatchingSource = "a".repeat(120) + "c"
        val rules = DriftIgnoreRules.fromPatterns(listOf(pathologicalPattern))

        val startNanos = System.nanoTime()
        val matched = rules.matches(
            ConditionDrift(nonMatchingSource, DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE, emptyList()),
        )
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L

        assertThat(matched).isFalse()
        assertThat(elapsedMs).isLessThan(200L)

        // Tab-prefixed inline comment + inner-class glob
        val entry = DriftIgnoreRules.parseLine("regression:Hikari*\t# inline tab comment")
        assertThat(entry).isNotNull
        assertThat(entry!!.sourcePattern).isEqualTo("Hikari*")
        val innerRules = DriftIgnoreRules(listOf(entry))
        assertThat(
            innerRules.matches(
                ConditionDrift(
                    "org.springframework.boot.jdbc.autoconfigure.DataSourceConfiguration\$Hikari",
                    DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE,
                    emptyList(),
                ),
            ),
        ).isTrue()
    }

    @Test
    fun `FleetDiffEngine blocks path traversal, rejects duplicate service names, validates NEW_SERVICE JSON, and sanitizes Jackson errors`(@TempDir tempDir: Path) {
        val manifestDir = Files.createDirectories(tempDir.resolve("fleet"))
        val outsideFile = tempDir.resolve("secret.json")
        Files.writeString(outsideFile, "TOP_SECRET_TOKEN_VALUE_DO_NOT_LEAK")

        // Path traversal rejected by default
        val traversalManifest = manifestDir.resolve("traversal.json")
        Files.writeString(
            traversalManifest,
            """
            {
              "fleetName": "sec-test",
              "services": [
                { "name": "evil", "baseline": "../secret.json", "target": "../secret.json" }
              ]
            }
            """.trimIndent(),
        )
        assertThatThrownBy { FleetDiffEngine.parseManifest(traversalManifest) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("escapes the manifest directory")

        // Duplicate service names rejected
        val dupManifest = manifestDir.resolve("dup.json")
        Files.writeString(
            dupManifest,
            """
            {
              "services": [
                { "name": "orders", "baseline": "a.json", "target": "b.json" },
                { "name": "orders", "baseline": "a.json", "target": "b.json" }
              ]
            }
            """.trimIndent(),
        )
        assertThatThrownBy { FleetDiffEngine.parseManifest(dupManifest) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("duplicate service name")

        // Corrupt JSON in NEW_SERVICE fails as ERROR and does NOT echo raw secret tokens from file
        val baseDir = Files.createDirectories(tempDir.resolve("base"))
        val targetDir = Files.createDirectories(tempDir.resolve("target"))
        Files.writeString(targetDir.resolve("corrupt-new.json"), "NOT_JSON_SUPER_SECRET_CONTENT_12345")
        val report = FleetDiffEngine().diffDirectories(baseDir, targetDir)
        assertThat(report.verdict).isEqualTo("FAIL")
        assertThat(report.services.single().status).isEqualTo(FleetServiceStatus.ERROR)
        assertThat(report.services.single().errorMessage)
            .contains("Invalid JSON syntax")
            .doesNotContain("SUPER_SECRET_CONTENT_12345")
    }

    @Test
    fun `FleetReportFormatter and DiffReportFormatter escape HTML and Markdown injection payloads`() {
        val report = FleetDiffReport(
            fleetName = "fleet`<script>alert(1)</script>",
            baselineLabel = "base|pipe",
            targetLabel = "target\nnewline",
            generatedAt = "2026-12-26T00:00:00Z",
            toolVersion = "test",
            normalizeBoot3ToBoot4Packages = true,
            verdict = "FAIL",
            summary = FleetSummary(1, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0),
            hotspots = emptyList(),
            services = listOf(
                FleetServiceResult(
                    serviceName = "svc</summary><img src=x>",
                    team = "team|alpha",
                    status = FleetServiceStatus.DRIFT_DETECTED,
                    diff = ConditionsDiffReport(
                        regressions = listOf(
                            ConditionDrift(
                                source = "com.acme.Foo`bar",
                                kind = DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE,
                                details = listOf("<script>bad()</script> [phish](https://evil.example)"),
                            ),
                        ),
                        disappeared = emptyList(),
                        newlyActivated = emptyList(),
                        newlyAdded = emptyList(),
                    ),
                ),
            ),
        )

        val md = FleetReportFormatter.formatMarkdown(report)
        assertThat(md)
            .doesNotContain("<script>")
            .doesNotContain("<img src=x>")
            .contains("&lt;script&gt;")
            .contains("&lt;/summary&gt;")
    }

    @Test
    fun `ConditionsDiffEngine handles split method keys without false DISAPPEARED and SarifReportFormatter relativizes fleet URIs`(@TempDir tempDir: Path) {
        val baseline = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration#defaultSecurityFilterChain" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )
        val target = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )

        val diff = ConditionsDiffEngine().diff(baseline, target)
        assertThat(diff.hasRegressions).isFalse()
        assertThat(diff.disappeared).isEmpty()
        assertThat(diff.newlyAdded).isEmpty()

        // Fleet SARIF relativizes paths against workingDirectory
        val baseDir = Files.createDirectories(tempDir.resolve("snapshots/base"))
        val targetDir = Files.createDirectories(tempDir.resolve("snapshots/target"))
        Files.writeString(
            baseDir.resolve("orders.json"),
            validSnapshot(
                """, "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration": [{ "condition": "OnClassCondition", "message": "matched" }]""",
            ),
        )
        Files.writeString(targetDir.resolve("orders.json"), validSnapshot())
        val fleetReport = FleetDiffEngine().diffDirectories(baseDir, targetDir)
        val sarif = FleetReportFormatter.format(fleetReport, "sarif", workingDirectory = tempDir)
        val root = ObjectMapper().readTree(sarif)
        val uri = root.path("runs").get(0).path("results").get(0)
            .path("locations").get(0).path("physicalLocation").path("artifactLocation").path("uri").asString()
        assertThat(uri).isEqualTo("snapshots/target/orders.json")
    }
}
