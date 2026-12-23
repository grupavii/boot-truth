package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration
import org.springframework.boot.autoconfigure.ssl.SslBundleRegistrar
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration
import org.springframework.boot.http.client.autoconfigure.reactive.ReactiveHttpClientAutoConfiguration
import org.springframework.boot.http.client.reactive.ClientHttpConnectorBuilder
import org.springframework.boot.restclient.RestClientCustomizer
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration
import org.springframework.boot.ssl.SslBundle
import org.springframework.boot.ssl.SslStoreBundle
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.boot.webclient.WebClientCustomizer
import org.springframework.boot.webclient.autoconfigure.WebClientAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.ClientHttpRequestFactory
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.http.client.reactive.ClientHttpConnector
import org.springframework.http.client.reactive.JdkClientHttpConnector
import org.springframework.web.client.RestClient
import org.springframework.web.reactive.function.client.WebClient
import java.time.Duration

/**
 * Real Spring Boot 4.2 executable trap proofs for HTTP Clients (`RestClient` / `WebClient` / `HttpClientSettings`):
 * (`BT-HTTP-001`, `BT-HTTP-002`, `BT-HTTP-003`, `LIVE-HTTP-001`):
 * 1. Missing Boot 4 modular `spring-boot-starter-restclient` / `spring-boot-starter-webclient` leaves `spring.http.clients.*` orphaned.
 * 2. Keeping legacy Boot 3.4/3.5 `spring.http.client.*` / `spring.http.reactiveclient.*` keys on Boot 4.2 silently produces default null timeouts/SSL (`LIVE-HTTP-001`).
 * 3. Custom `@Bean HttpClientSettings` silently drops all YAML timeouts, redirects, cookie-handling, and SSL bundle (`BT-HTTP-001` + `LIVE-HTTP-001`).
 * 4. Imperative `spring.http.clients.imperative.factory` configured inside a WebFlux context backs off (`BT-HTTP-002`).
 * 5. Custom `@Bean RestClient.Builder`, `@Bean WebClient.Builder`, `@Bean ClientHttpRequestFactory`, or `@Bean ClientHttpConnector`
 *    backs off Boot's wiring and bypasses `HttpClientSettings` / customizers (`LIVE-HTTP-001`).
 * 6. Recommended `RestClientCustomizer`, `WebClientCustomizer`, and `RestClient`/`WebClient` built from injected auto-configured builders pass cleanly.
 */
class HttpClientTrapTest {

    private val servletRestClientRunner = WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                SslAutoConfiguration::class.java,
                HttpClientAutoConfiguration::class.java,
                ImperativeHttpClientAutoConfiguration::class.java,
                RestClientAutoConfiguration::class.java,
            ),
        )

    private val reactiveWebClientRunner = ReactiveWebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                SslAutoConfiguration::class.java,
                HttpClientAutoConfiguration::class.java,
                ImperativeHttpClientAutoConfiguration::class.java,
                ReactiveHttpClientAutoConfiguration::class.java,
                WebClientAutoConfiguration::class.java,
            ),
        )

    @Configuration(proxyBeanMethods = false)
    class PartnerSslBundleConfig {
        @Bean
        fun partnerSslBundleRegistrar(): SslBundleRegistrar = SslBundleRegistrar { registry ->
            registry.registerBundle("partner-mtls", SslBundle.of(SslStoreBundle.NONE))
        }
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomHttpClientSettingsConfig {
        @Bean
        fun customHttpClientSettings(): HttpClientSettings = HttpClientSettings.defaults()
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomRestClientBuilderConfig {
        @Bean
        fun customRestClientBuilder(): RestClient.Builder = RestClient.builder()
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomWebClientBuilderConfig {
        @Bean
        fun customWebClientBuilder(): WebClient.Builder = WebClient.builder()
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomRequestFactoryConfig {
        @Bean
        fun customRequestFactory(): ClientHttpRequestFactory = JdkClientHttpRequestFactory()
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomRequestFactoryBuilderConfig {
        @Bean
        fun customRequestFactoryBuilder(): ClientHttpRequestFactoryBuilder<*> = ClientHttpRequestFactoryBuilder.jdk()
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomConnectorBuilderConfig {
        @Bean
        fun customConnectorBuilder(): ClientHttpConnectorBuilder<*> = ClientHttpConnectorBuilder.jdk()
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomConnectorConfig {
        @Bean
        fun customConnector(): ClientHttpConnector = JdkClientHttpConnector()
    }

    @Configuration(proxyBeanMethods = false)
    class RecommendedCustomizersConfig {
        @Bean
        fun restClientCustomizer(): RestClientCustomizer = RestClientCustomizer { builder ->
            builder.defaultHeader("X-Boot-Truth", "rest-verified")
        }

        @Bean
        fun partnerRestClient(builder: RestClient.Builder): RestClient =
            builder.baseUrl("https://partner.example.com").build()
    }

    @Configuration(proxyBeanMethods = false)
    class RecommendedReactiveCustomizersConfig {
        @Bean
        fun webClientCustomizer(): WebClientCustomizer = WebClientCustomizer { builder ->
            builder.defaultHeader("X-Boot-Truth", "webclient-verified")
        }

        @Bean
        fun partnerWebClient(builder: WebClient.Builder): WebClient =
            builder.baseUrl("https://partner.example.com").build()
    }

    @Test
    fun `BT-HTTP-001 and LIVE-HTTP-001 catch missing Boot 4 spring-boot-starter-restclient or webclient`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "spring.http.clients.connect-timeout=2s",
                "spring.http.clients.read-timeout=5s",
            )
            .run { context ->
                assertThat(context.getBeansOfType(HttpClientSettings::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-HTTP-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring-boot-starter-restclient")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-HTTP-001")
                    .hasMessageContaining("HttpClientSettings")
            }
    }

    @Test
    fun `LIVE-HTTP-001 catches legacy Boot 3 spring http client and reactiveclient keys silently dropped on Boot 4_2`() {
        servletRestClientRunner
            .withUserConfiguration(PartnerSslBundleConfig::class.java)
            .withPropertyValues(
                "spring.http.client.connect-timeout=2s",
                "spring.http.client.read-timeout=5s",
                "spring.http.client.ssl.bundle=partner-mtls",
            )
            .run { context ->
                val settings = context.getBean(HttpClientSettings::class.java)
                // Proof of the silent Boot 3 -> 4 trap: HttpClientSettings boots cleanly with ALL null defaults!
                assertThat(settings.connectTimeout()).isNull()
                assertThat(settings.readTimeout()).isNull()
                assertThat(settings.sslBundle()).isNull()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-HTTP-001")
                    .hasMessageContaining("spring.http.client.connect-timeout")
                    .hasMessageContaining("spring.http.client.read-timeout")
                    .hasMessageContaining("spring.http.client.ssl.bundle")
                    .hasMessageContaining("spring.http.clients.*")
            }
    }

    @Test
    fun `BT-HTTP-001 and LIVE-HTTP-001 catch custom HttpClientSettings bean silently dropping YAML timeouts and SSL bundle`() {
        servletRestClientRunner
            .withUserConfiguration(PartnerSslBundleConfig::class.java, BareCustomHttpClientSettingsConfig::class.java)
            .withPropertyValues(
                "spring.http.clients.connect-timeout=2s",
                "spring.http.clients.read-timeout=5s",
                "spring.http.clients.redirects=dont-follow",
                "spring.http.clients.ssl.bundle=partner-mtls",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-HTTP-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customHttpClientSettings")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-HTTP-001")
                    .hasMessageContaining("spring.http.clients.connect-timeout")
                    .hasMessageContaining("spring.http.clients.read-timeout")
                    .hasMessageContaining("spring.http.clients.redirects")
                    .hasMessageContaining("spring.http.clients.ssl.bundle")
            }
    }

    @Test
    fun `BT-HTTP-002 and BT-HTTP-003 catch imperative factory in WebFlux and custom builder overrides`() {
        // Imperative factory property configured in a reactive WebFlux context backs off via NotReactiveWebApplicationCondition
        reactiveWebClientRunner
            .withPropertyValues("spring.http.clients.imperative.factory=jdk")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-HTTP-002")
                    .hasMessageContaining("BACKED_OFF")
            }

        // Custom ClientHttpRequestFactoryBuilder in Servlet app
        servletRestClientRunner
            .withUserConfiguration(BareCustomRequestFactoryBuilderConfig::class.java)
            .withPropertyValues("spring.http.clients.imperative.factory=jdk")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-HTTP-002")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customRequestFactoryBuilder")
            }

        // Custom ClientHttpConnectorBuilder in Reactive app
        reactiveWebClientRunner
            .withUserConfiguration(BareCustomConnectorBuilderConfig::class.java)
            .withPropertyValues("spring.http.clients.reactive.connector=jdk")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-HTTP-003")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customConnectorBuilder")
            }
    }

    @Test
    fun `LIVE-HTTP-001 catches bare custom RestClient Builder, WebClient Builder, ClientHttpRequestFactory, and ClientHttpConnector beans`() {
        servletRestClientRunner
            .withUserConfiguration(BareCustomRestClientBuilderConfig::class.java)
            .withPropertyValues("spring.http.clients.connect-timeout=2s")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-HTTP-001")
                    .hasMessageContaining("RestClientAutoConfiguration#restClientBuilder")
                    .hasMessageContaining("customRestClientBuilder")
            }

        servletRestClientRunner
            .withUserConfiguration(BareCustomRequestFactoryConfig::class.java)
            .withPropertyValues("spring.http.clients.connect-timeout=2s")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-HTTP-001")
                    .hasMessageContaining("ImperativeHttpClientAutoConfiguration#clientHttpRequestFactory")
                    .hasMessageContaining("customRequestFactory")
            }

        reactiveWebClientRunner
            .withUserConfiguration(BareCustomWebClientBuilderConfig::class.java)
            .withPropertyValues("spring.http.clients.connect-timeout=2s")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-HTTP-001")
                    .hasMessageContaining("WebClientAutoConfiguration#webClientBuilder")
                    .hasMessageContaining("customWebClientBuilder")
            }

        reactiveWebClientRunner
            .withUserConfiguration(BareCustomConnectorConfig::class.java)
            .withPropertyValues("spring.http.clients.connect-timeout=2s")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-HTTP-001")
                    .hasMessageContaining("ReactiveHttpClientAutoConfiguration#clientHttpConnector")
                    .hasMessageContaining("customConnector")
            }
    }

    @Test
    fun `passes cleanly for auto-configured RestClient and WebClient with customizers, timeouts, redirects, and SSL bundle`() {
        servletRestClientRunner
            .withUserConfiguration(PartnerSslBundleConfig::class.java, RecommendedCustomizersConfig::class.java)
            .withPropertyValues(
                "spring.http.clients.connect-timeout=2s",
                "spring.http.clients.read-timeout=5s",
                "spring.http.clients.redirects=dont-follow",
                "spring.http.clients.cookie-handling=disable",
                "spring.http.clients.ssl.bundle=partner-mtls",
                "spring.http.clients.imperative.factory=jdk",
            )
            .run { context ->
                val settings = context.getBean(HttpClientSettings::class.java)
                assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(2))
                assertThat(settings.readTimeout()).isEqualTo(Duration.ofSeconds(5))
                assertThat(settings.sslBundle()).isNotNull()
                assertThat(context).hasSingleBean(RestClient::class.java)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("HttpClientAutoConfiguration#httpClientSettings")
                    .assertAutoConfigMatched("ImperativeHttpClientAutoConfiguration#clientHttpRequestFactoryBuilder")
            }

        reactiveWebClientRunner
            .withUserConfiguration(PartnerSslBundleConfig::class.java, RecommendedReactiveCustomizersConfig::class.java)
            .withPropertyValues(
                "spring.http.clients.connect-timeout=2s",
                "spring.http.clients.read-timeout=5s",
                "spring.http.clients.redirects=follow",
                "spring.http.clients.ssl.bundle=partner-mtls",
                "spring.http.clients.reactive.connector=jdk",
            )
            .run { context ->
                val settings = context.getBean(HttpClientSettings::class.java)
                assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(2))
                assertThat(settings.readTimeout()).isEqualTo(Duration.ofSeconds(5))
                assertThat(settings.sslBundle()).isNotNull()
                assertThat(context).hasSingleBean(WebClient::class.java)

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("HttpClientAutoConfiguration#httpClientSettings")
                    .assertAutoConfigMatched("ReactiveHttpClientAutoConfiguration#clientHttpConnectorBuilder")
            }
    }
}
