package eu.grupavii.boottruth.diff

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class Boot3To4ClassSplitCatalogTest {

    private val engine = ConditionsDiffEngine()

    @Test
    fun `expanded classSplitWarnings catalog is consistent, unique, and searchable`() {
        val splits = Boot3To4PackageMap.classSplitWarnings

        assertThat(splits.size).isGreaterThanOrEqualTo(15)
        assertThat(splits.map { it.boot3Class }).doesNotHaveDuplicates()

        for (split in splits) {
            assertThat(split.boot4Replacements.size)
                .withFailMessage("Split ${split.boot3Class} should declare at least 2 Boot 4 replacements")
                .isGreaterThanOrEqualTo(2)
            assertThat(split.note).isNotBlank()
            if (split.coreReplacement != null) {
                assertThat(split.boot4Replacements).contains(split.coreReplacement)
            }
            for (required in split.requiredReplacements) {
                assertThat(split.boot4Replacements).contains(required)
            }
        }

        // Lookup works by Boot 3 FQCN, Boot 3.5 alias, and Boot 4 replacement FQCN
        assertThat(
            Boot3To4PackageMap.findSplitFor(
                "org.springframework.boot.autoconfigure.security.oauth2.client.OAuth2ClientAutoConfiguration",
            )?.boot3Class,
        ).isEqualTo("org.springframework.boot.autoconfigure.security.oauth2.client.servlet.OAuth2ClientAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.findSplitFor(
                "org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration",
            )?.boot3Class,
        ).isEqualTo("org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.findSplitFor(
                "org.springframework.boot.session.data.redis.autoconfigure.SessionDataRedisAutoConfiguration",
            )?.boot3Class,
        ).isEqualTo("org.springframework.boot.autoconfigure.session.SessionAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.findSplitFor(
                "org.springframework.boot.batch.jdbc.autoconfigure.BatchJdbcAutoConfiguration",
            )?.boot3Class,
        ).isEqualTo("org.springframework.boot.autoconfigure.batch.BatchAutoConfiguration")
    }

    @Test
    fun `canonicalizes newly added Boot 3-to-4 relocations verified against Spring Boot 4_2 JARs`() {
        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.autoconfigure.dao.PersistenceExceptionTranslationAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.persistence.autoconfigure.PersistenceExceptionTranslationAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.autoconfigure.web.servlet.HttpEncodingAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.servlet.autoconfigure.HttpEncodingAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.autoconfigure.web.servlet.MultipartAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.servlet.autoconfigure.MultipartAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.autoconfigure.http.client.reactive.ClientHttpConnectorAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.http.client.autoconfigure.reactive.ReactiveHttpClientAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.actuate.autoconfigure.tracing.otlp.OtlpAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpTracingAutoConfiguration")

        assertThat(
            Boot3To4PackageMap.canonicalize(
                "org.springframework.boot.actuate.autoconfigure.logging.otlp.OtlpLoggingAutoConfiguration",
            ),
        ).isEqualTo("org.springframework.boot.opentelemetry.autoconfigure.logging.otlp.OtlpLoggingAutoConfiguration")

        assertThat(Boot3To4PackageMap.relocations.size).isGreaterThanOrEqualTo(75)
    }

    @Test
    fun `clean Boot 3 to Boot 4 migration across split web, security, sql, http, jackson, health, and otel classes produces zero false-positive regressions`() {
        val boot3Baseline = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.autoconfigure.web.embedded.EmbeddedWebServerFactoryCustomizerAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.autoconfigure.security.oauth2.client.OAuth2ClientAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.autoconfigure.http.client.HttpClientAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.autoconfigure.sql.init.SqlInitializationAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.actuate.autoconfigure.health.HealthContributorAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.actuate.autoconfigure.health.HealthEndpointAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.actuate.autoconfigure.opentelemetry.OpenTelemetryAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.actuate.autoconfigure.web.servlet.ServletManagementContextAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )

        val boot4Target = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration" to listOf("matched"),
                // Custom SecurityFilterChain -> only core OAuth2ResourceServerAutoConfiguration matches (zero false positive!)
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.jdbc.autoconfigure.DataSourceInitializationAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.health.autoconfigure.contributor.HealthContributorAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.health.autoconfigure.registry.HealthContributorRegistryAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.webmvc.autoconfigure.actuate.endpoint.web.WebMvcHealthEndpointExtensionAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.servlet.autoconfigure.actuate.web.ServletManagementContextAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.tomcat.autoconfigure.actuate.web.server.TomcatServletManagementContextAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = mapOf(
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration" to listOf(
                    "found custom SecurityFilterChain",
                ),
            ),
            exclusions = emptySet(),
        )

        val report = engine.diff(boot3Baseline, boot4Target)

        assertThat(report.hasRegressions).isFalse()
        assertThat(report.regressions).isEmpty()
        assertThat(report.disappeared).isEmpty()
        assertThat(report.splitWarnings).isEmpty()
    }

    @Test
    fun `detects ReactiveSecurityAutoConfiguration partial split when SecurityAutoConfiguration matches without ReactiveWebSecurityAutoConfiguration`() {
        val baseline = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.autoconfigure.security.reactive.ReactiveSecurityAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )
        val target = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = mapOf(
                "org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration" to listOf(
                    "did not find WebFluxConfigurer",
                ),
            ),
            exclusions = emptySet(),
        )

        val report = engine.diff(baseline, target)

        assertThat(report.hasRegressions).isTrue()
        assertThat(report.disappeared).isEmpty()
        assertThat(report.splitWarnings).hasSize(1)
        assertThat(report.splitWarnings.single().source)
            .isEqualTo("org.springframework.boot.autoconfigure.security.reactive.ReactiveSecurityAutoConfiguration")
        assertThat(report.splitWarnings.single().details.single())
            .contains("ReactiveWebSecurityAutoConfiguration")
    }

    @Test
    fun `emits SPLIT_CLASS_WARNING on stale Boot 3 and partial Boot 4 exclusions across OAuth2, WebServer, SQL Init, Jackson, HTTP Client, Health, and OTel`() {
        val baseline = ConditionsSnapshot(
            positiveMatches = emptyMap(),
            negativeMatches = emptyMap(),
            exclusions = setOf(
                "org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration",
                "org.springframework.boot.autoconfigure.sql.init.SqlInitializationAutoConfiguration",
                "org.springframework.boot.autoconfigure.security.oauth2.client.OAuth2ClientAutoConfiguration",
            ),
        )
        val target = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.jdbc.autoconfigure.DataSourceInitializationAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration" to listOf("matched"),
                "org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.webmvc.autoconfigure.actuate.endpoint.web.WebMvcHealthEndpointExtensionAutoConfiguration" to listOf("matched"),
                "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = setOf(
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration",
                "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
                "org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration",
                "org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration",
                "org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration",
            ),
        )

        val report = engine.diff(baseline, target)

        assertThat(report.hasRegressions).isTrue()
        assertThat(report.splitWarnings.map { it.source }).containsExactlyInAnyOrder(
            "org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration",
            "org.springframework.boot.autoconfigure.sql.init.SqlInitializationAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.oauth2.client.OAuth2ClientAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration",
            "org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration",
            "org.springframework.boot.autoconfigure.http.client.HttpClientAutoConfiguration",
            "org.springframework.boot.actuate.autoconfigure.health.HealthEndpointAutoConfiguration",
            "org.springframework.boot.actuate.autoconfigure.opentelemetry.OpenTelemetryAutoConfiguration",
        )
    }

    @Test
    fun `does not emit false-positive split warning when intentionally excluding Tomcat in favor of Jetty`() {
        val baseline = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )
        val target = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.jetty.autoconfigure.servlet.JettyServletWebServerAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = setOf(
                "org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration",
            ),
        )

        val report = engine.diff(baseline, target)

        assertThat(report.hasRegressions).isFalse()
        assertThat(report.splitWarnings).isEmpty()
        assertThat(report.disappeared).isEmpty()
    }

    @Test
    fun `classifies backed-off Boot 4 split replacement as REGRESSION_POSITIVE_TO_NEGATIVE instead of DISAPPEARED`() {
        val baseline = ConditionsSnapshot(
            positiveMatches = mapOf(
                "org.springframework.boot.autoconfigure.web.reactive.ReactiveWebServerFactoryAutoConfiguration" to listOf("matched"),
            ),
            negativeMatches = emptyMap(),
            exclusions = emptySet(),
        )
        val target = ConditionsSnapshot(
            positiveMatches = emptyMap(),
            negativeMatches = mapOf(
                "org.springframework.boot.reactor.netty.autoconfigure.NettyReactiveWebServerAutoConfiguration" to listOf(
                    "OnMissingBeanCondition: found custom ReactiveWebServerFactory",
                ),
            ),
            exclusions = emptySet(),
        )

        val report = engine.diff(baseline, target)

        assertThat(report.hasRegressions).isTrue()
        assertThat(report.disappeared).isEmpty()
        assertThat(report.regressions).hasSize(1)
        assertThat(report.regressions.single().source)
            .isEqualTo("org.springframework.boot.autoconfigure.web.reactive.ReactiveWebServerFactoryAutoConfiguration")
        assertThat(report.regressions.single().details)
            .anyMatch { it.contains("NettyReactiveWebServerAutoConfiguration") && it.contains("custom ReactiveWebServerFactory") }
    }
}
