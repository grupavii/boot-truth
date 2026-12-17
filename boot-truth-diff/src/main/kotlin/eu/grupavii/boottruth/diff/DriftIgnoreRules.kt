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
class DriftIgnoreRules(
    val entries: List<IgnoreEntry> = emptyList(),
) {

    data class IgnoreEntry(
        val raw: String,
        val kindFilter: DriftKind?,
        val sourcePattern: String,
    ) {
        private val regex: Regex? = if ('*' in sourcePattern || '?' in sourcePattern) {
            globToRegex(sourcePattern)
        } else {
            null
        }

        fun matches(drift: ConditionDrift, normalizeBoot3ToBoot4Packages: Boolean): Boolean {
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
                if (normalizeBoot3ToBoot4Packages && regex == null) {
                    val canonicalPattern = Boot3To4PackageMap.canonicalize(sourcePattern)
                    if (canonicalPattern != sourcePattern) {
                        add(canonicalPattern)
                    }
                }
            }
            if (regex != null) {
                val canonicalRegex = if (normalizeBoot3ToBoot4Packages) {
                    val canonicalPattern = Boot3To4PackageMap.canonicalize(sourcePattern)
                    if (canonicalPattern != sourcePattern) globToRegex(canonicalPattern) else null
                } else {
                    null
                }
                return candidateSources.any { source ->
                    regex.matches(source) ||
                        (canonicalRegex != null && canonicalRegex.matches(source)) ||
                        (!sourcePattern.contains('.') && regex.matches(source.substringAfterLast('.')))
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

    val isEmpty: Boolean get() = entries.isEmpty()

    fun matches(drift: ConditionDrift, normalizeBoot3ToBoot4Packages: Boolean = true): Boolean =
        entries.any { it.matches(drift, normalizeBoot3ToBoot4Packages) }

    operator fun plus(other: DriftIgnoreRules): DriftIgnoreRules =
        DriftIgnoreRules(entries + other.entries)

    companion object {
        const val DEFAULT_IGNORE_FILE_NAME: String = ".boot-truth-ignore"

        val EMPTY: DriftIgnoreRules = DriftIgnoreRules(emptyList())

        @JvmStatic
        fun fromPatterns(patterns: Iterable<String>): DriftIgnoreRules {
            val parsed = mutableListOf<IgnoreEntry>()
            for (rawInput in patterns) {
                for (segment in rawInput.split('\n', ',')) {
                    parseLine(segment)?.let { parsed += it }
                }
            }
            return DriftIgnoreRules(parsed)
        }

        @JvmStatic
        fun fromFile(path: Path): DriftIgnoreRules {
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
            val hashIdx = line.indexOf(" #")
            return if (hashIdx >= 0) line.substring(0, hashIdx) else line
        }

        private fun globToRegex(glob: String): Regex {
            val sb = StringBuilder("^")
            for (ch in glob) {
                when (ch) {
                    '*' -> sb.append(".*")
                    '?' -> sb.append('.')
                    '.', '(', ')', '+', '|', '^', '$', '@', '%', '[', ']', '{', '}', '\\' -> {
                        sb.append('\\').append(ch)
                    }
                    else -> sb.append(ch)
                }
            }
            sb.append('$')
            return Regex(sb.toString())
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
