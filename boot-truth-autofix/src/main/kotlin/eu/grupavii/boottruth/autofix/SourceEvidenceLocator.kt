package eu.grupavii.boottruth.autofix

import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitOption
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

internal data class SourceCodeFile(
    val relativePath: String,
    val lines: List<String>,
)

/**
 * Deterministic, read-only source and build-file locator that pinpoints exact `path:line`
 * locations in a Spring Boot project for non-deterministic BootTruth traps (`@Bean` back-offs,
 * `@EnableBatchProcessing`, `@SpringBootApplication(exclude = ...)`, `@Scheduled(fixedDelay = ...)`,
 * classic bridge JAR declarations, and `libs.versions.toml` catalogs).
 *
 * Security invariants:
 * - Strictly confined to [projectRoot] (no symlink traversal, no external paths).
 * - Bounded file size and total file count to avoid DoS on huge monorepos.
 * - All emitted line snippets pass through [AutoFixSanitizer.sanitizeForPromptData].
 */
internal class SourceEvidenceLocator private constructor(
    private val sourceFiles: List<SourceCodeFile>,
    private val buildFiles: List<ProjectTextFile>,
    private val configFiles: List<ProjectTextFile>,
    private val versionCatalogFile: SourceCodeFile?,
) {

    fun locateForRule(
        ruleId: String,
        configuredProperties: List<String> = emptyList(),
        extraKeywords: List<String> = emptyList(),
    ): List<SourceEvidence> {
        val results = linkedMapOf<Pair<String, Int>, SourceEvidence>()

        fun add(evidence: SourceEvidence) {
            if (results.size < MAX_EVIDENCE_PER_TASK) {
                results.putIfAbsent(evidence.relativePath to evidence.lineNumber, evidence)
            }
        }

        // 1. Rule-specific Java/Kotlin AST-free structural patterns
        val beanTypes = RULE_TO_BEAN_TYPES[ruleId].orEmpty()
        if (beanTypes.isNotEmpty()) {
            findBeanDeclarations(beanTypes).forEach(::add)
        }

        when (ruleId) {
            "BT-BATCH-001", "BT-BATCH-002", "LIVE-BATCH-001" -> {
                findSourcePattern(BATCH_TRAP_REGEX, "Spring Batch manual configuration").forEach(::add)
            }
            "LIVE-SCHED-002" -> {
                findSourcePattern(FIXED_DELAY_SCHEDULED_REGEX, "@Scheduled(fixedDelay)").forEach(::add)
            }
            "BT-DIFF-003" -> {
                findSourcePattern(EXCLUDE_ANNOTATION_REGEX, "Auto-configuration exclude attribute").forEach(::add)
                findInConfigFiles("spring.autoconfigure.exclude", "spring.autoconfigure.exclude").forEach(::add)
            }
            "BT-CLASSIC-001" -> {
                findInBuildAndCatalog(CLASSIC_BRIDGE_REGEX, "Spring Boot 4 classic bridge artifact").forEach(::add)
            }
            "BT-JPA-001", "LIVE-JPA-001", "LIVE-JPA-002" -> {
                findSourcePattern(OSIV_MANUAL_BEAN_REGEX, "Manual OpenEntityManagerInView bean").forEach(::add)
            }
            "BT-RSOCKET-001", "LIVE-RSOCKET-001" -> {
                findSourcePattern(RSOCKET_CUSTOMIZER_REGEX, "RSocketServerCustomizer").forEach(::add)
            }
            "BT-SEC-001", "LIVE-SEC-001", "BT-OAUTH2-001", "LIVE-OAUTH2-001" -> {
                findSourcePattern(ENABLE_WEB_SECURITY_REGEX, "Spring Security configuration").forEach(::add)
            }
            "BT-VTHREADS-001", "LIVE-VTHREADS-001", "BT-TASK-001", "LIVE-TASK-001" -> {
                findSourcePattern(ENABLE_ASYNC_REGEX, "Async/Executor configuration").forEach(::add)
            }
        }

        // 2. Extra keywords (e.g. specific bean name from LIVE-* or Boot 3 class simple name from split/regression)
        for (keyword in extraKeywords) {
            val trimmed = keyword.trim()
            if (trimmed.length < 3) continue
            val regex = Regex("""\b${Regex.escape(trimmed)}\b""")
            findSourcePattern(regex, "Reference to '$trimmed'").forEach(::add)
            findInBuildAndCatalog(regex, "Build reference to '$trimmed'").forEach(::add)
        }

        // 3. Matching configuration property locations in application*.{yml,yaml,properties}
        for (prop in configuredProperties.take(4)) {
            findInConfigFiles(prop, "Configured property '$prop'").forEach(::add)
        }

        return results.values
            .sortedWith(compareBy({ it.relativePath }, { it.lineNumber }))
            .take(MAX_EVIDENCE_PER_TASK)
    }

    fun locateVersionCatalog(): SourceEvidence? {
        val cat = versionCatalogFile ?: return null
        val idx = cat.lines.indexOfFirst { it.trim().equals("[libraries]", ignoreCase = true) }
        val lineNum = if (idx >= 0) idx + 1 else 1
        val snippet = cat.lines.getOrNull(lineNum - 1).orEmpty()
        return SourceEvidence(
            relativePath = cat.relativePath,
            lineNumber = lineNum,
            matchedSignal = "Gradle Version Catalog",
            snippet = AutoFixSanitizer.sanitizeForPromptData(snippet),
        )
    }

    fun locateConfigFile(relativePath: String, keyHint: String? = null): List<SourceEvidence> {
        val file = configFiles.firstOrNull { it.relativePath == relativePath } ?: return emptyList()
        if (keyHint.isNullOrBlank()) {
            return listOf(
                SourceEvidence(
                    relativePath = file.relativePath,
                    lineNumber = 1,
                    matchedSignal = "Configuration file",
                    snippet = AutoFixSanitizer.sanitizeForPromptData(file.content.lineSequence().firstOrNull().orEmpty()),
                ),
            )
        }
        val lines = file.content.lines()
        val exactLines = exactConfigLineNumbers(file, keyHint)
        if (exactLines.isNotEmpty()) {
            return exactLines.take(3).map { lineNum ->
                SourceEvidence(
                    relativePath = file.relativePath,
                    lineNumber = lineNum,
                    matchedSignal = "Property '$keyHint'",
                    snippet = AutoFixSanitizer.sanitizeForPromptData(lines.getOrNull(lineNum - 1).orEmpty()),
                )
            }
        }
        return emptyList()
    }

    private fun findBeanDeclarations(beanTypes: List<String>): List<SourceEvidence> {
        val typeAlternation = beanTypes.joinToString("|") { Regex.escape(it) }
        val typeRegex = Regex("""\b($typeAlternation)\b""")
        val hits = mutableListOf<SourceEvidence>()

        for (file in sourceFiles) {
            val lines = file.lines
            for (i in lines.indices) {
                val trimmed = lines[i].trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) continue
                if (!BEAN_ANNOTATION_REGEX.containsMatchIn(trimmed)) continue
                // Inspect @Bean line plus next up to 8 lines for return type / method signature
                val windowEnd = (i + 8).coerceAtMost(lines.lastIndex)
                for (j in i..windowEnd) {
                    val candidate = lines[j]
                    val match = typeRegex.find(candidate)
                    if (match != null) {
                        val matchedType = match.groupValues[1]
                        val snippet = if (j == i) candidate else "${lines[i].trim()} ${candidate.trim()}"
                        hits += SourceEvidence(
                            relativePath = file.relativePath,
                            lineNumber = i + 1,
                            matchedSignal = "Custom @Bean $matchedType",
                            snippet = AutoFixSanitizer.sanitizeForPromptData(snippet),
                        )
                        break
                    }
                    if (j > i && BEAN_ANNOTATION_REGEX.containsMatchIn(candidate)) {
                        break
                    }
                }
            }
        }
        return hits
    }

    private fun findSourcePattern(regex: Regex, signal: String): List<SourceEvidence> {
        val hits = mutableListOf<SourceEvidence>()
        for (file in sourceFiles) {
            file.lines.forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (regex.containsMatchIn(line)) {
                    hits += SourceEvidence(
                        relativePath = file.relativePath,
                        lineNumber = idx + 1,
                        matchedSignal = signal,
                        snippet = AutoFixSanitizer.sanitizeForPromptData(line),
                    )
                }
            }
        }
        return hits
    }

    private fun findInBuildAndCatalog(regex: Regex, signal: String): List<SourceEvidence> {
        val hits = mutableListOf<SourceEvidence>()
        for (file in buildFiles) {
            file.content.lines().forEachIndexed { idx, line ->
                if (regex.containsMatchIn(line)) {
                    hits += SourceEvidence(
                        relativePath = file.relativePath,
                        lineNumber = idx + 1,
                        matchedSignal = signal,
                        snippet = AutoFixSanitizer.sanitizeForPromptData(line),
                    )
                }
            }
        }
        versionCatalogFile?.let { cat ->
            cat.lines.forEachIndexed { idx, line ->
                if (regex.containsMatchIn(line)) {
                    hits += SourceEvidence(
                        relativePath = cat.relativePath,
                        lineNumber = idx + 1,
                        matchedSignal = signal,
                        snippet = AutoFixSanitizer.sanitizeForPromptData(line),
                    )
                }
            }
        }
        return hits
    }

    private fun findInConfigFiles(propertyKey: String, signal: String): List<SourceEvidence> {
        val hits = mutableListOf<SourceEvidence>()
        for (file in configFiles) {
            val lines = file.content.lines()
            for (lineNum in exactConfigLineNumbers(file, propertyKey)) {
                hits += SourceEvidence(
                    relativePath = file.relativePath,
                    lineNumber = lineNum,
                    matchedSignal = signal,
                    snippet = AutoFixSanitizer.sanitizeForPromptData(lines.getOrNull(lineNum - 1).orEmpty()),
                )
            }
        }
        return hits
    }

    private fun exactConfigLineNumbers(file: ProjectTextFile, canonicalKey: String): List<Int> = when (file.kind) {
        ProjectFileKind.YAML -> YamlPatcher.findLineNumbers(file.content, canonicalKey)
        ProjectFileKind.PROPERTIES -> PropertiesPatcher.findLineNumbers(file.content, canonicalKey)
        else -> emptyList()
    }

    companion object {
        private const val MAX_SOURCE_FILE_BYTES: Long = 512L * 1024L
        private const val MAX_SOURCE_FILES: Int = 1_000
        private const val MAX_EVIDENCE_PER_TASK: Int = 6

        private val IGNORED_DIRS = setOf(
            ".git",
            ".gradle",
            ".idea",
            ".mvn",
            "build",
            "target",
            "out",
            "node_modules",
        )

        private val BEAN_ANNOTATION_REGEX = Regex("""@Bean\b""")
        private val BATCH_TRAP_REGEX = Regex("""@EnableBatchProcessing\b|\bDefaultBatchConfiguration\b""")
        private val FIXED_DELAY_SCHEDULED_REGEX = Regex("""@Scheduled\s*\([^)]*\bfixedDelay(?:String)?\s*=""")
        private val EXCLUDE_ANNOTATION_REGEX = Regex("""@(?:SpringBootApplication|EnableAutoConfiguration)\s*\([^)]*\bexclude(?:Name)?\s*=""")
        private val CLASSIC_BRIDGE_REGEX = Regex("""spring-boot-(?:starter|autoconfigure)(?:-test)?-classic(?:-modules)?""")
        private val OSIV_MANUAL_BEAN_REGEX = Regex("""\bOpenEntityManagerInView(?:Interceptor|Filter)\b""")
        private val RSOCKET_CUSTOMIZER_REGEX = Regex("""\bRSocketServerCustomizer\b""")
        private val ENABLE_WEB_SECURITY_REGEX = Regex("""@(?:EnableWebSecurity|EnableWebFluxSecurity)\b|\bSecurity(?:Web)?FilterChain\b""")
        private val ENABLE_ASYNC_REGEX = Regex("""@EnableAsync\b|\bAsyncConfigurer\b""")

        private val RULE_TO_BEAN_TYPES: Map<String, List<String>> = mapOf(
            "BT-JDBC-001" to listOf("DataSource", "HikariDataSource", "XADataSource"),
            "LIVE-JDBC-001" to listOf("DataSource", "HikariDataSource"),
            "BT-CACHE-001" to listOf("CacheManager", "CaffeineCacheManager"),
            "BT-CACHE-002" to listOf("CacheManager", "RedisCacheManager"),
            "LIVE-CACHE-001" to listOf("CacheManager", "ConcurrentMapCacheManager"),
            "BT-JACKSON-001" to listOf("JsonMapper", "ObjectMapper"),
            "LIVE-JACKSON-001" to listOf("JsonMapper", "ObjectMapper"),
            "BT-JACKSON-002" to listOf("ObjectMapper", "Jackson2ObjectMapperBuilder"),
            "BT-HTTP-001" to listOf("HttpClientSettings", "RestClient", "WebClient"),
            "BT-HTTP-002" to listOf("ClientHttpRequestFactory", "ClientHttpRequestFactoryBuilder", "RestClient"),
            "BT-HTTP-003" to listOf("ClientHttpConnector", "ClientHttpConnectorBuilder", "WebClient"),
            "LIVE-HTTP-001" to listOf("HttpClientSettings", "RestClient", "WebClient", "ClientHttpRequestFactory", "ClientHttpConnector"),
            "BT-R4J-001" to listOf("CircuitBreakerRegistry"),
            "BT-R4J-002" to listOf("RetryRegistry"),
            "BT-R4J-003" to listOf("RateLimiterRegistry"),
            "BT-R4J-004" to listOf("BulkheadRegistry"),
            "BT-R4J-005" to listOf("TimeLimiterRegistry"),
            "BT-R4J-006" to listOf("ThreadPoolBulkheadRegistry"),
            "LIVE-R4J-001" to listOf(
                "CircuitBreakerRegistry",
                "RetryRegistry",
                "RateLimiterRegistry",
                "BulkheadRegistry",
                "TimeLimiterRegistry",
                "ThreadPoolBulkheadRegistry",
            ),
            "BT-KAFKA-001" to listOf("ConcurrentKafkaListenerContainerFactory", "KafkaListenerContainerFactory"),
            "LIVE-KAFKA-001" to listOf("ConcurrentKafkaListenerContainerFactory", "KafkaListenerContainerFactory"),
            "BT-AMQP-001" to listOf("SimpleRabbitListenerContainerFactory", "DirectRabbitListenerContainerFactory", "RabbitListenerContainerFactory"),
            "LIVE-AMQP-001" to listOf("SimpleRabbitListenerContainerFactory", "DirectRabbitListenerContainerFactory", "RabbitListenerContainerFactory"),
            "BT-AMQP-002" to listOf("AmqpConnectionFactory"),
            "BT-AMQP-003" to listOf("AmqpMessageListenerContainerFactory"),
            "LIVE-AMQP-002" to listOf("AmqpConnectionFactory", "AmqpMessageListenerContainerFactory"),
            "BT-JMS-001" to listOf("DefaultJmsListenerContainerFactory", "JmsListenerContainerFactory"),
            "BT-JMS-002" to listOf("JmsTemplate"),
            "LIVE-JMS-001" to listOf("DefaultJmsListenerContainerFactory", "JmsTemplate"),
            "BT-JPA-001" to listOf("EntityManagerFactory", "LocalContainerEntityManagerFactoryBean"),
            "LIVE-JPA-001" to listOf("EntityManagerFactory", "LocalContainerEntityManagerFactoryBean"),
            "BT-REDIS-001" to listOf("RedisConnectionFactory", "LettuceConnectionFactory", "JedisConnectionFactory"),
            "LIVE-REDIS-001" to listOf("RedisConnectionFactory", "LettuceConnectionFactory", "JedisConnectionFactory"),
            "BT-MONGO-001" to listOf("MongoClient", "MongoDatabaseFactory"),
            "LIVE-MONGO-001" to listOf("MongoClient", "MongoDatabaseFactory"),
            "BT-SESSION-001" to listOf("SessionRepository", "ReactiveSessionRepository", "MapSessionRepository"),
            "LIVE-SESSION-001" to listOf("SessionRepository", "ReactiveSessionRepository", "MapSessionRepository"),
            "BT-QUARTZ-001" to listOf("SchedulerFactoryBean", "Scheduler"),
            "BT-QUARTZ-002" to listOf("SchedulerFactoryBean", "DataSource"),
            "LIVE-QUARTZ-001" to listOf("SchedulerFactoryBean", "Scheduler"),
            "BT-MAIL-001" to listOf("JavaMailSender", "JavaMailSenderImpl"),
            "LIVE-MAIL-001" to listOf("JavaMailSender", "JavaMailSenderImpl"),
            "BT-GRAPHQL-001" to listOf("GraphQlSource", "ExecutionGraphQlService"),
            "LIVE-GRAPHQL-001" to listOf("GraphQlSource", "ExecutionGraphQlService"),
            "BT-BATCH-001" to listOf("JobRepository", "JobLauncher", "JobOperator"),
            "BT-BATCH-002" to listOf("JobRepository", "DataSource"),
            "BT-FLYWAY-001" to listOf("Flyway"),
            "BT-LIQUIBASE-001" to listOf("SpringLiquibase"),
            "BT-R2DBC-001" to listOf("ConnectionFactory", "ConnectionPool"),
            "LIVE-R2DBC-001" to listOf("ConnectionFactory", "ConnectionPool"),
            "BT-SEC-001" to listOf("SecurityFilterChain", "SecurityWebFilterChain"),
            "LIVE-SEC-001" to listOf("SecurityFilterChain", "SecurityWebFilterChain"),
            "BT-OAUTH2-001" to listOf("JwtDecoder", "ReactiveJwtDecoder", "OpaqueTokenIntrospector", "JwtAuthenticationConverter", "SecurityFilterChain"),
            "LIVE-OAUTH2-001" to listOf("JwtDecoder", "ReactiveJwtDecoder", "OpaqueTokenIntrospector", "JwtAuthenticationConverter", "SecurityFilterChain"),
            "BT-OAUTH2-002" to listOf("ClientRegistrationRepository", "ReactiveClientRegistrationRepository"),
            "LIVE-OAUTH2-002" to listOf("ClientRegistrationRepository", "ReactiveClientRegistrationRepository"),
            "BT-SSL-001" to listOf("SslBundles", "SslBundleRegistry"),
            "LIVE-SSL-001" to listOf("SslBundles", "SslBundleRegistry", "WebServerFactoryCustomizer"),
            "BT-OBS-001" to listOf("MeterRegistry", "OtlpMeterRegistry"),
            "BT-OBS-002" to listOf("MeterRegistry", "PrometheusMeterRegistry"),
            "LIVE-OBS-001" to listOf("MeterRegistry", "OtlpMeterRegistry", "PrometheusMeterRegistry"),
            "BT-OBS-003" to listOf("OtlpHttpSpanExporter", "OtlpGrpcSpanExporter", "SpanExporter"),
            "LIVE-OBS-002" to listOf("OtlpHttpSpanExporter", "OtlpGrpcSpanExporter", "SpanExporter"),
            "BT-OBS-004" to listOf("OtlpHttpLogRecordExporter", "OtlpGrpcLogRecordExporter", "LogRecordExporter"),
            "LIVE-OBS-003" to listOf("OtlpHttpLogRecordExporter", "OtlpGrpcLogRecordExporter", "LogRecordExporter"),
            "BT-VTHREADS-001" to listOf("TaskExecutor", "Executor", "AsyncTaskExecutor", "SimpleAsyncTaskExecutor"),
            "LIVE-VTHREADS-001" to listOf("TaskExecutor", "Executor", "AsyncTaskExecutor", "ThreadPoolTaskExecutor"),
            "BT-TASK-001" to listOf("TaskExecutor", "Executor", "ThreadPoolTaskExecutor"),
            "LIVE-TASK-001" to listOf("TaskExecutor", "Executor", "ThreadPoolTaskExecutor"),
            "BT-SCHED-001" to listOf("TaskScheduler", "ThreadPoolTaskScheduler", "SimpleAsyncTaskScheduler"),
            "LIVE-SCHED-001" to listOf("TaskScheduler", "ThreadPoolTaskScheduler", "SimpleAsyncTaskScheduler"),
        )

        fun scan(
            projectRoot: Path,
            buildFiles: List<ProjectTextFile>,
            configFiles: List<ProjectTextFile>,
        ): SourceEvidenceLocator {
            val realRoot = projectRoot.toAbsolutePath().normalize().toRealPath()
            val sources = mutableListOf<SourceCodeFile>()

            Files.walkFileTree(
                realRoot,
                emptySet<FileVisitOption>(),
                10,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (sources.size >= MAX_SOURCE_FILES) return FileVisitResult.TERMINATE
                        if (dir == realRoot) return FileVisitResult.CONTINUE
                        if (Files.isSymbolicLink(dir)) return FileVisitResult.SKIP_SUBTREE
                        val dirName = dir.fileName?.toString().orEmpty()
                        if (dirName in IGNORED_DIRS) return FileVisitResult.SKIP_SUBTREE
                        val relPosix = realRoot.relativize(dir).toString().replace('\\', '/')
                        if (relPosix == "src/test" || relPosix.endsWith("/src/test")) {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (sources.size >= MAX_SOURCE_FILES) return FileVisitResult.TERMINATE
                        if (Files.isSymbolicLink(file) || !attrs.isRegularFile) return FileVisitResult.CONTINUE
                        val name = file.fileName?.toString().orEmpty().lowercase(Locale.ROOT)
                        if (!name.endsWith(".java") && !name.endsWith(".kt")) return FileVisitResult.CONTINUE
                        if (attrs.size() > MAX_SOURCE_FILE_BYTES) return FileVisitResult.CONTINUE

                        val realFile = runCatching { file.toRealPath() }.getOrNull() ?: return FileVisitResult.CONTINUE
                        if (!realFile.startsWith(realRoot)) return FileVisitResult.CONTINUE

                        val content = runCatching { Files.readString(realFile, StandardCharsets.UTF_8) }.getOrNull()
                            ?: return FileVisitResult.CONTINUE
                        val rel = realRoot.relativize(realFile).toString().replace('\\', '/')
                        sources += SourceCodeFile(relativePath = rel, lines = content.lines())
                        return FileVisitResult.CONTINUE
                    }
                },
            )

            val catalog = readVersionCatalog(realRoot)

            return SourceEvidenceLocator(
                sourceFiles = sources.sortedBy { it.relativePath },
                buildFiles = buildFiles,
                configFiles = configFiles,
                versionCatalogFile = catalog,
            )
        }

        private fun readVersionCatalog(realRoot: Path): SourceCodeFile? {
            val local = realRoot.resolve("gradle/libs.versions.toml")
            if (Files.isRegularFile(local, LinkOption.NOFOLLOW_LINKS) && Files.size(local) <= MAX_SOURCE_FILE_BYTES) {
                val realCat = runCatching { local.toRealPath() }.getOrNull()
                if (realCat != null && realCat.startsWith(realRoot)) {
                    val content = runCatching { Files.readString(realCat, StandardCharsets.UTF_8) }.getOrNull()
                    if (content != null) {
                        return SourceCodeFile("gradle/libs.versions.toml", content.lines())
                    }
                }
            }
            return null
        }
    }
}
