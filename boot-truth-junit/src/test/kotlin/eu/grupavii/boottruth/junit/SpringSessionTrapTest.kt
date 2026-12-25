package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.data.redis.listener.RedisMessageListenerContainer
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration
import org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration
import org.springframework.boot.session.autoconfigure.SessionAutoConfiguration
import org.springframework.boot.session.data.redis.autoconfigure.SessionDataRedisAutoConfiguration
import org.springframework.boot.session.jdbc.autoconfigure.JdbcSessionAutoConfiguration
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.boot.web.server.autoconfigure.ServerProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.session.MapSessionRepository
import org.springframework.session.ReactiveSessionRepository
import org.springframework.session.SessionRepository
import org.springframework.session.data.redis.ReactiveRedisSessionRepository
import org.springframework.session.data.redis.RedisIndexedSessionRepository
import org.springframework.session.data.redis.RedisSessionRepository
import org.springframework.session.jdbc.JdbcIndexedSessionRepository
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * Executable Spring Boot 4.2 proof tests (zero Docker) for Spring Session silent traps:
 * - Missing modular Boot 4 session store starter (`spring-boot-starter-session-data-redis` / `jdbc`)
 *   leaving HTTP sessions on single-node in-memory container storage
 * - Custom `@Bean MapSessionRepository` silently overriding JDBC/Redis auto-configuration & timeout
 * - Legacy Boot 3 `spring.session.redis.*` and `spring.session.store-type` keys silently ignored on Boot 4
 * - Healthy Servlet JDBC (`JdbcSessionAutoConfiguration` + H2), Servlet Redis (default & indexed),
 *   and Reactive WebFlux Redis (`SessionDataRedisAutoConfiguration`)
 */
class SpringSessionTrapTest {

    private val jdbcSessionRunner = WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DataSourceAutoConfiguration::class.java,
                JdbcTemplateAutoConfiguration::class.java,
                DataSourceTransactionManagerAutoConfiguration::class.java,
                SessionAutoConfiguration::class.java,
                JdbcSessionAutoConfiguration::class.java,
            ),
        )
        .withPropertyValues(
            "spring.datasource.url=jdbc:h2:mem:session_test;DB_CLOSE_DELAY=-1",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
        )

    private val redisServletSessionRunner = WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                DataRedisAutoConfiguration::class.java,
                SessionAutoConfiguration::class.java,
                SessionDataRedisAutoConfiguration::class.java,
            ),
        )

    private val redisReactiveSessionRunner = ReactiveWebApplicationContextRunner()
        .withBean(ServerProperties::class.java)
        .withConfiguration(
            AutoConfigurations.of(
                DataRedisAutoConfiguration::class.java,
                DataRedisReactiveAutoConfiguration::class.java,
                SessionAutoConfiguration::class.java,
                SessionDataRedisAutoConfiguration::class.java,
            ),
        )

    @Configuration(proxyBeanMethods = false)
    class CustomMapSessionRepositoryConfig {
        @Bean
        fun sessionRepository(): SessionRepository<*> = MapSessionRepository(ConcurrentHashMap())
    }

    @Configuration(proxyBeanMethods = false)
    class ZeroDockerIndexedRedisListenerConfig {
        companion object {
            @Bean
            @JvmStatic
            fun disableRedisListenerAutoStart(): BeanPostProcessor = object : BeanPostProcessor {
                override fun postProcessBeforeInitialization(bean: Any, beanName: String): Any {
                    if (bean is RedisMessageListenerContainer) {
                        bean.isAutoStartup = false
                    }
                    return bean
                }
            }
        }
    }

    @Test
    fun `emits zero false positives when spring session properties are not configured`() {
        jdbcSessionRunner.run { context ->
            assertThat(context).hasNotFailed()
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
        }

        redisServletSessionRunner.run { context ->
            assertThat(context).hasNotFailed()
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
        }
    }

    @Test
    fun `BT-SESSION-001 and LIVE-SESSION-001 catch missing modular Boot 4 session store starter`() {
        WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SessionAutoConfiguration::class.java))
            .withPropertyValues(
                "spring.session.data.redis.namespace=orders:session",
                "spring.session.timeout=15m",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-SESSION-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring-boot-starter-session-data-redis")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-SESSION-001")
                    .hasMessageContaining("0 SessionRepository beans")
            }
    }

    @Test
    fun `BT-SESSION-001 and LIVE-SESSION-001 catch custom MapSessionRepository silently reverting JDBC sessions to in-memory storage`() {
        jdbcSessionRunner
            .withUserConfiguration(CustomMapSessionRepositoryConfig::class.java)
            .withPropertyValues(
                "spring.session.jdbc.table-name=APP_SESSIONS",
                "spring.session.timeout=10m",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-SESSION-001")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-SESSION-001")
                    .hasMessageContaining("MapSessionRepository")
                    .hasMessageContaining("spring.session.timeout")
            }
    }

    @Test
    fun `LIVE-SESSION-001 catches legacy Boot 3 spring session redis and store-type properties silently ignored on Boot 4`() {
        redisServletSessionRunner
            .withPropertyValues(
                "spring.session.store-type=redis",
                "spring.session.redis.namespace=legacy:session",
                "spring.session.redis.flush-mode=immediate",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-SESSION-001")
                    .hasMessageContaining("spring.session.redis.namespace")
                    .hasMessageContaining("spring.session.data.redis.namespace")
                    .hasMessageContaining("spring.session.store-type")
            }
    }

    @Test
    fun `passes cleanly with auto-configured Servlet JDBC session on H2`() {
        jdbcSessionRunner
            .withPropertyValues(
                "spring.session.jdbc.table-name=APP_SESSIONS",
                "spring.session.jdbc.initialize-schema=never",
                "spring.session.timeout=15m",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val repo = context.getBean(SessionRepository::class.java)
                assertThat(repo).isInstanceOf(JdbcIndexedSessionRepository::class.java)
                assertThat(repo.createSession().maxInactiveInterval).isEqualTo(Duration.ofMinutes(15))

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("JdbcSessionAutoConfiguration")
            }
    }

    @Test
    fun `passes cleanly with auto-configured Servlet and Reactive Redis sessions including indexed namespace`() {
        // Default Servlet Redis session
        redisServletSessionRunner
            .withPropertyValues(
                "spring.session.data.redis.namespace=orders:session",
                "spring.session.timeout=20m",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val repo = context.getBean(SessionRepository::class.java)
                assertThat(repo).isInstanceOf(RedisSessionRepository::class.java)
                assertThat(repo.createSession().maxInactiveInterval).isEqualTo(Duration.ofMinutes(20))

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }

        // Indexed Servlet Redis session (disable listener auto-start + configure-action=none for zero-Docker test)
        redisServletSessionRunner
            .withUserConfiguration(ZeroDockerIndexedRedisListenerConfig::class.java)
            .withPropertyValues(
                "spring.session.data.redis.repository-type=indexed",
                "spring.session.data.redis.namespace=orders:indexed",
                "spring.session.data.redis.configure-action=none",
                "spring.session.timeout=900",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val repo = context.getBean(RedisIndexedSessionRepository::class.java)
                assertThat(repo.createSession().maxInactiveInterval).isEqualTo(Duration.ofSeconds(900))
                assertThat(repo.sessionCreatedChannelPrefix).startsWith("orders:indexed:event:")

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }

        // Reactive WebFlux Redis session
        redisReactiveSessionRunner
            .withPropertyValues(
                "spring.session.data.redis.namespace=reactive:session",
                "spring.session.timeout=25m",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val repo: ReactiveSessionRepository<*> = context.getBean(ReactiveRedisSessionRepository::class.java)
                assertThat(repo.createSession().block(Duration.ofSeconds(1))?.maxInactiveInterval)
                    .isEqualTo(Duration.ofMinutes(25))

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }
}
