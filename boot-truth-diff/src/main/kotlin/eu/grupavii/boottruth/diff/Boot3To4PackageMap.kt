package eu.grupavii.boottruth.diff

/**
 * Comprehensive registry of Spring Boot 3.x -> 4.0 modularized auto-configuration
 * package relocations and split classes.
 *
 * Used by [ConditionsDiffEngine] to distinguish benign Spring Boot 4 package moves
 * from genuinely missing modular starter JARs, while surfacing critical Boot 4 splits
 * (such as SecurityAutoConfiguration -> ServletWebSecurityAutoConfiguration).
 */
public object Boot3To4PackageMap {

    public data class PackageRelocation(
        public val boot3Prefix: String,
        public val boot4Prefix: String,
        public val boot4StarterHint: String,
    )

    public data class ClassSplitWarning @JvmOverloads constructor(
        public val boot3Class: String,
        public val boot4Replacements: List<String>,
        public val note: String,
        public val requiredReplacements: List<String> = emptyList(),
        public val coreReplacement: String? = boot4Replacements.firstOrNull(),
        public val boot3Aliases: List<String> = emptyList(),
    )

    /**
     * Ordered most-specific prefix first so sub-packages (e.g. `data.redis`, `web.servlet`)
     * match before broader prefixes (`web.`, `data.`).
     */
    @JvmStatic
    public val relocations: List<PackageRelocation> = listOf(
        // Data & Persistence
        PackageRelocation("org.springframework.boot.autoconfigure.jdbc.", "org.springframework.boot.jdbc.autoconfigure.", "spring-boot-starter-jdbc"),
        PackageRelocation("org.springframework.boot.autoconfigure.r2dbc.", "org.springframework.boot.r2dbc.autoconfigure.", "spring-boot-starter-data-r2dbc"),
        PackageRelocation("org.springframework.boot.autoconfigure.orm.jpa.JpaBaseConfiguration", "org.springframework.boot.jpa.autoconfigure.JpaBaseConfiguration", "spring-boot-starter-data-jpa"),
        PackageRelocation("org.springframework.boot.autoconfigure.orm.jpa.", "org.springframework.boot.hibernate.autoconfigure.", "spring-boot-starter-data-jpa"),
        PackageRelocation("org.springframework.boot.autoconfigure.dao.", "org.springframework.boot.persistence.autoconfigure.", "spring-boot-starter-data-jpa / spring-boot-persistence"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.jpa.JpaRepositoriesAutoConfiguration", "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration", "spring-boot-starter-data-jpa"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.jpa.", "org.springframework.boot.data.jpa.autoconfigure.", "spring-boot-starter-data-jpa"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.jdbc.", "org.springframework.boot.data.jdbc.autoconfigure.", "spring-boot-starter-data-jdbc"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.r2dbc.", "org.springframework.boot.data.r2dbc.autoconfigure.", "spring-boot-starter-data-r2dbc"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration", "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration", "spring-boot-starter-data-redis"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.redis.RedisReactiveAutoConfiguration", "org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration", "spring-boot-starter-data-redis"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration", "org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration", "spring-boot-starter-data-redis"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.redis.", "org.springframework.boot.data.redis.autoconfigure.", "spring-boot-starter-data-redis"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.mongo.MongoDataAutoConfiguration", "org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration", "spring-boot-starter-data-mongodb"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.mongo.MongoReactiveDataAutoConfiguration", "org.springframework.boot.data.mongodb.autoconfigure.DataMongoReactiveAutoConfiguration", "spring-boot-starter-data-mongodb"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.mongo.MongoRepositoriesAutoConfiguration", "org.springframework.boot.data.mongodb.autoconfigure.DataMongoRepositoriesAutoConfiguration", "spring-boot-starter-data-mongodb"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.mongo.MongoReactiveRepositoriesAutoConfiguration", "org.springframework.boot.data.mongodb.autoconfigure.DataMongoReactiveRepositoriesAutoConfiguration", "spring-boot-starter-data-mongodb"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.mongo.", "org.springframework.boot.data.mongodb.autoconfigure.", "spring-boot-starter-data-mongodb"),
        PackageRelocation("org.springframework.boot.autoconfigure.mongo.", "org.springframework.boot.mongodb.autoconfigure.", "spring-boot-starter-mongodb"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.elasticsearch.", "org.springframework.boot.data.elasticsearch.autoconfigure.", "spring-boot-starter-data-elasticsearch"),
        PackageRelocation("org.springframework.boot.autoconfigure.elasticsearch.", "org.springframework.boot.elasticsearch.autoconfigure.", "spring-boot-starter-data-elasticsearch"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.cassandra.", "org.springframework.boot.data.cassandra.autoconfigure.", "spring-boot-starter-data-cassandra"),
        PackageRelocation("org.springframework.boot.autoconfigure.cassandra.", "org.springframework.boot.cassandra.autoconfigure.", "spring-boot-starter-data-cassandra"),
        PackageRelocation("org.springframework.boot.autoconfigure.data.neo4j.", "org.springframework.boot.data.neo4j.autoconfigure.", "spring-boot-starter-data-neo4j"),
        PackageRelocation("org.springframework.boot.autoconfigure.jooq.", "org.springframework.boot.jooq.autoconfigure.", "spring-boot-starter-jooq"),
        PackageRelocation("org.springframework.boot.autoconfigure.flyway.", "org.springframework.boot.flyway.autoconfigure.", "spring-boot-starter-flyway"),
        PackageRelocation("org.springframework.boot.autoconfigure.liquibase.", "org.springframework.boot.liquibase.autoconfigure.", "spring-boot-starter-liquibase"),
        PackageRelocation("org.springframework.boot.autoconfigure.sql.", "org.springframework.boot.sql.autoconfigure.", "spring-boot-starter-jdbc"),
        PackageRelocation("org.springframework.boot.autoconfigure.transaction.", "org.springframework.boot.transaction.autoconfigure.", "spring-boot-starter-jdbc"),
        PackageRelocation("org.springframework.boot.autoconfigure.batch.", "org.springframework.boot.batch.autoconfigure.", "spring-boot-starter-batch"),

        // Caching
        PackageRelocation("org.springframework.boot.autoconfigure.cache.", "org.springframework.boot.cache.autoconfigure.", "spring-boot-starter-cache"),

        // Messaging & Streaming
        PackageRelocation("org.springframework.boot.autoconfigure.kafka.", "org.springframework.boot.kafka.autoconfigure.", "spring-boot-starter-kafka"),
        PackageRelocation("org.springframework.boot.autoconfigure.amqp.", "org.springframework.boot.rabbitmq.autoconfigure.", "spring-boot-starter-rabbitmq (Boot 4.2+) / spring-boot-starter-amqp (Boot 4.0–4.1)"),
        PackageRelocation("org.springframework.boot.amqp.autoconfigure.Rabbit", "org.springframework.boot.rabbitmq.autoconfigure.Rabbit", "spring-boot-starter-rabbitmq"),
        PackageRelocation("org.springframework.boot.autoconfigure.jms.", "org.springframework.boot.jms.autoconfigure.", "spring-boot-starter-jms"),
        PackageRelocation("org.springframework.boot.autoconfigure.pulsar.", "org.springframework.boot.pulsar.autoconfigure.", "spring-boot-starter-pulsar"),
        PackageRelocation("org.springframework.boot.autoconfigure.rsocket.", "org.springframework.boot.rsocket.autoconfigure.", "spring-boot-starter-rsocket"),
        PackageRelocation("org.springframework.boot.autoconfigure.integration.", "org.springframework.boot.integration.autoconfigure.", "spring-boot-starter-integration"),

        // Security & OAuth2
        PackageRelocation("org.springframework.boot.autoconfigure.security.oauth2.client.servlet.OAuth2ClientAutoConfiguration", "org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration", "spring-boot-starter-security-oauth2-client"),
        PackageRelocation("org.springframework.boot.autoconfigure.security.oauth2.client.", "org.springframework.boot.security.oauth2.client.autoconfigure.", "spring-boot-starter-security-oauth2-client"),
        PackageRelocation("org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.", "org.springframework.boot.security.oauth2.server.resource.autoconfigure.", "spring-boot-starter-security-oauth2-resource-server"),
        PackageRelocation("org.springframework.boot.autoconfigure.security.oauth2.resource.", "org.springframework.boot.security.oauth2.server.resource.autoconfigure.", "spring-boot-starter-security-oauth2-resource-server"),
        PackageRelocation("org.springframework.boot.autoconfigure.security.oauth2.server.", "org.springframework.boot.security.oauth2.authorization.server.autoconfigure.", "spring-boot-starter-security-oauth2-authorization-server"),
        PackageRelocation("org.springframework.boot.autoconfigure.security.saml2.", "org.springframework.boot.security.saml2.autoconfigure.", "spring-boot-starter-security-saml2"),
        PackageRelocation("org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration", "org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration", "spring-boot-starter-security"),
        PackageRelocation("org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration", "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration", "spring-boot-starter-security"),
        PackageRelocation("org.springframework.boot.autoconfigure.security.reactive.ReactiveUserDetailsServiceAutoConfiguration", "org.springframework.boot.security.autoconfigure.ReactiveUserDetailsServiceAutoConfiguration", "spring-boot-starter-security"),
        PackageRelocation("org.springframework.boot.autoconfigure.security.", "org.springframework.boot.security.autoconfigure.", "spring-boot-starter-security"),

        // Web, Clients & Servers
        PackageRelocation("org.springframework.boot.autoconfigure.web.servlet.HttpEncodingAutoConfiguration", "org.springframework.boot.servlet.autoconfigure.HttpEncodingAutoConfiguration", "spring-boot-starter-webmvc"),
        PackageRelocation("org.springframework.boot.autoconfigure.web.servlet.MultipartAutoConfiguration", "org.springframework.boot.servlet.autoconfigure.MultipartAutoConfiguration", "spring-boot-starter-webmvc"),
        PackageRelocation("org.springframework.boot.autoconfigure.web.servlet.", "org.springframework.boot.webmvc.autoconfigure.", "spring-boot-starter-webmvc"),
        PackageRelocation("org.springframework.boot.autoconfigure.web.reactive.function.client.ClientHttpConnectorAutoConfiguration", "org.springframework.boot.http.client.autoconfigure.reactive.ReactiveHttpClientAutoConfiguration", "spring-boot-starter-webclient"),
        PackageRelocation("org.springframework.boot.autoconfigure.web.reactive.function.client.", "org.springframework.boot.webclient.autoconfigure.", "spring-boot-starter-webclient"),
        PackageRelocation("org.springframework.boot.autoconfigure.web.reactive.", "org.springframework.boot.webflux.autoconfigure.", "spring-boot-starter-webflux"),
        PackageRelocation("org.springframework.boot.autoconfigure.web.client.", "org.springframework.boot.restclient.autoconfigure.", "spring-boot-starter-restclient"),
        PackageRelocation("org.springframework.boot.autoconfigure.web.embedded.", "org.springframework.boot.web.server.autoconfigure.", "spring-boot-starter-webmvc / webflux"),
        PackageRelocation("org.springframework.boot.autoconfigure.netty.", "org.springframework.boot.netty.autoconfigure.", "spring-boot-starter-reactor-netty"),
        PackageRelocation("org.springframework.boot.autoconfigure.reactor.", "org.springframework.boot.reactor.autoconfigure.", "spring-boot-starter-webflux"),
        PackageRelocation("org.springframework.boot.autoconfigure.websocket.servlet.", "org.springframework.boot.websocket.autoconfigure.servlet.", "spring-boot-starter-websocket"),
        PackageRelocation("org.springframework.boot.autoconfigure.websocket.reactive.", "org.springframework.boot.websocket.autoconfigure.reactive.", "spring-boot-starter-webflux"),
        PackageRelocation("org.springframework.boot.autoconfigure.graphql.", "org.springframework.boot.graphql.autoconfigure.", "spring-boot-starter-graphql"),
        PackageRelocation("org.springframework.boot.autoconfigure.jersey.", "org.springframework.boot.jersey.autoconfigure.", "spring-boot-starter-jersey"),
        PackageRelocation("org.springframework.boot.autoconfigure.webservices.", "org.springframework.boot.webservices.autoconfigure.", "spring-boot-starter-webservices"),
        PackageRelocation("org.springframework.boot.autoconfigure.session.JdbcSessionConfiguration", "org.springframework.boot.session.jdbc.autoconfigure.JdbcSessionAutoConfiguration", "spring-boot-starter-session-jdbc"),
        PackageRelocation("org.springframework.boot.autoconfigure.session.RedisSessionConfiguration", "org.springframework.boot.session.data.redis.autoconfigure.SessionDataRedisAutoConfiguration", "spring-boot-starter-session-data-redis"),
        PackageRelocation("org.springframework.boot.autoconfigure.session.ReactiveRedisSessionConfiguration", "org.springframework.boot.session.data.redis.autoconfigure.SessionDataRedisAutoConfiguration", "spring-boot-starter-session-data-redis"),
        PackageRelocation("org.springframework.boot.autoconfigure.session.", "org.springframework.boot.session.autoconfigure.", "spring-boot-starter-session-data-redis / spring-boot-starter-session-jdbc"),

        // Serialization, Templates & Utilities
        PackageRelocation("org.springframework.boot.autoconfigure.jackson.", "org.springframework.boot.jackson.autoconfigure.", "spring-boot-starter-json"),
        PackageRelocation("org.springframework.boot.autoconfigure.gson.", "org.springframework.boot.gson.autoconfigure.", "spring-boot-starter-gson"),
        PackageRelocation("org.springframework.boot.autoconfigure.jsonb.", "org.springframework.boot.jsonb.autoconfigure.", "spring-boot-starter-jsonb"),
        PackageRelocation("org.springframework.boot.autoconfigure.validation.", "org.springframework.boot.validation.autoconfigure.", "spring-boot-starter-validation"),
        PackageRelocation("org.springframework.boot.autoconfigure.mail.", "org.springframework.boot.mail.autoconfigure.", "spring-boot-starter-mail"),
        PackageRelocation("org.springframework.boot.autoconfigure.quartz.", "org.springframework.boot.quartz.autoconfigure.", "spring-boot-starter-quartz"),
        PackageRelocation("org.springframework.boot.autoconfigure.thymeleaf.", "org.springframework.boot.thymeleaf.autoconfigure.", "spring-boot-starter-thymeleaf"),
        PackageRelocation("org.springframework.boot.autoconfigure.freemarker.", "org.springframework.boot.freemarker.autoconfigure.", "spring-boot-starter-freemarker"),
        PackageRelocation("org.springframework.boot.autoconfigure.mustache.", "org.springframework.boot.mustache.autoconfigure.", "spring-boot-starter-mustache"),
        PackageRelocation("org.springframework.boot.autoconfigure.http.client.reactive.ClientHttpConnectorAutoConfiguration", "org.springframework.boot.http.client.autoconfigure.reactive.ReactiveHttpClientAutoConfiguration", "spring-boot-starter-webclient"),
        PackageRelocation("org.springframework.boot.autoconfigure.http.client.", "org.springframework.boot.http.client.autoconfigure.", "spring-boot-starter-restclient"),
        PackageRelocation("org.springframework.boot.autoconfigure.http.codec.", "org.springframework.boot.http.codec.autoconfigure.", "spring-boot-starter-webflux"),
        PackageRelocation("org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration", "org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration", "spring-boot-starter-webmvc"),
        PackageRelocation("org.springframework.boot.autoconfigure.http.converter.", "org.springframework.boot.http.converter.autoconfigure.", "spring-boot-starter-webmvc"),

        // Observability & Actuator
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.metrics.", "org.springframework.boot.micrometer.metrics.autoconfigure.", "spring-boot-starter-actuator"),
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.tracing.OpenTelemetryTracingAutoConfiguration", "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration", "spring-boot-starter-opentelemetry"),
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.tracing.otlp.OtlpAutoConfiguration", "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpTracingAutoConfiguration", "spring-boot-starter-opentelemetry"),
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.tracing.otlp.OtlpTracingAutoConfiguration", "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpTracingAutoConfiguration", "spring-boot-starter-opentelemetry"),
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.tracing.", "org.springframework.boot.micrometer.tracing.autoconfigure.", "spring-boot-starter-micrometer-tracing"),
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.logging.otlp.OtlpLoggingAutoConfiguration", "org.springframework.boot.opentelemetry.autoconfigure.logging.otlp.OtlpLoggingAutoConfiguration", "spring-boot-starter-opentelemetry"),
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.observation.", "org.springframework.boot.micrometer.observation.autoconfigure.", "spring-boot-starter-actuator"),
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.opentelemetry.", "org.springframework.boot.opentelemetry.autoconfigure.", "spring-boot-starter-opentelemetry"),
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.health.HealthEndpointAutoConfiguration", "org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration", "spring-boot-starter-actuator"),
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.health.HealthContributorAutoConfiguration", "org.springframework.boot.health.autoconfigure.contributor.HealthContributorAutoConfiguration", "spring-boot-starter-actuator"),
        PackageRelocation("org.springframework.boot.actuate.autoconfigure.health.", "org.springframework.boot.health.autoconfigure.", "spring-boot-starter-actuator"),
    )

    @JvmStatic
    public val classSplitWarnings: List<ClassSplitWarning> = listOf(
        // Security & OAuth2
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration",
                "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
                "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration",
            ),
            note = "Spring Boot 4 split SecurityAutoConfiguration: excluding only SecurityAutoConfiguration no longer disables ServletWebSecurityAutoConfiguration or UserDetailsServiceAutoConfiguration.",
            requiredReplacements = listOf(
                "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
            ),
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.security.reactive.ReactiveSecurityAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration",
                "org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration",
                "org.springframework.boot.security.autoconfigure.ReactiveUserDetailsServiceAutoConfiguration",
            ),
            note = "Spring Boot 4 split ReactiveSecurityAutoConfiguration into SecurityAutoConfiguration, ReactiveWebSecurityAutoConfiguration, and ReactiveUserDetailsServiceAutoConfiguration: excluding only one leaves WebFlux security auto-configuration active.",
            requiredReplacements = listOf(
                "org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration",
            ),
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration",
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration",
            ),
            note = "Spring Boot 4 split Servlet OAuth2 Resource Server into core OAuth2ResourceServerAutoConfiguration and OAuth2ResourceServerWebSecurityAutoConfiguration: excluding only OAuth2ResourceServerAutoConfiguration may leave default servlet resource-server security wiring active.",
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.security.oauth2.resource.reactive.ReactiveOAuth2ResourceServerAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.reactive.ReactiveOAuth2ResourceServerAutoConfiguration",
                "org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.reactive.ReactiveOAuth2ResourceServerWebSecurityAutoConfiguration",
            ),
            note = "Spring Boot 4 split Reactive OAuth2 Resource Server into ReactiveOAuth2ResourceServerAutoConfiguration and ReactiveOAuth2ResourceServerWebSecurityAutoConfiguration: excluding only the core class may leave reactive resource-server security wiring active.",
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.security.oauth2.client.servlet.OAuth2ClientAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration",
                "org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration",
            ),
            note = "Spring Boot 4 split Servlet OAuth2 Client into OAuth2ClientAutoConfiguration and OAuth2ClientWebSecurityAutoConfiguration: excluding only OAuth2ClientAutoConfiguration does not exclude OAuth2ClientWebSecurityAutoConfiguration.",
            boot3Aliases = listOf(
                "org.springframework.boot.autoconfigure.security.oauth2.client.OAuth2ClientAutoConfiguration",
            ),
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.security.oauth2.client.reactive.ReactiveOAuth2ClientAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.security.oauth2.client.autoconfigure.reactive.ReactiveOAuth2ClientAutoConfiguration",
                "org.springframework.boot.security.oauth2.client.autoconfigure.reactive.ReactiveOAuth2ClientWebSecurityAutoConfiguration",
            ),
            note = "Spring Boot 4 split Reactive OAuth2 Client into ReactiveOAuth2ClientAutoConfiguration and ReactiveOAuth2ClientWebSecurityAutoConfiguration: excluding only ReactiveOAuth2ClientAutoConfiguration does not exclude ReactiveOAuth2ClientWebSecurityAutoConfiguration.",
        ),

        // Embedded Web Servers & HTTP Clients
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration",
                "org.springframework.boot.jetty.autoconfigure.servlet.JettyServletWebServerAutoConfiguration",
            ),
            note = "Spring Boot 4 replaced monolithic ServletWebServerFactoryAutoConfiguration with container-specific auto-configurations (TomcatServletWebServerAutoConfiguration / JettyServletWebServerAutoConfiguration; Undertow was removed in Boot 4.0).",
            coreReplacement = null,
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.web.reactive.ReactiveWebServerFactoryAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.reactor.netty.autoconfigure.NettyReactiveWebServerAutoConfiguration",
                "org.springframework.boot.tomcat.autoconfigure.reactive.TomcatReactiveWebServerAutoConfiguration",
                "org.springframework.boot.jetty.autoconfigure.reactive.JettyReactiveWebServerAutoConfiguration",
            ),
            note = "Spring Boot 4 replaced monolithic ReactiveWebServerFactoryAutoConfiguration with container-specific auto-configurations (NettyReactiveWebServerAutoConfiguration / TomcatReactiveWebServerAutoConfiguration / JettyReactiveWebServerAutoConfiguration).",
            coreReplacement = null,
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.web.embedded.EmbeddedWebServerFactoryCustomizerAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration",
                "org.springframework.boot.tomcat.autoconfigure.reactive.TomcatReactiveWebServerAutoConfiguration",
                "org.springframework.boot.jetty.autoconfigure.servlet.JettyServletWebServerAutoConfiguration",
                "org.springframework.boot.jetty.autoconfigure.reactive.JettyReactiveWebServerAutoConfiguration",
                "org.springframework.boot.reactor.netty.autoconfigure.NettyReactiveWebServerAutoConfiguration",
            ),
            note = "Spring Boot 4 folded EmbeddedWebServerFactoryCustomizerAutoConfiguration into each container's dedicated web server auto-configuration (Tomcat / Jetty / Reactor Netty).",
            coreReplacement = null,
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.http.client.HttpClientAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration",
                "org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration",
                "org.springframework.boot.http.client.autoconfigure.reactive.ReactiveHttpClientAutoConfiguration",
            ),
            note = "Spring Boot 4 split HTTP client auto-configuration into shared HttpClientAutoConfiguration plus stack-specific ImperativeHttpClientAutoConfiguration and ReactiveHttpClientAutoConfiguration.",
        ),

        // Serialization & Data Initialization
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
                "org.springframework.boot.jackson2.autoconfigure.Jackson2AutoConfiguration",
            ),
            note = "Spring Boot 4 switched JacksonAutoConfiguration to Jackson 3 (spring.jackson.*) and split deprecated Jackson 2 support into Jackson2AutoConfiguration (spring.jackson2.*): excluding only JacksonAutoConfiguration leaves Jackson2AutoConfiguration active.",
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.sql.init.SqlInitializationAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.jdbc.autoconfigure.DataSourceInitializationAutoConfiguration",
                "org.springframework.boot.r2dbc.autoconfigure.R2dbcInitializationAutoConfiguration",
            ),
            note = "Spring Boot 4 split SqlInitializationAutoConfiguration into DataSourceInitializationAutoConfiguration (JDBC) and R2dbcInitializationAutoConfiguration (R2DBC): stale exclusions of SqlInitializationAutoConfiguration no longer disable schema/data script initialization.",
            coreReplacement = null,
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.session.SessionAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.session.autoconfigure.SessionAutoConfiguration",
                "org.springframework.boot.session.data.redis.autoconfigure.SessionDataRedisAutoConfiguration",
                "org.springframework.boot.session.jdbc.autoconfigure.JdbcSessionAutoConfiguration",
                "org.springframework.boot.session.hazelcast.autoconfigure.HazelcastSessionAutoConfiguration",
                "org.springframework.boot.session.data.mongodb.autoconfigure.SessionDataMongoAutoConfiguration",
            ),
            note = "Spring Boot 4 split monolithic SessionAutoConfiguration into core SessionAutoConfiguration plus store-specific modular auto-configurations (SessionDataRedisAutoConfiguration, JdbcSessionAutoConfiguration, etc.): excluding only SessionAutoConfiguration leaves store auto-configurations active, and omitting the store starter silently drops distributed sessions.",
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.autoconfigure.batch.BatchAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.batch.autoconfigure.BatchAutoConfiguration",
                "org.springframework.boot.batch.jdbc.autoconfigure.BatchJdbcAutoConfiguration",
                "org.springframework.boot.batch.autoconfigure.BatchJobLauncherAutoConfiguration",
            ),
            note = "Spring Boot 4 split BatchAutoConfiguration into BatchAutoConfiguration (ResourcelessJobRepository), BatchJdbcAutoConfiguration (spring-boot-starter-batch-jdbc), and BatchJobLauncherAutoConfiguration: omitting spring-boot-starter-batch-jdbc silently reverts JDBC jobs to in-memory ResourcelessJobRepository.",
        ),

        // Actuator Health, Management Context & OpenTelemetry
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.actuate.autoconfigure.health.HealthContributorAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.health.autoconfigure.contributor.HealthContributorAutoConfiguration",
                "org.springframework.boot.health.autoconfigure.registry.HealthContributorRegistryAutoConfiguration",
            ),
            note = "Spring Boot 4 split HealthContributorAutoConfiguration into HealthContributorAutoConfiguration and HealthContributorRegistryAutoConfiguration under org.springframework.boot.health.autoconfigure.*.",
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.actuate.autoconfigure.health.HealthEndpointAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration",
                "org.springframework.boot.webmvc.autoconfigure.actuate.endpoint.web.WebMvcHealthEndpointExtensionAutoConfiguration",
                "org.springframework.boot.webflux.autoconfigure.actuate.endpoint.web.WebFluxHealthEndpointExtensionAutoConfiguration",
            ),
            note = "Spring Boot 4 split HealthEndpointAutoConfiguration into core HealthEndpointAutoConfiguration plus WebMvcHealthEndpointExtensionAutoConfiguration / WebFluxHealthEndpointExtensionAutoConfiguration.",
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.actuate.autoconfigure.opentelemetry.OpenTelemetryAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration",
                "org.springframework.boot.opentelemetry.autoconfigure.logging.OpenTelemetryLoggingAutoConfiguration",
                "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration",
            ),
            note = "Spring Boot 4 split OpenTelemetryAutoConfiguration into OpenTelemetrySdkAutoConfiguration, OpenTelemetryLoggingAutoConfiguration, and OpenTelemetryTracingAutoConfiguration across spring-boot-starter-opentelemetry and micrometer tracing modules.",
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.actuate.autoconfigure.web.servlet.ServletManagementContextAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.servlet.autoconfigure.actuate.web.ServletManagementContextAutoConfiguration",
                "org.springframework.boot.tomcat.autoconfigure.actuate.web.server.TomcatServletManagementContextAutoConfiguration",
                "org.springframework.boot.jetty.autoconfigure.actuate.web.server.JettyServletManagementContextAutoConfiguration",
            ),
            note = "Spring Boot 4 split ServletManagementContextAutoConfiguration into core ServletManagementContextAutoConfiguration plus container-specific TomcatServletManagementContextAutoConfiguration / JettyServletManagementContextAutoConfiguration.",
        ),
        ClassSplitWarning(
            boot3Class = "org.springframework.boot.actuate.autoconfigure.web.reactive.ReactiveManagementContextAutoConfiguration",
            boot4Replacements = listOf(
                "org.springframework.boot.reactor.netty.autoconfigure.actuate.web.server.NettyReactiveManagementContextAutoConfiguration",
                "org.springframework.boot.tomcat.autoconfigure.actuate.web.server.TomcatReactiveManagementContextAutoConfiguration",
                "org.springframework.boot.jetty.autoconfigure.actuate.web.server.JettyReactiveManagementContextAutoConfiguration",
            ),
            note = "Spring Boot 4 replaced ReactiveManagementContextAutoConfiguration with container-specific NettyReactiveManagementContextAutoConfiguration, TomcatReactiveManagementContextAutoConfiguration, and JettyReactiveManagementContextAutoConfiguration.",
            coreReplacement = null,
        ),
    )

    @JvmStatic
    public fun canonicalize(source: String): String {
        for (relocation in relocations) {
            if (source.startsWith(relocation.boot3Prefix)) {
                return relocation.boot4Prefix + source.removePrefix(relocation.boot3Prefix)
            }
        }
        return source
    }

    @JvmStatic
    public fun starterHintFor(source: String): String? {
        for (relocation in relocations) {
            if (source.startsWith(relocation.boot3Prefix) || source.startsWith(relocation.boot4Prefix)) {
                return relocation.boot4StarterHint
            }
        }
        return null
    }

    @JvmStatic
    public fun findSplitFor(source: String): ClassSplitWarning? =
        classSplitWarnings.firstOrNull { split ->
            source == split.boot3Class ||
                source in split.boot3Aliases ||
                source in split.boot4Replacements
        }
}
