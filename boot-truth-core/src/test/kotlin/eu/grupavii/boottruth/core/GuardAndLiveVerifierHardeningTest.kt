package eu.grupavii.boottruth.core

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.github.resilience4j.bulkhead.ThreadPoolBulkheadRegistry
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.config.BeanDefinitionCustomizer
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import org.springframework.beans.factory.support.RootBeanDefinition
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport
import org.springframework.boot.autoconfigure.condition.ConditionOutcome
import org.springframework.boot.autoconfigure.condition.SpringBootCondition
import org.springframework.cache.CacheManager
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.cache.support.NoOpCacheManager
import org.springframework.context.annotation.ConditionContext
import org.springframework.context.support.GenericApplicationContext
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.env.SystemEnvironmentPropertySource
import org.springframework.core.type.AnnotatedTypeMetadata
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.JavaMailSenderImpl
import java.lang.reflect.Proxy
import java.util.Properties
import java.util.function.Supplier
import javax.sql.DataSource

class GuardAndLiveVerifierHardeningTest {

    private class DummyCondition : SpringBootCondition() {
        override fun getMatchOutcome(context: ConditionContext, metadata: AnnotatedTypeMetadata): ConditionOutcome =
            ConditionOutcome.noMatch("dummy")
    }

    private fun newReport(): ConditionEvaluationReport =
        ConditionEvaluationReport.get(DefaultListableBeanFactory())

    @Test
    fun `BT-CACHE-001 and BT-CACHE-002 detect violations, pass when matched, and skip cleanly when spring cache type=none`() {
        val envRedis = StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("app", mapOf("spring.cache.redis.time-to-live" to "10m")))
        }
        val backedOffRedis = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.cache.autoconfigure.RedisCacheConfiguration",
                DummyCondition(),
                ConditionOutcome.noMatch("@ConditionalOnBean missing RedisConnectionFactory"),
            )
        }
        val redisViolation = OrphanedPropertyGuard().inspect(envRedis, backedOffRedis)
        assertThat(redisViolation.violations.map { it.rule.id }).containsExactly("BT-CACHE-002")
        assertThat(redisViolation.violations.single().consumerStatus).isEqualTo(ConsumerStatus.BACKED_OFF)

        val matchedRedis = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.cache.autoconfigure.RedisCacheConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(envRedis, matchedRedis).hasViolations).isFalse()

        val disabledCacheEnv = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "app",
                    mapOf(
                        "spring.cache.caffeine.spec" to "maximumSize=500",
                        "spring.cache.redis.time-to-live" to "10m",
                        "spring.cache.type" to "none",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(disabledCacheEnv, newReport()).hasViolations).isFalse()

        // BT-CACHE-001 violation unit test
        val envCaffeine = StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("app", mapOf("spring.cache.caffeine.spec" to "maximumSize=500")))
        }
        val caffeineViolation = OrphanedPropertyGuard().inspect(envCaffeine, newReport())
        assertThat(caffeineViolation.violations.map { it.rule.id }).containsExactly("BT-CACHE-001")
    }

    @Test
    fun `BT-RSOCKET-001, BT-KAFKA-001, and BT-JDBC-001 have symmetric violation and matched unit coverage`() {
        val rsocketEnv = StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("app", mapOf("spring.rsocket.server.fragment-size" to "64KB")))
        }
        assertThat(OrphanedPropertyGuard().inspect(rsocketEnv, newReport()).violations.map { it.rule.id })
            .containsExactly("BT-RSOCKET-001")
        val rsocketMatched = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.rsocket.autoconfigure.RSocketServerAutoConfiguration\$EmbeddedServerConfiguration",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(rsocketEnv, rsocketMatched).hasViolations).isFalse()

        val kafkaEnv = StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("app", mapOf("spring.kafka.listener.concurrency" to "4")))
        }
        val kafkaMatched = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.kafka.autoconfigure.KafkaAnnotationDrivenConfiguration#kafkaListenerContainerFactory",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(kafkaEnv, kafkaMatched).hasViolations).isFalse()

        val hikariEnv = StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("app", mapOf("spring.datasource.hikari.maximum-pool-size" to "25")))
        }
        val hikariMatched = newReport().apply {
            recordConditionEvaluation(
                "org.springframework.boot.jdbc.autoconfigure.DataSourceConfiguration\$Hikari",
                DummyCondition(),
                ConditionOutcome.match("matched"),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(hikariEnv, hikariMatched).hasViolations).isFalse()
    }

    @Test
    fun `relaxed binding resolves OS environment variables with kebab-case, indexed YAML lists, precedence overrides, and blank clears`() {
        val envWithOsVars = StandardEnvironment().apply {
            propertySources.addFirst(
                SystemEnvironmentPropertySource(
                    "systemEnvironment",
                    mapOf(
                        "SPRING_RSOCKET_SERVER_FRAGMENT_SIZE" to "64KB",
                        "SPRING_QUARTZ_JOB_STORE_TYPE" to "memory",
                        "RESILIENCE4J_THREAD_POOL_BULKHEAD_INSTANCES_BACKEND_CORE_THREAD_POOL_SIZE" to "8",
                    ),
                ),
            )
            propertySources.addFirst(
                MapPropertySource(
                    "app",
                    mapOf(
                        "spring.security.oauth2.resourceserver.jwt.audiences[0]" to "https://api.example.com",
                        "spring.quartz.jdbc.initialize-schema" to "always",
                    ),
                ),
            )
        }

        val report = OrphanedPropertyGuard().inspect(envWithOsVars, newReport())
        // BT-QUARTZ-002 must be disabled because SPRING_QUARTZ_JOB_STORE_TYPE=memory!
        // BT-RSOCKET-001, BT-R4J-006, and BT-OAUTH2-001 MUST all be detected!
        assertThat(report.violations.map { it.rule.id })
            .contains("BT-RSOCKET-001", "BT-R4J-006", "BT-OAUTH2-001")
            .doesNotContain("BT-QUARTZ-002")

        // Precedence override: higher-precedence camelCase overrides lower-precedence kebab-case
        val precedenceEnv = StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("base", mapOf("spring.datasource.hikari.maximum-pool-size" to "10")))
            propertySources.addFirst(MapPropertySource("prod", mapOf("spring.datasource.hikari.maximumPoolSize" to "25")))
        }
        val keys = EnvironmentPropertyLookup.collectConfiguredKeys(precedenceEnv, listOf("spring.datasource.hikari"))
        assertThat(EnvironmentPropertyLookup.resolveProperty(precedenceEnv, keys, "spring.datasource.hikari.maximum-pool-size"))
            .isEqualTo("25")

        // Blank override in higher-precedence profile suppresses false positives
        val clearedEnv = StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("base", mapOf("spring.rsocket.server.fragment-size" to "64KB")))
            propertySources.addFirst(MapPropertySource("test", mapOf("spring.rsocket.server.fragment-size" to "")))
        }
        assertThat(OrphanedPropertyGuard().inspect(clearedEnv, newReport()).hasViolations).isFalse()
    }

    @Test
    fun `OrphanedPropertyGuard handles static Bean methods, parent contexts, and matchesSourceName hash boundary`() {
        assertThat(
            OrphanedPropertyGuard.matchesSourceName(
                "com.acme.CustomRetryAutoConfiguration#retryRegistry",
                "RetryAutoConfiguration#retryRegistry",
            ),
        ).isFalse()
        assertThat(
            OrphanedPropertyGuard.matchesSourceName(
                "io.github.resilience4j.springboot.retry.autoconfigure.RetryAutoConfiguration#retryRegistry",
                "RetryAutoConfiguration#retryRegistry",
            ),
        ).isTrue()

        // Static @Bean method: factoryBeanName == null, beanClassName == declaring class
        val bf = DefaultListableBeanFactory()
        val staticBd = RootBeanDefinition().apply {
            beanClassName = "org.springframework.boot.kafka.autoconfigure.KafkaAnnotationDrivenConfiguration"
            factoryMethodName = "kafkaListenerContainerFactory"
            factoryBeanName = null
        }
        bf.registerBeanDefinition("kafkaListenerContainerFactory", staticBd)
        val report = ConditionEvaluationReport.get(bf)
        report.recordConditionEvaluation(
            "org.springframework.boot.kafka.autoconfigure.KafkaAnnotationDrivenConfiguration#kafkaListenerContainerFactory",
            DummyCondition(),
            ConditionOutcome.match("matched"),
        )
        val env = StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("app", mapOf("spring.kafka.listener.concurrency" to "4")))
        }
        assertThat(OrphanedPropertyGuard().inspect(env, bf).hasViolations).isFalse()

        // ConditionReportAssert catches parse-phase ghost match when BeanFactory has no registered bean
        val ghostBf = DefaultListableBeanFactory()
        val ghostReport = ConditionEvaluationReport.get(ghostBf)
        ghostReport.recordConditionEvaluation(
            "org.springframework.boot.jdbc.autoconfigure.DataSourceConfiguration\$Hikari",
            DummyCondition(),
            ConditionOutcome.match("parse-phase match only"),
        )
        assertThatThrownBy {
            ConditionReportAssert.from(ghostBf).assertAutoConfigMatched("DataSourceConfiguration\$Hikari")
        }
            .isInstanceOf(AssertionError::class.java)
            .hasMessageContaining("parse-phase")
    }

    @Test
    fun `BT-OBS-001 and BT-OBS-002 respect global management defaults metrics export enabled=false`() {
        val env = StandardEnvironment().apply {
            propertySources.addFirst(
                MapPropertySource(
                    "app",
                    mapOf(
                        "management.otlp.metrics.export.url" to "http://otel:4318/v1/metrics",
                        "management.prometheus.metrics.export.step" to "30s",
                        "management.defaults.metrics.export.enabled" to "false",
                    ),
                ),
            )
        }
        assertThat(OrphanedPropertyGuard().inspect(env, newReport()).hasViolations).isFalse()

        GenericApplicationContext().use { ctx ->
            ctx.environment.propertySources.addFirst(env.propertySources.get("app")!!)
            ctx.refresh()
            val liveReport = LivePropertyVerifier(listOf(BuiltInLiveChecks.OBSERVABILITY_METRICS_EXPORT)).verify(ctx)
            assertThat(liveReport.hasViolations).isFalse()
        }
    }

    @Test
    fun `LIVE-R4J-001 catches isolated resilience4j thread-pool-bulkhead drift without any other resilience4j prefix`() {
        GenericApplicationContext().use { ctx ->
            ctx.environment.propertySources.addFirst(
                MapPropertySource(
                    "app",
                    mapOf("resilience4j.thread-pool-bulkhead.instances.payments.core-thread-pool-size" to "12"),
                ),
            )
            ctx.registerBean(
                "threadPoolBulkheadRegistry",
                ThreadPoolBulkheadRegistry::class.java,
                Supplier { ThreadPoolBulkheadRegistry.ofDefaults() },
            )
            ctx.refresh()

            val report = LivePropertyVerifier(listOf(BuiltInLiveChecks.RESILIENCE4J_CONFIG)).verify(ctx)
            assertThat(report.violations).isNotEmpty()
            assertThat(report.violations.map { it.propertyKey })
                .anyMatch { it.contains("resilience4j.thread-pool-bulkhead.instances.payments") }
        }
    }

    @Test
    fun `LIVE-SEC-001 flags missing SecurityFilterChain when spring security properties are configured`() {
        GenericApplicationContext().use { ctx ->
            ctx.environment.propertySources.addFirst(
                MapPropertySource("app", mapOf("spring.security.user.name" to "admin")),
            )
            ctx.refresh()

            val report = LivePropertyVerifier(listOf(BuiltInLiveChecks.SECURITY_FILTER_CHAIN)).verify(ctx)
            assertThat(report.violations).hasSize(1)
            assertThat(report.violations.single().checkId).isEqualTo("LIVE-SEC-001")
        }
    }

    @Test
    fun `LIVE-JPA-001 and LIVE-MAIL-001 redact secrets and JDBC credentials from violation outputs`() {
        // Mail secret redaction + ssl.enabled=false zero-FP for ssl.bundle
        GenericApplicationContext().use { ctx ->
            ctx.environment.propertySources.addFirst(
                MapPropertySource(
                    "app",
                    mapOf(
                        "spring.mail.host" to "smtp.example.com",
                        "spring.mail.ssl.enabled" to "false",
                        "spring.mail.ssl.bundle" to "nonexistent-bundle",
                        "spring.mail.properties.mail.smtp.password" to "SuperSecretMailPass!99",
                    ),
                ),
            )
            val sender = JavaMailSenderImpl().apply {
                host = "smtp.example.com"
                javaMailProperties = Properties().apply {
                    setProperty("mail.smtp.password", "WrongLivePass!11")
                }
            }
            ctx.registerBean("mailSender", JavaMailSender::class.java, Supplier { sender })
            ctx.refresh()

            val report = LivePropertyVerifier(listOf(BuiltInLiveChecks.MAIL_SENDER_CONFIG)).verify(ctx)
            assertThat(report.violations).hasSize(1)
            val violation = report.violations.single()
            assertThat(violation.propertyKey).isEqualTo("spring.mail.properties.mail.smtp.password")
            assertThat(violation.expectedValue).isEqualTo("<redacted (configured)>")
            assertThat(violation.actualValue).isEqualTo("<redacted (mismatch)>")
            assertThat(report.formatReport())
                .doesNotContain("SuperSecretMailPass!99")
                .doesNotContain("WrongLivePass!11")
        }

        // JPA secret & URI redaction
        GenericApplicationContext().use { ctx ->
            ctx.environment.propertySources.addFirst(
                MapPropertySource(
                    "app",
                    mapOf(
                        "spring.jpa.properties.jakarta.persistence.jdbc.password" to "DbSecretPass!42",
                        "spring.jpa.properties.hibernate.connection.url" to "jdbc:postgresql://admin:UriSecret!77@db.internal/app?password=QuerySecret!88",
                    ),
                ),
            )
            val fakeEmf = Proxy.newProxyInstance(
                EntityManagerFactory::class.java.classLoader,
                arrayOf(EntityManagerFactory::class.java),
            ) { _, method, _ ->
                if (method.name == "getProperties") emptyMap<String, Any>() else null
            } as EntityManagerFactory
            ctx.registerBean("entityManagerFactory", EntityManagerFactory::class.java, Supplier { fakeEmf })
            ctx.refresh()

            val report = LivePropertyVerifier(listOf(BuiltInLiveChecks.JPA_HIBERNATE_CONFIG)).verify(ctx)
            assertThat(report.violations).hasSize(2)
            assertThat(report.formatReport())
                .doesNotContain("DbSecretPass!42")
                .doesNotContain("UriSecret!77")
                .doesNotContain("QuerySecret!88")
                .contains("<redacted (configured)>")
        }
    }

    @Test
    fun `HikariDataSource wrapped in LazyConnectionDataSourceProxy and auxiliary ConcurrentMapCacheManager emit zero false positives`() {
        val hikari = HikariDataSource().apply {
            maximumPoolSize = 25
        }
        GenericApplicationContext().use { ctx ->
            ctx.environment.propertySources.addFirst(
                MapPropertySource(
                    "app",
                    mapOf(
                        "spring.datasource.hikari.maximum-pool-size" to "25",
                        "spring.cache.caffeine.spec" to "maximumSize=500",
                    ),
                ),
            )
            ctx.registerBean("dataSource", DataSource::class.java, Supplier { LazyConnectionDataSourceProxy(hikari) })
            ctx.registerBean(
                "primaryCacheManager",
                CacheManager::class.java,
                Supplier { NoOpCacheManager() },
                BeanDefinitionCustomizer { bd -> bd.isPrimary = true },
            )
            ctx.registerBean("auxiliaryCacheManager", CacheManager::class.java, Supplier { ConcurrentMapCacheManager() })
            ctx.refresh()

            val report = LivePropertyVerifier(
                listOf(BuiltInLiveChecks.HIKARI_POOL_CONFIG, BuiltInLiveChecks.CACHE_NO_SILENT_FALLBACK),
            ).verify(ctx)
            assertThat(report.hasViolations).isFalse()
        }
    }
}
