package eu.grupavii.boottruth.core

import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.ResolvableType
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import org.springframework.util.ClassUtils
import java.time.Duration

internal object OAuth2ResourceServerLiveCheckHelper {

    private const val JWT_DECODER_REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-security-oauth2-resource-server, configure jwk-set-uri / issuer-uri / public-key-location, or customize via JwkSetUriJwtDecoderBuilderCustomizer."

    private const val JWT_CONVERTER_REMEDIATION =
        "Remove any custom JwtAuthenticationConverter / ReactiveJwtAuthenticationConverter bean shadowing spring.security.oauth2.resourceserver.jwt.* claim/prefix settings, or apply those settings explicitly on your custom converter."

    private const val OPAQUE_TOKEN_REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-security-oauth2-resource-server and configure spring.security.oauth2.resourceserver.opaquetoken.introspection-uri alongside client-id/client-secret."

    private const val FILTER_CHAIN_REMEDIATION =
        "Enable .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults())) (or .opaqueToken(...)) in your custom SecurityFilterChain bean, or remove the custom chain so OAuth2ResourceServerWebSecurityAutoConfiguration wires BearerTokenAuthenticationFilter."

    private val JWT_DECODER_PREFIXES = arrayOf(
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
        "spring.security.oauth2.resourceserver.jwt.issuer-uri",
        "spring.security.oauth2.resourceserver.jwt.public-key-location",
        "spring.security.oauth2.resourceserver.jwt.jws-algorithms",
        "spring.security.oauth2.resourceserver.jwt.jws-algorithm",
        "spring.security.oauth2.resourceserver.jwt.audiences",
    )

    private val JWT_CONVERTER_PREFIXES = arrayOf(
        "spring.security.oauth2.resourceserver.jwt.authorities-claim-name",
        "spring.security.oauth2.resourceserver.jwt.authority-prefix",
        "spring.security.oauth2.resourceserver.jwt.authorities-claim-delimiter",
        "spring.security.oauth2.resourceserver.jwt.authorities-claim-expressions",
        "spring.security.oauth2.resourceserver.jwt.principal-claim-name",
    )

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val violations = mutableListOf<LiveVerificationViolation>()
        val cl = context.classLoader
        val isReactiveWebContext = isReactiveWebApplication(context)
        val isServletWebContext = isServletWebApplication(context)

        val hasJwtDecoderConfig = BuiltInLiveChecks.hasAnyPrefix(configured, *JWT_DECODER_PREFIXES)
        val hasJwtConverterConfig = BuiltInLiveChecks.hasAnyPrefix(configured, *JWT_CONVERTER_PREFIXES)
        val hasOpaqueTokenConfig = BuiltInLiveChecks.hasAnyPrefix(
            configured,
            "spring.security.oauth2.resourceserver.opaquetoken",
        )

        if (hasJwtDecoderConfig) {
            verifyJwtDecoderPresence(
                checkId, severity, context, cl, isServletWebContext, isReactiveWebContext, violations,
            )
        }

        if (hasOpaqueTokenConfig) {
            verifyOpaqueTokenPresence(
                checkId, severity, context, cl, isServletWebContext, isReactiveWebContext, violations,
            )
        }

        if (hasJwtConverterConfig) {
            verifyJwtConverter(
                checkId, severity, context, cl, configured, isServletWebContext, isReactiveWebContext, violations,
            )
        }

        // Catch the #1 real-world Spring Security OAuth2 trap: custom @Bean SecurityFilterChain
        // silently backing off OAuth2ResourceServerWebSecurityAutoConfiguration without enabling
        // .oauth2ResourceServer(...) (so BearerTokenAuthenticationFilter is never wired).
        if (ClassUtils.isPresent("org.springframework.security.web.SecurityFilterChain", cl) &&
            ClassUtils.isPresent(
                "org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter",
                cl,
            )
        ) {
            OAuth2ResourceServerServletHelper.verifyBearerFilterWired(checkId, severity, context, violations)
        }

        return violations
    }

    private fun verifyJwtDecoderPresence(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        cl: ClassLoader?,
        isServletWebContext: Boolean,
        isReactiveWebContext: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val servletDecoders = beanCount(context, cl, "org.springframework.security.oauth2.jwt.JwtDecoder")
        val reactiveDecoders = beanCount(context, cl, "org.springframework.security.oauth2.jwt.ReactiveJwtDecoder")

        if (isReactiveWebContext && !isServletWebContext) {
            if (reactiveDecoders == 0) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                    expectedValue = ">= 1 ReactiveJwtDecoder bean",
                    actualValue = "0 ReactiveJwtDecoder beans",
                    beanName = null,
                    description = "spring.security.oauth2.resourceserver.jwt.* properties are configured in a reactive web context, but zero ReactiveJwtDecoder beans exist in the live ApplicationContext.",
                    remediation = JWT_DECODER_REMEDIATION,
                    severity = severity,
                )
            }
            return
        }

        if (isServletWebContext) {
            if (servletDecoders == 0) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                    expectedValue = ">= 1 JwtDecoder bean",
                    actualValue = "0 JwtDecoder beans",
                    beanName = null,
                    description = "spring.security.oauth2.resourceserver.jwt.* properties are configured in a servlet web context, but zero JwtDecoder beans exist in the live ApplicationContext.",
                    remediation = JWT_DECODER_REMEDIATION,
                    severity = severity,
                )
            }
            return
        }

        if (servletDecoders + reactiveDecoders == 0) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                expectedValue = ">= 1 JwtDecoder or ReactiveJwtDecoder bean",
                actualValue = "0 JWT decoder beans",
                beanName = null,
                description = "spring.security.oauth2.resourceserver.jwt.* properties are configured, but zero JwtDecoder / ReactiveJwtDecoder beans exist in the live ApplicationContext.",
                remediation = JWT_DECODER_REMEDIATION,
                severity = severity,
            )
        }
    }

    private fun verifyOpaqueTokenPresence(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        cl: ClassLoader?,
        isServletWebContext: Boolean,
        isReactiveWebContext: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val servletIntrospectors = beanCount(
            context,
            cl,
            "org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector",
        )
        val reactiveIntrospectors = beanCount(
            context,
            cl,
            "org.springframework.security.oauth2.server.resource.introspection.ReactiveOpaqueTokenIntrospector",
        )

        if (isReactiveWebContext && !isServletWebContext) {
            if (reactiveIntrospectors == 0) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.resourceserver.opaquetoken.*",
                    expectedValue = ">= 1 ReactiveOpaqueTokenIntrospector bean",
                    actualValue = "0 ReactiveOpaqueTokenIntrospector beans",
                    beanName = null,
                    description = "spring.security.oauth2.resourceserver.opaquetoken.* properties are configured in a reactive web context, but zero ReactiveOpaqueTokenIntrospector beans exist.",
                    remediation = OPAQUE_TOKEN_REMEDIATION,
                    severity = severity,
                )
            }
            return
        }

        if (isServletWebContext) {
            if (servletIntrospectors == 0) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.resourceserver.opaquetoken.*",
                    expectedValue = ">= 1 OpaqueTokenIntrospector bean",
                    actualValue = "0 OpaqueTokenIntrospector beans",
                    beanName = null,
                    description = "spring.security.oauth2.resourceserver.opaquetoken.* properties are configured in a servlet web context, but zero OpaqueTokenIntrospector beans exist.",
                    remediation = OPAQUE_TOKEN_REMEDIATION,
                    severity = severity,
                )
            }
            return
        }

        if (servletIntrospectors + reactiveIntrospectors == 0) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.opaquetoken.*",
                expectedValue = ">= 1 OpaqueTokenIntrospector or ReactiveOpaqueTokenIntrospector bean",
                actualValue = "0 opaque token introspector beans",
                beanName = null,
                description = "spring.security.oauth2.resourceserver.opaquetoken.* properties are configured, but zero OpaqueTokenIntrospector / ReactiveOpaqueTokenIntrospector beans exist.",
                remediation = OPAQUE_TOKEN_REMEDIATION,
                severity = severity,
            )
        }
    }

    private fun verifyJwtConverter(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        cl: ClassLoader?,
        configured: Set<String>,
        isServletWebContext: Boolean,
        isReactiveWebContext: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val env = context.environment
        val principalClaim = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.security.oauth2.resourceserver.jwt.principal-claim-name",
        )?.trim()?.takeIf { it.isNotEmpty() }
        val authoritiesClaim = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.security.oauth2.resourceserver.jwt.authorities-claim-name",
        )?.trim()?.takeIf { it.isNotEmpty() }
        val authorityPrefix = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.security.oauth2.resourceserver.jwt.authority-prefix",
        )
        val authoritiesDelimiter = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.security.oauth2.resourceserver.jwt.authorities-claim-delimiter",
        )?.takeIf { it.isNotEmpty() }
        val hasExpressions = BuiltInLiveChecks.hasAnyPrefix(
            configured,
            "spring.security.oauth2.resourceserver.jwt.authorities-claim-expressions",
        )

        val hasServletConverterApi = ClassUtils.isPresent(
            "org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter",
            cl,
        ) && ClassUtils.isPresent("org.springframework.security.oauth2.jwt.Jwt", cl)
        val hasReactiveConverterApi = ClassUtils.isPresent(
            "org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter",
            cl,
        ) && ClassUtils.isPresent("org.springframework.security.oauth2.jwt.Jwt", cl) &&
            ClassUtils.isPresent("reactor.core.publisher.Mono", cl)

        if (isReactiveWebContext && !isServletWebContext) {
            if (hasReactiveConverterApi) {
                OAuth2ResourceServerReactiveHelper.verifyReactiveJwtConverter(
                    checkId, severity, context, principalClaim, authoritiesClaim, authorityPrefix,
                    authoritiesDelimiter, hasExpressions, violations,
                )
            }
            return
        }

        if (isServletWebContext) {
            if (hasServletConverterApi) {
                OAuth2ResourceServerServletHelper.verifyServletJwtConverter(
                    checkId, severity, context, principalClaim, authoritiesClaim, authorityPrefix,
                    authoritiesDelimiter, hasExpressions, violations,
                )
            }
            return
        }

        val servletCount = if (hasServletConverterApi) {
            beanCount(context, cl, "org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter")
        } else {
            0
        }
        val reactiveCount = if (hasReactiveConverterApi) {
            beanCount(context, cl, "org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter")
        } else {
            0
        }

        if (servletCount > 0) {
            OAuth2ResourceServerServletHelper.verifyServletJwtConverter(
                checkId, severity, context, principalClaim, authoritiesClaim, authorityPrefix,
                authoritiesDelimiter, hasExpressions, violations,
            )
        } else if (reactiveCount > 0) {
            OAuth2ResourceServerReactiveHelper.verifyReactiveJwtConverter(
                checkId, severity, context, principalClaim, authoritiesClaim, authorityPrefix,
                authoritiesDelimiter, hasExpressions, violations,
            )
        } else if (hasServletConverterApi || hasReactiveConverterApi) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                expectedValue = ">= 1 JwtAuthenticationConverter or ReactiveJwtAuthenticationConverter bean",
                actualValue = "0 JWT converter beans",
                beanName = null,
                description = "JWT claim/authority converter properties are configured under spring.security.oauth2.resourceserver.jwt.*, but zero JwtAuthenticationConverter / ReactiveJwtAuthenticationConverter beans exist.",
                remediation = JWT_CONVERTER_REMEDIATION,
                severity = severity,
            )
        }
    }

    internal fun checkConvertedToken(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        principalName: String?,
        authorities: Set<String>,
        principalClaim: String?,
        authoritiesClaim: String?,
        authorityPrefix: String?,
        authoritiesDelimiter: String?,
        hasExpressions: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        if (principalClaim != null && principalName != "boot-truth-probe-principal") {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.jwt.principal-claim-name",
                expectedValue = "principal from claim '$principalClaim'",
                actualValue = "principal='$principalName'",
                beanName = beanName,
                description = "Configured spring.security.oauth2.resourceserver.jwt.principal-claim-name=$principalClaim was not applied to live JWT converter '$beanName' (resolved principal='$principalName').",
                remediation = JWT_CONVERTER_REMEDIATION,
                severity = severity,
            )
        }

        if (!hasExpressions && (authoritiesClaim != null || authorityPrefix != null || authoritiesDelimiter != null)) {
            val effectivePrefix = authorityPrefix ?: "SCOPE_"
            val expectedAuthority = "${effectivePrefix}boottruth_a"
            val expectedSecond = "${effectivePrefix}boottruth_b"
            if (expectedAuthority !in authorities || (authoritiesDelimiter != null && expectedSecond !in authorities)) {
                val propertyKey = when {
                    authoritiesClaim != null -> "spring.security.oauth2.resourceserver.jwt.authorities-claim-name"
                    authorityPrefix != null -> "spring.security.oauth2.resourceserver.jwt.authority-prefix"
                    else -> "spring.security.oauth2.resourceserver.jwt.authorities-claim-delimiter"
                }
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = propertyKey,
                    expectedValue = "authorities containing '$expectedAuthority' and '$expectedSecond'",
                    actualValue = "authorities=$authorities",
                    beanName = beanName,
                    description = "Configured JWT authority mapping under spring.security.oauth2.resourceserver.jwt.* was not applied to live JWT converter '$beanName' (actual authorities: $authorities).",
                    remediation = JWT_CONVERTER_REMEDIATION,
                    severity = severity,
                )
            }
        }
    }

    private fun isServletWebApplication(context: ConfigurableApplicationContext): Boolean {
        val cl = context.classLoader
        return isInstanceOf(context, cl, "org.springframework.web.context.WebApplicationContext")
    }

    private fun isReactiveWebApplication(context: ConfigurableApplicationContext): Boolean {
        val cl = context.classLoader
        return isInstanceOf(context, cl, "org.springframework.boot.web.context.reactive.ReactiveWebApplicationContext") ||
            isInstanceOf(context, cl, "org.springframework.boot.web.reactive.context.ReactiveWebApplicationContext")
    }

    private fun isInstanceOf(instance: Any, cl: ClassLoader?, className: String): Boolean =
        try {
            ClassUtils.isPresent(className, cl) && ClassUtils.forName(className, cl).isInstance(instance)
        } catch (_: Throwable) {
            false
        }

    private fun beanCount(context: ConfigurableApplicationContext, cl: ClassLoader?, className: String): Int =
        try {
            if (!ClassUtils.isPresent(className, cl)) {
                0
            } else {
                context.getBeanNamesForType(ClassUtils.forName(className, cl)).size
            }
        } catch (_: Throwable) {
            0
        }

    internal const val FILTER_REMEDIATION = FILTER_CHAIN_REMEDIATION
    internal const val CONVERTER_REMEDIATION = JWT_CONVERTER_REMEDIATION
}

internal object OAuth2JwtProbeHelper {
    fun buildProbeJwt(
        principalClaim: String?,
        authoritiesClaim: String?,
        authoritiesDelimiter: String?,
    ): Jwt {
        val now = java.time.Instant.now()
        val builder = Jwt.withTokenValue("boot-truth-probe-token")
            .header("alg", "none")
            .issuedAt(now)
            .expiresAt(now.plusSeconds(60))
            .claim("sub", "boot-truth-default-sub")
        if (principalClaim != null) {
            builder.claim(principalClaim, "boot-truth-probe-principal")
        }
        val targetAuthClaim = authoritiesClaim ?: "scope"
        val authValue: Any = if (authoritiesDelimiter != null) {
            "boottruth_a${authoritiesDelimiter}boottruth_b"
        } else if (authoritiesClaim != null) {
            listOf("boottruth_a", "boottruth_b")
        } else {
            "boottruth_a boottruth_b"
        }
        builder.claim(targetAuthClaim, authValue)
        return builder.build()
    }
}

internal object OAuth2ResourceServerServletHelper {
    fun verifyBearerFilterWired(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val chains = LiveCheckSupport.findActiveSingletons(context, SecurityFilterChain::class.java)
        if (chains.isEmpty()) return

        val hasBearerFilter = chains.values.any { chain ->
            chain.filters.any { filter -> filter is BearerTokenAuthenticationFilter }
        }
        if (!hasBearerFilter) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.*",
                expectedValue = ">= 1 SecurityFilterChain containing BearerTokenAuthenticationFilter",
                actualValue = "0 of ${chains.size} SecurityFilterChain bean(s) (${chains.keys.sorted().joinToString()}) wire BearerTokenAuthenticationFilter",
                beanName = chains.keys.sorted().firstOrNull(),
                description = "spring.security.oauth2.resourceserver.* is configured, but none of the ${chains.size} active SecurityFilterChain bean(s) registered BearerTokenAuthenticationFilter (a custom @Bean SecurityFilterChain caused OAuth2ResourceServerWebSecurityAutoConfiguration to back off without enabling .oauth2ResourceServer(...)).",
                remediation = OAuth2ResourceServerLiveCheckHelper.FILTER_REMEDIATION,
                severity = severity,
            )
        }
    }

    fun verifyServletJwtConverter(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        principalClaim: String?,
        authoritiesClaim: String?,
        authorityPrefix: String?,
        authoritiesDelimiter: String?,
        hasExpressions: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val converters = LiveCheckSupport.findActiveSingletons(context, JwtAuthenticationConverter::class.java)
        if (converters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                expectedValue = ">= 1 JwtAuthenticationConverter bean",
                actualValue = "0 JwtAuthenticationConverter beans",
                beanName = null,
                description = "JWT claim/authority converter properties are configured under spring.security.oauth2.resourceserver.jwt.*, but zero JwtAuthenticationConverter beans exist in the live ApplicationContext.",
                remediation = OAuth2ResourceServerLiveCheckHelper.CONVERTER_REMEDIATION,
                severity = severity,
            )
            return
        }

        val (beanName, converter) = converters.entries.first()
        val probeJwt = OAuth2JwtProbeHelper.buildProbeJwt(
            principalClaim = principalClaim,
            authoritiesClaim = authoritiesClaim,
            authoritiesDelimiter = authoritiesDelimiter,
        )
        val token = runCatching { converter.convert(probeJwt) }.getOrNull() ?: return
        OAuth2ResourceServerLiveCheckHelper.checkConvertedToken(
            checkId = checkId,
            severity = severity,
            beanName = beanName,
            principalName = token.name,
            authorities = token.authorities.mapNotNull { it.authority }.toSet(),
            principalClaim = principalClaim,
            authoritiesClaim = authoritiesClaim,
            authorityPrefix = authorityPrefix,
            authoritiesDelimiter = authoritiesDelimiter,
            hasExpressions = hasExpressions,
            violations = violations,
        )
    }
}

internal object OAuth2ResourceServerReactiveHelper {
    fun verifyReactiveJwtConverter(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        principalClaim: String?,
        authoritiesClaim: String?,
        authorityPrefix: String?,
        authoritiesDelimiter: String?,
        hasExpressions: Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val converters = LiveCheckSupport.findActiveSingletons(context, ReactiveJwtAuthenticationConverter::class.java)
        if (converters.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.security.oauth2.resourceserver.jwt.*",
                expectedValue = ">= 1 ReactiveJwtAuthenticationConverter bean",
                actualValue = "0 ReactiveJwtAuthenticationConverter beans",
                beanName = null,
                description = "JWT claim/authority converter properties are configured under spring.security.oauth2.resourceserver.jwt.*, but zero ReactiveJwtAuthenticationConverter beans exist in the live reactive ApplicationContext.",
                remediation = OAuth2ResourceServerLiveCheckHelper.CONVERTER_REMEDIATION,
                severity = severity,
            )
            return
        }

        val (beanName, converter) = converters.entries.first()
        val probeJwt = OAuth2JwtProbeHelper.buildProbeJwt(
            principalClaim = principalClaim,
            authoritiesClaim = authoritiesClaim,
            authoritiesDelimiter = authoritiesDelimiter,
        )
        val token = runCatching {
            LiveCheckSupport.runBlockingSafely { converter.convert(probeJwt).block(Duration.ofSeconds(2)) }
        }.getOrNull() ?: return
        OAuth2ResourceServerLiveCheckHelper.checkConvertedToken(
            checkId = checkId,
            severity = severity,
            beanName = beanName,
            principalName = token.name,
            authorities = token.authorities.mapNotNull { it.authority }.toSet(),
            principalClaim = principalClaim,
            authoritiesClaim = authoritiesClaim,
            authorityPrefix = authorityPrefix,
            authoritiesDelimiter = authoritiesDelimiter,
            hasExpressions = hasExpressions,
            violations = violations,
        )
    }
}

internal object OAuth2ClientLiveCheckHelper {

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-security-oauth2-client, verify spring.security.oauth2.client.registration.<id>.* entries are defined, and remove custom ClientRegistrationRepository / ReactiveClientRegistrationRepository beans that shadow YAML registrations (or load all configured registrations explicitly)."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val cl = context.classLoader
        val servletRepos = if (ClassUtils.isPresent(
                "org.springframework.security.oauth2.client.registration.ClientRegistrationRepository",
                cl,
            )
        ) {
            LiveCheckSupport.findActiveSingletons(context, ClientRegistrationRepository::class.java)
        } else {
            emptyMap()
        }

        val hasReactiveRepoApi = ClassUtils.isPresent("reactor.core.publisher.Mono", cl) &&
            ClassUtils.isPresent(
                "org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository",
                cl,
            )
        val reactiveRepos = if (hasReactiveRepoApi) {
            OAuth2ClientReactiveHelper.findRepositories(context)
        } else {
            emptyMap()
        }

        if (servletRepos.isEmpty() && reactiveRepos.isEmpty()) {
            return listOf(
                LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.client.*",
                    expectedValue = ">= 1 ClientRegistrationRepository or ReactiveClientRegistrationRepository bean",
                    actualValue = "0 OAuth2 client registration repository beans",
                    beanName = null,
                    description = "spring.security.oauth2.client.* properties are configured, but zero ClientRegistrationRepository / ReactiveClientRegistrationRepository beans exist in the live ApplicationContext.",
                    remediation = REMEDIATION,
                    severity = severity,
                ),
            )
        }

        val registrationsMap: Map<String, Map<String, String>> = bindRegistrationProperties(context.environment)
        if (registrationsMap.isEmpty()) {
            return emptyList()
        }

        val violations = mutableListOf<LiveVerificationViolation>()
        val repoName: String
        val lookup: (String) -> ClientRegistration?

        if (servletRepos.isNotEmpty()) {
            val (name, repo) = selectPrimaryRepo(context, servletRepos, ClientRegistrationRepository::class.java)
            repoName = name
            lookup = { id -> runCatching { repo.findByRegistrationId(id) }.getOrNull() }
        } else {
            val (name, resolver) = OAuth2ClientReactiveHelper.selectPrimaryLookup(context, reactiveRepos)
            repoName = name
            lookup = resolver
        }

        for ((registrationId, props) in registrationsMap) {
            val live = lookup(registrationId)
            if (live == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.client.registration.$registrationId",
                    expectedValue = "ClientRegistration '$registrationId' present in live repository",
                    actualValue = "null (missing from '$repoName')",
                    beanName = repoName,
                    description = "Configured OAuth2 client registration '$registrationId' is missing from live repository '$repoName' (e.g., custom repository bean shadowed spring.security.oauth2.client.registration.*).",
                    remediation = REMEDIATION,
                    severity = severity,
                )
                continue
            }

            val expectedClientId = findNormalized(props, "client-id")
            if (expectedClientId != null && live.clientId != expectedClientId) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.client.registration.$registrationId.client-id",
                    expectedValue = expectedClientId,
                    actualValue = live.clientId,
                    beanName = repoName,
                    description = "Live ClientRegistration '$registrationId' in '$repoName' has clientId='${live.clientId}' instead of configured '$expectedClientId'.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }

            val expectedGrantType = findNormalized(props, "authorization-grant-type")
            val actualGrantType = live.authorizationGrantType.value
            if (expectedGrantType != null && actualGrantType != expectedGrantType) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.client.registration.$registrationId.authorization-grant-type",
                    expectedValue = expectedGrantType,
                    actualValue = actualGrantType,
                    beanName = repoName,
                    description = "Live ClientRegistration '$registrationId' in '$repoName' has authorizationGrantType='$actualGrantType' instead of configured '$expectedGrantType'.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }

            val expectedRedirectUri = findNormalized(props, "redirect-uri")
            if (expectedRedirectUri != null && live.redirectUri != expectedRedirectUri) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.security.oauth2.client.registration.$registrationId.redirect-uri",
                    expectedValue = expectedRedirectUri,
                    actualValue = live.redirectUri ?: "null",
                    beanName = repoName,
                    description = "Live ClientRegistration '$registrationId' in '$repoName' has redirectUri='${live.redirectUri}' instead of configured '$expectedRedirectUri'.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        return violations
    }

    private fun bindRegistrationProperties(environment: ConfigurableEnvironment): Map<String, Map<String, String>> {
        val innerMapType = ResolvableType.forClassWithGenerics(
            Map::class.java,
            String::class.java,
            Any::class.java,
        )
        val outerMapType = ResolvableType.forClassWithGenerics(
            Map::class.java,
            ResolvableType.forClass(String::class.java),
            innerMapType,
        )
        val raw: Map<String, Map<String, Any>> = runCatching {
            Binder.get(environment)
                .bind(
                    "spring.security.oauth2.client.registration",
                    Bindable.of<Map<String, Map<String, Any>>>(outerMapType),
                )
                .orElse(emptyMap())
        }.getOrNull() ?: emptyMap()

        val allowedKeys = setOf("clientid", "authorizationgranttype", "redirecturi")
        val result = linkedMapOf<String, Map<String, String>>()
        for ((regId, entry) in raw) {
            if (regId.isBlank()) continue
            val stringProps = linkedMapOf<String, String>()
            for ((k, v) in entry) {
                val keyStr = k.trim().takeIf { it.isNotEmpty() } ?: continue
                if (OrphanedPropertyGuard.normalizeKey(keyStr) !in allowedKeys) continue
                val valStr = v.toString().trim().takeIf { it.isNotEmpty() } ?: continue
                stringProps[keyStr] = valStr
            }
            if (entry.isNotEmpty()) {
                result[regId] = stringProps
            }
        }
        return result
    }

    private fun findNormalized(props: Map<String, String>, canonicalKey: String): String? {
        val target = OrphanedPropertyGuard.normalizeKey(canonicalKey)
        return props.entries.firstOrNull { (k, _) ->
            OrphanedPropertyGuard.normalizeKey(k) == target
        }?.value
    }

    private fun <T : Any> selectPrimaryRepo(
        context: ConfigurableApplicationContext,
        repos: Map<String, T>,
        type: Class<T>,
    ): Pair<String, T> {
        if (repos.size == 1) {
            val entry = repos.entries.single()
            return entry.key to entry.value
        }
        val primary = runCatching { context.getBean(type) }.getOrNull()
        if (primary != null) {
            val name = repos.entries.firstOrNull { it.value === primary }?.key ?: repos.keys.first()
            return name to primary
        }
        val first = repos.entries.first()
        return first.key to first.value
    }
}

internal object OAuth2ClientReactiveHelper {
    fun findRepositories(context: ConfigurableApplicationContext): Map<String, ReactiveClientRegistrationRepository> =
        LiveCheckSupport.findActiveSingletons(context, ReactiveClientRegistrationRepository::class.java)

    fun selectPrimaryLookup(
        context: ConfigurableApplicationContext,
        repos: Map<String, ReactiveClientRegistrationRepository>,
    ): Pair<String, (String) -> ClientRegistration?> {
        val (name, repo) = if (repos.size == 1) {
            val entry = repos.entries.single()
            entry.key to entry.value
        } else {
            val primary = runCatching {
                context.getBean(ReactiveClientRegistrationRepository::class.java)
            }.getOrNull()
            if (primary != null) {
                val matchedName = repos.entries.firstOrNull { it.value === primary }?.key ?: repos.keys.first()
                matchedName to primary
            } else {
                val first = repos.entries.first()
                first.key to first.value
            }
        }
        return name to { id ->
            runCatching {
                LiveCheckSupport.runBlockingSafely { repo.findByRegistrationId(id).block(Duration.ofSeconds(2)) }
            }.getOrNull()
        }
    }
}

