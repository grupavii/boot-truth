plugins {
    `java-library`
}

dependencies {
    api(project(":boot-truth-core"))
    api(libs.assertj.core)
    compileOnly(libs.spring.boot.starter.cache)
    compileOnly(libs.hikaricp)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.cache)
    testImplementation(libs.spring.boot.starter.jdbc)
    testImplementation(libs.caffeine)
    testImplementation(libs.h2)
}
