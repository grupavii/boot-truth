package eu.grupavii.boottruth.core

import com.fasterxml.jackson.annotation.JsonInclude
import org.springframework.beans.BeansException
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.util.ClassUtils
import org.springframework.util.StringUtils
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.StreamWriteFeature
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.PropertyNamingStrategies
import tools.jackson.databind.PropertyNamingStrategy
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.cfg.DateTimeFeature
import tools.jackson.databind.cfg.EnumFeature
import tools.jackson.databind.cfg.JsonNodeFeature
import tools.jackson.databind.json.JsonMapper
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal object JacksonLiveCheckHelper {

    private const val REMEDIATION =
        "Customize Jackson via a JsonMapperBuilderCustomizer bean instead of registering a bare @Bean JsonMapper / ObjectMapper, or mark auxiliary mapper beans with @Bean(defaultCandidate = false)."

    private val NAMING_STRATEGIES: Map<String, PropertyNamingStrategy> = mapOf(
        "LOWERCAMELCASE" to PropertyNamingStrategies.LOWER_CAMEL_CASE,
        "UPPERCAMELCASE" to PropertyNamingStrategies.UPPER_CAMEL_CASE,
        "SNAKECASE" to PropertyNamingStrategies.SNAKE_CASE,
        "UPPERSNAKECASE" to PropertyNamingStrategies.UPPER_SNAKE_CASE,
        "LOWERCASE" to PropertyNamingStrategies.LOWER_CASE,
        "KEBABCASE" to PropertyNamingStrategies.KEBAB_CASE,
        "LOWERDOTCASE" to PropertyNamingStrategies.LOWER_DOT_CASE,
    )

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val (beanName, mapper) = findPrimaryMapper(context) ?: return emptyList()
        val env = context.environment
        val config = mapper.serializationConfig()
        val violations = mutableListOf<LiveVerificationViolation>()

        BuiltInLiveChecks.resolveProperty(env, configured, "spring.jackson.property-naming-strategy")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                val actual = config.propertyNamingStrategy
                val expectedConstant = NAMING_STRATEGIES[normalizeToken(raw)]
                val matches = when {
                    expectedConstant != null -> actual != null && actual.javaClass == expectedConstant.javaClass
                    raw.contains('.') -> actual?.javaClass?.name == raw
                    else -> true
                }
                if (!matches) {
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "spring.jackson.property-naming-strategy",
                        expectedValue = raw,
                        actualValue = actual?.javaClass?.simpleName ?: "default (null)",
                        beanName = beanName,
                        description = "Configured spring.jackson.property-naming-strategy=$raw was not applied to live Jackson mapper '$beanName' (actual: ${actual?.javaClass?.simpleName ?: "default"}).",
                        remediation = REMEDIATION,
                        severity = severity,
                    )
                }
            }

        BuiltInLiveChecks.resolveProperty(env, configured, "spring.jackson.default-property-inclusion")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                val expected = matchEnum(raw, JsonInclude.Include.entries)
                if (expected != null) {
                    val actual = config.defaultPropertyInclusion.valueInclusion
                    if (actual != expected) {
                        violations += LiveVerificationViolation(
                            checkId = checkId,
                            propertyKey = "spring.jackson.default-property-inclusion",
                            expectedValue = expected.name,
                            actualValue = actual.name,
                            beanName = beanName,
                            description = "Configured spring.jackson.default-property-inclusion=$expected was not applied to live Jackson mapper '$beanName' (actual: $actual).",
                            remediation = REMEDIATION,
                            severity = severity,
                        )
                    }
                }
            }

        BuiltInLiveChecks.resolveProperty(env, configured, "spring.jackson.date-format")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                val actual = config.dateFormat
                val isClassName = raw.contains('.') && ClassUtils.isPresent(raw, context.classLoader)
                val matches = if (isClassName) {
                    actual.javaClass.name == raw
                } else {
                    actual is SimpleDateFormat && actual.toPattern() == raw
                }
                if (!matches) {
                    val actualDescription = if (actual is SimpleDateFormat) {
                        "SimpleDateFormat(${actual.toPattern()})"
                    } else {
                        actual.javaClass.simpleName
                    }
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "spring.jackson.date-format",
                        expectedValue = raw,
                        actualValue = actualDescription,
                        beanName = beanName,
                        description = "Configured spring.jackson.date-format=$raw was not applied to live Jackson mapper '$beanName' (actual: $actualDescription).",
                        remediation = REMEDIATION,
                        severity = severity,
                    )
                }
            }

        BuiltInLiveChecks.resolveProperty(env, configured, "spring.jackson.time-zone")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                val expectedTz = TimeZone.getTimeZone(raw)
                val actualTz = config.timeZone
                if (!config.hasExplicitTimeZone() || actualTz.id != expectedTz.id) {
                    val actualLabel = if (config.hasExplicitTimeZone()) actualTz.id else "${actualTz.id} (unconfigured default)"
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "spring.jackson.time-zone",
                        expectedValue = expectedTz.id,
                        actualValue = actualLabel,
                        beanName = beanName,
                        description = "Configured spring.jackson.time-zone=$raw was not applied to live Jackson mapper '$beanName' (actual: $actualLabel).",
                        remediation = REMEDIATION,
                        severity = severity,
                    )
                }
            }

        BuiltInLiveChecks.resolveProperty(env, configured, "spring.jackson.locale")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                val expectedLocale = StringUtils.parseLocale(raw)
                val actualLocale = config.locale
                if (expectedLocale != null && actualLocale != expectedLocale) {
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = "spring.jackson.locale",
                        expectedValue = expectedLocale.toString(),
                        actualValue = actualLocale.toString(),
                        beanName = beanName,
                        description = "Configured spring.jackson.locale=$raw was not applied to live Jackson mapper '$beanName' (actual: $actualLocale).",
                        remediation = REMEDIATION,
                        severity = severity,
                    )
                }
            }

        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.serialization",
            entries = SerializationFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.deserialization",
            entries = DeserializationFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.mapper",
            entries = MapperFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.datatype.datetime",
            entries = DateTimeFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.datatype.enum",
            entries = EnumFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.datatype.json-node",
            entries = JsonNodeFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.read",
            entries = StreamReadFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )
        verifyFeatureMap(
            checkId, severity, beanName, env, configured,
            prefix = "spring.jackson.write",
            entries = StreamWriteFeature.entries,
            isEnabled = mapper::isEnabled,
            violations = violations,
        )

        return violations
    }

    private fun <E : Enum<E>> verifyFeatureMap(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        env: ConfigurableEnvironment,
        configured: Set<String>,
        prefix: String,
        entries: List<E>,
        isEnabled: (E) -> Boolean,
        violations: MutableList<LiveVerificationViolation>,
    ) {
        val normalizedPrefix = "${OrphanedPropertyGuard.normalizeKey(prefix)}."
        val seenFeatures = mutableSetOf<E>()
        for (rawKey in configured) {
            val normalizedKey = OrphanedPropertyGuard.normalizeKey(rawKey)
            if (!normalizedKey.startsWith(normalizedPrefix)) continue
            val suffix = normalizedKey.removePrefix(normalizedPrefix)
            val feature = matchEnum(suffix, entries) ?: continue
            if (!seenFeatures.add(feature)) continue

            val rawValue = env.getProperty(rawKey)?.trim()?.lowercase(Locale.ROOT) ?: continue
            val expected = when (rawValue) {
                "true" -> true
                "false" -> false
                else -> continue
            }
            val actual = isEnabled(feature)
            if (actual != expected) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "$prefix.${feature.name.lowercase(Locale.ROOT).replace('_', '-')}",
                    expectedValue = expected.toString(),
                    actualValue = actual.toString(),
                    beanName = beanName,
                    description = "Configured $prefix.${feature.name}=$expected was not applied to live Jackson mapper '$beanName' (actual: $actual).",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }
    }

    private fun findPrimaryMapper(context: ConfigurableApplicationContext): Pair<String, ObjectMapper>? {
        val jsonMapperNames = context.getBeanNamesForType(JsonMapper::class.java)
        if (jsonMapperNames.isNotEmpty()) {
            val primary = try {
                context.getBean(JsonMapper::class.java)
            } catch (_: BeansException) {
                null
            }
            if (primary != null) {
                val matchedName = findBeanNameForInstance(context, jsonMapperNames, primary, preferred = "jacksonJsonMapper")
                return matchedName to primary
            }
        }
        val objectMapperNames = context.getBeanNamesForType(ObjectMapper::class.java)
        if (objectMapperNames.isNotEmpty()) {
            val primary = try {
                context.getBean(ObjectMapper::class.java)
            } catch (_: BeansException) {
                null
            }
            if (primary != null) {
                val matchedName = findBeanNameForInstance(context, objectMapperNames, primary, preferred = "jacksonJsonMapper")
                return matchedName to primary
            }
        }
        return null
    }

    private fun findBeanNameForInstance(
        context: ConfigurableApplicationContext,
        candidates: Array<String>,
        instance: Any,
        preferred: String,
    ): String {
        if (preferred in candidates && runCatching { context.getBean(preferred) === instance }.getOrDefault(false)) {
            return preferred
        }
        return candidates.firstOrNull { name ->
            runCatching { context.getBean(name) === instance }.getOrDefault(false)
        } ?: preferred
    }

    private fun <E : Enum<E>> matchEnum(raw: String, entries: List<E>): E? {
        val token = normalizeToken(raw)
        return entries.firstOrNull { normalizeToken(it.name) == token }
    }

    private fun normalizeToken(raw: String): String =
        raw.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)
}

