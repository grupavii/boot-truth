package eu.grupavii.boottruth.diff;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies pure Java 21 interop across {@code boot-truth-diff}'s standalone zero-Spring 1.0 API.
 */
class DiffJavaInteropTest {

    private static final String BASELINE_JSON = """
        {
          "contexts": {
            "application": {
              "positiveMatches": {
                "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration": [
                  { "condition": "OnClassCondition", "message": "@ConditionalOnClass found required classes" }
                ],
                "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration": [
                  { "condition": "OnClassCondition", "message": "@ConditionalOnClass found required class" }
                ]
              },
              "negativeMatches": {},
              "exclusions": []
            }
          }
        }
        """;

    private static final String TARGET_JSON = """
        {
          "contexts": {
            "application": {
              "positiveMatches": {
                "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration": [
                  { "condition": "OnClassCondition", "message": "@ConditionalOnClass found required classes" }
                ]
              },
              "negativeMatches": {},
              "exclusions": []
            }
          }
        }
        """;

    @Test
    void diffEngineFormattersPackageMapAndFleetWorkFromPureJava(@TempDir Path tempDir) throws Exception {
        ActuatorConditionsParser parser = new ActuatorConditionsParser();
        ConditionsSnapshot baseline = parser.parse(BASELINE_JSON);
        ConditionsSnapshot target = parser.parse(TARGET_JSON);

        assertThat(Boot3To4PackageMap.canonicalize(
            "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration"
        )).isEqualTo("org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration");
        assertThat(Boot3To4PackageMap.starterHintFor(
            "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration"
        )).isEqualTo("spring-boot-starter-kafka");
        assertThat(Boot3To4PackageMap.getRelocations()).isNotEmpty();
        assertThat(Boot3To4PackageMap.getClassSplitWarnings()).isNotEmpty();

        ConditionsDiffEngine engine = new ConditionsDiffEngine(true, DriftIgnoreRules.EMPTY);
        ConditionsDiffReport report = engine.diff(baseline, target);

        assertThat(report.getHasRegressions()).isTrue();
        assertThat(report.getDisappeared()).hasSize(1);
        assertThat(DiffReportFormatter.formatText(report)).contains("KafkaAutoConfiguration");
        assertThat(DiffReportFormatter.formatMarkdown(report)).contains("KafkaAutoConfiguration");
        assertThat(DiffReportFormatter.formatJson(report)).contains("DISAPPEARED_FROM_REPORT");
        assertThat(DiffReportFormatter.formatSarif(report)).contains(SarifReportFormatter.RULE_DISAPPEARED);
        assertThat(DiffReportFormatter.formatFailureSummary(report)).contains("1 disappeared");

        DriftIgnoreRules ignoreRules = DriftIgnoreRules.fromPatterns(List.of("disappeared:KafkaAutoConfiguration"));
        ConditionsDiffReport cleanReport = new ConditionsDiffEngine(true, ignoreRules).diff(baseline, target);
        assertThat(cleanReport.getHasRegressions()).isFalse();
        assertThat(cleanReport.getSuppressed()).hasSize(1);

        Path baseDir = Files.createDirectories(tempDir.resolve("boot3"));
        Path targetDir = Files.createDirectories(tempDir.resolve("boot4"));
        Files.writeString(baseDir.resolve("orders.json"), BASELINE_JSON);
        Files.writeString(targetDir.resolve("orders.json"), TARGET_JSON);

        FleetDiffEngine fleetEngine = new FleetDiffEngine();
        FleetDiffReport fleetReport = fleetEngine.diffDirectories(baseDir, targetDir, "payments-fleet");
        assertThat(fleetReport.getHasRegressions()).isTrue();
        assertThat(FleetReportFormatter.formatMarkdown(fleetReport)).contains("payments-fleet");
        assertThat(FleetReportFormatter.formatAttestationJson(fleetReport))
            .contains(FleetAttestationPayload.ATTESTATION_PREDICATE_TYPE);
        assertThat(SarifReportFormatter.formatFleet(fleetReport)).contains("orders");
    }
}
