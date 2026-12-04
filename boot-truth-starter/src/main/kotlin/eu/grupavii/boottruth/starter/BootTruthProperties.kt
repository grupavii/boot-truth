package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.PropertyConsumerRule
import eu.grupavii.boottruth.core.RuleSeverity
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("boot-truth")
class BootTruthProperties {
    var enabled: Boolean = true
    var mode: Mode = Mode.WARN
    var disabledRules: MutableSet<String> = mutableSetOf()
    var customRules: MutableList<CustomRuleProperty> = mutableListOf()

    enum class Mode {
        WARN,
        FAIL,
    }

    class CustomRuleProperty {
        var id: String = ""
        var propertyPrefixes: MutableList<String> = mutableListOf()
        var expectedConsumers: MutableList<String> = mutableListOf()
        var description: String = "Configured properties have no active auto-configuration consumer."
        var remediation: String = "Check @Conditional negative matches in /actuator/conditions or --debug output."
        var severity: RuleSeverity = RuleSeverity.ERROR

        fun toRule(): PropertyConsumerRule = PropertyConsumerRule(
            id = id,
            propertyPrefixes = propertyPrefixes.toList(),
            expectedConsumers = expectedConsumers.toList(),
            description = description,
            remediation = remediation,
            severity = severity,
        )
    }
}
