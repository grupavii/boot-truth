plugins {
    `java-library`
    alias(libs.plugins.kotlin.spring)
}

dependencies {
    api(project(":boot-truth-core"))
    implementation(libs.spring.boot.starter)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.jdbc)
    testImplementation(libs.jackson.databind)
    testImplementation(libs.h2)
}
