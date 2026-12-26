package eu.grupavii.boottruth.core

import java.util.Locale

/**
 * Redacts credentials, tokens, passwords, and URI/JDBC inline secrets before values
 * are emitted in logs, startup failure exceptions, or `/actuator/boottruth` responses.
 */
public object SensitiveValueSanitizer {

    private val SENSITIVE_SEGMENTS = setOf(
        "password",
        "passwd",
        "pwd",
        "secret",
        "passphrase",
        "token",
        "credential",
        "credentials",
        "apikey",
        "privatekey",
    )

    private val SENSITIVE_PHRASES = listOf(
        "api-key",
        "api_key",
        "api.key",
        "access-key",
        "access_key",
        "access.key",
        "secret-key",
        "secret_key",
        "secret.key",
        "private-key",
        "private_key",
        "private.key",
        "signing-key",
        "signing_key",
        "signing.key",
        "client-secret",
        "client_secret",
        "client.secret",
        "key-password",
        "key_password",
        "key.password",
        "store-password",
        "store_password",
        "store.password",
        "auth-token",
        "auth_token",
        "auth.token",
    )

    // Matches scheme://userinfo@host (e.g. mongodb://user:pass@host, jdbc:postgresql://user:pass@host)
    private val URI_USERINFO_REGEX = Regex("([a-zA-Z][a-zA-Z0-9+.-]*://)([^/@\\s]+)@")

    // Matches query/connection-string credential parameters (?password=..., &secret=..., ;pwd=...)
    private val QUERY_SECRET_REGEX = Regex(
        "(?i)([?&;](?:password|passwd|pwd|secret|token|apikey|api_key|api-key|access_token)=)([^&;\\s]+)",
    )

    // Matches Bearer / Basic credentials embedded in text
    private val AUTH_SCHEME_REGEX = Regex("(?i)\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]{8,}")

    @JvmStatic
    public fun isSensitiveKey(key: String): Boolean {
        if (key.isBlank()) return false
        val lower = key.lowercase(Locale.ROOT)
        if (SENSITIVE_PHRASES.any { it in lower }) {
            return true
        }
        val segments = lower.split('.', '_', '-', '[', ']', '/')
            .filter { it.isNotEmpty() }
        return segments.any { it in SENSITIVE_SEGMENTS }
    }

    @JvmStatic
    public fun sanitizeExpected(key: String, expectedValue: String): String =
        if (isSensitiveKey(key)) "<redacted (configured)>" else sanitizeEmbeddedSecrets(expectedValue)

    @JvmStatic
    public fun sanitizeActual(key: String, actualValue: String?): String {
        if (actualValue == null) return "<unset>"
        return if (isSensitiveKey(key)) "<redacted (mismatch)>" else sanitizeEmbeddedSecrets(actualValue)
    }

    @JvmStatic
    public fun sanitizeValue(key: String, value: String): String =
        if (isSensitiveKey(key)) "<redacted>" else sanitizeEmbeddedSecrets(value)

    @JvmStatic
    public fun sanitizeEmbeddedSecrets(text: String): String {
        var result = URI_USERINFO_REGEX.replace(text, "$1***@")
        result = QUERY_SECRET_REGEX.replace(result, "$1***")
        result = AUTH_SCHEME_REGEX.replace(result, "$1 ***")
        return result
    }

    /**
     * Strips absolute host filesystem prefixes from classpath/JAR resource URLs
     * so `/actuator/boottruth` never leaks server directory layouts.
     */
    @JvmStatic
    public fun sanitizeClasspathLocation(location: String): String {
        val normalized = location.replace('\\', '/')
        val bootInfIdx = normalized.indexOf("BOOT-INF/")
        if (bootInfIdx >= 0) {
            return normalized.substring(bootInfIdx)
        }
        val cleaned = normalized.removeSuffix("!/").removeSuffix("!")
        val lastSlash = cleaned.lastIndexOf('/')
        return if (lastSlash >= 0 && lastSlash < cleaned.lastIndex) {
            cleaned.substring(lastSlash + 1)
        } else {
            cleaned
        }
    }
}
