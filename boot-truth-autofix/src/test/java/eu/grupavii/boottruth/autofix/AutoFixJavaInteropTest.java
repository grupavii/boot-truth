package eu.grupavii.boottruth.autofix;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies pure Java 21 interop across {@code boot-truth-autofix}'s standalone zero-Spring 1.0 API.
 */
class AutoFixJavaInteropTest {

    @Test
    void optionsBuilderBuiltInRecipesAndCustomJavaRecipeWorkCleanly(@TempDir Path tempDir) throws Exception {
        assertThat(BuiltInFixRecipes.MONGO_BOOT4_KEY_MIGRATION.getId()).isEqualTo("FIX-MONGO-001");
        assertThat(BuiltInFixRecipes.DISABLE_JPA_OPEN_IN_VIEW.getOptInOnly()).isTrue();
        assertThat(BuiltInFixRecipes.defaults()).contains(BuiltInFixRecipes.MONGO_BOOT4_KEY_MIGRATION);

        Path resourcesDir = Files.createDirectories(tempDir.resolve("src/main/resources"));
        Files.writeString(resourcesDir.resolve("application.yml"), """
            spring:
              data:
                mongodb:
                  uri: mongodb://mongo.internal:27017/orders
            """);

        AutoFixOptions options = AutoFixOptions.builder()
            .includeBuildFiles(false)
            .apply(false)
            .excludeRecipe("FIX-CACHE-001")
            .build();

        AutoFixEngine engine = new AutoFixEngine();
        AutoFixPlan plan = engine.plan(tempDir, options);

        assertThat(plan.getApplied()).isFalse();
        assertThat(plan.getHasApplicablePatches()).isTrue();
        assertThat(AutoFixReportFormatter.formatDiff(plan)).contains("mongodb:");
        assertThat(AutoFixReportFormatter.formatMarkdown(plan)).contains("FIX-MONGO-001");
        assertThat(AutoFixReportFormatter.formatText(plan)).contains("DRY-RUN");
        assertThat(AutoFixReportFormatter.formatJson(plan)).contains("FIX-MONGO-001");

        FixRecipe customRecipe = new FixRecipe() {
            @Override
            public String getId() {
                return "JAVA-FIX-001";
            }

            @Override
            public String getRuleId() {
                return "JAVA-RULE-001";
            }

            @Override
            public FixConfidence getConfidence() {
                return FixConfidence.ADVISORY_ONLY;
            }

            @Override
            public String getDescription() {
                return "Custom Java advisory recipe.";
            }

            @Override
            public void applyTo(MutableFixWorkspace workspace, AutoFixContext context) {
                workspace.recordAdvisory(new FixAction(
                    getId(),
                    getRuleId(),
                    getConfidence(),
                    FixStatus.ADVISORY,
                    null,
                    "Review custom Java migration step",
                    "Emitted from Java FixRecipe SPI."
                ));
            }
        };

        AutoFixPlan customPlan = new AutoFixEngine(List.of(customRecipe)).plan(tempDir);
        assertThat(customPlan.getAdvisories()).hasSize(1);
        assertThat(customPlan.getAdvisories().getFirst().getRecipeId()).isEqualTo("JAVA-FIX-001");
        assertThat(customPlan.getHasAgentTasks()).isTrue();

        AgentRemediationBrief brief = AgentRemediationBuilder.build(tempDir, customPlan);
        assertThat(brief.getHasTasks()).isTrue();
        assertThat(AgentPromptFormatter.formatMarkdown(brief)).contains("JAVA-RULE-001");
        assertThat(AgentPromptFormatter.formatJson(brief)).contains("\"schemaVersion\"");
        assertThat(AutoFixReportFormatter.formatAgentPrompt(customPlan)).contains("JAVA-RULE-001");
        assertThat(AutoFixReportFormatter.formatAgentJson(customPlan)).contains("JAVA-RULE-001");
    }
}
