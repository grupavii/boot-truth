package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration
import org.springframework.boot.data.redis.autoconfigure.LettuceClientConfigurationBuilderCustomizer
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.connection.lettuce.LettucePoolingClientConfiguration

/**
 * Executable Spring Boot 4.2 proof tests (zero Docker) for Spring Data Redis silent traps:
 * - Missing `spring-boot-starter-data-redis` (`DataRedisAutoConfiguration` absent)
 * - Bare custom `@Bean RedisConnectionFactory` silently dropping timeouts, TLS/SSL, and pool config
 * - Missing `commons-pool2` silently disabling `spring.data.redis.lettuce.pool.*`
 * - Healthy auto-configured Lettuce (both platform & Virtual Threads) + BuilderCustomizer
 */
class DataRedisTrapTest {

    private val redisRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(DataRedisAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    class BareCustomRedisFactoryConfig {
        @Bean
        fun redisConnectionFactory(): RedisConnectionFactory = LettuceConnectionFactory()
    }

    @Configuration(proxyBeanMethods = false)
    class RecommendedLettuceCustomizerConfig {
        @Bean
        fun customLettuceCustomizer(): LettuceClientConfigurationBuilderCustomizer =
            LettuceClientConfigurationBuilderCustomizer { /* additive customization */ }
    }

    @Test
    fun `emits zero false positives when spring data redis properties are not configured`() {
        redisRunner.run { context ->
            assertThat(context).hasNotFailed()
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
        }
    }

    @Test
    fun `BT-REDIS-001 and LIVE-REDIS-001 catch missing spring-boot-starter-data-redis auto-configuration`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "spring.data.redis.host=redis.internal",
                "spring.data.redis.timeout=2s",
                "spring.data.redis.ssl.enabled=true",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-REDIS-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring-boot-starter-data-redis")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-REDIS-001")
                    .hasMessageContaining("0 RedisConnectionFactory beans")
            }
    }

    @Test
    fun `BT-REDIS-001 and LIVE-REDIS-001 catch bare custom LettuceConnectionFactory dropping timeouts, SSL, and pooling`() {
        redisRunner
            .withUserConfiguration(BareCustomRedisFactoryConfig::class.java)
            .withPropertyValues(
                "spring.data.redis.host=redis.internal",
                "spring.data.redis.port=6380",
                "spring.data.redis.database=3",
                "spring.data.redis.timeout=2s",
                "spring.data.redis.connect-timeout=1500ms",
                "spring.data.redis.client-name=orders-svc",
                "spring.data.redis.ssl.enabled=true",
                "spring.data.redis.lettuce.pool.max-active=16",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-REDIS-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("redisConnectionFactory")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-REDIS-001")
                    .hasMessageContaining("spring.data.redis.timeout")
                    .hasMessageContaining("spring.data.redis.connect-timeout")
                    .hasMessageContaining("spring.data.redis.ssl.enabled")
                    .hasMessageContaining("spring.data.redis.lettuce.pool.*")
                    .hasMessageContaining("spring.data.redis.host")
                    .hasMessageContaining("spring.data.redis.database")
            }
    }

    @Test
    fun `LIVE-REDIS-001 catches missing commons-pool2 when Lettuce connection pooling is configured`() {
        redisRunner
            .withClassLoader(FilteredClassLoader("org.apache.commons.pool2"))
            .withPropertyValues(
                "spring.data.redis.lettuce.pool.max-active=16",
                "spring.data.redis.lettuce.pool.max-idle=8",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-REDIS-001")
                    .hasMessageContaining("commons-pool2")
            }
    }

    @Test
    fun `passes cleanly with auto-configured LettuceConnectionFactory, pooling, TLS, timeouts, and Virtual Threads`() {
        val props = arrayOf(
            "spring.data.redis.host=redis.internal",
            "spring.data.redis.port=6380",
            "spring.data.redis.database=3",
            "spring.data.redis.timeout=2s",
            "spring.data.redis.connect-timeout=1500ms",
            "spring.data.redis.lettuce.shutdown-timeout=200ms",
            "spring.data.redis.client-name=orders-svc",
            "spring.data.redis.ssl.enabled=true",
            "spring.data.redis.lettuce.pool.max-active=16",
            "spring.data.redis.lettuce.pool.max-idle=8",
            "spring.data.redis.lettuce.pool.min-idle=2",
            "spring.data.redis.lettuce.pool.max-wait=500ms",
        )

        redisRunner
            .withUserConfiguration(RecommendedLettuceCustomizerConfig::class.java)
            .withPropertyValues(*props)
            .run { context ->
                assertThat(context).hasNotFailed()
                val factory = context.getBean(LettuceConnectionFactory::class.java)
                assertThat(factory.clientConfiguration).isInstanceOf(LettucePoolingClientConfiguration::class.java)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("LettuceConnectionConfiguration#redisConnectionFactory")
            }

        // Also passes cleanly under spring.threads.virtual.enabled=true
        redisRunner
            .withPropertyValues(*props, "spring.threads.virtual.enabled=true")
            .run { context ->
                assertThat(context).hasNotFailed()
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("LettuceConnectionConfiguration#redisConnectionFactoryVirtualThreads")
            }
    }
}
