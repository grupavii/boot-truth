package eu.grupavii.boottruth.starter

import eu.grupavii.boottruth.core.GuardReport

class BootTruthStartupFailureException(
    val report: GuardReport,
) : IllegalStateException(report.formatReport())
