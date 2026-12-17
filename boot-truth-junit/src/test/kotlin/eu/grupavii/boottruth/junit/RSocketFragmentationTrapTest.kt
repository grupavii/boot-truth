package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.rsocket.autoconfigure.RSocketMessagingAutoConfiguration
import org.springframework.boot.rsocket.autoconfigure.RSocketProperties
import org.springframework.boot.rsocket.autoconfigure.RSocketServerAutoConfiguration
import org.springframework.boot.rsocket.autoconfigure.RSocketStrategiesAutoConfiguration
import org.springframework.boot.rsocket.server.RSocketServerCustomizer
import org.springframework.boot.rsocket.server.RSocketServerFactory
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.util.unit.DataSize

/**
 * Trap proof: RSocket fragment-size over WebFlux WebSockets.
 *
 * `spring.rsocket.server.fragment-size` binds cleanly into [RSocketProperties],
 * while [RSocketServerAutoConfiguration.EmbeddedServerConfiguration] backs off due to
 * `@ConditionalOnProperty("spring.rsocket.server.port")` — silently leaving RSocket's
 * default 16 MB frame ceiling active in production.
 */
class RSocketFragmentationTrapTest {

    private val reactiveRunner = ReactiveWebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                RSocketStrategiesAutoConfiguration::class.java,
                RSocketMessagingAutoConfiguration::class.java,
                RSocketServerAutoConfiguration::class.java,
            ),
        )

    @Configuration(proxyBeanMethods = false)
    class ProgrammaticFragmentCustomizerConfig {
        @Bean
        fun rSocketServerCustomizer(): RSocketServerCustomizer =
            RSocketServerCustomizer { server -> server.fragment(1024 * 1024) }
    }

    @Test
    fun `fragment-size binds to RSocketProperties while EmbeddedServerConfiguration backs off in WebFlux WebSocket mode`() {
        reactiveRunner
            .withPropertyValues(
                "spring.rsocket.server.transport=websocket",
                "spring.rsocket.server.mapping-path=/rsocket",
                "spring.rsocket.server.fragment-size=1MB",
            )
            .run { context ->
                // 1. Property binding succeeded cleanly with zero warnings
                val properties = context.getBean(RSocketProperties::class.java)
                assertThat(properties.server.fragmentSize).isEqualTo(DataSize.ofMegabytes(1))

                // 2. EmbeddedServerConfiguration (the consumer of fragment-size) backed off
                assertThat(context).doesNotHaveBean(RSocketServerFactory::class.java)

                // 3. BootTruth catches the orphaned property, LIVE-RSOCKET-001, and missing customizer immediately
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-RSOCKET-001")
                    .hasMessageContaining("spring.rsocket.server.fragment-size")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-RSOCKET-001")
                    .hasMessageContaining("spring.rsocket.server.fragment-size")
                    .hasMessageContaining("RSocketServerCustomizer")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertRSocketCustomizerPresent()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("RSocketServerCustomizer")
            }
    }

    @Test
    fun `programmatic RSocketServerCustomizer satisfies LIVE-RSOCKET-001 and registers cleanly in WebFlux WebSocket mode`() {
        reactiveRunner
            .withUserConfiguration(ProgrammaticFragmentCustomizerConfig::class.java)
            .withPropertyValues(
                "spring.rsocket.server.transport=websocket",
                "spring.rsocket.server.mapping-path=/rsocket",
                "spring.rsocket.server.fragment-size=1MB",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .ignoringRules("BT-RSOCKET-001")
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertRSocketCustomizerPresent()
            }

        reactiveRunner
            .withUserConfiguration(ProgrammaticFragmentCustomizerConfig::class.java)
            .withPropertyValues(
                "spring.rsocket.server.transport=websocket",
                "spring.rsocket.server.mapping-path=/rsocket",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertRSocketCustomizerPresent()
            }
    }
}
