package eu.grupavii.boottruth.core

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport
import org.springframework.boot.autoconfigure.condition.ConditionOutcome
import org.springframework.boot.autoconfigure.condition.SpringBootCondition
import org.springframework.context.annotation.ConditionContext
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.type.AnnotatedTypeMetadata

class OrphanedPropertyGuardTest {

    private class DummyCondition : SpringBootCondition() {
        override fun getMatchOutcome(context: ConditionContext, metadata: AnnotatedTypeMetadata): ConditionOutcome =
            ConditionOutcome.noMatch("dummy")
    }

    private fun newReport(): ConditionEvaluationReport =
        ConditionEvaluationReport.get(DefaultListableBeanFactory())

    @Test
    fun `emits zero violations when watched properties are not configured`() {
        val env = StandardEnvironment()
        val report = newReport()
        report.recordConditionEvaluation(
            "org.springframework.boot.jdbc.autoconfigure.DataSourceConfiguration\$Hikari",
            DummyCondition(),
            ConditionOutcome.noMatch("@ConditionalOnMissingBean found custom DataSource"),
        )

        val result = OrphanedPropertyGuard().inspect(env, report)

        assertThat(result.hasViolations).isFalse()
        assertThat(result.evaluatedRules).isEqualTo(BuiltInRules.defaults().size)
    }

    @Test
    fun `detects orphaned Hikari property when DataSourceConfiguration Hikari backs off`() {
        val env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.datasource.hikari.maximum-pool-size" to "25"),
                ),
            )
        }
        val report = newReport()
        report.recordConditionEvaluation(
            "org.springframework.boot.jdbc.autoconfigure.DataSourceConfiguration\$Hikari",
            DummyCondition(),
            ConditionOutcome.noMatch("@ConditionalOnMissingBean found beans of type javax.sql.DataSource: reportingDataSource"),
        )

        val result = OrphanedPropertyGuard().inspect(env, report)

        assertThat(result.violations).hasSize(1)
        val violation = result.violations.single()
        assertThat(violation.rule.id).isEqualTo("BT-JDBC-001")
        assertThat(violation.consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(violation.configuredProperties).containsExactly("spring.datasource.hikari.maximum-pool-size")
        assertThat(violation.unmetReasons.first()).contains("reportingDataSource")
    }

    @Test
    fun `passes cleanly when configured property has a matching auto-configuration consumer`() {
        val env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.cache.caffeine.spec" to "maximumSize=1000,expireAfterWrite=5m"),
                ),
            )
        }
        val report = newReport()
        report.recordConditionEvaluation(
            "org.springframework.boot.cache.autoconfigure.CaffeineCacheConfiguration",
            DummyCondition(),
            ConditionOutcome.match("@ConditionalOnClass found Caffeine"),
        )

        val result = OrphanedPropertyGuard().inspect(env, report)

        assertThat(result.hasViolations).isFalse()
    }

    @Test
    fun `flags ABSENT_FROM_REPORT when modular Boot 4 auto-configuration jar is missing`() {
        val env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.kafka.listener.concurrency" to "4"),
                ),
            )
        }
        val report = newReport() // Kafka auto-config never even loaded

        val result = OrphanedPropertyGuard().inspect(env, report)

        assertThat(result.violations).hasSize(1)
        assertThat(result.violations.single().rule.id).isEqualTo("BT-KAFKA-001")
        assertThat(result.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)
    }

    @Test
    fun `respects disabledRuleIds allowlist`() {
        val env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.rsocket.server.fragment-size" to "1MB"),
                ),
            )
        }
        val report = newReport()

        val result = OrphanedPropertyGuard(disabledRuleIds = setOf("BT-RSOCKET-001")).inspect(env, report)

        assertThat(result.hasViolations).isFalse()
    }
}
