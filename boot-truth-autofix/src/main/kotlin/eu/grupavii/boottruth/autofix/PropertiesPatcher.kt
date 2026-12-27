package eu.grupavii.boottruth.autofix

import java.util.Locale

internal data class PatchResult(
    val content: String,
    val changed: Boolean,
    val conflictReason: String? = null,
)

internal data class ConfigLeafEntry(
    val documentIndex: Int,
    val path: String,
    val normalizedValue: String,
)

/**
 * Format-preserving `.properties` patcher retaining comments (`#`, `!`), blank lines,
 * original key/value separators (`=` / `:`), line endings (`LF` / `CRLF`), and trailing newlines.
 */
internal object PropertiesPatcher {

    private data class ParsedPropLine(
        val lineIndex: Int,
        val rawKey: String,
        val normalizedKey: String,
        val separatorStart: Int,
        val rawValue: String,
    )

    fun findLineNumbers(content: String, canonicalKey: String): List<Int> {
        val lines = splitPreservingLines(content).lines
        val targetNorm = normalizeKey(canonicalKey)
        return parseLines(lines)
            .filter { it.normalizedKey == targetNorm }
            .map { it.lineIndex + 1 }
    }

    fun collectEntries(content: String): List<ConfigLeafEntry> {
        val lines = splitPreservingLines(content).lines
        return parseLines(lines).map { entry ->
            ConfigLeafEntry(
                documentIndex = 0,
                path = entry.rawKey,
                normalizedValue = entry.rawValue.trim(),
            )
        }
    }

    fun renameKey(
        content: String,
        oldCanonicalKey: String,
        newCanonicalKey: String,
    ): PatchResult {
        val split = splitPreservingLines(content)
        val lines = split.lines.toMutableList()
        val parsed = parseLines(lines)

        val oldNorm = normalizeKey(oldCanonicalKey)
        val newNorm = normalizeKey(newCanonicalKey)
        val oldEntry = parsed.firstOrNull { it.normalizedKey == oldNorm }
            ?: return PatchResult(content, changed = false)

        val existingNew = parsed.firstOrNull { it.normalizedKey == newNorm }
        if (existingNew != null) {
            if (existingNew.rawValue.trim() == oldEntry.rawValue.trim()) {
                lines.removeAt(oldEntry.lineIndex)
                return PatchResult(joinPreservingLines(lines, split.lineEnding, split.trailingNewline), changed = true)
            }
            val safeOld = AutoFixSanitizer.sanitizeValueForSummary(oldCanonicalKey, oldEntry.rawValue.trim())
            val safeNew = AutoFixSanitizer.sanitizeValueForSummary(newCanonicalKey, existingNew.rawValue.trim())
            return PatchResult(
                content = content,
                changed = false,
                conflictReason = "Target key '$newCanonicalKey' already exists with value '$safeNew' (conflicts with legacy '$oldCanonicalKey'='$safeOld').",
            )
        }

        val originalLine = lines[oldEntry.lineIndex]
        val leadingSpaces = originalLine.takeWhile { it == ' ' || it == '\t' }
        val suffix = originalLine.substring(oldEntry.separatorStart)
        lines[oldEntry.lineIndex] = leadingSpaces + newCanonicalKey + suffix
        return PatchResult(joinPreservingLines(lines, split.lineEnding, split.trailingNewline), changed = true)
    }

    fun removeKey(
        content: String,
        canonicalKey: String,
        skipIfValueEquals: String? = null,
    ): PatchResult {
        val split = splitPreservingLines(content)
        val lines = split.lines.toMutableList()
        val parsed = parseLines(lines)
        val targetNorm = normalizeKey(canonicalKey)
        val matches = parsed.filter { it.normalizedKey == targetNorm }
        if (matches.isEmpty()) return PatchResult(content, changed = false)

        if (skipIfValueEquals != null && matches.all { it.rawValue.trim().equals(skipIfValueEquals, ignoreCase = true) }) {
            return PatchResult(content, changed = false)
        }

        for (entry in matches.sortedByDescending { it.lineIndex }) {
            if (skipIfValueEquals == null || !entry.rawValue.trim().equals(skipIfValueEquals, ignoreCase = true)) {
                lines.removeAt(entry.lineIndex)
            }
        }
        val result = joinPreservingLines(lines, split.lineEnding, split.trailingNewline)
        return PatchResult(result, changed = result != content)
    }

    fun insertKeyIfAbsent(
        content: String,
        canonicalKey: String,
        value: String,
        nearPrefix: String? = null,
    ): PatchResult {
        val split = splitPreservingLines(content)
        val lines = split.lines.toMutableList()
        val parsed = parseLines(lines)
        val targetNorm = normalizeKey(canonicalKey)
        if (parsed.any { it.normalizedKey == targetNorm }) {
            return PatchResult(content, changed = false)
        }

        val newLine = "$canonicalKey=$value"
        val insertIdx = if (nearPrefix != null) {
            val prefixNorm = normalizeKey(nearPrefix)
            val lastMatch = parsed.lastOrNull {
                it.normalizedKey == prefixNorm || it.normalizedKey.startsWith("$prefixNorm.")
            }
            if (lastMatch != null) lastMatch.lineIndex + 1 else lines.size
        } else {
            lines.size
        }

        lines.add(insertIdx, newLine)
        return PatchResult(joinPreservingLines(lines, split.lineEnding, split.trailingNewline), changed = true)
    }

    private fun parseLines(lines: List<String>): List<ParsedPropLine> {
        val result = mutableListOf<ParsedPropLine>()
        var inContinuation = false
        for (i in lines.indices) {
            val line = lines[i]
            if (inContinuation) {
                inContinuation = endsWithUnescapedBackslash(line)
                continue
            }
            val trimmed = line.trimStart()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) {
                continue
            }
            val sepIdx = findSeparatorIndex(line)
            if (sepIdx <= 0) {
                inContinuation = endsWithUnescapedBackslash(line)
                continue
            }
            val rawKey = line.substring(0, sepIdx).trim()
            if (rawKey.isEmpty()) continue
            val valueStart = skipSeparator(line, sepIdx)
            val rawValue = line.substring(valueStart)
            result += ParsedPropLine(
                lineIndex = i,
                rawKey = rawKey,
                normalizedKey = normalizeKey(rawKey),
                separatorStart = sepIdx,
                rawValue = rawValue,
            )
            inContinuation = endsWithUnescapedBackslash(line)
        }
        return result
    }

    private fun findSeparatorIndex(line: String): Int {
        var i = 0
        while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
        while (i < line.length) {
            val ch = line[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == '=' || ch == ':') {
                return i
            }
            if (ch == ' ' || ch == '\t') {
                var j = i
                while (j < line.length && (line[j] == ' ' || line[j] == '\t')) j++
                if (j < line.length && (line[j] == '=' || line[j] == ':')) {
                    return i
                }
                return i
            }
            i++
        }
        return -1
    }

    private fun skipSeparator(line: String, sepIdx: Int): Int {
        var i = sepIdx
        while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
        if (i < line.length && (line[i] == '=' || line[i] == ':')) i++
        while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
        return i
    }

    private fun endsWithUnescapedBackslash(line: String): Boolean {
        var count = 0
        var i = line.lastIndex
        while (i >= 0 && line[i] == '\\') {
            count++
            i--
        }
        return count % 2 == 1
    }

    internal fun normalizeKey(key: String): String {
        val sb = StringBuilder(key.length)
        for (ch in key) {
            when {
                ch == '-' || ch == '_' -> continue
                else -> sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString().lowercase(Locale.ROOT)
    }

    internal data class SplitLines(
        val lines: List<String>,
        val lineEnding: String,
        val trailingNewline: Boolean,
    )

    internal fun splitPreservingLines(content: String): SplitLines {
        val lineEnding = if ("\r\n" in content) "\r\n" else "\n"
        val trailingNewline = content.endsWith("\n")
        if (content.isEmpty()) {
            return SplitLines(emptyList(), lineEnding, trailingNewline = false)
        }
        val normalized = content.replace("\r\n", "\n")
        val trimmed = if (trailingNewline) normalized.dropLast(1) else normalized
        val lines = if (trimmed.isEmpty()) listOf("") else trimmed.split('\n')
        return SplitLines(lines, lineEnding, trailingNewline)
    }

    internal fun joinPreservingLines(lines: List<String>, lineEnding: String, trailingNewline: Boolean): String {
        if (lines.isEmpty()) return ""
        val joined = lines.joinToString(separator = lineEnding)
        return if (trailingNewline) joined + lineEnding else joined
    }
}
