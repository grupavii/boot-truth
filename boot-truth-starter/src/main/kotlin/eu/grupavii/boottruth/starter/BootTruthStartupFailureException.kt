package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.GuardReport
import eu.grupavii.boottruth.core.LiveVerificationReport

class BootTruthStartupFailureException @JvmOverloads constructor(
    val report: GuardReport,
    val liveReport: LiveVerificationReport? = null,
) : IllegalStateException(formatCombinedMessage(report, liveReport)) {
    companion object {
        internal fun formatCombinedMessage(
            report: GuardReport,
            liveReport: LiveVerificationReport?,
        ): String {
            val sections = buildList {
                if (report.hasViolations) {
                    add(report.formatReport())
                }
                if (liveReport != null && liveReport.hasViolations) {
                    add(liveReport.formatReport())
                }
            }
            return if (sections.isEmpty()) {
                report.formatReport()
            } else {
                sections.joinToString(separator = "\n\n")
            }
        }
    }
}
