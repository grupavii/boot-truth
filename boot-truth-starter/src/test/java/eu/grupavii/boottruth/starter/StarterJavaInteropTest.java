package eu.grupavii.boottruth.starter;

import eu.grupavii.boottruth.core.BuiltInRules;
import eu.grupavii.boottruth.core.ClassicBridgeDetector;
import eu.grupavii.boottruth.core.LivePropertyVerifier;
import eu.grupavii.boottruth.core.OrphanedPropertyGuard;
import eu.grupavii.boottruth.core.RuleSeverity;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies pure Java 21 interop for {@code boot-truth-starter} auto-configuration, properties,
 * endpoint descriptors, and failure analysis.
 */
class StarterJavaInteropTest {

    @Test
    void propertiesAndAutoConfigurationWorkFromPureJava() {
        BootTruthProperties props = new BootTruthProperties();
        props.setEnabled(true);
        props.setMode(BootTruthProperties.Mode.FAIL);
        props.getLiveVerification().setEnabled(true);
        props.getClassicBridge().setSeverity(RuleSeverity.ERROR);
        props.getEndpoint().setAllowLiveOverride(false);
        props.getEndpoint().setCacheTtl(Duration.ofSeconds(15));

        BootTruthProperties.CustomRuleProperty custom = new BootTruthProperties.CustomRuleProperty();
        custom.setId("JAVA-STARTER-001");
        custom.getPropertyPrefixes().add("acme.feature");
        custom.getExpectedConsumers().add("AcmeFeatureAutoConfiguration");
        assertThat(custom.toRule().getId()).isEqualTo("JAVA-STARTER-001");

        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                BootTruthAutoConfiguration.class,
                BootTruthEndpointAutoConfiguration.class
            ))
            .withPropertyValues(
                "boot-truth.mode=WARN",
                "boot-truth.live-verification.enabled=true"
            )
            .run(context -> {
                assertThat(context).hasSingleBean(OrphanedPropertyGuard.class);
                assertThat(context).hasSingleBean(LivePropertyVerifier.class);
                assertThat(context).hasSingleBean(ClassicBridgeDetector.class);
                assertThat(BuiltInRules.DATASOURCE_HIKARI_BACKOFF.getId()).isEqualTo("BT-JDBC-001");
            });

        BootTruthStartupFailureAnalyzer analyzer = new BootTruthStartupFailureAnalyzer();
        assertThat(analyzer).isNotNull();
    }
}
