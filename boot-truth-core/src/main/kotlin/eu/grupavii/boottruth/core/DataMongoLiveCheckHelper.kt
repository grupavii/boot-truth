package eu.grupavii.boottruth.core

import com.mongodb.ConnectionString
import com.mongodb.MongoClientSettings
import com.mongodb.client.MongoClient
import com.mongodb.client.internal.MongoClientImpl
import org.springframework.boot.ssl.SslBundles
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.data.mongodb.MongoDatabaseFactory
import org.springframework.util.ClassUtils
import java.util.Locale

internal object DataMongoLiveCheckHelper {

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-data-mongodb (or spring-boot-starter-mongodb), " +
            "migrate Boot 3 connection keys from spring.data.mongodb.* to spring.mongodb.* on Spring Boot 4, " +
            "and customize MongoClient via MongoClientSettingsBuilderCustomizer instead of defining a bare " +
            "MongoClient bean that silently ignores YAML URI, database, and TLS/SSL settings."

    private val MOVED_BOOT4_CONNECTION_KEYS = listOf(
        "uri",
        "host",
        "port",
        "database",
        "authentication-database",
        "username",
        "password",
        "replica-set-name",
        "protocol",
        "additional-hosts",
        "ssl.enabled",
        "ssl.bundle",
    )

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val cl = context.classLoader
        val violations = mutableListOf<LiveVerificationViolation>()

        // 1. Detect legacy Spring Boot 3 connection keys left under spring.data.mongodb.* on Boot 4
        if (ClassUtils.isPresent("org.springframework.boot.mongodb.autoconfigure.MongoProperties", cl) &&
            BuiltInLiveChecks.hasAnyPrefix(configured, "spring.data.mongodb")
        ) {
            for (suffix in MOVED_BOOT4_CONNECTION_KEYS) {
                val legacyKey = "spring.data.mongodb.$suffix"
                val boot4Key = "spring.mongodb.$suffix"
                val legacyValue = BuiltInLiveChecks.resolveProperty(env, configured, legacyKey)
                val boot4Value = BuiltInLiveChecks.resolveProperty(env, configured, boot4Key)
                if (!legacyValue.isNullOrBlank() && boot4Value.isNullOrBlank()) {
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = legacyKey,
                        expectedValue = "migrated to $boot4Key",
                        actualValue = "ignored in Spring Boot 4 (MongoProperties binds spring.mongodb.*)",
                        beanName = null,
                        description = "Legacy Spring Boot 3 property '$legacyKey' is configured, but Spring Boot 4 moved MongoDB connection settings to '$boot4Key' — leaving '$legacyKey' silently ignored (MongoClient falls back to localhost:27017/test).",
                        remediation = "Rename '$legacyKey' to '$boot4Key' in application.yml / environment configuration.",
                        severity = severity,
                    )
                }
            }
        }

        val syncClientPresent = ClassUtils.isPresent("com.mongodb.client.MongoClient", cl)
        val reactiveClientPresent = ClassUtils.isPresent("com.mongodb.reactivestreams.client.MongoClient", cl)
        val syncClients = if (syncClientPresent) {
            LiveCheckSupport.findActiveSingletons(context, MongoClient::class.java)
        } else {
            emptyMap()
        }
        val reactiveClientCount = if (reactiveClientPresent) {
            LiveCheckSupport.countBeansOfClass(context, "com.mongodb.reactivestreams.client.MongoClient")
        } else {
            0
        }

        if (syncClients.isEmpty() && reactiveClientCount == 0) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = if (BuiltInLiveChecks.hasAnyPrefix(configured, "spring.mongodb")) "spring.mongodb.*" else "spring.data.mongodb.*",
                expectedValue = ">= 1 MongoClient bean",
                actualValue = "0 MongoClient beans",
                beanName = null,
                description = "MongoDB properties are configured, but zero MongoClient beans exist in the live ApplicationContext.",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        if (syncClients.isEmpty()) {
            return violations
        }

        val (beanName, client) = LiveCheckSupport.selectPrimaryOrNull(context, syncClients, MongoClient::class.java)
            ?: return violations
        val settings = extractSettings(context, client)
        val expectedUri = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mongodb.uri")?.trim()
        val expectedDatabase = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mongodb.database")?.trim()
        val expectedHost = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mongodb.host")?.trim()
        val expectedPort = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mongodb.port")?.trim()?.toIntOrNull()
        val expectedReplicaSet = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mongodb.replica-set-name")?.trim()
        val sslEnabledProp = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mongodb.ssl.enabled")
            ?.trim()?.lowercase()?.toBooleanStrictOrNull()
        val sslBundleName = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mongodb.ssl.bundle")?.trim()

        var effectiveDatabase = expectedDatabase?.takeIf { it.isNotEmpty() }
        var expectSsl = sslEnabledProp == true || (!sslBundleName.isNullOrEmpty() && sslEnabledProp != false)

        if (!expectedUri.isNullOrEmpty()) {
            val parsed = runCatching { ConnectionString(expectedUri) }.getOrNull()
            if (parsed != null) {
                if (effectiveDatabase == null && !parsed.database.isNullOrBlank()) {
                    effectiveDatabase = parsed.database
                }
                if (parsed.sslEnabled == true || (parsed.isSrvProtocol && parsed.sslEnabled != false)) {
                    expectSsl = true
                }
                if (settings != null) {
                    if (!parsed.isSrvProtocol && parsed.hosts.isNotEmpty()) {
                        val liveHosts = settings.clusterSettings.hosts
                            .map { "${normalizeHost(it.host)}:${it.port}" }
                            .toSet()
                        val liveHostNames = settings.clusterSettings.hosts
                            .map { normalizeHost(it.host) }
                            .toSet()
                        val anyExpectedMatched = parsed.hosts.any { rawHost ->
                            val normalizedRaw = normalizeHostPort(rawHost)
                            if (normalizedRaw.second != null) {
                                "${normalizedRaw.first}:${normalizedRaw.second}" in liveHosts
                            } else {
                                normalizedRaw.first in liveHostNames
                            }
                        }
                        if (!anyExpectedMatched) {
                            violations += mismatch(
                                checkId = checkId,
                                severity = severity,
                                beanName = beanName,
                                propertyKey = "spring.mongodb.uri",
                                expectedValue = parsed.hosts.joinToString(", "),
                                actualValue = liveHosts.joinToString(", ").ifBlank { "<none>" },
                                description = "Live MongoClient '$beanName' cluster hosts [${liveHosts.joinToString(", ")}] do not match configured spring.mongodb.uri hosts [${parsed.hosts.joinToString(", ")}].",
                            )
                        }
                    }

                    val uriReplicaSet = parsed.requiredReplicaSetName
                    if (!uriReplicaSet.isNullOrBlank() &&
                        settings.clusterSettings.requiredReplicaSetName != uriReplicaSet
                    ) {
                        violations += mismatch(
                            checkId = checkId,
                            severity = severity,
                            beanName = beanName,
                            propertyKey = "spring.mongodb.uri",
                            expectedValue = "replicaSet=$uriReplicaSet",
                            actualValue = "replicaSet=${settings.clusterSettings.requiredReplicaSetName ?: "<unset>"}",
                            description = "Live MongoClient '$beanName' replicaSet does not match configured spring.mongodb.uri replicaSet='$uriReplicaSet'.",
                        )
                    }
                }
            }
        } else if (settings != null) {
            // Host / port checks when spring.mongodb.uri is not set
            val liveHosts = settings.clusterSettings.hosts
            if (!expectedHost.isNullOrEmpty() && liveHosts.none { it.host.equals(expectedHost, ignoreCase = true) }) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.mongodb.host",
                    expectedValue = expectedHost,
                    actualValue = liveHosts.joinToString(", ") { it.host }.ifBlank { "<none>" },
                    description = "Live MongoClient '$beanName' host(s) [${liveHosts.joinToString(", ") { it.host }}] do not match configured spring.mongodb.host='$expectedHost'.",
                )
            }
            if (expectedPort != null && liveHosts.none { it.port == expectedPort }) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.mongodb.port",
                    expectedValue = expectedPort.toString(),
                    actualValue = liveHosts.joinToString(", ") { it.port.toString() }.ifBlank { "<none>" },
                    description = "Live MongoClient '$beanName' port(s) [${liveHosts.joinToString(", ") { it.port.toString() }}] do not match configured spring.mongodb.port=$expectedPort.",
                )
            }
        }

        if (settings != null && !expectedReplicaSet.isNullOrEmpty() &&
            settings.clusterSettings.requiredReplicaSetName != expectedReplicaSet
        ) {
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = "spring.mongodb.replica-set-name",
                expectedValue = expectedReplicaSet,
                actualValue = settings.clusterSettings.requiredReplicaSetName ?: "<unset>",
                description = "Live MongoClient '$beanName' requiredReplicaSetName=${settings.clusterSettings.requiredReplicaSetName ?: "<unset>"} does not match configured spring.mongodb.replica-set-name='$expectedReplicaSet'.",
            )
        }

        if (settings != null && expectSsl && !settings.sslSettings.isEnabled) {
            val propKey = when {
                !sslBundleName.isNullOrEmpty() -> "spring.mongodb.ssl.bundle"
                sslEnabledProp == true -> "spring.mongodb.ssl.enabled"
                else -> "spring.mongodb.uri"
            }
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = propKey,
                expectedValue = "sslSettings.enabled=true",
                actualValue = "sslSettings.enabled=false",
                description = "MongoDB TLS/SSL is configured via $propKey, but live MongoClient '$beanName' has sslSettings.enabled=false (TLS silently dropped).",
            )
        }

        if (!sslBundleName.isNullOrEmpty() && sslEnabledProp != false &&
            ClassUtils.isPresent("org.springframework.boot.ssl.SslBundles", cl)
        ) {
            val sslBundlesMap = LiveCheckSupport.findActiveSingletons(context, SslBundles::class.java)
            val sslBundlesBean = LiveCheckSupport.selectPrimaryOrNull(context, sslBundlesMap, SslBundles::class.java)?.second
                ?: sslBundlesMap.values.firstOrNull()
            val bundleExists = sslBundlesBean?.let { bundles ->
                runCatching {
                    bundles.getBundle(sslBundleName)
                    true
                }.getOrDefault(false)
            } ?: false
            if (!bundleExists) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.mongodb.ssl.bundle",
                    expectedValue = "SSL bundle '$sslBundleName' registered in SslBundles",
                    actualValue = "missing from SslBundles",
                    description = "spring.mongodb.ssl.bundle='$sslBundleName' references an SSL bundle that is not registered in SslBundles.",
                )
            }
        }

        // Verify live MongoDatabaseFactory database name when spring-data-mongodb is present
        if (!effectiveDatabase.isNullOrBlank() &&
            ClassUtils.isPresent("org.springframework.data.mongodb.MongoDatabaseFactory", cl)
        ) {
            DataMongoDatabaseHelper.verifyDatabaseName(
                checkId = checkId,
                severity = severity,
                context = context,
                expectedDatabase = effectiveDatabase,
                propertyKey = if (!expectedDatabase.isNullOrEmpty()) "spring.mongodb.database" else "spring.mongodb.uri",
                violations = violations,
            )
        }

        return violations
    }

    private fun extractSettings(
        context: ConfigurableApplicationContext,
        client: MongoClient,
    ): MongoClientSettings? {
        if (client is MongoClientImpl) {
            return client.settings
        }
        return runCatching { context.getBean(MongoClientSettings::class.java) }.getOrNull()
    }

    private fun normalizeHost(host: String): String =
        host.trim().removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)

    private fun normalizeHostPort(rawHost: String): Pair<String, Int?> {
        val trimmed = rawHost.trim()
        if (trimmed.startsWith("[")) {
            val closing = trimmed.indexOf(']')
            if (closing > 0) {
                val host = trimmed.substring(1, closing).lowercase(Locale.ROOT)
                val port = trimmed.substring(closing + 1).removePrefix(":").toIntOrNull()
                return host to port
            }
        }
        val colonIdx = trimmed.lastIndexOf(':')
        if (colonIdx > 0 && trimmed.indexOf(':') == colonIdx) {
            val host = trimmed.substring(0, colonIdx).lowercase(Locale.ROOT)
            val port = trimmed.substring(colonIdx + 1).toIntOrNull()
            if (port != null) return host to port
        }
        return trimmed.lowercase(Locale.ROOT) to null
    }

    private object DataMongoDatabaseHelper {
        fun verifyDatabaseName(
            checkId: String,
            severity: RuleSeverity,
            context: ConfigurableApplicationContext,
            expectedDatabase: String,
            propertyKey: String,
            violations: MutableList<LiveVerificationViolation>,
        ) {
            val factories = LiveCheckSupport.findActiveSingletons(context, MongoDatabaseFactory::class.java)
            if (factories.isEmpty()) return
            val (factoryBeanName, factory) = LiveCheckSupport.selectPrimaryOrNull(
                context,
                factories,
                MongoDatabaseFactory::class.java,
            ) ?: return
            val actualDatabase = runCatching { factory.mongoDatabase.name }.getOrNull()
            if (actualDatabase != null && actualDatabase != expectedDatabase) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = factoryBeanName,
                    propertyKey = propertyKey,
                    expectedValue = expectedDatabase,
                    actualValue = actualDatabase,
                    description = "Live MongoDatabaseFactory '$factoryBeanName' database='$actualDatabase' does not match configured database='$expectedDatabase'.",
                )
            }
        }
    }

    private fun mismatch(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        propertyKey: String,
        expectedValue: String,
        actualValue: String,
        description: String,
    ): LiveVerificationViolation = LiveVerificationViolation(
        checkId = checkId,
        propertyKey = propertyKey,
        expectedValue = expectedValue,
        actualValue = actualValue,
        beanName = beanName,
        description = description,
        remediation = REMEDIATION,
        severity = severity,
    )
}
