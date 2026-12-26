package eu.grupavii.boottruth.core

import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.boot.ssl.SslBundle
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.ConfigurableEnvironment
import java.util.Locale

internal object HttpClientLiveCheckHelper {

    private const val REMEDIATION =
        "Add spring-boot-starter-restclient / spring-boot-starter-webclient, migrate legacy spring.http.client.* / spring.http.reactiveclient.* properties to spring.http.clients.*, and customize clients via RestClientCustomizer, WebClientCustomizer, ClientHttpRequestFactoryBuilderCustomizer, or ClientHttpConnectorBuilderCustomizer instead of defining bare HttpClientSettings / RestClient.Builder / WebClient.Builder / ClientHttpRequestFactory / ClientHttpConnector beans."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val settingsBeans = LiveCheckSupport.findActiveSingletons(context, HttpClientSettings::class.java)
        val violations = mutableListOf<LiveVerificationViolation>()

        if (settingsBeans.isEmpty()) {
            val primaryKey = when {
                BuiltInLiveChecks.hasAnyPrefix(configured, "spring.http.clients") -> "spring.http.clients.*"
                BuiltInLiveChecks.hasAnyPrefix(configured, "spring.http.client") -> "spring.http.client.*"
                else -> "spring.http.reactiveclient.*"
            }
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = primaryKey,
                expectedValue = ">= 1 HttpClientSettings bean",
                actualValue = "0 HttpClientSettings beans",
                beanName = null,
                description = "HTTP client settings are configured under $primaryKey, but zero HttpClientSettings beans exist in the live ApplicationContext (in Spring Boot 4, spring-boot-starter-webmvc / webflux do not include spring-boot-starter-restclient / spring-boot-starter-webclient).",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        val (beanName, settings) = selectPrimarySettings(context, settingsBeans)

        val connectTimeout = resolveFirstWithKey(
            env,
            configured,
            "spring.http.clients.connect-timeout",
            "spring.http.client.connect-timeout",
            "spring.http.reactiveclient.connect-timeout",
        )
        if (connectTimeout != null) {
            val (key, rawVal) = connectTimeout
            val expectedMs = BuiltInLiveChecks.parseDurationMillis(rawVal)
            val actualMs = settings.connectTimeout()?.toMillis()
            if (expectedMs != null && actualMs != expectedMs) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = key,
                    expectedValue = "${expectedMs}ms",
                    actualValue = actualMs?.let { "${it}ms" } ?: "null (default/unbounded)",
                    beanName = beanName,
                    description = "Configured $key=$rawVal was not applied to live HttpClientSettings '$beanName' (observed connectTimeout=${actualMs?.let { "${it}ms" } ?: "null"})${legacyHint(key)}.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        val readTimeout = resolveFirstWithKey(
            env,
            configured,
            "spring.http.clients.read-timeout",
            "spring.http.client.read-timeout",
            "spring.http.reactiveclient.read-timeout",
        )
        if (readTimeout != null) {
            val (key, rawVal) = readTimeout
            val expectedMs = BuiltInLiveChecks.parseDurationMillis(rawVal)
            val actualMs = settings.readTimeout()?.toMillis()
            if (expectedMs != null && actualMs != expectedMs) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = key,
                    expectedValue = "${expectedMs}ms",
                    actualValue = actualMs?.let { "${it}ms" } ?: "null (default/unbounded)",
                    beanName = beanName,
                    description = "Configured $key=$rawVal was not applied to live HttpClientSettings '$beanName' (observed readTimeout=${actualMs?.let { "${it}ms" } ?: "null"})${legacyHint(key)}.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        val redirects = resolveFirstWithKey(
            env,
            configured,
            "spring.http.clients.redirects",
            "spring.http.client.redirects",
            "spring.http.reactiveclient.redirects",
        )
        if (redirects != null) {
            val (key, rawVal) = redirects
            val expectedToken = normalizeEnumToken(rawVal)
            val actualName = settings.redirects()?.name
            if (actualName == null || normalizeEnumToken(actualName) != expectedToken) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = key,
                    expectedValue = rawVal,
                    actualValue = actualName ?: "null (default)",
                    beanName = beanName,
                    description = "Configured $key=$rawVal was not applied to live HttpClientSettings '$beanName' (observed redirects=${actualName ?: "null"})${legacyHint(key)}.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        val cookieHandling = resolveFirstWithKey(
            env,
            configured,
            "spring.http.clients.cookie-handling",
        )
        if (cookieHandling != null) {
            val (key, rawVal) = cookieHandling
            val expectedToken = normalizeEnumToken(rawVal)
            val actualName = settings.cookieHandling()?.name
            if (actualName == null || normalizeEnumToken(actualName) != expectedToken) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = key,
                    expectedValue = rawVal,
                    actualValue = actualName ?: "null (default)",
                    beanName = beanName,
                    description = "Configured $key=$rawVal was not applied to live HttpClientSettings '$beanName' (observed cookieHandling=${actualName ?: "null"}).",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        val sslBundle = resolveFirstWithKey(
            env,
            configured,
            "spring.http.clients.ssl.bundle",
            "spring.http.client.ssl.bundle",
            "spring.http.reactiveclient.ssl.bundle",
        )
        if (sslBundle != null) {
            val (key, bundleName) = sslBundle
            if (settings.sslBundle() == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = key,
                    expectedValue = "non-null SslBundle '$bundleName' wired into HttpClientSettings",
                    actualValue = "null SslBundle",
                    beanName = beanName,
                    description = "Configured $key='$bundleName' was not applied to live HttpClientSettings '$beanName' (sslBundle is null)${legacyHint(key)}.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        // Check for custom @Bean RestClient.Builder / WebClient.Builder / ClientHttpRequestFactory / ClientHttpConnector
        // silently backing off Spring Boot's auto-configured wiring that applies HttpClientSettings & customizers.
        checkCustomClientBeanBackOffs(checkId, severity, context, violations)

        return violations
    }

    private fun checkCustomClientBeanBackOffs(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val report = runCatching { ConditionEvaluationReport.get(context.beanFactory) }.getOrNull() ?: return
        val watchedMethods = listOf(
            "RestClientAutoConfiguration#restClientBuilder" to "RestClient.Builder",
            "WebClientAutoConfiguration#webClientBuilder" to "WebClient.Builder",
            "ImperativeHttpClientAutoConfiguration#clientHttpRequestFactory" to "ClientHttpRequestFactory",
            "ReactiveHttpClientAutoConfiguration#clientHttpConnector" to "ClientHttpConnector",
        )
        for ((pattern, beanTypeLabel) in watchedMethods) {
            for ((source, outcomes) in report.conditionAndOutcomesBySource) {
                if (!outcomes.isFullMatch && OrphanedPropertyGuard.matchesSourceName(source, pattern)) {
                    val missingBeanReason = outcomes
                        .filter { !it.outcome.isMatch }
                        .mapNotNull { it.outcome.message }
                        .firstOrNull { msg ->
                            msg.contains("ConditionalOnMissingBean", ignoreCase = true) ||
                                msg.contains("found bean", ignoreCase = true)
                        }
                    if (missingBeanReason != null) {
                        violations += LiveVerificationViolation(
                            checkId = checkId,
                            propertyKey = "spring.http.clients.*",
                            expectedValue = "Auto-configured $pattern applying HttpClientSettings & customizers",
                            actualValue = "BACKED_OFF ($missingBeanReason)",
                            beanName = beanTypeLabel,
                            description = "spring.http.clients.* is configured, but $pattern backed off due to a custom @Bean $beanTypeLabel ($missingBeanReason), which can silently bypass auto-configured timeouts, SSL bundles, and RestClientCustomizer/WebClientCustomizer beans.",
                            remediation = REMEDIATION,
                            severity = severity,
                        )
                    }
                }
            }
        }
    }

    private fun resolveFirstWithKey(
        env: ConfigurableEnvironment,
        configured: Set<String>,
        vararg keys: String,
    ): Pair<String, String>? {
        for (key in keys) {
            val value = BuiltInLiveChecks.resolveProperty(env, configured, key)?.trim()?.takeIf { it.isNotEmpty() }
            if (value != null) return key to value
        }
        return null
    }

    private fun legacyHint(key: String): String =
        if (key.startsWith("spring.http.client.") || key.startsWith("spring.http.reactiveclient.")) {
            " (in Spring Boot 4, '$key' was replaced by 'spring.http.clients.*' and is no longer bound into HttpClientsProperties)"
        } else {
            ""
        }

    private fun normalizeEnumToken(raw: String): String =
        raw.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)

    private fun selectPrimarySettings(
        context: ConfigurableApplicationContext,
        beans: Map<String, HttpClientSettings>,
    ): Pair<String, HttpClientSettings> {
        if (beans.size == 1) {
            val entry = beans.entries.single()
            return entry.key to entry.value
        }
        val primary = runCatching { context.getBean(HttpClientSettings::class.java) }.getOrNull()
        if (primary != null) {
            val name = beans.entries.firstOrNull { it.value === primary }?.key ?: beans.keys.first()
            return name to primary
        }
        val first = beans.entries.first()
        return first.key to first.value
    }
}

