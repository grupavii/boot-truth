# BootTruth — Kotlin 2.2+ Adoption Quickstart

---

## 1. Add Dependencies (`settings.gradle.kts` & `build.gradle.kts`)

```kotlin
// settings.gradle.kts (required while eu.grupavii.boottruth.diff is hosted on Maven Central)
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}
```

```kotlin
// build.gradle.kts
plugins {
    id("eu.grupavii.boottruth.diff") version "0.4.1"
}

dependencies {
    // Layer 1: Opt-in startup guard & live bean verification
    implementation("eu.grupavii.boottruth:boot-truth-starter:0.4.1")

    // Layer 2: JUnit 5 & AssertJ infrastructure contract assertions
    testImplementation("eu.grupavii.boottruth:boot-truth-junit:0.4.1")
}
```

---

## 2. Verify Infrastructure Contracts in `@SpringBootTest`

```kotlin
import eu.grupavii.boottruth.junit.BootTruthAssertions
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.test.context.TestConstructor

@SpringBootTest
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class InfrastructureContractTest(
    private val context: ConfigurableApplicationContext,
) {
    @Test
    fun `critical yaml configuration must not be silently ignored`() {
        BootTruthAssertions.verify(context)
            .assertNoOrphanedProperties()
            .assertLivePropertiesApplied()
            .assertNoSilentCacheFallback()
            .assertHikariPoolConfigApplied(expectedMaxPoolSize = 25, expectedConnectionTimeoutMs = 5_000L)
            .assertKafkaListenerConfigApplied(expectedConcurrency = 4, expectVirtualThreads = true)
            .assertSecurityFilterChainPresent()
    }
}
```

---

## 3. Fast Slice Proof Tests with `ApplicationContextRunner`

```kotlin
import eu.grupavii.boottruth.junit.BootTruthAssertions
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner

class VirtualThreadsContractTest {

    @Test
    fun `virtual threads executor applies simple concurrency limit`() {
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration::class.java))
            .withPropertyValues(
                "spring.threads.virtual.enabled=true",
                "spring.task.execution.simple.concurrency-limit=64",
            )
            .run { context ->
                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }
    }
}
```

---

## 4. Enable Startup Guard & Live Verification (`application.yml`)

```yaml
boot-truth:
  enabled: true
  mode: WARN # Set FAIL in staging/CI profiles
  live-verification:
    enabled: true
```

---

## 5. Run `/actuator/conditions` Diff in Gradle & GitHub Actions

```kotlin
// build.gradle.kts
bootTruthDiff {
    baseline.set(file("samples/baseline-boot3.json"))
    target.set(file("samples/target-boot4.json"))
    format.set("markdown")
    failOnRegression.set(true)
    outputFile.set(layout.buildDirectory.file("reports/boot-truth/diff.md"))
}
```

```yaml
# .github/workflows/boot-upgrade-gate.yml
- uses: grupavii/boot-truth/.github/actions/boot-truth-diff@v0.4.1
  with:
    baseline: samples/baseline-boot3.json
    target: samples/target-boot4.json
    version: "0.4.1"
    fail-on-regression: "true"
    comment-on-pr: "true"
```
