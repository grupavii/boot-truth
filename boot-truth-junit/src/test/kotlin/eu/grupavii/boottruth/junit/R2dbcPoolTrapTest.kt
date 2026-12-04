package eu.grupavii.boottruth.junit

import io.r2dbc.pool.ConnectionPool
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.ConnectionFactory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.r2dbc.autoconfigure.R2dbcAutoConfiguration
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Trap proof (Spring Boot 4.0): R2DBC connection pooling silently backs off when either
 * `io.r2dbc:r2dbc-pool` is missing from the classpath (falling back to unpooled
 * `GenericConfiguration`) or a custom `ConnectionFactory` bean triggers
 * `@ConditionalOnMissingBean(ConnectionFactory.class)`.
 */
class R2dbcPoolTrapTest {

    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(R2dbcAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    class CustomUnpooledConnectionFactoryConfig {
        @Bean
        fun customConnectionFactory(): ConnectionFactory =
            ConnectionFactories.get("r2dbc:h2:mem:///custom-r2dbc")
    }

    @Test
    fun `missing r2dbc-pool fails fast with R2dbcAutoConfiguration while missing Boot 4 starter is caught by BT-R2DBC-001 and LIVE-R2DBC-001`() {
        runner
            .withClassLoader(FilteredClassLoader(ConnectionPool::class.java))
            .withPropertyValues(
                "spring.r2dbc.url=r2dbc:h2:mem:///unpooled-fallback",
                "spring.r2dbc.pool.max-size=20",
            )
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .hasRootCauseMessage("R2DBC connection pooling has been configured but the io.r2dbc.pool.ConnectionPool class is not present.")
            }

        // Boot 4 modular starter missing (R2dbcAutoConfiguration absent) with raw unpooled ConnectionFactory:
        // startup succeeds silently, and BootTruth catches both BT-R2DBC-001 and LIVE-R2DBC-001!
        ApplicationContextRunner()
            .withClassLoader(FilteredClassLoader(ConnectionPool::class.java))
            .withUserConfiguration(CustomUnpooledConnectionFactoryConfig::class.java)
            .withPropertyValues(
                "spring.r2dbc.url=r2dbc:h2:mem:///missing-starter",
                "spring.r2dbc.pool.max-size=20",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-R2DBC-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-R2DBC-001")
                    .hasMessageContaining("r2dbc-pool")
            }
    }

    @Test
    fun `BT-R2DBC-001 and LIVE-R2DBC-001 catch custom ConnectionFactory bean silently dropping pool tuning`() {
        runner
            .withUserConfiguration(CustomUnpooledConnectionFactoryConfig::class.java)
            .withPropertyValues(
                "spring.r2dbc.url=r2dbc:h2:mem:///primary-r2dbc",
                "spring.r2dbc.pool.max-size=20",
            )
            .run { context ->
                assertThat(context.getBean(ConnectionFactory::class.java))
                    .isNotInstanceOf(ConnectionPool::class.java)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-R2DBC-001")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-R2DBC-001")
            }
    }

    @Test
    fun `passes cleanly when r2dbc-pool is wired or pooling is explicitly disabled`() {
        runner
            .withPropertyValues(
                "spring.r2dbc.url=r2dbc:h2:mem:///pooled-r2dbc",
                "spring.r2dbc.pool.max-size=20",
                "spring.r2dbc.pool.initial-size=5",
            )
            .run { context ->
                assertThat(context.getBean(ConnectionFactory::class.java))
                    .isInstanceOf(ConnectionPool::class.java)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("ConnectionFactoryConfigurations\$PoolConfiguration\$PooledConnectionFactoryConfiguration")
            }

        // Zero false positives when spring.r2dbc.pool.enabled=false (unpooled GenericConfiguration)
        runner
            .withPropertyValues(
                "spring.r2dbc.url=r2dbc:h2:mem:///disabled-pool",
                "spring.r2dbc.pool.max-size=20",
                "spring.r2dbc.pool.enabled=false",
            )
            .run { context ->
                assertThat(context.getBean(ConnectionFactory::class.java))
                    .isNotInstanceOf(ConnectionPool::class.java)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }
}
