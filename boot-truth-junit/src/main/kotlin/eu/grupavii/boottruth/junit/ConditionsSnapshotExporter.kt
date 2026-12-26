package eu.grupavii.boottruth.junit

import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.util.ClassUtils
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * Exports a Spring Boot `/actuator/conditions`-compatible JSON snapshot directly from a live
 * [ConfigurableApplicationContext] or [ConditionEvaluationReport] during tests—without requiring
 * `spring-boot-starter-actuator` or booting an HTTP server.
 *
 * The exported JSON can be fed directly into `boot-truth-diff` (CLI, Gradle plugin, Maven plugin,
 * or GitHub Action) for Boot 3 -> 4 upgrade gates and staging -> prod drift checks.
 */
public object ConditionsSnapshotExporter {

    @JvmStatic
    public fun toJson(context: ConfigurableApplicationContext): String {
        val chain = generateSequence<ConfigurableApplicationContext>(context) {
            it.parent as? ConfigurableApplicationContext
        }.toList()

        val assignedIds = mutableListOf<String>()
        val usedIds = hashSetOf<String>()
        chain.forEachIndexed { idx, ctx ->
            val baseId = ctx.id.takeIf { it.isNotBlank() }
                ?: if (idx == 0) "application" else "application-$idx"
            var uniqueId = baseId
            var suffix = 1
            while (!usedIds.add(uniqueId)) {
                uniqueId = "$baseId-$suffix"
                suffix++
            }
            assignedIds += uniqueId
        }

        val contexts = linkedMapOf<String, ContextConditions>()
        chain.forEachIndexed { idx, ctx ->
            val contextId = assignedIds[idx]
            val parentId = if (idx + 1 < assignedIds.size) assignedIds[idx + 1] else null
            val report = ConditionEvaluationReport.get(ctx.beanFactory)
            contexts[contextId] = ContextConditions(
                parentId = parentId,
                report = report,
            )
        }
        return serializeContexts(contexts)
    }

    @JvmStatic
    @JvmOverloads
    public fun toJson(
        report: ConditionEvaluationReport,
        contextId: String = "application",
    ): String {
        val normalizedId = contextId.ifBlank { "application" }
        return serializeContexts(
            linkedMapOf(
                normalizedId to ContextConditions(parentId = null, report = report),
            ),
        )
    }

    @JvmStatic
    public fun export(context: ConfigurableApplicationContext, outputPath: Path): Path {
        val json = toJson(context)
        outputPath.parent?.let { Files.createDirectories(it) }
        Files.writeString(outputPath, json, StandardCharsets.UTF_8)
        return outputPath
    }

    private data class ContextConditions(
        val parentId: String?,
        val report: ConditionEvaluationReport,
    )

    private data class ConditionMessage(
        val condition: String,
        val message: String,
    )

    private fun serializeContexts(contexts: Map<String, ContextConditions>): String = buildString {
        appendLine("{")
        appendLine("  \"contexts\": {")
        val entries = contexts.entries.toList()
        entries.forEachIndexed { idx, (contextId, ctx) ->
            append("    ")
            append(quote(contextId))
            appendLine(": {")
            appendContextBody(this, ctx)
            append("    }")
            if (idx < entries.lastIndex) append(',')
            appendLine()
        }
        appendLine("  }")
        append("}")
    }

    private fun appendContextBody(sb: StringBuilder, ctx: ContextConditions) {
        val positiveMatches = sortedMapOf<String, List<ConditionMessage>>()
        val negativeMatches = sortedMapOf<String, Pair<List<ConditionMessage>, List<ConditionMessage>>>()

        for ((source, outcomes) in ctx.report.conditionAndOutcomesBySource) {
            if (outcomes.isFullMatch) {
                positiveMatches[source] = outcomes.map { item ->
                    ConditionMessage(
                        condition = ClassUtils.getShortName(item.condition.javaClass),
                        message = item.outcome.message.orEmpty(),
                    )
                }
            } else {
                val notMatched = mutableListOf<ConditionMessage>()
                val matched = mutableListOf<ConditionMessage>()
                for (item in outcomes) {
                    val entry = ConditionMessage(
                        condition = ClassUtils.getShortName(item.condition.javaClass),
                        message = item.outcome.message.orEmpty(),
                    )
                    if (item.outcome.isMatch) {
                        matched += entry
                    } else {
                        notMatched += entry
                    }
                }
                negativeMatches[source] = notMatched to matched
            }
        }

        val exclusions = ctx.report.exclusions.sorted()
        val unconditionalClasses = ctx.report.unconditionalClasses.sorted()

        // positiveMatches
        sb.append("      \"positiveMatches\": {")
        if (positiveMatches.isEmpty()) {
            sb.appendLine("},")
        } else {
            sb.appendLine()
            val posEntries = positiveMatches.entries.toList()
            posEntries.forEachIndexed { idx, (source, items) ->
                sb.append("        ").append(quote(source)).append(": ")
                appendMessageArray(sb, items, indent = "        ")
                if (idx < posEntries.lastIndex) sb.append(',')
                sb.appendLine()
            }
            sb.appendLine("      },")
        }

        // negativeMatches
        sb.append("      \"negativeMatches\": {")
        if (negativeMatches.isEmpty()) {
            sb.appendLine("},")
        } else {
            sb.appendLine()
            val negEntries = negativeMatches.entries.toList()
            negEntries.forEachIndexed { idx, (source, pair) ->
                val (notMatched, matched) = pair
                sb.append("        ").append(quote(source)).appendLine(": {")
                sb.append("          \"notMatched\": ")
                appendMessageArray(sb, notMatched, indent = "          ")
                sb.appendLine(",")
                sb.append("          \"matched\": ")
                appendMessageArray(sb, matched, indent = "          ")
                sb.appendLine()
                sb.append("        }")
                if (idx < negEntries.lastIndex) sb.append(',')
                sb.appendLine()
            }
            sb.appendLine("      },")
        }

        // unconditionalClasses
        sb.append("      \"unconditionalClasses\": ")
        appendStringArray(sb, unconditionalClasses, indent = "      ")
        sb.appendLine(",")

        // exclusions
        sb.append("      \"exclusions\": ")
        appendStringArray(sb, exclusions, indent = "      ")
        if (ctx.parentId != null) {
            sb.appendLine(",")
            sb.append("      \"parentId\": ").appendLine(quote(ctx.parentId))
        } else {
            sb.appendLine()
        }
    }

    private fun appendMessageArray(sb: StringBuilder, items: List<ConditionMessage>, indent: String) {
        if (items.isEmpty()) {
            sb.append("[]")
            return
        }
        sb.appendLine("[")
        items.forEachIndexed { idx, item ->
            sb.append(indent).appendLine("  {")
            sb.append(indent).append("    \"condition\": ").append(quote(item.condition)).appendLine(",")
            sb.append(indent).append("    \"message\": ").appendLine(quote(item.message))
            sb.append(indent).append("  }")
            if (idx < items.lastIndex) sb.append(',')
            sb.appendLine()
        }
        sb.append(indent).append(']')
    }

    private fun appendStringArray(sb: StringBuilder, items: List<String>, indent: String) {
        if (items.isEmpty()) {
            sb.append("[]")
            return
        }
        sb.appendLine("[")
        items.forEachIndexed { idx, value ->
            sb.append(indent).append("  ").append(quote(value))
            if (idx < items.lastIndex) sb.append(',')
            sb.appendLine()
        }
        sb.append(indent).append(']')
    }

    private fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append(String.format(Locale.ROOT, "\\u%04x", ch.code))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }
}
