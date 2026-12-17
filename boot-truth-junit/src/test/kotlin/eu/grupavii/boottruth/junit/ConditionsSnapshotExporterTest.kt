package eu.grupavii.boottruth.junit

import com.github.benmanes.caffeine.cache.Caffeine
import eu.grupavii.boottruth.diff.ActuatorConditionsParser
import eu.grupavii.boottruth.diff.ConditionsDiffEngine
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.cache.autoconfigure.CacheAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.cache.annotation.EnableCaching
import org.springframework.context.annotation.Configuration
import java.nio.file.Files
import java.nio.file.Path

class ConditionsSnapshotExporterTest {

    @TempDir
    lateinit var tempDir: Path

    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    class CachingEnabledConfig

    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    @ImportAutoConfiguration(
        classes = [DataSourceAutoConfiguration::class, CacheAutoConfiguration::class],
        exclude = [DataSourceAutoConfiguration::class],
    )
    class ExcludeDataSourceConfig

    @Test
    fun `exports actuator-compatible conditions snapshot without HTTP server and diffs cleanly via boot-truth-diff`() {
        val baselineFile = tempDir.resolve("nested/baseline-conditions.json")
        val targetFile = tempDir.resolve("nested/target-conditions.json")

        val cacheRunner = ApplicationContextRunner()
            .withUserConfiguration(CachingEnabledConfig::class.java)
            .withConfiguration(AutoConfigurations.of(CacheAutoConfiguration::class.java))
            .withPropertyValues("spring.cache.caffeine.spec=maximumSize=500")

        // 1. Export baseline with Caffeine on the classpath
        cacheRunner.run { context ->
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .exportConditionsSnapshot(baselineFile)
        }

        // 2. Export target without Caffeine (simulating silent fallback to SimpleCacheConfiguration)
        cacheRunner
            .withClassLoader(FilteredClassLoader(Caffeine::class.java))
            .run { context ->
                ConditionsSnapshotExporter.export(context, targetFile)
            }

        assertThat(Files.isRegularFile(baselineFile)).isTrue()
        assertThat(Files.isRegularFile(targetFile)).isTrue()

        // 3. Parse both exported snapshots with boot-truth-diff's ActuatorConditionsParser & diff them
        val parser = ActuatorConditionsParser()
        val baseline = parser.parse(baselineFile)
        val target = parser.parse(targetFile)

        assertThat(baseline.positiveMatches.keys)
            .anyMatch { it.endsWith("CaffeineCacheConfiguration") }
        assertThat(target.negativeMatches.keys)
            .anyMatch { it.endsWith("CaffeineCacheConfiguration") }

        val diff = ConditionsDiffEngine().diff(baseline, target)
        assertThat(diff.hasRegressions).isTrue()
        assertThat(diff.regressions.map { it.source })
            .anyMatch { it.endsWith("CaffeineCacheConfiguration") }
        assertThat(diff.newlyActivated.map { it.source })
            .anyMatch { it.endsWith("SimpleCacheConfiguration") }
    }

    @Test
    fun `exports explicit exclusions and unconditional classes deterministically`() {
        ApplicationContextRunner()
            .withUserConfiguration(ExcludeDataSourceConfig::class.java)
            .run { context ->
                val json = ConditionsSnapshotExporter.toJson(context)
                val snapshot = ActuatorConditionsParser().parse(json)

                assertThat(snapshot.exclusions)
                    .contains("org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
                assertThat(snapshot.positiveMatches.keys)
                    .anyMatch { it.endsWith("CacheAutoConfiguration") }
                // Deterministic output: re-exporting produces identical JSON
                assertThat(ConditionsSnapshotExporter.toJson(context)).isEqualTo(json)
            }
    }
}
