package eu.grupavii.boottruth.junit;

import eu.grupavii.boottruth.core.BuiltInLiveChecks;
import eu.grupavii.boottruth.core.BuiltInRules;
import eu.grupavii.boottruth.core.LivePropertyCheck;
import eu.grupavii.boottruth.core.LiveVerificationViolation;
import eu.grupavii.boottruth.core.PropertyConsumerRule;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies first-class Java 21 ergonomics across BootTruth's Kotlin-implemented public APIs.
 */
class JavaErgonomicsTest {

    @Test
    void fluentAssertionsAndCoreCatalogWorkSeamlesslyFromPureJava() {
        assertThat(BuiltInRules.defaults()).isNotEmpty();
        assertThat(BuiltInLiveChecks.defaults()).isNotEmpty();

        PropertyConsumerRule customRule = new PropertyConsumerRule(
            "JAVA-CUSTOM-001",
            List.of("acme.custom"),
            List.of("AcmeCustomAutoConfiguration"),
            "Custom property prefix orphaned.",
            "Add acme-custom-starter."
        );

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
                .assertHikariPoolConfigApplied(18, 4_000L));
    }
}
