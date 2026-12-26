package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.PropertyConsumerRule
import eu.grupavii.boottruth.core.RuleSeverity
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("boot-truth")
public class BootTruthProperties {
    public var enabled: Boolean = true
    public var mode: Mode = Mode.WARN
    public var disabledRules: MutableSet<String> = mutableSetOf()
    public var customRules: MutableList<CustomRuleProperty> = mutableListOf()
    public val liveVerification: LiveVerificationProperties = LiveVerificationProperties()
    public val classicBridge: ClassicBridgeProperties = ClassicBridgeProperties()
    public val endpoint: EndpointProperties = EndpointProperties()

    public enum class Mode {
        WARN,
        FAIL,
    }

    public class LiveVerificationProperties {
        public var enabled: Boolean = false
        public var disabledChecks: MutableSet<String> = mutableSetOf()
    }

    public class ClassicBridgeProperties {
        public var enabled: Boolean = true
        public var severity: RuleSeverity = RuleSeverity.WARN
        public var includeTestBridges: Boolean = true
    }

    public class EndpointProperties {
        /**
         * Whether `/actuator/boottruth?includeLiveVerification=true` may execute live
         * bean checks when `boot-truth.live-verification.enabled=false`.
         */
        public var allowLiveOverride: Boolean = true

        /**
         * Cache TTL for `/actuator/boottruth` diagnostic responses to prevent repeated
         * classpath scans and probe executions on frequent Actuator polls. Set to `0s`
         * to disable caching.
         */
        public var cacheTtl: Duration = Duration.ofSeconds(30)
    }

    public class CustomRuleProperty {
        public var id: String = ""
        public var propertyPrefixes: MutableList<String> = mutableListOf()
        public var expectedConsumers: MutableList<String> = mutableListOf()
        public var description: String = "Configured properties have no active auto-configuration consumer."
        public var remediation: String = "Check @Conditional negative matches in /actuator/conditions or --debug output."
        public var severity: RuleSeverity = RuleSeverity.ERROR
        public var requiredPropertyValues: MutableMap<String, String> = mutableMapOf()
        public var disabledWhenPropertyValues: MutableMap<String, String> = mutableMapOf()
        public var ignoreWhenAbsentFromReport: Boolean = false

        public fun toRule(): PropertyConsumerRule = PropertyConsumerRule(
            id = id,
            propertyPrefixes = propertyPrefixes.toList(),
            expectedConsumers = expectedConsumers.toList(),
            description = description,
            remediation = remediation,
            severity = severity,
            requiredPropertyValues = requiredPropertyValues.toMap(),
            disabledWhenPropertyValues = disabledWhenPropertyValues.toMap(),
            ignoreWhenAbsentFromReport = ignoreWhenAbsentFromReport,
        )
    }
}
