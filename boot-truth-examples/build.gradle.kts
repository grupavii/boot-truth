plugins {
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation(project(":boot-truth-starter"))
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.jdbc)
    implementation(libs.spring.boot.starter.cache)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.caffeine)
    runtimeOnly(libs.h2)

    testImplementation(project(":boot-truth-junit"))
    testImplementation(libs.spring.boot.starter.test)
}
