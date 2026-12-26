package eu.grupavii.boottruth.gradle

import org.assertj.core.api.Assertions.assertThat
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class BootTruthDiffGradlePluginTest {

    @TempDir
    lateinit var projectDir: Path

    @Test
    fun `succeeds on clean Boot 3 to Boot 4 package relocations and writes output report`() {
        writeSettings()
        val baseline = projectDir.resolve("baseline.json")
        val target = projectDir.resolve("target.json")
        Files.writeString(
            baseline,
            """
            {
              "contexts": {
                "application": {
                  "positiveMatches": {
                    "org.springframework.boot.autoconfigure.jdbc.DataSourceConfiguration${'$'}Hikari": [
                      { "condition": "OnMissingBeanCondition", "message": "did not find any beans" }
                    ],
                    "org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration": [
                      { "condition": "OnWebApplicationCondition", "message": "found servlet web application" }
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
                    ],
                    "org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration": [
                      { "condition": "OnWebApplicationCondition", "message": "found servlet web application" }
                    ]
                  },
                  "negativeMatches": {},
                  "exclusions": []
                }
              }
            }
            """.trimIndent(),
        )

        writeBuildFile(
            """
            plugins {
                id("eu.grupavii.boottruth.diff")
            }

            bootTruthDiff {
                baseline.set(file("baseline.json"))
                target.set(file("target.json"))
                format.set("markdown")
                failOnRegression.set(true)
                outputFile.set(layout.buildDirectory.file("reports/boot-truth/diff.md"))
            }
            """.trimIndent(),
        )

        val result = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("bootTruthDiff", "--configuration-cache", "--stacktrace")
            .build()

        assertThat(result.task(":bootTruthDiff")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output)
            .contains("BootTruth Conditions Diff - `CLEAN`")
            .contains("Configuration cache entry stored")

        val secondRun = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("bootTruthDiff", "--configuration-cache", "--rerun-tasks", "--stacktrace")
            .build()

        assertThat(secondRun.task(":bootTruthDiff")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(secondRun.output).contains("Configuration cache entry reused")

        val reportFile = projectDir.resolve("build/reports/boot-truth/diff.md")
        assertThat(reportFile).exists()
        assertThat(Files.readString(reportFile)).contains("BootTruth Conditions Diff - `CLEAN`")
    }

    @Test
    fun `fails build on real sample Boot 3 to Boot 4 drift and still writes Markdown report`() {
        writeSettings()
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        Files.copy(repoRoot.resolve("samples/baseline-boot3.json"), projectDir.resolve("baseline-boot3.json"))
        Files.copy(repoRoot.resolve("samples/target-boot4.json"), projectDir.resolve("target-boot4.json"))

        writeBuildFile(
            """
            plugins {
                id("eu.grupavii.boottruth.diff")
            }

            bootTruthDiff {
                baseline.set(file("baseline-boot3.json"))
                target.set(file("target-boot4.json"))
                format.set("markdown")
                failOnRegression.set(true)
                outputFile.set(layout.buildDirectory.file("reports/boot-truth/diff.md"))
            }
            """.trimIndent(),
        )

        val result = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("bootTruthDiff")
            .buildAndFail()

        assertThat(result.task(":bootTruthDiff")?.outcome).isEqualTo(TaskOutcome.FAILED)
        assertThat(result.output)
            .contains("DRIFT DETECTED")
            .contains("CaffeineCacheConfiguration")
            .contains("spring-boot-starter-kafka")
            .contains("ServletWebSecurityAutoConfiguration")
            .contains("BootTruth detected Spring Boot auto-configuration drift")

        val reportFile = projectDir.resolve("build/reports/boot-truth/diff.md")
        assertThat(reportFile).exists()
        assertThat(Files.readString(reportFile))
            .contains("Boot 4 Split Class Warnings")
            .contains("KafkaAutoConfiguration")
    }

    @Test
    fun `allows drift when failOnRegression is false and writes JSON report`() {
        writeSettings()
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        Files.copy(repoRoot.resolve("samples/baseline-boot3.json"), projectDir.resolve("baseline-boot3.json"))
        Files.copy(repoRoot.resolve("samples/target-boot4.json"), projectDir.resolve("target-boot4.json"))

        writeBuildFile(
            """
            plugins {
                id("eu.grupavii.boottruth.diff")
            }

            bootTruthDiff {
                baseline.set(file("baseline-boot3.json"))
                target.set(file("target-boot4.json"))
                format.set("json")
                failOnRegression.set(false)
                outputFile.set(layout.buildDirectory.file("reports/boot-truth/diff.json"))
            }
            """.trimIndent(),
        )

        val result = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("bootTruthDiff")
            .build()

        assertThat(result.task(":bootTruthDiff")?.outcome).isEqualTo(TaskOutcome.SUCCESS)

        val reportFile = projectDir.resolve("build/reports/boot-truth/diff.json")
        assertThat(reportFile).exists()
        assertThat(Files.readString(reportFile))
            .contains("\"regressions\"")
            .contains("\"disappeared\"")
            .contains("\"splitWarnings\"")
    }

    @Test
    fun `auto-loads dot-boot-truth-ignore and combines with ignorePatterns to pass sample drift cleanly`() {
        writeSettings()
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        Files.copy(repoRoot.resolve("samples/baseline-boot3.json"), projectDir.resolve("baseline-boot3.json"))
        Files.copy(repoRoot.resolve("samples/target-boot4.json"), projectDir.resolve("target-boot4.json"))
        Files.writeString(
            projectDir.resolve(".boot-truth-ignore"),
            """
            # Known Boot 3 -> 4 suppressions
            regression:CaffeineCacheConfiguration
            disappeared:KafkaAutoConfiguration
            """.trimIndent(),
        )

        writeBuildFile(
            """
            plugins {
                id("eu.grupavii.boottruth.diff")
            }

            bootTruthDiff {
                baseline.set(file("baseline-boot3.json"))
                target.set(file("target-boot4.json"))
                format.set("markdown")
                failOnRegression.set(true)
                ignorePatterns.add("split:SecurityAutoConfiguration")
                outputFile.set(layout.buildDirectory.file("reports/boot-truth/diff.md"))
            }
            """.trimIndent(),
        )

        val result = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("bootTruthDiff", "--stacktrace")
            .build()

        assertThat(result.task(":bootTruthDiff")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(result.output)
            .contains("BootTruth Conditions Diff - `CLEAN`")
            .contains("Suppressed (Allowlisted)")

        val reportFile = projectDir.resolve("build/reports/boot-truth/diff.md")
        assertThat(reportFile).exists()
        assertThat(Files.readString(reportFile))
            .contains("BootTruth Conditions Diff - `CLEAN`")
            .contains("KafkaAutoConfiguration")
    }

    @Test
    fun `writes SARIF 2_1_0 report preserving project-relative target artifact URI`() {
        writeSettings()
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val snapshotsDir = projectDir.resolve("snapshots/boot4")
        Files.createDirectories(snapshotsDir)
        Files.copy(repoRoot.resolve("samples/baseline-boot3.json"), snapshotsDir.resolve("baseline-boot3.json"))
        Files.copy(repoRoot.resolve("samples/target-boot4.json"), snapshotsDir.resolve("target-boot4.json"))

        writeBuildFile(
            """
            plugins {
                id("eu.grupavii.boottruth.diff")
            }

            bootTruthDiff {
                baseline.set(file("snapshots/boot4/baseline-boot3.json"))
                target.set(file("snapshots/boot4/target-boot4.json"))
                format.set("sarif")
                failOnRegression.set(false)
                outputFile.set(layout.buildDirectory.file("reports/boot-truth/diff.sarif"))
            }
            """.trimIndent(),
        )

        val result = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("bootTruthDiff")
            .build()

        assertThat(result.task(":bootTruthDiff")?.outcome).isEqualTo(TaskOutcome.SUCCESS)

        val reportFile = projectDir.resolve("build/reports/boot-truth/diff.sarif")
        assertThat(reportFile).exists()
        assertThat(Files.readString(reportFile))
            .contains("\"version\" : \"2.1.0\"")
            .contains("\"uri\" : \"snapshots/boot4/target-boot4.json\"")
    }

    @Test
    fun `bootTruthFleetDiff runs directory-pair fleet diff with attestation export under Gradle configuration cache`() {
        writeSettings()
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val baseDir = Files.createDirectories(projectDir.resolve("fleet/boot3"))
        val targetDir = Files.createDirectories(projectDir.resolve("fleet/boot4"))
        Files.copy(repoRoot.resolve("samples/baseline-boot3.json"), baseDir.resolve("payments-api.json"))
        Files.copy(repoRoot.resolve("samples/target-boot4.json"), targetDir.resolve("payments-api.json"))

        writeBuildFile(
            """
            plugins {
                id("eu.grupavii.boottruth.diff")
            }

            bootTruthDiff {
                fleet {
                    baselineDir.set(file("fleet/boot3"))
                    targetDir.set(file("fleet/boot4"))
                    fleetName.set("payments-fleet")
                    format.set("markdown")
                    failOnRegression.set(false)
                    outputFile.set(layout.buildDirectory.file("reports/boot-truth/fleet.md"))
                    attestationOutputFile.set(layout.buildDirectory.file("reports/boot-truth/fleet-attestation.json"))
                }
            }
            """.trimIndent(),
        )

        val first = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("bootTruthFleetDiff", "--configuration-cache", "--stacktrace")
            .build()

        assertThat(first.task(":bootTruthFleetDiff")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(first.output)
            .contains("BootTruth Fleet Conditions Diff (`payments-fleet`) — `FAIL`")
            .contains("Configuration cache entry stored")

        val reportFile = projectDir.resolve("build/reports/boot-truth/fleet.md")
        val attestationFile = projectDir.resolve("build/reports/boot-truth/fleet-attestation.json")
        assertThat(reportFile).exists()
        assertThat(attestationFile).exists()
        assertThat(Files.readString(attestationFile))
            .contains("\"reportSha256\"")
            .contains("\"verdict\" : \"FAIL\"")

        val second = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("bootTruthFleetDiff", "--configuration-cache", "--rerun-tasks", "--stacktrace")
            .build()
        assertThat(second.task(":bootTruthFleetDiff")?.outcome).isEqualTo(TaskOutcome.SUCCESS)
        assertThat(second.output).contains("Configuration cache entry reused")
    }

    @Test
    fun `bootTruthFleetDiff supports manifest mode, SARIF relative URIs, and fails build on drift when failOnRegression is true`() {
        writeSettings()
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val snapshots = Files.createDirectories(projectDir.resolve("snapshots"))
        Files.copy(repoRoot.resolve("samples/baseline-boot3.json"), snapshots.resolve("orders-base.json"))
        Files.copy(repoRoot.resolve("samples/target-boot4.json"), snapshots.resolve("orders-target.json"))
        Files.writeString(
            projectDir.resolve("fleet.json"),
            """
            {
              "fleetName": "commerce-fleet",
              "services": [
                {
                  "name": "orders-api",
                  "team": "checkout",
                  "baseline": "snapshots/orders-base.json",
                  "target": "snapshots/orders-target.json"
                }
              ]
            }
            """.trimIndent(),
        )

        writeBuildFile(
            """
            plugins {
                id("eu.grupavii.boottruth.diff")
            }

            bootTruthDiff {
                fleet {
                    manifest.set(file("fleet.json"))
                    format.set("sarif")
                    failOnRegression.set(true)
                    outputFile.set(layout.buildDirectory.file("reports/boot-truth/fleet.sarif"))
                    attestationOutputFile.set(layout.buildDirectory.file("reports/boot-truth/fleet-attestation.json"))
                }
            }
            """.trimIndent(),
        )

        val failed = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("bootTruthFleetDiff")
            .buildAndFail()

        assertThat(failed.task(":bootTruthFleetDiff")?.outcome).isEqualTo(TaskOutcome.FAILED)
        assertThat(failed.output).contains("BootTruth fleet diff 'commerce-fleet' failed (FAIL)")

        val sarifFile = projectDir.resolve("build/reports/boot-truth/fleet.sarif")
        assertThat(sarifFile).exists()
        assertThat(Files.readString(sarifFile))
            .contains("\"version\" : \"2.1.0\"")
            .contains("\"uri\" : \"snapshots/orders-target.json\"")
    }

    private fun writeSettings() {
        Files.writeString(projectDir.resolve("settings.gradle.kts"), """rootProject.name = "sample-consumer"""")
    }

    private fun writeBuildFile(content: String) {
        Files.writeString(projectDir.resolve("build.gradle.kts"), content)
    }
}
