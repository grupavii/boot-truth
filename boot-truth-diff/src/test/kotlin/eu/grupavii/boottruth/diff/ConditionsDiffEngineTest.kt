package eu.grupavii.boottruth.diff

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ConditionsDiffEngineTest {

    private val parser = ActuatorConditionsParser()
    private val engine = ConditionsDiffEngine()

    @Test
    fun `detects positive-to-negative regression, missing Boot 4 module with starter hint, and benign Boot 3-to-4 package rename`() {
        val boot3Baseline = """
            {
              "contexts": {
                "application": {
                  "positiveMatches": {
                    "org.springframework.boot.autoconfigure.jdbc.DataSourceConfiguration${'$'}Hikari": [
                      { "condition": "OnMissingBeanCondition", "message": "did not find any beans" }
                    ],
                    "org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration": [
                      { "condition": "OnWebApplicationCondition", "message": "found servlet web application" }
                    ],
                    "org.springframework.boot.autoconfigure.cache.CaffeineCacheConfiguration": [
                      { "condition": "OnClassCondition", "message": "found Caffeine" }
                    ],
                    "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration": [
                      { "condition": "OnClassCondition", "message": "found KafkaTemplate" }
                    ],
                    "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration": [
                      { "condition": "OnClassCondition", "message": "found Flyway" }
                    ]
                  },
                  "negativeMatches": {
                    "org.springframework.boot.autoconfigure.cache.SimpleCacheConfiguration": {
                      "notMatched": [
                        { "condition": "OnMissingBeanCondition", "message": "found CacheManager" }
                      ]
                    }
                  },
                  "exclusions": []
                }
              }
            }
        """.trimIndent()

        val boot4Target = """
            {
              "contexts": {
                "application": {
                  "positiveMatches": {
                    "org.springframework.boot.jdbc.autoconfigure.DataSourceConfiguration${'$'}Hikari": [
                      { "condition": "OnMissingBeanCondition", "message": "did not find any beans" }
                    ],
                    "org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration": [
                      { "condition": "OnWebApplicationCondition", "message": "found servlet web application" }
                    ],
                    "org.springframework.boot.cache.autoconfigure.SimpleCacheConfiguration": [
                      { "condition": "OnMissingBeanCondition", "message": "did not find any CacheManager" }
                    ]
                  },
                  "negativeMatches": {
                    "org.springframework.boot.cache.autoconfigure.CaffeineCacheConfiguration": {
                      "notMatched": [
                        { "condition": "OnClassCondition", "message": "did not find required class Caffeine" }
                      ]
                    }
                  },
                  "exclusions": []
                }
              }
            }
        """.trimIndent()

        val report = engine.diff(parser.parse(boot3Baseline), parser.parse(boot4Target))

        // Benign Boot 3 -> 4 relocations (Hikari, WebMvc) are matched and NOT flagged as disappeared!
        assertThat(report.hasRegressions).isTrue()
        assertThat(report.regressions.map { it.source })
            .containsExactly("org.springframework.boot.autoconfigure.cache.CaffeineCacheConfiguration")
        assertThat(report.disappeared.map { it.source })
            .containsExactly(
                "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration",
                "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration",
            )
        assertThat(report.disappeared.first().details.single()).contains("spring-boot-starter-flyway")
        assertThat(report.disappeared.last().details.single()).contains("spring-boot-starter-kafka")
        assertThat(report.newlyActivated.map { it.source })
            .containsExactly("org.springframework.boot.cache.autoconfigure.SimpleCacheConfiguration")

        val markdown = DiffReportFormatter.formatMarkdown(report)
        assertThat(markdown).contains("DRIFT DETECTED")
        assertThat(markdown).contains("spring-boot-starter-kafka")
    }

    @Test
    fun `canonicalizes sub-packages before broader parent prefixes`() {
        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.autoconfigure.web.reactive.function.client.WebClientAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.webclient.autoconfigure.WebClientAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.autoconfigure.security.oauth2.resource.reactive.ReactiveOAuth2ResourceServerAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.security.oauth2.server.resource.autoconfigure.reactive.ReactiveOAuth2ResourceServerAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.autoconfigure.security.oauth2.client.servlet.OAuth2ClientAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration")

        assertThat(Boot3To4PackageMap.relocations.size).isGreaterThanOrEqualTo(50)
    }

    @Test
    fun `emits Boot 4 split class warning on real sample snapshots when SecurityAutoConfiguration is excluded while ServletWebSecurityAutoConfiguration stays active`() {
        val repoRoot = java.nio.file.Path.of("..").normalize()
        val baseline = parser.parse(repoRoot.resolve("samples/baseline-boot3.json"))
        val target = parser.parse(repoRoot.resolve("samples/target-boot4.json"))

        val report = engine.diff(baseline, target)

        assertThat(report.hasRegressions).isTrue()
        assertThat(report.regressions.map { it.source })
            .containsExactly("org.springframework.boot.autoconfigure.cache.CaffeineCacheConfiguration")
        assertThat(report.disappeared.map { it.source })
            .containsExactly("org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration")
        assertThat(report.splitWarnings).hasSize(1)
        assertThat(report.splitWarnings.single().source)
            .isEqualTo("org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration")
        assertThat(report.splitWarnings.single().details.single())
            .contains("ServletWebSecurityAutoConfiguration")

        val markdown = DiffReportFormatter.formatMarkdown(report)
        assertThat(markdown).contains("Boot 4 Split Class Warnings")
        assertThat(markdown).contains("ServletWebSecurityAutoConfiguration")
    }

    @Test
    fun `does not flag false-positive disappeared warning when Boot 3 SecurityAutoConfiguration cleanly splits into Boot 4 replacements`() {
        val baseline = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration" to listOf("matched"),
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

        val report = engine.diff(baseline, target)

        assertThat(report.hasRegressions).isFalse()
        assertThat(report.disappeared).isEmpty()
        assertThat(report.splitWarnings).isEmpty()
    }

    @Test
    fun `handles RabbitMQ relocation from Boot 3 and Boot 4_0-4_1 to Boot 4_2 and hints spring-boot-starter-rabbitmq when missing`() {
        val boot40Baseline = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )
        val boot42Target = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.rabbitmq.autoconfigure.RabbitAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )
        assertThat(engine.diff(boot40Baseline, boot42Target).hasRegressions).isFalse()

        val boot3Baseline = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )
        assertThat(engine.diff(boot3Baseline, boot40Baseline).hasRegressions).isFalse()
        assertThat(engine.diff(boot3Baseline, boot42Target).hasRegressions).isFalse()

        // Upgrading Boot 4.0/4.1 -> 4.2 while keeping spring-boot-starter-amqp (now AMQP 1.0) drops RabbitAutoConfiguration
        val boot42MissingRabbit = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.amqp.autoconfigure.AmqpAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )
        val missingReport = engine.diff(boot40Baseline, boot42MissingRabbit)
        assertThat(missingReport.hasRegressions).isTrue()
        assertThat(missingReport.disappeared.map { it.source })
            .containsExactly("org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration")
        assertThat(missingReport.disappeared.single().details.single())
            .contains("spring-boot-starter-rabbitmq")
    }

    @Test
    fun `DriftIgnoreRules suppresses matched drifts by simple name, Boot 4 FQCN, glob, and category prefix while reporting suppressed items`() {
        val repoRoot = java.nio.file.Path.of("..").normalize()
        val baseline = parser.parse(repoRoot.resolve("samples/baseline-boot3.json"))
        val target = parser.parse(repoRoot.resolve("samples/target-boot4.json"))

        // Category-scoped ignore: only suppresses Caffeine regression; Kafka disappeared and Security split stay active
        val partialRules = DriftIgnoreRules.fromPatterns(
            listOf(
                "# comment line",
                "regression:*CacheConfiguration",
                "regression:KafkaAutoConfiguration", // wrong category -> should NOT suppress DISAPPEARED
            ),
        )
        val partialReport = ConditionsDiffEngine(ignoreRules = partialRules).diff(baseline, target)
        assertThat(partialReport.hasRegressions).isTrue()
        assertThat(partialReport.regressions).isEmpty()
        assertThat(partialReport.disappeared.map { it.source })
            .containsExactly("org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration")
        assertThat(partialReport.splitWarnings).hasSize(1)
        assertThat(partialReport.suppressed.map { it.source })
            .containsExactly("org.springframework.boot.autoconfigure.cache.CaffeineCacheConfiguration")

        // Suppressing all 3 regression classes (using Boot 4 FQCN for Kafka, simple name for Caffeine, category prefix for Security split)
        val fullRules = DriftIgnoreRules.fromPatterns(
            listOf(
                "CaffeineCacheConfiguration",
                "disappeared:org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration  # migrated to SQS",
                "split:SecurityAutoConfiguration",
            ),
        )
        val cleanReport = ConditionsDiffEngine(ignoreRules = fullRules).diff(baseline, target)
        assertThat(cleanReport.hasRegressions).isFalse()
        assertThat(cleanReport.regressions).isEmpty()
        assertThat(cleanReport.disappeared).isEmpty()
        assertThat(cleanReport.splitWarnings).isEmpty()
        assertThat(cleanReport.suppressed).hasSize(3)

        val markdown = DiffReportFormatter.formatMarkdown(cleanReport)
        assertThat(markdown)
            .contains("BootTruth Conditions Diff - `CLEAN`")
            .contains("| Suppressed (Allowlisted) | 3 |")
            .contains("### Suppressed (Allowlisted)")
            .contains("KafkaAutoConfiguration")

        val text = DiffReportFormatter.formatText(cleanReport)
        assertThat(text)
            .contains("Suppressed (Allowlisted)           : 3")
            .contains("SUPPRESSED (Allowlisted via --ignore / .boot-truth-ignore)")
    }

    @Test
    fun `enclosing configuration back-off does not misclassify nested bean method as disappeared Boot 4 starter`() {
        val baseline = ConditionsSnapshot(
            positiveMatches = mapOf(
                "DataSourceAutoConfiguration.PooledDataSourceConfiguration" to listOf("matched"),
                "DataSourceAutoConfiguration.PooledDataSourceConfiguration#jdbcConnectionDetails" to listOf("matched"),
                "OuterConfig\$InnerConfig" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )
        val target = ConditionsSnapshot(
            positiveMatches = emptyMap(),
            negativeMatches = mapOf(
                "DataSourceAutoConfiguration.PooledDataSourceConfiguration" to listOf(
                    "OnBeanCondition: @ConditionalOnMissingBean found bean reportingDataSource",
                ),
                "OuterConfig" to listOf("OnPropertyCondition: disabled"),
            ),
            exclusions = emptySet(),
        )

        val report = ConditionsDiffEngine().diff(baseline, target)
        assertThat(report.disappeared).isEmpty()
        assertThat(report.regressions.map { it.source })
            .containsExactlyInAnyOrder(
                "DataSourceAutoConfiguration.PooledDataSourceConfiguration",
                "OuterConfig\$InnerConfig",
            )
    }
}
