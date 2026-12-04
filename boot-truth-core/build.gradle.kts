plugins {
    `java-library`
}

dependencies {
    api(libs.spring.boot.autoconfigure)
    compileOnly(libs.assertj.core)
    testImplementation(libs.spring.boot.starter.test)
}
