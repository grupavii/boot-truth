package eu.grupavii.boottruth.diff

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * Allowlist / suppression rule set for [ConditionsDiffEngine].
 *
 * Each entry supports:
 * - Exact FQCN (`org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration`)
 * - Simple class name / suffix (`CaffeineCacheConfiguration`, `DataSourceConfiguration$Hikari`)
 * - Wildcard glob patterns (`org.springframework.boot.autoconfigure.kafka.*`, `*CacheConfiguration`)
 * - Optional drift-category prefix (`regression:`, `disappeared:`, `split:`, `activated:`, `added:`)
 *
 * In `.boot-truth-ignore` files, blank lines and `#` comments (full-line or inline after whitespace) are ignored.
 */
public class DriftIgnoreRules @JvmOverloads constructor(
    public val entries: List<IgnoreEntry> = emptyList(),
) {

    public data class IgnoreEntry(
        public val raw: String,
        public val kindFilter: DriftKind?,
        public val sourcePattern: String,
    ) {
        private val hasWildcard: Boolean = '*' in sourcePattern || '?' in sourcePattern
        private val canonicalPattern: String? = Boot3To4PackageMap.canonicalize(sourcePattern)
            .takeIf { it != sourcePattern }

        public fun matches(drift: ConditionDrift, normalizeBoot3ToBoot4Packages: Boolean): Boolean {
            if (kindFilter != null && drift.kind != kindFilter) {
                return false
            }
            val candidateSources = buildList {
                add(drift.source)
                if (normalizeBoot3ToBoot4Packages) {
                    val canonical = Boot3To4PackageMap.canonicalize(drift.source)
                    if (canonical != drift.source) {
                        add(canonical)
                    }
                }
            }
            val candidatePatterns = buildList {
                add(sourcePattern)
                if (normalizeBoot3ToBoot4Packages && canonicalPattern != null) {
                    add(canonicalPattern)
                }
            }
            if (hasWildcard) {
                val simpleGlob = '.' !in sourcePattern
                val innerSimpleGlob = simpleGlob && '$' !in sourcePattern
                return candidateSources.any { source ->
                    val simpleName = source.substringAfterLast('.')
                    val innerName = if ('$' in simpleName) simpleName.substringAfterLast('$') else null
                    candidatePatterns.any { pattern ->
                        matchesGlob(source, pattern) ||
                            (simpleGlob && matchesGlob(simpleName, pattern)) ||
                            (innerSimpleGlob && innerName != null && matchesGlob(innerName, pattern))
                    }
                }
            }
            return candidateSources.any { source ->
                candidatePatterns.any { pattern ->
                    source == pattern ||
                        source.endsWith(".$pattern") ||
                        source.endsWith("\$$pattern")
                }
            }
        }
    }

    public val isEmpty: Boolean get() = entries.isEmpty()

    @JvmOverloads
    public fun matches(drift: ConditionDrift, normalizeBoot3ToBoot4Packages: Boolean = true): Boolean =
        entries.any { it.matches(drift, normalizeBoot3ToBoot4Packages) }

    public operator fun plus(other: DriftIgnoreRules): DriftIgnoreRules =
        DriftIgnoreRules(entries + other.entries)

    public companion object {
        public const val DEFAULT_IGNORE_FILE_NAME: String = ".boot-truth-ignore"
        private const val MAX_IGNORE_FILE_BYTES: Long = 2L * 1024L * 1024L

        @JvmField
        public val EMPTY: DriftIgnoreRules = DriftIgnoreRules(emptyList())

        @JvmStatic
        public fun fromPatterns(patterns: Iterable<String>): DriftIgnoreRules {
            val parsed = mutableListOf<IgnoreEntry>()
            for (rawInput in patterns) {
                for (segment in rawInput.split('\n', ',')) {
                    parseLine(segment)?.let { parsed += it }
                }
            }
            return DriftIgnoreRules(parsed)
        }

        @JvmStatic
        public fun fromFile(path: Path): DriftIgnoreRules {
            require(Files.isRegularFile(path)) { "BootTruth ignore file does not exist: $path" }
            val size = Files.size(path)
            require(size <= MAX_IGNORE_FILE_BYTES) {
                "BootTruth ignore file exceeds maximum allowed size (${MAX_IGNORE_FILE_BYTES / (1024 * 1024)} MB): $path"
            }
            val lines = Files.readAllLines(path, StandardCharsets.UTF_8)
            val parsed = lines.mapNotNull(::parseLine)
            return DriftIgnoreRules(parsed)
        }

        internal fun parseLine(line: String): IgnoreEntry? {
            val withoutComment = stripComment(line).trim()
            if (withoutComment.isEmpty()) return null

            val colonIdx = withoutComment.indexOf(':')
            if (colonIdx > 0) {
                val prefix = withoutComment.substring(0, colonIdx).trim().lowercase(Locale.ROOT)
                val kind = KIND_PREFIXES[prefix]
                if (kind != null) {
                    val pattern = withoutComment.substring(colonIdx + 1).trim()
                    require(pattern.isNotEmpty()) {
                        "Invalid BootTruth ignore entry '$withoutComment': missing source pattern after '$prefix:'."
                    }
                    return IgnoreEntry(raw = withoutComment, kindFilter = kind, sourcePattern = pattern)
                }
            }

            return IgnoreEntry(raw = withoutComment, kindFilter = null, sourcePattern = withoutComment)
        }

        private fun stripComment(line: String): String {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("#")) return ""
            for (i in 1 until line.length) {
                if (line[i] == '#' && line[i - 1].isWhitespace()) {
                    return line.substring(0, i)
                }
            }
            return line
        }

        /**
         * Linear-time O(N*M) wildcard matcher supporting `*` and `?` with zero regex
         * backtracking (immune to ReDoS regardless of consecutive `*` characters).
         */
        internal fun matchesGlob(text: String, pattern: String): Boolean {
            var t = 0
            var p = 0
            var starIdx = -1
            var matchIdx = 0

            while (t < text.length) {
                when {
                    p < pattern.length && (pattern[p] == '?' || pattern[p] == text[t]) -> {
                        t++
                        p++
                    }
                    p < pattern.length && pattern[p] == '*' -> {
                        starIdx = p
                        matchIdx = t
                        p++
                    }
                    starIdx != -1 -> {
                        p = starIdx + 1
                        matchIdx++
                        t = matchIdx
                    }
                    else -> return false
                }
            }

            while (p < pattern.length && pattern[p] == '*') {
                p++
            }
            return p == pattern.length
        }

        private val KIND_PREFIXES: Map<String, DriftKind> = mapOf(
            "regression" to DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE,
            "regressions" to DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE,
            "regression_positive_to_negative" to DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE,
            "disappeared" to DriftKind.DISAPPEARED_FROM_REPORT,
            "disappeared_from_report" to DriftKind.DISAPPEARED_FROM_REPORT,
            "split" to DriftKind.SPLIT_CLASS_WARNING,
            "split_warning" to DriftKind.SPLIT_CLASS_WARNING,
            "split_class_warning" to DriftKind.SPLIT_CLASS_WARNING,
            "activated" to DriftKind.ACTIVATED_NEGATIVE_TO_POSITIVE,
            "activated_negative_to_positive" to DriftKind.ACTIVATED_NEGATIVE_TO_POSITIVE,
            "added" to DriftKind.NEWLY_ADDED,
            "newly_added" to DriftKind.NEWLY_ADDED,
        )
    }
}
