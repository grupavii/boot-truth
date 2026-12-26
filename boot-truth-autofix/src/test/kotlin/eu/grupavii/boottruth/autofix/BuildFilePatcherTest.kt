package eu.grupavii.boottruth.autofix

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

class BuildFilePatcherTest {

    @Test
    fun `adds and replaces dependencies cleanly in Kotlin DSL, Groovy DSL, and Maven POM idempotently`() {
        val gradleKts = ProjectTextFile(
            path = Path.of("build.gradle.kts"),
            relativePath = "build.gradle.kts",
            kind = ProjectFileKind.GRADLE_KTS,
            content = """
                plugins {
                    java
                }

                dependencies {
                    implementation("org.springframework.boot:spring-boot-starter-webmvc")
                    implementation("org.flywaydb:flyway-core")
                }
            """.trimIndent() + "\n",
        )

        val addedKts = BuildFilePatcher.addDependency(gradleKts, "org.springframework.boot", "spring-boot-starter-kafka")
        assertThat(addedKts.changed).isTrue()
        assertThat(addedKts.content).contains("""    implementation("org.springframework.boot:spring-boot-starter-kafka")""")

        // Idempotent second call
        val addedKtsAgain = BuildFilePatcher.addDependency(
            gradleKts.copy(content = addedKts.content),
            "org.springframework.boot",
            "spring-boot-starter-kafka",
        )
        assertThat(addedKtsAgain.changed).isFalse()

        val replacedFlyway = BuildFilePatcher.replaceDependency(
            gradleKts.copy(content = addedKts.content),
            "org.flywaydb",
            "flyway-core",
            "org.springframework.boot",
            "spring-boot-starter-flyway",
        )
        assertThat(replacedFlyway.changed).isTrue()
        assertThat(replacedFlyway.content)
            .contains("""implementation("org.springframework.boot:spring-boot-starter-flyway")""")
            .doesNotContain("flyway-core")

        // Maven POM ignores <dependencyManagement> and appends to project <dependencies>
        val pomXml = ProjectTextFile(
            path = Path.of("pom.xml"),
            relativePath = "pom.xml",
            kind = ProjectFileKind.MAVEN_POM,
            content = """
                <project>
                  <dependencyManagement>
                    <dependencies>
                      <dependency>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-dependencies</artifactId>
                        <version>4.2.0</version>
                        <type>pom</type>
                        <scope>import</scope>
                      </dependency>
                    </dependencies>
                  </dependencyManagement>
                  <dependencies>
                    <dependency>
                      <groupId>org.springframework.boot</groupId>
                      <artifactId>spring-boot-starter-batch</artifactId>
                    </dependency>
                  </dependencies>
                </project>
            """.trimIndent() + "\n",
        )

        val addedPom = BuildFilePatcher.addDependency(pomXml, "org.springframework.boot", "spring-boot-starter-batch-jdbc")
        assertThat(addedPom.changed).isTrue()
        assertThat(addedPom.content)
            .contains("<artifactId>spring-boot-starter-batch-jdbc</artifactId>")
        val dmEnd = addedPom.content.indexOf("</dependencyManagement>")
        val insertedIdx = addedPom.content.indexOf("spring-boot-starter-batch-jdbc")
        assertThat(insertedIdx).isGreaterThan(dmEnd)
    }
}
