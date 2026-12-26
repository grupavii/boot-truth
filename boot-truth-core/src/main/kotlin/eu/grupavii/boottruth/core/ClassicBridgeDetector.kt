package eu.grupavii.boottruth.core

import org.springframework.context.ConfigurableApplicationContext
import org.springframework.util.ClassUtils
import java.io.IOException
import java.net.URL
import java.util.jar.Manifest

public enum class ClassicBridgeKind {
    RUNTIME,
    TEST,
}

public data class ClassicBridgeArtifact(
    public val artifactId: String,
    public val automaticModuleName: String,
    public val version: String?,
    public val kind: ClassicBridgeKind,
    public val location: String,
) {
    public fun coordinates(): String =
        if (version.isNullOrBlank()) {
            "org.springframework.boot:$artifactId"
        } else {
            "org.springframework.boot:$artifactId:$version"
        }
}

public data class ClassicBridgeReport @JvmOverloads constructor(
    public val detectedArtifacts: List<ClassicBridgeArtifact>,
    public val severity: RuleSeverity = RuleSeverity.WARN,
) {
    public val hasClassicBridgeJars: Boolean get() = detectedArtifacts.isNotEmpty()
    public val hasRuntimeBridgeJars: Boolean get() = detectedArtifacts.any { it.kind == ClassicBridgeKind.RUNTIME }
    public val hasTestBridgeJars: Boolean get() = detectedArtifacts.any { it.kind == ClassicBridgeKind.TEST }
    public val hasErrors: Boolean get() = hasClassicBridgeJars && severity == RuleSeverity.ERROR

    public fun formatReport(): String {
        if (detectedArtifacts.isEmpty()) {
            return "BootTruth classic bridge check (${ClassicBridgeDetector.RULE_ID}): 0 Spring Boot 4 classic bridge JARs detected."
        }
        val formattedArtifacts = detectedArtifacts.joinToString(", ") { "${it.coordinates()} [${it.kind}]" }
        val formattedLocations = detectedArtifacts.joinToString(" | ") { it.location }
        return buildString {
            appendLine("BootTruth detected ${detectedArtifacts.size} Spring Boot 4 classic migration bridge JAR(s) on the classpath:")
            appendLine()
            appendLine("[$severity] ${ClassicBridgeDetector.RULE_ID}: Spring Boot 4 classic bridge JAR(s) detected on classpath (permanent migration crutches mask missing modular starters and re-bundle monolithic auto-configuration).")
            appendLine("  Detected artifacts    : $formattedArtifacts")
            appendLine("  Classpath locations   : $formattedLocations")
            append("  Remediation           : Replace spring-boot-starter-classic / spring-boot-autoconfigure-classic (and spring-boot-starter-test-classic for slice tests) with explicit Spring Boot 4 modular starters (e.g., spring-boot-starter-webmvc, spring-boot-starter-jdbc, spring-boot-starter-*-test), then remove the classic bridge dependency.")
        }
    }
}

/**
 * Detects Spring Boot 4 temporary migration bridge JARs (`spring-boot-autoconfigure-classic`,
 * `spring-boot-autoconfigure-classic-modules`, `spring-boot-starter-classic`,
 * `spring-boot-starter-test-classic`, and `spring-boot-test-classic-modules`) on the classpath.
 *
 * Because these aggregator artifacts ship zero `.class` files and only `META-INF/MANIFEST.MF`
 * metadata, detection inspects `META-INF/MANIFEST.MF` entries via the standard [ClassLoader]
 * API (compatible with both exploded classpaths and Spring Boot executable fat JARs).
 */
public class ClassicBridgeDetector {

    @JvmOverloads
    public fun inspect(
        context: ConfigurableApplicationContext,
        severity: RuleSeverity = RuleSeverity.WARN,
        includeTestBridges: Boolean = true,
    ): ClassicBridgeReport = inspect(
        classLoader = context.classLoader ?: ClassUtils.getDefaultClassLoader(),
        severity = severity,
        includeTestBridges = includeTestBridges,
    )

    @JvmOverloads
    public fun inspect(
        classLoader: ClassLoader?,
        severity: RuleSeverity = RuleSeverity.WARN,
        includeTestBridges: Boolean = true,
    ): ClassicBridgeReport {
        val effectiveClassLoader = classLoader ?: ClassUtils.getDefaultClassLoader()
            ?: return ClassicBridgeReport(emptyList(), severity)

        val detectedByArtifactId = linkedMapOf<String, ClassicBridgeArtifact>()
        val manifests = try {
            effectiveClassLoader.getResources(MANIFEST_RESOURCE)
        } catch (_: IOException) {
            return ClassicBridgeReport(emptyList(), severity)
        }

        while (manifests.hasMoreElements()) {
            val url = manifests.nextElement()
            val artifact = parseClassicBridgeManifest(url) ?: continue
            if (!includeTestBridges && artifact.kind == ClassicBridgeKind.TEST) {
                continue
            }
            detectedByArtifactId.putIfAbsent(artifact.artifactId, artifact)
        }

        val sorted = detectedByArtifactId.values.sortedWith(
            compareBy<ClassicBridgeArtifact>({ it.kind.ordinal }, { it.artifactId }),
        )
        return ClassicBridgeReport(
            detectedArtifacts = sorted,
            severity = severity,
        )
    }

    private fun parseClassicBridgeManifest(url: URL): ClassicBridgeArtifact? {
        val manifest = try {
            val connection = url.openConnection()
            connection.useCaches = false
            connection.getInputStream().use { Manifest(it) }
        } catch (_: IOException) {
            return null
        }

        val attrs = manifest.mainAttributes ?: return null
        val automaticModuleName = attrs.getValue("Automatic-Module-Name")?.trim()
        val implementationTitle = attrs.getValue("Implementation-Title")?.trim()
        val version = attrs.getValue("Implementation-Version")?.trim()?.takeIf { it.isNotEmpty() }

        val spec = automaticModuleName?.let { KNOWN_BY_MODULE_NAME[it] }
            ?: implementationTitle?.let { KNOWN_BY_IMPLEMENTATION_TITLE[it] }
            ?: return null

        return ClassicBridgeArtifact(
            artifactId = spec.artifactId,
            automaticModuleName = automaticModuleName ?: spec.automaticModuleName,
            version = version,
            kind = spec.kind,
            location = normalizeLocation(url),
        )
    }

    private fun normalizeLocation(url: URL): String {
        val raw = url.toString()
        return raw.removeSuffix("!/$MANIFEST_RESOURCE").removeSuffix("/$MANIFEST_RESOURCE")
    }

    private data class KnownClassicBridge(
        val artifactId: String,
        val automaticModuleName: String,
        val kind: ClassicBridgeKind,
    )

    public companion object {
        public const val RULE_ID: String = "BT-CLASSIC-001"
        private const val MANIFEST_RESOURCE: String = "META-INF/MANIFEST.MF"

        private val KNOWN_BRIDGES: List<KnownClassicBridge> = listOf(
            KnownClassicBridge(
                artifactId = "spring-boot-autoconfigure-classic",
                automaticModuleName = "spring.boot.autoconfigure.classic",
                kind = ClassicBridgeKind.RUNTIME,
            ),
            KnownClassicBridge(
                artifactId = "spring-boot-autoconfigure-classic-modules",
                automaticModuleName = "spring.boot.autoconfigure.classic.modules",
                kind = ClassicBridgeKind.RUNTIME,
            ),
            KnownClassicBridge(
                artifactId = "spring-boot-starter-classic",
                automaticModuleName = "spring.boot.starter.classic",
                kind = ClassicBridgeKind.RUNTIME,
            ),
            KnownClassicBridge(
                artifactId = "spring-boot-starter-test-classic",
                automaticModuleName = "spring.boot.starter.test.classic",
                kind = ClassicBridgeKind.TEST,
            ),
            KnownClassicBridge(
                artifactId = "spring-boot-test-classic-modules",
                automaticModuleName = "spring.boot.test.classic.modules",
                kind = ClassicBridgeKind.TEST,
            ),
        )

        private val KNOWN_BY_MODULE_NAME: Map<String, KnownClassicBridge> =
            KNOWN_BRIDGES.associateBy { it.automaticModuleName }

        private val KNOWN_BY_IMPLEMENTATION_TITLE: Map<String, KnownClassicBridge> = mapOf(
            "Spring Boot AutoConfigure Classic" to KNOWN_BRIDGES[0],
            "Spring Boot AutoConfigure Classic Modules" to KNOWN_BRIDGES[1],
            "Spring Boot Test Classic Modules" to KNOWN_BRIDGES[4],
        )
    }
}
