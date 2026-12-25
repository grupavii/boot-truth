plugins {
    `java-library`
    alias(libs.plugins.kotlin.spring)
}

dependencies {
    api(project(":boot-truth-core"))
    implementation(libs.spring.boot.starter)
    compileOnly("org.springframework.boot:spring-boot-actuator")
    compileOnly("org.springframework.boot:spring-boot-actuator-autoconfigure")

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.jdbc)
    testImplementation(libs.spring.boot.starter.actuator)
    testImplementation(libs.spring.boot.starter.webmvc)
    testImplementation(libs.jackson.databind)
    testImplementation(libs.h2)
}
