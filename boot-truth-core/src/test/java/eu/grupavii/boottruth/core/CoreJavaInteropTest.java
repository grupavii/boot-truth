package eu.grupavii.boottruth.core;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies pure Java 21 interop across {@code boot-truth-core}'s stable 1.0 API:
 * {@code @JvmField} constants, {@code @JvmStatic} factories, and fluent builders.
 */
class CoreJavaInteropTest {

    @Test
    void builtInRuleAndLiveCheckConstantsAreAccessibleAsStaticJavaFields() {
        assertThat(BuiltInRules.DATASOURCE_HIKARI_BACKOFF.getId()).isEqualTo("BT-JDBC-001");
        assertThat(BuiltInRules.CACHE_CAFFEINE_FALLBACK.getId()).isEqualTo("BT-CACHE-001");
        assertThat(BuiltInRules.defaults()).contains(
            BuiltInRules.DATASOURCE_HIKARI_BACKOFF,
            BuiltInRules.CACHE_CAFFEINE_FALLBACK
        );

        assertThat(BuiltInLiveChecks.HIKARI_POOL_CONFIG.getId()).isEqualTo("LIVE-JDBC-001");
        assertThat(BuiltInLiveChecks.JPA_OPEN_IN_VIEW_WARNING.getId()).isEqualTo("LIVE-JPA-002");
        assertThat(BuiltInLiveChecks.defaults()).contains(BuiltInLiveChecks.HIKARI_POOL_CONFIG);
        assertThat(BuiltInLiveChecks.isVirtualThreadExecutor(null)).isFalse();
    }

    @Test
    void buildersAndCoreServicesWorkCleanlyFromJava() {
        PropertyConsumerRule rule = PropertyConsumerRule.builder("JAVA-RULE-001")
            .propertyPrefix("acme.pool")
            .expectedConsumer("AcmePoolAutoConfiguration")
            .description("Acme pool properties are orphaned.")
            .remediation("Add acme-pool-starter.")
            .severity(RuleSeverity.WARN)
            .requirePropertyValue("acme.pool.enabled", "true")
            .disableWhenPropertyValue("acme.pool.mode", "off")
            .ignoreWhenAbsentFromReport(false)
            .build();

        assertThat(rule.getId()).isEqualTo("JAVA-RULE-001");
        assertThat(rule.getSeverity()).isEqualTo(RuleSeverity.WARN);

        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
            "acme.pool.enabled", "true",
            "acme.pool.size", "16"
        )));

        ConditionEvaluationReport report = ConditionEvaluationReport.get(new DefaultListableBeanFactory());
        Condition dummyCondition = (ConditionContext ctx, AnnotatedTypeMetadata md) -> false;
        report.recordConditionEvaluation(
            "com.acme.AcmePoolAutoConfiguration",
            dummyCondition,
            ConditionOutcome.noMatch("found custom bean")
        );

        OrphanedPropertyGuard guard = new OrphanedPropertyGuard(List.of(rule), Set.of());
        GuardReport guardReport = guard.inspect(env, report);
        assertThat(guardReport.getHasViolations()).isTrue();
        assertThat(guardReport.getHasErrors()).isFalse();
        assertThat(guardReport.formatReport()).contains("JAVA-RULE-001");

        LiveVerificationViolation violation = LiveVerificationViolation.builder("JAVA-LIVE-001")
            .propertyKey("acme.pool.size")
            .expectedValue("16")
            .actualValue("4")
            .beanName("acmePool")
            .description("Pool size mismatch.")
            .remediation("Bind acme.pool.size on custom pool bean.")
            .severity(RuleSeverity.ERROR)
            .build();
        assertThat(violation.formatSummary()).contains("JAVA-LIVE-001", "acmePool");

        LivePropertyCheck javaCheck = new LivePropertyCheck() {
            @Override
            public String getId() {
                return "JAVA-LIVE-001";
            }

            @Override
            public List<LiveVerificationViolation> verify(ConfigurableApplicationContext context) {
                return List.of(violation);
            }
        };
        assertThat(new LivePropertyVerifier(List.of(javaCheck))).isNotNull();

        ClassicBridgeReport bridgeReport = new ClassicBridgeDetector().inspect(CoreJavaInteropTest.class.getClassLoader());
        assertThat(bridgeReport.getHasClassicBridgeJars()).isFalse();

        assertThat(SensitiveValueSanitizer.isSensitiveKey("spring.datasource.password")).isTrue();
        assertThat(SensitiveValueSanitizer.sanitizeValue("spring.datasource.password", "s3cr3t"))
            .isEqualTo("<redacted>");
    }
}
