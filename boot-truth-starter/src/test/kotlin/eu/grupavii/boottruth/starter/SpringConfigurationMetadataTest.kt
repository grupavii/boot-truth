package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.BuiltInLiveChecks
import eu.grupavii.boottruth.core.BuiltInRules
import eu.grupavii.boottruth.core.ClassicBridgeDetector
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.ObjectMapper

class SpringConfigurationMetadataTest {

    @Test
    fun `spring-configuration-metadata json is valid and covers all boot-truth properties and rule or live-check hints`() {
        val stream = this::class.java.classLoader
            .getResourceAsStream("META-INF/spring-configuration-metadata.json")
        assertThat(stream).isNotNull

        val root = ObjectMapper().readTree(stream!!)
        val groupNames = buildList {
            root.path("groups").forEach { node -> add(node.path("name").asString()) }
        }
        assertThat(groupNames).containsExactlyInAnyOrder(
            "boot-truth",
            "boot-truth.live-verification",
            "boot-truth.classic-bridge",
            "boot-truth.endpoint",
        )

        val propertyNames = buildList {
            root.path("properties").forEach { node -> add(node.path("name").asString()) }
        }
        assertThat(propertyNames).containsExactlyInAnyOrder(
            "boot-truth.enabled",
            "boot-truth.mode",
            "boot-truth.disabled-rules",
            "boot-truth.custom-rules",
            "boot-truth.live-verification.enabled",
            "boot-truth.live-verification.disabled-checks",
            "boot-truth.classic-bridge.enabled",
            "boot-truth.classic-bridge.severity",
            "boot-truth.classic-bridge.include-test-bridges",
            "boot-truth.endpoint.allow-live-override",
            "boot-truth.endpoint.cache-ttl",
        )

        val hintsByName = buildMap<String, List<String>> {
            root.path("hints").forEach { hint ->
                val values = buildList {
                    hint.path("values").forEach { valueNode -> add(valueNode.path("value").asString()) }
                }
                put(hint.path("name").asString(), values)
            }
        }

        val expectedRuleIds = BuiltInRules.defaults().map { it.id } + ClassicBridgeDetector.RULE_ID
        assertThat(hintsByName.getValue("boot-truth.disabled-rules"))
            .containsExactlyInAnyOrderElementsOf(expectedRuleIds)

        val expectedLiveCheckIds = BuiltInLiveChecks.defaults().map { it.id } + BuiltInLiveChecks.JPA_OPEN_IN_VIEW_WARNING.id
        assertThat(hintsByName.getValue("boot-truth.live-verification.disabled-checks"))
            .containsExactlyInAnyOrderElementsOf(expectedLiveCheckIds)
    }
}
