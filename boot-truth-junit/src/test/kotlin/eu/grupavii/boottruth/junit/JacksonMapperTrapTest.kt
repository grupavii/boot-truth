package eu.grupavii.boottruth.junit

import com.fasterxml.jackson.annotation.JsonInclude
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.PropertyNamingStrategies
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.json.JsonMapper

/**
 * Trap proof:
 * Registering a second `@Bean JsonMapper` (or `@Bean ObjectMapper` in Boot 3) anywhere in the
 * application triggers `@ConditionalOnMissingBean` on `JacksonAutoConfiguration#jacksonJsonMapper`,
 * silently killing every `spring.jackson.*` setting (`BT-JACKSON-001` + `LIVE-JACKSON-001`).
 */
class JacksonMapperTrapTest {

    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    class BareSecondMapperConfig {
        @Bean
        fun auxiliaryJsonMapper(): JsonMapper = JsonMapper.builder().build()
    }

    @Configuration(proxyBeanMethods = false)
    class PrimarySecondMapperConfig {
        @Bean
        @org.springframework.context.annotation.Primary
        fun primaryCustomJsonMapper(): JsonMapper = JsonMapper.builder().build()
    }

    @Configuration(proxyBeanMethods = false)
    class BareObjectMapperConfig {
        @Bean
        fun customObjectMapper(): ObjectMapper = ObjectMapper()
    }

    @Configuration(proxyBeanMethods = false)
    class NonDefaultCandidateAuxiliaryMapperConfig {
        @Bean(defaultCandidate = false)
        fun auxiliaryJsonMapper(): JsonMapper = JsonMapper.builder().build()
    }

    @Configuration(proxyBeanMethods = false)
    class CustomizerConfig {
        @Bean
        fun customJsonMapperBuilderCustomizer(): JsonMapperBuilderCustomizer =
            JsonMapperBuilderCustomizer { builder ->
                builder.enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            }
    }

    @Configuration(proxyBeanMethods = false)
    class BuilderBackedCustomMapperConfig {
        @Bean
        fun customJsonMapper(builder: JsonMapper.Builder): JsonMapper = builder.build()
    }

    @Test
    fun `BT-JACKSON-001 and LIVE-JACKSON-001 catch a second JsonMapper bean silently killing every spring jackson setting`() {
        runner
            .withUserConfiguration(BareSecondMapperConfig::class.java)
            .withPropertyValues(
                "spring.jackson.property-naming-strategy=SNAKE_CASE",
                "spring.jackson.default-property-inclusion=NON_NULL",
                "spring.jackson.date-format=yyyy-MM-dd",
                "spring.jackson.time-zone=Europe/Warsaw",
                "spring.jackson.serialization.indent-output=true",
                "spring.jackson.deserialization.fail-on-unknown-properties=true",
            )
            .run { context ->
                val mapper = context.getBean(JsonMapper::class.java)
                // Proof of the silent production trap: all spring.jackson.* settings were killed!
                assertThat(mapper.serializationConfig().propertyNamingStrategy).isNull()
                assertThat(mapper.isEnabled(SerializationFeature.INDENT_OUTPUT)).isFalse()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JACKSON-001")
                    .hasMessageContaining("auxiliaryJsonMapper")
                    .hasMessageContaining("spring.jackson.property-naming-strategy")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-JACKSON-001")
                    .hasMessageContaining("spring.jackson.property-naming-strategy")
                    .hasMessageContaining("spring.jackson.default-property-inclusion")
                    .hasMessageContaining("spring.jackson.date-format")
                    .hasMessageContaining("spring.jackson.time-zone")
                    .hasMessageContaining("spring.jackson.serialization.indent-output")
                    .hasMessageContaining("spring.jackson.deserialization.fail-on-unknown-properties")
            }
    }

    @Test
    fun `BT-JACKSON-001 and LIVE-JACKSON-001 catch primary custom mapper injected as ObjectMapper`() {
        runner
            .withUserConfiguration(PrimarySecondMapperConfig::class.java)
            .withPropertyValues(
                "spring.jackson.property-naming-strategy=SNAKE_CASE",
                "spring.jackson.serialization.indent-output=true",
            )
            .run { context ->
                val objectMapper = context.getBean(ObjectMapper::class.java)
                assertThat(objectMapper.serializationConfig().propertyNamingStrategy).isNull()
                assertThat(objectMapper.isEnabled(SerializationFeature.INDENT_OUTPUT)).isFalse()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JACKSON-001")
                    .hasMessageContaining("primaryCustomJsonMapper")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-JACKSON-001")
                    .hasMessageContaining("primaryCustomJsonMapper")
                    .hasMessageContaining("spring.jackson.property-naming-strategy")
                    .hasMessageContaining("spring.jackson.serialization.indent-output")
            }
    }

    @Test
    fun `BT-JACKSON-001 and LIVE-JACKSON-001 catch bare ObjectMapper bean when JacksonAutoConfiguration is absent`() {
        ApplicationContextRunner()
            .withUserConfiguration(BareObjectMapperConfig::class.java)
            .withPropertyValues(
                "spring.jackson.property-naming-strategy=SNAKE_CASE",
                "spring.jackson.default-property-inclusion=NON_NULL",
                "spring.jackson.serialization.indent-output=true",
            )
            .run { context ->
                val objectMapper = context.getBean(ObjectMapper::class.java)
                assertThat(objectMapper.serializationConfig().propertyNamingStrategy).isNull()
                assertThat(objectMapper.isEnabled(SerializationFeature.INDENT_OUTPUT)).isFalse()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JACKSON-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-JACKSON-001")
                    .hasMessageContaining("customObjectMapper")
                    .hasMessageContaining("spring.jackson.property-naming-strategy")
                    .hasMessageContaining("spring.jackson.default-property-inclusion")
                    .hasMessageContaining("spring.jackson.serialization.indent-output")
            }
    }

    @Test
    fun `Boot 4 supertype ObjectMapper bean does not cause Primary jacksonJsonMapper to back off`() {
        runner
            .withUserConfiguration(BareObjectMapperConfig::class.java)
            .withPropertyValues(
                "spring.jackson.property-naming-strategy=SNAKE_CASE",
                "spring.jackson.serialization.indent-output=true",
            )
            .run { context ->
                // In Spring Boot 4, JacksonAutoConfiguration#jacksonJsonMapper is @Primary @ConditionalOnMissingBean(JsonMapper),
                // so a supertype @Bean ObjectMapper does not suppress it and @Primary jacksonJsonMapper wins for ObjectMapper injection.
                val primaryObjectMapper = context.getBean(ObjectMapper::class.java)
                assertThat(primaryObjectMapper).isInstanceOf(JsonMapper::class.java)
                assertThat(primaryObjectMapper.serializationConfig().propertyNamingStrategy)
                    .isInstanceOf(PropertyNamingStrategies.SnakeCaseStrategy::class.java)
                assertThat(primaryObjectMapper.isEnabled(SerializationFeature.INDENT_OUTPUT)).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("JacksonAutoConfiguration#jacksonJsonMapper")
            }
    }

    @Test
    fun `passes cleanly when customizing via JsonMapperBuilderCustomizer`() {
        runner
            .withUserConfiguration(CustomizerConfig::class.java)
            .withPropertyValues(
                "spring.jackson.property-naming-strategy=SNAKE_CASE",
                "spring.jackson.default-property-inclusion=NON_NULL",
                "spring.jackson.date-format=yyyy-MM-dd",
                "spring.jackson.time-zone=Europe/Warsaw",
                "spring.jackson.serialization.indent-output=true",
                "spring.jackson.deserialization.fail-on-unknown-properties=true",
            )
            .run { context ->
                val mapper = context.getBean(JsonMapper::class.java)
                assertThat(mapper.serializationConfig().propertyNamingStrategy)
                    .isInstanceOf(PropertyNamingStrategies.SnakeCaseStrategy::class.java)
                assertThat(mapper.serializationConfig().defaultPropertyInclusion.valueInclusion)
                    .isEqualTo(JsonInclude.Include.NON_NULL)
                assertThat(mapper.isEnabled(SerializationFeature.INDENT_OUTPUT)).isTrue()
                assertThat(mapper.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)).isTrue()
                assertThat(mapper.isEnabled(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("JacksonAutoConfiguration#jacksonJsonMapper")
            }
    }

    @Test
    fun `passes cleanly when auxiliary JsonMapper is marked defaultCandidate=false`() {
        runner
            .withUserConfiguration(NonDefaultCandidateAuxiliaryMapperConfig::class.java)
            .withPropertyValues(
                "spring.jackson.property-naming-strategy=SNAKE_CASE",
                "spring.jackson.serialization.indent-output=true",
            )
            .run { context ->
                val primary = context.getBean(JsonMapper::class.java)
                assertThat(primary.serializationConfig().propertyNamingStrategy)
                    .isInstanceOf(PropertyNamingStrategies.SnakeCaseStrategy::class.java)
                assertThat(primary.isEnabled(SerializationFeature.INDENT_OUTPUT)).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("JacksonAutoConfiguration#jacksonJsonMapper")
            }
    }

    @Test
    fun `emits zero false positives when a custom JsonMapper exists without any spring jackson properties`() {
        runner
            .withUserConfiguration(BareSecondMapperConfig::class.java)
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }

    @Test
    fun `LIVE-JACKSON-001 passes when custom JsonMapper delegates to Spring Boot JsonMapper Builder`() {
        runner
            .withUserConfiguration(BuilderBackedCustomMapperConfig::class.java)
            .withPropertyValues(
                "spring.jackson.property-naming-strategy=KEBAB_CASE",
                "spring.jackson.serialization.indent-output=true",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .ignoringRules("BT-JACKSON-001")
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }
}
