package eu.grupavii.boottruth.core

import org.springframework.beans.BeansException
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.graphql.ExecutionGraphQlService
import org.springframework.graphql.execution.GraphQlSource
import org.springframework.util.ClassUtils

internal object GraphQlLiveCheckHelper {

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-graphql alongside a web/RSocket transport " +
            "(spring-boot-starter-webmvc, spring-boot-starter-webflux, or spring-boot-starter-rsocket), " +
            "ensure .graphqls schema files are present, migrate Boot 3 spring.graphql.path to " +
            "spring.graphql.http.path, and customize via GraphQlSourceBuilderCustomizer instead of defining a bare GraphQlSource."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val cl = context.classLoader
        val violations = mutableListOf<LiveVerificationViolation>()

        // 1. Detect removed Boot 3 spring.graphql.path on Spring Boot 4 (moved to spring.graphql.http.path)
        val isBoot4GraphQl = ClassUtils.isPresent(
            "org.springframework.boot.graphql.autoconfigure.GraphQlProperties",
            cl,
        )
        val legacyPath = BuiltInLiveChecks.resolveProperty(env, configured, "spring.graphql.path")
            ?.trim()?.takeIf { it.isNotEmpty() }
        val boot4HttpPath = BuiltInLiveChecks.resolveProperty(env, configured, "spring.graphql.http.path")
            ?.trim()?.takeIf { it.isNotEmpty() }
        if (isBoot4GraphQl && legacyPath != null && boot4HttpPath == null) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.graphql.path",
                expectedValue = "migrated to spring.graphql.http.path=$legacyPath",
                actualValue = "ignored in Spring Boot 4 (GraphQlProperties binds spring.graphql.http.path)",
                beanName = null,
                description = "Legacy Spring Boot 3 property 'spring.graphql.path=$legacyPath' is configured, but Spring Boot 4 moved the HTTP endpoint path to 'spring.graphql.http.path' — leaving '$legacyPath' silently ignored (endpoint stays at /graphql).",
                remediation = "Rename 'spring.graphql.path' to 'spring.graphql.http.path' in application.yml / environment configuration.",
                severity = severity,
            )
        }

        // 2. Verify live GraphQlSource and ExecutionGraphQlService beans exist
        val sources = LiveCheckSupport.findActiveSingletons(context, GraphQlSource::class.java)
        val services = LiveCheckSupport.findActiveSingletons(context, ExecutionGraphQlService::class.java)
        if (sources.isEmpty() && services.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.graphql.*",
                expectedValue = ">= 1 GraphQlSource / ExecutionGraphQlService bean",
                actualValue = "0 GraphQlSource beans (no GraphQL schema loaded or starter missing)",
                beanName = null,
                description = "spring.graphql.* properties are configured, but zero GraphQlSource / ExecutionGraphQlService beans exist in the live ApplicationContext.",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        // 3. Verify HTTP transport wiring when HTTP / GraphiQL (not explicitly disabled) / CORS properties are configured
        val graphiqlExplicitlyDisabledOnly =
            BuiltInLiveChecks.hasAnyPrefix(configured, "spring.graphql.graphiql") &&
                !BuiltInLiveChecks.hasAnyPrefix(configured, "spring.graphql.http", "spring.graphql.path", "spring.graphql.cors") &&
                BuiltInLiveChecks.resolveProperty(env, configured, "spring.graphql.graphiql.enabled")
                    ?.trim()?.equals("false", ignoreCase = true) == true
        val hasHttpProps = !graphiqlExplicitlyDisabledOnly && BuiltInLiveChecks.hasAnyPrefix(
            configured,
            "spring.graphql.http",
            "spring.graphql.path",
            "spring.graphql.graphiql",
            "spring.graphql.cors",
        )
        if (hasHttpProps) {
            val httpHandlerCount =
                LiveCheckSupport.countBeansOfClass(context, "org.springframework.graphql.server.webmvc.GraphQlHttpHandler") +
                    LiveCheckSupport.countBeansOfClass(context, "org.springframework.graphql.server.webflux.GraphQlHttpHandler")
            if (httpHandlerCount == 0) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = when {
                        BuiltInLiveChecks.hasAnyPrefix(configured, "spring.graphql.http") -> "spring.graphql.http.*"
                        BuiltInLiveChecks.hasAnyPrefix(configured, "spring.graphql.graphiql") -> "spring.graphql.graphiql.*"
                        else -> "spring.graphql.*"
                    },
                    expectedValue = ">= 1 GraphQlHttpHandler bean (Servlet or WebFlux)",
                    actualValue = "0 GraphQlHttpHandler beans (GraphQL HTTP endpoint inactive)",
                    beanName = null,
                    description = "GraphQL HTTP properties are configured, but zero GraphQlHttpHandler beans exist in the live ApplicationContext (Servlet WebMvc vs. Reactive WebFlux transport backed off or missing).",
                    remediation = "Ensure spring-boot-starter-webmvc or spring-boot-starter-webflux is on the classpath alongside spring-boot-starter-graphql and GraphQlWebMvcAutoConfiguration / GraphQlWebFluxAutoConfiguration is not excluded.",
                    severity = severity,
                )
            }
        }

        // 4. Verify WebSocket transport wiring when spring.graphql.websocket.* is configured
        if (BuiltInLiveChecks.hasAnyPrefix(configured, "spring.graphql.websocket")) {
            val wsHandlerCount =
                countBeans(context, "org.springframework.graphql.server.webmvc.GraphQlWebSocketHandler") +
                    countBeans(context, "org.springframework.graphql.server.webflux.GraphQlWebSocketHandler")
            if (wsHandlerCount == 0) {
                val wsPath = BuiltInLiveChecks.resolveProperty(env, configured, "spring.graphql.websocket.path")
                val reason = if (wsPath.isNullOrBlank()) {
                    "spring.graphql.websocket.path is not set (required by @ConditionalOnProperty)"
                } else {
                    "Servlet/WebFlux WebSocket transport backed off or spring-boot-starter-websocket is missing"
                }
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.graphql.websocket.*",
                    expectedValue = ">= 1 GraphQlWebSocketHandler bean (Servlet or WebFlux)",
                    actualValue = "0 GraphQlWebSocketHandler beans ($reason)",
                    beanName = null,
                    description = "spring.graphql.websocket.* properties are configured, but zero GraphQlWebSocketHandler beans exist in the live ApplicationContext ($reason).",
                    remediation = "Set spring.graphql.websocket.path (e.g. /graphql) and ensure spring-boot-starter-websocket (for Servlet) or spring-boot-starter-webflux (for Reactive) is on the classpath.",
                    severity = severity,
                )
            }
        }

        // 5. Verify RSocket transport wiring when spring.graphql.rsocket.* is configured
        if (BuiltInLiveChecks.hasAnyPrefix(configured, "spring.graphql.rsocket")) {
            val rsocketHandlerCount = countBeans(context, "org.springframework.graphql.server.GraphQlRSocketHandler")
            if (rsocketHandlerCount == 0) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.graphql.rsocket.*",
                    expectedValue = ">= 1 GraphQlRSocketHandler bean",
                    actualValue = "0 GraphQlRSocketHandler beans",
                    beanName = null,
                    description = "spring.graphql.rsocket.* properties are configured, but zero GraphQlRSocketHandler beans exist in the live ApplicationContext.",
                    remediation = "Ensure spring-boot-starter-rsocket is on the classpath alongside spring-boot-starter-graphql and spring.graphql.rsocket.mapping is configured.",
                    severity = severity,
                )
            }
        }

        // 6. Verify production security setting spring.graphql.schema.introspection.enabled=false via public GraphQL execute API
        val introspectionEnabled = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.graphql.schema.introspection.enabled",
        )?.trim()?.lowercase()?.toBooleanStrictOrNull()
        if (introspectionEnabled == false && sources.isNotEmpty()) {
            val (beanName, source) = LiveCheckSupport.selectPrimaryOrNull(context, sources, GraphQlSource::class.java)
                ?: return violations
            val probeResult = runCatching {
                source.graphQl().execute("{ __schema { queryType { name } } }")
            }.getOrNull()
            if (probeResult != null && probeResult.errors.isEmpty() && probeResult.getData<Any>() != null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.graphql.schema.introspection.enabled",
                    expectedValue = "false (introspection query rejected)",
                    actualValue = "true (introspection query succeeded on live GraphQlSource '$beanName')",
                    beanName = beanName,
                    description = "spring.graphql.schema.introspection.enabled=false is configured, but live GraphQlSource '$beanName' still allows __schema introspection queries (commonly caused by a custom @Bean GraphQlSource omitting NoIntrospectionGraphqlFieldVisibility).",
                    remediation = "Remove the custom GraphQlSource bean in favor of GraphQlSourceBuilderCustomizer, or configure NoIntrospectionGraphqlFieldVisibility on the custom GraphQLSchema.",
                    severity = severity,
                )
            }
        }

        return violations
    }

    private fun countBeans(context: ConfigurableApplicationContext, className: String): Int {
        val cl = context.classLoader
        if (!ClassUtils.isPresent(className, cl)) return 0
        return runCatching {
            val clazz = ClassUtils.forName(className, cl)
            context.getBeanNamesForType(clazz).size
        }.getOrDefault(0)
    }

    private fun selectPrimarySource(
        context: ConfigurableApplicationContext,
        beans: Map<String, GraphQlSource>,
    ): Pair<String, GraphQlSource> {
        if (beans.size == 1) {
            val only = beans.entries.first()
            return only.key to only.value
        }
        try {
            val primary = context.getBean(GraphQlSource::class.java)
            val matched = beans.entries.firstOrNull { it.value === primary }
            if (matched != null) return matched.key to matched.value
        } catch (_: BeansException) {
            // Multiple non-primary GraphQlSource beans
        }
        val first = beans.entries.first()
        return first.key to first.value
    }
}
