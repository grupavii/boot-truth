# BootTruth — Java 21+ Adoption Quickstart

BootTruth is written in Kotlin with `@JvmStatic` and `@JvmOverloads` across its public API so Java teams get native ergonomics with zero Kotlin boilerplate.

---

## 1. Add Dependencies

### Maven (`pom.xml`)

```xml
<properties>
  <boot-truth.version>0.5.0</boot-truth.version>
</properties>

<dependencies>
  <!-- Layer 1: Opt-in startup guard & live bean verification -->
  <dependency>
    <groupId>eu.grupavii.boottruth</groupId>
    <artifactId>boot-truth-starter</artifactId>
    <version>${boot-truth.version}</version>
  </dependency>

  <!-- Layer 2: JUnit 5 & AssertJ infrastructure contract assertions -->
  <dependency>
    <groupId>eu.grupavii.boottruth</groupId>
    <artifactId>boot-truth-junit</artifactId>
    <version>${boot-truth.version}</version>
    <scope>test</scope>
  </dependency>
</dependencies>
```

### Gradle (Groovy DSL — `build.gradle`)

```groovy
dependencies {
    implementation 'eu.grupavii.boottruth:boot-truth-starter:0.5.0'
    testImplementation 'eu.grupavii.boottruth:boot-truth-junit:0.5.0'
}
```

---

## 2. Verify Infrastructure Contracts in `@SpringBootTest`

```java
import eu.grupavii.boottruth.junit.BootTruthAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootTest
class InfrastructureContractTest {

    @Autowired
    private ConfigurableApplicationContext context;

    @Test
    void criticalYamlConfigurationMustTakeEffect() {
        BootTruthAssertions.verify(context)
            .assertNoOrphanedProperties()
            .assertLivePropertiesApplied()
            .assertNoClassicBridgeJars()
            .assertNoSilentCacheFallback()
            .assertHikariPoolConfigApplied(25, 5_000L)
            .assertSecurityFilterChainPresent();
        // Optional: export /actuator/conditions-compatible snapshot in CI without booting HTTP Actuator
        // .exportConditionsSnapshot(Path.of("build/conditions-target.json"));
    }
}
```

---

## 3. Enable Startup Guard, Live Verification & `/actuator/boottruth` (`application.yml`)

```yaml
boot-truth:
  enabled: true
  mode: WARN # Use FAIL in CI/staging to abort startup on orphaned properties or live mismatches
  live-verification:
    enabled: true
    disabled-checks: []
  disabled-rules: []
  custom-rules:
    - id: ACME-MAIL-001
      property-prefixes:
        - acme.mail
      expected-consumers:
        - AcmeMailAutoConfiguration
      description: "acme.mail.* configured, but AcmeMailAutoConfiguration backed off."
      remediation: "Add acme-mail-spring-boot-starter to the classpath."

# Optional (zero-bloat): if spring-boot-starter-actuator is on the classpath,
# expose /actuator/boottruth (supports ?includeLiveVerification=true on demand):
management:
  endpoints:
    web:
      exposure:
        include: health,conditions,boottruth
```

---

## 4. Register a Custom `LivePropertyCheck` Bean in Java

Any Spring bean implementing `LivePropertyCheck` is automatically picked up by `boot-truth-starter` when `boot-truth.live-verification.enabled=true`:

```java
import eu.grupavii.boottruth.core.LivePropertyCheck;
import eu.grupavii.boottruth.core.LiveVerificationViolation;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration(proxyBeanMethods = false)
public class CustomLiveChecksConfig {

    @Bean
    LivePropertyCheck customPoolCheck() {
        return new LivePropertyCheck() {
            @Override
            public String getId() {
                return "ACME-LIVE-001";
            }

            @Override
            public List<LiveVerificationViolation> verify(ConfigurableApplicationContext context) {
                String configured = context.getEnvironment().getProperty("acme.worker.threads");
                if (configured == null) {
                    return List.of(); // Zero-false-positive invariant
                }
                // Inspect your live bean and return violations if values diverged
                return List.of();
            }
        };
    }
}
```

---

## 5. Run `/actuator/conditions` Drift Checks in Maven

```xml
<build>
  <plugins>
    <plugin>
      <groupId>eu.grupavii.boottruth</groupId>
      <artifactId>boot-truth-maven-plugin</artifactId>
      <version>${boot-truth.version}</version>
      <executions>
        <execution>
          <goals>
            <goal>diff</goal>
          </goals>
        </execution>
      </executions>
      <configuration>
        <baseline>${project.basedir}/samples/baseline-boot3.json</baseline>
        <target>${project.basedir}/samples/target-boot4.json</target>
        <format>markdown</format> <!-- text | markdown | json | sarif -->
        <failOnRegression>true</failOnRegression>
        <outputFile>${project.build.directory}/reports/boot-truth/diff.md</outputFile>
      </configuration>
    </plugin>
  </plugins>
</build>
```

For multi-service cutover gates and GitHub Code Scanning, use the standalone `boot-truth-diff` CLI with `--format sarif` or `fleet`:

```bash
boot-truth-diff fleet baseline-snapshots/ target-snapshots/ \
  --format markdown \
  --attestation-out fleet-attestation.json \
  --fail-on-regression
```
