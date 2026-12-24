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
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class FleetDiffEngineTest {

    private val fixedClock = Clock.fixed(Instant.parse("2026-12-24T09:00:00Z"), ZoneOffset.UTC)

    private fun cleanBoot3Snapshot(): String = """
        {
          "contexts": {
            "application": {
              "positiveMatches": {
                "org.springframework.boot.autoconfigure.jdbc.DataSourceConfiguration${'$'}Hikari": [
                  { "condition": "OnMissingBeanCondition", "message": "matched" }
                ],
                "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration": [
                  { "condition": "OnClassCondition", "message": "matched" }
                ]
              },
              "negativeMatches": {},
              "exclusions": []
            }
          }
        }
    """.trimIndent()

    private fun cleanBoot4Snapshot(): String = """
        {
          "contexts": {
            "application": {
              "positiveMatches": {
                "org.springframework.boot.jdbc.autoconfigure.DataSourceConfiguration${'$'}Hikari": [
                  { "condition": "OnMissingBeanCondition", "message": "matched" }
                ],
                "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration": [
                  { "condition": "OnClassCondition", "message": "matched" }
                ]
              },
              "negativeMatches": {},
              "exclusions": []
            }
          }
        }
    """.trimIndent()

    private fun driftedBoot4MissingKafkaSnapshot(): String = """
        {
          "contexts": {
            "application": {
              "positiveMatches": {
                "org.springframework.boot.jdbc.autoconfigure.DataSourceConfiguration${'$'}Hikari": [
                  { "condition": "OnMissingBeanCondition", "message": "matched" }
                ]
              },
              "negativeMatches": {},
              "exclusions": []
            }
          }
        }
    """.trimIndent()

    @Test
    fun `diffDirectories aggregates clean, drifted, missing-target, and new services with systemic hotspots`(@TempDir tempDir: Path) {
        val baseDir = Files.createDirectories(tempDir.resolve("boot-3.5-prod"))
        val targetDir = Files.createDirectories(tempDir.resolve("boot-4.2-staging"))

        // Clean service (benign Boot 3 -> 4 package moves)
        Files.writeString(baseDir.resolve("accounts-api.json"), cleanBoot3Snapshot())
        Files.writeString(targetDir.resolve("accounts-api.json"), cleanBoot4Snapshot())

        // Two drifted services sharing the same missing Kafka starter hotspot
        Files.writeString(baseDir.resolve("orders-api.json"), cleanBoot3Snapshot())
        Files.writeString(targetDir.resolve("orders-api.json"), driftedBoot4MissingKafkaSnapshot())
        Files.writeString(baseDir.resolve("payments-api.json"), cleanBoot3Snapshot())
        Files.writeString(targetDir.resolve("payments-api.json"), driftedBoot4MissingKafkaSnapshot())

        // Missing target service
        Files.writeString(baseDir.resolve("legacy-billing.json"), cleanBoot3Snapshot())

        // Brand-new service only in target
        Files.writeString(targetDir.resolve("fraud-scorer.json"), cleanBoot4Snapshot())

        val report = FleetDiffEngine(clock = fixedClock).diffDirectories(
            baselineDir = baseDir,
            targetDir = targetDir,
            fleetName = "payments-fleet",
        )

        assertThat(report.verdict).isEqualTo("FAIL")
        assertThat(report.hasRegressions).isTrue()
        assertThat(report.generatedAt).isEqualTo("2026-12-24T09:00:00Z")
        assertThat(report.summary.totalServices).isEqualTo(5)
        assertThat(report.summary.cleanServices).isEqualTo(1)
        assertThat(report.summary.driftedServices).isEqualTo(2)
        assertThat(report.summary.missingTargetServices).isEqualTo(1)
        assertThat(report.summary.newServices).isEqualTo(1)
        assertThat(report.summary.errorServices).isEqualTo(0)
        assertThat(report.summary.totalDisappeared).isEqualTo(2)

        assertThat(report.hotspots).hasSize(1)
        val topHotspot = report.hotspots.single()
        assertThat(topHotspot.source).isEqualTo("org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration")
        assertThat(topHotspot.kind).isEqualTo(DriftKind.DISAPPEARED_FROM_REPORT)
        assertThat(topHotspot.affectedServices).containsExactly("orders-api", "payments-api")
        assertThat(topHotspot.starterHint).isEqualTo("spring-boot-starter-kafka")

        val markdown = FleetReportFormatter.formatMarkdown(report)
        assertThat(markdown)
            .contains("## BootTruth Fleet Conditions Diff (`payments-fleet`) — `FAIL`")
            .contains("### Systemic Fleet Hotspots")
            .contains("spring-boot-starter-kafka")
            .contains("### Service Scorecard")
            .contains("`accounts-api` | `CLEAN`")
            .contains("`orders-api` | `DRIFT_DETECTED`")
            .contains("`legacy-billing` | `MISSING_TARGET`")
            .contains("`fraud-scorer` | `NEW_SERVICE`")

        val text = FleetReportFormatter.formatText(report)
        assertThat(text)
            .contains("BootTruth Fleet Conditions Diff Report - FAIL")
            .contains("SYSTEMIC FLEET HOTSPOTS")
            .contains("[2 service(s)] org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration")
    }

    @Test
    fun `diffManifest supports teams, per-service ignore rules, and produces deterministic SHA-256 attestation`(@TempDir tempDir: Path) {
        val snapshots = Files.createDirectories(tempDir.resolve("snapshots"))
        Files.writeString(snapshots.resolve("orders-base.json"), cleanBoot3Snapshot())
        Files.writeString(snapshots.resolve("orders-target.json"), driftedBoot4MissingKafkaSnapshot())
        Files.writeString(snapshots.resolve("accounts-base.json"), cleanBoot3Snapshot())
        Files.writeString(snapshots.resolve("accounts-target.json"), cleanBoot4Snapshot())
        Files.writeString(
            tempDir.resolve("orders.ignore"),
            """
            # Orders service migrated from Kafka to SQS
            disappeared:KafkaAutoConfiguration
            """.trimIndent(),
        )

        val manifestPath = tempDir.resolve("fleet.json")
        Files.writeString(
            manifestPath,
            """
            {
              "fleetName": "core-banking",
              "baselineLabel": "boot-3.5-prod",
              "targetLabel": "boot-4.2-cutover",
              "services": [
                {
                  "name": "orders-api",
                  "team": "checkout",
                  "baseline": "snapshots/orders-base.json",
                  "target": "snapshots/orders-target.json",
                  "ignoreFile": "orders.ignore"
                },
                {
                  "name": "accounts-api",
                  "team": "ledger",
                  "baseline": "snapshots/accounts-base.json",
                  "target": "snapshots/accounts-target.json"
                }
              ]
            }
            """.trimIndent(),
        )

        val report = FleetDiffEngine(clock = fixedClock).diffManifest(manifestPath)
        assertThat(report.verdict).isEqualTo("PASS")
        assertThat(report.hasRegressions).isFalse()
        assertThat(report.summary.cleanServices).isEqualTo(2)
        assertThat(report.summary.totalSuppressed).isEqualTo(1)
        assertThat(report.hotspots).isEmpty()

        val attestation1 = FleetDiffEngine.buildAttestation(report)
        val attestation2 = FleetDiffEngine.buildAttestation(report)
        assertThat(attestation1.reportSha256)
            .hasSize(64)
            .isEqualTo(attestation2.reportSha256)
        assertThat(attestation1.predicateType).isEqualTo(FleetAttestationPayload.ATTESTATION_PREDICATE_TYPE)
        assertThat(attestation1.payload.verdict).isEqualTo("PASS")
        assertThat(attestation1.payload.services).allSatisfy { svc ->
            assertThat(svc.baselineSha256).hasSize(64)
            assertThat(svc.targetSha256).hasSize(64)
            assertThat(svc.team).isNotBlank()
        }

        // Verify SHA-256 tamper-check matches canonical payload serialization
        val mapper = ObjectMapper()
        val expectedDigest = FleetDiffEngine.sha256Hex(
            mapper.writeValueAsString(attestation1.payload).toByteArray(StandardCharsets.UTF_8),
        )
        assertThat(attestation1.reportSha256).isEqualTo(expectedDigest)
    }

    @Test
    fun `boot-truth-diff fleet CLI exports attestation file, prints Markdown, and returns exit code 2 on drift and 0 when clean`(@TempDir tempDir: Path) {
        val baseDir = Files.createDirectories(tempDir.resolve("staging"))
        val targetDir = Files.createDirectories(tempDir.resolve("prod"))
        Files.writeString(baseDir.resolve("orders-api.json"), cleanBoot3Snapshot())
        Files.writeString(targetDir.resolve("orders-api.json"), driftedBoot4MissingKafkaSnapshot())
        Files.writeString(baseDir.resolve("accounts-api.json"), cleanBoot3Snapshot())
        Files.writeString(targetDir.resolve("accounts-api.json"), cleanBoot4Snapshot())

        val attestationFile = tempDir.resolve("out/attestation.json")
        val failOut = ByteArrayOutputStream()
        val failErr = ByteArrayOutputStream()
        val failCode = runCli(
            args = arrayOf(
                "fleet",
                baseDir.toString(),
                targetDir.toString(),
                "--fleet-name", "checkout-fleet",
                "--format", "markdown",
                "--attestation-out", attestationFile.toString(),
                "--fail-on-regression",
            ),
            out = PrintStream(failOut, true, StandardCharsets.UTF_8),
            err = PrintStream(failErr, true, StandardCharsets.UTF_8),
            workingDirectory = tempDir,
        )

        assertThat(failCode).isEqualTo(2)
        assertThat(failErr.toString(StandardCharsets.UTF_8)).isEmpty()
        assertThat(failOut.toString(StandardCharsets.UTF_8))
            .contains("## BootTruth Fleet Conditions Diff (`checkout-fleet`) — `FAIL`")
            .contains("orders-api")
        assertThat(Files.isRegularFile(attestationFile)).isTrue()

        val attestationJson = ObjectMapper().readTree(Files.readString(attestationFile))
        assertThat(attestationJson.path("predicateType").asString())
            .isEqualTo(FleetAttestationPayload.ATTESTATION_PREDICATE_TYPE)
        assertThat(attestationJson.path("reportSha256").asString()).hasSize(64)
        assertThat(attestationJson.path("payload").path("verdict").asString()).isEqualTo("FAIL")
        assertThat(attestationJson.path("payload").path("summary").path("driftedServices").asInt()).isEqualTo(1)

        // Applying fleet-wide --ignore turns exit code 2 -> 0 and attestation verdict -> PASS
        val passOut = ByteArrayOutputStream()
        val passErr = ByteArrayOutputStream()
        val passCode = runCli(
            args = arrayOf(
                "fleet",
                baseDir.toString(),
                targetDir.toString(),
                "--format=attestation",
                "--ignore=disappeared:KafkaAutoConfiguration",
                "--fail-on-regression",
            ),
            out = PrintStream(passOut, true, StandardCharsets.UTF_8),
            err = PrintStream(passErr, true, StandardCharsets.UTF_8),
            workingDirectory = tempDir,
        )

        assertThat(passCode).isEqualTo(0)
        assertThat(passErr.toString(StandardCharsets.UTF_8)).isEmpty()
        val passDoc = ObjectMapper().readTree(passOut.toString(StandardCharsets.UTF_8))
        assertThat(passDoc.path("payload").path("verdict").asString()).isEqualTo("PASS")
        assertThat(passDoc.path("payload").path("summary").path("totalSuppressed").asInt()).isEqualTo(1)
    }

    @Test
    fun `boot-truth-diff fleet CLI handles --help and argument validation cleanly`() {
        val helpOut = ByteArrayOutputStream()
        val helpCode = runCli(
            args = arrayOf("fleet", "--help"),
            out = PrintStream(helpOut, true, StandardCharsets.UTF_8),
            err = PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
        )
        assertThat(helpCode).isEqualTo(0)
        assertThat(helpOut.toString(StandardCharsets.UTF_8))
            .contains("boot-truth-diff fleet")
            .contains("--attestation-out")
            .contains("--manifest")

        assertThat(parseFleetCliArgs(arrayOf("--manifest", "fleet.json", "dirA", "dirB")))
            .isInstanceOf(FleetCliParseResult.Error::class.java)
        assertThat(parseFleetCliArgs(arrayOf("--attestation-out")))
            .isInstanceOf(FleetCliParseResult.Error::class.java)
        assertThat(parseFleetCliArgs(arrayOf("only-one-dir")))
            .isInstanceOf(FleetCliParseResult.Error::class.java)
    }
}
