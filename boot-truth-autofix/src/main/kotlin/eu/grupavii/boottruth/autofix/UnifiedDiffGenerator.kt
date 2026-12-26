package eu.grupavii.boottruth.autofix

import kotlin.math.max
import kotlin.math.min

/**
 * Generates standard `git apply`-compatible unified diffs (`--- a/...`, `+++ b/...`)
 * with 3 lines of surrounding context using an exact LCS diff (zero external dependencies).
 */
internal object UnifiedDiffGenerator {

    private enum class Op { EQUAL, DELETE, INSERT }
    private data class DiffLine(val op: Op, val text: String)

    fun generate(
        relativePath: String,
        originalText: String,
        patchedText: String,
        contextLines: Int = 3,
    ): String {
        if (originalText == patchedText) return ""
        val oldLines = splitLines(originalText)
        val newLines = splitLines(patchedText)
        val ops = computeDiff(oldLines, newLines)

        val changeIndices = ops.indices.filter { ops[it].op != Op.EQUAL }
        if (changeIndices.isEmpty()) return ""

        // Group nearby changes into hunks separated by > 2 * contextLines equal lines
        val hunks = mutableListOf<IntRange>()
        var hunkStart = max(0, changeIndices.first() - contextLines)
        var hunkEnd = min(ops.lastIndex, changeIndices.first() + contextLines)
        for (i in 1 until changeIndices.size) {
            val nextStart = max(0, changeIndices[i] - contextLines)
            val nextEnd = min(ops.lastIndex, changeIndices[i] + contextLines)
            if (nextStart <= hunkEnd + 1) {
                hunkEnd = max(hunkEnd, nextEnd)
            } else {
                hunks += hunkStart..hunkEnd
                hunkStart = nextStart
                hunkEnd = nextEnd
            }
        }
        hunks += hunkStart..hunkEnd

        val posixPath = relativePath.replace('\\', '/')
        return buildString {
            appendLine("--- a/$posixPath")
            appendLine("+++ b/$posixPath")
            for (hunk in hunks) {
                val slice = ops.subList(hunk.first, hunk.last + 1)
                var oldStart = 1
                var newStart = 1
                for (k in 0 until hunk.first) {
                    when (ops[k].op) {
                        Op.EQUAL -> { oldStart++; newStart++ }
                        Op.DELETE -> oldStart++
                        Op.INSERT -> newStart++
                    }
                }
                val oldCount = slice.count { it.op != Op.INSERT }
                val newCount = slice.count { it.op != Op.DELETE }
                val displayOldStart = if (oldCount == 0) oldStart - 1 else oldStart
                val displayNewStart = if (newCount == 0) newStart - 1 else newStart
                appendLine("@@ -$displayOldStart,$oldCount +$displayNewStart,$newCount @@")
                for (line in slice) {
                    val prefix = when (line.op) {
                        Op.EQUAL -> ' '
                        Op.DELETE -> '-'
                        Op.INSERT -> '+'
                    }
                    append(prefix).appendLine(line.text)
                }
            }
        }.trimEnd()
    }

    private fun splitLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val normalized = text.replace("\r\n", "\n").replace("\r", "\n")
        val trimmed = if (normalized.endsWith('\n')) normalized.dropLast(1) else normalized
        return if (trimmed.isEmpty()) listOf("") else trimmed.split('\n')
    }

    private fun computeDiff(a: List<String>, b: List<String>): List<DiffLine> {
        // Trim common prefix and suffix to keep DP matrix tiny even on large files
        var prefix = 0
        val minLen = min(a.size, b.size)
        while (prefix < minLen && a[prefix] == b[prefix]) {
            prefix++
        }
        var suffix = 0
        while (suffix < (minLen - prefix) && a[a.size - 1 - suffix] == b[b.size - 1 - suffix]) {
            suffix++
        }

        val midA = a.subList(prefix, a.size - suffix)
        val midB = b.subList(prefix, b.size - suffix)
        val n = midA.size
        val m = midB.size

        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (midA[i] == midB[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    max(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val result = ArrayList<DiffLine>(a.size + b.size)
        for (i in 0 until prefix) {
            result += DiffLine(Op.EQUAL, a[i])
        }
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                midA[i] == midB[j] -> {
                    result += DiffLine(Op.EQUAL, midA[i])
                    i++; j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    result += DiffLine(Op.DELETE, midA[i])
                    i++
                }
                else -> {
                    result += DiffLine(Op.INSERT, midB[j])
                    j++
                }
            }
        }
        while (i < n) {
            result += DiffLine(Op.DELETE, midA[i++])
        }
        while (j < m) {
            result += DiffLine(Op.INSERT, midB[j++])
        }
        for (k in (a.size - suffix) until a.size) {
            result += DiffLine(Op.EQUAL, a[k])
        }
        return result
    }
}
