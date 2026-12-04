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
                canonical in targetPos -> Unit // Still positive (including benign Boot 3 -> 4 package moves)
                canonical in targetNeg -> regressions += ConditionDrift(
                    source = entry.displayName,
                    kind = DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE,
                    details = targetNeg[canonical]?.reasons.orEmpty(),
                )
                else -> {
                    val starterHint = Boot3To4PackageMap.starterHintFor(entry.displayName)
                    val detail = buildString {
                        append("Present in baseline positiveMatches, completely absent in target")
                        if (starterHint != null) {
                            append(" (verify Spring Boot 4 modular starter: $starterHint)")
                        } else {
                            append(" (possible missing Spring Boot 4 modular starter JAR)")
                        }
                        append(".")
                    }
                    disappeared += ConditionDrift(
                        source = entry.displayName,
                        kind = DriftKind.DISAPPEARED_FROM_REPORT,
                        details = listOf(detail),
                    )
                }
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
            val key = if (normalizeBoot3ToBoot4Packages) Boot3To4PackageMap.canonicalize(source) else source
            result[key] = NormalizedEntry(displayName = source, reasons = reasons)
        }
        return result
    }
}
