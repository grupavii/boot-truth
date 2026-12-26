package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.ClassicBridgeDetector
import eu.grupavii.boottruth.core.LivePropertyVerifier
import eu.grupavii.boottruth.core.OrphanedPropertyGuard
import org.springframework.boot.actuate.autoconfigure.endpoint.condition.ConditionalOnAvailableEndpoint
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Zero-bloat optional Spring Boot 4 auto-configuration registering [BootTruthEndpoint]
 * (`/actuator/boottruth`) only when Spring Boot Actuator is on the classpath and the
 * endpoint is available.
 */
@AutoConfiguration(after = [BootTruthAutoConfiguration::class])
@EnableConfigurationProperties(BootTruthProperties::class)
@ConditionalOnClass(
    name = [
        "org.springframework.boot.actuate.endpoint.annotation.Endpoint",
        "org.springframework.boot.actuate.autoconfigure.endpoint.condition.ConditionalOnAvailableEndpoint",
    ],
)
@ConditionalOnProperty(prefix = "boot-truth", name = ["enabled"], havingValue = "true", matchIfMissing = true)
public class BootTruthEndpointAutoConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnAvailableEndpoint(endpoint = BootTruthEndpoint::class)
    public class EndpointRegistrationConfiguration {

        @Bean
        @ConditionalOnBean(
            OrphanedPropertyGuard::class,
            LivePropertyVerifier::class,
            ClassicBridgeDetector::class,
            BootTruthProperties::class,
        )
        @ConditionalOnMissingBean
        public fun bootTruthEndpoint(
            context: ConfigurableApplicationContext,
            guard: OrphanedPropertyGuard,
            liveVerifier: LivePropertyVerifier,
            classicBridgeDetector: ClassicBridgeDetector,
            properties: BootTruthProperties,
        ): BootTruthEndpoint = BootTruthEndpoint(
            context = context,
            guard = guard,
            liveVerifier = liveVerifier,
            classicBridgeDetector = classicBridgeDetector,
            properties = properties,
        )
    }
}
