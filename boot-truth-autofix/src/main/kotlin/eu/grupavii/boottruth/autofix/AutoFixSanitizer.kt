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
    private val QUERY_SECRET_REGEX = Regex("(?i)([?&;](?:password|passwd|pwd|secret|token|apikey|api_key|api-key|access_token)=)([^&;\\s]+)")
    private val AUTH_SCHEME_REGEX = Regex("(?i)\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]{8,}")
    private val ASSIGNMENT_SECRET_REGEX = Regex(
        """(?i)(\b(?:password|passwd|pwd|secret|passphrase|token|apikey|api[_-]?key|client[_-]?secret|private[_-]?key|access[_-]?key|signing[_-]?key)\b\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^\s,;)\]}]+)""",
    )
    private val SETTER_SECRET_REGEX = Regex(
        """(?i)(\b(?:setPassword|password|setSecret|clientSecret|setApiKey|setAccessToken)\s*\(\s*)(?:"[^"]*"|'[^']*')(\s*\))""",
    )

    fun isSensitiveKey(key: String): Boolean {
        val segments = key.lowercase(Locale.ROOT).split('.', '_', '-', '[', ']', '/')
        return segments.any { it in SENSITIVE_SEGMENTS }
    }

    fun sanitizeValueForSummary(key: String, rawValue: String): String {
        if (isSensitiveKey(key)) return "<redacted>"
        return sanitizeText(rawValue)
    }

    fun sanitizeText(raw: String): String {
        var out = URI_USERINFO_REGEX.replace(raw, "$1***@")
        out = QUERY_SECRET_REGEX.replace(out, "$1***")
        out = AUTH_SCHEME_REGEX.replace(out, "$1 ***")
        out = ASSIGNMENT_SECRET_REGEX.replace(out, "$1<redacted>")
        out = SETTER_SECRET_REGEX.replace(out, "$1\"<redacted>\"$2")
        return out
    }

    /**
     * Sanitizes untrusted repository text (source lines, YAML snippets, Actuator messages)
     * before embedding it into an agent prompt: redacts secrets, strips control characters,
     * and truncates overly long lines.
     */
    fun sanitizeForPromptData(raw: String, maxLength: Int = 240): String {
        val redacted = sanitizeText(raw)
        val cleaned = buildString(redacted.length.coerceAtMost(maxLength)) {
            for (ch in redacted) {
                when {
                    ch == '\r' || ch == '\n' -> append(' ')
                    ch == '\t' -> append(' ')
                    ch.code < 0x20 || ch.code == 0x7F -> Unit
                    else -> append(ch)
                }
                if (length >= maxLength) break
            }
        }.trim()
        return if (redacted.length > maxLength && cleaned.length >= maxLength) {
            cleaned.take(maxLength - 3) + "..."
        } else {
            cleaned
        }
    }
}
