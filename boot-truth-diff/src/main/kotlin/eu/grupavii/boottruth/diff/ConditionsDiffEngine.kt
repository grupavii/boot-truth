package eu.grupavii.boottruth.diff

enum class DriftKind {
    REGRESSION_POSITIVE_TO_NEGATIVE,
    DISAPPEARED_FROM_REPORT,
    SPLIT_CLASS_WARNING,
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
    val splitWarnings: List<ConditionDrift> = emptyList(),
    val newlyActivated: List<ConditionDrift>,
    val newlyAdded: List<ConditionDrift>,
    val suppressed: List<ConditionDrift> = emptyList(),
) {
    val hasRegressions: Boolean
        get() = regressions.isNotEmpty() || disappeared.isNotEmpty() || splitWarnings.isNotEmpty()
}

/**
 * Compares baseline vs. target `/actuator/conditions` snapshots to catch:
 * 1. Positive -> Negative flips (silent back-off regression)
 * 2. Disappeared auto-configurations (missing Spring Boot 4 modular starter JAR!)
 * 3. Split Boot 4 classes (e.g. SecurityAutoConfiguration excluded while ServletWebSecurityAutoConfiguration stays active)
 * 4. Negative -> Positive activations (unexpected fallback or newly active auto-config)
 */
class ConditionsDiffEngine @JvmOverloads constructor(
    private val normalizeBoot3ToBoot4Packages: Boolean = true,
    private val ignoreRules: DriftIgnoreRules = DriftIgnoreRules.EMPTY,
) {

    fun diff(baseline: ConditionsSnapshot, target: ConditionsSnapshot): ConditionsDiffReport {
        val basePos = normalizeMap(baseline.positiveMatches)
        val baseNeg = normalizeMap(baseline.negativeMatches)
        val targetPos = normalizeMap(target.positiveMatches)
        val targetNeg = normalizeMap(target.negativeMatches)

        val regressions = mutableListOf<ConditionDrift>()
        val disappeared = mutableListOf<ConditionDrift>()
        val splitWarnings = mutableListOf<ConditionDrift>()
        val newlyActivated = mutableListOf<ConditionDrift>()
        val newlyAdded = mutableListOf<ConditionDrift>()

        val splitHandledSources = mutableSetOf<String>()
        if (normalizeBoot3ToBoot4Packages) {
            for (split in Boot3To4PackageMap.classSplitWarnings) {
                val boot3Canonical = Boot3To4PackageMap.canonicalize(split.boot3Class)
                val activeReplacements = split.boot4Replacements.filter { it in target.positiveMatches }
                val baselineMatchedSplit = split.boot3Class in baseline.positiveMatches
                val baselineExcludedSplit = split.boot3Class in baseline.exclusions
                val targetExcludedCore = split.boot3Class in target.exclusions ||
                    split.boot4Replacements.firstOrNull()?.let { it in target.exclusions } == true

                if (baselineMatchedSplit && activeReplacements.isNotEmpty()) {
                    // Recognized Boot 4 class split: avoid false-positive DISAPPEARED when replacements matched.
                    splitHandledSources += boot3Canonical
                    val missingReplacements = split.boot4Replacements.filterNot { it in target.positiveMatches }
                    if (missingReplacements.any { it.contains("ServletWebSecurityAutoConfiguration") }) {
                        splitWarnings += ConditionDrift(
                            source = split.boot3Class,
                            kind = DriftKind.SPLIT_CLASS_WARNING,
                            details = listOf(
                                "${split.note} Active Boot 4 replacements: ${activeReplacements.joinToString()}; " +
                                    "missing: ${missingReplacements.joinToString()}.",
                            ),
                        )
                    }
                }

                if ((baselineExcludedSplit || targetExcludedCore) && activeReplacements.isNotEmpty()) {
                    splitWarnings += ConditionDrift(
                        source = split.boot3Class,
                        kind = DriftKind.SPLIT_CLASS_WARNING,
                        details = listOf(
                            "${split.note} Exclusion detected while Boot 4 replacement(s) remained active: " +
                                activeReplacements.joinToString(),
                        ),
                    )
                }
            }
        }

        for ((canonical, entry) in basePos) {
            if (canonical in splitHandledSources) continue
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

        val suppressed = mutableListOf<ConditionDrift>()
        fun partition(items: List<ConditionDrift>): List<ConditionDrift> {
            if (ignoreRules.isEmpty) return items.sortedBy { it.source }
            val (ignored, kept) = items.partition { ignoreRules.matches(it, normalizeBoot3ToBoot4Packages) }
            suppressed += ignored
            return kept.sortedBy { it.source }
        }

        val activeRegressions = partition(regressions)
        val activeDisappeared = partition(disappeared)
        val activeSplitWarnings = partition(splitWarnings)
        val activeNewlyActivated = partition(newlyActivated)
        val activeNewlyAdded = partition(newlyAdded)

        return ConditionsDiffReport(
            regressions = activeRegressions,
            disappeared = activeDisappeared,
            splitWarnings = activeSplitWarnings,
            newlyActivated = activeNewlyActivated,
            newlyAdded = activeNewlyAdded,
            suppressed = suppressed.sortedWith(compareBy({ it.kind.ordinal }, { it.source })),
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
