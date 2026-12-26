package eu.grupavii.boottruth.autofix

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class YamlAndPropertiesPatcherTest {

    @Test
    fun `YamlPatcher moves nested Boot 3 keys to Boot 4 while preserving comments, blank lines, and sibling blocks`() {
        val original = """
            # Primary service config
            spring:
              application:
                name: payments-api
              data:
                # Keep redis untouched!
                redis:
                  host: redis.internal
                mongodb:
                  uri: mongodb://mongo.internal:27017/payments # production cluster
                  database: payments
        """.trimIndent() + "\n"

        val step1 = YamlPatcher.renameKey(original, "spring.data.mongodb.uri", "spring.mongodb.uri")
        assertThat(step1.changed).isTrue()
        assertThat(step1.conflictReason).isNull()

        val step2 = YamlPatcher.renameKey(step1.content, "spring.data.mongodb.database", "spring.mongodb.database")
        assertThat(step2.changed).isTrue()
        assertThat(step2.conflictReason).isNull()

        assertThat(step2.content)
            .contains("# Primary service config")
            .contains("# Keep redis untouched!")
            .contains("redis:\n      host: redis.internal")
            .contains("mongodb:\n    uri: mongodb://mongo.internal:27017/payments # production cluster")
            .contains("database: payments")
            .doesNotContain("    mongodb:")

        // Idempotent second run produces zero changes
        val idempotent = YamlPatcher.renameKey(step2.content, "spring.data.mongodb.uri", "spring.mongodb.uri")
        assertThat(idempotent.changed).isFalse()
        assertThat(idempotent.content).isEqualTo(step2.content)
    }

    @Test
    fun `YamlPatcher handles multi-document YAML profiles independently and detects conflicts with secret redaction`() {
        val multiDoc = """
            spring:
              data:
                mongodb:
                  password: SecretOldPassword!1
              mongodb:
                password: SecretNewPassword!2
            ---
            spring:
              config:
                activate:
                  on-profile: staging
              graphql:
                path: /api/graphql
        """.trimIndent() + "\n"

        // Doc 1 has conflicting target value -> skip with redacted reason
        val conflict = YamlPatcher.renameKey(multiDoc, "spring.data.mongodb.password", "spring.mongodb.password")
        assertThat(conflict.changed).isFalse()
        assertThat(conflict.conflictReason)
            .isNotNull()
            .contains("conflicts with legacy")
            .contains("<redacted>")
            .doesNotContain("SecretOldPassword!1")
            .doesNotContain("SecretNewPassword!2")

        // Doc 2 migrates cleanly without touching Doc 1
        val graphql = YamlPatcher.renameKey(multiDoc, "spring.graphql.path", "spring.graphql.http.path")
        assertThat(graphql.changed).isTrue()
        assertThat(graphql.content)
            .contains("http:\n      path: /api/graphql")
            .contains("on-profile: staging")
    }

    @Test
    fun `YamlPatcher supports inline dotted keys, block scalars, removeKey with skip value, and CRLF preservation`() {
        val crlfYaml = "spring.graphql.path: /v2/graphql\r\n" +
            "spring:\r\n" +
            "  session:\r\n" +
            "    store-type: redis\r\n" +
            "  banner:\r\n" +
            "    text: |\r\n" +
            "      spring.graphql.path: /not-a-real-key\r\n"

        val renamed = YamlPatcher.renameKey(crlfYaml, "spring.graphql.path", "spring.graphql.http.path")
        assertThat(renamed.changed).isTrue()
        assertThat(renamed.content)
            .startsWith("spring.graphql.http.path: /v2/graphql\r\n")
            .contains("      spring.graphql.path: /not-a-real-key\r\n")

        val removed = YamlPatcher.removeKey(renamed.content, "spring.session.store-type", skipIfValueEquals = "none")
        assertThat(removed.changed).isTrue()
        assertThat(removed.content).doesNotContain("store-type")
        assertThat(removed.content).contains("\r\n")

        // store-type: none is preserved
        val storeNone = "spring:\n  session:\n    store-type: none\n"
        assertThat(YamlPatcher.removeKey(storeNone, "spring.session.store-type", skipIfValueEquals = "none").changed)
            .isFalse()
    }

    @Test
    fun `PropertiesPatcher renames, removes, inserts near prefix, preserves comments and separators, and detects conflicts`() {
        val original = """
            # Database & cache settings
            spring.data.mongodb.uri = mongodb://user:SuperSecret@mongo:27017/orders
            spring.cache.caffeine.spec: maximumSize=5000
            spring.session.store-type=redis
        """.trimIndent() + "\n"

        val renamed = PropertiesPatcher.renameKey(original, "spring.data.mongodb.uri", "spring.mongodb.uri")
        assertThat(renamed.changed).isTrue()
        assertThat(renamed.content)
            .contains("# Database & cache settings")
            .contains("spring.mongodb.uri = mongodb://user:SuperSecret@mongo:27017/orders")

        val pinned = PropertiesPatcher.insertKeyIfAbsent(
            renamed.content,
            "spring.cache.type",
            "caffeine",
            nearPrefix = "spring.cache.caffeine",
        )
        assertThat(pinned.changed).isTrue()
        assertThat(pinned.content).contains("spring.cache.caffeine.spec: maximumSize=5000\nspring.cache.type=caffeine")

        val removed = PropertiesPatcher.removeKey(pinned.content, "spring.session.store-type", skipIfValueEquals = "none")
        assertThat(removed.changed).isTrue()
        assertThat(removed.content).doesNotContain("spring.session.store-type")

        // Conflict redacts URI credentials
        val conflictProps = """
            spring.data.mongodb.uri=mongodb://alice:PassA@host1/db
            spring.mongodb.uri=mongodb://bob:PassB@host2/db
        """.trimIndent()
        val conflict = PropertiesPatcher.renameKey(conflictProps, "spring.data.mongodb.uri", "spring.mongodb.uri")
        assertThat(conflict.changed).isFalse()
        assertThat(conflict.conflictReason)
            .contains("mongodb://***@host1/db")
            .contains("mongodb://***@host2/db")
            .doesNotContain("PassA")
            .doesNotContain("PassB")
    }
}
