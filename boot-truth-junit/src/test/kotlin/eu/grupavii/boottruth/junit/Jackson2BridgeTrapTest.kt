package eu.grupavii.boottruth.junit

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.ObjectMapper as Jackson2ObjectMapper
import com.fasterxml.jackson.databind.PropertyNamingStrategies as Jackson2PropertyNamingStrategies
import com.fasterxml.jackson.databind.SerializationFeature as Jackson2SerializationFeature
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration
import org.springframework.boot.jackson2.autoconfigure.Jackson2ObjectMapperBuilderCustomizer
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder
import tools.jackson.databind.SerializationFeature as Jackson3SerializationFeature
import tools.jackson.databind.json.JsonMapper

/**
 * Trap proof:
 * Spring Boot 4 switches default JSON auto-configuration to Jackson 3 (`spring.jackson.*` ->
 * `JacksonAutoConfiguration#jacksonJsonMapper`) while moving deprecated Jackson 2 support behind
 * `org.springframework.boot:spring-boot-jackson2` (`spring.jackson2.*` ->
 * `Jackson2AutoConfiguration$JacksonObjectMapperConfiguration#jackson2ObjectMapper`).
 *
 * `BT-JACKSON-002` (paired with `BT-JACKSON-001`) catches:
 * - Orphaned `spring.jackson2.*` properties when `spring-boot-jackson2` is missing (only Jackson 3 is active)
 * - Reverse Boot 3 -> 4 mixups where `spring.jackson.*` is left behind while only Jackson 2 is active
 * - Custom `@Bean com.fasterxml.jackson.databind.ObjectMapper` silently killing all `spring.jackson2.*` settings
 * - Classpath back-offs when `com.fasterxml.jackson.databind.ObjectMapper` or `Jackson2ObjectMapperBuilder` is absent
 */
@Suppress("DEPRECATION", "REMOVAL")
class Jackson2BridgeTrapTest {

    private val jackson2Runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(Jackson2AutoConfiguration::class.java))

    private val jackson3OnlyRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration::class.java))

    private val dualJacksonRunner = ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                JacksonAutoConfiguration::class.java,
                Jackson2AutoConfiguration::class.java,
            ),
        )

    @Configuration(proxyBeanMethods = false)
    class BareJackson2ObjectMapperConfig {
        @Bean
        fun legacyObjectMapper(): Jackson2ObjectMapper = Jackson2ObjectMapper()
    }

    @Configuration(proxyBeanMethods = false)
    class NonDefaultCandidateJackson2ObjectMapperConfig {
        @Bean(defaultCandidate = false)
        fun auxiliaryJackson2ObjectMapper(): Jackson2ObjectMapper = Jackson2ObjectMapper()
    }

    @Configuration(proxyBeanMethods = false)
    class Jackson2CustomizerConfig {
        @Bean
        fun customJackson2Customizer(): Jackson2ObjectMapperBuilderCustomizer =
            Jackson2ObjectMapperBuilderCustomizer { builder ->
                builder.featuresToEnable(Jackson2SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            }
    }

    @Configuration(proxyBeanMethods = false)
    class BareJackson3JsonMapperConfig {
        @Bean
        fun customJackson3Mapper(): JsonMapper = JsonMapper.builder().build()
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(
        classes = [JacksonAutoConfiguration::class, Jackson2AutoConfiguration::class],
        exclude = [Jackson2AutoConfiguration::class],
    )
    class ExcludeJackson2Config

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(
        classes = [JacksonAutoConfiguration::class, Jackson2AutoConfiguration::class],
        exclude = [JacksonAutoConfiguration::class],
    )
    class ExcludeJackson3Config

    @Test
    fun `BT-JACKSON-002 catches spring jackson2 properties orphaned when only Jackson 3 JacksonAutoConfiguration is active`() {
        jackson3OnlyRunner
            .withPropertyValues(
                "spring.jackson2.property-naming-strategy=SNAKE_CASE",
                "spring.jackson2.serialization.indent-output=true",
            )
            .run { context ->
                // Proof of the silent mixup: Jackson 3 JsonMapper booted cleanly while ignoring spring.jackson2.*
                val jackson3Mapper = context.getBean(JsonMapper::class.java)
                assertThat(jackson3Mapper.serializationConfig().propertyNamingStrategy).isNull()
                assertThat(jackson3Mapper.isEnabled(Jackson3SerializationFeature.INDENT_OUTPUT)).isFalse()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JACKSON-002")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring.jackson2.property-naming-strategy")
                    .hasMessageContaining("spring-boot-jackson2")
            }
    }

    @Test
    fun `BT-JACKSON-001 catches Boot 3 spring jackson properties orphaned when only Jackson 2 Jackson2AutoConfiguration is active`() {
        jackson2Runner
            .withPropertyValues(
                "spring.jackson.property-naming-strategy=SNAKE_CASE",
                "spring.jackson.serialization.indent-output=true",
            )
            .run { context ->
                // Proof of the reverse mixup: Jackson 2 ObjectMapper booted cleanly while ignoring Boot 3 spring.jackson.* keys
                val jackson2Mapper = context.getBean(Jackson2ObjectMapper::class.java)
                assertThat(jackson2Mapper.propertyNamingStrategy).isNull()
                assertThat(jackson2Mapper.isEnabled(Jackson2SerializationFeature.INDENT_OUTPUT)).isFalse()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JACKSON-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring.jackson.property-naming-strategy")
                    .hasMessageNotContaining("BT-JACKSON-002")
            }
    }

    @Test
    fun `BT-JACKSON-002 catches a custom Jackson 2 ObjectMapper bean silently killing every spring jackson2 setting`() {
        jackson2Runner
            .withUserConfiguration(BareJackson2ObjectMapperConfig::class.java)
            .withPropertyValues(
                "spring.jackson2.property-naming-strategy=SNAKE_CASE",
                "spring.jackson2.default-property-inclusion=NON_NULL",
                "spring.jackson2.serialization.indent-output=true",
            )
            .run { context ->
                val mapper = context.getBean(Jackson2ObjectMapper::class.java)
                // Proof of the silent production trap: custom Jackson 2 ObjectMapper killed all spring.jackson2.* settings!
                assertThat(mapper.propertyNamingStrategy).isNull()
                assertThat(mapper.isEnabled(Jackson2SerializationFeature.INDENT_OUTPUT)).isFalse()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JACKSON-002")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("legacyObjectMapper")
                    .hasMessageContaining("spring.jackson2.property-naming-strategy")
            }
    }

    @Test
    fun `BT-JACKSON-002 reports BACKED_OFF with exact reason when Jackson 2 classes are missing from classpath`() {
        jackson2Runner
            .withClassLoader(FilteredClassLoader(Jackson2ObjectMapper::class.java))
            .withPropertyValues("spring.jackson2.property-naming-strategy=SNAKE_CASE")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JACKSON-002")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("com.fasterxml.jackson.databind.ObjectMapper")
            }

        jackson2Runner
            .withClassLoader(FilteredClassLoader(Jackson2ObjectMapperBuilder::class.java))
            .withPropertyValues("spring.jackson2.property-naming-strategy=SNAKE_CASE")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JACKSON-002")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("Jackson2ObjectMapperBuilder")
            }
    }

    @Test
    fun `passes cleanly when Jackson2AutoConfiguration is active and customized via Jackson2ObjectMapperBuilderCustomizer`() {
        jackson2Runner
            .withUserConfiguration(Jackson2CustomizerConfig::class.java)
            .withPropertyValues(
                "spring.jackson2.property-naming-strategy=SNAKE_CASE",
                "spring.jackson2.default-property-inclusion=NON_NULL",
                "spring.jackson2.serialization.indent-output=true",
            )
            .run { context ->
                val mapper = context.getBean(Jackson2ObjectMapper::class.java)
                assertThat(mapper.propertyNamingStrategy)
                    .isInstanceOf(Jackson2PropertyNamingStrategies.SnakeCaseStrategy::class.java)
                assertThat(mapper.serializationConfig.defaultPropertyInclusion.valueInclusion)
                    .isEqualTo(JsonInclude.Include.NON_NULL)
                assertThat(mapper.isEnabled(Jackson2SerializationFeature.INDENT_OUTPUT)).isTrue()
                assertThat(mapper.isEnabled(Jackson2SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("Jackson2AutoConfiguration\$JacksonObjectMapperConfiguration#jackson2ObjectMapper")
            }
    }

    @Test
    fun `passes cleanly when auxiliary Jackson 2 ObjectMapper is marked defaultCandidate=false`() {
        jackson2Runner
            .withUserConfiguration(NonDefaultCandidateJackson2ObjectMapperConfig::class.java)
            .withPropertyValues(
                "spring.jackson2.property-naming-strategy=SNAKE_CASE",
                "spring.jackson2.serialization.indent-output=true",
            )
            .run { context ->
                val primary = context.getBean(Jackson2ObjectMapper::class.java)
                assertThat(primary.propertyNamingStrategy)
                    .isInstanceOf(Jackson2PropertyNamingStrategies.SnakeCaseStrategy::class.java)
                assertThat(primary.isEnabled(Jackson2SerializationFeature.INDENT_OUTPUT)).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("Jackson2AutoConfiguration\$JacksonObjectMapperConfiguration#jackson2ObjectMapper")
            }
    }

    @Test
    fun `BT-JACKSON-002 and BT-JACKSON-001 report EXCLUDED when their auto-configuration is explicitly excluded`() {
        ApplicationContextRunner()
            .withUserConfiguration(ExcludeJackson2Config::class.java)
            .withPropertyValues("spring.jackson2.property-naming-strategy=SNAKE_CASE")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JACKSON-002")
                    .hasMessageContaining("EXCLUDED")
                    .hasMessageContaining("Jackson2AutoConfiguration")
            }

        ApplicationContextRunner()
            .withUserConfiguration(ExcludeJackson3Config::class.java)
            .withPropertyValues("spring.jackson.property-naming-strategy=SNAKE_CASE")
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-JACKSON-001")
                    .hasMessageContaining("EXCLUDED")
                    .hasMessageContaining("JacksonAutoConfiguration")
                    .hasMessageNotContaining("BT-JACKSON-002")
            }
    }

    @Test
    fun `passes cleanly when Jackson 3 and Jackson 2 coexist and custom Jackson 3 JsonMapper does not suppress jackson2ObjectMapper`() {
        dualJacksonRunner
            .withUserConfiguration(BareJackson3JsonMapperConfig::class.java)
            .withPropertyValues(
                "spring.jackson2.property-naming-strategy=KEBAB_CASE",
                "spring.jackson2.serialization.indent-output=true",
            )
            .run { context ->
                val jackson2Mapper = context.getBean(Jackson2ObjectMapper::class.java)
                assertThat(jackson2Mapper.propertyNamingStrategy)
                    .isInstanceOf(Jackson2PropertyNamingStrategies.KebabCaseStrategy::class.java)
                assertThat(jackson2Mapper.isEnabled(Jackson2SerializationFeature.INDENT_OUTPUT)).isTrue()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertAutoConfigMatched("Jackson2AutoConfiguration\$JacksonObjectMapperConfiguration#jackson2ObjectMapper")
            }
    }

    @Test
    fun `emits zero false positives without spring jackson2 properties or when spring jackson use-jackson2-defaults is enabled`() {
        jackson2Runner
            .withUserConfiguration(BareJackson2ObjectMapperConfig::class.java)
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
            }

        jackson3OnlyRunner
            .withPropertyValues("spring.jackson.use-jackson2-defaults=true")
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }
}
