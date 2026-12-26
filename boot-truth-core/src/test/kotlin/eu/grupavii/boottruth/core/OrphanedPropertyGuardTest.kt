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

    @Test
    fun `BT-OBS-001 detects orphaned OTLP export and skips when explicitly disabled`() {
        val report = newReport()
        report.recordConditionEvaluation(
            "org.springframework.boot.micrometer.metrics.autoconfigure.export.otlp.OtlpMetricsExportAutoConfiguration",
            DummyCondition(),
            ConditionOutcome.noMatch("@ConditionalOnClass did not find required class OpenTelemetryProperties"),
        )

        val brokenEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("management.otlp.metrics.export.url" to "http://otel-collector:4318/v1/metrics"),
                ),
            )
        }
        val broken = OrphanedPropertyGuard().inspect(brokenEnv, report)
        assertThat(broken.violations).hasSize(1)
        assertThat(broken.violations.single().rule.id).isEqualTo("BT-OBS-001")
        assertThat(broken.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val disabledEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "management.otlp.metrics.export.url" to "http://otel-collector:4318/v1/metrics",
                        "management.otlp.metrics.export.enabled" to "false",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(disabledEnv, report).hasViolations).isFalse()
    }

    @Test
    fun `BT-OBS-002 detects orphaned Prometheus export and skips when explicitly disabled`() {
        val report = newReport()
        report.recordConditionEvaluation(
            "org.springframework.boot.micrometer.metrics.autoconfigure.export.prometheus.PrometheusMetricsExportAutoConfiguration",
            DummyCondition(),
            ConditionOutcome.noMatch("@ConditionalOnClass did not find PrometheusMeterRegistry"),
        )

        val brokenEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("management.prometheus.metrics.export.step" to "30s"),
                ),
            )
        }
        val broken = OrphanedPropertyGuard().inspect(brokenEnv, report)
        assertThat(broken.violations).hasSize(1)
        assertThat(broken.violations.single().rule.id).isEqualTo("BT-OBS-002")

        val disabledEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "management.prometheus.metrics.export.step" to "30s",
                        "management.prometheus.metrics.export.enabled" to "false",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(disabledEnv, report).hasViolations).isFalse()
    }

    @Test
    fun `BT-R2DBC-001 detects orphaned R2DBC pool config and skips when pooling disabled`() {
        val report = newReport()
        report.recordConditionEvaluation(
            "org.springframework.boot.r2dbc.autoconfigure.ConnectionFactoryConfigurations\$PoolConfiguration\$PooledConnectionFactoryConfiguration",
            DummyCondition(),
            ConditionOutcome.noMatch("@ConditionalOnClass did not find io.r2dbc.pool.ConnectionPool"),
        )

        val brokenEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.r2dbc.pool.max-size" to "20"),
                ),
            )
        }
        val broken = OrphanedPropertyGuard().inspect(brokenEnv, report)
        assertThat(broken.violations).hasSize(1)
        assertThat(broken.violations.single().rule.id).isEqualTo("BT-R2DBC-001")

        val disabledEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.r2dbc.pool.max-size" to "20",
                        "spring.r2dbc.pool.enabled" to "false",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(disabledEnv, report).hasViolations).isFalse()
    }

    @Test
    fun `BT-AMQP-001 detects orphaned RabbitMQ listener config and passes when matched`() {
        val env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.rabbitmq.listener.simple.concurrency" to "4"),
                ),
            )
        }
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.rabbitmq.autoconfigure.RabbitAnnotationDrivenConfiguration#simpleRabbitListenerContainerFactory",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean rabbitListenerContainerFactory"),
            )
        }
        val broken = OrphanedPropertyGuard().inspect(env, backedOffReport)
        assertThat(broken.violations).hasSize(1)
        assertThat(broken.violations.single().rule.id).isEqualTo("BT-AMQP-001")

        // Backwards-compatible with Boot 4.0-4.1 org.springframework.boot.amqp.autoconfigure package
        val boot40MatchedReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.amqp.autoconfigure.RabbitAnnotationDrivenConfiguration#simpleRabbitListenerContainerFactory",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(env, boot40MatchedReport).hasViolations).isFalse()

        val matchedReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.rabbitmq.autoconfigure.RabbitAnnotationDrivenConfiguration#simpleRabbitListenerContainerFactory",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(env, matchedReport).hasViolations).isFalse()
    }

    @Test
    fun `BT-VTHREADS-001 fires only when virtual threads enabled=true and TaskExecutor backed off`() {
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.task.TaskExecutorConfigurations\$TaskExecutorConfiguration#applicationTaskExecutorVirtualThreads",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found customExecutor"),
            )
        }

        val enabledEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.threads.virtual.enabled" to "true"),
                ),
            )
        }
        val violationReport = OrphanedPropertyGuard().inspect(enabledEnv, backedOffReport)
        assertThat(violationReport.violations).hasSize(1)
        assertThat(violationReport.violations.single().rule.id).isEqualTo("BT-VTHREADS-001")

        // Zero false positives when explicitly set to false
        val disabledEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.threads.virtual.enabled" to "false"),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(disabledEnv, backedOffReport).hasViolations).isFalse()

        // Zero false positives in narrow slice tests where TaskExecutionAutoConfiguration is absent
        assertThat(OrphanedPropertyGuard().inspect(enabledEnv, newReport()).hasViolations).isFalse()

        // Detects back-off when the enclosing @Configuration class backed off before evaluating the @Bean method
        val enclosingBackedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.task.TaskExecutorConfigurations\$TaskExecutorConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("OnExecutorCondition found customExecutor"),
            )
        }
        val enclosingResult = OrphanedPropertyGuard().inspect(enabledEnv, enclosingBackedOffReport)
        assertThat(enclosingResult.violations).hasSize(1)
        assertThat(enclosingResult.violations.single().rule.id).isEqualTo("BT-VTHREADS-001")
        assertThat(enclosingResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
    }

    @Test
    fun `BT-TASK-001 detects orphaned spring task execution pool properties when platform executor backs off`() {
        val env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.task.execution.pool.max-size" to "32"),
                ),
            )
        }
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.task.TaskExecutorConfigurations\$TaskExecutorConfiguration#applicationTaskExecutor",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnThreading did not match PLATFORM"),
            )
        }
        val result = OrphanedPropertyGuard().inspect(env, backedOffReport)
        assertThat(result.violations).hasSize(1)
        assertThat(result.violations.single().rule.id).isEqualTo("BT-TASK-001")

        // Zero false positives when TaskExecutionAutoConfiguration is absent from a narrow slice test
        assertThat(OrphanedPropertyGuard().inspect(env, newReport()).hasViolations).isFalse()
    }

    @Test
    fun `BT-SCHED-001 detects orphaned spring task scheduling pool properties when platform scheduler backs off`() {
        val env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.task.scheduling.pool.size" to "4"),
                ),
            )
        }
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.task.DefaultTaskSchedulerConfiguration#taskScheduler",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnThreading did not match PLATFORM"),
            )
        }
        val result = OrphanedPropertyGuard().inspect(env, backedOffReport)
        assertThat(result.violations).hasSize(1)
        assertThat(result.violations.single().rule.id).isEqualTo("BT-SCHED-001")
        assertThat(result.violations.single().rule.severity).isEqualTo(RuleSeverity.ERROR)

        // Also remains backwards-compatible with Spring Boot 4.0.x / 3.x TaskSchedulerConfiguration#taskScheduler
        val boot40BackedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.task.TaskSchedulingConfigurations\$TaskSchedulerConfiguration#taskScheduler",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnThreading did not match PLATFORM"),
            )
        }
        val boot40Result = OrphanedPropertyGuard().inspect(env, boot40BackedOffReport)
        assertThat(boot40Result.violations).hasSize(1)
        assertThat(boot40Result.violations.single().rule.id).isEqualTo("BT-SCHED-001")

        // Detects back-off when the enclosing TaskSchedulerConfiguration backed off (e.g. custom TaskScheduler or missing @EnableScheduling)
        val enclosingBackedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.task.TaskSchedulingConfigurations\$TaskSchedulerConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found customTaskScheduler"),
            )
        }
        val enclosingResult = OrphanedPropertyGuard().inspect(env, enclosingBackedOffReport)
        assertThat(enclosingResult.violations).hasSize(1)
        assertThat(enclosingResult.violations.single().rule.id).isEqualTo("BT-SCHED-001")
        assertThat(enclosingResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        // Zero false positives when user did not configure spring.task.scheduling.pool.*
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), backedOffReport).hasViolations).isFalse()

        // Zero false positives when TaskSchedulingAutoConfiguration is absent from a narrow slice test
        assertThat(OrphanedPropertyGuard().inspect(env, newReport()).hasViolations).isFalse()
    }

    @Test
    fun `BT-SEC-001 flags backed-off ServletWebSecurityAutoConfiguration even when Boot 4 core SecurityAutoConfiguration matched`() {
        val env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.security.user.name" to "admin"),
                ),
            )
        }
        val report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnWebApplication did not find servlet web application"),
            )
        }

        val result = OrphanedPropertyGuard().inspect(env, report)
        assertThat(result.violations).hasSize(1)
        assertThat(result.violations.single().rule.id).isEqualTo("BT-SEC-001")
        assertThat(result.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val matchedWebReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(env, matchedWebReport).hasViolations).isFalse()
    }

    @Test
    fun `discovers custom rule properties outside spring and management prefixes from systemEnvironment and systemProperties`() {
        val customRule = PropertyConsumerRule(
            id = "ACME-RESILIENCE-001",
            propertyPrefixes = listOf("resilience4j.circuitbreaker"),
            expectedConsumers = listOf("CircuitBreakerAutoConfiguration"),
            description = "Resilience4j circuit breaker properties configured, but CircuitBreakerAutoConfiguration did not match.",
            remediation = "Add resilience4j-spring-boot starter to the classpath.",
            disabledWhenPropertyValues = mapOf("acme.resilience.disabled" to "true"),
        )
        val env = StandardEnvironment().apply {
            propertySources.replace(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                MapPropertySource(
                    StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                    mapOf(
                        "PATH" to "/usr/bin",
                        "RESILIENCE4J_CIRCUITBREAKER_INSTANCES_PAYMENTS_SLIDING_WINDOW_SIZE" to "20",
                    ),
                ),
            )
        }

        val violationReport = OrphanedPropertyGuard(rules = listOf(customRule)).inspect(env, newReport())
        assertThat(violationReport.violations).hasSize(1)
        assertThat(violationReport.violations.single().rule.id).isEqualTo("ACME-RESILIENCE-001")
        assertThat(violationReport.violations.single().configuredProperties)
            .containsExactly("RESILIENCE4J_CIRCUITBREAKER_INSTANCES_PAYMENTS_SLIDING_WINDOW_SIZE")

        // Also honors disabledWhenPropertyValues passed via systemProperties (-D)
        env.propertySources.replace(
            StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
            MapPropertySource(
                StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
                mapOf("acme.resilience.disabled" to "true"),
            ),
        )
        assertThat(OrphanedPropertyGuard(rules = listOf(customRule)).inspect(env, newReport()).hasViolations).isFalse()
    }

    @Test
    fun `BT-JACKSON-001 detects orphaned spring jackson properties on custom mapper back-off with zero false positives`() {
        val backedOffBoot4Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration#jacksonJsonMapper",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean extraJsonMapper"),
            )
        }

        // Zero-false-positive: no spring.jackson.* configured
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), backedOffBoot4Report).hasViolations).isFalse()

        val env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.jackson.property-naming-strategy" to "SNAKE_CASE",
                        "spring.jackson.serialization.indent-output" to "true",
                    ),
                ),
            )
        }

        val boot4Violation = OrphanedPropertyGuard().inspect(env, backedOffBoot4Report)
        assertThat(boot4Violation.violations).hasSize(1)
        assertThat(boot4Violation.violations.single().rule.id).isEqualTo("BT-JACKSON-001")
        assertThat(boot4Violation.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(boot4Violation.violations.single().unmetReasons.single()).contains("extraJsonMapper")

        // Also catches missing spring-boot-starter-json / spring-boot-starter-jackson
        val absentViolation = OrphanedPropertyGuard().inspect(env, newReport())
        assertThat(absentViolation.violations).hasSize(1)
        assertThat(absentViolation.violations.single().rule.id).isEqualTo("BT-JACKSON-001")
        assertThat(absentViolation.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        // Passes when Boot 4 jacksonJsonMapper matches
        val matchedBoot4Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration#jacksonJsonMapper",
                DummyCondition(),
                ConditionOutcome.match("@ConditionalOnMissingBean did not find any beans"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(env, matchedBoot4Report).hasViolations).isFalse()

        // Also compatible with Boot 3 JacksonObjectMapperConfiguration#jacksonObjectMapper (both backed-off and matched)
        val backedOffBoot3Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration\$JacksonObjectMapperConfiguration#jacksonObjectMapper",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean secondObjectMapper"),
            )
        }
        val boot3Violation = OrphanedPropertyGuard().inspect(env, backedOffBoot3Report)
        assertThat(boot3Violation.violations).hasSize(1)
        assertThat(boot3Violation.violations.single().rule.id).isEqualTo("BT-JACKSON-001")
        assertThat(boot3Violation.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(boot3Violation.violations.single().unmetReasons.single()).contains("secondObjectMapper")

        val matchedBoot3Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration\$JacksonObjectMapperConfiguration#jacksonObjectMapper",
                DummyCondition(),
                ConditionOutcome.match("@ConditionalOnMissingBean did not find any beans"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(env, matchedBoot3Report).hasViolations).isFalse()

        // Explicit exclusion of JacksonAutoConfiguration is classified as EXCLUDED
        val excludedBoot4Report = newReport().apply {
            recordExclusions(listOf("org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration"))
        }
        val excludedViolation = OrphanedPropertyGuard().inspect(env, excludedBoot4Report)
        assertThat(excludedViolation.violations).hasSize(1)
        assertThat(excludedViolation.violations.single().rule.id).isEqualTo("BT-JACKSON-001")
        assertThat(excludedViolation.violations.single().consumerStatus).isEqualTo(ConsumerStatus.EXCLUDED)

        // Reverse mixup: spring.jackson.* configured while only Jackson2AutoConfiguration matched -> BT-JACKSON-001 fires, BT-JACKSON-002 stays silent
        val onlyJackson2Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration\$JacksonObjectMapperConfiguration#jackson2ObjectMapper",
                DummyCondition(),
                ConditionOutcome.match("@ConditionalOnMissingBean did not find any beans"),
            )
        }
        val reverseMixup = OrphanedPropertyGuard().inspect(env, onlyJackson2Report)
        assertThat(reverseMixup.violations).hasSize(1)
        assertThat(reverseMixup.violations.single().rule.id).isEqualTo("BT-JACKSON-001")
        assertThat(reverseMixup.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)
    }

    @Test
    fun `BT-JACKSON-002 detects orphaned spring jackson2 properties across back-off, enclosing back-off, exclusion, and Jackson 3 mixup with zero false positives`() {
        val backedOffMethodReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration\$JacksonObjectMapperConfiguration#jackson2ObjectMapper",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean legacyObjectMapper"),
            )
        }

        // Zero-false-positive: no spring.jackson2.* configured
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), backedOffMethodReport).hasViolations).isFalse()

        // Zero-false-positive: spring.jackson.use-jackson2-defaults=true belongs to Jackson 3 (spring.jackson.*), NOT spring.jackson2.*
        val jackson3DefaultsEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.jackson.use-jackson2-defaults" to "true"),
                ),
            )
        }
        val matchedJackson3Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration#jacksonJsonMapper",
                DummyCondition(),
                ConditionOutcome.match("@ConditionalOnMissingBean did not find any beans"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jackson3DefaultsEnv, matchedJackson3Report).hasViolations).isFalse()

        val jackson2Env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.jackson2.property-naming-strategy" to "SNAKE_CASE",
                        "spring.jackson2.serialization.indent-output" to "true",
                    ),
                ),
            )
        }

        // Direct @Bean method back-off (custom com.fasterxml.jackson.databind.ObjectMapper)
        val methodBackOff = OrphanedPropertyGuard().inspect(jackson2Env, backedOffMethodReport)
        assertThat(methodBackOff.violations).hasSize(1)
        assertThat(methodBackOff.violations.single().rule.id).isEqualTo("BT-JACKSON-002")
        assertThat(methodBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(methodBackOff.violations.single().unmetReasons.single()).contains("legacyObjectMapper")

        // Enclosing nested class back-off (missing Jackson2ObjectMapperBuilder from spring-web)
        val nestedBackOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration\$JacksonObjectMapperConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnClass did not find required class 'org.springframework.http.converter.json.Jackson2ObjectMapperBuilder'"),
            )
        }
        val nestedBackOff = OrphanedPropertyGuard().inspect(jackson2Env, nestedBackOffReport)
        assertThat(nestedBackOff.violations).hasSize(1)
        assertThat(nestedBackOff.violations.single().rule.id).isEqualTo("BT-JACKSON-002")
        assertThat(nestedBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(nestedBackOff.violations.single().unmetReasons.single()).contains("Jackson2ObjectMapperBuilder")

        // Outer @AutoConfiguration back-off (missing com.fasterxml.jackson.databind.ObjectMapper)
        val outerBackOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnClass did not find required class 'com.fasterxml.jackson.databind.ObjectMapper'"),
            )
        }
        val outerBackOff = OrphanedPropertyGuard().inspect(jackson2Env, outerBackOffReport)
        assertThat(outerBackOff.violations).hasSize(1)
        assertThat(outerBackOff.violations.single().rule.id).isEqualTo("BT-JACKSON-002")
        assertThat(outerBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(outerBackOff.violations.single().unmetReasons.single()).contains("com.fasterxml.jackson.databind.ObjectMapper")

        // Explicit exclusion of Jackson2AutoConfiguration
        val excludedReport = newReport().apply {
            recordExclusions(listOf("org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration"))
        }
        val excluded = OrphanedPropertyGuard().inspect(jackson2Env, excludedReport)
        assertThat(excluded.violations).hasSize(1)
        assertThat(excluded.violations.single().rule.id).isEqualTo("BT-JACKSON-002")
        assertThat(excluded.violations.single().consumerStatus).isEqualTo(ConsumerStatus.EXCLUDED)

        // Jackson 2 vs Jackson 3 mixup: spring.jackson2.* set while only Jackson 3 JacksonAutoConfiguration matched
        val jackson3Mixup = OrphanedPropertyGuard().inspect(jackson2Env, matchedJackson3Report)
        assertThat(jackson3Mixup.violations).hasSize(1)
        assertThat(jackson3Mixup.violations.single().rule.id).isEqualTo("BT-JACKSON-002")
        assertThat(jackson3Mixup.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        // Passes cleanly when Boot 4 Jackson2AutoConfiguration#jackson2ObjectMapper matches
        val matchedJackson2Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration\$JacksonObjectMapperConfiguration#jackson2ObjectMapper",
                DummyCondition(),
                ConditionOutcome.match("@ConditionalOnMissingBean did not find any beans"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jackson2Env, matchedJackson2Report).hasViolations).isFalse()
    }

    @Test
    fun `BT-FLYWAY-001 detects orphaned spring flyway properties across back-off, enclosing back-off, exclusion, and missing starter with zero false positives`() {
        val backedOffBoot4Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration\$FlywayConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean (types: org.flywaydb.core.Flyway) found bean customFlyway"),
            )
        }

        // Zero-false-positive: no spring.flyway.* configured
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), backedOffBoot4Report).hasViolations).isFalse()

        val flywayEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.flyway.locations" to "classpath:db/migration",
                        "spring.flyway.baseline-on-migrate" to "true",
                    ),
                ),
            )
        }

        // Direct nested configuration back-off (custom @Bean Flyway)
        val customBeanBackOff = OrphanedPropertyGuard().inspect(flywayEnv, backedOffBoot4Report)
        assertThat(customBeanBackOff.violations).hasSize(1)
        assertThat(customBeanBackOff.violations.single().rule.id).isEqualTo("BT-FLYWAY-001")
        assertThat(customBeanBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(customBeanBackOff.violations.single().unmetReasons.single()).contains("customFlyway")

        // Enclosing @AutoConfiguration back-off when nested class records "Ancestor ... did not match"
        val ancestorBackOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("FlywayDataSourceCondition did not find DataSource bean, JdbcConnectionDetails bean, or spring.flyway.url"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration\$FlywayConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("Ancestor org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration did not match"),
            )
        }
        val ancestorBackOff = OrphanedPropertyGuard().inspect(flywayEnv, ancestorBackOffReport)
        assertThat(ancestorBackOff.violations).hasSize(1)
        assertThat(ancestorBackOff.violations.single().rule.id).isEqualTo("BT-FLYWAY-001")
        assertThat(ancestorBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(ancestorBackOff.violations.single().unmetReasons.joinToString(" | "))
            .contains("FlywayDataSourceCondition")
            .contains("Ancestor org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration did not match")

        // Enclosing @AutoConfiguration back-off (nested class never evaluated at all, e.g. missing Flyway.class)
        val outerBackOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("FlywayDataSourceCondition did not find DataSource bean, JdbcConnectionDetails bean, or spring.flyway.url"),
            )
        }
        val outerBackOff = OrphanedPropertyGuard().inspect(flywayEnv, outerBackOffReport)
        assertThat(outerBackOff.violations).hasSize(1)
        assertThat(outerBackOff.violations.single().rule.id).isEqualTo("BT-FLYWAY-001")
        assertThat(outerBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(outerBackOff.violations.single().unmetReasons.single()).contains("FlywayDataSourceCondition")

        // Explicit exclusion of FlywayAutoConfiguration
        val excludedReport = newReport().apply {
            recordExclusions(listOf("org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration"))
        }
        val excluded = OrphanedPropertyGuard().inspect(flywayEnv, excludedReport)
        assertThat(excluded.violations).hasSize(1)
        assertThat(excluded.violations.single().rule.id).isEqualTo("BT-FLYWAY-001")
        assertThat(excluded.violations.single().consumerStatus).isEqualTo(ConsumerStatus.EXCLUDED)

        // Missing Boot 4 modular starter (spring-boot-starter-flyway absent from classpath)
        val absent = OrphanedPropertyGuard().inspect(flywayEnv, newReport())
        assertThat(absent.violations).hasSize(1)
        assertThat(absent.violations.single().rule.id).isEqualTo("BT-FLYWAY-001")
        assertThat(absent.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        // Zero-false-positive: explicitly disabled via spring.flyway.enabled=false
        val disabledEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.flyway.locations" to "classpath:db/migration",
                        "spring.flyway.enabled" to "false",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(disabledEnv, backedOffBoot4Report).hasViolations).isFalse()
        assertThat(OrphanedPropertyGuard().inspect(disabledEnv, newReport()).hasViolations).isFalse()

        // Passes cleanly when Boot 4 FlywayAutoConfiguration$FlywayConfiguration matches
        val matchedBoot4Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration\$FlywayConfiguration",
                DummyCondition(),
                ConditionOutcome.match("@ConditionalOnMissingBean did not find any beans"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(flywayEnv, matchedBoot4Report).hasViolations).isFalse()

        // Also compatible with Boot 3 package org.springframework.boot.autoconfigure.flyway.*
        val backedOffBoot3Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration\$FlywayConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean legacyFlyway"),
            )
        }
        val boot3BackOff = OrphanedPropertyGuard().inspect(flywayEnv, backedOffBoot3Report)
        assertThat(boot3BackOff.violations).hasSize(1)
        assertThat(boot3BackOff.violations.single().rule.id).isEqualTo("BT-FLYWAY-001")
        assertThat(boot3BackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(boot3BackOff.violations.single().unmetReasons.single()).contains("legacyFlyway")

        val matchedBoot3Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration\$FlywayConfiguration",
                DummyCondition(),
                ConditionOutcome.match("@ConditionalOnMissingBean did not find any beans"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(flywayEnv, matchedBoot3Report).hasViolations).isFalse()
    }

    @Test
    fun `BT-LIQUIBASE-001 detects orphaned spring liquibase properties across back-off, ancestor back-off, enclosing back-off, exclusion, and missing starter with zero false positives`() {
        val backedOffBoot4Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration\$LiquibaseConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean (types: liquibase.integration.spring.SpringLiquibase) found bean customLiquibase"),
            )
        }

        // Zero-false-positive: no spring.liquibase.* configured
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), backedOffBoot4Report).hasViolations).isFalse()

        val liquibaseEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.liquibase.change-log" to "classpath:db/changelog/db.changelog-master.yaml",
                        "spring.liquibase.contexts" to "prod",
                    ),
                ),
            )
        }

        // Direct nested configuration back-off (custom @Bean SpringLiquibase)
        val customBeanBackOff = OrphanedPropertyGuard().inspect(liquibaseEnv, backedOffBoot4Report)
        assertThat(customBeanBackOff.violations).hasSize(1)
        assertThat(customBeanBackOff.violations.single().rule.id).isEqualTo("BT-LIQUIBASE-001")
        assertThat(customBeanBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(customBeanBackOff.violations.single().unmetReasons.single()).contains("customLiquibase")

        // Enclosing @AutoConfiguration back-off when nested class records "Ancestor ... did not match"
        val ancestorBackOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("LiquibaseDataSourceCondition did not find DataSource bean, JdbcConnectionDetails bean, or spring.liquibase.url"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration\$LiquibaseConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("Ancestor org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration did not match"),
            )
        }
        val ancestorBackOff = OrphanedPropertyGuard().inspect(liquibaseEnv, ancestorBackOffReport)
        assertThat(ancestorBackOff.violations).hasSize(1)
        assertThat(ancestorBackOff.violations.single().rule.id).isEqualTo("BT-LIQUIBASE-001")
        assertThat(ancestorBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(ancestorBackOff.violations.single().unmetReasons.joinToString(" | "))
            .contains("LiquibaseDataSourceCondition")
            .contains("Ancestor org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration did not match")

        // Enclosing @AutoConfiguration back-off (nested class never evaluated at all, e.g. missing SpringLiquibase)
        val outerBackOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnClass did not find required class 'liquibase.integration.spring.SpringLiquibase'"),
            )
        }
        val outerBackOff = OrphanedPropertyGuard().inspect(liquibaseEnv, outerBackOffReport)
        assertThat(outerBackOff.violations).hasSize(1)
        assertThat(outerBackOff.violations.single().rule.id).isEqualTo("BT-LIQUIBASE-001")
        assertThat(outerBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(outerBackOff.violations.single().unmetReasons.single()).contains("SpringLiquibase")

        // Explicit exclusion of LiquibaseAutoConfiguration
        val excludedReport = newReport().apply {
            recordExclusions(listOf("org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration"))
        }
        val excluded = OrphanedPropertyGuard().inspect(liquibaseEnv, excludedReport)
        assertThat(excluded.violations).hasSize(1)
        assertThat(excluded.violations.single().rule.id).isEqualTo("BT-LIQUIBASE-001")
        assertThat(excluded.violations.single().consumerStatus).isEqualTo(ConsumerStatus.EXCLUDED)

        // Missing Boot 4 modular starter (spring-boot-starter-liquibase absent from classpath)
        val absent = OrphanedPropertyGuard().inspect(liquibaseEnv, newReport())
        assertThat(absent.violations).hasSize(1)
        assertThat(absent.violations.single().rule.id).isEqualTo("BT-LIQUIBASE-001")
        assertThat(absent.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        // Zero-false-positive: explicitly disabled via spring.liquibase.enabled=false
        val disabledEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.liquibase.change-log" to "classpath:db/changelog/db.changelog-master.yaml",
                        "spring.liquibase.enabled" to "false",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(disabledEnv, backedOffBoot4Report).hasViolations).isFalse()
        assertThat(OrphanedPropertyGuard().inspect(disabledEnv, newReport()).hasViolations).isFalse()

        // Passes cleanly when Boot 4 LiquibaseAutoConfiguration$LiquibaseConfiguration matches
        val matchedBoot4Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration\$LiquibaseConfiguration",
                DummyCondition(),
                ConditionOutcome.match("@ConditionalOnMissingBean did not find any beans"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(liquibaseEnv, matchedBoot4Report).hasViolations).isFalse()

        // Also compatible with Boot 3 package org.springframework.boot.autoconfigure.liquibase.*
        val backedOffBoot3Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.liquibase.LiquibaseAutoConfiguration\$LiquibaseConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean legacyLiquibase"),
            )
        }
        val boot3BackOff = OrphanedPropertyGuard().inspect(liquibaseEnv, backedOffBoot3Report)
        assertThat(boot3BackOff.violations).hasSize(1)
        assertThat(boot3BackOff.violations.single().rule.id).isEqualTo("BT-LIQUIBASE-001")
        assertThat(boot3BackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(boot3BackOff.violations.single().unmetReasons.single()).contains("legacyLiquibase")

        val matchedBoot3Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.liquibase.LiquibaseAutoConfiguration\$LiquibaseConfiguration",
                DummyCondition(),
                ConditionOutcome.match("@ConditionalOnMissingBean did not find any beans"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(liquibaseEnv, matchedBoot3Report).hasViolations).isFalse()
    }

    @Test
    fun `BT-OAUTH2-001 catches orphaned OAuth2 Resource Server JWT and opaque-token config across Boot 4 Servlet, Reactive, and Boot 3 with zero false positives`() {
        val jwtEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri" to "https://idp.example.com/.well-known/jwks.json",
                        "spring.security.oauth2.resourceserver.jwt.audiences" to "payments-api",
                    ),
                ),
            )
        }
        val opaqueEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.security.oauth2.resourceserver.opaquetoken.introspection-uri" to "https://idp.example.com/oauth2/introspect",
                        "spring.security.oauth2.resourceserver.opaquetoken.client-id" to "svc-client",
                    ),
                ),
            )
        }

        fun reportWithWebSecurity(): ConditionEvaluationReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }

        // Zero-false-positive: nothing configured under spring.security.oauth2.resourceserver.*
        val customDecoderBackOffReport = reportWithWebSecurity().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.JwtDecoderConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customJwtDecoder"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), customDecoderBackOffReport).hasViolations).isFalse()

        // Zero-false-positive: only converter claim properties configured (consumed by JwtConverterConfiguration, not JwtDecoderConfiguration)
        val converterOnlyEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.security.oauth2.resourceserver.jwt.authorities-claim-name" to "roles"),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(converterOnlyEnv, customDecoderBackOffReport).hasViolations).isFalse()

        // Boot 4 enclosing class back-off (custom @Bean JwtDecoder kills jwk-set-uri / audiences)
        val backOff = OrphanedPropertyGuard().inspect(jwtEnv, customDecoderBackOffReport)
        assertThat(backOff.violations).hasSize(1)
        assertThat(backOff.violations.single().rule.id).isEqualTo("BT-OAUTH2-001")
        assertThat(backOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(backOff.violations.single().unmetReasons.single()).contains("customJwtDecoder")

        // Missing spring-boot-starter-security-oauth2-resource-server
        val absent = OrphanedPropertyGuard().inspect(jwtEnv, reportWithWebSecurity())
        assertThat(absent.violations).hasSize(1)
        assertThat(absent.violations.single().rule.id).isEqualTo("BT-OAUTH2-001")
        assertThat(absent.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        // Passes cleanly when Boot 4 Servlet JWT decoder matches
        val matchedServletJwt = reportWithWebSecurity().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.JwtDecoderConfiguration#jwtDecoderByJwkKeySetUri",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jwtEnv, matchedServletJwt).hasViolations).isFalse()

        // Passes cleanly when Boot 4 Reactive JWT decoder matches
        val matchedReactiveJwt = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.reactive.ReactiveJwtDecoderConfiguration#reactiveJwtDecoderByJwkKeySetUri",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jwtEnv, matchedReactiveJwt).hasViolations).isFalse()

        // Passes cleanly when Boot 4 Opaque Token introspector matches
        val matchedOpaque = reportWithWebSecurity().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.OpaqueTokenIntrospectionConfiguration#opaqueTokenIntrospector",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(opaqueEnv, matchedOpaque).hasViolations).isFalse()

        // Compatible with Boot 3 nested OAuth2ResourceServerJwtConfiguration$JwtDecoderConfiguration
        val matchedBoot3Jwt = reportWithWebSecurity().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerJwtConfiguration\$JwtDecoderConfiguration#jwtDecoderByJwkKeySetUri",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jwtEnv, matchedBoot3Jwt).hasViolations).isFalse()
    }

    @Test
    fun `BT-OAUTH2-002 catches orphaned OAuth2 Client properties across Boot 4 Servlet, Reactive, and Boot 3 with zero false positives`() {
        val clientEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.security.oauth2.client.registration.okta.client-id" to "my-client",
                        "spring.security.oauth2.client.provider.okta.issuer-uri" to "https://okta.example.com",
                    ),
                ),
            )
        }

        fun reportWithWebSecurity(): ConditionEvaluationReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }

        // Zero-false-positive when spring.security.oauth2.client.* is not configured
        val customRepoBackOffReport = reportWithWebSecurity().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientConfigurations\$ClientRegistrationRepositoryConfiguration#clientRegistrationRepository",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customClientRegistrationRepository"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), customRepoBackOffReport).hasViolations).isFalse()

        // Boot 4 method back-off (custom ClientRegistrationRepository bean)
        val backOff = OrphanedPropertyGuard().inspect(clientEnv, customRepoBackOffReport)
        assertThat(backOff.violations).hasSize(1)
        assertThat(backOff.violations.single().rule.id).isEqualTo("BT-OAUTH2-002")
        assertThat(backOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(backOff.violations.single().unmetReasons.single()).contains("customClientRegistrationRepository")

        // Enclosing class back-off (provider.* set without registration.*)
        val providerOnlyEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.security.oauth2.client.provider.keycloak.issuer-uri" to "https://kc.example.com"),
                ),
            )
        }
        val providerOnlyReport = reportWithWebSecurity().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientConfigurations\$ClientRegistrationRepositoryConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("ClientsConfiguredCondition did not find registered clients"),
            )
        }
        val providerBackOff = OrphanedPropertyGuard().inspect(providerOnlyEnv, providerOnlyReport)
        assertThat(providerBackOff.violations).hasSize(1)
        assertThat(providerBackOff.violations.single().rule.id).isEqualTo("BT-OAUTH2-002")
        assertThat(providerBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        // Missing Boot 4 starter
        val absent = OrphanedPropertyGuard().inspect(clientEnv, reportWithWebSecurity())
        assertThat(absent.violations).hasSize(1)
        assertThat(absent.violations.single().rule.id).isEqualTo("BT-OAUTH2-002")
        assertThat(absent.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        // Passes cleanly when Boot 4 Servlet ClientRegistrationRepositoryConfiguration matches
        val matchedServlet = reportWithWebSecurity().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientConfigurations\$ClientRegistrationRepositoryConfiguration#clientRegistrationRepository",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(clientEnv, matchedServlet).hasViolations).isFalse()

        // Passes cleanly when Boot 4 Reactive ReactiveClientRegistrationRepositoryConfiguration matches
        val matchedReactive = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.security.oauth2.client.autoconfigure.reactive.ReactiveOAuth2ClientConfigurations\$ReactiveClientRegistrationRepositoryConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(clientEnv, matchedReactive).hasViolations).isFalse()
    }

    @Test
    fun `BT-SSL-001 catches orphaned spring ssl bundle and server ssl bundle config with zero false positives`() {
        val springBundleEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.ssl.bundle.pem.payments-mtls.keystore.certificate" to "classpath:certs/client.crt",
                        "spring.ssl.bundle.pem.payments-mtls.truststore.certificate" to "classpath:certs/ca.crt",
                    ),
                ),
            )
        }
        val serverBundleEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("server.ssl.bundle" to "web-tls"),
                ),
            )
        }

        val customRegistryBackOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration#sslBundleRegistry",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customSslBundles"),
            )
        }

        // Zero-false-positive when no SSL bundle properties are configured
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), customRegistryBackOffReport).hasViolations).isFalse()

        // Custom @Bean SslBundles / SslBundleRegistry causes SslAutoConfiguration#sslBundleRegistry to back off
        val springBackOff = OrphanedPropertyGuard().inspect(springBundleEnv, customRegistryBackOffReport)
        assertThat(springBackOff.violations).hasSize(1)
        assertThat(springBackOff.violations.single().rule.id).isEqualTo("BT-SSL-001")
        assertThat(springBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        assertThat(springBackOff.violations.single().unmetReasons.single()).contains("customSslBundles")

        val serverBackOff = OrphanedPropertyGuard().inspect(serverBundleEnv, customRegistryBackOffReport)
        assertThat(serverBackOff.violations).hasSize(1)
        assertThat(serverBackOff.violations.single().rule.id).isEqualTo("BT-SSL-001")
        assertThat(serverBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        // Explicit exclusion of SslAutoConfiguration
        val excludedReport = newReport().apply {
            recordExclusions(listOf("org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration"))
        }
        val excluded = OrphanedPropertyGuard().inspect(springBundleEnv, excludedReport)
        assertThat(excluded.violations).hasSize(1)
        assertThat(excluded.violations.single().rule.id).isEqualTo("BT-SSL-001")
        assertThat(excluded.violations.single().consumerStatus).isEqualTo(ConsumerStatus.EXCLUDED)

        // Missing from report
        val absent = OrphanedPropertyGuard().inspect(springBundleEnv, newReport())
        assertThat(absent.violations).hasSize(1)
        assertThat(absent.violations.single().rule.id).isEqualTo("BT-SSL-001")
        assertThat(absent.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        // Passes cleanly when SslAutoConfiguration#sslBundleRegistry matched
        val matchedReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration#sslBundleRegistry",
                DummyCondition(),
                ConditionOutcome.match("@ConditionalOnMissingBean did not find any beans"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(springBundleEnv, matchedReport).hasViolations).isFalse()
        assertThat(OrphanedPropertyGuard().inspect(serverBundleEnv, matchedReport).hasViolations).isFalse()
    }

    @Test
    fun `BT-OBS-003 and BT-OBS-004 catch orphaned OTLP tracing and logging config across Boot 4_1+ and legacy keys with zero false positives`() {
        val tracingBoot41Env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("management.opentelemetry.tracing.export.otlp.endpoint" to "http://otel:4318/v1/traces"),
                ),
            )
        }
        val tracingLegacyEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("management.otlp.tracing.endpoint" to "http://otel:4318/v1/traces"),
                ),
            )
        }
        val loggingBoot41Env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("management.opentelemetry.logging.export.otlp.endpoint" to "http://otel:4318/v1/logs"),
                ),
            )
        }
        val loggingLegacyEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("management.otlp.logging.endpoint" to "http://otel:4318/v1/logs"),
                ),
            )
        }

        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpTracingConfigurations\$Exporters",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnBean did not find OtlpTracingConnectionDetails"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.opentelemetry.autoconfigure.logging.otlp.OtlpLoggingConfigurations\$Exporters",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnBean did not find OtlpLoggingConnectionDetails"),
            )
        }

        // Zero-false-positive when nothing configured
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), backedOffReport).hasViolations).isFalse()

        // Tracing back-off on both Boot 4.1+ and legacy Boot 3/4.0 keys
        for (env in listOf(tracingBoot41Env, tracingLegacyEnv)) {
            val result = OrphanedPropertyGuard().inspect(env, backedOffReport)
            assertThat(result.violations).hasSize(1)
            assertThat(result.violations.single().rule.id).isEqualTo("BT-OBS-003")
            assertThat(result.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        }

        // Logging back-off on both Boot 4.1+ and legacy Boot 3/4.0 keys
        for (env in listOf(loggingBoot41Env, loggingLegacyEnv)) {
            val result = OrphanedPropertyGuard().inspect(env, backedOffReport)
            assertThat(result.violations).hasSize(1)
            assertThat(result.violations.single().rule.id).isEqualTo("BT-OBS-004")
            assertThat(result.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        }

        // Zero-false-positive when explicitly disabled via any Spring Boot toggle
        val disabledTracingEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "management.opentelemetry.tracing.export.otlp.endpoint" to "http://otel:4318/v1/traces",
                        "management.tracing.export.otlp.enabled" to "false",
                    ),
                ),
            )
        }
        val disabledLoggingEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "management.opentelemetry.logging.export.otlp.endpoint" to "http://otel:4318/v1/logs",
                        "management.logging.export.otlp.enabled" to "false",
                    ),
                ),
            )
        }
        val disabledOtelGlobalEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "management.opentelemetry.tracing.export.otlp.endpoint" to "http://otel:4318/v1/traces",
                        "management.opentelemetry.logging.export.otlp.endpoint" to "http://otel:4318/v1/logs",
                        "management.opentelemetry.enabled" to "false",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(disabledTracingEnv, backedOffReport).hasViolations).isFalse()
        assertThat(OrphanedPropertyGuard().inspect(disabledLoggingEnv, backedOffReport).hasViolations).isFalse()
        assertThat(OrphanedPropertyGuard().inspect(disabledOtelGlobalEnv, backedOffReport).hasViolations).isFalse()

        // Passes cleanly when Boot 4 exporters match
        val matchedReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpTracingConfigurations\$Exporters#otlpHttpSpanExporter",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.opentelemetry.autoconfigure.logging.otlp.OtlpLoggingConfigurations\$Exporters#otlpGrpcLogRecordExporter",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(tracingBoot41Env, matchedReport).hasViolations).isFalse()
        assertThat(OrphanedPropertyGuard().inspect(loggingBoot41Env, matchedReport).hasViolations).isFalse()
    }

    @Test
    fun `BT-HTTP-001, BT-HTTP-002, and BT-HTTP-003 catch orphaned HTTP client settings, imperative factory, and reactive connector config with zero false positives`() {
        val clientsEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.http.clients.connect-timeout" to "2s",
                        "spring.http.clients.read-timeout" to "5s",
                        "spring.http.clients.ssl.bundle" to "partner-mtls",
                    ),
                ),
            )
        }
        val imperativeEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.http.clients.imperative.factory" to "jdk"),
                ),
            )
        }
        val reactiveEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.http.clients.reactive.connector" to "reactor"),
                ),
            )
        }

        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration#httpClientSettings",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customHttpClientSettings"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration#clientHttpRequestFactoryBuilder",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customRequestFactoryBuilder"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.http.client.autoconfigure.reactive.ReactiveHttpClientAutoConfiguration#clientHttpConnectorBuilder",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customConnectorBuilder"),
            )
        }

        // Zero-false-positive when no HTTP client properties are configured
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), backedOffReport).hasViolations).isFalse()

        // BT-HTTP-001 catches backed-off HttpClientSettings and absent Boot 4 starter
        val settingsBackOff = OrphanedPropertyGuard().inspect(clientsEnv, backedOffReport)
        assertThat(settingsBackOff.violations.map { it.rule.id }).containsExactly("BT-HTTP-001")
        assertThat(settingsBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val settingsAbsent = OrphanedPropertyGuard().inspect(clientsEnv, newReport())
        assertThat(settingsAbsent.violations.map { it.rule.id }).containsExactly("BT-HTTP-001")
        assertThat(settingsAbsent.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        // BT-HTTP-002 catches imperative factory back-off even when HttpClientSettings matched
        val settingsOnlyMatchedReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration#httpClientSettings",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("NotReactiveWebApplicationCondition found reactive web application"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.http.client.autoconfigure.reactive.ReactiveHttpClientAutoConfiguration#clientHttpConnectorBuilder",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customConnectorBuilder"),
            )
        }
        val impBackOff = OrphanedPropertyGuard().inspect(imperativeEnv, settingsOnlyMatchedReport)
        assertThat(impBackOff.violations.map { it.rule.id }).containsExactly("BT-HTTP-002")
        assertThat(impBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        // BT-HTTP-003 catches reactive connector back-off even when HttpClientSettings matched
        val reactBackOff = OrphanedPropertyGuard().inspect(reactiveEnv, settingsOnlyMatchedReport)
        assertThat(reactBackOff.violations.map { it.rule.id }).containsExactly("BT-HTTP-003")
        assertThat(reactBackOff.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        // Passes cleanly when all three consumers match
        val allMatchedReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration#httpClientSettings",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration#clientHttpRequestFactoryBuilder",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.http.client.autoconfigure.reactive.ReactiveHttpClientAutoConfiguration#clientHttpConnectorBuilder",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(clientsEnv, allMatchedReport).hasViolations).isFalse()
        assertThat(OrphanedPropertyGuard().inspect(imperativeEnv, allMatchedReport).hasViolations).isFalse()
        assertThat(OrphanedPropertyGuard().inspect(reactiveEnv, allMatchedReport).hasViolations).isFalse()
    }

    @Test
    fun `BT-R4J-001 through BT-R4J-005 catch orphaned Resilience4j circuitbreaker, retry, ratelimiter, bulkhead, and timelimiter config with zero false positives`() {
        val allR4jEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "resilience4j.circuitbreaker.instances.payments.failure-rate-threshold" to "25",
                        "resilience4j.retry.instances.payments.max-attempts" to "5",
                        "resilience4j.ratelimiter.instances.payments.limit-for-period" to "10",
                        "resilience4j.bulkhead.instances.payments.max-concurrent-calls" to "5",
                        "resilience4j.thread-pool-bulkhead.instances.payments.max-thread-pool-size" to "4",
                        "resilience4j.timelimiter.instances.payments.timeout-duration" to "500ms",
                    ),
                ),
            )
        }

        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration#circuitBreakerRegistry",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customCircuitBreakerRegistry"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.retry.autoconfigure.RetryAutoConfiguration#retryRegistry",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customRetryRegistry"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.ratelimiter.autoconfigure.RateLimiterAutoConfiguration#rateLimiterRegistry",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customRateLimiterRegistry"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.bulkhead.autoconfigure.BulkheadAutoConfiguration#bulkheadRegistry",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customBulkheadRegistry"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.bulkhead.autoconfigure.BulkheadAutoConfiguration#threadPoolBulkheadRegistry",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customThreadPoolBulkheadRegistry"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.timelimiter.autoconfigure.TimeLimiterAutoConfiguration#timeLimiterRegistry",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found bean customTimeLimiterRegistry"),
            )
        }

        // Zero-false-positive when no resilience4j.* properties are configured
        assertThat(OrphanedPropertyGuard().inspect(StandardEnvironment(), backedOffReport).hasViolations).isFalse()

        // All 5 rules fire independently on back-off
        val backedOff = OrphanedPropertyGuard().inspect(allR4jEnv, backedOffReport)
        assertThat(backedOff.violations.map { it.rule.id }).containsExactlyInAnyOrder(
            "BT-R4J-001",
            "BT-R4J-002",
            "BT-R4J-003",
            "BT-R4J-004",
            "BT-R4J-005",
            "BT-R4J-006",
        )
        assertThat(backedOff.violations).allSatisfy { v ->
            assertThat(v.consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)
        }

        // Missing resilience4j-spring-boot4
        val absent = OrphanedPropertyGuard().inspect(allR4jEnv, newReport())
        assertThat(absent.violations.map { it.rule.id }).containsExactlyInAnyOrder(
            "BT-R4J-001",
            "BT-R4J-002",
            "BT-R4J-003",
            "BT-R4J-004",
            "BT-R4J-005",
            "BT-R4J-006",
        )
        assertThat(absent.violations).allSatisfy { v ->
            assertThat(v.consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)
        }

        // Passes cleanly when all 5 Boot 4 registries match
        val matchedBoot4Report = newReport().apply {
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration#circuitBreakerRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.retry.autoconfigure.RetryAutoConfiguration#retryRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.ratelimiter.autoconfigure.RateLimiterAutoConfiguration#rateLimiterRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.bulkhead.autoconfigure.BulkheadAutoConfiguration#bulkheadRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.bulkhead.autoconfigure.BulkheadAutoConfiguration#threadPoolBulkheadRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot.timelimiter.autoconfigure.TimeLimiterAutoConfiguration#timeLimiterRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(allR4jEnv, matchedBoot4Report).hasViolations).isFalse()

        // Also compatible with Boot 3 ConfigurationOnMissingBean consumers
        val matchedBoot3Report = newReport().apply {
            recordConditionEvaluation(
                "io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerConfigurationOnMissingBean#circuitBreakerRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot3.retry.autoconfigure.RetryConfigurationOnMissingBean#retryRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot3.ratelimiter.autoconfigure.RateLimiterConfigurationOnMissingBean#rateLimiterRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot3.bulkhead.autoconfigure.BulkheadConfigurationOnMissingBean#bulkheadRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot3.bulkhead.autoconfigure.BulkheadConfigurationOnMissingBean#threadPoolBulkheadRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "io.github.resilience4j.springboot3.timelimiter.autoconfigure.TimeLimiterConfigurationOnMissingBean#timeLimiterRegistry",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(allR4jEnv, matchedBoot3Report).hasViolations).isFalse()
    }

    @Test
    fun `BT-JPA-001 detects missing or backed-off JpaBaseConfiguration entityManagerFactory with zero false positives`() {
        // Zero false positives when spring.jpa.* is not configured
        val cleanEnv = StandardEnvironment()
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jpa.autoconfigure.JpaBaseConfiguration#entityManagerFactory",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found custom EntityManagerFactory"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(cleanEnv, backedOffReport).hasViolations).isFalse()

        val jpaEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.jpa.hibernate.ddl-auto" to "validate",
                        "spring.jpa.properties.hibernate.jdbc.batch_size" to "50",
                    ),
                ),
            )
        }

        // Absent from report (missing Boot 4 spring-boot-starter-data-jpa)
        val absentResult = OrphanedPropertyGuard().inspect(jpaEnv, newReport())
        assertThat(absentResult.violations.map { it.rule.id }).containsExactly("BT-JPA-001")
        assertThat(absentResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        // Backed off due to custom EntityManagerFactory
        val backedOffResult = OrphanedPropertyGuard().inspect(jpaEnv, backedOffReport)
        assertThat(backedOffResult.violations.map { it.rule.id }).containsExactly("BT-JPA-001")
        assertThat(backedOffResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        // Matched cleanly (Boot 4 & Boot 3 package)
        val matchedBoot4Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jpa.autoconfigure.JpaBaseConfiguration#entityManagerFactory",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jpaEnv, matchedBoot4Report).hasViolations).isFalse()

        val matchedBoot3Report = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.autoconfigure.orm.jpa.JpaBaseConfiguration#entityManagerFactory",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jpaEnv, matchedBoot3Report).hasViolations).isFalse()
    }

    @Test
    fun `BT-REDIS-001 detects missing or backed-off Lettuce and Jedis connection factory with zero false positives`() {
        val cleanEnv = StandardEnvironment()
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.data.redis.autoconfigure.LettuceConnectionConfiguration#redisConnectionFactory",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found custom RedisConnectionFactory"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(cleanEnv, backedOffReport).hasViolations).isFalse()

        val redisEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.data.redis.timeout" to "2s",
                        "spring.data.redis.ssl.enabled" to "true",
                    ),
                ),
            )
        }

        val absentResult = OrphanedPropertyGuard().inspect(redisEnv, newReport())
        assertThat(absentResult.violations.map { it.rule.id }).containsExactly("BT-REDIS-001")
        assertThat(absentResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        val backedOffResult = OrphanedPropertyGuard().inspect(redisEnv, backedOffReport)
        assertThat(backedOffResult.violations.map { it.rule.id }).containsExactly("BT-REDIS-001")
        assertThat(backedOffResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val matchedLettuceVt = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.data.redis.autoconfigure.LettuceConnectionConfiguration#redisConnectionFactoryVirtualThreads",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(redisEnv, matchedLettuceVt).hasViolations).isFalse()

        val matchedJedis = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.data.redis.autoconfigure.JedisConnectionConfiguration#redisConnectionFactory",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(redisEnv, matchedJedis).hasViolations).isFalse()
    }

    @Test
    fun `BT-MONGO-001 detects missing or backed-off MongoClient auto-configuration with zero false positives`() {
        val cleanEnv = StandardEnvironment()
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration#mongo",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found custom MongoClient"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(cleanEnv, backedOffReport).hasViolations).isFalse()

        val mongoEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.mongodb.uri" to "mongodb://mongo.internal:27017/orders"),
                ),
            )
        }

        val absentResult = OrphanedPropertyGuard().inspect(mongoEnv, newReport())
        assertThat(absentResult.violations.map { it.rule.id }).containsExactly("BT-MONGO-001")
        assertThat(absentResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        val backedOffResult = OrphanedPropertyGuard().inspect(mongoEnv, backedOffReport)
        assertThat(backedOffResult.violations.map { it.rule.id }).containsExactly("BT-MONGO-001")
        assertThat(backedOffResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val matchedSync = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration#mongo",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(mongoEnv, matchedSync).hasViolations).isFalse()

        val matchedReactive = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.mongodb.autoconfigure.MongoReactiveAutoConfiguration#reactiveStreamsMongoClient",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(mongoEnv, matchedReactive).hasViolations).isFalse()
    }

    @Test
    fun `BT-SESSION-001 detects missing or backed-off Spring Session store auto-configuration with zero false positives`() {
        val cleanEnv = StandardEnvironment()
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.session.jdbc.autoconfigure.JdbcSessionAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found custom SessionRepository"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(cleanEnv, backedOffReport).hasViolations).isFalse()

        val sessionEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.session.data.redis.namespace" to "orders:session",
                        "spring.session.timeout" to "15m",
                    ),
                ),
            )
        }

        val absentResult = OrphanedPropertyGuard().inspect(sessionEnv, newReport())
        assertThat(absentResult.violations.map { it.rule.id }).containsExactly("BT-SESSION-001")
        assertThat(absentResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        val backedOffResult = OrphanedPropertyGuard().inspect(sessionEnv, backedOffReport)
        assertThat(backedOffResult.violations.map { it.rule.id }).containsExactly("BT-SESSION-001")
        assertThat(backedOffResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val disabledEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.session.store-type" to "none",
                        "spring.session.timeout" to "15m",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(disabledEnv, newReport()).hasViolations).isFalse()

        val matchedJdbc = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.session.jdbc.autoconfigure.JdbcSessionAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(sessionEnv, matchedJdbc).hasViolations).isFalse()

        val matchedRedis = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.session.data.redis.autoconfigure.SessionDataRedisAutoConfiguration\$ServletRedisSessionConfiguration\$DefaultRedisSessionConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(sessionEnv, matchedRedis).hasViolations).isFalse()
    }

    @Test
    fun `BT-QUARTZ-001 and BT-QUARTZ-002 detect missing or backed-off Quartz scheduler and JDBC store with zero false positives`() {
        val cleanEnv = StandardEnvironment()
        val backedOffSchedulerReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration#quartzScheduler",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found custom SchedulerFactoryBean"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(cleanEnv, backedOffSchedulerReport).hasViolations).isFalse()

        val memoryEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.quartz.scheduler-name" to "billingScheduler",
                        "spring.quartz.job-store-type" to "memory",
                    ),
                ),
            )
        }

        // Memory job-store disables BT-QUARTZ-002; only BT-QUARTZ-001 fires when quartzScheduler is absent/backed-off
        val absentMemoryResult = OrphanedPropertyGuard().inspect(memoryEnv, newReport())
        assertThat(absentMemoryResult.violations.map { it.rule.id }).containsExactly("BT-QUARTZ-001")
        assertThat(absentMemoryResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        val matchedSchedulerReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration#quartzScheduler",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(memoryEnv, matchedSchedulerReport).hasViolations).isFalse()

        // JDBC job-store with JdbcStoreTypeConfiguration backed off -> BT-QUARTZ-002 fires even when quartzScheduler matched
        val jdbcEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.quartz.job-store-type" to "jdbc"),
                ),
            )
        }
        val jdbcBackedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration#quartzScheduler",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration\$JdbcStoreTypeConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnSingleCandidate did not find primary DataSource"),
            )
        }
        val jdbcResult = OrphanedPropertyGuard().inspect(jdbcEnv, jdbcBackedOffReport)
        assertThat(jdbcResult.violations.map { it.rule.id }).containsExactly("BT-QUARTZ-002")
        assertThat(jdbcResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val matchedJdbcReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration#quartzScheduler",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration\$JdbcStoreTypeConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jdbcEnv, matchedJdbcReport).hasViolations).isFalse()
    }

    @Test
    fun `BT-MAIL-001 detects missing or backed-off JavaMailSender auto-configuration with zero false positives`() {
        val cleanEnv = StandardEnvironment()
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.mail.autoconfigure.MailSenderPropertiesConfiguration#mailSender",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found custom JavaMailSender"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(cleanEnv, backedOffReport).hasViolations).isFalse()

        val mailEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.mail.host" to "smtp.internal",
                        "spring.mail.port" to "587",
                    ),
                ),
            )
        }

        val absentResult = OrphanedPropertyGuard().inspect(mailEnv, newReport())
        assertThat(absentResult.violations.map { it.rule.id }).containsExactly("BT-MAIL-001")
        assertThat(absentResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        val backedOffResult = OrphanedPropertyGuard().inspect(mailEnv, backedOffReport)
        assertThat(backedOffResult.violations.map { it.rule.id }).containsExactly("BT-MAIL-001")
        assertThat(backedOffResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val matchedProps = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.mail.autoconfigure.MailSenderPropertiesConfiguration#mailSender",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(mailEnv, matchedProps).hasViolations).isFalse()

        val matchedJndi = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.mail.autoconfigure.MailSenderJndiConfiguration#mailSender",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(mailEnv, matchedJndi).hasViolations).isFalse()
    }

    @Test
    fun `BT-GRAPHQL-001 detects missing or backed-off GraphQlSource auto-configuration with zero false positives`() {
        val cleanEnv = StandardEnvironment()
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration#graphQlSource",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnGraphQlSchema did not find schema files"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(cleanEnv, backedOffReport).hasViolations).isFalse()

        val graphqlEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.graphql.http.path" to "/api/graphql"),
                ),
            )
        }

        val absentResult = OrphanedPropertyGuard().inspect(graphqlEnv, newReport())
        assertThat(absentResult.violations.map { it.rule.id }).containsExactly("BT-GRAPHQL-001")
        assertThat(absentResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        val backedOffResult = OrphanedPropertyGuard().inspect(graphqlEnv, backedOffReport)
        assertThat(backedOffResult.violations.map { it.rule.id }).containsExactly("BT-GRAPHQL-001")
        assertThat(backedOffResult.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val matchedReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration#graphQlSource",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(graphqlEnv, matchedReport).hasViolations).isFalse()
    }

    @Test
    fun `BT-BATCH-001 and BT-BATCH-002 detect missing starter, EnableBatchProcessing back-off, and missing batch-jdbc with zero false positives`() {
        val cleanEnv = StandardEnvironment()
        val backedOffReport = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.batch.autoconfigure.BatchAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnMissingBean found @EnableBatchProcessing"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(cleanEnv, backedOffReport).hasViolations).isFalse()

        val batchEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.batch.job.name" to "dailySettlement"),
                ),
            )
        }
        val absentBatch = OrphanedPropertyGuard().inspect(batchEnv, newReport())
        assertThat(absentBatch.violations.map { it.rule.id }).containsExactly("BT-BATCH-001")
        assertThat(absentBatch.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        val backedOffBatch = OrphanedPropertyGuard().inspect(batchEnv, backedOffReport)
        assertThat(backedOffBatch.violations.map { it.rule.id }).containsExactly("BT-BATCH-001")
        assertThat(backedOffBatch.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val matchedDefaultBatch = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.batch.autoconfigure.BatchAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(batchEnv, matchedDefaultBatch).hasViolations).isFalse()

        // spring.batch.jdbc.* configured while only BatchAutoConfiguration (ResourcelessJobRepository) matched -> BT-BATCH-002!
        val jdbcBatchEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf("spring.batch.jdbc.initialize-schema" to "always"),
                ),
            )
        }
        val missingJdbcStarter = OrphanedPropertyGuard().inspect(jdbcBatchEnv, matchedDefaultBatch)
        assertThat(missingJdbcStarter.violations.map { it.rule.id }).containsExactly("BT-BATCH-002")
        assertThat(missingJdbcStarter.violations.single().consumerStatus).isEqualTo(ConsumerStatus.ABSENT_FROM_REPORT)

        val matchedJdbcBatch = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.batch.jdbc.autoconfigure.BatchJdbcAutoConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jdbcBatchEnv, matchedJdbcBatch).hasViolations).isFalse()
    }

    @Test
    fun `BT-JMS-001, BT-JMS-002, BT-AMQP-002, and BT-AMQP-003 detect missing or backed-off JMS and AMQP 1_0 consumers with zero false positives`() {
        val cleanEnv = StandardEnvironment()
        assertThat(OrphanedPropertyGuard().inspect(cleanEnv, newReport()).hasViolations).isFalse()

        val jmsEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.jms.listener.min-concurrency" to "3",
                        "spring.jms.template.receive-timeout" to "2s",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jmsEnv, newReport()).violations.map { it.rule.id })
            .containsExactlyInAnyOrder("BT-JMS-001", "BT-JMS-002")

        val matchedJms = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jms.autoconfigure.JmsAnnotationDrivenConfiguration#jmsListenerContainerFactory",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.jms.autoconfigure.JmsClientConfigurations\$JmsTemplateConfiguration#jmsTemplate",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(jmsEnv, matchedJms).hasViolations).isFalse()

        val amqp10Env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "applicationConfig",
                    mapOf(
                        "spring.amqp.host" to "broker.internal",
                        "spring.amqp.listener.concurrency" to "4",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(amqp10Env, newReport()).violations.map { it.rule.id })
            .containsExactlyInAnyOrder("BT-AMQP-002", "BT-AMQP-003")

        val matchedAmqp10 = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.amqp.autoconfigure.AmqpAutoConfiguration\$AmqpConnectionFactoryConfiguration#amqpConnectionFactory",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
            recordConditionEvaluation(
                "org.springframework.boot.amqp.autoconfigure.AmqpAnnotationDrivenConfiguration#amqpMessageListenerContainerFactory",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(amqp10Env, matchedAmqp10).hasViolations).isFalse()
    }
}
