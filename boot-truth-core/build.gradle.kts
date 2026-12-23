plugins {
    `java-library`
}

dependencies {
    api(libs.spring.boot.autoconfigure)
    compileOnly(libs.assertj.core)
    compileOnly(libs.hikaricp)
    compileOnly(libs.spring.boot.starter.cache)
    compileOnly(libs.spring.boot.starter.kafka)
    compileOnly(libs.spring.boot.starter.rabbitmq)
    compileOnly(libs.spring.boot.starter.actuator)
    compileOnly(libs.r2dbc.pool)
    compileOnly(libs.jackson.databind)
    compileOnly(libs.spring.boot.starter.webmvc)
    compileOnly(libs.spring.boot.starter.security.oauth2.resource.server)
    compileOnly(libs.spring.boot.starter.security.oauth2.client)
    compileOnly(libs.spring.boot.starter.opentelemetry)
    compileOnly(libs.opentelemetry.exporter.otlp)
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.hikaricp)
    testImplementation(libs.spring.boot.starter.cache)
    testImplementation(libs.spring.boot.starter.kafka)
    testImplementation(libs.spring.boot.starter.rabbitmq)
    testImplementation(libs.spring.boot.starter.rsocket)
    testImplementation(libs.jackson.databind)
    testImplementation(libs.spring.boot.starter.webmvc)
    testImplementation(libs.spring.boot.starter.security.oauth2.resource.server)
    testImplementation(libs.spring.boot.starter.security.oauth2.client)
    testImplementation(libs.spring.boot.starter.opentelemetry)
    testImplementation(libs.opentelemetry.exporter.otlp)
}
