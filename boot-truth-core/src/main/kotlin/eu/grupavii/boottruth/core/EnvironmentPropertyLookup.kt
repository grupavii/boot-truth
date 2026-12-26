package eu.grupavii.boottruth.core

import org.springframework.boot.context.properties.bind.Binder
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.EnumerablePropertySource
import java.util.Locale

/**
 * Shared Spring Boot relaxed-binding property discovery and resolution utility used by both
 * [OrphanedPropertyGuard] and [BuiltInLiveChecks].
 *
 * Handles:
 * - Dot-separated YAML / `.properties` keys (kebab-case, camelCase, snake_case)
 * - Indexed YAML list keys (e.g. `audiences[0]`, `server-name-bundles[0].bundle`)
 * - OS environment variables (`SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE`,
 *   `RESILIENCE4J_THREAD_POOL_BULKHEAD_...`, `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_AUDIENCES_0`)
 * - Authentic Spring Boot `PropertySource` precedence via [Binder]
 * - Profile-cleared blank overrides (e.g. `key: ""` overriding a lower-precedence value)
 */
internal object EnvironmentPropertyLookup {

    private data class ScopedSnapshot(
        val environment: ConfigurableEnvironment,
        val defaultKeys: Set<String>,
        val keysByExtraPrefixes: MutableMap<List<String>, Set<String>> = mutableMapOf(),
    )

    private val scopedCache = ThreadLocal<ScopedSnapshot?>()

    internal fun <T> withScopedCache(environment: ConfigurableEnvironment, block: () -> T): T {
        val previous = scopedCache.get()
        scopedCache.set(
            ScopedSnapshot(
                environment = environment,
                defaultKeys = collectConfiguredKeys(
                    environment = environment,
                    watchedPrefixes = DEFAULT_LIVE_WATCHED_PREFIXES,
                ),
            ),
        )
        return try {
            block()
        } finally {
            if (previous == null) {
                scopedCache.remove()
            } else {
                scopedCache.set(previous)
            }
        }
    }

    internal fun collectConfiguredKeys(
        environment: ConfigurableEnvironment,
        watchedPrefixes: Collection<String> = emptyList(),
    ): Set<String> {
        val cached = scopedCache.get()
        if (cached != null && cached.environment === environment) {
            if (watchedPrefixes.isEmpty()) {
                return cached.defaultKeys
            }
            val key = watchedPrefixes.toList()
            if (key == DEFAULT_LIVE_WATCHED_PREFIXES) {
                return cached.defaultKeys
            }
            return cached.keysByExtraPrefixes.getOrPut(key) {
                collectConfiguredKeysUncached(environment, DEFAULT_LIVE_WATCHED_PREFIXES + watchedPrefixes)
            }
        }
        return collectConfiguredKeysUncached(environment, watchedPrefixes)
    }

    private fun collectConfiguredKeysUncached(
        environment: ConfigurableEnvironment,
        watchedPrefixes: Collection<String>,
    ): Set<String> {
        val compiledPrefixes = watchedPrefixes.map(::CompiledPrefix)
        val keys = linkedSetOf<String>()
        val clearedDottedKeys = hashSetOf<String>()
        val clearedEnvKeys = hashSetOf<String>()

        for (source in environment.propertySources) {
            if (source !is EnumerablePropertySource<*>) continue
            val sourceName = source.name
            val isSystemNoise = sourceName == "systemProperties" || sourceName == "systemEnvironment"
            for (name in source.propertyNames) {
                if (isSystemNoise && !matchesAnyCompiledPrefix(name, compiledPrefixes)) {
                    continue
                }
                val rawValue = runCatching { source.getProperty(name) }.getOrNull()
                if (rawValue is String && rawValue.isBlank()) {
                    // Record blank override from a higher-precedence property source so lower sources do not trigger FPs.
                    if ('.' in name) {
                        clearedDottedKeys += normalizeDottedKey(name)
                    } else {
                        clearedEnvKeys += name.uppercase(Locale.ROOT)
                    }
                    continue
                }
                // If an earlier (higher-precedence) source cleared this exact key, skip lower-precedence definitions.
                if ('.' in name) {
                    if (normalizeDottedKey(name) in clearedDottedKeys) continue
                } else {
                    if (name.uppercase(Locale.ROOT) in clearedEnvKeys) continue
                }
                // Check resolved value (handles placeholder defaults like ${VAR:} resolving to empty string).
                val resolved = runCatching { environment.getProperty(name) }
                if (resolved.isSuccess && resolved.getOrNull()?.isBlank() == true) {
                    continue
                }
                keys += name
            }
        }
        return keys
    }

    internal fun findKeysMatchingPrefixes(keys: Set<String>, prefixes: Collection<String>): List<String> {
        val compiled = prefixes.map(::CompiledPrefix)
        return keys.filter { rawKey -> matchesAnyCompiledPrefix(rawKey, compiled) }
    }

    internal fun hasAnyPrefix(keys: Set<String>, vararg prefixes: String): Boolean {
        val compiled = prefixes.map(::CompiledPrefix)
        return keys.any { rawKey -> matchesAnyCompiledPrefix(rawKey, compiled) }
    }

    internal fun hasAnyPrefix(keys: Set<String>, prefixes: Collection<String>): Boolean {
        val compiled = prefixes.map(::CompiledPrefix)
        return keys.any { rawKey -> matchesAnyCompiledPrefix(rawKey, compiled) }
    }

    internal fun resolveProperty(
        environment: ConfigurableEnvironment,
        configuredKeys: Set<String>,
        canonicalKey: String,
    ): String? {
        val compiled = CompiledPrefix(canonicalKey)
        val hasConfiguredKey = configuredKeys.any { rawKey -> compiled.matchesExact(rawKey) }
        if (!hasConfiguredKey) {
            return null
        }

        // Prefer Spring Boot's Binder to honor exact PropertySource precedence and relaxed binding
        // across YAML, .properties, system properties, and OS environment variables.
        val bound = runCatching {
            Binder.get(environment).bind(canonicalKey, String::class.java).orElse(null)
        }.getOrNull()
        if (bound != null) {
            return bound
        }

        // Fallback for synthetic unit-test MapPropertySources containing raw uppercase env keys
        // (which Spring's DefaultPropertyMapper does not treat as SystemEnvironmentPropertySource).
        for (source in environment.propertySources) {
            if (source !is EnumerablePropertySource<*>) continue
            val matchingName = source.propertyNames.firstOrNull { compiled.matchesExact(it) } ?: continue
            val resolved = runCatching { environment.getProperty(matchingName) }.getOrNull()
                ?: runCatching { source.getProperty(matchingName)?.toString() }.getOrNull()
            if (resolved != null) {
                return resolved
            }
        }

        return environment.getProperty(canonicalKey)
    }

    internal fun normalizeKey(key: String): String {
        val dotted = key.replace('_', '.')
        val sb = StringBuilder(dotted.length)
        for (ch in dotted) {
            when {
                ch == '-' -> continue
                ch.isUpperCase() -> sb.append(ch.lowercaseChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString().lowercase(Locale.ROOT)
    }

    internal fun normalizeDottedKey(key: String): String {
        val sb = StringBuilder(key.length)
        for (ch in key) {
            when {
                ch == '-' || ch == '_' -> continue
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    private fun toEnvExact(canonicalKey: String): String {
        val sb = StringBuilder(canonicalKey.length)
        for (ch in canonicalKey) {
            when (ch) {
                '.', '-' -> sb.append('_')
                '[', ']' -> sb.append('_')
                else -> sb.append(ch.uppercaseChar())
            }
        }
        return sb.toString().trimEnd('_')
    }

    private fun toEnvCollapsed(canonicalKey: String): String {
        val sb = StringBuilder(canonicalKey.length)
        for (ch in canonicalKey) {
            when (ch) {
                '-' -> continue
                '.', '[', ']' -> sb.append('_')
                else -> sb.append(ch.uppercaseChar())
            }
        }
        return sb.toString().trimEnd('_')
    }

    private fun matchesAnyCompiledPrefix(rawKey: String, compiledPrefixes: List<CompiledPrefix>): Boolean =
        compiledPrefixes.any { it.matchesPrefix(rawKey) }

    private class CompiledPrefix(canonicalPrefix: String) {
        private val dottedNormalized: String = normalizeDottedKey(canonicalPrefix)
        private val envExact: String = toEnvExact(canonicalPrefix)
        private val envCollapsed: String = toEnvCollapsed(canonicalPrefix)

        fun matchesPrefix(rawKey: String): Boolean {
            if ('.' in rawKey) {
                val norm = normalizeDottedKey(rawKey)
                return norm == dottedNormalized ||
                    norm.startsWith("$dottedNormalized.") ||
                    norm.startsWith("$dottedNormalized[")
            }
            val upper = rawKey.uppercase(Locale.ROOT)
            return upper == envExact ||
                upper.startsWith("${envExact}_") ||
                upper == envCollapsed ||
                upper.startsWith("${envCollapsed}_")
        }

        fun matchesExact(rawKey: String): Boolean {
            if ('.' in rawKey) {
                return normalizeDottedKey(rawKey) == dottedNormalized
            }
            val upper = rawKey.uppercase(Locale.ROOT)
            return upper == envExact || upper == envCollapsed
        }
    }

    internal val DEFAULT_LIVE_WATCHED_PREFIXES: List<String> = listOf(
        "spring",
        "management",
        "server",
        "resilience4j",
    )
}
