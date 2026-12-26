package eu.grupavii.boottruth.autofix

import eu.grupavii.boottruth.diff.Boot3To4PackageMap

/**
 * Curated catalog of deterministic, zero-false-positive auto-remediation recipes for
 * Spring Boot 3 -> 4 migrations and silent `@Conditional` traps.
 */
public object BuiltInFixRecipes {

    @JvmField
    public val MONGO_BOOT4_KEY_MIGRATION: FixRecipe = PropertyRenameRecipe(
        id = "FIX-MONGO-001",
        ruleId = "BT-MONGO-001",
        description = "Rename legacy Spring Boot 3 spring.data.mongodb.* connection keys to Spring Boot 4 spring.mongodb.*.",
        renames = listOf(
            "spring.data.mongodb.uri" to "spring.mongodb.uri",
            "spring.data.mongodb.host" to "spring.mongodb.host",
            "spring.data.mongodb.port" to "spring.mongodb.port",
            "spring.data.mongodb.database" to "spring.mongodb.database",
            "spring.data.mongodb.authentication-database" to "spring.mongodb.authentication-database",
            "spring.data.mongodb.username" to "spring.mongodb.username",
            "spring.data.mongodb.password" to "spring.mongodb.password",
            "spring.data.mongodb.replica-set-name" to "spring.mongodb.replica-set-name",
            "spring.data.mongodb.protocol" to "spring.mongodb.protocol",
            "spring.data.mongodb.additional-hosts" to "spring.mongodb.additional-hosts",
            "spring.data.mongodb.ssl.enabled" to "spring.mongodb.ssl.enabled",
            "spring.data.mongodb.ssl.bundle" to "spring.mongodb.ssl.bundle",
        ),
        reasonTemplate = { old, new ->
            "Spring Boot 4 moved MongoDB connection properties from '$old' to '$new' (leaving '$old' silently ignored)."
        },
    )

    @JvmField
    public val SESSION_REDIS_KEY_MIGRATION: FixRecipe = PropertyRenameRecipe(
        id = "FIX-SESSION-001",
        ruleId = "BT-SESSION-001",
        description = "Rename legacy Spring Boot 3 spring.session.redis.* keys to Spring Boot 4 spring.session.data.redis.*.",
        renames = listOf(
            "spring.session.redis.namespace" to "spring.session.data.redis.namespace",
            "spring.session.redis.flush-mode" to "spring.session.data.redis.flush-mode",
            "spring.session.redis.save-mode" to "spring.session.data.redis.save-mode",
            "spring.session.redis.configure-action" to "spring.session.data.redis.configure-action",
            "spring.session.redis.cleanup-cron" to "spring.session.data.redis.cleanup-cron",
            "spring.session.redis.repository-type" to "spring.session.data.redis.repository-type",
        ),
        reasonTemplate = { old, new ->
            "Spring Boot 4 moved Redis session settings from '$old' to '$new'."
        },
    )

    @JvmField
    public val SESSION_REMOVE_OBSOLETE_STORE_TYPE: FixRecipe = object : FixRecipe {
        override val id: String = "FIX-SESSION-002"
        override val ruleId: String = "BT-SESSION-001"
        override val confidence: FixConfidence = FixConfidence.SAFE_AUTO
        override val description: String =
            "Remove obsolete Boot 3 spring.session.store-type property (Spring Boot 4 selects session stores strictly via modular starters)."

        override fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext) {
            for (file in workspace.filesOfKind(ProjectFileKind.YAML, ProjectFileKind.PROPERTIES)) {
                val result = when (file.kind) {
                    ProjectFileKind.YAML -> YamlPatcher.removeKey(file.content, "spring.session.store-type", skipIfValueEquals = "none")
                    ProjectFileKind.PROPERTIES -> PropertiesPatcher.removeKey(file.content, "spring.session.store-type", skipIfValueEquals = "none")
                    else -> continue
                }
                if (result.changed) {
                    workspace.updateFile(
                        relativePath = file.relativePath,
                        newContent = result.content,
                        action = FixAction(
                            recipeId = id,
                            ruleId = ruleId,
                            confidence = confidence,
                            status = FixStatus.READY,
                            relativePath = file.relativePath,
                            summary = "Remove obsolete 'spring.session.store-type'",
                            reason = "Spring Boot 4 removed spring.session.store-type; store selection is driven by spring-boot-starter-session-data-redis / spring-boot-starter-session-jdbc.",
                        ),
                    )
                }
            }
        }
    }

    @JvmField
    public val HTTP_CLIENTS_KEY_MIGRATION: FixRecipe = PropertyRenameRecipe(
        id = "FIX-HTTP-001",
        ruleId = "BT-HTTP-001",
        description = "Rename legacy Spring Boot 3 spring.http.client.* and spring.http.reactiveclient.* keys to Spring Boot 4 spring.http.clients.*.",
        renames = listOf(
            "spring.http.client.connect-timeout" to "spring.http.clients.connect-timeout",
            "spring.http.client.read-timeout" to "spring.http.clients.read-timeout",
            "spring.http.client.redirects" to "spring.http.clients.redirects",
            "spring.http.client.ssl.bundle" to "spring.http.clients.ssl.bundle",
            "spring.http.client.factory" to "spring.http.clients.imperative.factory",
            "spring.http.reactiveclient.connect-timeout" to "spring.http.clients.connect-timeout",
            "spring.http.reactiveclient.read-timeout" to "spring.http.clients.read-timeout",
            "spring.http.reactiveclient.redirects" to "spring.http.clients.redirects",
            "spring.http.reactiveclient.ssl.bundle" to "spring.http.clients.ssl.bundle",
            "spring.http.reactiveclient.connector" to "spring.http.clients.reactive.connector",
        ),
        reasonTemplate = { old, new ->
            "Spring Boot 4 unified HTTP client settings under '$new' (legacy '$old' is silently ignored)."
        },
    )

    @JvmField
    public val OTLP_TRACING_KEY_MIGRATION: FixRecipe = PropertyRenameRecipe(
        id = "FIX-OBS-001",
        ruleId = "BT-OBS-003",
        description = "Rename legacy management.otlp.tracing.* keys to Spring Boot 4.1+ management.opentelemetry.tracing.export.otlp.*.",
        renames = listOf(
            "management.otlp.tracing.endpoint" to "management.opentelemetry.tracing.export.otlp.endpoint",
            "management.otlp.tracing.timeout" to "management.opentelemetry.tracing.export.otlp.timeout",
            "management.otlp.tracing.connect-timeout" to "management.opentelemetry.tracing.export.otlp.connect-timeout",
            "management.otlp.tracing.compression" to "management.opentelemetry.tracing.export.otlp.compression",
            "management.otlp.tracing.transport" to "management.opentelemetry.tracing.export.otlp.transport",
            "management.otlp.tracing.ssl.bundle" to "management.opentelemetry.tracing.export.otlp.ssl.bundle",
            "management.otlp.tracing.export.enabled" to "management.tracing.export.otlp.enabled",
        ),
        reasonTemplate = { old, new ->
            "Spring Boot 4.1+ renamed OTLP tracing property '$old' to '$new' (legacy key boots with zero SpanExporter beans)."
        },
    )

    @JvmField
    public val OTLP_LOGGING_KEY_MIGRATION: FixRecipe = PropertyRenameRecipe(
        id = "FIX-OBS-002",
        ruleId = "BT-OBS-004",
        description = "Rename legacy management.otlp.logging.* keys to Spring Boot 4.1+ management.opentelemetry.logging.export.otlp.*.",
        renames = listOf(
            "management.otlp.logging.endpoint" to "management.opentelemetry.logging.export.otlp.endpoint",
            "management.otlp.logging.timeout" to "management.opentelemetry.logging.export.otlp.timeout",
            "management.otlp.logging.connect-timeout" to "management.opentelemetry.logging.export.otlp.connect-timeout",
            "management.otlp.logging.compression" to "management.opentelemetry.logging.export.otlp.compression",
            "management.otlp.logging.transport" to "management.opentelemetry.logging.export.otlp.transport",
            "management.otlp.logging.ssl.bundle" to "management.opentelemetry.logging.export.otlp.ssl.bundle",
            "management.otlp.logging.export.enabled" to "management.logging.export.otlp.enabled",
        ),
        reasonTemplate = { old, new ->
            "Spring Boot 4.1+ renamed OTLP logging property '$old' to '$new' (legacy key boots with zero LogRecordExporter beans)."
        },
    )

    @JvmField
    public val GRAPHQL_HTTP_PATH_MIGRATION: FixRecipe = PropertyRenameRecipe(
        id = "FIX-GRAPHQL-001",
        ruleId = "BT-GRAPHQL-001",
        description = "Rename legacy Spring Boot 3 spring.graphql.path to Spring Boot 4 spring.graphql.http.path.",
        renames = listOf("spring.graphql.path" to "spring.graphql.http.path"),
        reasonTemplate = { old, new ->
            "Spring Boot 4 moved the GraphQL HTTP endpoint property from '$old' to '$new'."
        },
    )

    @JvmField
    public val PIN_CACHE_TYPE: FixRecipe = object : FixRecipe {
        override val id: String = "FIX-CACHE-001"
        override val ruleId: String = "BT-CACHE-001"
        override val confidence: FixConfidence = FixConfidence.SAFE_AUTO
        override val description: String =
            "Pin spring.cache.type=caffeine or redis when provider-specific cache settings are configured without an explicit cache type."

        override fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext) {
            for (file in workspace.filesOfKind(ProjectFileKind.YAML, ProjectFileKind.PROPERTIES)) {
                val entries = collectConfigEntries(file)
                val byDoc = entries.groupBy { it.documentIndex }
                var currentContent = file.content
                for ((_, docEntries) in byDoc) {
                    val hasExplicitType = docEntries.any {
                        PropertiesPatcher.normalizeKey(it.path) == PropertiesPatcher.normalizeKey("spring.cache.type")
                    }
                    if (hasExplicitType) continue

                    val hasCaffeine = docEntries.any { hasPrefix(it.path, "spring.cache.caffeine") }
                    val hasRedis = docEntries.any { hasPrefix(it.path, "spring.cache.redis") }
                    // Never guess when both providers are configured in the same document!
                    if (hasCaffeine == hasRedis) continue

                    val targetType = if (hasCaffeine) "caffeine" else "redis"
                    val triggerPrefix = if (hasCaffeine) "spring.cache.caffeine" else "spring.cache.redis"
                    val targetRule = if (hasCaffeine) "BT-CACHE-001" else "BT-CACHE-002"

                    val result = when (file.kind) {
                        ProjectFileKind.YAML -> YamlPatcher.insertKeyIfAbsent(
                            content = currentContent,
                            canonicalPath = "spring.cache.type",
                            value = targetType,
                            onlyInDocumentsMatchingPrefix = triggerPrefix,
                        )
                        ProjectFileKind.PROPERTIES -> PropertiesPatcher.insertKeyIfAbsent(
                            content = currentContent,
                            canonicalKey = "spring.cache.type",
                            value = targetType,
                            nearPrefix = triggerPrefix,
                        )
                        else -> continue
                    }
                    if (result.changed) {
                        currentContent = result.content
                        workspace.updateFile(
                            relativePath = file.relativePath,
                            newContent = currentContent,
                            action = FixAction(
                                recipeId = id,
                                ruleId = targetRule,
                                confidence = confidence,
                                status = FixStatus.READY,
                                relativePath = file.relativePath,
                                summary = "Pin 'spring.cache.type=$targetType'",
                                reason = "Prevents silent fallback to unbounded ConcurrentMapCacheManager if the $targetType cache provider backs off.",
                            ),
                        )
                    }
                }
            }
        }
    }

    @JvmField
    public val DISABLE_JPA_OPEN_IN_VIEW: FixRecipe = object : FixRecipe {
        override val id: String = "FIX-JPA-001"
        override val ruleId: String = "LIVE-JPA-002"
        override val confidence: FixConfidence = FixConfidence.SAFE_AUTO
        override val optInOnly: Boolean = true
        override val description: String =
            "Opt-in recipe explicitly setting spring.jpa.open-in-view=false when spring.jpa.* is configured without an explicit OSIV setting."

        override fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext) {
            for (file in workspace.filesOfKind(ProjectFileKind.YAML, ProjectFileKind.PROPERTIES)) {
                val entries = collectConfigEntries(file)
                val hasJpa = entries.any { hasPrefix(it.path, "spring.jpa") }
                val hasOsiv = entries.any {
                    PropertiesPatcher.normalizeKey(it.path) == PropertiesPatcher.normalizeKey("spring.jpa.open-in-view")
                }
                if (!hasJpa || hasOsiv) continue

                val result = when (file.kind) {
                    ProjectFileKind.YAML -> YamlPatcher.insertKeyIfAbsent(
                        content = file.content,
                        canonicalPath = "spring.jpa.open-in-view",
                        value = "false",
                        onlyInDocumentsMatchingPrefix = "spring.jpa",
                    )
                    ProjectFileKind.PROPERTIES -> PropertiesPatcher.insertKeyIfAbsent(
                        content = file.content,
                        canonicalKey = "spring.jpa.open-in-view",
                        value = "false",
                        nearPrefix = "spring.jpa",
                    )
                    else -> continue
                }
                if (result.changed) {
                    workspace.updateFile(
                        relativePath = file.relativePath,
                        newContent = result.content,
                        action = FixAction(
                            recipeId = id,
                            ruleId = ruleId,
                            confidence = confidence,
                            status = FixStatus.READY,
                            relativePath = file.relativePath,
                            summary = "Set 'spring.jpa.open-in-view=false'",
                            reason = "Prevents Hibernate OSIV from holding JDBC connections open across view rendering and JSON serialization.",
                        ),
                    )
                }
            }
        }
    }

    @JvmField
    public val ADD_MISSING_BOOT4_STARTERS: FixRecipe = object : FixRecipe {
        override val id: String = "FIX-STARTER-001"
        override val ruleId: String = "BT-DIFF-002"
        override val confidence: FixConfidence = FixConfidence.BUILD_PATCH
        override val description: String =
            "Add missing Spring Boot 4 modular starters identified from boot-truth-diff DISAPPEARED entries or /actuator/boottruth ABSENT_FROM_REPORT violations."

        private val RULE_TO_STARTER: Map<String, Pair<String, String>> = mapOf(
            "BT-KAFKA-001" to ("org.springframework.boot" to "spring-boot-starter-kafka"),
            "BT-JPA-001" to ("org.springframework.boot" to "spring-boot-starter-data-jpa"),
            "BT-REDIS-001" to ("org.springframework.boot" to "spring-boot-starter-data-redis"),
            "BT-MONGO-001" to ("org.springframework.boot" to "spring-boot-starter-data-mongodb"),
            "BT-QUARTZ-001" to ("org.springframework.boot" to "spring-boot-starter-quartz"),
            "BT-MAIL-001" to ("org.springframework.boot" to "spring-boot-starter-mail"),
            "BT-GRAPHQL-001" to ("org.springframework.boot" to "spring-boot-starter-graphql"),
            "BT-BATCH-001" to ("org.springframework.boot" to "spring-boot-starter-batch"),
            "BT-BATCH-002" to ("org.springframework.boot" to "spring-boot-starter-batch-jdbc"),
            "BT-FLYWAY-001" to ("org.springframework.boot" to "spring-boot-starter-flyway"),
            "BT-LIQUIBASE-001" to ("org.springframework.boot" to "spring-boot-starter-liquibase"),
            "BT-OAUTH2-001" to ("org.springframework.boot" to "spring-boot-starter-security-oauth2-resource-server"),
            "BT-OAUTH2-002" to ("org.springframework.boot" to "spring-boot-starter-security-oauth2-client"),
            "BT-AMQP-001" to ("org.springframework.boot" to "spring-boot-starter-rabbitmq"),
            "BT-AMQP-002" to ("org.springframework.boot" to "spring-boot-starter-amqp"),
            "BT-AMQP-003" to ("org.springframework.boot" to "spring-boot-starter-amqp"),
            "BT-JMS-001" to ("org.springframework.boot" to "spring-boot-starter-jms"),
            "BT-JMS-002" to ("org.springframework.boot" to "spring-boot-starter-jms"),
            "BT-OBS-001" to ("org.springframework.boot" to "spring-boot-starter-opentelemetry"),
            "BT-OBS-003" to ("org.springframework.boot" to "spring-boot-starter-opentelemetry"),
            "BT-OBS-004" to ("org.springframework.boot" to "spring-boot-starter-opentelemetry"),
            "BT-OBS-002" to ("io.micrometer" to "micrometer-registry-prometheus"),
            "BT-R2DBC-001" to ("io.r2dbc" to "r2dbc-pool"),
            "BT-RSOCKET-001" to ("org.springframework.boot" to "spring-boot-starter-rsocket"),
        )

        override fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext) {
            val missingStarters = linkedMapOf<Pair<String, String>, Pair<String, String>>() // (group, artifact) -> (ruleId, reason)

            context.diffReport?.disappeared?.forEach { drift ->
                val hint = Boot3To4PackageMap.starterHintFor(drift.source)?.trim() ?: return@forEach
                if ('/' in hint || '(' in hint || ' ' in hint) {
                    // Ambiguous multi-starter hint -> advisory only, never guess!
                    workspace.recordAdvisory(
                        FixAction(
                            recipeId = id,
                            ruleId = "BT-DIFF-002",
                            confidence = FixConfidence.ADVISORY_ONLY,
                            status = FixStatus.ADVISORY,
                            relativePath = null,
                            summary = "Select matching Boot 4 starter for disappeared '${drift.source}': $hint",
                            reason = "Multiple candidate Boot 4 modular starters exist; add the appropriate starter to your build file.",
                        ),
                    )
                } else if (hint.startsWith("spring-boot-starter-")) {
                    missingStarters.putIfAbsent(
                        "org.springframework.boot" to hint,
                        "BT-DIFF-002" to "Auto-configuration '${drift.source}' disappeared in target snapshot (missing Boot 4 modular starter '$hint').",
                    )
                }
            }

            context.diagnostics?.orphanedViolations
                ?.filter { it.consumerStatus == "ABSENT_FROM_REPORT" }
                ?.forEach { violation ->
                    val coords = RULE_TO_STARTER[violation.ruleId] ?: return@forEach
                    missingStarters.putIfAbsent(
                        coords,
                        violation.ruleId to "Rule ${violation.ruleId} reported ABSENT_FROM_REPORT for configured properties ${violation.configuredProperties.joinToString(", ")}.",
                    )
                }

            if (missingStarters.isEmpty()) return

            for ((coords, meta) in missingStarters) {
                val (groupId, artifactId) = coords
                val (triggerRuleId, reason) = meta
                applyOrAdviseBuildAddition(
                    workspace = workspace,
                    context = context,
                    recipeId = id,
                    ruleId = triggerRuleId,
                    groupId = groupId,
                    artifactId = artifactId,
                    reason = reason,
                )
            }
        }
    }

    @JvmField
    public val MIGRATE_RAW_MIGRATION_LIBS: FixRecipe = object : FixRecipe {
        override val id: String = "FIX-STARTER-002"
        override val ruleId: String = "BT-FLYWAY-001"
        override val confidence: FixConfidence = FixConfidence.BUILD_PATCH
        override val description: String =
            "Upgrade raw flyway-core / liquibase-core dependencies to Spring Boot 4 modular starters (spring-boot-starter-flyway / spring-boot-starter-liquibase)."

        override fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext) {
            val allEntries = collectAllConfigEntries(workspace)
            val hasFlywayConfig = allEntries.any { hasPrefix(it.path, "spring.flyway") } ||
                context.diagnostics?.orphanedViolations?.any { it.ruleId == "BT-FLYWAY-001" } == true
            val hasLiquibaseConfig = allEntries.any { hasPrefix(it.path, "spring.liquibase") } ||
                context.diagnostics?.orphanedViolations?.any { it.ruleId == "BT-LIQUIBASE-001" } == true

            if (hasFlywayConfig) {
                applyOrAdviseBuildReplacement(
                    workspace = workspace,
                    context = context,
                    recipeId = id,
                    ruleId = "BT-FLYWAY-001",
                    oldGroupId = "org.flywaydb",
                    oldArtifactId = "flyway-core",
                    newGroupId = "org.springframework.boot",
                    newArtifactId = "spring-boot-starter-flyway",
                    reason = "In Spring Boot 4, raw org.flywaydb:flyway-core no longer triggers FlywayAutoConfiguration without spring-boot-starter-flyway.",
                )
            }
            if (hasLiquibaseConfig) {
                applyOrAdviseBuildReplacement(
                    workspace = workspace,
                    context = context,
                    recipeId = id,
                    ruleId = "BT-LIQUIBASE-001",
                    oldGroupId = "org.liquibase",
                    oldArtifactId = "liquibase-core",
                    newGroupId = "org.springframework.boot",
                    newArtifactId = "spring-boot-starter-liquibase",
                    reason = "In Spring Boot 4, raw org.liquibase:liquibase-core no longer triggers LiquibaseAutoConfiguration without spring-boot-starter-liquibase.",
                )
            }
        }
    }

    @JvmField
    public val ADD_BOOT42_RABBITMQ_STARTER: FixRecipe = object : FixRecipe {
        override val id: String = "FIX-STARTER-003"
        override val ruleId: String = "BT-AMQP-001"
        override val confidence: FixConfidence = FixConfidence.BUILD_PATCH
        override val description: String =
            "Add spring-boot-starter-rabbitmq when spring.rabbitmq.* is configured alongside spring-boot-starter-amqp (repurposed for AMQP 1.0 in Boot 4.2)."

        override fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext) {
            val allEntries = collectAllConfigEntries(workspace)
            val hasRabbitProps = allEntries.any { hasPrefix(it.path, "spring.rabbitmq") }
            if (!hasRabbitProps) return

            val buildFiles = workspace.filesOfKind(
                ProjectFileKind.GRADLE_KTS,
                ProjectFileKind.GRADLE_GROOVY,
                ProjectFileKind.MAVEN_POM,
            )
            val hasAmqpWithoutRabbit = buildFiles.any {
                BuildFilePatcher.hasArtifact(it, "spring-boot-starter-amqp") &&
                    !BuildFilePatcher.hasArtifact(it, "spring-boot-starter-rabbitmq")
            }
            if (!hasAmqpWithoutRabbit) return

            applyOrAdviseBuildAddition(
                workspace = workspace,
                context = context,
                recipeId = id,
                ruleId = ruleId,
                groupId = "org.springframework.boot",
                artifactId = "spring-boot-starter-rabbitmq",
                reason = "In Spring Boot 4.2+, spring-boot-starter-amqp targets AMQP 1.0 (spring.amqp.*); RabbitMQ (spring.rabbitmq.*) requires spring-boot-starter-rabbitmq.",
            )
        }
    }

    @JvmField
    public val ADD_BOOT4_BATCH_JDBC_STARTER: FixRecipe = object : FixRecipe {
        override val id: String = "FIX-STARTER-004"
        override val ruleId: String = "BT-BATCH-002"
        override val confidence: FixConfidence = FixConfidence.BUILD_PATCH
        override val description: String =
            "Add spring-boot-starter-batch-jdbc when spring.batch.jdbc.* is configured alongside spring-boot-starter-batch (preventing ResourcelessJobRepository fallback)."

        override fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext) {
            val allEntries = collectAllConfigEntries(workspace)
            val hasBatchJdbcProps = allEntries.any { hasPrefix(it.path, "spring.batch.jdbc") }
            if (!hasBatchJdbcProps) return

            val buildFiles = workspace.filesOfKind(
                ProjectFileKind.GRADLE_KTS,
                ProjectFileKind.GRADLE_GROOVY,
                ProjectFileKind.MAVEN_POM,
            )
            val needsBatchJdbc = buildFiles.any {
                BuildFilePatcher.hasArtifact(it, "spring-boot-starter-batch") &&
                    !BuildFilePatcher.hasArtifact(it, "spring-boot-starter-batch-jdbc")
            }
            if (!needsBatchJdbc) return

            applyOrAdviseBuildAddition(
                workspace = workspace,
                context = context,
                recipeId = id,
                ruleId = ruleId,
                groupId = "org.springframework.boot",
                artifactId = "spring-boot-starter-batch-jdbc",
                reason = "In Spring Boot 4, JDBC JobRepository auto-configuration moved to spring-boot-starter-batch-jdbc; without it, Spring Batch silently reverts to in-memory ResourcelessJobRepository.",
            )
        }
    }

    @JvmField
    public val UPGRADE_RESILIENCE4J_BOOT4: FixRecipe = object : FixRecipe {
        override val id: String = "FIX-STARTER-005"
        override val ruleId: String = "BT-R4J-001"
        override val confidence: FixConfidence = FixConfidence.BUILD_PATCH
        override val description: String =
            "Upgrade io.github.resilience4j:resilience4j-spring-boot3 to resilience4j-spring-boot4."

        override fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext) {
            val allEntries = collectAllConfigEntries(workspace)
            val hasR4jProps = allEntries.any { hasPrefix(it.path, "resilience4j") } ||
                context.diagnostics?.orphanedViolations?.any { it.ruleId.startsWith("BT-R4J-") } == true
            if (!hasR4jProps) return

            applyOrAdviseBuildReplacement(
                workspace = workspace,
                context = context,
                recipeId = id,
                ruleId = ruleId,
                oldGroupId = "io.github.resilience4j",
                oldArtifactId = "resilience4j-spring-boot3",
                newGroupId = "io.github.resilience4j",
                newArtifactId = "resilience4j-spring-boot4",
                reason = "Resilience4j auto-configuration on Spring Boot 4 requires io.github.resilience4j:resilience4j-spring-boot4.",
            )
        }
    }

    @JvmField
    public val CODE_REFACTOR_ADVISORIES: FixRecipe = object : FixRecipe {
        override val id: String = "FIX-ADVISORY-001"
        override val ruleId: String = "BT-ADVISORY"
        override val confidence: FixConfidence = FixConfidence.ADVISORY_ONLY
        override val description: String =
            "Emit actionable code-level migration guidance for back-offs, split exclusions, and classic bridge JARs that cannot be safely auto-edited."

        override fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext) {
            context.diffReport?.splitWarnings?.forEach { split ->
                workspace.recordAdvisory(
                    FixAction(
                        recipeId = id,
                        ruleId = "BT-DIFF-003",
                        confidence = FixConfidence.ADVISORY_ONLY,
                        status = FixStatus.ADVISORY,
                        relativePath = null,
                        summary = "Review Boot 4 class split for '${split.source}'",
                        reason = split.details.joinToString("; "),
                        manualSnippet = "// In @SpringBootApplication(exclude = { ... }), replace Boot 3 exclusions with all required Boot 4 split classes.",
                    ),
                )
            }

            context.diagnostics?.orphanedViolations
                ?.filter { it.consumerStatus == "BACKED_OFF" }
                ?.forEach { v ->
                    val snippet = advisorySnippetForRule(v.ruleId) ?: return@forEach
                    workspace.recordAdvisory(
                        FixAction(
                            recipeId = id,
                            ruleId = v.ruleId,
                            confidence = FixConfidence.ADVISORY_ONLY,
                            status = FixStatus.ADVISORY,
                            relativePath = null,
                            summary = "Code-level back-off remediation for ${v.ruleId} (${v.configuredProperties.joinToString(", ")})",
                            reason = "A custom @Bean or annotation caused Spring Boot's auto-configuration to back off; refactor in Java/Kotlin source.",
                            manualSnippet = snippet,
                        ),
                    )
                }

            val classicJars = context.diagnostics?.classicBridgeArtifacts.orEmpty()
            if (classicJars.isNotEmpty()) {
                workspace.recordAdvisory(
                    FixAction(
                        recipeId = id,
                        ruleId = "BT-CLASSIC-001",
                        confidence = FixConfidence.ADVISORY_ONLY,
                        status = FixStatus.ADVISORY,
                        relativePath = null,
                        summary = "Remove temporary Spring Boot 4 classic bridge JAR(s): ${classicJars.joinToString(", ")}",
                        reason = "Classic bridge artifacts re-bundle monolithic auto-configuration and hide missing modular starters.",
                        manualSnippet = "// Replace spring-boot-starter-classic / spring-boot-autoconfigure-classic with explicit Boot 4 modular starters, then run boot-truth-diff to verify zero DISAPPEARED entries.",
                    ),
                )
            }
        }

        private fun advisorySnippetForRule(ruleId: String): String? = when (ruleId) {
            "BT-JDBC-001" -> "@Bean(defaultCandidate = false)\nfun reportingDataSource(): DataSource = ..."
            "BT-JACKSON-001" -> "@Bean\nfun customizer(): JsonMapperBuilderCustomizer = JsonMapperBuilderCustomizer { builder -> ... }"
            "BT-RSOCKET-001" -> "@Bean\nfun rsocketFragmentation(): RSocketServerCustomizer = RSocketServerCustomizer { server -> server.fragment(65_536) }"
            "BT-KAFKA-001" -> "// Inject ConcurrentKafkaListenerContainerFactoryConfigurer and call configurer.configure(factory, consumerFactory)"
            "BT-AMQP-001" -> "// Inject SimpleRabbitListenerContainerFactoryConfigurer and call configurer.configure(factory, connectionFactory)"
            "BT-BATCH-001", "BT-BATCH-002" -> "// Remove @EnableBatchProcessing (or DefaultBatchConfiguration subclass) so Spring Boot's BatchAutoConfiguration & BatchJdbcAutoConfiguration stay active."
            "BT-VTHREADS-001" -> "// Mark auxiliary Executor beans with @Bean(defaultCandidate = false) so applicationTaskExecutorVirtualThreads stays active."
            "BT-SSL-001" -> "@Bean\nfun customSslBundle(): SslBundleRegistrar = SslBundleRegistrar { registry -> ... }"
            else -> null
        }
    }

    @JvmStatic
    public fun defaults(): List<FixRecipe> = listOf(
        MONGO_BOOT4_KEY_MIGRATION,
        SESSION_REDIS_KEY_MIGRATION,
        SESSION_REMOVE_OBSOLETE_STORE_TYPE,
        HTTP_CLIENTS_KEY_MIGRATION,
        OTLP_TRACING_KEY_MIGRATION,
        OTLP_LOGGING_KEY_MIGRATION,
        GRAPHQL_HTTP_PATH_MIGRATION,
        PIN_CACHE_TYPE,
        DISABLE_JPA_OPEN_IN_VIEW,
        ADD_MISSING_BOOT4_STARTERS,
        MIGRATE_RAW_MIGRATION_LIBS,
        ADD_BOOT42_RABBITMQ_STARTER,
        ADD_BOOT4_BATCH_JDBC_STARTER,
        UPGRADE_RESILIENCE4J_BOOT4,
        CODE_REFACTOR_ADVISORIES,
    )

    private class PropertyRenameRecipe(
        override val id: String,
        override val ruleId: String,
        override val description: String,
        private val renames: List<Pair<String, String>>,
        private val reasonTemplate: (oldKey: String, newKey: String) -> String,
    ) : FixRecipe {
        override val confidence: FixConfidence = FixConfidence.SAFE_AUTO

        override fun applyTo(workspace: MutableFixWorkspace, context: AutoFixContext) {
            for (file in workspace.filesOfKind(ProjectFileKind.YAML, ProjectFileKind.PROPERTIES)) {
                var current = file.content
                for ((oldKey, newKey) in renames) {
                    val result = when (file.kind) {
                        ProjectFileKind.YAML -> YamlPatcher.renameKey(current, oldKey, newKey)
                        ProjectFileKind.PROPERTIES -> PropertiesPatcher.renameKey(current, oldKey, newKey)
                        else -> continue
                    }
                    if (result.conflictReason != null) {
                        workspace.recordConflict(
                            FixAction(
                                recipeId = id,
                                ruleId = ruleId,
                                confidence = confidence,
                                status = FixStatus.SKIPPED_CONFLICT,
                                relativePath = file.relativePath,
                                summary = "Skipped '$oldKey' -> '$newKey' due to conflicting target value",
                                reason = result.conflictReason,
                            ),
                        )
                    }
                    if (result.changed) {
                        current = result.content
                        workspace.updateFile(
                            relativePath = file.relativePath,
                            newContent = current,
                            action = FixAction(
                                recipeId = id,
                                ruleId = ruleId,
                                confidence = confidence,
                                status = FixStatus.READY,
                                relativePath = file.relativePath,
                                summary = "Rename '$oldKey' -> '$newKey'",
                                reason = reasonTemplate(oldKey, newKey),
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun applyOrAdviseBuildAddition(
        workspace: MutableFixWorkspace,
        context: AutoFixContext,
        recipeId: String,
        ruleId: String,
        groupId: String,
        artifactId: String,
        reason: String,
    ) {
        val buildFiles = workspace.filesOfKind(
            ProjectFileKind.GRADLE_KTS,
            ProjectFileKind.GRADLE_GROOVY,
            ProjectFileKind.MAVEN_POM,
        )
        if (buildFiles.any { BuildFilePatcher.hasArtifact(it, artifactId) }) {
            return
        }

        val gradleSnippet = "implementation(\"$groupId:$artifactId\")"
        val mavenSnippet = "<dependency>\n  <groupId>$groupId</groupId>\n  <artifactId>$artifactId</artifactId>\n</dependency>"

        if (!context.options.includeBuildFiles || buildFiles.isEmpty()) {
            val snippet = when (buildFiles.firstOrNull()?.kind) {
                ProjectFileKind.MAVEN_POM -> mavenSnippet
                else -> gradleSnippet
            }
            workspace.recordAdvisory(
                FixAction(
                    recipeId = recipeId,
                    ruleId = ruleId,
                    confidence = FixConfidence.BUILD_PATCH,
                    status = FixStatus.ADVISORY,
                    relativePath = buildFiles.firstOrNull()?.relativePath,
                    summary = "Add missing Boot 4 starter '$groupId:$artifactId' (re-run with --include-build-files to auto-patch)",
                    reason = reason,
                    manualSnippet = snippet,
                ),
            )
            return
        }

        val target = buildFiles.first()
        if (context.hasVersionCatalog &&
            (target.kind == ProjectFileKind.GRADLE_KTS || target.kind == ProjectFileKind.GRADLE_GROOVY) &&
            "libs." in target.content &&
            "\"org.springframework.boot:" !in target.content &&
            "'org.springframework.boot:" !in target.content
        ) {
            val alias = artifactId
            workspace.recordAdvisory(
                FixAction(
                    recipeId = recipeId,
                    ruleId = ruleId,
                    confidence = FixConfidence.ADVISORY_ONLY,
                    status = FixStatus.ADVISORY,
                    relativePath = target.relativePath,
                    summary = "Project uses Gradle Version Catalog (libs.versions.toml); add '$groupId:$artifactId' to catalog",
                    reason = reason,
                    manualSnippet = "# gradle/libs.versions.toml\n$alias = { module = \"$groupId:$artifactId\" }\n# ${target.relativePath}\nimplementation(libs.${alias.replace('-', '.')})",
                ),
            )
            return
        }

        val result = BuildFilePatcher.addDependency(target, groupId, artifactId)
        if (result.conflictReason != null) {
            workspace.recordConflict(
                FixAction(
                    recipeId = recipeId,
                    ruleId = ruleId,
                    confidence = FixConfidence.BUILD_PATCH,
                    status = FixStatus.SKIPPED_CONFLICT,
                    relativePath = target.relativePath,
                    summary = "Could not auto-insert '$groupId:$artifactId'",
                    reason = result.conflictReason,
                ),
            )
        } else if (result.changed) {
            workspace.updateFile(
                relativePath = target.relativePath,
                newContent = result.content,
                action = FixAction(
                    recipeId = recipeId,
                    ruleId = ruleId,
                    confidence = FixConfidence.BUILD_PATCH,
                    status = FixStatus.READY,
                    relativePath = target.relativePath,
                    summary = "Add dependency '$groupId:$artifactId'",
                    reason = reason,
                ),
            )
        }
    }

    private fun applyOrAdviseBuildReplacement(
        workspace: MutableFixWorkspace,
        context: AutoFixContext,
        recipeId: String,
        ruleId: String,
        oldGroupId: String,
        oldArtifactId: String,
        newGroupId: String,
        newArtifactId: String,
        reason: String,
    ) {
        val buildFiles = workspace.filesOfKind(
            ProjectFileKind.GRADLE_KTS,
            ProjectFileKind.GRADLE_GROOVY,
            ProjectFileKind.MAVEN_POM,
        )
        val matching = buildFiles.filter {
            BuildFilePatcher.hasArtifact(it, oldArtifactId) && !BuildFilePatcher.hasArtifact(it, newArtifactId)
        }
        if (matching.isEmpty()) return

        for (target in matching) {
            if (!context.options.includeBuildFiles) {
                workspace.recordAdvisory(
                    FixAction(
                        recipeId = recipeId,
                        ruleId = ruleId,
                        confidence = FixConfidence.BUILD_PATCH,
                        status = FixStatus.ADVISORY,
                        relativePath = target.relativePath,
                        summary = "Replace '$oldGroupId:$oldArtifactId' with '$newGroupId:$newArtifactId' (re-run with --include-build-files to auto-patch)",
                        reason = reason,
                    ),
                )
                continue
            }
            val result = BuildFilePatcher.replaceDependency(
                file = target,
                oldGroupId = oldGroupId,
                oldArtifactId = oldArtifactId,
                newGroupId = newGroupId,
                newArtifactId = newArtifactId,
            )
            if (result.conflictReason != null) {
                workspace.recordConflict(
                    FixAction(
                        recipeId = recipeId,
                        ruleId = ruleId,
                        confidence = FixConfidence.BUILD_PATCH,
                        status = FixStatus.SKIPPED_CONFLICT,
                        relativePath = target.relativePath,
                        summary = "Skipped replacing '$oldArtifactId' -> '$newArtifactId'",
                        reason = result.conflictReason,
                    ),
                )
            } else if (result.changed) {
                workspace.updateFile(
                    relativePath = target.relativePath,
                    newContent = result.content,
                    action = FixAction(
                        recipeId = recipeId,
                        ruleId = ruleId,
                        confidence = FixConfidence.BUILD_PATCH,
                        status = FixStatus.READY,
                        relativePath = target.relativePath,
                        summary = "Replace '$oldGroupId:$oldArtifactId' -> '$newGroupId:$newArtifactId'",
                        reason = reason,
                    ),
                )
            }
        }
    }

    private fun collectConfigEntries(file: ProjectTextFile): List<ConfigLeafEntry> = when (file.kind) {
        ProjectFileKind.YAML -> YamlPatcher.collectEntries(file.content)
        ProjectFileKind.PROPERTIES -> PropertiesPatcher.collectEntries(file.content)
        else -> emptyList()
    }

    private fun collectAllConfigEntries(workspace: MutableFixWorkspace): List<ConfigLeafEntry> =
        workspace.filesOfKind(ProjectFileKind.YAML, ProjectFileKind.PROPERTIES).flatMap(::collectConfigEntries)

    private fun hasPrefix(path: String, prefix: String): Boolean {
        val normPath = PropertiesPatcher.normalizeKey(path)
        val normPrefix = PropertiesPatcher.normalizeKey(prefix)
        return normPath == normPrefix || normPath.startsWith("$normPrefix.")
    }
}
