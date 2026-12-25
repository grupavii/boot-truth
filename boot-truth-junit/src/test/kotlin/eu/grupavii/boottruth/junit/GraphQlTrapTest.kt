package eu.grupavii.boottruth.junit

import graphql.introspection.Introspection
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration
import org.springframework.boot.graphql.autoconfigure.reactive.GraphQlWebFluxAutoConfiguration
import org.springframework.boot.graphql.autoconfigure.servlet.GraphQlWebMvcAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.io.ClassPathResource
import org.springframework.graphql.execution.GraphQlSource
import org.springframework.http.codec.ServerCodecConfigurer

/**
 * Executable Spring Boot 4.2 proof tests (zero Docker) for Spring GraphQL silent traps:
 * - Missing `spring-boot-starter-graphql` (`GraphQlAutoConfiguration`)
 * - Missing `.graphqls` schema files (`spring.graphql.schema.locations` typo)
 * - Missing Servlet / WebFlux HTTP transport when `spring.graphql.http.*` is configured in a non-web context
 * - `spring.graphql.websocket.keep-alive` orphaned without `spring.graphql.websocket.path`
 * - Legacy Boot 3 `spring.graphql.path` silently ignored on Boot 4 (`spring.graphql.http.path`)
 * - Bare custom `@Bean GraphQlSource` silently leaving schema introspection enabled despite `introspection.enabled=false`
 * - Healthy Servlet WebMvc and Reactive WebFlux GraphQL auto-configurations with introspection disabled
 */
class GraphQlTrapTest {

    private val servletGraphQlRunner = WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                GraphQlAutoConfiguration::class.java,
                GraphQlWebMvcAutoConfiguration::class.java,
            ),
        )

    private val reactiveGraphQlRunner = ReactiveWebApplicationContextRunner()
        .withBean(ServerCodecConfigurer::class.java, { ServerCodecConfigurer.create() })
        .withConfiguration(
            AutoConfigurations.of(
                GraphQlAutoConfiguration::class.java,
                GraphQlWebFluxAutoConfiguration::class.java,
            ),
        )

    @BeforeEach
    @AfterEach
    fun resetJvmWideIntrospectionFlag() {
        // GraphQlAutoConfiguration toggles graphql-java's JVM-wide static Introspection flag
        Introspection.enabledJvmWide(true)
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomGraphQlSourceConfig {
        @Bean
        fun graphQlSource(): GraphQlSource = GraphQlSource.schemaResourceBuilder()
            .schemaResources(ClassPathResource("graphql-test/schema.graphqls"))
            .build()
    }

    @Test
    fun `emits zero false positives when spring graphql properties are not configured`() {
        servletGraphQlRunner.run { context ->
            assertThat(context).hasNotFailed()
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
        }
    }

    @Test
    fun `BT-GRAPHQL-001 and LIVE-GRAPHQL-001 catch missing starter or missing graphqls schema files`() {
        ApplicationContextRunner()
            .withPropertyValues("spring.graphql.http.path=/api/graphql")
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-GRAPHQL-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-GRAPHQL-001")
                    .hasMessageContaining("0 GraphQlSource beans")
            }

        servletGraphQlRunner
            .withPropertyValues("spring.graphql.schema.locations=classpath:does-not-exist/")
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-GRAPHQL-001")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-GRAPHQL-001")
            }
    }

    @Test
    fun `LIVE-GRAPHQL-001 catches missing HTTP transport, missing websocket path, and legacy Boot 3 spring graphql path`() {
        // Non-web context: GraphQlSource loads, but GraphQlWebMvcAutoConfiguration / WebFlux back off!
        ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    GraphQlAutoConfiguration::class.java,
                    GraphQlWebMvcAutoConfiguration::class.java,
                    GraphQlWebFluxAutoConfiguration::class.java,
                ),
            )
            .withPropertyValues(
                "spring.graphql.schema.locations=classpath:graphql-test/",
                "spring.graphql.path=/api/graphql",
                "spring.graphql.websocket.keep-alive=15s",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-GRAPHQL-001")
                    .hasMessageContaining("spring.graphql.path")
                    .hasMessageContaining("spring.graphql.http.path")
                    .hasMessageContaining("0 GraphQlHttpHandler beans")
                    .hasMessageContaining("0 GraphQlWebSocketHandler beans")
            }
    }

    @Test
    fun `BT-GRAPHQL-001 and LIVE-GRAPHQL-001 catch bare custom GraphQlSource leaving introspection enabled`() {
        servletGraphQlRunner
            .withUserConfiguration(BareCustomGraphQlSourceConfig::class.java)
            .withPropertyValues(
                "spring.graphql.schema.locations=classpath:graphql-test/",
                "spring.graphql.schema.introspection.enabled=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-GRAPHQL-001")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-GRAPHQL-001")
                    .hasMessageContaining("spring.graphql.schema.introspection.enabled")
                    .hasMessageContaining("introspection query succeeded")
            }
    }

    @Test
    fun `passes cleanly with auto-configured Servlet WebMvc and Reactive WebFlux GraphQL including introspection disabled`() {
        servletGraphQlRunner
            .withPropertyValues(
                "spring.graphql.schema.locations=classpath:graphql-test/",
                "spring.graphql.http.path=/api/graphql",
                "spring.graphql.schema.introspection.enabled=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("GraphQlAutoConfiguration#graphQlSource")
            }

        reactiveGraphQlRunner
            .withPropertyValues(
                "spring.graphql.schema.locations=classpath:graphql-test/",
                "spring.graphql.http.path=/api/graphql",
                "spring.graphql.websocket.path=/ws/graphql",
                "spring.graphql.websocket.keep-alive=15s",
                "spring.graphql.schema.introspection.enabled=false",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("GraphQlAutoConfiguration#graphQlSource")
            }
    }
}
