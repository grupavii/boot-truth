package eu.grupavii.boottruth.junit

import com.mongodb.client.MongoClient
import com.mongodb.client.MongoClients
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration
import org.springframework.boot.mongodb.autoconfigure.MongoClientSettingsBuilderCustomizer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Executable Spring Boot 4.2 proof tests (zero Docker) for MongoDB silent traps:
 * - Missing `spring-boot-starter-data-mongodb` / `spring-boot-starter-mongodb`
 * - Legacy Boot 3 `spring.data.mongodb.{uri,host,database,ssl.*}` keys silently ignored on Boot 4 (`spring.mongodb.*`)
 * - Bare custom `@Bean MongoClient` silently dropping URI, host/port, database, replica-set, and TLS/SSL settings
 * - Healthy auto-configured `MongoAutoConfiguration` + `DataMongoAutoConfiguration` + `MongoClientSettingsBuilderCustomizer`
 */
class DataMongoTrapTest {

    private val mongoRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                MongoAutoConfiguration::class.java,
                DataMongoAutoConfiguration::class.java,
            ),
        )

    @Configuration(proxyBeanMethods = false)
    class BareCustomMongoClientConfig {
        @Bean(destroyMethod = "close")
        fun mongoClient(): MongoClient = MongoClients.create()
    }

    @Configuration(proxyBeanMethods = false)
    class RecommendedMongoCustomizerConfig {
        @Bean
        fun customMongoSettingsCustomizer(): MongoClientSettingsBuilderCustomizer =
            MongoClientSettingsBuilderCustomizer { builder ->
                builder.applicationName("boot-truth-proof")
            }
    }

    @Test
    fun `emits zero false positives when mongo properties are not configured`() {
        mongoRunner.run { context ->
            assertThat(context).hasNotFailed()
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
        }
    }

    @Test
    fun `BT-MONGO-001 and LIVE-MONGO-001 catch missing spring-boot-starter-data-mongodb auto-configuration`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "spring.mongodb.uri=mongodb://mongo.internal:27018/orders?tls=true",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-MONGO-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring-boot-starter-data-mongodb")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-MONGO-001")
                    .hasMessageContaining("0 MongoClient beans")
            }
    }

    @Test
    fun `LIVE-MONGO-001 catches legacy Boot 3 spring data mongodb connection keys silently ignored on Spring Boot 4`() {
        mongoRunner
            .withPropertyValues(
                "spring.data.mongodb.uri=mongodb://prod-mongo:27018/orders?tls=true",
                "spring.data.mongodb.database=orders",
                "spring.data.mongodb.ssl.enabled=true",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-MONGO-001")
                    .hasMessageContaining("spring.data.mongodb.uri")
                    .hasMessageContaining("spring.mongodb.uri")
                    .hasMessageContaining("spring.data.mongodb.database")
                    .hasMessageContaining("spring.data.mongodb.ssl.enabled")
            }
    }

    @Test
    fun `BT-MONGO-001 and LIVE-MONGO-001 catch bare custom MongoClient silently dropping URI, replicaSet, TLS, and database`() {
        mongoRunner
            .withUserConfiguration(BareCustomMongoClientConfig::class.java)
            .withPropertyValues(
                "spring.mongodb.host=mongo.internal",
                "spring.mongodb.port=27018",
                "spring.mongodb.database=orders",
                "spring.mongodb.replica-set-name=rs0",
                "spring.mongodb.ssl.enabled=true",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-MONGO-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("mongoClient")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-MONGO-001")
                    .hasMessageContaining("spring.mongodb.host")
                    .hasMessageContaining("spring.mongodb.port")
                    .hasMessageContaining("spring.mongodb.replica-set-name")
                    .hasMessageContaining("spring.mongodb.ssl.enabled")
            }
    }

    @Test
    fun `passes cleanly with auto-configured MongoAutoConfiguration using URI or host-port-database-TLS and customizer`() {
        mongoRunner
            .withUserConfiguration(RecommendedMongoCustomizerConfig::class.java)
            .withPropertyValues(
                "spring.mongodb.uri=mongodb://mongo.internal:27018/orders?replicaSet=rs0&tls=true",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("MongoAutoConfiguration#mongo")
            }

        mongoRunner
            .withPropertyValues(
                "spring.mongodb.host=mongo.internal",
                "spring.mongodb.port=27018",
                "spring.mongodb.database=orders",
                "spring.mongodb.replica-set-name=rs0",
                "spring.mongodb.ssl.enabled=true",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("MongoAutoConfiguration#mongo")
            }
    }
}
