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
        ).isEqualTo("org.springframework.boot.security.oauth2.resource.autoconfigure.servlet.OAuth2ResourceServerAutoConfiguration")

        assertThat(Boot3To4PackageMap.relocations.size).isGreaterThanOrEqualTo(50)
    }
}
