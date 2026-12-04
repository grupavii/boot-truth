package eu.grupavii.boottruth.diff

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ConditionsDiffEngineTest {

    private val parser = ActuatorConditionsParser()
    private val engine = ConditionsDiffEngine()

    @Test
    fun `detects positive-to-negative regression, missing Boot 4 module, and benign Boot 3-to-4 package rename`() {
        val boot3Baseline = """
            {
              "contexts": {
                "application": {
                  "positiveMatches": {
                    "org.springframework.boot.autoconfigure.jdbc.DataSourceConfiguration${'$'}Hikari": [
                      { "condition": "OnMissingBeanCondition", "message": "did not find any beans" }
                    ],
                    "org.springframework.boot.autoconfigure.cache.CaffeineCacheConfiguration": [
                      { "condition": "OnClassCondition", "message": "found Caffeine" }
                    ],
                    "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration": [
                      { "condition": "OnClassCondition", "message": "found KafkaTemplate" }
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

        // DataSourceConfiguration$Hikari moved from boot 3 package to boot 4 package -> NOT flagged as disappeared!
        assertThat(report.hasRegressions).isTrue()
        assertThat(report.regressions.map { it.source })
            .containsExactly("org.springframework.boot.autoconfigure.cache.CaffeineCacheConfiguration")
        assertThat(report.disappeared.map { it.source })
            .containsExactly("org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration")
        assertThat(report.newlyActivated.map { it.source })
            .containsExactly("org.springframework.boot.cache.autoconfigure.SimpleCacheConfiguration")

        val markdown = DiffReportFormatter.formatMarkdown(report)
        assertThat(markdown).contains("DRIFT DETECTED")
        assertThat(markdown).contains("CaffeineCacheConfiguration")
        assertThat(markdown).contains("KafkaAutoConfiguration")
    }
}
