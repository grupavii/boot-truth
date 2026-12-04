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

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.cache)
    testImplementation(libs.spring.boot.starter.jdbc)
    testImplementation(libs.spring.boot.starter.webmvc)
    testImplementation(libs.spring.boot.starter.webflux)
    testImplementation(libs.spring.boot.starter.rsocket)
    testImplementation(libs.spring.boot.starter.security)
    testImplementation(libs.spring.boot.starter.kafka)
    testImplementation(libs.caffeine)
    testImplementation(libs.h2)
}
