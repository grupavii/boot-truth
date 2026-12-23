package eu.grupavii.boottruth.junit

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration
import org.springframework.boot.autoconfigure.ssl.SslBundleRegistrar
import org.springframework.boot.ssl.DefaultSslBundleRegistry
import org.springframework.boot.ssl.SslBundle
import org.springframework.boot.ssl.SslBundles
import org.springframework.boot.ssl.SslStoreBundle
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory
import org.springframework.boot.web.server.WebServerFactoryCustomizer
import org.springframework.boot.web.server.WebServerFactoryCustomizerBeanPostProcessor
import org.springframework.boot.web.server.autoconfigure.servlet.ServletWebServerConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.util.Base64

/**
 * Real Spring Boot 4.2 executable trap proofs for TLS / mTLS SSL Bundles (`BT-SSL-001`, `LIVE-SSL-001`):
 * 1. Custom `@Bean SslBundles` / `SslBundleRegistry` silently backs off `SslAutoConfiguration#sslBundleRegistry`,
 *    dropping all YAML `spring.ssl.bundle.pem.*` and `spring.ssl.bundle.jks.*` definitions.
 * 2. Recommended `SslBundleRegistrar` bean preserves YAML bundles while adding programmatic bundles cleanly.
 * 3. Explicit exclusion of `SslAutoConfiguration` is caught as `EXCLUDED` + missing live `SslBundles`.
 * 4. Real PEM mTLS bundle (keystore + truststore + TLSv1.3 + ciphers) and real JKS bundle pass cleanly.
 * 5. Expired certificate loaded into a live bundle is caught via Spring Boot's public `SslInfo` API (`LIVE-SSL-001`).
 * 6. Dangling `server.ssl.bundle` / SNI `server.ssl.server-name-bundles` typos and custom `WebServerFactory`
 *    customizers clearing `server.ssl.bundle` or mTLS `server.ssl.client-auth=need` are caught live (`LIVE-SSL-001`).
 */
class SslBundleTrapTest {

    private val sslRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(SslAutoConfiguration::class.java))

    private val servletWebServerSslRunner = WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                SslAutoConfiguration::class.java,
                ServletWebServerConfiguration::class.java,
            ),
        )
        .withUserConfiguration(TomcatFactoryTestConfig::class.java)

    @Configuration(proxyBeanMethods = false)
    class CustomSslBundlesConfig {
        @Bean
        fun customSslBundles(): SslBundles =
            DefaultSslBundleRegistry("programmatic-only", SslBundle.of(SslStoreBundle.NONE))
    }

    @Configuration(proxyBeanMethods = false)
    class ProgrammaticSslBundleRegistrarConfig {
        @Bean
        fun extraBundleRegistrar(): SslBundleRegistrar = SslBundleRegistrar { registry ->
            registry.registerBundle("programmatic-extra", SslBundle.of(SslStoreBundle.NONE))
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(
        classes = [SslAutoConfiguration::class],
        exclude = [SslAutoConfiguration::class],
    )
    class ExcludeSslAutoConfig

    @Configuration(proxyBeanMethods = false)
    class TomcatFactoryTestConfig {
        @Bean
        fun webServerFactoryCustomizerBeanPostProcessor(): WebServerFactoryCustomizerBeanPostProcessor =
            WebServerFactoryCustomizerBeanPostProcessor()

        @Bean
        fun tomcatServletWebServerFactory(): TomcatServletWebServerFactory =
            TomcatServletWebServerFactory()
    }

    @Configuration(proxyBeanMethods = false)
    class BrokenWebServerSslOverrideConfig {
        @Bean
        @Order(Ordered.LOWEST_PRECEDENCE)
        fun accidentalSslResetCustomizer(): WebServerFactoryCustomizer<TomcatServletWebServerFactory> =
            WebServerFactoryCustomizer { factory ->
                // Simulates a misconfigured customizer wiping out server.ssl.bundle / client-auth=NEED
                factory.ssl = null
            }
    }

    @Test
    fun `BT-SSL-001 and LIVE-SSL-001 catch custom SslBundles bean silently shadowing YAML PEM and JKS bundles`(@TempDir tempDir: Path) {
        val certs = generateCertArtifacts(tempDir, name = "valid-shadow", expired = false)

        sslRunner
            .withUserConfiguration(CustomSslBundlesConfig::class.java)
            .withPropertyValues(
                "spring.ssl.bundle.pem.payments-mtls.keystore.certificate=${certs.certPemUri}",
                "spring.ssl.bundle.pem.payments-mtls.keystore.private-key=${certs.keyPemUri}",
                "spring.ssl.bundle.pem.payments-mtls.truststore.certificate=${certs.certPemUri}",
                "spring.ssl.bundle.jks.legacy-jks.keystore.location=${certs.p12Uri}",
                "spring.ssl.bundle.jks.legacy-jks.keystore.password=changeit",
            )
            .run { context ->
                val bundles = context.getBean(SslBundles::class.java)
                // Proof of the silent trap: YAML bundles never registered!
                assertThat(bundles.bundleNames).containsExactly("programmatic-only")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-SSL-001")
                    .hasMessageContaining("BACKED_OFF")
                    .hasMessageContaining("customSslBundles")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-SSL-001")
                    .hasMessageContaining("payments-mtls")
                    .hasMessageContaining("legacy-jks")
            }
    }

    @Test
    fun `passes cleanly for real PEM mTLS bundle, JKS bundle, and programmatic SslBundleRegistrar`(@TempDir tempDir: Path) {
        val certs = generateCertArtifacts(tempDir, name = "valid-mtls", expired = false)

        sslRunner
            .withUserConfiguration(ProgrammaticSslBundleRegistrarConfig::class.java)
            .withPropertyValues(
                "spring.ssl.bundle.pem.payments-mtls.protocol=TLSv1.3",
                "spring.ssl.bundle.pem.payments-mtls.options.enabled-protocols=TLSv1.3",
                "spring.ssl.bundle.pem.payments-mtls.options.ciphers=TLS_AES_256_GCM_SHA384",
                "spring.ssl.bundle.pem.payments-mtls.keystore.certificate=${certs.certPemUri}",
                "spring.ssl.bundle.pem.payments-mtls.keystore.private-key=${certs.keyPemUri}",
                "spring.ssl.bundle.pem.payments-mtls.truststore.certificate=${certs.certPemUri}",
                "spring.ssl.bundle.jks.legacy-jks.keystore.location=${certs.p12Uri}",
                "spring.ssl.bundle.jks.legacy-jks.keystore.password=changeit",
                "spring.ssl.bundle.jks.legacy-jks.truststore.location=${certs.p12Uri}",
                "spring.ssl.bundle.jks.legacy-jks.truststore.password=changeit",
            )
            .run { context ->
                val bundles = context.getBean(SslBundles::class.java)
                assertThat(bundles.bundleNames)
                    .containsExactlyInAnyOrder("payments-mtls", "legacy-jks", "programmatic-extra")
                assertThat(bundles.getBundle("payments-mtls").stores.keyStore).isNotNull()
                assertThat(bundles.getBundle("payments-mtls").stores.trustStore).isNotNull()

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
                    .assertAutoConfigMatched("SslAutoConfiguration#sslBundleRegistry")
            }
    }

    @Test
    fun `BT-SSL-001 and LIVE-SSL-001 catch explicitly excluded SslAutoConfiguration`(@TempDir tempDir: Path) {
        val certs = generateCertArtifacts(tempDir, name = "excluded", expired = false)

        ApplicationContextRunner()
            .withUserConfiguration(ExcludeSslAutoConfig::class.java)
            .withPropertyValues(
                "spring.ssl.bundle.jks.web.keystore.location=${certs.p12Uri}",
                "spring.ssl.bundle.jks.web.keystore.password=changeit",
            )
            .run { context ->
                assertThat(context.getBeansOfType(SslBundles::class.java)).isEmpty()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertNoOrphanedProperties()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("BT-SSL-001")
                    .hasMessageContaining("EXCLUDED")

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-SSL-001")
                    .hasMessageContaining("SslBundles")
            }
    }

    @Test
    fun `LIVE-SSL-001 catches expired TLS certificate loaded into a live SSL bundle via SslInfo`(@TempDir tempDir: Path) {
        val expiredCerts = generateCertArtifacts(tempDir, name = "expired-cert", expired = true)

        sslRunner
            .withPropertyValues(
                "spring.ssl.bundle.jks.expired-bundle.keystore.location=${expiredCerts.p12Uri}",
                "spring.ssl.bundle.jks.expired-bundle.keystore.password=changeit",
            )
            .run { context ->
                // Spring Boot loads an expired certificate into SslBundles without failing startup!
                assertThat(context.getBean(SslBundles::class.java).getBundle("expired-bundle")).isNotNull()

                BootTruthAssertions.verify(context).assertNoOrphanedProperties()

                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-SSL-001")
                    .hasMessageContaining("EXPIRED")
                    .hasMessageContaining("expired-bundle")
            }
    }

    @Test
    fun `LIVE-SSL-001 catches dangling server ssl bundle and WebServerFactory dropping mTLS client-auth while passing when wired`(@TempDir tempDir: Path) {
        val certs = generateCertArtifacts(tempDir, name = "web-mtls", expired = false)

        // Dangling server.ssl.bundle typo (web_mtls vs web-mtls) + dangling SNI bundle
        sslRunner
            .withPropertyValues(
                "spring.ssl.bundle.pem.web-mtls.keystore.certificate=${certs.certPemUri}",
                "spring.ssl.bundle.pem.web-mtls.keystore.private-key=${certs.keyPemUri}",
                "spring.ssl.bundle.pem.web-mtls.truststore.certificate=${certs.certPemUri}",
                "server.ssl.bundle=web_mtls_typo",
                "server.ssl.server-name-bundles[0].server-name=partners.example.com",
                "server.ssl.server-name-bundles[0].bundle=missing-sni",
            )
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-SSL-001")
                    .hasMessageContaining("web_mtls_typo")
                    .hasMessageContaining("missing-sni")
            }

        // Real ServletWebServerConfiguration wiring server.ssl.bundle + client-auth=need onto TomcatServletWebServerFactory
        val serverProps = arrayOf(
            "spring.ssl.bundle.pem.web-mtls.keystore.certificate=${certs.certPemUri}",
            "spring.ssl.bundle.pem.web-mtls.keystore.private-key=${certs.keyPemUri}",
            "spring.ssl.bundle.pem.web-mtls.truststore.certificate=${certs.certPemUri}",
            "server.ssl.bundle=web-mtls",
            "server.ssl.client-auth=need",
        )

        servletWebServerSslRunner
            .withPropertyValues(*serverProps)
            .run { context ->
                val factory = context.getBean(TomcatServletWebServerFactory::class.java)
                assertThat(factory.ssl?.bundle).isEqualTo("web-mtls")
                assertThat(factory.ssl?.clientAuth?.name).isEqualTo("NEED")

                BootTruthAssertions.verify(context)
                    .assertNoOrphanedProperties()
                    .assertLivePropertiesApplied()
            }

        // Custom WebServerFactoryCustomizer accidentally wiping factory.ssl is caught live by LIVE-SSL-001
        servletWebServerSslRunner
            .withUserConfiguration(BrokenWebServerSslOverrideConfig::class.java)
            .withPropertyValues(*serverProps)
            .run { context ->
                assertThatThrownBy {
                    BootTruthAssertions.verify(context).assertLivePropertiesApplied()
                }
                    .isInstanceOf(AssertionError::class.java)
                    .hasMessageContaining("LIVE-SSL-001")
                    .hasMessageContaining("server.ssl.bundle")
                    .hasMessageContaining("server.ssl.client-auth")
            }
    }

    private data class GeneratedCertArtifacts(
        val p12Uri: String,
        val certPemUri: String,
        val keyPemUri: String,
    )

    private fun generateCertArtifacts(dir: Path, name: String, expired: Boolean): GeneratedCertArtifacts {
        val p12Path = dir.resolve("$name.p12")
        val certPemPath = dir.resolve("$name.crt")
        val keyPemPath = dir.resolve("$name.key")
        val password = "changeit"
        val keytool = Path.of(System.getProperty("java.home"), "bin", if (isWindows()) "keytool.exe" else "keytool")
            .toAbsolutePath()
            .toString()

        val genArgs = mutableListOf(
            keytool,
            "-genkeypair",
            "-alias", name,
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-storetype", "PKCS12",
            "-keystore", p12Path.toAbsolutePath().toString(),
            "-storepass", password,
            "-keypass", password,
            "-dname", "CN=$name.boottruth.local, O=BootTruth",
        )
        if (expired) {
            genArgs += listOf("-startdate", "-2y", "-validity", "1")
        } else {
            genArgs += listOf("-validity", "365")
        }
        runKeytool(genArgs)

        val ks = KeyStore.getInstance("PKCS12").apply {
            Files.newInputStream(p12Path).use { load(it, password.toCharArray()) }
        }
        val cert = ks.getCertificate(name)
        val privateKey = ks.getKey(name, password.toCharArray())
        val encoder = Base64.getMimeEncoder(64, "\n".toByteArray())

        Files.writeString(
            certPemPath,
            "-----BEGIN CERTIFICATE-----\n${encoder.encodeToString(cert.encoded)}\n-----END CERTIFICATE-----\n",
        )
        Files.writeString(
            keyPemPath,
            "-----BEGIN PRIVATE KEY-----\n${encoder.encodeToString(privateKey.encoded)}\n-----END PRIVATE KEY-----\n",
        )

        return GeneratedCertArtifacts(
            p12Uri = p12Path.toUri().toString(),
            certPemUri = certPemPath.toUri().toString(),
            keyPemUri = keyPemPath.toUri().toString(),
        )
    }

    private fun runKeytool(command: List<String>) {
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()
        check(exitCode == 0) { "keytool failed with exit code $exitCode:\n$output" }
    }

    private fun isWindows(): Boolean = File.separatorChar == '\\'
}
