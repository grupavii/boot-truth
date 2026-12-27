package eu.grupavii.boottruth.diff

public enum class DriftKind {
    REGRESSION_POSITIVE_TO_NEGATIVE,
    DISAPPEARED_FROM_REPORT,
    SPLIT_CLASS_WARNING,
    ACTIVATED_NEGATIVE_TO_POSITIVE,
    NEWLY_ADDED,
}

public data class ConditionDrift(
    public val source: String,
    public val kind: DriftKind,
    public val details: List<String>,
)

public data class ConditionsDiffReport @JvmOverloads constructor(
    public val regressions: List<ConditionDrift>,
    public val disappeared: List<ConditionDrift>,
    public val splitWarnings: List<ConditionDrift> = emptyList(),
    public val newlyActivated: List<ConditionDrift>,
    public val newlyAdded: List<ConditionDrift>,
    public val suppressed: List<ConditionDrift> = emptyList(),
) {
    public val hasRegressions: Boolean
        get() = regressions.isNotEmpty() || disappeared.isNotEmpty() || splitWarnings.isNotEmpty()
}

/**
 * Compares baseline vs. target `/actuator/conditions` snapshots to catch:
 * 1. Positive -> Negative flips (silent back-off regression)
 * 2. Disappeared auto-configurations (missing Spring Boot 4 modular starter JAR!)
 * 3. Split Boot 4 classes (e.g. SecurityAutoConfiguration excluded while ServletWebSecurityAutoConfiguration stays active)
 * 4. Negative -> Positive activations (unexpected fallback or newly active auto-config)
 */
public class ConditionsDiffEngine @JvmOverloads constructor(
    private val normalizeBoot3ToBoot4Packages: Boolean = true,
    private val ignoreRules: DriftIgnoreRules = DriftIgnoreRules.EMPTY,
) {

    public fun diff(baseline: ConditionsSnapshot, target: ConditionsSnapshot): ConditionsDiffReport {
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
        val splitHandledTargetSources = mutableSetOf<String>()
        if (normalizeBoot3ToBoot4Packages) {
            for (split in Boot3To4PackageMap.classSplitWarnings) {
                val boot3Sources = listOf(split.boot3Class) + split.boot3Aliases
                val matchedBoot3Sources = baseline.positiveMatches.keys.filter { key ->
                    val baseClass = key.substringBefore('#').substringBefore('$')
                    baseClass in boot3Sources
                }
                val baselineMatchedSplit = matchedBoot3Sources.isNotEmpty()
                val baselineExcludedSplit = boot3Sources.any { it in baseline.exclusions }
                val targetExcludedCore = boot3Sources.any { it in target.exclusions } ||
                    (split.coreReplacement != null && split.coreReplacement in target.exclusions)

                val activeReplacements = split.boot4Replacements.filter { it in target.positiveMatches }
                val backedOffReplacements = split.boot4Replacements.filter { it in target.negativeMatches }
                val displayBoot3Class = boot3Sources.firstOrNull { it in baseline.positiveMatches }
                    ?: matchedBoot3Sources.firstOrNull()?.substringBefore('#')?.substringBefore('$')
                    ?: boot3Sources.firstOrNull { it in baseline.exclusions || it in target.exclusions }
                    ?: split.boot3Class

                var emittedSplitWarning = false

                if ((baselineExcludedSplit || targetExcludedCore) && activeReplacements.isNotEmpty()) {
                    for (matched in matchedBoot3Sources) {
                        splitHandledSources += Boot3To4PackageMap.canonicalize(matched)
                    }
                    splitWarnings += ConditionDrift(
                        source = displayBoot3Class,
                        kind = DriftKind.SPLIT_CLASS_WARNING,
                        details = listOf(
                            "${split.note} Exclusion detected while Boot 4 replacement(s) remained active: " +
                                activeReplacements.joinToString(),
                        ),
                    )
                    emittedSplitWarning = true
                }

                if (baselineMatchedSplit) {
                    if (activeReplacements.isNotEmpty()) {
                        // Recognized Boot 4 class split: avoid false-positive DISAPPEARED when replacements matched,
                        // and suppress split replacement classes from appearing as spurious NEWLY_ADDED noise.
                        for (matched in matchedBoot3Sources) {
                            splitHandledSources += Boot3To4PackageMap.canonicalize(matched)
                        }
                        for (replacement in activeReplacements) {
                            splitHandledTargetSources += Boot3To4PackageMap.canonicalize(replacement)
                        }
                        val missingRequired = split.requiredReplacements.filterNot { it in target.positiveMatches }
                        if (missingRequired.isNotEmpty() && !emittedSplitWarning) {
                            splitWarnings += ConditionDrift(
                                source = displayBoot3Class,
                                kind = DriftKind.SPLIT_CLASS_WARNING,
                                details = listOf(
                                    "${split.note} Active Boot 4 replacements: ${activeReplacements.joinToString()}; " +
                                        "missing: ${missingRequired.joinToString()}.",
                                ),
                            )
                        }
                    } else if (backedOffReplacements.isNotEmpty()) {
                        // Boot 4 split replacement(s) are on the classpath but backed off — classify as regression, not missing starter.
                        for (matched in matchedBoot3Sources) {
                            splitHandledSources += Boot3To4PackageMap.canonicalize(matched)
                        }
                        val combinedReasons = backedOffReplacements.flatMap { replacement ->
                            val simple = replacement.substringAfterLast('.')
                            val reasons = target.negativeMatches[replacement].orEmpty()
                            if (reasons.isEmpty()) {
                                listOf("$simple: backed off in target")
                            } else {
                                reasons.map { "$simple: $it" }
                            }
                        }
                        regressions += ConditionDrift(
                            source = displayBoot3Class,
                            kind = DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE,
                            details = listOf(split.note) + combinedReasons,
                        )
                    }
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
                    val enclosingNegEntry = findEnclosingNegativeEntry(canonical, targetNeg)
                    if (enclosingNegEntry != null) {
                        val (enclosingCanonical, enclosingEntry) = enclosingNegEntry
                        // If the enclosing @Configuration class backed off in target, Spring never
                        // evaluates its nested @Configuration classes or @Bean methods. Never report
                        // this as DISAPPEARED_FROM_REPORT ("missing Boot 4 modular starter").
                        if (enclosingCanonical !in basePos) {
                            regressions += ConditionDrift(
                                source = entry.displayName,
                                kind = DriftKind.REGRESSION_POSITIVE_TO_NEGATIVE,
                                details = enclosingEntry.reasons.ifEmpty {
                                    listOf("Enclosing configuration '${enclosingEntry.displayName}' backed off in target.")
                                },
                            )
                        }
                        continue
                    }
                    val starterHint = if (normalizeBoot3ToBoot4Packages) {
                        Boot3To4PackageMap.starterHintFor(entry.displayName)
                    } else {
                        null
                    }
                    val detail = buildString {
                        append("Present in baseline positiveMatches, completely absent in target")
                        if (starterHint != null) {
                            append(" (verify Spring Boot 4 modular starter: $starterHint)")
                        } else if (normalizeBoot3ToBoot4Packages) {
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
            if (canonical in splitHandledTargetSources) continue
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

    private fun findEnclosingNegativeEntry(
        canonical: String,
        targetNeg: Map<String, NormalizedEntry>,
    ): Pair<String, NormalizedEntry>? {
        for (candidate in enclosingCandidates(canonical)) {
            val match = targetNeg[candidate]
            if (match != null) {
                return candidate to match
            }
        }
        return null
    }

    private fun enclosingCandidates(source: String): List<String> {
        val candidates = linkedSetOf<String>()
        var current = source
        if ('#' in current) {
            current = current.substringBefore('#')
            candidates += current
        }
        while ('$' in current) {
            current = current.substringBeforeLast('$')
            candidates += current
        }
        // Spring Boot's /actuator/conditions JSON also renders nested classes with '.' (e.g. Outer.Inner)
        var dotCurrent = current
        while ('.' in dotCurrent) {
            val parent = dotCurrent.substringBeforeLast('.')
            val parentSimple = parent.substringAfterLast('.')
            if (parentSimple.firstOrNull()?.isUpperCase() == true) {
                candidates += parent
                dotCurrent = parent
            } else {
                break
            }
        }
        return candidates.toList()
    }

    private fun normalizeMap(raw: Map<String, List<String>>): Map<String, NormalizedEntry> {
        val result = linkedMapOf<String, NormalizedEntry>()
        for ((source, reasons) in raw) {
            val key = if (normalizeBoot3ToBoot4Packages) Boot3To4PackageMap.canonicalize(source) else source
            val existing = result[key]
            if (existing == null) {
                result[key] = NormalizedEntry(displayName = source, reasons = reasons)
            } else {
                result[key] = existing.copy(reasons = (existing.reasons + reasons).distinct())
            }
        }
        return result
    }
}
