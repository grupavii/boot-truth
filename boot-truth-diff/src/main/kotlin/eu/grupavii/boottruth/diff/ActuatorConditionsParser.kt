package eu.grupavii.boottruth.diff

import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path

public data class ConditionsSnapshot(
    public val positiveMatches: Map<String, List<String>>,
    public val negativeMatches: Map<String, List<String>>,
    public val exclusions: Set<String>,
)

/**
 * Parses Spring Boot 3.x and 4.x `/actuator/conditions` JSON responses.
 * Supports multi-context payloads (`{ "contexts": { "application": { ... } } }`).
 */
public class ActuatorConditionsParser @JvmOverloads constructor(
    private val objectMapper: ObjectMapper = ObjectMapper(),
) {

    public fun parse(path: Path): ConditionsSnapshot {
        require(Files.isRegularFile(path)) { "Conditions snapshot does not exist: $path" }
        val size = Files.size(path)
        require(size <= MAX_SNAPSHOT_BYTES) {
            "Conditions snapshot exceeds maximum allowed size (${MAX_SNAPSHOT_BYTES / (1024 * 1024)} MB): $path"
        }
        return parse(Files.readString(path))
    }

    public fun parse(json: String): ConditionsSnapshot {
        val root = objectMapper.readTree(json)
        require(root != null && root.isObject) {
            "Invalid /actuator/conditions snapshot: root JSON value must be an object."
        }
        val contextsNode = root.path("contexts")

        val positive = linkedMapOf<String, MutableList<String>>()
        val negative = linkedMapOf<String, MutableList<String>>()
        val exclusions = linkedSetOf<String>()

        if (contextsNode.isObject) {
            require(contextsNode.size() > 0) {
                "Invalid /actuator/conditions snapshot: 'contexts' object must contain at least one context."
            }
            contextsNode.properties().forEach { (ctxName, ctxNode) ->
                require(ctxNode.isObject) {
                    "Invalid /actuator/conditions snapshot: context '$ctxName' must be a JSON object."
                }
                readContext(ctxNode, positive, negative, exclusions)
            }
        } else {
            val hasDirectConditionsField =
                root.has("positiveMatches") ||
                    root.has("negativeMatches") ||
                    root.has("exclusions") ||
                    root.has("unconditionalClasses")
            require(hasDirectConditionsField) {
                "Invalid /actuator/conditions snapshot: expected 'contexts' object or top-level 'positiveMatches'/'negativeMatches'/'exclusions'."
            }
            readContext(root, positive, negative, exclusions)
        }

        return ConditionsSnapshot(
            positiveMatches = positive,
            negativeMatches = negative,
            exclusions = exclusions,
        )
    }

    public companion object {
        private const val MAX_SNAPSHOT_BYTES: Long = 50L * 1024L * 1024L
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
