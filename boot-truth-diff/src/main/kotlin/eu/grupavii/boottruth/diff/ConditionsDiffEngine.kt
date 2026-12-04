package eu.grupavii.boottruth.diff

enum class DriftKind {
    REGRESSION_POSITIVE_TO_NEGATIVE,
    DISAPPEARED_FROM_REPORT,
    ACTIVATED_NEGATIVE_TO_POSITIVE,
    NEWLY_ADDED,
}

data class ConditionDrift(
    val source: String,
    val kind: DriftKind,
    val details: List<String>,
)

data class ConditionsDiffReport(
    val regressions: List<ConditionDrift>,
    val disappeared: List<ConditionDrift>,
    val newlyActivated: List<ConditionDrift>,
    val newlyAdded: List<ConditionDrift>,
) {
    val hasRegressions: Boolean get() = regressions.isNotEmpty() || disappeared.isNotEmpty()
}

/**
 * Compares baseline vs. target `/actuator/conditions` snapshots to catch:
 * 1. Positive -> Negative flips (silent back-off regression)
 * 2. Disappeared auto-configurations (missing Spring Boot 4 modular starter JAR!)
 * 3. Negative -> Positive activations (unexpected fallback or newly active auto-config)
 */
class ConditionsDiffEngine(
    private val normalizeBoot3ToBoot4Packages: Boolean = true,
) {

    fun diff(baseline: ConditionsSnapshot, target: ConditionsSnapshot): ConditionsDiffReport {
        val basePos = normalizeMap(baseline.positiveMatches)
        val baseNeg = normalizeMap(baseline.negativeMatches)
        val targetPos = normalizeMap(target.positiveMatches)
        val targetNeg = normalizeMap(target.negativeMatches)

        val regressions = mutableListOf<ConditionDrift>()
        val disappeared = mutableListOf<ConditionDrift>()
        val newlyActivated = mutableListOf<ConditionDrift>()
        val newlyAdded = mutableListOf<ConditionDrift>()

        for ((canonical, entry) in basePos) {
            when {
                canonical in targetPos -> Unit // Still positive
                canonical in targetNeg -> regressions += ConditionDrift(
                    source = entry.displayName,
                    kind = DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE,
                    details = targetNeg[canonical]?.reasons.orEmpty(),
                )
                else -> disappeared += ConditionDrift(
                    source = entry.displayName,
                    kind = DriftKind.DISAPPEARED_FROM_REPORT,
                    details = listOf("Present in baseline positiveMatches, completely absent in target (possible missing Spring Boot 4 modular starter JAR)."),
                )
            }
        }

        for ((canonical, entry) in targetPos) {
            when {
                canonical in basePos -> Unit
                canonical in baseNeg -> newlyActivated += ConditionDrift(
                    source = entry.displayName,
                    kind = DriftKind.ACTIVATED_NEGATIVE_TO_POSITIVE,
                    details = entry.reasons,
                )
                else -> newlyAdded += ConditionDrift(
                    source = entry.displayName,
                    kind = DriftKind.NEWLY_ADDED,
                    details = entry.reasons,
                )
            }
        }

        return ConditionsDiffReport(
            regressions = regressions.sortedBy { it.source },
            disappeared = disappeared.sortedBy { it.source },
            newlyActivated = newlyActivated.sortedBy { it.source },
            newlyAdded = newlyAdded.sortedBy { it.source },
        )
    }

    private data class NormalizedEntry(
        val displayName: String,
        val reasons: List<String>,
    )

    private fun normalizeMap(raw: Map<String, List<String>>): Map<String, NormalizedEntry> {
        val result = linkedMapOf<String, NormalizedEntry>()
        for ((source, reasons) in raw) {
            val key = if (normalizeBoot3ToBoot4Packages) canonicalizeBootPackage(source) else source
            result[key] = NormalizedEntry(displayName = source, reasons = reasons)
        }
        return result
    }

    companion object {
        private val BOOT_3_TO_4_PREFIXES = listOf(
            "org.springframework.boot.autoconfigure.jdbc." to "org.springframework.boot.jdbc.autoconfigure.",
            "org.springframework.boot.autoconfigure.cache." to "org.springframework.boot.cache.autoconfigure.",
            "org.springframework.boot.autoconfigure.kafka." to "org.springframework.boot.kafka.autoconfigure.",
            "org.springframework.boot.autoconfigure.rsocket." to "org.springframework.boot.rsocket.autoconfigure.",
            "org.springframework.boot.autoconfigure.security." to "org.springframework.boot.security.autoconfigure.",
            "org.springframework.boot.autoconfigure.data.redis." to "org.springframework.boot.data.redis.autoconfigure.",
        )

        internal fun canonicalizeBootPackage(source: String): String {
            for ((boot3Prefix, boot4Prefix) in BOOT_3_TO_4_PREFIXES) {
                if (source.startsWith(boot3Prefix)) {
                    return boot4Prefix + source.removePrefix(boot3Prefix)
                }
            }
            return source
        }
    }
}
