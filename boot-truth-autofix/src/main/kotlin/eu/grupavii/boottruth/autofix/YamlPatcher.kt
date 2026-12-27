package eu.grupavii.boottruth.autofix

import java.util.Locale

/**
 * Format-preserving, indentation-aware YAML patcher designed for Spring Boot `application*.yml` files.
 *
 * Guarantees:
 * - Preserves 100% of comments (`#`), blank lines, multi-document `---` profile separators,
 *   quoted scalars, key ordering, and original `LF`/`CRLF` line endings.
 * - Handles both nested mappings (`spring:\n  data:\n    mongodb:\n      uri: ...`) and
 *   inline dotted keys (`spring.data.mongodb.uri: ...`).
 * - Skips YAML block scalars (`|`, `>`, `|-`, `>-`) and sequence items (`- ...`) safely.
 * - Detects conflicts per YAML document when a Boot 4 target key already exists with a different value.
 */
internal object YamlPatcher {

    private data class YamlNode(
        val lineIndex: Int,
        val indent: Int,
        val rawKeyToken: String,
        val segments: List<String>,
        val fullPath: String,
        val normalizedPath: String,
        val hasInlineValue: Boolean,
        val rawValuePart: String, // everything after ':' (including leading space and inline comment)
        val normalizedValue: String,
    )

    private data class DocumentRange(
        val docIndex: Int,
        val startLine: Int, // inclusive (line after '---' or 0)
        val endLine: Int, // exclusive
    )

    fun findLineNumbers(content: String, canonicalPath: String): List<Int> {
        val split = PropertiesPatcher.splitPreservingLines(content)
        val docs = splitDocuments(split.lines)
        val targetNorm = PropertiesPatcher.normalizeKey(canonicalPath)
        val hits = mutableListOf<Int>()
        for (doc in docs) {
            val nodes = parseDocumentNodes(split.lines, doc)
            for (node in nodes) {
                if (node.hasInlineValue && node.normalizedPath == targetNorm) {
                    hits += node.lineIndex + 1
                }
            }
        }
        return hits
    }

    fun collectEntries(content: String): List<ConfigLeafEntry> {
        val split = PropertiesPatcher.splitPreservingLines(content)
        val docs = splitDocuments(split.lines)
        val result = mutableListOf<ConfigLeafEntry>()
        for (doc in docs) {
            val nodes = parseDocumentNodes(split.lines, doc)
            for (node in nodes) {
                if (node.hasInlineValue) {
                    result += ConfigLeafEntry(
                        documentIndex = doc.docIndex,
                        path = node.fullPath,
                        normalizedValue = node.normalizedValue,
                    )
                }
            }
        }
        return result
    }

    fun renameKey(
        content: String,
        oldCanonicalPath: String,
        newCanonicalPath: String,
    ): PatchResult {
        val split = PropertiesPatcher.splitPreservingLines(content)
        var currentLines = split.lines.toMutableList()
        var anyChanged = false
        var firstConflict: String? = null

        val oldNorm = PropertiesPatcher.normalizeKey(oldCanonicalPath)
        val newNorm = PropertiesPatcher.normalizeKey(newCanonicalPath)
        val docCount = splitDocuments(currentLines).size

        for (docIdx in 0 until docCount) {
            val doc = splitDocuments(currentLines).getOrNull(docIdx) ?: break
            val nodes = parseDocumentNodes(currentLines, doc)
            val oldNode = nodes.firstOrNull { it.hasInlineValue && it.normalizedPath == oldNorm } ?: continue

            val existingNew = nodes.firstOrNull { it.hasInlineValue && it.normalizedPath == newNorm }
            if (existingNew != null) {
                if (existingNew.normalizedValue == oldNode.normalizedValue) {
                    currentLines = removeLeafAndPruneEmptyAncestors(currentLines, doc, oldNode.lineIndex)
                    anyChanged = true
                } else if (firstConflict == null) {
                    val safeOld = AutoFixSanitizer.sanitizeValueForSummary(oldCanonicalPath, oldNode.normalizedValue)
                    val safeNew = AutoFixSanitizer.sanitizeValueForSummary(newCanonicalPath, existingNew.normalizedValue)
                    firstConflict = "Target key '$newCanonicalPath' already exists in document #${docIdx + 1} with value '$safeNew' (conflicts with legacy '$oldCanonicalPath'='$safeOld')."
                }
                continue
            }

            // Fast path 1: leaf line itself uses dotted key at top level or shares exact parent path
            val oldParentPath = oldNode.fullPath.substringBeforeLast('.', "")
            val newParentPath = newCanonicalPath.substringBeforeLast('.', "")
            val newLeafKey = newCanonicalPath.substringAfterLast('.')
            if (oldNode.segments.size > 1 && oldNode.indent == 0 && oldNode.normalizedPath == oldNorm) {
                currentLines[oldNode.lineIndex] = "$newCanonicalPath:${oldNode.rawValuePart}"
                anyChanged = true
                continue
            }
            if (oldParentPath.isNotEmpty() &&
                PropertiesPatcher.normalizeKey(oldParentPath) == PropertiesPatcher.normalizeKey(newParentPath) &&
                oldNode.segments.size == 1
            ) {
                val leading = " ".repeat(oldNode.indent)
                currentLines[oldNode.lineIndex] = "$leading$newLeafKey:${oldNode.rawValuePart}"
                anyChanged = true
                continue
            }

            // Cross-branch move: remove old leaf (pruning empty legacy ancestors) and insert at target path
            val rawValuePart = oldNode.rawValuePart
            currentLines = removeLeafAndPruneEmptyAncestors(currentLines, doc, oldNode.lineIndex)
            val updatedDoc = splitDocuments(currentLines)[docIdx]
            currentLines = insertPathInDocument(
                lines = currentLines,
                doc = updatedDoc,
                canonicalPath = newCanonicalPath,
                rawValuePart = rawValuePart,
            )
            anyChanged = true
        }

        if (!anyChanged) {
            return PatchResult(content, changed = false, conflictReason = firstConflict)
        }
        val joined = PropertiesPatcher.joinPreservingLines(currentLines, split.lineEnding, split.trailingNewline)
        return PatchResult(joined, changed = joined != content, conflictReason = firstConflict)
    }

    fun removeKey(
        content: String,
        canonicalPath: String,
        skipIfValueEquals: String? = null,
    ): PatchResult {
        val split = PropertiesPatcher.splitPreservingLines(content)
        var currentLines = split.lines.toMutableList()
        var anyChanged = false
        val targetNorm = PropertiesPatcher.normalizeKey(canonicalPath)
        val docCount = splitDocuments(currentLines).size

        for (docIdx in 0 until docCount) {
            val doc = splitDocuments(currentLines).getOrNull(docIdx) ?: break
            val nodes = parseDocumentNodes(currentLines, doc)
            val match = nodes.firstOrNull { it.hasInlineValue && it.normalizedPath == targetNorm } ?: continue
            if (skipIfValueEquals != null && match.normalizedValue.equals(skipIfValueEquals, ignoreCase = true)) {
                continue
            }
            currentLines = removeLeafAndPruneEmptyAncestors(currentLines, doc, match.lineIndex)
            anyChanged = true
        }

        if (!anyChanged) return PatchResult(content, changed = false)
        val joined = PropertiesPatcher.joinPreservingLines(currentLines, split.lineEnding, split.trailingNewline)
        return PatchResult(joined, changed = joined != content)
    }

    fun insertKeyIfAbsent(
        content: String,
        canonicalPath: String,
        value: String,
        onlyInDocumentsMatchingPrefix: String? = null,
    ): PatchResult {
        val split = PropertiesPatcher.splitPreservingLines(content)
        var currentLines = split.lines.toMutableList()
        var anyChanged = false
        val targetNorm = PropertiesPatcher.normalizeKey(canonicalPath)
        val triggerNorm = onlyInDocumentsMatchingPrefix?.let(PropertiesPatcher::normalizeKey)
        val docCount = splitDocuments(currentLines).size

        for (docIdx in 0 until docCount) {
            val doc = splitDocuments(currentLines).getOrNull(docIdx) ?: break
            val nodes = parseDocumentNodes(currentLines, doc)
            if (nodes.any { it.hasInlineValue && it.normalizedPath == targetNorm }) {
                continue
            }
            if (triggerNorm != null) {
                val hasTrigger = nodes.any {
                    it.normalizedPath == triggerNorm || it.normalizedPath.startsWith("$triggerNorm.")
                }
                if (!hasTrigger) continue
            } else if (docIdx > 0) {
                continue
            }
            currentLines = insertPathInDocument(
                lines = currentLines,
                doc = doc,
                canonicalPath = canonicalPath,
                rawValuePart = " $value",
            )
            anyChanged = true
        }

        if (!anyChanged) return PatchResult(content, changed = false)
        val joined = PropertiesPatcher.joinPreservingLines(currentLines, split.lineEnding, split.trailingNewline)
        return PatchResult(joined, changed = joined != content)
    }

    private fun splitDocuments(lines: List<String>): List<DocumentRange> {
        val separators = mutableListOf<Int>()
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed == "---" || trimmed.startsWith("--- ")) {
                separators += i
            }
        }
        if (separators.isEmpty()) {
            return listOf(DocumentRange(0, 0, lines.size))
        }
        val docs = mutableListOf<DocumentRange>()
        var docIdx = 0
        if (separators.first() > 0 && lines.subList(0, separators.first()).any { it.trim().isNotEmpty() && !it.trim().startsWith("#") }) {
            docs += DocumentRange(docIdx++, 0, separators.first())
        }
        for (s in separators.indices) {
            val start = separators[s] + 1
            val end = if (s + 1 < separators.size) separators[s + 1] else lines.size
            docs += DocumentRange(docIdx++, start, end)
        }
        return docs
    }

    private fun parseDocumentNodes(lines: List<String>, doc: DocumentRange): List<YamlNode> {
        val nodes = mutableListOf<YamlNode>()
        val stack = mutableListOf<Pair<Int, List<String>>>() // (indent, segments)
        var blockScalarIndent: Int? = null
        var sequenceIndent: Int? = null

        for (i in doc.startLine until doc.endLine) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed == "...") {
                continue
            }
            val indent = line.indexOfFirst { it != ' ' }.let { if (it < 0) line.length else it }

            // Skip multiline block scalar content (|, >, |-, >-)
            if (blockScalarIndent != null) {
                if (indent > blockScalarIndent) {
                    continue
                } else {
                    blockScalarIndent = null
                }
            }

            // Skip sequence items (`- ...`) and their children
            if (sequenceIndent != null) {
                if (indent > sequenceIndent) {
                    continue
                } else {
                    sequenceIndent = null
                }
            }
            if (trimmed.startsWith("- ") || trimmed == "-") {
                sequenceIndent = indent
                continue
            }

            val colonIdx = findMappingColon(line, indent)
            if (colonIdx < 0) continue

            val rawKeyToken = line.substring(indent, colonIdx).trim()
            if (rawKeyToken.isEmpty()) continue
            val segments = splitKeySegments(rawKeyToken)

            while (stack.isNotEmpty() && stack.last().first >= indent) {
                stack.removeAt(stack.lastIndex)
            }
            val ancestorSegments = stack.flatMap { it.second }
            val allSegments = ancestorSegments + segments
            val fullPath = allSegments.joinToString(".")
            val rawValuePart = line.substring(colonIdx + 1)
            val valueNoComment = stripInlineComment(rawValuePart).trim()

            val isBlockScalarHeader = valueNoComment in setOf("|", ">", "|-", ">-", "|+", ">+")
            if (isBlockScalarHeader) {
                blockScalarIndent = indent
            }
            val hasInlineValue = valueNoComment.isNotEmpty() && !isBlockScalarHeader && !valueNoComment.startsWith("{") && !valueNoComment.startsWith("[")
            val isInlineCollection = valueNoComment.startsWith("[") || valueNoComment.startsWith("{")

            nodes += YamlNode(
                lineIndex = i,
                indent = indent,
                rawKeyToken = rawKeyToken,
                segments = segments,
                fullPath = fullPath,
                normalizedPath = PropertiesPatcher.normalizeKey(fullPath),
                hasInlineValue = hasInlineValue || isInlineCollection,
                rawValuePart = rawValuePart,
                normalizedValue = unquoteYamlScalar(valueNoComment),
            )

            if (!hasInlineValue && !isInlineCollection && !isBlockScalarHeader) {
                stack += indent to segments
            }
        }
        return nodes
    }

    private fun removeLeafAndPruneEmptyAncestors(
        lines: MutableList<String>,
        doc: DocumentRange,
        leafLineIndex: Int,
    ): MutableList<String> {
        val mutable = lines.toMutableList()
        val leafIndent = indentOf(mutable[leafLineIndex])
        mutable.removeAt(leafLineIndex)

        var currentEnd = doc.endLine - 1
        var childIndent = leafIndent
        var scanIdx = leafLineIndex - 1

        while (scanIdx >= doc.startLine) {
            val line = mutable[scanIdx]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                scanIdx--
                continue
            }
            val indent = indentOf(line)
            if (indent >= childIndent) {
                scanIdx--
                continue
            }
            // Found parent mapping line at indent < childIndent
            val colonIdx = findMappingColon(line, indent)
            val isMappingHeader = colonIdx > 0 && stripInlineComment(line.substring(colonIdx + 1)).trim().isEmpty()
            if (!isMappingHeader) break

            // Check if this parent still has any non-blank children (including comments) before next sibling
            var hasChildren = false
            var k = scanIdx + 1
            while (k < currentEnd) {
                val nextLine = mutable[k]
                val nextTrimmed = nextLine.trim()
                if (nextTrimmed.isEmpty()) {
                    k++
                    continue
                }
                val nextIndent = indentOf(nextLine)
                if (nextIndent > indent) {
                    hasChildren = true
                    break
                } else {
                    break
                }
            }

            if (!hasChildren) {
                mutable.removeAt(scanIdx)
                currentEnd--
                childIndent = indent
                scanIdx--
            } else {
                break
            }
        }
        return mutable
    }

    private fun insertPathInDocument(
        lines: MutableList<String>,
        doc: DocumentRange,
        canonicalPath: String,
        rawValuePart: String,
    ): MutableList<String> {
        val mutable = lines.toMutableList()
        val nodes = parseDocumentNodes(mutable, doc)
        val indentStep = detectIndentStep(nodes)
        val targetSegments = canonicalPath.split('.')

        // Find deepest existing mapping header matching a prefix of targetSegments
        var bestDepth = 0
        var bestNode: YamlNode? = null
        for (depth in (targetSegments.size - 1) downTo 1) {
            val prefixPath = targetSegments.subList(0, depth).joinToString(".")
            val normPrefix = PropertiesPatcher.normalizeKey(prefixPath)
            val match = nodes.firstOrNull { !it.hasInlineValue && it.normalizedPath == normPrefix }
            if (match != null) {
                bestDepth = depth
                bestNode = match
                break
            }
        }

        val remainingSegments = targetSegments.subList(bestDepth, targetSegments.size)
        val baseIndent = if (bestNode != null) bestNode.indent + indentStep else 0
        val newLines = mutableListOf<String>()
        for (idx in remainingSegments.indices) {
            val seg = remainingSegments[idx]
            val indentStr = " ".repeat(baseIndent + idx * indentStep)
            if (idx == remainingSegments.lastIndex) {
                newLines += "$indentStr$seg:$rawValuePart"
            } else {
                newLines += "$indentStr$seg:"
            }
        }

        val insertIdx = if (bestNode != null) {
            findBlockEndLine(mutable, doc, bestNode.lineIndex, bestNode.indent)
        } else {
            var end = doc.endLine
            while (end > doc.startLine && mutable[end - 1].trim().isEmpty()) {
                end--
            }
            end
        }

        mutable.addAll(insertIdx, newLines)
        return mutable
    }

    private fun findBlockEndLine(
        lines: List<String>,
        doc: DocumentRange,
        headerLineIndex: Int,
        headerIndent: Int,
    ): Int {
        var lastChildLine = headerLineIndex
        var k = headerLineIndex + 1
        while (k < doc.endLine) {
            val line = lines[k]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                k++
                continue
            }
            val indent = indentOf(line)
            if (indent > headerIndent) {
                lastChildLine = k
                k++
            } else {
                break
            }
        }
        return lastChildLine + 1
    }

    private fun detectIndentStep(nodes: List<YamlNode>): Int {
        val positiveIndents = nodes.map { it.indent }.filter { it > 0 }.sorted()
        return positiveIndents.firstOrNull()?.coerceIn(2, 4) ?: 2
    }

    private fun indentOf(line: String): Int =
        line.indexOfFirst { it != ' ' }.let { if (it < 0) line.length else it }

    private fun findMappingColon(line: String, start: Int): Int {
        var inSingle = false
        var inDouble = false
        var i = start
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '\'' && !inDouble -> inSingle = !inSingle
                ch == '"' && !inSingle && (i == 0 || line[i - 1] != '\\') -> inDouble = !inDouble
                ch == '#' && !inSingle && !inDouble && (i == 0 || line[i - 1].isWhitespace()) -> return -1
                ch == ':' && !inSingle && !inDouble -> {
                    if (i + 1 == line.length || line[i + 1].isWhitespace()) {
                        return i
                    }
                }
            }
            i++
        }
        return -1
    }

    private fun splitKeySegments(rawKey: String): List<String> {
        val trimmed = rawKey.trim()
        if ((trimmed.startsWith('"') && trimmed.endsWith('"')) || (trimmed.startsWith('\'') && trimmed.endsWith('\''))) {
            return listOf(trimmed.substring(1, trimmed.length - 1))
        }
        return trimmed.split('.').filter { it.isNotEmpty() }
    }

    private fun stripInlineComment(rawValue: String): String {
        var inSingle = false
        var inDouble = false
        for (i in rawValue.indices) {
            val ch = rawValue[i]
            when {
                ch == '\'' && !inDouble -> inSingle = !inSingle
                ch == '"' && !inSingle && (i == 0 || rawValue[i - 1] != '\\') -> inDouble = !inDouble
                ch == '#' && !inSingle && !inDouble && (i == 0 || rawValue[i - 1].isWhitespace()) -> {
                    return rawValue.substring(0, i)
                }
            }
        }
        return rawValue
    }

    private fun unquoteYamlScalar(value: String): String {
        val trimmed = value.trim()
        return when {
            trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"') ->
                trimmed.substring(1, trimmed.length - 1)
            trimmed.length >= 2 && trimmed.startsWith('\'') && trimmed.endsWith('\'') ->
                trimmed.substring(1, trimmed.length - 1)
            else -> trimmed
        }
    }
}
