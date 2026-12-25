package eu.grupavii.boottruth.examples

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import tools.jackson.databind.json.JsonMapper

/**
 * Activated under `--spring.profiles.active=broken-jackson` to demonstrate the classic
 * custom `JsonMapper` trap: registering a bare `@Bean JsonMapper` causes
 * `JacksonAutoConfiguration#jacksonJsonMapper` to back off, silently wiping
 * `spring.jackson.property-naming-strategy=SNAKE_CASE` and `default-property-inclusion=non_null`.
 */
@Configuration
@Profile("broken-jackson")
class BrokenJacksonConfig {

    @Bean
    fun customJsonMapper(): JsonMapper = JsonMapper.builder().build()
}
