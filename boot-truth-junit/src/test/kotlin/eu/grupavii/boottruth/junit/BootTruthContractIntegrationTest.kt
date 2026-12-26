package eu.grupavii.boottruth.junit

import com.github.benmanes.caffeine.cache.Caffeine
import com.zaxxer.hikari.HikariDataSource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.cache.autoconfigure.CacheAutoConfiguration
import org.springframework.boot.jdbc.DataSourceBuilder
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.cache.annotation.EnableCaching
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import javax.sql.DataSource

class BootTruthContractIntegrationTest {

    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    class CachingEnabledConfig

    @Configuration(proxyBeanMethods = false)
    class NaiveCustomDataSourceConfig {
        @Bean
        fun reportingDataSource(): DataSource =
            DataSourceBuilder.create()
                .type(HikariDataSource::class.java)
                .url("jdbc:h2:mem:reporting")
                .build()
    }

    @Configuration(proxyBeanMethods = false)
    class AuxiliaryNonDefaultDataSourceConfig {
        @Bean(defaultCandidate = false)
        fun reportingDataSource(): DataSource =
            DataSourceBuilder.create()
                .type(HikariDataSource::class.java)
                .url("jdbc:h2:mem:reporting")
                .build()
    }

    @Test
    fun `catches silent Caffeine fallback to ConcurrentMapCacheManager on real Spring Boot 4 context`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CacheAutoConfiguration::class.java))
            .withUserConfiguration(CachingEnabledConfig::class.java)
            .withClassLoader(FilteredClassLoader(Caffeine::class.java))
            .withPropertyValues("spring.cache.caffeine.spec=maximumSize=1000,expireAfterWrite=5m")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-CACHE-001")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoSilentCacheFallback()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("ConcurrentMapCacheManager")
            }
    }

    @Test
    fun `pinning spring cache type=caffeine fails fast at startup when Caffeine is missing`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CacheAutoConfiguration::class.java))
            .withUserConfiguration(CachingEnabledConfig::class.java)
            .withClassLoader(FilteredClassLoader(Caffeine::class.java))
            .withPropertyValues(
                "spring.cache.type=caffeine",
                "spring.cache.caffeine.spec=maximumSize=1000,expireAfterWrite=5m",
            )
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure).hasMessageContaining("No cache manager could be auto-configured")
            }
    }

    @Test
    fun `passes cleanly when Caffeine is on classpath and wired`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CacheAutoConfiguration::class.java))
            .withUserConfiguration(CachingEnabledConfig::class.java)
            .withPropertyValues(
                "spring.cache.type=caffeine",
                "spring.cache.caffeine.spec=maximumSize=1000,expireAfterWrite=5m",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertNoSilentCacheFallback()
                    .assertAutoConfigMatched("CaffeineCacheConfiguration")
            }
    }

    @Test
    fun `catches custom DataSource silently dropping spring datasource hikari pool tuning`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration::class.java))
            .withUserConfiguration(NaiveCustomDataSourceConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:primary",
                "spring.datasource.hikari.maximum-pool-size=25",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JDBC-001")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertHikariPoolConfigApplied(expectedMaxPoolSize = 25)
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("maximumPoolSize=25")
                    .hasMessageContaining("10")
            }
    }

    @Test
    fun `marking auxiliary DataSource defaultCandidate=false preserves primary Hikari auto-configuration`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration::class.java))
            .withUserConfiguration(AuxiliaryNonDefaultDataSourceConfig::class.java)
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:primary",
                "spring.datasource.hikari.maximum-pool-size=25",
                "spring.datasource.hikari.connection-timeout=5000",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("DataSourceConfiguration\$Hikari")
                    .assertHikariPoolConfigApplied(expectedMaxPoolSize = 25, expectedConnectionTimeoutMs = 5_000L)
            }
    }

    @Test
    fun `catches silent Redis cache fallback to ConcurrentMapCacheManager and skips cleanly when cache type=none`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CacheAutoConfiguration::class.java))
            .withUserConfiguration(CachingEnabledConfig::class.java)
            .withClassLoader(FilteredClassLoader(Caffeine::class.java))
            .withPropertyValues("spring.cache.redis.time-to-live=5m")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-CACHE-002")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-CACHE-001")
                    .hasMessageContaining("ConcurrentMapCacheManager")
            }

        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CacheAutoConfiguration::class.java))
            .withUserConfiguration(CachingEnabledConfig::class.java)
            .withPropertyValues(
                "spring.cache.redis.time-to-live=5m",
                "spring.cache.type=none",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }

    @Test
    fun `passes cleanly when auto-configured HikariDataSource applies pool tuning`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration::class.java))
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:primary",
                "spring.datasource.hikari.maximum-pool-size=25",
                "spring.datasource.hikari.connection-timeout=5000",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("DataSourceConfiguration\$Hikari")
                    .assertHikariPoolConfigApplied(expectedMaxPoolSize = 25, expectedConnectionTimeoutMs = 5_000L)
            }
    }
}
