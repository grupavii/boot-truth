package eu.grupavii.boottruth.autofix

import java.util.Locale

/**
 * Redacts sensitive property values and embedded URI/JDBC credentials from human-readable
 * auto-fix plans and reports so secrets are never leaked into CI logs or PR comments.
 */
internal object AutoFixSanitizer {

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

    private val URI_USERINFO_REGEX = Regex("([a-zA-Z][a-zA-Z0-9+.-]*://)([^/@\\s]+)@")
    private val QUERY_SECRET_REGEX = Regex("(?i)([?&;](?:password|passwd|pwd|secret|token|apikey)=)([^&;\\s]+)")

    fun isSensitiveKey(key: String): Boolean {
        val segments = key.lowercase(Locale.ROOT).split('.', '_', '-', '[', ']', '/')
        return segments.any { it in SENSITIVE_SEGMENTS }
    }

    fun sanitizeValueForSummary(key: String, rawValue: String): String {
        if (isSensitiveKey(key)) return "<redacted>"
        var out = URI_USERINFO_REGEX.replace(rawValue, "$1***@")
        out = QUERY_SECRET_REGEX.replace(out, "$1***")
        return out
    }
}
