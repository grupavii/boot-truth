package eu.grupavii.boottruth.examples

import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

/**
 * Activated under `--spring.profiles.active=broken-httpclient` to demonstrate the Boot 4
 * HTTP client back-off trap: defining a bare `@Bean HttpClientSettings` causes
 * `HttpClientAutoConfiguration#httpClientSettings` to back off, silently dropping
 * `spring.http.clients.connect-timeout`, `read-timeout`, and `redirects`.
 */
@Configuration
@Profile("broken-httpclient")
class BrokenHttpClientConfig {

    @Bean
    fun customHttpClientSettings(): HttpClientSettings = HttpClientSettings.defaults()
}
