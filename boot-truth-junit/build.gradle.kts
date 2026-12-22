plugins {
    `java-library`
}

dependencies {
    api(project(":boot-truth-core"))
    api(libs.assertj.core)
    compileOnly(libs.spring.boot.starter.cache)
    compileOnly(libs.hikaricp)
    compileOnly(libs.spring.boot.starter.kafka)
    compileOnly(libs.spring.boot.starter.security)
    compileOnly(libs.spring.boot.starter.rsocket)

    testImplementation(project(":boot-truth-diff"))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.cache)
    testImplementation(libs.spring.boot.starter.jdbc)
    testImplementation(libs.spring.boot.starter.flyway)
    testImplementation(libs.spring.boot.starter.liquibase)
    testImplementation(libs.spring.boot.starter.webmvc)
    testImplementation(libs.spring.boot.starter.webflux)
    testImplementation(libs.spring.boot.starter.rsocket)
    testImplementation(libs.spring.boot.starter.security)
    testImplementation(libs.spring.boot.starter.security.oauth2.resource.server)
    testImplementation(libs.spring.boot.starter.security.oauth2.client)
    testImplementation(libs.spring.boot.starter.kafka)
    testImplementation(libs.spring.boot.starter.rabbitmq)
    testImplementation(libs.spring.boot.starter.r2dbc)
    testImplementation(libs.spring.boot.starter.actuator)
    testImplementation(libs.spring.boot.starter.opentelemetry)
    testImplementation(libs.spring.boot.jackson2)
    testImplementation(libs.jackson2.databind)
    testImplementation(libs.micrometer.registry.prometheus)
    testImplementation(libs.micrometer.registry.otlp)
    testImplementation(libs.r2dbc.h2)
    testImplementation(libs.r2dbc.pool)
    testImplementation(libs.caffeine)
    testImplementation(libs.h2)
}
