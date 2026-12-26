package eu.grupavii.boottruth.core

import org.quartz.Scheduler
import org.springframework.beans.BeansException
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.scheduling.quartz.SchedulerFactoryBean
import org.springframework.util.ClassUtils

internal object QuartzLiveCheckHelper {

    private const val REMEDIATION =
        "Add org.springframework.boot:spring-boot-starter-quartz, customize Quartz via SchedulerFactoryBeanCustomizer " +
            "instead of defining a bare SchedulerFactoryBean / Scheduler bean, and for JDBC persistence set " +
            "spring.quartz.job-store-type=jdbc with a single primary DataSource (or @QuartzDataSource)."

    fun verify(
        checkId: String,
        severity: RuleSeverity,
        context: ConfigurableApplicationContext,
        configured: Set<String>,
    ): List<LiveVerificationViolation> {
        val env = context.environment
        val cl = context.classLoader
        val violations = mutableListOf<LiveVerificationViolation>()

        val schedulers = LiveCheckSupport.findActiveSingletons(context, Scheduler::class.java)
        if (schedulers.isEmpty()) {
            violations += LiveVerificationViolation(
                checkId = checkId,
                propertyKey = "spring.quartz.*",
                expectedValue = ">= 1 org.quartz.Scheduler bean",
                actualValue = "0 Scheduler beans",
                beanName = null,
                description = "spring.quartz.* properties are configured, but zero org.quartz.Scheduler beans exist in the live ApplicationContext.",
                remediation = REMEDIATION,
                severity = severity,
            )
            return violations
        }

        val (beanName, scheduler) = LiveCheckSupport.selectPrimaryOrNull(context, schedulers, Scheduler::class.java)
            ?: return violations
        val metaData = runCatching { scheduler.metaData }.getOrNull() ?: return violations

        // 1. Verify spring.quartz.scheduler-name
        val expectedSchedulerName = BuiltInLiveChecks.resolveProperty(env, configured, "spring.quartz.scheduler-name")
            ?.trim()?.takeIf { it.isNotEmpty() }
        if (expectedSchedulerName != null && metaData.schedulerName != expectedSchedulerName) {
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = "spring.quartz.scheduler-name",
                expectedValue = expectedSchedulerName,
                actualValue = metaData.schedulerName ?: "<null>",
                description = "Live Quartz Scheduler '$beanName' schedulerName='${metaData.schedulerName}' does not match configured spring.quartz.scheduler-name='$expectedSchedulerName'.",
            )
        }

        // 2. Verify job-store persistence (JDBC vs RAMJobStore silent fallback)
        val jobStoreType = BuiltInLiveChecks.resolveProperty(env, configured, "spring.quartz.job-store-type")
            ?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val hasJdbcProps = BuiltInLiveChecks.hasAnyPrefix(configured, "spring.quartz.jdbc")

        if (jobStoreType == "jdbc" || (hasJdbcProps && jobStoreType != "memory")) {
            if (!metaData.isJobStoreSupportsPersistence) {
                val propKey = if (jobStoreType == "jdbc") "spring.quartz.job-store-type" else "spring.quartz.jdbc.*"
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = propKey,
                    expectedValue = "persistent JDBC JobStore (supportsPersistence=true)",
                    actualValue = "${metaData.jobStoreClass.name} (supportsPersistence=false)",
                    description = "Quartz JDBC persistence is configured via $propKey, but live Scheduler '$beanName' is running on in-memory ${metaData.jobStoreClass.simpleName} — scheduled jobs will be lost on restart and will not coordinate across replicas.",
                )
            }
        } else if (jobStoreType == "memory" && metaData.isJobStoreSupportsPersistence) {
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = "spring.quartz.job-store-type",
                expectedValue = "in-memory RAMJobStore (supportsPersistence=false)",
                actualValue = "${metaData.jobStoreClass.name} (supportsPersistence=true)",
                description = "spring.quartz.job-store-type=memory is configured, but live Scheduler '$beanName' is using persistent ${metaData.jobStoreClass.simpleName}.",
            )
        }

        // 3. Verify clustering (spring.quartz.properties.org.quartz.jobStore.isClustered)
        val expectedClustered = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.quartz.properties.org.quartz.jobStore.isClustered",
        )?.trim()?.lowercase()?.toBooleanStrictOrNull()
        if (expectedClustered == true && !metaData.isJobStoreClustered) {
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = "spring.quartz.properties.org.quartz.jobStore.isClustered",
                expectedValue = "jobStoreClustered=true",
                actualValue = "jobStoreClustered=false (${metaData.jobStoreClass.simpleName})",
                description = "Quartz clustering is configured (isClustered=true), but live Scheduler '$beanName' has jobStoreClustered=false — replicas will run duplicate jobs concurrently.",
            )
        }

        // 4. Verify thread pool size (spring.quartz.properties.org.quartz.threadPool.threadCount)
        val expectedThreadCount = BuiltInLiveChecks.resolveProperty(
            env,
            configured,
            "spring.quartz.properties.org.quartz.threadPool.threadCount",
        )?.trim()?.toIntOrNull()
        if (expectedThreadCount != null && metaData.threadPoolSize != expectedThreadCount) {
            violations += mismatch(
                checkId = checkId,
                severity = severity,
                beanName = beanName,
                propertyKey = "spring.quartz.properties.org.quartz.threadPool.threadCount",
                expectedValue = expectedThreadCount.toString(),
                actualValue = metaData.threadPoolSize.toString(),
                description = "Live Quartz Scheduler '$beanName' threadPoolSize=${metaData.threadPoolSize} does not match configured spring.quartz.properties.org.quartz.threadPool.threadCount=$expectedThreadCount.",
            )
        }

        // 5. Verify spring.quartz.auto-startup via SchedulerFactoryBean.isAutoStartup() or live Scheduler state
        val expectedAutoStartup = BuiltInLiveChecks.resolveProperty(env, configured, "spring.quartz.auto-startup")
            ?.trim()?.lowercase()?.toBooleanStrictOrNull()
        if (expectedAutoStartup != null) {
            val factoryAutoStartup = findFactoryBeanAutoStartup(context, beanName, cl)
            if (factoryAutoStartup != null) {
                if (factoryAutoStartup != expectedAutoStartup) {
                    violations += mismatch(
                        checkId = checkId,
                        severity = severity,
                        beanName = beanName,
                        propertyKey = "spring.quartz.auto-startup",
                        expectedValue = expectedAutoStartup.toString(),
                        actualValue = factoryAutoStartup.toString(),
                        description = "Live SchedulerFactoryBean for '$beanName' has autoStartup=$factoryAutoStartup, which does not match configured spring.quartz.auto-startup=$expectedAutoStartup.",
                    )
                }
            } else if (!expectedAutoStartup && metaData.isStarted && !metaData.isInStandbyMode) {
                violations += mismatch(
                    checkId = checkId,
                    severity = severity,
                    beanName = beanName,
                    propertyKey = "spring.quartz.auto-startup",
                    expectedValue = "false (scheduler in standby / not started)",
                    actualValue = "started=true, inStandbyMode=false",
                    description = "spring.quartz.auto-startup=false is configured, but live Scheduler '$beanName' is already started and active.",
                )
            }
        }

        return violations
    }

    private fun findFactoryBeanAutoStartup(
        context: ConfigurableApplicationContext,
        schedulerBeanName: String,
        cl: ClassLoader?,
    ): Boolean? {
        if (!ClassUtils.isPresent("org.springframework.scheduling.quartz.SchedulerFactoryBean", cl)) {
            return null
        }
        return runCatching {
            val directName = if (schedulerBeanName.startsWith("&")) schedulerBeanName else "&$schedulerBeanName"
            if (context.containsBean(directName)) {
                val fb = context.getBean(directName)
                if (fb is SchedulerFactoryBean) return@runCatching fb.isAutoStartup
            }
            val factoryBeans = LiveCheckSupport.findActiveSingletons(context, SchedulerFactoryBean::class.java)
            if (factoryBeans.size == 1) {
                return@runCatching factoryBeans.values.single().isAutoStartup
            }
            null
        }.getOrNull()
    }

    private fun selectPrimaryScheduler(
        context: ConfigurableApplicationContext,
        beans: Map<String, Scheduler>,
    ): Pair<String, Scheduler> {
        if (beans.size == 1) {
            val only = beans.entries.first()
            return only.key to only.value
        }
        try {
            val primary = context.getBean(Scheduler::class.java)
            val matched = beans.entries.firstOrNull { it.value === primary }
            if (matched != null) return matched.key to matched.value
        } catch (_: BeansException) {
            // Multiple non-primary schedulers
        }
        val first = beans.entries.first()
        return first.key to first.value
    }

    private fun mismatch(
        checkId: String,
        severity: RuleSeverity,
        beanName: String,
        propertyKey: String,
        expectedValue: String,
        actualValue: String,
        description: String,
    ): LiveVerificationViolation = LiveVerificationViolation(
        checkId = checkId,
        propertyKey = propertyKey,
        expectedValue = expectedValue,
        actualValue = actualValue,
        beanName = beanName,
        description = description,
        remediation = REMEDIATION,
        severity = severity,
    )
}
