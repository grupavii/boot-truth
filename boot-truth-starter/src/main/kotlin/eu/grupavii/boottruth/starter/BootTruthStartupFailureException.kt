package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.ClassicBridgeReport
import eu.grupavii.boottruth.core.GuardReport
import eu.grupavii.boottruth.core.LiveVerificationReport

class BootTruthStartupFailureException @JvmOverloads constructor(
    val report: GuardReport,
    val liveReport: LiveVerificationReport? = null,
    val classicBridgeReport: ClassicBridgeReport? = null,
) : IllegalStateException(formatCombinedMessage(report, liveReport, classicBridgeReport)) {
    companion object {
        internal fun formatCombinedMessage(
            report: GuardReport,
            liveReport: LiveVerificationReport?,
            classicBridgeReport: ClassicBridgeReport? = null,
        ): String {
            val sections = buildList {
                if (report.hasViolations) {
                    add(report.formatReport())
                }
                if (liveReport != null && liveReport.hasViolations) {
                    add(liveReport.formatReport())
                }
                if (classicBridgeReport != null && classicBridgeReport.hasClassicBridgeJars) {
                    add(classicBridgeReport.formatReport())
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
