package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.web.SecurityFilterChain

/**
 * Trap proof:
 * 1. Shared servlet security configurations (`@ConditionalOnWebApplication(type = SERVLET)`)
 *    silently skip inside reactive WebFlux contexts.
 * 2. Spring Boot 4 split `SecurityAutoConfiguration` into `SecurityAutoConfiguration`,
 *    `ServletWebSecurityAutoConfiguration`, and `UserDetailsServiceAutoConfiguration` —
 *    so copying a Boot 3 `exclude = SecurityAutoConfiguration` leaves the servlet chain active!
 */
class SecurityServletVsReactiveTrapTest {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    class SharedServletSecurityStarterConfig {
        @Bean
        fun customServletSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
            http.authorizeHttpRequests { it.anyRequest().authenticated() }.build()
    }

    @Test
    fun `ServletWebSecurityAutoConfiguration and servlet security starter silently skip in REACTIVE WebFlux context`() {
        ReactiveWebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    SecurityAutoConfiguration::class.java,
                    UserDetailsServiceAutoConfiguration::class.java,
                    ServletWebSecurityAutoConfiguration::class.java,
                ),
            )
            .withPropertyValues("spring.security.user.name=admin")
            .withUserConfiguration(SharedServletSecurityStarterConfig::class.java)
            .run { context ->
                // No servlet SecurityFilterChain registered — silently skipped!
                assertThat(context).doesNotHaveBean(SecurityFilterChain::class.java)
                BootTruthAssertions.verify(context)
                    .assertAutoConfigMatched("SecurityAutoConfiguration")
                    .assertAutoConfigBackedOff("ServletWebSecurityAutoConfiguration")

                org.assertj.core.api.Assertions.assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-SEC-001")

                org.assertj.core.api.Assertions.assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertSecurityFilterChainPresent()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("SecurityFilterChain")
            }
    }

    @Test
    fun `ServletWebSecurityAutoConfiguration activates in SERVLET context and backs off cleanly on custom chain`() {
        WebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    SecurityAutoConfiguration::class.java,
                    UserDetailsServiceAutoConfiguration::class.java,
                    ServletWebSecurityAutoConfiguration::class.java,
                ),
            )
            .run { context ->
                assertThat(context).hasSingleBean(SecurityFilterChain::class.java)
                BootTruthAssertions.verify(context)
                    .assertAutoConfigMatched("ServletWebSecurityAutoConfiguration")
                    .assertSecurityFilterChainPresent()
            }
    }

    @Test
    fun `Boot 3-to-4 migration trap 1 — excluding only SecurityAutoConfiguration breaks UserDetailsServiceAutoConfiguration with missing SecurityProperties`() {
        WebApplicationContextRunner()
            .withClassLoader(FilteredClassLoader("org.springframework.security.oauth2"))
            .withConfiguration(
                AutoConfigurations.of(
                    UserDetailsServiceAutoConfiguration::class.java,
                    ServletWebSecurityAutoConfiguration::class.java,
                ),
            )
            .run { context ->
                // In Spring Boot 4, SecurityProperties is registered by SecurityAutoConfiguration.
                // Excluding only SecurityAutoConfiguration while UserDetailsServiceAutoConfiguration stays active crashes startup.
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .hasMessageContaining("inMemoryUserDetailsManager")
                    .rootCause()
                    .hasMessageContaining("No qualifying bean of type 'org.springframework.boot.security.autoconfigure.SecurityProperties' available")
            }
    }

    @Test
    fun `Boot 3-to-4 migration trap 2 — excluding SecurityAutoConfiguration and UserDetailsServiceAutoConfiguration still leaves ServletWebSecurityAutoConfiguration active`() {
        WebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    ServletWebSecurityAutoConfiguration::class.java,
                ),
            )
            .run { context ->
                // Even with both SecurityAutoConfiguration and UserDetailsServiceAutoConfiguration excluded,
                // Spring Boot 4's ServletWebSecurityAutoConfiguration still wires the default SecurityFilterChain!
                assertThat(context).hasSingleBean(SecurityFilterChain::class.java)
                BootTruthAssertions.verify(context)
                    .assertAutoConfigMatched("ServletWebSecurityAutoConfiguration")
            }
    }
}
