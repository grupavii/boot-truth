package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.JavaMailSenderImpl

/**
 * Executable Spring Boot 4.2 proof tests (zero Docker / zero SMTP server) for JavaMail silent traps:
 * - Missing `spring-boot-starter-mail` (`MailSenderAutoConfiguration`)
 * - Configuring `spring.mail.{port,username,ssl,properties.*}` without `spring.mail.host` or `jndi-name`
 * - Bare custom `@Bean JavaMailSender` silently dropping YAML host, port, credentials, TLS, and SMTP properties
 * - Healthy `MailSenderAutoConfiguration` with host, port, auth, STARTTLS, and `spring.mail.ssl.enabled=true`
 */
class MailTrapTest {

    private val mailRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(MailSenderAutoConfiguration::class.java))

    @Configuration(proxyBeanMethods = false)
    class BareCustomMailSenderConfig {
        @Bean
        fun javaMailSender(): JavaMailSender = JavaMailSenderImpl().apply {
            host = "localhost"
            port = 25
        }
    }

    @Test
    fun `emits zero false positives when spring mail properties are not configured`() {
        mailRunner.run { context ->
            assertThat(context).hasNotFailed()
            BootTruthAssertions.verify(context)
                .assertNoOrphanedProperties()
                .assertLivePropertiesApplied()
        }
    }

    @Test
    fun `BT-MAIL-001 and LIVE-MAIL-001 catch missing spring-boot-starter-mail auto-configuration`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "spring.mail.host=smtp.internal",
                "spring.mail.port=587",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-MAIL-001")
                    .hasMessageContaining("ABSENT_FROM_REPORT")
                    .hasMessageContaining("spring-boot-starter-mail")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-MAIL-001")
                    .hasMessageContaining("0 JavaMailSender beans")
            }
    }

    @Test
    fun `BT-MAIL-001 and LIVE-MAIL-001 catch spring mail tuning configured without spring mail host`() {
        mailRunner
            .withPropertyValues(
                "spring.mail.port=587",
                "spring.mail.username=mailer@example.com",
                "spring.mail.properties.mail.smtp.starttls.enable=true",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBeansOfType(JavaMailSender::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-MAIL-001")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-MAIL-001")
                    .hasMessageContaining("0 JavaMailSender beans")
            }
    }

    @Test
    fun `BT-MAIL-001 and LIVE-MAIL-001 catch bare custom JavaMailSender silently dropping host, port, username, TLS, and SMTP properties`() {
        mailRunner
            .withUserConfiguration(BareCustomMailSenderConfig::class.java)
            .withPropertyValues(
                "spring.mail.host=smtp.prod.internal",
                "spring.mail.port=587",
                "spring.mail.username=alerts@example.com",
                "spring.mail.ssl.enabled=true",
                "spring.mail.properties.mail.smtp.auth=true",
                "spring.mail.properties.mail.smtp.starttls.enable=true",
            )
            .run { context ->
                assertThat(context).hasNotFailed()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-MAIL-001")
                    .hasMessageContaining("BACKED_OFF")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-MAIL-001")
                    .hasMessageContaining("spring.mail.host")
                    .hasMessageContaining("spring.mail.port")
                    .hasMessageContaining("spring.mail.username")
                    .hasMessageContaining("spring.mail.ssl.enabled")
                    .hasMessageContaining("spring.mail.properties.mail.smtp.auth")
                    .hasMessageContaining("spring.mail.properties.mail.smtp.starttls.enable")
            }
    }

    @Test
    fun `passes cleanly with auto-configured MailSenderAutoConfiguration including TLS and SMTP properties`() {
        mailRunner
            .withPropertyValues(
                "spring.mail.host=smtp.prod.internal",
                "spring.mail.port=465",
                "spring.mail.username=alerts@example.com",
                "spring.mail.protocol=smtp",
                "spring.mail.default-encoding=UTF-8",
                "spring.mail.ssl.enabled=true",
                "spring.mail.properties.mail.smtp.auth=true",
                "spring.mail.properties.mail.smtp.timeout=5000",
            )
            .run { context ->
                assertThat(context).hasNotFailed()
                val sender = context.getBean(JavaMailSenderImpl::class.java)
                assertThat(sender.host).isEqualTo("smtp.prod.internal")
                assertThat(sender.port).isEqualTo(465)
                assertThat(sender.javaMailProperties.getProperty("mail.smtp.ssl.enable")).isEqualTo("true")

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("MailSenderPropertiesConfiguration#mailSender")
            }
    }
}
