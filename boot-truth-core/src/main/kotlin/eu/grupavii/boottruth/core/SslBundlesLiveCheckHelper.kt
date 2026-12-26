package eu.grupavii.boottruth.core

import org.springframework.boot.autoconfigure.ssl.SslBundleProperties
import org.springframework.boot.autoconfigure.ssl.SslProperties
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.info.SslInfo
import org.springframework.boot.ssl.SslBundle
import org.springframework.boot.ssl.SslBundles
import org.springframework.boot.ssl.SslOptions
import org.springframework.boot.web.server.AbstractConfigurableWebServerFactory
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.ResolvableType
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.util.ClassUtils
import java.util.Locale

internal object SslBundlesLiveCheckHelper {

    private const val BUNDLE_REMEDIATION =
        "Register programmatic SSL bundles via an SslBundleRegistrar bean instead of overriding SslBundles / SslBundleRegistry, verify spring.ssl.bundle.<pem|jks>.<name>.* matches every referenced bundle name, and replace any expired or not-yet-valid certificates."

    private const val SERVER_SSL_REMEDIATION =
        "Ensure server.ssl.bundle references an existing bundle in SslBundles, do not overwrite factory.ssl / clientAuth in custom WebServerFactory beans or customizers, and verify SslAutoConfiguration is active."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val hasSpringBundles = BuiltInLiveChecks.hasAnyPrefix(configured, "spring.ssl.bundle")
        val serverSslDisabled = BuiltInLiveChecks.resolveProperty(env, configured, "server.ssl.enabled")
            ?.trim()?.equals("false", ignoreCase = true) == true
        val serverBundleName = if (serverSslDisabled) {
            null
        } else {
            BuiltInLiveChecks.resolveProperty(env, configured, "server.ssl.bundle")
                ?.trim()?.takeIf { it.isNotEmpty() }
        }
        val serverNameBundles = if (serverSslDisabled) {
            emptyList()
        } else {
            bindServerNameBundles(env)
        }

        if (!hasSpringBundles && serverBundleName == null && serverNameBundles.isEmpty()) {
            return emptyList()
        }

        val sslBundlesBeans = LiveCheckSupport.findActiveSingletons(context, SslBundles::class.java)
        if (sslBundlesBeans.isEmpty()) {
            val propertyKey = if (hasSpringBundles) "spring.ssl.bundle.*" else "server.ssl.bundle"
            return listOf(
                LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = propertyKey,
                    expectedValue = ">= 1 SslBundles bean",
                    actualValue = "0 SslBundles beans",
                    beanName = null,
                    description = "TLS/mTLS SSL bundle properties are configured under $propertyKey, but zero SslBundles beans exist in the live ApplicationContext.",
                    remediation = BUNDLE_REMEDIATION,
                    severity = severity,
                ),
            )
        }

        val (beanName, sslBundles) = selectPrimarySslBundles(context, sslBundlesBeans)
        val violations = mutableListOf<LiveVerificationViolation>()
        val sslInfo = runCatching { SslInfo(sslBundles) }.getOrNull()
        val validatedCertificatesForBundles = mutableSetOf<String>()

        if (hasSpringBundles) {
            val sslProperties = runCatching {
                Binder.get(env).bind("spring.ssl", SslProperties::class.java).orElse(null)
            }.getOrNull()

            if (sslProperties != null) {
                for ((name, props) in sslProperties.bundle.pem) {
                    verifyConfiguredBundle(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        sslBundles = sslBundles,
                        sslInfo = sslInfo,
                        configured = configured,
                        kind = "pem",
                        bundleName = name,
                        props = props,
                        expectsKeystore = !props.keystore.certificate.isNullOrBlank(),
                        expectsTruststore = !props.truststore.certificate.isNullOrBlank(),
                        validatedCertBundles = validatedCertificatesForBundles,
                        violations = violations,
                    )
                }
                for ((name, props) in sslProperties.bundle.jks) {
                    verifyConfiguredBundle(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        sslBundles = sslBundles,
                        sslInfo = sslInfo,
                        configured = configured,
                        kind = "jks",
                        bundleName = name,
                        props = props,
                        expectsKeystore = !props.keystore.location.isNullOrBlank(),
                        expectsTruststore = !props.truststore.location.isNullOrBlank(),
                        validatedCertBundles = validatedCertificatesForBundles,
                        violations = violations,
                    )
                }
            }
        }

        if (serverBundleName != null) {
            val liveServerBundle = runCatching { sslBundles.getBundle(serverBundleName) }.getOrNull()
            if (liveServerBundle == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "server.ssl.bundle",
                    expectedValue = "SslBundle '$serverBundleName' registered in SslBundles",
                    actualValue = "missing (registered bundles: ${sslBundles.bundleNames.sorted()})",
                    beanName = beanName,
                    description = "server.ssl.bundle='$serverBundleName' references an SSL bundle that is not registered in live SslBundles bean '$beanName'.",
                    remediation = SERVER_SSL_REMEDIATION,
                    severity = severity,
                )
            } else if (validatedCertificatesForBundles.add(serverBundleName)) {
                verifyCertificateValidity(
                    checkId, severity, beanName, sslInfo, serverBundleName, "server.ssl.bundle", violations,
                )
            }

            if (ClassUtils.isPresent(
                    "org.springframework.boot.web.server.AbstractConfigurableWebServerFactory",
                    context.classLoader,
                )
            ) {
                val expectedClientAuth = BuiltInLiveChecks.resolveProperty(env, configured, "server.ssl.client-auth")
                    ?.trim()?.takeIf { it.isNotEmpty() }
                SslWebServerLiveCheckHelper.verifyWebServerFactorySsl(
                    checkId = checkId,
                    severity = severity,
                    context = context,
                    expectedBundleName = serverBundleName,
                    expectedClientAuth = expectedClientAuth,
                    violations = violations,
                )
            }
        }

        for ((index, sniBundleName) in serverNameBundles.withIndex()) {
            val liveSniBundle = runCatching { sslBundles.getBundle(sniBundleName) }.getOrNull()
            if (liveSniBundle == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "server.ssl.server-name-bundles[$index].bundle",
                    expectedValue = "SslBundle '$sniBundleName' registered in SslBundles",
                    actualValue = "missing (registered bundles: ${sslBundles.bundleNames.sorted()})",
                    beanName = beanName,
                    description = "SNI entry server.ssl.server-name-bundles[$index].bundle='$sniBundleName' references an SSL bundle not registered in live SslBundles bean '$beanName'.",
                    remediation = SERVER_SSL_REMEDIATION,
                    severity = severity,
                )
            } else if (validatedCertificatesForBundles.add(sniBundleName)) {
                verifyCertificateValidity(
                    checkId,
                    severity,
                    beanName,
                    sslInfo,
                    sniBundleName,
                    "server.ssl.server-name-bundles[$index].bundle",
                    violations,
                )
            }
        }

        return violations
    }

    private fun verifyConfiguredBundle(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        sslBundles: SslBundles,
        sslInfo: SslInfo?,
        configured: Set<String>,
        kind: String,
        bundleName: String,
        props: SslBundleProperties,
        expectsKeystore: Boolean,
        expectsTruststore: Boolean,
        validatedCertBundles: MutableSet<String>,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val basePrefix = "spring.ssl.bundle.$kind.$bundleName"
        val liveBundle: SslBundle? = runCatching { sslBundles.getBundle(bundleName) }.getOrNull()
        if (liveBundle == null) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = basePrefix,
                expectedValue = "SslBundle '$bundleName' registered in SslBundles",
                actualValue = "missing (registered bundles: ${sslBundles.bundleNames.sorted()})",
                beanName = beanName,
                description = "Configured SSL bundle '$bundleName' ($basePrefix.*) is missing from live SslBundles bean '$beanName' (e.g., custom SslBundles/SslBundleRegistry shadowed YAML bundle definitions).",
                remediation = BUNDLE_REMEDIATION,
                severity = severity,
            )
            return
        }

        val protocolExplicitlySet = BuiltInLiveChecks.hasAnyPrefix(configured, "$basePrefix.protocol")
        if (protocolExplicitlySet && !liveBundle.protocol.equals(props.protocol, ignoreCase = true)) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "$basePrefix.protocol",
                expectedValue = props.protocol,
                actualValue = liveBundle.protocol,
                beanName = beanName,
                description = "Live SslBundle '$bundleName' in '$beanName' has protocol='${liveBundle.protocol}' instead of configured '${props.protocol}'.",
                remediation = BUNDLE_REMEDIATION,
                severity = severity,
            )
        }

        val expectedEnabledProtocols = props.options.enabledProtocols
        if (!expectedEnabledProtocols.isNullOrEmpty()) {
            val actualProtocols = SslOptions.asSet(liveBundle.options.enabledProtocols).orEmpty()
            if (actualProtocols != expectedEnabledProtocols) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "$basePrefix.options.enabled-protocols",
                    expectedValue = expectedEnabledProtocols.sorted().joinToString(),
                    actualValue = actualProtocols.sorted().joinToString().ifEmpty { "default (unrestricted)" },
                    beanName = beanName,
                    description = "Live SslBundle '$bundleName' in '$beanName' enabledProtocols=${actualProtocols.sorted()} does not match configured ${expectedEnabledProtocols.sorted()}.",
                    remediation = BUNDLE_REMEDIATION,
                    severity = severity,
                )
            }
        }

        val expectedCiphers = props.options.ciphers
        if (!expectedCiphers.isNullOrEmpty()) {
            val actualCiphers = SslOptions.asSet(liveBundle.options.ciphers).orEmpty()
            if (actualCiphers != expectedCiphers) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "$basePrefix.options.ciphers",
                    expectedValue = expectedCiphers.sorted().joinToString(),
                    actualValue = actualCiphers.sorted().joinToString().ifEmpty { "default (unrestricted)" },
                    beanName = beanName,
                    description = "Live SslBundle '$bundleName' in '$beanName' ciphers=${actualCiphers.sorted()} does not match configured ${expectedCiphers.sorted()}.",
                    remediation = BUNDLE_REMEDIATION,
                    severity = severity,
                )
            }
        }

        if (expectsKeystore && liveBundle.stores.keyStore == null) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "$basePrefix.keystore",
                expectedValue = "non-null KeyStore loaded in SslBundle '$bundleName'",
                actualValue = "null KeyStore",
                beanName = beanName,
                description = "Configured keystore for SSL bundle '$bundleName' ($basePrefix.keystore.*) was not loaded into live SslBundle '$bundleName'.",
                remediation = BUNDLE_REMEDIATION,
                severity = severity,
            )
        }

        if (expectsTruststore && liveBundle.stores.trustStore == null) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "$basePrefix.truststore",
                expectedValue = "non-null TrustStore loaded in SslBundle '$bundleName'",
                actualValue = "null TrustStore",
                beanName = beanName,
                description = "Configured mTLS/TLS truststore for SSL bundle '$bundleName' ($basePrefix.truststore.*) was not loaded into live SslBundle '$bundleName'.",
                remediation = BUNDLE_REMEDIATION,
                severity = severity,
            )
        }

        if (validatedCertBundles.add(bundleName)) {
            verifyCertificateValidity(checkId, severity, beanName, sslInfo, bundleName, basePrefix, violations)
        }
    }

    private fun verifyCertificateValidity(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        sslInfo: SslInfo?,
        bundleName: String,
        propertyKey: String,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val bundleInfo = runCatching { sslInfo?.getBundle(bundleName) }.getOrNull() ?: return
        val allChains = buildList {
            addAll(bundleInfo.certificateChains.map { "keystore" to it })
            addAll(bundleInfo.trustStoreCertificateChains.map { "truststore" to it })
        }
        for ((storeKind, chain) in allChains) {
            for (cert in chain.certificates) {
                val validity = cert.validity ?: continue
                if (!validity.status.isValid) {
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "$propertyKey.$storeKind",
                        expectedValue = "VALID certificate in bundle '$bundleName' ($storeKind alias '${chain.alias}')",
                        actualValue = "${validity.status} (subject='${cert.subject}', validityEnds=${cert.validityEnds})",
                        beanName = beanName,
                        description = "SSL bundle '$bundleName' ($storeKind alias '${chain.alias}') contains a ${validity.status} certificate: ${validity.message ?: cert.subject}.",
                        remediation = BUNDLE_REMEDIATION,
                        severity = severity,
                    )
                }
            }
        }
    }

    private fun bindServerNameBundles(environment: ConfigurableEnvironment): List<String> {
        val entryMapType = ResolvableType.forClassWithGenerics(Map::class.java, String::class.java, String::class.java)
        val listType = ResolvableType.forClassWithGenerics(List::class.java, entryMapType)
        val entries: List<Map<String, String>> = runCatching {
            Binder.get(environment)
                .bind("server.ssl.server-name-bundles", Bindable.of<List<Map<String, String>>>(listType))
                .orElse(emptyList())
        }.getOrNull() ?: emptyList()

        return entries.mapNotNull { entry ->
            entry.entries.firstOrNull { (k, _) ->
                OrphanedPropertyGuard.normalizeKey(k) == "bundle"
            }?.value?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    private fun selectPrimarySslBundles(
        context: ConfigurableApplicationContext,
        beans: Map<String, SslBundles>,
    ): Pair<String, SslBundles> {
        if (beans.size == 1) {
            val entry = beans.entries.single()
            return entry.key to entry.value
        }
        val primary = runCatching { context.getBean(SslBundles::class.java) }.getOrNull()
        if (primary != null) {
            val name = beans.entries.firstOrNull { it.value === primary }?.key ?: beans.keys.first()
            return name to primary
        }
        val first = beans.entries.first()
        return first.key to first.value
    }

    internal const val SERVER_REMEDIATION = SERVER_SSL_REMEDIATION
}

internal object SslWebServerLiveCheckHelper {
    fun verifyWebServerFactorySsl(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        expectedBundleName: String,
        expectedClientAuth: String?,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val factories = LiveCheckSupport.findActiveSingletons(context, AbstractConfigurableWebServerFactory::class.java)
        if (factories.isEmpty()) return

        for ((beanName, factory) in factories) {
            val ssl = factory.ssl
            if (ssl == null || !ssl.isEnabled || ssl.bundle != expectedBundleName) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "server.ssl.bundle",
                    expectedValue = "enabled SSL using bundle '$expectedBundleName'",
                    actualValue = when {
                        ssl == null -> "null Ssl (TLS disabled)"
                        !ssl.isEnabled -> "Ssl(enabled=false, bundle=${ssl.bundle})"
                        else -> "Ssl(enabled=true, bundle=${ssl.bundle})"
                    },
                    beanName = beanName,
                    description = "Configured server.ssl.bundle='$expectedBundleName' was not applied to live WebServerFactory '$beanName' (observed ssl=${ssl?.let { "enabled=${it.isEnabled}, bundle=${it.bundle}" } ?: "null"}).",
                    remediation = SslBundlesLiveCheckHelper.SERVER_REMEDIATION,
                    severity = severity,
                )
            } else if (factory.sslBundles == null) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "server.ssl.bundle",
                    expectedValue = "non-null SslBundles attached to WebServerFactory '$beanName'",
                    actualValue = "null SslBundles",
                    beanName = beanName,
                    description = "WebServerFactory '$beanName' references server.ssl.bundle='$expectedBundleName' but has no SslBundles attached.",
                    remediation = SslBundlesLiveCheckHelper.SERVER_REMEDIATION,
                    severity = severity,
                )
            }

            if (expectedClientAuth != null) {
                val actualClientAuth = ssl?.clientAuth?.name
                if (actualClientAuth == null || !actualClientAuth.equals(expectedClientAuth, ignoreCase = true)) {
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "server.ssl.client-auth",
                        expectedValue = expectedClientAuth.uppercase(Locale.ROOT),
                        actualValue = actualClientAuth ?: "NONE",
                        beanName = beanName,
                        description = "Configured mTLS server.ssl.client-auth=$expectedClientAuth was not applied to live WebServerFactory '$beanName' (actual clientAuth=${actualClientAuth ?: "NONE"}).",
                        remediation = SslBundlesLiveCheckHelper.SERVER_REMEDIATION,
                        severity = severity,
                    )
                }
            }
        }
    }
}

