package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration
import org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration
import org.springframework.boot.security.oauth2.client.autoconfigure.reactive.ReactiveOAuth2ClientAutoConfiguration
import org.springframework.boot.security.oauth2.client.autoconfigure.reactive.ReactiveOAuth2ClientWebSecurityAutoConfiguration
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.InMemoryReactiveClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository
import org.springframework.security.oauth2.core.AuthorizationGrantType

/**
 * Real Spring Boot 4.2 executable trap proofs for OAuth2 Client (`BT-OAUTH2-002`, `LIVE-OAUTH2-002`):
 * 1. Missing `spring-boot-starter-security-oauth2-client` leaves `spring.security.oauth2.client.*` orphaned (`ABSENT_FROM_REPORT`).
 * 2. Custom `@Bean ClientRegistrationRepository` / `ReactiveClientRegistrationRepository` backs off Boot's repository
 *    and silently drops or drifts YAML `registration.*` entries (`BT-OAUTH2-002` + `LIVE-OAUTH2-002`).
 * 3. Configuring `provider.*` without a valid `registration.*` (e.g., typo `registrations`) causes
 *    `ClientsConfiguredCondition` to back off silently with zero registrations.
 * 4. Passes cleanly with zero false positives for Servlet and Reactive OAuth2 Client configurations (including `client_credentials` M2M flows).
 */
class OAuth2ClientTrapTest {

    private val servletClientRunner = WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                SecurityAutoConfiguration::class.java,
                ServletWebSecurityAutoConfiguration::class.java,
                OAuth2ClientAutoConfiguration::class.java,
                OAuth2ClientWebSecurityAutoConfiguration::class.java,
            ),
        )

    private val servletSecurityOnlyRunner = WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                SecurityAutoConfiguration::class.java,
                ServletWebSecurityAutoConfiguration::class.java,
            ),
        )

    private val reactiveClientRunner = ReactiveWebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                SecurityAutoConfiguration::class.java,
                ReactiveWebSecurityAutoConfiguration::class.java,
                ReactiveOAuth2ClientAutoConfiguration::class.java,
                ReactiveOAuth2ClientWebSecurityAutoConfiguration::class.java,
            ),
        )

    @Configuration(proxyBeanMethods = false)
    class CustomServletClientRegistrationRepoConfig {
        @Bean
        fun customClientRegistrationRepository(): ClientRegistrationRepository =
            InMemoryClientRegistrationRepository(
                ClientRegistration.withRegistrationId("payments")
                    .clientId("stale-hardcoded-client")
                    .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                    .tokenUri("https://idp.example.com/oauth2/token")
                    .build(),
            )
    }

    @Configuration(proxyBeanMethods = false)
    class CustomReactiveClientRegistrationRepoConfig {
        @Bean
        fun customReactiveClientRegistrationRepository(): ReactiveClientRegistrationRepository =
            InMemoryReactiveClientRegistrationRepository(
                ClientRegistration.withRegistrationId("payments")
                    .clientId("stale-reactive-client")
                    .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                    .tokenUri("https://idp.example.com/oauth2/token")
                    .build(),
            )
    }

    @Test
    fun `BT-OAUTH2-002 and LIVE-OAUTH2-002 catch missing spring-boot-starter-security-oauth2-client`() {
        servletSecurityOnlyRunner
            .withPropertyValues(
                "spring.security.oauth2.client.registration.payments.client-id=payments-svc",
                "spring.security.oauth2.client.registration.payments.client-secret=secret",
                "spring.security.oauth2.client.registration.payments.authorization-grant-type=client_credentials",
                "spring.security.oauth2.client.provider.payments.token-uri=https://idp.example.com/oauth2/token",
            )
            .run { context ->
                assertThat(context.getBeansOfType(ClientRegistrationRepository::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OAUTH2-002")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring-boot-starter-security-oauth2-client")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OAUTH2-002")
                    .hasMessageContaining("ClientRegistrationRepository")
            }
    }

    @Test
    fun `BT-OAUTH2-002 and LIVE-OAUTH2-002 catch custom ClientRegistrationRepository shadowing YAML registrations`() {
        servletClientRunner
            .withUserConfiguration(CustomServletClientRegistrationRepoConfig::class.java)
            .withPropertyValues(
                "spring.security.oauth2.client.registration.payments.client-id=yaml-payments-client",
                "spring.security.oauth2.client.registration.payments.client-secret=secret",
                "spring.security.oauth2.client.registration.payments.authorization-grant-type=client_credentials",
                "spring.security.oauth2.client.provider.payments.token-uri=https://idp.example.com/oauth2/token",
                "spring.security.oauth2.client.registration.analytics.client-id=yaml-analytics-client",
                "spring.security.oauth2.client.registration.analytics.authorization-grant-type=client_credentials",
                "spring.security.oauth2.client.provider.analytics.token-uri=https://idp.example.com/oauth2/token",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OAUTH2-002")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customClientRegistrationRepository")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OAUTH2-002")
                    .hasMessageContaining("yaml-payments-client")
                    .hasMessageContaining("analytics")
            }
    }

    @Test
    fun `BT-OAUTH2-002 and LIVE-OAUTH2-002 catch provider configured without registration (e g YAML typo registrations)`() {
        servletClientRunner
            .withPropertyValues(
                "spring.security.oauth2.client.registrations.payments.client-id=payments-svc",
                "spring.security.oauth2.client.provider.payments.token-uri=https://idp.example.com/oauth2/token",
            )
            .run { context ->
                assertThat(context.getBeansOfType(ClientRegistrationRepository::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OAUTH2-002")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OAUTH2-002")
            }
    }

    @Test
    fun `passes cleanly for auto-configured Servlet OAuth2 Client including client_credentials M2M flow`() {
        servletClientRunner
            .withPropertyValues(
                "spring.security.oauth2.client.registration.payments.client-id=payments-svc",
                "spring.security.oauth2.client.registration.payments.client-secret=secret",
                "spring.security.oauth2.client.registration.payments.authorization-grant-type=client_credentials",
                "spring.security.oauth2.client.provider.payments.token-uri=https://idp.example.com/oauth2/token",
            )
            .run { context ->
                val repo = context.getBean(ClientRegistrationRepository::class.java)
                assertThat(repo.findByRegistrationId("payments")?.clientId).isEqualTo("payments-svc")

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("OAuth2ClientConfigurations\$ClientRegistrationRepositoryConfiguration#clientRegistrationRepository")
            }
    }

    @Test
    fun `Reactive OAuth2 Client catches custom ReactiveClientRegistrationRepository back-off and passes cleanly when auto-configured`() {
        val props = arrayOf(
            "spring.security.oauth2.client.registration.payments.client-id=reactive-payments-svc",
            "spring.security.oauth2.client.registration.payments.client-secret=secret",
            "spring.security.oauth2.client.registration.payments.authorization-grant-type=client_credentials",
            "spring.security.oauth2.client.provider.payments.token-uri=https://idp.example.com/oauth2/token",
        )

        reactiveClientRunner
            .withUserConfiguration(CustomReactiveClientRegistrationRepoConfig::class.java)
            .withPropertyValues(*props)
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OAUTH2-002")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customReactiveClientRegistrationRepository")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OAUTH2-002")
                    .hasMessageContaining("reactive-payments-svc")
            }

        reactiveClientRunner
            .withPropertyValues(*props)
            .run { context ->
                val repo = context.getBean(ReactiveClientRegistrationRepository::class.java)
                assertThat(repo.findByRegistrationId("payments").block()?.clientId).isEqualTo("reactive-payments-svc")

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("ReactiveOAuth2ClientConfigurations\$ReactiveClientRegistrationRepositoryConfiguration")
            }
    }
}
