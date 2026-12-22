package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration
import org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.reactive.ReactiveOAuth2ResourceServerAutoConfiguration
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.reactive.ReactiveOAuth2ResourceServerWebSecurityAutoConfiguration
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector
import org.springframework.security.web.SecurityFilterChain
import reactor.core.publisher.Mono
import java.time.Instant

/**
 * Real Spring Boot 4.2 executable trap proofs for OAuth2 Resource Server / JWT (`BT-OAUTH2-001`, `LIVE-OAUTH2-001`):
 * 1. Missing `spring-boot-starter-security-oauth2-resource-server` leaves `spring.security.oauth2.resourceserver.*` orphaned.
 * 2. Custom `@Bean JwtDecoder` causes `JwtDecoderConfiguration` to back off, silently dropping YAML `jwk-set-uri` / `audiences` / `jws-algorithms`.
 * 3. Configuring `jwt.audiences` without `jwk-set-uri` / `issuer-uri` / `public-key-location` creates zero `JwtDecoder` beans silently.
 * 4. Custom `@Bean SecurityFilterChain` that forgets `.oauth2ResourceServer(...)` backs off `OAuth2ResourceServerWebSecurityAutoConfiguration` so `BearerTokenAuthenticationFilter` is never registered (`LIVE-OAUTH2-001`).
 * 5. Bare custom `@Bean JwtAuthenticationConverter` silently ignores `principal-claim-name` / `authorities-claim-name` / `authority-prefix` (`LIVE-OAUTH2-001`).
 * 6. Opaque token `client-id` without `introspection-uri` or custom `OpaqueTokenIntrospector` back-off.
 * 7. Zero false positives for valid Servlet JWT, Servlet Opaque Token, Reactive JWT, and custom `JwtDecoder` + converter-only YAML config.
 */
class OAuth2ResourceServerTrapTest {

    private val servletOAuth2Runner = WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                SecurityAutoConfiguration::class.java,
                ServletWebSecurityAutoConfiguration::class.java,
                OAuth2ResourceServerAutoConfiguration::class.java,
                OAuth2ResourceServerWebSecurityAutoConfiguration::class.java,
            ),
        )

    private val servletSecurityOnlyRunner = WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                SecurityAutoConfiguration::class.java,
                ServletWebSecurityAutoConfiguration::class.java,
            ),
        )

    private val reactiveOAuth2Runner = ReactiveWebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                SecurityAutoConfiguration::class.java,
                ReactiveWebSecurityAutoConfiguration::class.java,
                ReactiveOAuth2ResourceServerAutoConfiguration::class.java,
                ReactiveOAuth2ResourceServerWebSecurityAutoConfiguration::class.java,
            ),
        )

    @Configuration(proxyBeanMethods = false)
    class CustomJwtDecoderConfig {
        @Bean
        fun customJwtDecoder(): JwtDecoder = JwtDecoder { token ->
            Jwt.withTokenValue(token)
                .header("alg", "none")
                .claim("sub", "custom-user")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build()
        }
    }

    @Configuration(proxyBeanMethods = false)
    class CustomReactiveJwtDecoderConfig {
        @Bean
        fun customReactiveJwtDecoder(): ReactiveJwtDecoder = ReactiveJwtDecoder { token ->
            Mono.just(
                Jwt.withTokenValue(token)
                    .header("alg", "none")
                    .claim("sub", "custom-reactive-user")
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(60))
                    .build(),
            )
        }
    }

    @Configuration(proxyBeanMethods = false)
    class CustomSecurityChainForgettingOAuth2Config {
        @Bean
        fun customSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
            http.authorizeHttpRequests { it.anyRequest().authenticated() }.build()
    }

    @Configuration(proxyBeanMethods = false)
    class CustomSecurityChainWithOAuth2JwtConfig {
        @Bean
        fun customSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
            http.authorizeHttpRequests { it.anyRequest().authenticated() }
                .oauth2ResourceServer { oauth2 -> oauth2.jwt(Customizer.withDefaults()) }
                .build()
    }

    @Configuration(proxyBeanMethods = false)
    class BareCustomJwtConverterConfig {
        @Bean
        fun customJwtAuthenticationConverter(): JwtAuthenticationConverter = JwtAuthenticationConverter()
    }

    @Test
    fun `BT-OAUTH2-001 and LIVE-OAUTH2-001 catch missing spring-boot-starter-security-oauth2-resource-server`() {
        servletSecurityOnlyRunner
            .withPropertyValues(
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://idp.example.com/.well-known/jwks.json",
                "spring.security.oauth2.resourceserver.jwt.audiences=orders-api",
            )
            .run { context ->
                assertThat(context.getBeansOfType(JwtDecoder::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OAUTH2-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring-boot-starter-security-oauth2-resource-server")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OAUTH2-001")
                    .hasMessageContaining("JwtDecoder")
            }
    }

    @Test
    fun `BT-OAUTH2-001 catches custom JwtDecoder bean silently killing spring security oauth2 resourceserver jwt settings`() {
        servletOAuth2Runner
            .withUserConfiguration(CustomJwtDecoderConfig::class.java)
            .withPropertyValues(
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://idp.example.com/.well-known/jwks.json",
                "spring.security.oauth2.resourceserver.jwt.audiences=orders-api",
                "spring.security.oauth2.resourceserver.jwt.authorities-claim-name=roles",
            )
            .run { context ->
                assertThat(context).hasSingleBean(JwtDecoder::class.java)

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OAUTH2-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customJwtDecoder")
            }
    }

    @Test
    fun `BT-OAUTH2-001 and LIVE-OAUTH2-001 catch audiences configured without jwk-set-uri or issuer-uri`() {
        servletOAuth2Runner
            .withPropertyValues(
                "spring.security.oauth2.resourceserver.jwt.audiences=orders-api",
                "spring.security.oauth2.resourceserver.jwt.jws-algorithms=RS512",
            )
            .run { context ->
                // JwtDecoderConfiguration matches at class level, yet ZERO @Bean methods match and zero JwtDecoder beans exist!
                assertThat(context.getBeansOfType(JwtDecoder::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OAUTH2-001")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OAUTH2-001")
                    .hasMessageContaining("JwtDecoder")
            }
    }

    @Test
    fun `LIVE-OAUTH2-001 catches custom SecurityFilterChain forgetting oauth2ResourceServer while passing when wired`() {
        servletOAuth2Runner
            .withUserConfiguration(CustomSecurityChainForgettingOAuth2Config::class.java)
            .withPropertyValues(
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://idp.example.com/.well-known/jwks.json",
            )
            .run { context ->
                // Trap proof: JwtDecoder IS created and BT-OAUTH2-001 passes, yet BearerTokenAuthenticationFilter is missing!
                assertThat(context).hasSingleBean(JwtDecoder::class.java)
                BootTruthAssertions.verify(context).assertNoOrphanedProperties()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OAUTH2-001")
                    .hasMessageContaining("BearerTokenAuthenticationFilter")
            }

        servletOAuth2Runner
            .withUserConfiguration(CustomSecurityChainWithOAuth2JwtConfig::class.java)
            .withPropertyValues(
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://idp.example.com/.well-known/jwks.json",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }

    @Test
    fun `LIVE-OAUTH2-001 catches bare custom JwtAuthenticationConverter shadowing YAML claim settings and passes with Boot auto-configured converter`() {
        val props = arrayOf(
            "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://idp.example.com/.well-known/jwks.json",
            "spring.security.oauth2.resourceserver.jwt.principal-claim-name=email",
            "spring.security.oauth2.resourceserver.jwt.authorities-claim-name=roles",
            "spring.security.oauth2.resourceserver.jwt.authority-prefix=ROLE_",
            "spring.security.oauth2.resourceserver.jwt.authorities-claim-delimiter=,",
        )

        servletOAuth2Runner
            .withUserConfiguration(BareCustomJwtConverterConfig::class.java)
            .withPropertyValues(*props)
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OAUTH2-001")
                    .hasMessageContaining("principal-claim-name")
                    .hasMessageContaining("authorities-claim-name")
            }

        servletOAuth2Runner
            .withPropertyValues(*props)
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("JwtDecoderConfiguration#jwtDecoderByJwkKeySetUri")
            }
    }

    @Test
    fun `BT-OAUTH2-001 and LIVE-OAUTH2-001 catch opaque token missing introspection-uri and pass when configured`() {
        servletOAuth2Runner
            .withPropertyValues(
                "spring.security.oauth2.resourceserver.opaquetoken.client-id=billing-svc",
                "spring.security.oauth2.resourceserver.opaquetoken.client-secret=super-secret",
            )
            .run { context ->
                assertThat(context.getBeansOfType(OpaqueTokenIntrospector::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OAUTH2-001")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-OAUTH2-001")
                    .hasMessageContaining("OpaqueTokenIntrospector")
            }

        servletOAuth2Runner
            .withPropertyValues(
                "spring.security.oauth2.resourceserver.opaquetoken.introspection-uri=https://idp.example.com/oauth2/introspect",
                "spring.security.oauth2.resourceserver.opaquetoken.client-id=billing-svc",
                "spring.security.oauth2.resourceserver.opaquetoken.client-secret=super-secret",
            )
            .run { context ->
                assertThat(context).hasSingleBean(OpaqueTokenIntrospector::class.java)
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("OpaqueTokenIntrospectionConfiguration#opaqueTokenIntrospector")
            }
    }

    @Test
    fun `Reactive OAuth2 Resource Server catches custom ReactiveJwtDecoder back-off and passes cleanly when auto-configured`() {
        reactiveOAuth2Runner
            .withUserConfiguration(CustomReactiveJwtDecoderConfig::class.java)
            .withPropertyValues(
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://idp.example.com/.well-known/jwks.json",
                "spring.security.oauth2.resourceserver.jwt.audiences=reactive-api",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-OAUTH2-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customReactiveJwtDecoder")
            }

        reactiveOAuth2Runner
            .withPropertyValues(
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://idp.example.com/.well-known/jwks.json",
                "spring.security.oauth2.resourceserver.jwt.principal-claim-name=email",
                "spring.security.oauth2.resourceserver.jwt.authorities-claim-name=roles",
                "spring.security.oauth2.resourceserver.jwt.authority-prefix=ROLE_",
            )
            .run { context ->
                assertThat(context).hasSingleBean(ReactiveJwtDecoder::class.java)
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("ReactiveJwtDecoderConfiguration#reactiveJwtDecoderByJwkKeySetUri")
            }
    }

    @Test
    fun `zero false positives when custom JwtDecoder is intentionally paired with only Boot-managed converter properties`() {
        servletOAuth2Runner
            .withUserConfiguration(CustomJwtDecoderConfig::class.java)
            .withPropertyValues(
                "spring.security.oauth2.resourceserver.jwt.authorities-claim-name=roles",
                "spring.security.oauth2.resourceserver.jwt.authority-prefix=ROLE_",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }
}
