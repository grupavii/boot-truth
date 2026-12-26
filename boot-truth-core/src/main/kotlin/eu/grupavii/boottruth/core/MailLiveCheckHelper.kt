package eu.grupavii.boottruth.core

import org.springframework.beans.BeansException
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.ssl.SslBundles
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.util.ClassUtils
import java.nio.charset.Charset

internal object MailLiveCheckHelper {

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-mail, ensure spring.mail.host (or spring.mail.jndi-name) " +
            "is configured, and avoid defining a bare custom @Bean JavaMailSender that silently drops YAML host, " +
            "port, username, TLS/SSL bundle, and spring.mail.properties.* settings."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val cl = context.classLoader
        val violations = mutableListOf<LiveVerificationViolation>()

        val senders = LiveCheckSupport.findActiveSingletons(context, JavaMailSender::class.java)
        if (senders.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.mail.*",
                expectedValue = ">= 1 JavaMailSender bean",
                actualValue = "0 JavaMailSender beans",
                beanName = null,
                description = "spring.mail.* properties are configured, but zero JavaMailSender beans exist in the live ApplicationContext (commonly caused by missing spring-boot-starter-mail or omitting spring.mail.host / spring.mail.jndi-name).",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        val (beanName, sender) = LiveCheckSupport.selectPrimaryOrNull(context, senders, JavaMailSender::class.java)
            ?: return violations
        if (sender !is JavaMailSenderImpl) {
            return violations
        }

        // 1. Core connection properties
        val expectedHost = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mail.host")
            ?.trim()?.takeIf { it.isNotEmpty() }
        if (expectedHost != null && sender.host != expectedHost) {
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = "spring.mail.host",
                expectedValue = expectedHost,
                actualValue = sender.host ?: "<null>",
                description = "Live JavaMailSenderImpl '$beanName' host='${sender.host ?: "<null>"}' does not match configured spring.mail.host='$expectedHost'.",
            )
        }

        val expectedPort = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mail.port")
            ?.trim()?.toIntOrNull()
        if (expectedPort != null && sender.port != expectedPort) {
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = "spring.mail.port",
                expectedValue = expectedPort.toString(),
                actualValue = sender.port.toString(),
                description = "Live JavaMailSenderImpl '$beanName' port=${sender.port} does not match configured spring.mail.port=$expectedPort.",
            )
        }

        val expectedUsername = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mail.username")
            ?.trim()?.takeIf { it.isNotEmpty() }
        if (expectedUsername != null && sender.username != expectedUsername) {
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = "spring.mail.username",
                expectedValue = expectedUsername,
                actualValue = sender.username ?: "<null>",
                description = "Live JavaMailSenderImpl '$beanName' username='${sender.username ?: "<null>"}' does not match configured spring.mail.username='$expectedUsername'.",
            )
        }

        val expectedProtocol = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mail.protocol")
            ?.trim()?.takeIf { it.isNotEmpty() }
        if (expectedProtocol != null && !expectedProtocol.equals(sender.protocol, ignoreCase = true)) {
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = "spring.mail.protocol",
                expectedValue = expectedProtocol,
                actualValue = sender.protocol ?: "<null>",
                description = "Live JavaMailSenderImpl '$beanName' protocol='${sender.protocol ?: "<null>"}' does not match configured spring.mail.protocol='$expectedProtocol'.",
            )
        }

        val expectedEncoding = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mail.default-encoding")
            ?.trim()?.takeIf { it.isNotEmpty() }
        if (expectedEncoding != null && !encodingsMatch(expectedEncoding, sender.defaultEncoding)) {
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = "spring.mail.default-encoding",
                expectedValue = expectedEncoding,
                actualValue = sender.defaultEncoding ?: "<null>",
                description = "Live JavaMailSenderImpl '$beanName' defaultEncoding='${sender.defaultEncoding ?: "<null>"}' does not match configured spring.mail.default-encoding='$expectedEncoding'.",
            )
        }

        // 2. TLS / SSL & SSL bundle checks (spring.mail.ssl.*)
        val activeProtocol = (expectedProtocol ?: sender.protocol ?: JavaMailSenderImpl.DEFAULT_PROTOCOL).lowercase()
        val liveMailProps = sender.javaMailProperties

        val sslEnabled = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mail.ssl.enabled")
            ?.trim()?.lowercase()?.toBooleanStrictOrNull()
        if (sslEnabled == true) {
            val sslEnableKey = "mail.$activeProtocol.ssl.enable"
            val actualSslEnabled = liveMailProps.getProperty(sslEnableKey)
            if (!actualSslEnabled.equals("true", ignoreCase = true)) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.mail.ssl.enabled",
                    expectedValue = "$sslEnableKey=true",
                    actualValue = "$sslEnableKey=${actualSslEnabled ?: "<unset>"}",
                    description = "spring.mail.ssl.enabled=true is configured, but live JavaMailSenderImpl '$beanName' does not have '$sslEnableKey=true' applied (TLS silently dropped).",
                )
            }
        }

        val sslBundleName = BuiltInLiveChecks.resolveProperty(env, configured, "spring.mail.ssl.bundle")
            ?.trim()?.takeIf { it.isNotEmpty() }
        if (sslBundleName != null && sslEnabled != false) {
            val socketFactoryKey = "mail.$activeProtocol.ssl.socketFactory"
            if (liveMailProps[socketFactoryKey] == null) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.mail.ssl.bundle",
                    expectedValue = "$socketFactoryKey wired from SSL bundle '$sslBundleName'",
                    actualValue = "$socketFactoryKey=<unset>",
                    description = "spring.mail.ssl.bundle='$sslBundleName' is configured, but live JavaMailSenderImpl '$beanName' has no '$socketFactoryKey' configured.",
                )
            }
            if (ClassUtils.isPresent("org.springframework.boot.ssl.SslBundles", cl)) {
                val sslBundlesBean = runCatching { context.getBean(SslBundles::class.java) }.getOrNull()
                val bundleExists = sslBundlesBean?.let { bundles ->
                    runCatching {
                        bundles.getBundle(sslBundleName)
                        true
                    }.getOrDefault(false)
                } ?: false
                if (!bundleExists) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.mail.ssl.bundle",
                        expectedValue = "SSL bundle '$sslBundleName' registered in SslBundles",
                        actualValue = "missing from SslBundles",
                        description = "spring.mail.ssl.bundle='$sslBundleName' references an SSL bundle that is not registered in SslBundles.",
                    )
                }
            }
        }

        // 3. Verify explicit spring.mail.properties.* entries (e.g. mail.smtp.auth, mail.smtp.starttls.enable)
        if (BuiltInLiveChecks.hasAnyPrefix(configured, "spring.mail.properties")) {
            val configuredMailProps = runCatching {
                Binder.get(env)
                    .bind("spring.mail.properties", Bindable.mapOf(String::class.java, String::class.java))
                    .orElse(null)
            }.getOrNull() ?: emptyMap()

            for ((mailPropKey, expectedVal) in configuredMailProps) {
                if (expectedVal.isNullOrBlank()) continue
                val actualVal = liveMailProps.getProperty(mailPropKey)
                if (actualVal == null || !actualVal.trim().equals(expectedVal.trim(), ignoreCase = true)) {
                    val fullPropertyKey = "spring.mail.properties.$mailPropKey"
                    val safeExpected = SensitiveValueSanitizer.sanitizeExpected(fullPropertyKey, expectedVal.trim())
                    val safeActual = SensitiveValueSanitizer.sanitizeActual(fullPropertyKey, actualVal?.trim())
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = fullPropertyKey,
                        expectedValue = safeExpected,
                        actualValue = safeActual,
                        description = "Live JavaMailSenderImpl '$beanName' javaMailProperties['$mailPropKey']=$safeActual does not match configured $fullPropertyKey=$safeExpected.",
                    )
                }
            }
        }

        return violations
    }

    private fun encodingsMatch(expected: String, actual: String?): Boolean {
        if (actual == null) return false
        if (expected.equals(actual, ignoreCase = true)) return true
        val expectedCharset = runCatching { Charset.forName(expected) }.getOrNull()
        val actualCharset = runCatching { Charset.forName(actual) }.getOrNull()
        return expectedCharset != null && expectedCharset == actualCharset
    }

    private fun selectPrimarySender(
        context: ConfigurableApplicationContext,
        beans: Map<String, JavaMailSender>,
    ): Pair<String, JavaMailSender> {
        if (beans.size == 1) {
            val only = beans.entries.first()
            return only.key to only.value
        }
        try {
            val primary = context.getBean(JavaMailSender::class.java)
            val matched = beans.entries.firstOrNull { it.value === primary }
            if (matched != null) return matched.key to matched.value
        } catch (_: BeansException) {
            // Multiple non-primary senders
        }
        val first = beans.entries.first()
        return first.key to first.value
    }

    private fun mismatch(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        propertyKey: String,
        expectedValue: String,
        actualValue: String,
        description: String,
    ): LiveVerificationViolation = LiveVerificationViolation(
        checkId = checkId,
        propertyKey = propertyKey,
        expectedValue = expectedValue,
        actualValue = actualValue,
        beanName = beanName,
        description = description,
        remediation = REMEDIATION,
        severity = severity,
    )
}
