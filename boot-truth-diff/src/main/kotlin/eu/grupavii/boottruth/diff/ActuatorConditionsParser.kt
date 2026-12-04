package eu.grupavii.boottruth.diff

import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path

data class ConditionsSnapshot(
    val positiveMatches: Map<String, List<String>>,
    val negativeMatches: Map<String, List<String>>,
    val exclusions: Set<String>,
)

/**
 * Parses Spring Boot 3.x and 4.x `/actuator/conditions` JSON responses.
 * Supports multi-context payloads (`{ "contexts": { "application": { ... } } }`).
 */
class ActuatorConditionsParser(
    private val objectMapper: ObjectMapper = ObjectMapper(),
) {

    fun parse(path: Path): ConditionsSnapshot = parse(Files.readString(path))

    fun parse(json: String): ConditionsSnapshot {
        val root = objectMapper.readTree(json)
        val contextsNode = root.path("contexts")

        val positive = linkedMapOf<String, MutableList<String>>()
        val negative = linkedMapOf<String, MutableList<String>>()
        val exclusions = linkedSetOf<String>()

        if (contextsNode.isObject) {
            contextsNode.properties().forEach { (_, ctxNode) ->
                readContext(ctxNode, positive, negative, exclusions)
            }
        } else {
            readContext(root, positive, negative, exclusions)
        }

        return ConditionsSnapshot(
            positiveMatches = positive,
            negativeMatches = negative,
            exclusions = exclusions,
        )
    }

    private fun readContext(
        ctxNode: JsonNode,
        positive: MutableMap<String, MutableList<String>>,
        negative: MutableMap<String, MutableList<String>>,
        exclusions: MutableSet<String>,
    ) {
        val posNode = ctxNode.path("positiveMatches")
        if (posNode.isObject) {
            posNode.properties().forEach { (source, arr) ->
                val messages = mutableListOf<String>()
                if (arr.isArray) {
                    arr.forEach { item ->
                        val condition = item.path("condition").asString("")
                        val message = item.path("message").asString("")
                        messages += listOf(condition, message).filter { it.isNotBlank() }.joinToString(": ")
                    }
                }
                positive.getOrPut(source) { mutableListOf() }.addAll(messages)
            }
        }

        val negNode = ctxNode.path("negativeMatches")
        if (negNode.isObject) {
            negNode.properties().forEach { (source, obj) ->
                val messages = mutableListOf<String>()
                val notMatched = obj.path("notMatched")
                if (notMatched.isArray) {
                    notMatched.forEach { item ->
                        val condition = item.path("condition").asString("")
                        val message = item.path("message").asString("")
                        messages += listOf(condition, message).filter { it.isNotBlank() }.joinToString(": ")
                    }
                }
                negative.getOrPut(source) { mutableListOf() }.addAll(messages)
            }
        }

        val excNode = ctxNode.path("exclusions")
        if (excNode.isArray) {
            excNode.forEach { item ->
                val value = item.asString("")
                if (value.isNotBlank()) exclusions += value
            }
        }
    }
}
