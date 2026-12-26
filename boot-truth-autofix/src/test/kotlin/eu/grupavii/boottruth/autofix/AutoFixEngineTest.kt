package eu.grupavii.boottruth.autofix

import eu.grupavii.boottruth.diff.ConditionDrift
import eu.grupavii.boottruth.diff.ConditionsDiffReport
import eu.grupavii.boottruth.diff.DriftKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class AutoFixEngineTest {

    @Test
    fun `plans and applies all Boot 3 to 4 SAFE_AUTO YAML migrations deterministically and idempotently`(@TempDir tempDir: Path) {
        val resources = Files.createDirectories(tempDir.resolve("src/main/resources"))
        val appYml = resources.resolve("application.yml")
        Files.writeString(
            appYml,
            """
            # Production service config
            spring:
              data:
                mongodb:
                  uri: mongodb://mongo.internal:27017/billing
              session:
                store-type: redis
                redis:
                  namespace: billing:session
              http:
                client:
                  connect-timeout: 2s
                  factory: jdk
              graphql:
                path: /api/graphql
              cache:
                caffeine:
                  spec: maximumSize=5000,expireAfterWrite=5m
            management:
              otlp:
                tracing:
                  endpoint: http://otel:4318/v1/traces
                logging:
                  endpoint: http://otel:4318/v1/logs
            """.trimIndent() + "\n",
        )

        val engine = AutoFixEngine()

        // Dry-run does not mutate files on disk
        val dryPlan = engine.plan(tempDir, AutoFixOptions(apply = false))
        assertThat(dryPlan.applied).isFalse()
        assertThat(dryPlan.hasApplicablePatches).isTrue()
        assertThat(dryPlan.patches).hasSize(1)
        assertThat(dryPlan.skippedConflicts).isEmpty()
        assertThat(dryPlan.patches.single().actions.map { it.recipeId }).contains(
            "FIX-MONGO-001",
            "FIX-SESSION-001",
            "FIX-SESSION-002",
            "FIX-HTTP-001",
            "FIX-GRAPHQL-001",
            "FIX-CACHE-001",
            "FIX-OBS-001",
            "FIX-OBS-002",
        )
        assertThat(dryPlan.combinedUnifiedDiff())
            .contains("--- a/src/main/resources/application.yml")
            .contains("+++ b/src/main/resources/application.yml")
            .contains("@@ ")
        assertThat(Files.readString(appYml)).contains("store-type: redis")

        // Apply mutates atomically
        val appliedPlan = engine.plan(tempDir, AutoFixOptions(apply = true))
        assertThat(appliedPlan.applied).isTrue()
        assertThat(appliedPlan.patches.single().actions).allMatch { it.status == FixStatus.APPLIED }

        val updatedYaml = Files.readString(appYml)
        assertThat(updatedYaml)
            .contains("# Production service config")
            .contains("uri: mongodb://mongo.internal:27017/billing")
            .contains("namespace: billing:session")
            .doesNotContain("store-type:")
            .contains("connect-timeout: 2s")
            .contains("factory: jdk")
            .contains("path: /api/graphql")
            .contains("type: caffeine")
            .contains("endpoint: http://otel:4318/v1/traces")
            .contains("endpoint: http://otel:4318/v1/logs")

        // Second run is strictly idempotent (zero patches)
        val secondRun = engine.plan(tempDir, AutoFixOptions(apply = true))
        assertThat(secondRun.hasApplicablePatches).isFalse()
        assertThat(secondRun.patches).isEmpty()
    }

    @Test
    fun `honors opt-in includeBuildFiles flag and consumes boot-truth-diff plus actuator boottruth diagnostics`(@TempDir tempDir: Path) {
        val resources = Files.createDirectories(tempDir.resolve("src/main/resources"))
        Files.writeString(
            resources.resolve("application.yml"),
            """
            spring:
              flyway:
                locations: classpath:db/migration
              rabbitmq:
                listener:
                  simple:
                    concurrency: 4
              batch:
                jdbc:
                  initialize-schema: always
            resilience4j:
              circuitbreaker:
                instances:
                  payments:
                    failure-rate-threshold: 50
            """.trimIndent() + "\n",
        )
        val gradleFile = tempDir.resolve("build.gradle.kts")
        Files.writeString(
            gradleFile,
            """
            dependencies {
                implementation("org.springframework.boot:spring-boot-starter-webmvc")
                implementation("org.flywaydb:flyway-core")
                implementation("org.springframework.boot:spring-boot-starter-amqp")
                implementation("org.springframework.boot:spring-boot-starter-batch")
                implementation("io.github.resilience4j:resilience4j-spring-boot3:2.2.0")
            }
            """.trimIndent() + "\n",
        )

        val diffReport = ConditionsDiffReport(
            regressions = emptyList(),
            disappeared = listOf(
                ConditionDrift(
                    source = "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration",
                    kind = DriftKind.DISAPPEARED_FROM_REPORT,
                    details = listOf("Absent in target"),
                ),
            ),
            splitWarnings = listOf(
                ConditionDrift(
                    source = "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration",
                    kind = DriftKind.SPLIT_CLASS_WARNING,
                    details = listOf("ServletWebSecurityAutoConfiguration remained active"),
                ),
            ),
            newlyActivated = emptyList(),
            newlyAdded = emptyList(),
        )
        val diagnostics = BootTruthDiagnosticsInput(
            orphanedViolations = listOf(
                OrphanedDiagnosticItem("BT-JDBC-001", listOf("spring.datasource.hikari.maximum-pool-size"), "BACKED_OFF"),
                OrphanedDiagnosticItem("BT-MAIL-001", listOf("spring.mail.host"), "ABSENT_FROM_REPORT"),
            ),
            classicBridgeArtifacts = listOf("spring-boot-starter-classic"),
        )

        val engine = AutoFixEngine()

        // Default (includeBuildFiles = false): build changes emitted as advisories, build.gradle.kts untouched!
        val defaultPlan = engine.plan(tempDir, AutoFixOptions(includeBuildFiles = false), diffReport, diagnostics)
        assertThat(defaultPlan.patches).isEmpty()
        assertThat(defaultPlan.advisories.map { it.recipeId }).contains(
            "FIX-STARTER-001",
            "FIX-STARTER-002",
            "FIX-STARTER-003",
            "FIX-STARTER-004",
            "FIX-STARTER-005",
            "FIX-ADVISORY-001",
        )

        // Opt-in includeBuildFiles = true: patches build.gradle.kts cleanly
        val buildPlan = engine.plan(tempDir, AutoFixOptions(includeBuildFiles = true, apply = true), diffReport, diagnostics)
        assertThat(buildPlan.applied).isTrue()
        assertThat(buildPlan.patches.map { it.relativePath }).containsExactly("build.gradle.kts")
        val updatedGradle = Files.readString(gradleFile)
        assertThat(updatedGradle)
            .contains("org.springframework.boot:spring-boot-starter-kafka")
            .contains("org.springframework.boot:spring-boot-starter-mail")
            .contains("org.springframework.boot:spring-boot-starter-flyway")
            .contains("org.springframework.boot:spring-boot-starter-rabbitmq")
            .contains("org.springframework.boot:spring-boot-starter-batch-jdbc")
            .contains("io.github.resilience4j:resilience4j-spring-boot4")
            .doesNotContain("flyway-core")
            .doesNotContain("resilience4j-spring-boot3")
    }

    @Test
    fun `emits zero false positives on already-migrated Boot 4 project and skips ambiguous multi-cache configs`(@TempDir tempDir: Path) {
        val resources = Files.createDirectories(tempDir.resolve("src/main/resources"))
        Files.writeString(
            resources.resolve("application.yml"),
            """
            spring:
              mongodb:
                uri: mongodb://mongo:27017/app
              session:
                data:
                  redis:
                    namespace: app:sessions
              http:
                clients:
                  connect-timeout: 2s
              graphql:
                http:
                  path: /graphql
              cache:
                caffeine:
                  spec: maximumSize=100
                redis:
                  time-to-live: 5m
            """.trimIndent() + "\n",
        )

        val plan = AutoFixEngine().plan(tempDir)
        assertThat(plan.hasApplicablePatches).isFalse()
        assertThat(plan.patches).isEmpty()
        assertThat(plan.skippedConflicts).isEmpty()
    }

    @Test
    fun `respects Gradle Version Catalog projects by emitting catalog advisory instead of raw coordinates`(@TempDir tempDir: Path) {
        Files.createDirectories(tempDir.resolve("gradle"))
        Files.writeString(tempDir.resolve("gradle/libs.versions.toml"), "[libraries]\n")
        Files.writeString(
            tempDir.resolve("build.gradle.kts"),
            """
            dependencies {
                implementation(libs.spring.boot.starter.webmvc)
            }
            """.trimIndent() + "\n",
        )

        val diffReport = ConditionsDiffReport(
            regressions = emptyList(),
            disappeared = listOf(
                ConditionDrift(
                    source = "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration",
                    kind = DriftKind.DISAPPEARED_FROM_REPORT,
                    details = listOf("Absent"),
                ),
            ),
            newlyActivated = emptyList(),
            newlyAdded = emptyList(),
        )

        val plan = AutoFixEngine().plan(tempDir, AutoFixOptions(includeBuildFiles = true), diffReport)
        assertThat(plan.patches).isEmpty()
        assertThat(plan.advisories).hasSize(1)
        assertThat(plan.advisories.single().summary).contains("libs.versions.toml")
        assertThat(plan.advisories.single().manualSnippet).contains("libs.spring.boot.starter.kafka")
    }
}
