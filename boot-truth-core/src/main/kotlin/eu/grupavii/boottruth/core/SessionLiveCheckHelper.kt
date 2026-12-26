package eu.grupavii.boottruth.core

import org.springframework.beans.BeansException
import org.springframework.boot.convert.DurationStyle
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.session.MapSessionRepository
import org.springframework.session.ReactiveSessionRepository
import org.springframework.session.SessionRepository
import org.springframework.session.data.redis.ReactiveRedisIndexedSessionRepository
import org.springframework.session.data.redis.ReactiveRedisSessionRepository
import org.springframework.session.data.redis.RedisIndexedSessionRepository
import org.springframework.session.data.redis.RedisSessionRepository
import org.springframework.session.jdbc.JdbcIndexedSessionRepository
import org.springframework.util.ClassUtils
import java.time.Duration
import java.time.temporal.ChronoUnit

internal object SessionLiveCheckHelper {

    private const val REMEDIATION =
        "Add the modular Spring Boot 4 session store starter (spring-boot-starter-session-data-redis or " +
            "spring-boot-starter-session-jdbc), migrate Boot 3 spring.session.redis.* keys to " +
            "spring.session.data.redis.*, remove obsolete spring.session.store-type, and customize repositories " +
            "via SessionRepositoryCustomizer instead of defining a custom SessionRepository bean."

    private val MOVED_BOOT4_REDIS_KEYS = listOf(
        "namespace",
        "flush-mode",
        "save-mode",
        "configure-action",
        "cleanup-cron",
        "repository-type",
    )

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val cl = context.classLoader
        val violations = mutableListOf<LiveVerificationViolation>()

        val isBoot4Session = ClassUtils.isPresent(
            "org.springframework.boot.session.autoconfigure.SessionProperties",
            cl,
        ) || ClassUtils.isPresent(
            "org.springframework.boot.session.data.redis.autoconfigure.SessionDataRedisProperties",
            cl,
        )

        // 1. Detect legacy Boot 3 spring.session.redis.* keys silently ignored in Boot 4 (moved to spring.session.data.redis.*)
        if (isBoot4Session && BuiltInLiveChecks.hasAnyPrefix(configured, "spring.session.redis")) {
            for (suffix in MOVED_BOOT4_REDIS_KEYS) {
                val legacyKey = "spring.session.redis.$suffix"
                val boot4Key = "spring.session.data.redis.$suffix"
                val legacyValue = BuiltInLiveChecks.resolveProperty(env, configured, legacyKey)
                val boot4Value = BuiltInLiveChecks.resolveProperty(env, configured, boot4Key)
                if (!legacyValue.isNullOrBlank() && boot4Value.isNullOrBlank()) {
                    violations += LiveVerificationViolation(
                        checkId = checkId,
                        propertyKey = legacyKey,
                        expectedValue = "migrated to $boot4Key",
                        actualValue = "ignored in Spring Boot 4 (SessionDataRedisProperties binds spring.session.data.redis.*)",
                        beanName = null,
                        description = "Legacy Spring Boot 3 property '$legacyKey' is configured, but Spring Boot 4 moved Redis session settings to '$boot4Key' — leaving '$legacyKey' silently ignored.",
                        remediation = "Rename '$legacyKey' to '$boot4Key' in application.yml / environment configuration.",
                        severity = severity,
                    )
                }
            }
        }

        // 2. Detect removed Boot 3 spring.session.store-type on Spring Boot 4
        val storeType = BuiltInLiveChecks.resolveProperty(env, configured, "spring.session.store-type")
            ?.trim()?.lowercase()
        if (isBoot4Session && !storeType.isNullOrEmpty() && storeType != "none") {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.session.store-type",
                expectedValue = "modular Boot 4 starter (spring-boot-starter-session-data-redis / spring-boot-starter-session-jdbc)",
                actualValue = "spring.session.store-type=$storeType (removed in Spring Boot 4)",
                beanName = null,
                description = "Legacy Spring Boot 3 property 'spring.session.store-type=$storeType' is configured, but Spring Boot 4 removed spring.session.store-type — session store selection is now driven solely by modular starters.",
                remediation = "Remove spring.session.store-type and include the matching Boot 4 starter (e.g., spring-boot-starter-session-data-redis or spring-boot-starter-session-jdbc).",
                severity = severity,
            )
        }

        val servletRepos = if (ClassUtils.isPresent("org.springframework.session.SessionRepository", cl)) {
            LiveCheckSupport.findActiveSingletons(context, SessionRepository::class.java)
        } else {
            emptyMap()
        }
        val reactiveRepos = if (ClassUtils.isPresent("org.springframework.session.ReactiveSessionRepository", cl)) {
            LiveCheckSupport.findActiveSingletons(context, ReactiveSessionRepository::class.java)
        } else {
            emptyMap()
        }

        if (servletRepos.isEmpty() && reactiveRepos.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.session.*",
                expectedValue = ">= 1 SessionRepository or ReactiveSessionRepository bean",
                actualValue = "0 SessionRepository beans (falling back to single-node in-memory container sessions)",
                beanName = null,
                description = "spring.session.* properties are configured, but zero SessionRepository / ReactiveSessionRepository beans exist in the live ApplicationContext — HTTP sessions silently fall back to local container memory.",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        val hasJdbcProps = BuiltInLiveChecks.hasAnyPrefix(configured, "spring.session.jdbc")
        val hasRedisProps = BuiltInLiveChecks.hasAnyPrefix(configured, "spring.session.data.redis", "spring.session.redis")
        val hasDistributedStoreProps = hasJdbcProps || hasRedisProps ||
            BuiltInLiveChecks.hasAnyPrefix(configured, "spring.session.hazelcast", "spring.session.mongodb") ||
            storeType in setOf("jdbc", "redis", "hazelcast", "mongodb")

        val expectedTimeout = BuiltInLiveChecks.resolveProperty(env, configured, "spring.session.timeout")
            ?.let(::parseSessionTimeout)
        val expectedRedisNamespace = BuiltInLiveChecks.resolveProperty(env, configured, "spring.session.data.redis.namespace")
            ?.trim()?.takeIf { it.isNotEmpty() }
        val expectedRedisRepoType = BuiltInLiveChecks.resolveProperty(env, configured, "spring.session.data.redis.repository-type")
            ?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

        if (servletRepos.isNotEmpty()) {
            val (beanName, repo) = selectPrimary(context, servletRepos, SessionRepository::class.java)
            val repoClassName = repo.javaClass.name

            // 3. Detect silent MapSessionRepository in-memory fallback when distributed store is configured
            if (repo is MapSessionRepository && hasDistributedStoreProps) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = when {
                        hasJdbcProps -> "spring.session.jdbc.*"
                        hasRedisProps -> "spring.session.data.redis.*"
                        else -> "spring.session.*"
                    },
                    expectedValue = "distributed SessionRepository (JDBC / Redis / Hazelcast / MongoDB)",
                    actualValue = repoClassName,
                    description = "Distributed Spring Session store properties are configured, but live SessionRepository '$beanName' is in-memory MapSessionRepository — sessions are NOT persisted or shared across instances.",
                )
            } else {
                // 4. Store-type alignment checks
                if (hasJdbcProps && !isJdbcRepository(repo, cl)) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.session.jdbc.*",
                        expectedValue = "org.springframework.session.jdbc.JdbcIndexedSessionRepository",
                        actualValue = repoClassName,
                        description = "spring.session.jdbc.* properties are configured, but live SessionRepository '$beanName' is ${repo.javaClass.simpleName} instead of JdbcIndexedSessionRepository.",
                    )
                }
                if (hasRedisProps && !isServletRedisRepository(repo, cl)) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.session.data.redis.*",
                        expectedValue = "RedisSessionRepository or RedisIndexedSessionRepository",
                        actualValue = repoClassName,
                        description = "Redis Spring Session properties are configured, but live SessionRepository '$beanName' is ${repo.javaClass.simpleName} instead of a Redis session repository.",
                    )
                }
                if (expectedRedisRepoType == "indexed" &&
                    ClassUtils.isPresent("org.springframework.session.data.redis.RedisIndexedSessionRepository", cl) &&
                    !RedisSessionHelper.isIndexedServlet(repo)
                ) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.session.data.redis.repository-type",
                        expectedValue = "RedisIndexedSessionRepository (repository-type=indexed)",
                        actualValue = repoClassName,
                        description = "spring.session.data.redis.repository-type=indexed is configured, but live SessionRepository '$beanName' is ${repo.javaClass.simpleName} (principal indexing & FindByIndexNameSessionRepository are inactive).",
                    )
                }
            }

            // 5. Verify live timeout via public Session.getMaxInactiveInterval() on verified zero-I/O Spring Session repos
            if (expectedTimeout != null) {
                val actualTimeout = extractSafeServletTimeout(repo, cl)
                if (actualTimeout != null && actualTimeout != expectedTimeout) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.session.timeout",
                        expectedValue = expectedTimeout.toString(),
                        actualValue = actualTimeout.toString(),
                        description = "Live SessionRepository '$beanName' defaultMaxInactiveInterval=$actualTimeout does not match configured spring.session.timeout=$expectedTimeout.",
                    )
                }
            }

            // 6. Verify live Redis namespace on RedisIndexedSessionRepository via public getSessionCreatedChannelPrefix()
            if (expectedRedisNamespace != null &&
                ClassUtils.isPresent("org.springframework.session.data.redis.RedisIndexedSessionRepository", cl)
            ) {
                RedisSessionHelper.verifyIndexedNamespace(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    repo = repo,
                    expectedNamespace = expectedRedisNamespace,
                    violations = violations,
                )
            }
        }

        if (reactiveRepos.isNotEmpty()) {
            val (beanName, repo) = selectPrimary(context, reactiveRepos, ReactiveSessionRepository::class.java)
            val repoClassName = repo.javaClass.name

            if (repoClassName == "org.springframework.session.ReactiveMapSessionRepository" && hasDistributedStoreProps) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = if (hasRedisProps) "spring.session.data.redis.*" else "spring.session.*",
                    expectedValue = "distributed ReactiveSessionRepository (Redis / MongoDB)",
                    actualValue = repoClassName,
                    description = "Distributed Spring Session store properties are configured, but live ReactiveSessionRepository '$beanName' is in-memory ReactiveMapSessionRepository.",
                )
            } else {
                if (hasRedisProps && !isReactiveRedisRepository(repo, cl)) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.session.data.redis.*",
                        expectedValue = "ReactiveRedisSessionRepository or ReactiveRedisIndexedSessionRepository",
                        actualValue = repoClassName,
                        description = "Redis Spring Session properties are configured, but live ReactiveSessionRepository '$beanName' is ${repo.javaClass.simpleName} instead of a reactive Redis session repository.",
                    )
                }
                if (expectedRedisRepoType == "indexed" &&
                    ClassUtils.isPresent("org.springframework.session.data.redis.ReactiveRedisIndexedSessionRepository", cl) &&
                    !RedisSessionHelper.isIndexedReactive(repo)
                ) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.session.data.redis.repository-type",
                        expectedValue = "ReactiveRedisIndexedSessionRepository (repository-type=indexed)",
                        actualValue = repoClassName,
                        description = "spring.session.data.redis.repository-type=indexed is configured, but live ReactiveSessionRepository '$beanName' is ${repo.javaClass.simpleName}.",
                    )
                }
            }

            if (expectedTimeout != null) {
                val actualTimeout = extractSafeReactiveTimeout(repo, cl)
                if (actualTimeout != null && actualTimeout != expectedTimeout) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.session.timeout",
                        expectedValue = expectedTimeout.toString(),
                        actualValue = actualTimeout.toString(),
                        description = "Live ReactiveSessionRepository '$beanName' defaultMaxInactiveInterval=$actualTimeout does not match configured spring.session.timeout=$expectedTimeout.",
                    )
                }
            }
        }

        return violations
    }

    private fun parseSessionTimeout(raw: String): Duration? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            DurationStyle.detectAndParse(trimmed, ChronoUnit.SECONDS)
        }.getOrElse {
            runCatching { Duration.parse(trimmed) }.getOrNull()
        }
    }

    private fun isJdbcRepository(repo: SessionRepository<*>, cl: ClassLoader?): Boolean =
        ClassUtils.isPresent("org.springframework.session.jdbc.JdbcIndexedSessionRepository", cl) &&
            JdbcSessionHelper.isJdbc(repo)

    private fun isServletRedisRepository(repo: SessionRepository<*>, cl: ClassLoader?): Boolean =
        ClassUtils.isPresent("org.springframework.session.data.redis.RedisSessionRepository", cl) &&
            RedisSessionHelper.isServletRedis(repo)

    private fun isReactiveRedisRepository(repo: ReactiveSessionRepository<*>, cl: ClassLoader?): Boolean =
        ClassUtils.isPresent("org.springframework.session.data.redis.ReactiveRedisSessionRepository", cl) &&
            RedisSessionHelper.isReactiveRedis(repo)

    private fun extractSafeServletTimeout(repo: SessionRepository<*>, cl: ClassLoader?): Duration? {
        val isVerifiedZeroIo = repo is MapSessionRepository ||
            isJdbcRepository(repo, cl) ||
            isServletRedisRepository(repo, cl)
        if (!isVerifiedZeroIo) return null
        return runCatching { repo.createSession().maxInactiveInterval }.getOrNull()
    }

    private fun extractSafeReactiveTimeout(repo: ReactiveSessionRepository<*>, cl: ClassLoader?): Duration? {
        val isVerifiedZeroIo = repo.javaClass.name == "org.springframework.session.ReactiveMapSessionRepository" ||
            isReactiveRedisRepository(repo, cl)
        if (!isVerifiedZeroIo) return null
        return runCatching {
            LiveCheckSupport.runBlockingSafely {
                repo.createSession().block(Duration.ofSeconds(1))?.maxInactiveInterval
            }
        }.getOrNull()
    }

    private fun <T : Any> selectPrimary(
        context: ConfigurableApplicationContext,
        beans: Map<String, T>,
        type: Class<T>,
    ): Pair<String, T> {
        if (beans.size == 1) {
            val only = beans.entries.first()
            return only.key to only.value
        }
        try {
            val primary = context.getBean(type)
            val matched = beans.entries.firstOrNull { it.value === primary }
            if (matched != null) return matched.key to matched.value
        } catch (_: BeansException) {
            // Multiple non-primary beans
        }
        val first = beans.entries.first()
        return first.key to first.value
    }

    private object JdbcSessionHelper {
        fun isJdbc(repo: SessionRepository<*>): Boolean = repo is JdbcIndexedSessionRepository
    }

    private object RedisSessionHelper {
        fun isServletRedis(repo: SessionRepository<*>): Boolean =
            repo is RedisSessionRepository || repo is RedisIndexedSessionRepository

        fun isIndexedServlet(repo: SessionRepository<*>): Boolean =
            repo is RedisIndexedSessionRepository

        fun isReactiveRedis(repo: ReactiveSessionRepository<*>): Boolean =
            repo is ReactiveRedisSessionRepository || repo is ReactiveRedisIndexedSessionRepository

        fun isIndexedReactive(repo: ReactiveSessionRepository<*>): Boolean =
            repo is ReactiveRedisIndexedSessionRepository

        fun verifyIndexedNamespace(
            checkId: String,
            severity: RuleSeverity,
            beanName: String,
            repo: SessionRepository<*>,
            expectedNamespace: String,
            violations: MutableList<LiveVerificationViolation>,
        ) {
            if (repo !is RedisIndexedSessionRepository) return
            val normalizedExpected = expectedNamespace.trimEnd(':')
            val channelPrefix = repo.sessionCreatedChannelPrefix
            // Spring Session formats sessionCreatedChannelPrefix as "<namespace>:event:<db>:created:"
            val expectedChannelPrefix = "$normalizedExpected:event:"
            if (!channelPrefix.startsWith(expectedChannelPrefix)) {
                val actualNamespace = channelPrefix.substringBefore(":event:", missingDelimiterValue = channelPrefix)
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.session.data.redis.namespace",
                    expectedValue = normalizedExpected,
                    actualValue = actualNamespace,
                    description = "Live RedisIndexedSessionRepository '$beanName' namespace='$actualNamespace' does not match configured spring.session.data.redis.namespace='$expectedNamespace'.",
                )
            }
        }
    }

    private fun mismatch(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        propertyKey: String,
        expectedValue: String,
        actualValue: String,
        description: String,
    ): LiveVerificationViolation = LiveVerificationViolation(
        checkId = checkId,
        propertyKey = propertyKey,
        expectedValue = expectedValue,
        actualValue = actualValue,
        beanName = beanName,
        description = description,
        remediation = REMEDIATION,
        severity = severity,
    )
}
