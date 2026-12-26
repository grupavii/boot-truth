package eu.grupavii.boottruth.core

import jakarta.persistence.EntityManagerFactory
import org.springframework.beans.BeansException
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.util.ClassUtils

internal object JpaHibernateLiveCheckHelper {

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-data-jpa and customize JPA/Hibernate via " +
            "HibernatePropertiesCustomizer or EntityManagerFactoryBuilderCustomizer instead of defining " +
            "a bare EntityManagerFactory / LocalContainerEntityManagerFactoryBean that silently ignores " +
            "spring.jpa.* settings."

    private const val OSIV_INTERCEPTOR_CLASS =
        "org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor"
    private const val OSIV_FILTER_CLASS =
        "org.springframework.orm.jpa.support.OpenEntityManagerInViewFilter"

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val factories = LiveCheckSupport.findActiveSingletons(context, EntityManagerFactory::class.java)
        if (factories.isEmpty()) {
            return listOf(
                LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.jpa.*",
                    expectedValue = ">= 1 EntityManagerFactory bean",
                    actualValue = "0 EntityManagerFactory beans",
                    beanName = null,
                    description = "spring.jpa.* properties are configured, but zero EntityManagerFactory beans exist in the live ApplicationContext.",
                    remediation = REMEDIATION,
                    severity = severity,
                ),
            )
        }

        val (beanName, emf) = LiveCheckSupport.selectPrimaryOrNull(context, factories, EntityManagerFactory::class.java)
            ?: return emptyList()
        val liveProps = runCatching { emf.properties.orEmpty() }.getOrDefault(emptyMap())
        val violations = mutableListOf<LiveVerificationViolation>()

        // 1. Verify spring.jpa.hibernate.ddl-auto
        val expectedDdlAuto = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jpa.hibernate.ddl-auto")?.trim()
        if (!expectedDdlAuto.isNullOrEmpty()) {
            val actualDdlAuto = findLiveProperty(
                liveProps,
                "hibernate.hbm2ddl.auto",
                "jakarta.persistence.schema-generation.database.action",
            )?.trim()
            if (actualDdlAuto == null || !actualDdlAuto.equals(expectedDdlAuto, ignoreCase = true)) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.jpa.hibernate.ddl-auto",
                    expectedValue = expectedDdlAuto,
                    actualValue = actualDdlAuto ?: "<unset>",
                    beanName = beanName,
                    description = "Live EntityManagerFactory '$beanName' hibernate.hbm2ddl.auto=${actualDdlAuto ?: "<unset>"} does not match configured spring.jpa.hibernate.ddl-auto=$expectedDdlAuto.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        // 2. Verify spring.jpa.show-sql
        val expectedShowSqlRaw = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jpa.show-sql")?.trim()
        val expectedShowSql = expectedShowSqlRaw?.lowercase()?.toBooleanStrictOrNull()
        if (expectedShowSql != null) {
            val actualShowSqlRaw = findLiveProperty(liveProps, "hibernate.show_sql")?.trim()
            val actualShowSql = actualShowSqlRaw?.lowercase()?.toBooleanStrictOrNull() ?: false
            if (actualShowSql != expectedShowSql) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.jpa.show-sql",
                    expectedValue = expectedShowSql.toString(),
                    actualValue = actualShowSqlRaw ?: "false (unset)",
                    beanName = beanName,
                    description = "Live EntityManagerFactory '$beanName' hibernate.show_sql=${actualShowSqlRaw ?: "false (unset)"} does not match configured spring.jpa.show-sql=$expectedShowSql.",
                    remediation = REMEDIATION,
                    severity = severity,
                )
            }
        }

        // 3. Verify explicit spring.jpa.properties.* entries
        if (BuiltInLiveChecks.hasAnyPrefix(configured, "spring.jpa.properties")) {
            val expectedMap: Map<String, String> = runCatching {
                Binder.get(env)
                    .bind("spring.jpa.properties", Bindable.mapOf(String::class.java, String::class.java))
                    .orElse(emptyMap())
            }.getOrNull() ?: emptyMap()

            for ((key, expectedVal) in expectedMap) {
                val trimmedExpected = expectedVal.trim()
                val rawActualObj = findLivePropertyRaw(liveProps, key)
                val actualVal = rawActualObj?.toString()?.trim()
                val matches = actualVal != null && (
                    actualVal == trimmedExpected ||
                        actualVal.equals(trimmedExpected, ignoreCase = true) ||
                        rawActualObj.javaClass.name == trimmedExpected
                    )
                if (!matches) {
                    val fullPropertyKey = "spring.jpa.properties.$key"
                    val safeExpected = SensitiveValueSanitizer.sanitizeExpected(fullPropertyKey, trimmedExpected)
                    val safeActual = SensitiveValueSanitizer.sanitizeActual(fullPropertyKey, actualVal)
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = fullPropertyKey,
                        expectedValue = safeExpected,
                        actualValue = safeActual,
                        beanName = beanName,
                        description = "Live EntityManagerFactory '$beanName' property '$key'=$safeActual does not match configured $fullPropertyKey=$safeExpected.",
                        remediation = REMEDIATION,
                        severity = severity,
                    )
                }
            }
        }

        // 4. Verify explicit spring.jpa.open-in-view=false is not bypassed by manual OSIV filter/interceptor
        val expectedOsivRaw = BuiltInLiveChecks.resolveProperty(env, configured, "spring.jpa.open-in-view")?.trim()
        val expectedOsiv = expectedOsivRaw?.lowercase()?.toBooleanStrictOrNull()
        if (expectedOsiv == false) {
            val activeOsivBeans = findActiveOsivBeans(context)
            if (activeOsivBeans.isNotEmpty()) {
                violations += LiveVerificationViolation(
                    checkId = checkId,
                    propertyKey = "spring.jpa.open-in-view",
                    expectedValue = "false (no OpenEntityManagerInViewInterceptor/Filter)",
                    actualValue = "active bean(s): ${activeOsivBeans.joinToString(", ")}",
                    beanName = activeOsivBeans.first(),
                    description = "spring.jpa.open-in-view=false is configured, yet Open-Session-in-View bean(s) remain registered in the live ApplicationContext (${activeOsivBeans.joinToString(", ")}).",
                    remediation = "Remove manual OpenEntityManagerInViewInterceptor / OpenEntityManagerInViewFilter beans so database connections are not held open across view rendering or JSON serialization.",
                    severity = severity,
                )
            }
        }

        return violations
    }

    fun verifyOpenInViewDefaultWarning(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val explicitOsiv = BuiltInLiveChecks.resolveProperty(context.environment, configured, "spring.jpa.open-in-view")
        if (!explicitOsiv.isNullOrBlank()) {
            // Respect explicit configuration (either false or intentional true).
            return emptyList()
        }
        val activeOsivBeans = findActiveOsivBeans(context)
        if (activeOsivBeans.isEmpty()) {
            return emptyList()
        }
        return listOf(
            LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.jpa.open-in-view",
                expectedValue = "explicitly configured (recommended: false)",
                actualValue = "default true (active: ${activeOsivBeans.joinToString(", ")})",
                beanName = activeOsivBeans.first(),
                description = "Open-Session-in-View (OSIV) is silently enabled by default in this Servlet JPA application, holding database connections open for the entire HTTP request lifecycle.",
                remediation = "Explicitly set spring.jpa.open-in-view=false in application.yml (or set spring.jpa.open-in-view=true if OSIV is intentionally required).",
                severity = severity,
            ),
        )
    }

    private fun findActiveOsivBeans(context: ConfigurableApplicationContext): List<String> {
        val cl = context.classLoader
        val names = linkedSetOf<String>()
        for (className in listOf(OSIV_INTERCEPTOR_CLASS, OSIV_FILTER_CLASS)) {
            if (!ClassUtils.isPresent(className, cl)) continue
            runCatching {
                val clazz = ClassUtils.forName(className, cl)
                names += context.getBeanNamesForType(clazz).toList()
            }
        }
        return names.toList()
    }

    private fun findLiveProperty(liveProps: Map<String, Any?>, vararg candidateKeys: String): String? =
        findLivePropertyRaw(liveProps, *candidateKeys)?.toString()

    private fun findLivePropertyRaw(liveProps: Map<String, Any?>, vararg candidateKeys: String): Any? {
        for (candidate in candidateKeys) {
            if (liveProps.containsKey(candidate)) {
                return liveProps[candidate]
            }
        }
        val normalizedCandidates = candidateKeys.map(OrphanedPropertyGuard::normalizeKey).toSet()
        for ((k, v) in liveProps) {
            if (OrphanedPropertyGuard.normalizeKey(k) in normalizedCandidates) {
                return v
            }
        }
        return null
    }

    private fun selectPrimaryBean(
        context: ConfigurableApplicationContext,
        beans: Map<String, EntityManagerFactory>,
    ): Pair<String, EntityManagerFactory> {
        if (beans.size == 1) {
            val only = beans.entries.first()
            return only.key to only.value
        }
        try {
            val primary = context.getBean(EntityManagerFactory::class.java)
            val matched = beans.entries.firstOrNull { it.value === primary }
            if (matched != null) return matched.key to matched.value
        } catch (_: BeansException) {
            // Multiple non-primary factories
        }
        val first = beans.entries.first()
        return first.key to first.value
    }
}
