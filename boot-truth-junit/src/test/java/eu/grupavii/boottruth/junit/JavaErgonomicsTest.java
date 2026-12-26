package eu.grupavii.boottruth.junit;

import eu.grupavii.boottruth.core.BuiltInLiveChecks;
import eu.grupavii.boottruth.core.BuiltInRules;
import eu.grupavii.boottruth.core.LivePropertyCheck;
import eu.grupavii.boottruth.core.LiveVerificationViolation;
import eu.grupavii.boottruth.core.PropertyConsumerRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies first-class Java 21 ergonomics across BootTruth's Kotlin-implemented public APIs.
 */
class JavaErgonomicsTest {

    @Test
    void fluentAssertionsAndCoreCatalogWorkSeamlesslyFromPureJava(@TempDir Path tempDir) {
        assertThat(BuiltInRules.defaults()).isNotEmpty();
        assertThat(BuiltInRules.DATASOURCE_HIKARI_BACKOFF.getId()).isEqualTo("BT-JDBC-001");
        assertThat(BuiltInLiveChecks.defaults()).isNotEmpty();
        assertThat(BuiltInLiveChecks.HIKARI_POOL_CONFIG.getId()).isEqualTo("LIVE-JDBC-001");
        Path snapshotFile = tempDir.resolve("conditions.json");

        PropertyConsumerRule customRule = PropertyConsumerRule.builder("JAVA-CUSTOM-001")
            .propertyPrefix("acme.custom")
            .expectedConsumer("AcmeCustomAutoConfiguration")
            .description("Custom property prefix orphaned.")
            .remediation("Add acme-custom-starter.")
            .build();

        LivePropertyCheck customLiveCheck = new LivePropertyCheck() {
            @Override
            public String getId() {
                return "JAVA-LIVE-001";
            }

            @Override
            public List<LiveVerificationViolation> verify(
                org.springframework.context.ConfigurableApplicationContext context
            ) {
                return List.of();
            }
        };

        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
            .withPropertyValues(
                "spring.datasource.url=jdbc:h2:mem:java-ergonomics",
                "spring.datasource.hikari.maximum-pool-size=18",
                "spring.datasource.hikari.connection-timeout=4000"
            )
            .run(context -> BootTruthAssertions.verify(context)
                .withCustomRules(customRule)
                .withCustomLiveChecks(customLiveCheck)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
                .assertNoClassicBridgeJars()
                .exportConditionsSnapshot(snapshotFile)
                .assertHikariPoolConfigApplied(18, 4_000L));
        assertThat(Files.isRegularFile(snapshotFile)).isTrue();
    }
}
