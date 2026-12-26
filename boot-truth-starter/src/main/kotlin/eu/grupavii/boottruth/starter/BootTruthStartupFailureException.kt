package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.ClassicBridgeReport
import eu.grupavii.boottruth.core.GuardReport
import eu.grupavii.boottruth.core.LiveVerificationReport

public class BootTruthStartupFailureException @JvmOverloads constructor(
    public val report: GuardReport,
    public val liveReport: LiveVerificationReport? = null,
    public val classicBridgeReport: ClassicBridgeReport? = null,
) : IllegalStateException(formatCombinedMessage(report, liveReport, classicBridgeReport)) {
    public companion object {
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
