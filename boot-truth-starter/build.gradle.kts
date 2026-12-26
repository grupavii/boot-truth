plugins {
    `java-library`
}

dependencies {
    api(project(":boot-truth-core"))
    implementation(libs.spring.boot.starter)
    compileOnly(libs.spring.boot.actuator)
    compileOnly(libs.spring.boot.actuator.autoconfigure)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.jdbc)
    testImplementation(libs.spring.boot.starter.actuator)
    testImplementation(libs.spring.boot.starter.webmvc)
    testImplementation(libs.jackson.databind)
    testImplementation(libs.h2)
}
