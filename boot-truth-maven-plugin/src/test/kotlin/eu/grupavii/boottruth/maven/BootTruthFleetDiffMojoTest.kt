package eu.grupavii.boottruth.maven

import org.apache.maven.plugin.MojoExecutionException
import org.apache.maven.plugin.MojoFailureException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class BootTruthFleetDiffMojoTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `executes directory-pair fleet diff, exports attestation JSON, and fails on drift when failOnRegression is true`() {
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val baseDir = Files.createDirectories(tempDir.resolve("boot3"))
        val targetDir = Files.createDirectories(tempDir.resolve("boot4"))
        Files.copy(repoRoot.resolve("samples/baseline-boot3.json"), baseDir.resolve("payments-api.json"))
        Files.copy(repoRoot.resolve("samples/target-boot4.json"), targetDir.resolve("payments-api.json"))

        val reportOut = tempDir.resolve("target/fleet.md")
        val attestationOut = tempDir.resolve("target/fleet-attestation.json")

        val mojo = BootTruthFleetDiffMojo().apply {
            this.baselineDir = baseDir.toFile()
            this.targetDir = targetDir.toFile()
            this.fleetName = "payments-fleet"
            this.format = "markdown"
            this.failOnRegression = true
            this.outputFile = reportOut.toFile()
            this.attestationOutputFile = attestationOut.toFile()
            this.projectBaseDir = tempDir.toFile()
        }

        assertThatThrownBy { mojo.execute() }
            .isInstanceOf(MojoFailureException::class.java)
            .hasMessageContaining("payments-fleet")

        assertThat(reportOut).exists()
        assertThat(Files.readString(reportOut))
            .contains("BootTruth Fleet Conditions Diff (`payments-fleet`) — `FAIL`")
            .contains("payments-api")
        assertThat(attestationOut).exists()
        assertThat(Files.readString(attestationOut))
            .contains("\"reportSha256\"")
            .contains("\"verdict\" : \"FAIL\"")
    }

    @Test
    fun `executes manifest fleet diff with SARIF relative URIs and fleet-wide ignore patterns cleanly`() {
        val repoRoot = Path.of("..").toAbsolutePath().normalize()
        val snapshots = Files.createDirectories(tempDir.resolve("snapshots"))
        Files.copy(repoRoot.resolve("samples/baseline-boot3.json"), snapshots.resolve("orders-base.json"))
        Files.copy(repoRoot.resolve("samples/target-boot4.json"), snapshots.resolve("orders-target.json"))
        val manifestFile = tempDir.resolve("fleet.json")
        Files.writeString(
            manifestFile,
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

        val sarifOut = tempDir.resolve("target/fleet.sarif")
        val attestationOut = tempDir.resolve("target/attestation.json")

        val mojo = BootTruthFleetDiffMojo().apply {
            this.manifest = manifestFile.toFile()
            this.format = "sarif"
            this.failOnRegression = true
            this.ignorePatterns = listOf(
                "regression:CaffeineCacheConfiguration",
                "disappeared:KafkaAutoConfiguration",
                "split:SecurityAutoConfiguration",
            )
            this.outputFile = sarifOut.toFile()
            this.attestationOutputFile = attestationOut.toFile()
            this.projectBaseDir = tempDir.toFile()
        }

        mojo.execute()

        assertThat(sarifOut).exists()
        assertThat(Files.readString(sarifOut))
            .contains("\"version\" : \"2.1.0\"")
            .contains("\"uri\" : \"snapshots/orders-target.json\"")
            .contains("\"kind\" : \"external\"")
        assertThat(attestationOut).exists()
        assertThat(Files.readString(attestationOut)).contains("\"verdict\" : \"PASS\"")
    }

    @Test
    fun `validates mutually exclusive manifest vs directory configuration and honors skip=true`() {
        BootTruthFleetDiffMojo().apply { skip = true }.execute()

        assertThatThrownBy {
            BootTruthFleetDiffMojo().execute()
        }
            .isInstanceOf(MojoExecutionException::class.java)
            .hasMessageContaining("requires either 'manifest' or both 'baselineDir' and 'targetDir'")

        assertThatThrownBy {
            BootTruthFleetDiffMojo().apply {
                manifest = tempDir.resolve("fleet.json").toFile()
                baselineDir = tempDir.toFile()
            }.execute()
        }
            .isInstanceOf(MojoExecutionException::class.java)
            .hasMessageContaining("not both")
    }
}
