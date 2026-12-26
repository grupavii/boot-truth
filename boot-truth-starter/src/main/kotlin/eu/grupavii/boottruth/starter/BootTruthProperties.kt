package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.PropertyConsumerRule
import eu.grupavii.boottruth.core.RuleSeverity
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("boot-truth")
class BootTruthProperties {
    var enabled: Boolean = true
    var mode: Mode = Mode.WARN
    var disabledRules: MutableSet<String> = mutableSetOf()
    var customRules: MutableList<CustomRuleProperty> = mutableListOf()
    val liveVerification: LiveVerificationProperties = LiveVerificationProperties()
    val classicBridge: ClassicBridgeProperties = ClassicBridgeProperties()
    val endpoint: EndpointProperties = EndpointProperties()

    enum class Mode {
        WARN,
        FAIL,
    }

    class LiveVerificationProperties {
        var enabled: Boolean = false
        var disabledChecks: MutableSet<String> = mutableSetOf()
    }

    class ClassicBridgeProperties {
        var enabled: Boolean = true
        var severity: RuleSeverity = RuleSeverity.WARN
        var includeTestBridges: Boolean = true
    }

    class EndpointProperties {
        /**
         * Whether `/actuator/boottruth?includeLiveVerification=true` may execute live
         * bean checks when `boot-truth.live-verification.enabled=false`.
         */
        var allowLiveOverride: Boolean = true

        /**
         * Cache TTL for `/actuator/boottruth` diagnostic responses to prevent repeated
         * classpath scans and probe executions on frequent Actuator polls. Set to `0s`
         * to disable caching.
         */
        var cacheTtl: Duration = Duration.ofSeconds(30)
    }

    class CustomRuleProperty {
        var id: String = ""
        var propertyPrefixes: MutableList<String> = mutableListOf()
        var expectedConsumers: MutableList<String> = mutableListOf()
        var description: String = "Configured properties have no active auto-configuration consumer."
        var remediation: String = "Check @Conditional negative matches in /actuator/conditions or --debug output."
        var severity: RuleSeverity = RuleSeverity.ERROR
        var requiredPropertyValues: MutableMap<String, String> = mutableMapOf()
        var disabledWhenPropertyValues: MutableMap<String, String> = mutableMapOf()
        var ignoreWhenAbsentFromReport: Boolean = false

        fun toRule(): PropertyConsumerRule = PropertyConsumerRule(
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
